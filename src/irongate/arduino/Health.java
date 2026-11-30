package irongate.arduino;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Device health (feature 34). Firmware that prints lines like "HB uptime=1234 temp=41.5 errors=0" is parsed
 * into the latest values per device. Ranges can be set to flag values outside them.
 */
public final class Health {
    public record Reading(String key, double value, String raw) {}

    public record Limit(String key, Double min, Double max) {
        public boolean violated(double v) {
            return (min != null && v < min) || (max != null && v > max);
        }
    }

    private final Map<String, Map<String, Double>> latest = new LinkedHashMap<>();
    private final Map<String, Long> lastSeen = new LinkedHashMap<>();
    private final List<Limit> limits = new ArrayList<>();

    public void setLimit(String key, Double min, Double max) {
        limits.removeIf(l -> l.key().equals(key));
        limits.add(new Limit(key, min, max));
    }

    /** Parses one line. Returns true if it was a heartbeat line for this device. */
    public boolean onLine(String deviceKey, String line, long nowMs) {
        String s = line.strip();
        if (!s.startsWith("HB ") && !s.equals("HB")) return false;
        Map<String, Double> values = latest.computeIfAbsent(deviceKey, k -> new LinkedHashMap<>());
        for (String token : s.substring(2).strip().split("\\s+")) {
            int eq = token.indexOf('=');
            if (eq <= 0) continue;
            try {
                values.put(token.substring(0, eq), Double.parseDouble(token.substring(eq + 1)));
            } catch (NumberFormatException ignored) {
                // Not a number; skip it.
            }
        }
        lastSeen.put(deviceKey, nowMs);
        return true;
    }

    /** Human-readable problems for one device: stale heartbeat, or values outside a limit. */
    public List<String> problems(String deviceKey, long nowMs, long staleAfterMs) {
        List<String> out = new ArrayList<>();
        Long seen = lastSeen.get(deviceKey);
        if (seen == null) {
            out.add("no heartbeat received");
            return out;
        }
        if (nowMs - seen > staleAfterMs) out.add("heartbeat is " + (nowMs - seen) / 1000 + " s old");
        Map<String, Double> values = latest.getOrDefault(deviceKey, Map.of());
        for (Limit l : limits) {
            Double v = values.get(l.key());
            if (v != null && l.violated(v)) out.add(l.key() + "=" + v + " is outside the allowed range");
        }
        return out;
    }

    public Map<String, Double> values(String deviceKey) {
        return Map.copyOf(latest.getOrDefault(deviceKey, Map.of()));
    }

    /** The dashboard rows: device, state, then each value. */
    public List<String> dashboard(List<String> deviceKeys, long nowMs, long staleAfterMs) {
        List<String> rows = new ArrayList<>();
        for (String key : deviceKeys) {
            List<String> p = problems(key, nowMs, staleAfterMs);
            String state = p.isEmpty() ? "OK" : String.join("; ", p);
            rows.add(key + "  " + state + "  " + values(key));
        }
        return rows;
    }
}
