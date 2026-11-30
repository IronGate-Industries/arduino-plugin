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
 * ("1.2, 3.4") gives series v0, v1, and so on. Each series is named board.signal.
 */
public final class Plotter {
    public record Sample(Instant time, String series, double value) {}

    private static final Pattern NAMED = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)\\s*[:=]\\s*(-?\\d+(?:\\.\\d+)?)");

    private Plotter() {}

    public static List<Sample> parse(LogStore.Line line) {
        List<Sample> out = new ArrayList<>();
        if (line.sent() || line.error()) return out;
        Matcher m = NAMED.matcher(line.text());
        while (m.find()) {
            out.add(new Sample(line.time(), line.label() + "." + m.group(1), Double.parseDouble(m.group(2))));
        }
        if (!out.isEmpty()) return out;
        String[] parts = line.text().strip().split("[,\\s]+");
        for (int i = 0; i < parts.length; i++) {
            try {
                out.add(new Sample(line.time(), line.label() + ".v" + i, Double.parseDouble(parts[i])));
            } catch (NumberFormatException e) {
                return new ArrayList<>();
            }
        }
        return out;
    }

    /** Recent points per series. */
    public static final class Model {
        private static final int MAX_POINTS = 2000;
        private final Map<String, ArrayDeque<Double>> series = new LinkedHashMap<>();

        public synchronized void add(List<Sample> samples) {
            for (Sample s : samples) {
                ArrayDeque<Double> q = series.computeIfAbsent(s.series(), k -> new ArrayDeque<>());
                if (q.size() >= MAX_POINTS) q.pollFirst();
                q.addLast(s.value());
            }
        }

        public synchronized Map<String, List<Double>> snapshot() {
            Map<String, List<Double>> out = new LinkedHashMap<>();
            for (Map.Entry<String, ArrayDeque<Double>> e : series.entrySet()) out.put(e.getKey(), new ArrayList<>(e.getValue()));
            return out;
        }

        public synchronized void clear() { series.clear(); }
    }
}
