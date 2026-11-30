package irongate.arduino;

import java.util.ArrayList;
import java.util.List;

/** Parsers for GNU nm and size output, which avr-nm, arm-none-eabi-nm and host nm all produce. */
public final class Binutils {
    public record Symbol(long address, long size, char type, String name) {
        public boolean isCode() { return "TtWw".indexOf(type) >= 0; }

        public boolean isData() { return "DdBbRrGgSs".indexOf(type) >= 0; }
    }

    public record Section(String name, long size, long address) {}

    private Binutils() {}

    /** Input from "nm -S -C --size-sort" or "nm -C". Undefined symbols (no address) are skipped. */
    public static List<Symbol> parseNm(String text) {
        List<Symbol> out = new ArrayList<>();
        for (String line : text.split("\\R")) {
            String[] t = line.strip().split("\\s+");
            if (t.length < 3) continue;
            try {
                if (t.length >= 4 && t[2].length() == 1) {
                    long addr = Long.parseUnsignedLong(t[0], 16);
                    long size = Long.parseUnsignedLong(t[1], 16);
                    out.add(new Symbol(addr, size, t[2].charAt(0), String.join(" ", java.util.Arrays.copyOfRange(t, 3, t.length))));
                } else if (t[1].length() == 1) {
                    long addr = Long.parseUnsignedLong(t[0], 16);
                    out.add(new Symbol(addr, 0, t[1].charAt(0), String.join(" ", java.util.Arrays.copyOfRange(t, 2, t.length))));
                }
            } catch (NumberFormatException ignored) {
                // Not a symbol line (for example a file name header).
            }
        }
        return out;
    }

    /** Input from "size -A": section name, size, address rows. */
    public static List<Section> parseSize(String text) {
        List<Section> out = new ArrayList<>();
        for (String line : text.split("\\R")) {
            String[] t = line.strip().split("\\s+");
            if (t.length != 3) continue;
            try {
                out.add(new Section(t[0], Long.parseLong(t[1]), Long.parseLong(t[2])));
            } catch (NumberFormatException ignored) {
                // Header or summary row.
            }
        }
        return out;
    }
}
