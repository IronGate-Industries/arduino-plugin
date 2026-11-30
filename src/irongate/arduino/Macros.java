package irongate.arduino;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Serial command macros (feature 32): a named list of lines sent in order with a delay between them. */
public final class Macros {
    public record Step(String send, long delayMs) {}

    private final Map<String, List<Step>> macros = new LinkedHashMap<>();

    /** Format: name = line | line ; lines are separated by ';' and an optional "@ms" suffix sets the delay after the line. */
    public void define(String name, String body) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("A macro needs a name");
        List<Step> steps = new ArrayList<>();
        for (String part : body.split(";")) {
            String p = part.strip();
            if (p.isEmpty()) continue;
            long delay = 0;
            int at = p.lastIndexOf('@');
            if (at > 0 && p.substring(at + 1).strip().matches("\\d+")) {
                delay = Long.parseLong(p.substring(at + 1).strip());
                p = p.substring(0, at).strip();
            }
            steps.add(new Step(p, delay));
        }
        macros.put(name.strip(), steps);
    }

    public List<Step> get(String name) {
        return macros.get(name);
    }

    public Map<String, List<Step>> all() {
        return Map.copyOf(macros);
    }

    /** Runs a macro through a sender. Returns the number of lines sent. */
    public int run(String name, java.util.function.Consumer<String> send) throws InterruptedException {
        List<Step> steps = macros.get(name);
        if (steps == null) throw new IllegalArgumentException("No macro named " + name);
        int n = 0;
        for (Step s : steps) {
            send.accept(s.send());
            n++;
            if (s.delayMs() > 0) Thread.sleep(s.delayMs());
        }
        return n;
    }
}
