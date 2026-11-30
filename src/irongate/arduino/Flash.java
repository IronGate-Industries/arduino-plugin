package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** Flash plan types, validation, build grouping and the preview text. */
public final class Flash {
    private Flash() {}

    public enum Source { SKETCH, PREBUILT }

    /** One board in the plan: which port, which board type, and which firmware. */
    public record Assignment(String deviceKey, String name, String address, String fqbn, Source source, Path path) {
        public Assignment withAddress(String newAddress) {
            return new Assignment(deviceKey, name, newAddress, fqbn, source, path);
        }

        public String sourceText() {
            return (source == Source.SKETCH ? "sketch " : "prebuilt ") + path.getFileName();
        }
    }

    /** Boards with the same key share one compile. The FQBN already includes board options. */
    public record BuildKey(String fqbn, Path sketch) {}

    public record Result(Assignment assignment, boolean ok, String address, String detail) {}

    public static void validate(List<Assignment> plan) {
        Set<String> addresses = new HashSet<>();
        for (Assignment a : plan) {
            if (a.fqbn() == null || a.fqbn().isBlank()) {
                throw new IllegalArgumentException(a.name() + ": no board type set. Set the board type first.");
            }
            if (!Files.isRegularFile(a.path())) {
                throw new IllegalArgumentException(a.name() + ": file not found: " + a.path());
            }
            if (!addresses.add(a.address())) {
                throw new IllegalArgumentException("Two boards are assigned to " + a.address()
                        + ". Each board in a batch needs its own port.");
            }
        }
    }

    public static Map<BuildKey, List<Assignment>> buildGroups(List<Assignment> plan) {
        Map<BuildKey, List<Assignment>> groups = new LinkedHashMap<>();
        for (Assignment a : plan) {
            if (a.source() != Source.SKETCH) continue;
            BuildKey key = new BuildKey(a.fqbn(), a.path().toAbsolutePath().normalize());
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(a);
        }
        return groups;
    }

    public static String buildDirName(BuildKey key) {
        return FileIo.sha256Hex((key.fqbn() + "|" + key.sketch()).getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .substring(0, 16);
    }

    /** Text shown before a flash: every board, port, board type and file, plus how many builds run. */
    public static String preview(List<Assignment> plan) {
        StringBuilder b = new StringBuilder();
        Map<BuildKey, List<Assignment>> groups = buildGroups(plan);
        b.append(plan.size()).append(" board(s), ").append(groups.size()).append(" sketch build(s).\n\n");
        for (Assignment a : plan) {
            b.append(String.format(Locale.ROOT, "%-18s %-12s %-34s %s%n", a.name(), a.address(), a.fqbn(), a.sourceText()));
        }
        if (!groups.isEmpty()) {
            b.append("\nBuilds (each compiled once):\n");
            int n = 1;
            for (Map.Entry<BuildKey, List<Assignment>> e : groups.entrySet()) {
                b.append(String.format(Locale.ROOT, "  %d. %s  %s  -> %d board(s)%n",
                        n++, e.getKey().fqbn(), e.getKey().sketch().getFileName(), e.getValue().size()));
            }
        }
        return b.toString();
    }

    /** Finds the firmware file arduino-cli wrote into a build folder. Prefers .bin, then .hex, then .uf2. */
    public static Path findFirmware(Path buildDir) throws IOException {
        if (!Files.isDirectory(buildDir)) return null;
        for (String ext : List.of(".bin", ".hex", ".uf2")) {
            try (Stream<Path> files = Files.list(buildDir)) {
                Path hit = files.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(ext))
                        .findFirst().orElse(null);
                if (hit != null) return hit;
            }
        }
        return null;
    }
}
