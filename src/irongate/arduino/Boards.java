package irongate.arduino;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Reads arduino-cli board list output into ports and the board types each port could be. */
public final class Boards {
    private Boards() {}

    public record Candidate(String name, String fqbn) {}

    public record Port(String address, String protocol, String label, String vid, String pid,
                       String serialNumber, List<Candidate> candidates) {
        /** Stable key for a physical board: its serial number when it has one, else its port. */
        public String deviceKey() {
            return serialNumber != null && !serialNumber.isBlank() ? "sn:" + serialNumber : "addr:" + address;
        }

        public String boardName() {
            return candidates.isEmpty() ? "Unknown board" : candidates.get(0).name();
        }

        public String suggestedFqbn() {
            return candidates.isEmpty() ? null : candidates.get(0).fqbn();
        }
    }

    /**
     * Accepts "detected_ports" (each with a nested "port") and the flat "ports" shape of the
     * discovery spec. The exact CLI output is not verified here; see the README.
     */
    public static List<Port> parse(String json) {
        List<Port> out = new ArrayList<>();
        if (json == null || json.isBlank()) return out;
        Object root = Json.parse(json);
        if (!(root instanceof Map<?, ?> rootMap)) return out;
        List<?> entries = Json.list(rootMap, "detected_ports");
        if (entries.isEmpty()) entries = Json.list(rootMap, "ports");
        for (Object o : entries) {
            if (!(o instanceof Map<?, ?> entry)) continue;
            Map<?, ?> port = entry;
            if (entry.get("port") instanceof Map<?, ?> nested) port = nested;
            String address = Json.str(port, "address");
            if (address == null || address.isBlank()) continue;
            Map<?, ?> props = Json.map(port, "properties");
            List<Candidate> candidates = new ArrayList<>();
            for (Object b : Json.list(entry, "matching_boards")) {
                if (b instanceof Map<?, ?> bm && Json.str(bm, "fqbn") != null) {
                    candidates.add(new Candidate(Json.str(bm, "name", "Board"), Json.str(bm, "fqbn")));
                }
            }
            out.add(new Port(address,
                    Json.str(port, "protocol", "serial"),
                    Json.str(port, "label", address),
                    Json.str(props, "vid"),
                    Json.str(props, "pid"),
                    Json.str(props, "serialNumber"),
                    List.copyOf(candidates)));
        }
        return out;
    }
}
