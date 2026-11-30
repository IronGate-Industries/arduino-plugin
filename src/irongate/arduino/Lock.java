package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Exact toolchain, board core and library versions for a reproducible build (feature 47). Written as ironc-lock.json. */
public final class Lock {
    private Lock() {}

    /** cores: vendor:arch from the packages folder, with each installed version. */
    public static List<Map<String, Object>> cores(Path dataDir) throws IOException {
        List<Map<String, Object>> out = new ArrayList<>();
        Path packages = dataDir.resolve("packages");
        if (!Files.isDirectory(packages)) return out;
        try (Stream<Path> vendors = Files.list(packages)) {
            for (Path vendor : vendors.filter(Files::isDirectory).sorted().toList()) {
                Path hardware = vendor.resolve("hardware");
                if (!Files.isDirectory(hardware)) continue;
                try (Stream<Path> arches = Files.list(hardware)) {
                    for (Path arch : arches.filter(Files::isDirectory).sorted().toList()) {
                        try (Stream<Path> versions = Files.list(arch)) {
                            for (Path v : versions.filter(Files::isDirectory).sorted().toList()) {
                                Map<String, Object> m = new LinkedHashMap<>();
                                m.put("id", vendor.getFileName() + ":" + arch.getFileName());
                                m.put("version", v.getFileName().toString());
                                out.add(m);
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    /** Libraries from the library folders. Each entry has its name and version. */
    public static List<Map<String, Object>> libraries(List<Path> roots) throws IOException {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Conflicts.Library l : Conflicts.scan(roots)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", l.name());
            m.put("version", l.version());
            out.add(m);
        }
        return out;
    }

    public static void write(Path file, String cliVersion, List<String> fqbns, List<Map<String, Object>> cores,
                             List<Map<String, Object>> libs) throws IOException {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("generatedBy", "IronC Arduino");
        root.put("arduinoCli", cliVersion);
        root.put("boards", fqbns);
        root.put("cores", cores);
        root.put("libraries", libs);
        FileIo.write(file, Json.write(root));
    }
}
