package irongate.arduino;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Combined, timestamped serial output from every monitor, with search and export. */
public final class LogStore {
    /** One line from a monitor. label is the board's name, address is its port. */
    public record Line(Instant time, String label, String address, String text, boolean sent, boolean error) {}

    private static final int CAPACITY = 50_000;
    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault());

    private final ArrayDeque<Line> lines = new ArrayDeque<>();
    private long version;

    public synchronized void add(Line line) {
        if (lines.size() >= CAPACITY) lines.pollFirst();
        lines.addLast(line);
        version++;
    }

    public synchronized long version() { return version; }

    public synchronized List<Line> all() { return new ArrayList<>(lines); }

    public synchronized void clear() {
        lines.clear();
        version++;
    }

    /** Lines for one board label (null for all) whose text contains the search (blank for all). */
    public static List<Line> filter(List<Line> source, String label, String search) {
        String needle = search == null ? "" : search.strip().toLowerCase(Locale.ROOT);
        List<Line> out = new ArrayList<>();
        for (Line l : source) {
            if (label != null && !label.equals(l.label())) continue;
            if (!needle.isEmpty() && !l.text().toLowerCase(Locale.ROOT).contains(needle)) continue;
            out.add(l);
        }
        return out;
    }

    public static String format(Line l) {
        return TS.format(l.time()) + " [" + l.label() + "] " + (l.sent() ? "> " : "") + l.text();
    }

    public static void export(Path file, List<Line> items) throws IOException {
        StringBuilder b = new StringBuilder();
        for (Line l : items) b.append(format(l)).append('\n');
        FileIo.write(file, b.toString());
    }
}
