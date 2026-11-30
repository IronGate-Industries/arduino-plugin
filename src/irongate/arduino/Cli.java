package irongate.arduino;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Runs the Arduino CLI with the plugin's own config, so cores, libraries and build data
 * stay inside the plugin folder. Uses bundle/bin/arduino-cli when present, else the PATH.
 */
public final class Cli {
    public record Result(int exitCode, String stdout, String stderr) {
        public boolean ok() { return exitCode == 0; }

        /** Last few lines of the error output, or of normal output when there is no error output. */
        public String summary() {
            String text = stderr == null || stderr.isBlank() ? stdout : stderr;
            if (text == null || text.isBlank()) return "(no output, exit " + exitCode + ")";
            String[] lines = text.strip().split("\\R");
            int from = Math.max(0, lines.length - 6);
            return String.join("\n", Arrays.copyOfRange(lines, from, lines.length));
        }
    }

    private final Path dataDir;
    private final Path configFile;
    private final Path binary;

    public Cli(Path pluginDir) {
        this.dataDir = pluginDir.resolve("cli-data");
        this.configFile = dataDir.resolve("arduino-cli.yaml");
        this.binary = locate(pluginDir);
    }

    static Path locate(Path pluginDir) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String exe = os.contains("win") ? "arduino-cli.exe" : "arduino-cli";
        Path bundled = pluginDir.resolve("bundle").resolve("bin").resolve(exe);
        return Files.isRegularFile(bundled) ? bundled : Path.of(exe);
    }

    public Path binary() { return binary; }

    public Path dataDir() { return dataDir; }

    /** Writes the CLI config with absolute paths, so it works from any working folder. */
    public synchronized void ensureConfig() throws IOException {
        Path staging = dataDir.resolve("staging");
        Path sketches = dataDir.resolve("sketches");
        Files.createDirectories(staging);
        Files.createDirectories(sketches);
        Files.createDirectories(dataDir.resolve("builds"));
        String cfg = "directories:\n"
                + "  data: " + yamlString(dataDir.toAbsolutePath()) + "\n"
                + "  downloads: " + yamlString(staging.toAbsolutePath()) + "\n"
                + "  user: " + yamlString(sketches.toAbsolutePath()) + "\n"
                + "build_cache:\n"
                + "  path: " + yamlString(dataDir.resolve("cache").toAbsolutePath()) + "\n";
        FileIo.write(configFile, cfg);
    }

    static String yamlString(Path p) {
        return "\"" + p.toString().replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    public boolean available() {
        try {
            return run(List.of("version"), Duration.ofSeconds(20)).ok();
        } catch (IOException e) {
            return false;
        }
    }

    /** Starts a long-running CLI command, such as monitor. The caller owns the process. */
    public Process start(List<String> args) throws IOException {
        ensureConfig();
        List<String> cmd = new ArrayList<>();
        cmd.add(binary.toString());
        cmd.add("--config-file");
        cmd.add(configFile.toAbsolutePath().toString());
        cmd.addAll(args);
        return new ProcessBuilder(cmd).start();
    }

    /** Runs a CLI command to completion, or kills it after the timeout. */
    public Result run(List<String> args, Duration timeout) throws IOException {
        Process p = start(args);
        p.getOutputStream().close();
        StringBuilder out = new StringBuilder();
        StringBuilder err = new StringBuilder();
        Thread t1 = pump(p.getInputStream(), out);
        Thread t2 = pump(p.getErrorStream(), err);
        try {
            boolean done = p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!done) {
                p.destroyForcibly();
                p.waitFor(5, TimeUnit.SECONDS);
                t1.join(2000);
                t2.join(2000);
                return new Result(-1, text(out), text(err) + "\nTimed out after " + timeout.toSeconds() + " s");
            }
            t1.join();
            t2.join();
            return new Result(p.exitValue(), text(out), text(err));
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            return new Result(-1, text(out), "Interrupted");
        }
    }

    private static String text(StringBuilder b) {
        synchronized (b) {
            return b.toString();
        }
    }

    private static Thread pump(InputStream in, StringBuilder sink) {
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    synchronized (sink) {
                        sink.append(line).append('\n');
                    }
                }
            } catch (IOException ignored) {
                // The process ended; nothing more to read.
            }
        }, "cli-output");
        t.setDaemon(true);
        t.start();
        return t;
    }
}
