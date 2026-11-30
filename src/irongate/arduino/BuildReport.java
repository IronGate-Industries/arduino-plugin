package irongate.arduino;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads arduino-cli compile output: memory usage and compiler diagnostics. */
public final class BuildReport {
    /** Values are -1 when the output did not report them. */
    public record Usage(long flashUsed, long flashMax, long ramUsed, long ramMax) {
        public static final Usage NONE = new Usage(-1, -1, -1, -1);
    }

    public record Diagnostic(String file, int line, int column, String kind, String message) {
        public String format() {
            return file + ":" + line + (column > 0 ? ":" + column : "") + ": " + kind + ": " + message;
        }
    }

    private static final Pattern FLASH = Pattern.compile(
            "Sketch uses (\\d+) bytes \\(\\d+%\\) of program storage space\\. Maximum is (\\d+) bytes");
    private static final Pattern RAM = Pattern.compile(
            "Global variables use (\\d+) bytes \\(\\d+%\\) of dynamic memory[^\\n]*");
    private static final Pattern RAM_MAX = Pattern.compile("Maximum is (\\d+) bytes");
    private static final Pattern DIAG = Pattern.compile(
            "^(.+?\\.(?:ino|cpp|cc|cxx|c|h|hpp)):(\\d+)(?::(\\d+))?: (fatal error|error|warning|note): (.*)$",
            Pattern.MULTILINE);

    private BuildReport() {}

    public static Usage usage(String output) {
        long fu = -1;
        long fm = -1;
        long ru = -1;
        long rm = -1;
        Matcher f = FLASH.matcher(output);
        if (f.find()) {
            fu = Long.parseLong(f.group(1));
            fm = Long.parseLong(f.group(2));
        }
        Matcher r = RAM.matcher(output);
        if (r.find()) {
            ru = Long.parseLong(r.group(1));
            Matcher mx = RAM_MAX.matcher(r.group(0));
            if (mx.find()) rm = Long.parseLong(mx.group(1));
        }
        return new Usage(fu, fm, ru, rm);
    }

    public static List<Diagnostic> diagnostics(String output) {
        List<Diagnostic> out = new ArrayList<>();
        Matcher m = DIAG.matcher(output);
        while (m.find()) {
            int col = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
            out.add(new Diagnostic(m.group(1), Integer.parseInt(m.group(2)), col, m.group(4), m.group(5).strip()));
        }
        return out;
    }
}
