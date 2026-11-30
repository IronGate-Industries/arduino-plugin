package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Board specs and pin maps, from data/boards.json. Custom boards (feature 39) are read from
 * cli-data/custom-boards.json and override built-in entries with the same FQBN.
 * Pin data is hand-entered and must be checked against your board's datasheet.
 */
public final class BoardSpecs {
    public record Pin(String name, int number, Set<String> caps, String notes) {
        public boolean has(String cap) { return caps.contains(cap); }
    }

    public record Spec(String fqbn, String name, String mcu, String programmer, int clockMHz, int flashKB,
                       int ramBytes, double voltage, List<String> interfaces, List<Pin> pins) {
        public Pin pin(String name) {
            for (Pin p : pins) if (p.name().equalsIgnoreCase(name)) return p;
            return null;
        }
    }

    private final Map<String, Spec> byFqbn = new LinkedHashMap<>();

    private BoardSpecs() {}

    /** Loads files in order. Later files override earlier boards with the same FQBN. */
    public static BoardSpecs load(Path... files) throws IOException {
        BoardSpecs specs = new BoardSpecs();
        for (Path f : files) {
            if (f == null || !Files.isRegularFile(f)) continue;
            specs.addAll(Files.readString(f));
        }
        return specs;
    }

    public static BoardSpecs parse(String json) {
        BoardSpecs specs = new BoardSpecs();
        specs.addAll(json);
        return specs;
    }

    private void addAll(String json) {
        Object root = Json.parse(json);
        if (!(root instanceof Map<?, ?> m)) return;
        for (Object o : Json.list(m, "boards")) {
            if (!(o instanceof Map<?, ?> b)) continue;
            Spec s = readSpec(b);
            if (s != null) byFqbn.put(s.fqbn(), s);
        }
    }

    private static Spec readSpec(Map<?, ?> b) {
        String fqbn = Json.str(b, "fqbn");
        if (fqbn == null) return null;
        List<Pin> pins = new ArrayList<>();
        for (Object po : Json.list(b, "pins")) {
            if (!(po instanceof Map<?, ?> pm)) continue;
            Set<String> caps = new TreeSet<>();
            for (Object c : Json.list(pm, "caps")) caps.add(String.valueOf(c));
            int number = pm.get("number") instanceof Number n ? n.intValue() : -1;
            pins.add(new Pin(Json.str(pm, "name", "?"), number, caps, Json.str(pm, "notes", "")));
        }
        List<String> ifs = new ArrayList<>();
        for (Object i : Json.list(b, "interfaces")) ifs.add(String.valueOf(i));
        return new Spec(fqbn, Json.str(b, "name", fqbn), Json.str(b, "mcu", ""), Json.str(b, "programmer", ""),
                num(b, "clockMHz"), num(b, "flashKB"), num(b, "ramBytes"),
                b.get("voltage") instanceof Number v ? v.doubleValue() : 0.0, ifs, List.copyOf(pins));
    }

    private static int num(Map<?, ?> m, String key) {
        return m.get(key) instanceof Number n ? n.intValue() : 0;
    }

    /** Exact FQBN, or the base board (first three parts) when options such as cpu=... are appended. */
    public Optional<Spec> find(String fqbn) {
        if (fqbn == null) return Optional.empty();
        Spec exact = byFqbn.get(fqbn);
        if (exact != null) return Optional.of(exact);
        String[] parts = fqbn.split(":");
        if (parts.length >= 3) return Optional.ofNullable(byFqbn.get(parts[0] + ":" + parts[1] + ":" + parts[2]));
        return Optional.empty();
    }

    public Collection<Spec> all() {
        return byFqbn.values();
    }
}
