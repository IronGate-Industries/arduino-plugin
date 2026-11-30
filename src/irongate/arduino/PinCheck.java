package irongate.arduino;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Checks pin uses against a board's pin map: capability, duplicate use, and bus pins used as GPIO. */
public final class PinCheck {
    /** One pin used for one function by one owner (a peripheral or a plain GPIO). */
    public record Use(String pin, String function, String owner) {}

    public record Issue(String severity, String pin, String message) {
        public String format() { return severity + " " + pin + ": " + message; }
    }

    /** Function name to the pin capability it needs. */
    static final Map<String, String> NEEDS = Map.of(
            "PWM", "PWM", "ADC", "ADC", "INT", "INT", "UART", "UART",
            "SPI", "SPI", "I2C", "I2C", "GPIO", "DIGITAL");

    private PinCheck() {}

    public static List<Issue> check(BoardSpecs.Spec spec, List<Use> uses) {
        List<Issue> issues = new ArrayList<>();
        Map<String, List<Use>> byPin = new LinkedHashMap<>();
        for (Use u : uses) {
            BoardSpecs.Pin pin = spec.pin(u.pin());
            String cap = NEEDS.get(u.function().toUpperCase());
            if (pin == null) {
                issues.add(new Issue("error", u.pin(), "no pin with this name on " + spec.name()));
                continue;
            }
            if (cap == null) {
                issues.add(new Issue("error", u.pin(), "unknown function " + u.function()));
                continue;
            }
            if (!pin.has(cap)) {
                issues.add(new Issue("error", u.pin(), u.owner() + " needs " + u.function()
                        + ", which " + u.pin() + " cannot do on " + spec.name()));
            }
            byPin.computeIfAbsent(pin.name(), k -> new ArrayList<>()).add(u);
        }
        for (Map.Entry<String, List<Use>> e : byPin.entrySet()) {
            List<Use> list = e.getValue();
            if (list.size() > 1) {
                boolean sharedBus = list.stream().allMatch(u -> u.function().equalsIgnoreCase("SPI")
                        || u.function().equalsIgnoreCase("I2C"));
                String fn = list.get(0).function();
                boolean sameBus = list.stream().allMatch(u -> u.function().equalsIgnoreCase(fn));
                if (!(sharedBus && sameBus)) {
                    StringBuilder who = new StringBuilder();
                    for (Use u : list) who.append(who.length() > 0 ? ", " : "").append(u.owner()).append(" (").append(u.function()).append(')');
                    issues.add(new Issue("error", e.getKey(), "used more than once: " + who));
                }
            }
            BoardSpecs.Pin pin = spec.pin(e.getKey());
            boolean gpio = list.stream().anyMatch(u -> u.function().equalsIgnoreCase("GPIO"));
            if (gpio && pin != null && (pin.has("SPI") || pin.has("I2C") || pin.has("UART"))) {
                issues.add(new Issue("warning", e.getKey(), "used as GPIO, but this pin is also a bus pin ("
                        + (pin.notes().isBlank() ? "SPI/I2C/UART" : pin.notes()) + ")"));
            }
        }
        return issues;
    }
}
