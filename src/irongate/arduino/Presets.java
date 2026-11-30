package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Saved board-to-firmware assignments (feature 50). Ports are not saved: a preset is matched to boards
 * by device key (serial number), so it still works after the boards reconnect on other ports.
 */
public final class Presets {
    public record Entry(String deviceKey, String name, String fqbn, Flash.Source source, String path) {}

    public record Resolved(List<Flash.Assignment> assignments, List<String> missing) {}

    private final Path file;
    private final Map<String, List<Entry>> presets = new LinkedHashMap<>();

    public Presets(Path file) {
        this.file = file;
        load();
    }

    public synchronized List<String> names() { return new ArrayList<>(presets.keySet()); }

    public synchronized List<Entry> get(String name) {
        List<Entry> e = presets.get(name);
        return e == null ? List.of() : List.copyOf(e);
    }

    public synchronized void save(String name, List<Flash.Assignment> plan) throws IOException {
        List<Entry> list = new ArrayList<>();
        for (Flash.Assignment a : plan) {
            list.add(new Entry(a.deviceKey(), a.name(), a.fqbn(), a.source(), a.path().toAbsolutePath().toString()));
        }
        presets.put(name.strip(), list);
        write();
    }

    public synchronized void delete(String name) throws IOException {
        if (presets.remove(name) != null) write();
    }

    /** Matches entries to connected boards by device key. Entries with no connected board are reported. */
    public static Resolved resolve(List<Entry> entries, List<Boards.Port> connected) {
        List<Flash.Assignment> out = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (Entry e : entries) {
            Boards.Port match = null;
            for (Boards.Port p : connected) if (p.deviceKey().equals(e.deviceKey())) match = p;
            if (match == null) {
                missing.add(e.name() + " (" + e.deviceKey() + ")");
                continue;
            }
            out.add(new Flash.Assignment(e.deviceKey(), e.name(), match.address(), e.fqbn(), e.source(), Path.of(e.path())));
        }
        return new Resolved(out, missing);
    }

    private void write() throws IOException {
        Map<String, Object> root = new LinkedHashMap<>();
        for (Map.Entry<String, List<Entry>> p : presets.entrySet()) {
            List<Object> list = new ArrayList<>();
            for (Entry e : p.getValue()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("deviceKey", e.deviceKey());
                m.put("name", e.name());
                m.put("fqbn", e.fqbn());
                m.put("source", e.source().name());
                m.put("path", e.path());
                list.add(m);
            }
            root.put(p.getKey(), list);
        }
        FileIo.write(file, Json.write(root));
    }

    private void load() {
        try {
            String text = FileIo.readIfExists(file);
            if (text == null) return;
            if (Json.parse(text) instanceof Map<?, ?> root) {
                for (Map.Entry<?, ?> p : root.entrySet()) {
                    List<Entry> list = new ArrayList<>();
                    for (Object o : Json.list(Map.of("x", p.getValue()), "x")) {
                        if (o instanceof Map<?, ?> m) {
                            Flash.Source src = "PREBUILT".equals(Json.str(m, "source")) ? Flash.Source.PREBUILT : Flash.Source.SKETCH;
                            list.add(new Entry(Json.str(m, "deviceKey", ""), Json.str(m, "name", ""), Json.str(m, "fqbn", ""),
                                    src, Json.str(m, "path", "")));
                        }
                    }
                    presets.put(String.valueOf(p.getKey()), list);
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Could not read " + file + ": " + e.getMessage());
        }
    }
}
