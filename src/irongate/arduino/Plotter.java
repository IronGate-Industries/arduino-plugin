package irongate.arduino;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns monitor lines into numeric series. "temp:23.5 hum=40" gives two series. A line of only numbers
 * ("1.2, 3.4") gives series v0, v1, and so on. Each series includes the board label and port to separate identical boards.
 */
public final class Plotter {
    public record Sample(Instant time, String series, double value) {}

    private static final Pattern NAMED = Pattern.compile(
            "([A-Za-z_][A-Za-z0-9_]{0,63})\\s*[:=]\\s*([+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?)(?=$|[,\\s])");
    private static final int MAX_SERIES = 32;

    private Plotter() {}

    public static List<Sample> parse(LogStore.Line line) {
        List<Sample> out = new ArrayList<>();
        if (line.sent() || line.error() || line.text().length() > 8192) return out;
        String prefix = line.label() + " [" + line.address() + "].";
        Matcher m = NAMED.matcher(line.text());
        while (out.size() < MAX_SERIES && m.find()) {
            double value = Double.parseDouble(m.group(2));
            if (Double.isFinite(value)) out.add(new Sample(line.time(), prefix + m.group(1), value));
        }
        if (!out.isEmpty()) return out;
        String[] parts = line.text().strip().split("[,\\s]+");
        if (parts.length > MAX_SERIES) return List.of();
        for (int i = 0; i < parts.length; i++) {
            try {
                double value = Double.parseDouble(parts[i]);
                if (!Double.isFinite(value)) return List.of();
                out.add(new Sample(line.time(), prefix + "v" + i, value));
            } catch (NumberFormatException e) {
                return new ArrayList<>();
            }
        }
        return out;
    }

    /** Recent points per series. */
    public static final class Model {
        private static final int MAX_POINTS = 2000;
        private final Map<String, ArrayDeque<Sample>> series = new LinkedHashMap<>();

        public synchronized void add(List<Sample> samples) {
            for (Sample s : samples) {
                if (!Double.isFinite(s.value())) continue;
                if (!series.containsKey(s.series()) && series.size() >= MAX_SERIES) continue;
                ArrayDeque<Sample> q = series.computeIfAbsent(s.series(), k -> new ArrayDeque<>());
                if (q.size() >= MAX_POINTS) q.pollFirst();
                q.addLast(s);
            }
        }

        public synchronized Map<String, List<Double>> snapshot() {
            Map<String, List<Double>> out = new LinkedHashMap<>();
            for (var entry : series.entrySet()) {
                out.put(entry.getKey(), entry.getValue().stream().map(Sample::value).toList());
            }
            return out;
        }

        synchronized Map<String, List<Sample>> samples() {
            Map<String, List<Sample>> out = new LinkedHashMap<>();
            series.forEach((name, points) -> out.put(name, List.copyOf(points)));
            return out;
        }

        public synchronized void clear() { series.clear(); }
    }
}
