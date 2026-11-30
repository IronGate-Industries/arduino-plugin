package irongate.arduino;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Host-based unit tests (feature 43). Each .cpp in the test folder is compiled with the sketch's
 * non-.ino sources and the sketch folder on the include path, then run on this computer.
 * Put a mock Arduino.h in the test folder to stub millis(), digitalWrite() and similar calls.
 */
public final class HostTests {
    public record Result(String test, boolean compiled, int exitCode, String output) {
        public boolean passed() { return compiled && exitCode == 0; }
    }

    private HostTests() {}

    public static List<Result> run(Path compiler, Path sketchDir, Path testDir, Duration timeout)
            throws IOException, InterruptedException {
        List<Path> support = new ArrayList<>();
        List<Path> tests = new ArrayList<>();
        try (Stream<Path> s = Files.list(sketchDir)) {
            for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
                if (p.toString().endsWith(".cpp") && !p.getParent().equals(testDir)) support.add(p);
            }
        }
        try (Stream<Path> s = Files.list(testDir)) {
            for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
                if (p.toString().endsWith(".cpp")) tests.add(p);
            }
        }
        Path out = testDir.resolve("build");
        Files.createDirectories(out);
        List<Result> results = new ArrayList<>();
        for (Path test : tests) {
            String name = test.getFileName().toString();
            Path exe = out.resolve(name.replaceAll("\\.cpp$", "") + (File.separatorChar == '\\' ? ".exe" : ""));
            List<String> cmd = new ArrayList<>(List.of(compiler.toString(), "-std=c++17", "-I", sketchDir.toString(),
                    "-I", testDir.toString(), "-o", exe.toString(), test.toString()));
            for (Path p : support) cmd.add(p.toString());
            Process c = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String compileOut = new String(c.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            if (c.waitFor() != 0) {
                results.add(new Result(name, false, -1, compileOut.strip()));
                continue;
            }
            Process r = new ProcessBuilder(exe.toString()).redirectErrorStream(true).start();
            r.getOutputStream().close();
            if (!r.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                r.destroyForcibly();
                results.add(new Result(name, true, -1, "timed out after " + timeout.toSeconds() + " s"));
                continue;
            }
            results.add(new Result(name, true, r.exitValue(),
                    new String(r.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).strip()));
        }
        return results;
    }
}
