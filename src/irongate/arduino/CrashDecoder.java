package irongate.arduino;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns addresses from a crash dump into function and source locations with addr2line (feature 35). */
public final class CrashDecoder {
    public record Frame(String address, String function, String location) {
        public String format() {
            return address + "  " + function + "  " + location;
        }
    }

    private static final Pattern HEX = Pattern.compile("0x[0-9a-fA-F]+");

    private CrashDecoder() {}

    /** Every distinct hex address in the text, in order. */
    public static List<String> addresses(String text) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = HEX.matcher(text);
        while (m.find()) out.add(m.group().toLowerCase());
        return new ArrayList<>(out);
    }

    public static List<Frame> decode(Path addr2line, Path elf, List<String> addresses) throws IOException, InterruptedException {
        List<Frame> out = new ArrayList<>();
        if (addresses.isEmpty()) return out;
        List<String> cmd = new ArrayList<>(List.of(addr2line.toString(), "-f", "-C", "-e", elf.toString()));
        cmd.addAll(addresses);
        Process p = new ProcessBuilder(cmd).redirectErrorStream(false).start();
        p.getOutputStream().close();
        String text = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        if (p.waitFor() != 0) throw new IOException("addr2line failed");
        String[] lines = text.split("\\R");
        for (int i = 0; i + 1 < lines.length && out.size() < addresses.size(); i += 2) {
            int k = out.size();
            out.add(new Frame(addresses.get(k), lines[i], lines[i + 1]));
        }
        return out;
    }
}
