package irongate.arduino;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Serial triggers (feature 33): when a received line matches a pattern, run an action (send a line or raise a notice). */
public final class Triggers {
    public record Rule(String name, Pattern pattern, String sendOnMatch, boolean raise) {}

    private final List<Rule> rules = new ArrayList<>();

    /** Adds a rule. The pattern is a Java regex, matched with find(). */
    public void add(String name, String regex, String sendOnMatch, boolean raise) {
        rules.add(new Rule(name, Pattern.compile(regex), sendOnMatch, raise));
    }

    public void clear() {
        rules.clear();
    }

    public List<Rule> rules() {
        return List.copyOf(rules);
    }

    /** Called for each received line. Returns the names of rules that fired. */
    public List<String> onLine(String line, Consumer<String> send, Consumer<String> notify) {
        List<String> fired = new ArrayList<>();
        for (Rule r : rules) {
            if (!r.pattern().matcher(line).find()) continue;
            fired.add(r.name());
            if (r.sendOnMatch() != null && !r.sendOnMatch().isEmpty() && send != null) send.accept(r.sendOnMatch());
            if (r.raise() && notify != null) notify.accept(r.name() + ": " + line);
        }
        return fired;
    }
}
