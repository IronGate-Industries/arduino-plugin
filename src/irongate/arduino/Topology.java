package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Connections between a microcontroller and its peripherals (feature 22). Stored as topology.json. */
public final class Topology {
    public record Edge(String from, String to, String label) {}

    private final Path file;
    private final List<Edge> edges = new ArrayList<>();

    public Topology(Path file) {
        this.file = file;
        load();
    }

    public synchronized List<Edge> edges() { return List.copyOf(edges); }

    public synchronized void add(String from, String to, String label) throws IOException {
        edges.add(new Edge(from.strip(), to.strip(), label == null ? "" : label.strip()));
        save();
    }

    public synchronized void remove(int index) throws IOException {
        if (index >= 0 && index < edges.size()) {
            edges.remove(index);
            save();
        }
    }

    /** Node names in first-seen order. */
    public synchronized List<String> nodes() {
        List<String> out = new ArrayList<>();
        for (Edge e : edges) {
            if (!out.contains(e.from())) out.add(e.from());
            if (!out.contains(e.to())) out.add(e.to());
        }
        return out;
    }

    /** Positions from 0..1 on a circle. The first node sits in the centre and is the microcontroller. */
    public synchronized Map<String, double[]> layout() {
        List<String> nodes = nodes();
        Map<String, double[]> pos = new LinkedHashMap<>();
        if (nodes.isEmpty()) return pos;
        pos.put(nodes.get(0), new double[]{0.5, 0.5});
        int n = nodes.size() - 1;
        for (int i = 1; i < nodes.size(); i++) {
            double angle = 2 * Math.PI * (i - 1) / Math.max(1, n);
            pos.put(nodes.get(i), new double[]{0.5 + 0.38 * Math.cos(angle), 0.5 + 0.38 * Math.sin(angle)});
        }
        return pos;
    }

    private void save() throws IOException {
        List<Object> list = new ArrayList<>();
        for (Edge e : edges) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("from", e.from());
            m.put("to", e.to());
            m.put("label", e.label());
            list.add(m);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("edges", list);
        FileIo.write(file, Json.write(root));
    }

    private void load() {
        try {
            String text = FileIo.readIfExists(file);
            if (text == null) return;
            if (Json.parse(text) instanceof Map<?, ?> root) {
                for (Object o : Json.list(root, "edges")) {
                    if (o instanceof Map<?, ?> m) edges.add(new Edge(Json.str(m, "from", ""), Json.str(m, "to", ""), Json.str(m, "label", "")));
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Could not read " + file + ": " + e.getMessage());
        }
    }
}
