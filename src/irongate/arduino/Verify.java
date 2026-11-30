package irongate.arduino;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Compares an expected image with a readback image (feature 29). Used after a programmer reads the chip back. */
public final class Verify {
    private Verify() {}

    /** Returns up to limit differences. An empty list means the readback matches the expected image. */
    public static List<String> compare(Map<Integer, Integer> expected, Map<Integer, Integer> readback, int limit) {
        List<String> diffs = new ArrayList<>();
        TreeSet<Integer> all = new TreeSet<>(expected.keySet());
        all.addAll(readback.keySet());
        for (int addr : all) {
            Integer e = expected.get(addr);
            Integer r = readback.get(addr);
            if (e == null) continue;
            if (r == null) diffs.add(String.format("0x%04X: expected 0x%02X, not read back", addr, e));
            else if (!e.equals(r)) diffs.add(String.format("0x%04X: expected 0x%02X, read 0x%02X", addr, e, r));
            if (diffs.size() >= limit) break;
        }
        return diffs;
    }
}
