package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Finds tools. Board toolchains installed by the Arduino CLI (under cli-data/packages) come first,
 * then the host's PATH. Board-specific names are tried in order (avr-nm before nm).
 */
public final class Toolchain {
    private static final Map<String, List<String>> PREFIXED = Map.of(
            "nm", List.of("avr-nm", "arm-none-eabi-nm", "xtensa-esp32-elf-nm", "riscv32-esp-elf-nm", "nm"),
            "size", List.of("avr-size", "arm-none-eabi-size", "xtensa-esp32-elf-size", "riscv32-esp-elf-size", "size"),
            "addr2line", List.of("avr-addr2line", "arm-none-eabi-addr2line", "xtensa-esp32-elf-addr2line",
                    "riscv32-esp-elf-addr2line", "addr2line"),
            "objdump", List.of("avr-objdump", "arm-none-eabi-objdump", "xtensa-esp32-elf-objdump",
                    "riscv32-esp-elf-objdump", "objdump"),
            "gdb", List.of("avr-gdb", "arm-none-eabi-gdb", "xtensa-esp32-elf-gdb", "riscv32-esp-elf-gdb", "gdb"),
            "avrdude", List.of("avrdude"));

    private Toolchain() {}

    /** kind is one of nm, size, addr2line, objdump, gdb, avrdude. Returns null when none is found. */
    public static Path find(Path dataDir, String kind) {
        List<String> names = PREFIXED.getOrDefault(kind, List.of(kind));
        Path packages = dataDir.resolve("packages");
        if (Files.isDirectory(packages)) {
            for (String name : names) {
                Path hit = inTree(packages, name);
                if (hit != null) return hit;
            }
        }
        for (String name : names) {
            Path p = onPath(name);
            if (p != null) return p;
        }
        return null;
    }

    static Path inTree(Path root, String name) {
        Set<String> wanted = Set.of(name, name + ".exe");
        try (Stream<Path> s = Files.walk(root, 10)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> wanted.contains(p.getFileName().toString().toLowerCase(Locale.ROOT)))
                    .sorted().findFirst().orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    /** Looks for an executable on the PATH. */
    public static Path onPath(String name) {
        String path = System.getenv("PATH");
        if (path == null) return null;
        for (String dir : path.split(java.io.File.pathSeparator)) {
            if (dir.isBlank()) continue;
            for (String candidate : new String[]{name, name + ".exe"}) {
                Path p = Path.of(dir, candidate);
                if (Files.isRegularFile(p) && Files.isExecutable(p)) return p;
            }
        }
        return null;
    }

    /** Runs a tool and returns its stdout. Throws on a non-zero exit. */
    public static String run(Path tool, String... args) throws IOException, InterruptedException {
        List<String> cmd = new java.util.ArrayList<>();
        cmd.add(tool.toString());
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(false).start();
        p.getOutputStream().close();
        String out = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        String err = new String(p.getErrorStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        if (p.waitFor() != 0) throw new IOException(tool.getFileName() + " failed: " + err.strip());
        return out;
    }
}
