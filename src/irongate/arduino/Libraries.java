package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Board cores and libraries through the CLI, with per-project version pins in arduino-project.json. */
public final class Libraries {
    /** cores: "arduino:avr" to "1.8.6". libraries: "Servo" to "1.2.1". */
    public record Pins(Map<String, String> cores, Map<String, String> libraries) {}

    private static final Pattern INCLUDE = Pattern.compile("#include\\s*[<\"]([^>\"]+)[>\"]");

    private final Cli cli;

    public Libraries(Cli cli) {
        this.cli = cli;
    }

    public Cli.Result coreList() throws IOException { return cli.run(List.of("core", "list"), Duration.ofMinutes(2)); }

    public Cli.Result libList() throws IOException { return cli.run(List.of("lib", "list"), Duration.ofMinutes(2)); }

    /** spec is "arduino:avr" or "arduino:avr@1.8.6". */
    public Cli.Result installCore(String spec) throws IOException {
        return cli.run(List.of("core", "install", spec), Duration.ofMinutes(15));
    }

    /** spec is "Servo" or "Servo@1.2.1". */
    public Cli.Result installLibrary(String spec) throws IOException {
        return cli.run(List.of("lib", "install", spec), Duration.ofMinutes(10));
    }

    public static Pins readPins(Path sketchDir) throws IOException {
        Map<String, String> cores = new LinkedHashMap<>();
        Map<String, String> libs = new LinkedHashMap<>();
        String text = FileIo.readIfExists(sketchDir.resolve("arduino-project.json"));
        if (text == null) return new Pins(cores, libs);
        Object root = Json.parse(text);
        if (root instanceof Map<?, ?> m) {
            readStringMap(m, "cores", cores);
            readStringMap(m, "libraries", libs);
        }
        return new Pins(cores, libs);
    }

    private static void readStringMap(Map<?, ?> root, String key, Map<String, String> into) {
        if (root.get(key) instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) into.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
        }
    }

    public static void writePins(Path sketchDir, Pins pins) throws IOException {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("cores", pins.cores());
        root.put("libraries", pins.libraries());
        FileIo.write(sketchDir.resolve("arduino-project.json"), Json.write(root));
    }

    /** Installs every pinned core and library at its pinned version. Returns one line per item. */
    public List<String> applyPins(Path sketchDir) throws IOException {
        Pins pins = readPins(sketchDir);
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, String> e : pins.cores().entrySet()) {
            Cli.Result r = installCore(e.getKey() + "@" + e.getValue());
            lines.add((r.ok() ? "core ok   " : "core FAIL ") + e.getKey() + "@" + e.getValue()
                    + (r.ok() ? "" : ": " + r.summary()));
        }
        for (Map.Entry<String, String> e : pins.libraries().entrySet()) {
            Cli.Result r = installLibrary(e.getKey() + "@" + e.getValue());
            lines.add((r.ok() ? "lib ok    " : "lib FAIL  ") + e.getKey() + "@" + e.getValue()
                    + (r.ok() ? "" : ": " + r.summary()));
        }
        if (lines.isEmpty()) lines.add("No pins in arduino-project.json yet.");
        return lines;
    }

    /** Header names the sketch's source files include, such as "Servo.h". */
    public static Set<String> includes(Path sketchDir) throws IOException {
        Set<String> out = new LinkedHashSet<>();
        try (Stream<Path> files = Files.walk(sketchDir, 3)) {
            for (Path p : files.filter(Files::isRegularFile).toList()) {
                String name = p.getFileName().toString().toLowerCase();
                if (!(name.endsWith(".ino") || name.endsWith(".cpp") || name.endsWith(".c")
                        || name.endsWith(".h") || name.endsWith(".hpp"))) continue;
                Matcher m = INCLUDE.matcher(Files.readString(p));
                while (m.find()) out.add(m.group(1));
            }
        }
        return out;
    }
}
