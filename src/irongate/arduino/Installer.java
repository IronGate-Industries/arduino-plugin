package irongate.arduino;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/** Installs the plugin from its distributable JAR without a source checkout. */
final class Installer {
    private static final boolean WINDOWS = System.getProperty("os.name", "")
            .toLowerCase(Locale.ROOT).startsWith("windows");

    private Installer() {}

    static void install(String[] args) throws Exception {
        Path target = defaultTarget();
        boolean skipCli = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--skip-cli" -> skipCli = true;
                case "--target" -> {
                    if (++i == args.length || args[i].isBlank()) throw new IOException("--target requires a directory.");
                    target = Path.of(args[i]);
                }
                case "--help", "-h" -> {
                    System.out.println("Usage: java -jar arduino-plugin.jar [--target DIR] [--skip-cli]");
                    return;
                }
                default -> throw new IOException("Unknown install option: " + args[i]);
            }
        }

        Path jar = Path.of(Installer.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        if (!Files.isRegularFile(jar)) throw new IOException("Run the packaged Arduino plugin JAR to install it.");
        Path plugin = target.toAbsolutePath().normalize().resolve("irongate.arduino");
        Path installedJar = plugin.resolve("dist/arduino-plugin.jar");
        Path cli = plugin.resolve(WINDOWS ? "bundle/bin/arduino-cli.exe" : "bundle/bin/arduino-cli");
        if (!skipCli && (!Files.isRegularFile(cli) || (!WINDOWS && !Files.isExecutable(cli)))) {
            installCli(plugin);
        }

        Files.createDirectories(installedJar.getParent());
        if (!Files.exists(installedJar) || !Files.isSameFile(jar, installedJar)) {
            Files.copy(jar, installedJar, StandardCopyOption.REPLACE_EXISTING);
        }
        copyResource("data/boards.json", plugin.resolve("data/boards.json"));
        copyResource("ironc-plugin.json", plugin.resolve("ironc-plugin.json"));
        System.out.println("Arduino plugin installed at " + plugin);
        System.out.println("Restart a compatible IronC build, approve Arduino, then type /plot in Serial output.");
        System.out.println("Install your board core in the Build panel with /core install <package:architecture>.");
        if (skipCli && !Files.isRegularFile(cli)) {
            System.out.println("Arduino CLI must be available on PATH to build or flash.");
        }
    }

    private static Path defaultTarget() {
        String local = System.getenv("LOCALAPPDATA");
        Path directory = local == null || local.isBlank()
                ? Path.of(System.getProperty("user.home"), "AppData", "Local") : Path.of(local);
        return directory.resolve("IronC/data/runtime-plugins");
    }

    private static void installCli(Path plugin) throws IOException, InterruptedException {
        Path bundle = plugin.resolve("bundle");
        String script = WINDOWS ? "fetch-arduino-cli.ps1" : "fetch-arduino-cli.sh";
        copyResource("bundle/arduino-cli.version", bundle.resolve("arduino-cli.version"));
        copyResource("bundle/" + script, bundle.resolve(script));
        ProcessBuilder command = WINDOWS
                ? new ProcessBuilder("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script)
                : new ProcessBuilder("sh", script);
        Process process = command.directory(bundle.toFile()).inheritIO().start();
        if (process.waitFor() != 0) {
            throw new IOException("Arduino CLI setup failed. Retry online, or use --skip-cli with Arduino CLI on PATH.");
        }
    }

    private static void copyResource(String name, Path target) throws IOException {
        try (InputStream stream = Installer.class.getResourceAsStream("/" + name)) {
            if (stream == null) throw new IOException("Installer resource missing: " + name);
            Files.createDirectories(target.getParent());
            Files.copy(stream, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
