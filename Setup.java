// Setup.java: one-file setup for the Arduino plugin for IronC.
//
// Run it from the arduino-plugin folder (the one with ironc-plugin.json):
//     java Setup.java
//
// It does four things:
//   1. Checks that Java and the Java compiler are installed.
//   2. Downloads the Arduino CLI this plugin is tested with.
//   3. Builds the plugin into dist/arduino-plugin.jar.
//   4. Copies the plugin into IronC's runtime plugins folder.
//
// Options:
//   --skip-cli        do not download the Arduino CLI
//   --build-only      build, but do not copy into IronC
//   --target DIR      copy into DIR instead of IronC's plugin folder

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public class Setup {
    static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");

    public static void main(String[] args) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        if (!Files.isRegularFile(root.resolve("ironc-plugin.json"))) {
            fail("Run this from the arduino-plugin folder, the one that contains ironc-plugin.json.");
        }
        boolean skipCli = Arrays.asList(args).contains("--skip-cli");
        boolean buildOnly = Arrays.asList(args).contains("--build-only");
        Path target = argValue(args, "--target") == null ? null : Path.of(argValue(args, "--target"));

        step(1, "Checking Java");
        if (run(root, "javac", "-version") != 0) {
            fail("The Java compiler (javac) was not found. Install a JDK 21 and make sure its bin folder is on PATH.");
        }
        if (run(root, "java", "-version") != 0) {
            fail("Java was not found. Install a JDK 21 and make sure its bin folder is on PATH.");
        }
        say("Java is ready.");

        step(2, "Arduino CLI");
        String cliName = WINDOWS ? "arduino-cli.exe" : "arduino-cli";
        if (skipCli) {
            say("Skipped (--skip-cli).");
        } else if (Files.isRegularFile(root.resolve("bundle/bin").resolve(cliName))) {
            say("Already downloaded.");
        } else {
            int code = WINDOWS
                    ? run(root, "powershell", "-ExecutionPolicy", "Bypass", "-File", "bundle\\fetch-arduino-cli.ps1")
                    : run(root, "sh", "bundle/fetch-arduino-cli.sh");
            if (code != 0) {
                warn("Could not download the Arduino CLI. The plugin will use arduino-cli from PATH if it is installed.");
            } else {
                say("Downloaded and checked.");
            }
        }

        step(3, "Building the plugin");
        Path classes = root.resolve("build/classes");
        deleteTree(classes);
        Files.createDirectories(classes);
        Files.createDirectories(root.resolve("dist"));
        List<String> sources;
        try (Stream<Path> files = Files.walk(root.resolve("src"))) {
            sources = files.filter(p -> p.toString().endsWith(".java")).map(Path::toString).toList();
        }
        Path sourceList = root.resolve("build/sources.txt");
        Files.write(sourceList, sources);
        if (run(root, "javac", "-d", "build/classes", "@build/sources.txt") != 0) {
            fail("Building failed. Read the errors above.");
        }
        if (run(root, "jar", "--create", "--file", "dist/arduino-plugin.jar",
                "--main-class", "irongate.arduino.ArduinoPlugin", "-C", "build/classes", ".") != 0) {
            fail("Packing dist/arduino-plugin.jar failed.");
        }
        say("Built dist/arduino-plugin.jar");

        if (buildOnly) {
            done("The plugin is built. Run again without --build-only to copy it into IronC.");
            return;
        }

        step(4, "Copying the plugin into IronC");
        Path dest = (target != null ? target : ironcPluginsFolder()).resolve("irongate.arduino");
        deleteTree(dest);
        Files.createDirectories(dest.resolve("dist"));
        copy(root.resolve("ironc-plugin.json"), dest.resolve("ironc-plugin.json"));
        copy(root.resolve("dist/arduino-plugin.jar"), dest.resolve("dist/arduino-plugin.jar"));
        if (Files.isDirectory(root.resolve("bundle/bin"))) {
            copyTree(root.resolve("bundle/bin"), dest.resolve("bundle/bin"));
        }
        say("Copied to " + dest);

        done("""
                The plugin is ready. Next:
                  1. Start IronC.
                  2. IronC asks you to approve the Arduino plugin. Click Yes.
                  3. Open a project folder. Five tabs appear with the terminal:
                     Boards & Flash, Serial output, Build, History and Tests.
                  4. In the Run Configuration menu, choose "Plugin: Arduino: compile and flash".
                     Build compiles your sketch. Run flashes it to the board.
                  5. Plug in your Arduino and type "boards" in the Boards & Flash tab to check it is found.
                """);
    }

    /** Where IronC keeps its runtime plugins on this computer. */
    static Path ironcPluginsFolder() {
        String local = System.getenv("LOCALAPPDATA");
        if (local == null || local.isBlank()) {
            local = Path.of(System.getProperty("user.home"), "AppData", "Local").toString();
        }
        return Path.of(local, "IronC", "data", "runtime-plugins");
    }

    static String argValue(String[] args, String name) {
        for (int i = 0; i + 1 < args.length; i++) {
            if (args[i].equals(name)) return args[i + 1];
        }
        return null;
    }

    static int run(Path folder, String... command) {
        try {
            return new ProcessBuilder(command).directory(folder.toFile()).inheritIO().start().waitFor();
        } catch (IOException e) {
            return -1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }
    }

    static void copy(Path from, Path to) throws IOException {
        Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
    }

    static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path p : files.toList()) {
                Path out = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(out);
                else copy(p, out);
            }
        }
    }

    static void deleteTree(Path folder) throws IOException {
        if (!Files.exists(folder)) return;
        try (Stream<Path> files = Files.walk(folder)) {
            for (Path p : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
        }
    }

    static void step(int n, String title) {
        System.out.println();
        System.out.println("Step " + n + ": " + title);
    }

    static void say(String text) {
        System.out.println("  " + text);
    }

    static void warn(String text) {
        System.out.println("  Warning: " + text);
    }

    static void done(String text) {
        System.out.println();
        System.out.println(text);
    }

    static void fail(String text) {
        System.out.println();
        System.out.println("Stopped: " + text);
        System.exit(1);
    }
}
