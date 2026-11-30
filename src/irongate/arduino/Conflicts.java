package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** Library conflicts (feature 37): wrong architecture, two libraries with one header, pins that differ from installed versions. */
public final class Conflicts {
    public record Library(String name, String version, Set<String> architectures, Set<String> headers) {}

    public record Finding(String severity, String message) {}

    private Conflicts() {}

    /** Reads library.properties from each library folder under the given roots. */
    public static List<Library> scan(List<Path> roots) throws IOException {
        List<Library> out = new ArrayList<>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) continue;
            try (Stream<Path> s = Files.list(root)) {
                for (Path dir : s.filter(Files::isDirectory).sorted().toList()) {
                    Library lib = read(dir);
                    if (lib != null) out.add(lib);
                }
            }
        }
        return out;
    }

    static Library read(Path dir) throws IOException {
        Path props = dir.resolve("library.properties");
        if (!Files.isRegularFile(props)) return null;
        Map<String, String> kv = new LinkedMap();
        for (String line : Files.readAllLines(props)) {
            int eq = line.indexOf('=');
            if (eq > 0) kv.put(line.substring(0, eq).strip(), line.substring(eq + 1).strip());
        }
        Set<String> archs = split(kv.getOrDefault("architectures", "*"));
        Set<String> headers = new LinkedHashSet<>();
        for (Path h : List.of(dir.resolve("src"), dir)) {
            if (!Files.isDirectory(h)) continue;
            try (Stream<Path> s = Files.list(h)) {
                s.filter(p -> p.toString().endsWith(".h") || p.toString().endsWith(".hpp"))
                        .forEach(p -> headers.add(p.getFileName().toString()));
            }
            if (!headers.isEmpty()) break;
        }
        return new Library(kv.getOrDefault("name", dir.getFileName().toString()),
                kv.getOrDefault("version", "?"), archs, headers);
    }

    /** Arduino-style board architecture: arduino:avr:uno is avr. */
    public static String architecture(String fqbn) {
        String[] p = fqbn.split(":");
        return p.length >= 2 ? p[1] : fqbn;
    }

    private static Set<String> split(String csv) {
        Set<String> out = new LinkedHashSet<>();
        for (String s : csv.split(",")) if (!s.isBlank()) out.add(s.strip());
        return out;
    }

    public static List<Finding> check(String fqbn, Set<String> includes, List<Library> libs, Map<String, String> pins) {
        List<Finding> out = new ArrayList<>();
        String arch = architecture(fqbn);
        for (String header : includes) {
            List<Library> providers = new ArrayList<>();
            for (Library l : libs) if (l.headers().contains(header)) providers.add(l);
            if (providers.isEmpty()) {
                out.add(new Finding("info", header + " is not in an installed library; it may come from the board core"));
                continue;
            }
            if (providers.size() > 1) {
                StringBuilder names = new StringBuilder();
                for (Library l : providers) names.append(names.length() > 0 ? ", " : "").append(l.name());
                out.add(new Finding("warning", header + " is provided by more than one library: " + names));
            }
            for (Library l : providers) {
                if (!l.architectures().contains("*") && !l.architectures().contains(arch)) {
                    out.add(new Finding("error", l.name() + " " + l.version() + " does not support " + arch
                            + " (supports " + String.join(", ", l.architectures()) + ")"));
                }
            }
        }
        for (Library l : libs) {
            String pinned = pins.get(l.name());
            if (pinned != null && !pinned.equals(l.version())) {
                out.add(new Finding("warning", l.name() + " is pinned to " + pinned + " but " + l.version() + " is installed"));
            }
        }
        return out;
    }

    /** Small ordered map used for library.properties keys. */
    private static final class LinkedMap extends LinkedHashMap<String, String> {}
}
