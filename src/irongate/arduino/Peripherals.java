package irongate.arduino;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Peripheral configurations (feature 30). A line reads: TYPE name key=value ...
 * Types: UART (rx, tx, port, baud), SPI (sck, miso, mosi, ss), I2C (sda, scl), PWM (pin), ADC (pin).
 */
public final class Peripherals {
    public record Config(String type, String name, Map<String, String> values) {}

    private Peripherals() {}

    public static Config parseLine(String line) {
        String[] parts = line.strip().split("\\s+");
        if (parts.length < 2) throw new IllegalArgumentException("Expected: TYPE name key=value ... (got: " + line + ")");
        Map<String, String> values = new LinkedHashMap<>();
        for (int i = 2; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            if (eq <= 0) throw new IllegalArgumentException("Expected key=value, got " + parts[i]);
            values.put(parts[i].substring(0, eq).toLowerCase(), parts[i].substring(eq + 1));
        }
        return new Config(parts[0].toUpperCase(), parts[1], values);
    }

    /** Pin uses for the checker. Each peripheral pin becomes one use owned by the peripheral's name. */
    public static List<PinCheck.Use> uses(List<Config> configs) {
        List<PinCheck.Use> out = new ArrayList<>();
        for (Config c : configs) {
            switch (c.type()) {
                case "UART" -> { add(out, c.values().get("rx"), "UART", c.name()); add(out, c.values().get("tx"), "UART", c.name()); }
                case "SPI" -> { for (String k : List.of("sck", "miso", "mosi", "ss")) add(out, c.values().get(k), "SPI", c.name()); }
                case "I2C" -> { add(out, c.values().get("sda"), "I2C", c.name()); add(out, c.values().get("scl"), "I2C", c.name()); }
                case "PWM" -> add(out, c.values().get("pin"), "PWM", c.name());
                case "ADC" -> add(out, c.values().get("pin"), "ADC", c.name());
                default -> throw new IllegalArgumentException("Unknown peripheral type " + c.type());
            }
        }
        return out;
    }

    private static void add(List<PinCheck.Use> out, String pin, String fn, String owner) {
        if (pin != null && !pin.isBlank()) out.add(new PinCheck.Use(pin, fn, owner));
    }

    /** Arduino setup() lines that start each peripheral. */
    public static String setupCode(List<Config> configs) {
        StringBuilder b = new StringBuilder();
        for (Config c : configs) {
            b.append("  // ").append(c.type()).append(' ').append(c.name()).append('\n');
            switch (c.type()) {
                case "UART" -> b.append("  ").append(c.values().getOrDefault("port", "Serial")).append(".begin(")
                        .append(c.values().getOrDefault("baud", "9600")).append(");\n");
                case "SPI" -> b.append("  SPI.begin();\n");
                case "I2C" -> b.append("  Wire.begin();\n");
                case "PWM" -> b.append("  pinMode(").append(c.values().get("pin")).append(", OUTPUT);\n");
                case "ADC" -> b.append("  pinMode(").append(c.values().get("pin")).append(", INPUT);\n");
                default -> { }
            }
        }
        return b.toString();
    }
}
