package irongate.arduino;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Intel HEX reading and writing, used for EEPROM images (.eep) and readback comparisons (features 25, 29). */
public final class IntelHex {
    private IntelHex() {}

    /** Address to byte. Handles extended linear (type 04) and segment (type 02) address records. */
    public static TreeMap<Integer, Integer> parse(String text) {
        TreeMap<Integer, Integer> data = new TreeMap<>();
        int base = 0;
        for (String raw : text.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty()) continue;
            if (!line.startsWith(":") || line.length() < 11) throw new IllegalArgumentException("Not an Intel HEX line: " + line);
            byte[] b = bytes(line.substring(1));
            int count = b[0] & 0xff;
            int addr = ((b[1] & 0xff) << 8) | (b[2] & 0xff);
            int type = b[3] & 0xff;
            int sum = 0;
            for (byte x : b) sum += x & 0xff;
            if ((sum & 0xff) != 0) throw new IllegalArgumentException("Checksum error: " + line);
            if (type == 0x00) {
                for (int i = 0; i < count; i++) data.put(base + addr + i, b[4 + i] & 0xff);
            } else if (type == 0x04) {
                base = ((b[4] & 0xff) << 8 | (b[5] & 0xff)) << 16;
            } else if (type == 0x02) {
                base = ((b[4] & 0xff) << 8 | (b[5] & 0xff)) << 4;
            } else if (type == 0x01) {
                break;
            }
        }
        return data;
    }

    private static byte[] bytes(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    /** Standard output: 16 bytes per record, extended address records when addresses pass 64 KB. */
    public static String write(Map<Integer, Integer> data) {
        StringBuilder out = new StringBuilder();
        int currentHigh = -1;
        List<Integer> addrs = new ArrayList<>(data.keySet());
        for (int i = 0; i < addrs.size(); ) {
            int start = addrs.get(i);
            int high = start >>> 16;
            if (high != currentHigh) {
                record(out, 0, 0x04, new int[]{(high >> 8) & 0xff, high & 0xff});
                currentHigh = high;
            }
            List<Integer> chunk = new ArrayList<>();
            int j = i;
            while (j < addrs.size() && chunk.size() < 16 && addrs.get(j) == start + chunk.size() && (addrs.get(j) >>> 16) == high) {
                chunk.add(data.get(addrs.get(j)));
                j++;
            }
            int[] payload = new int[chunk.size()];
            for (int k = 0; k < payload.length; k++) payload[k] = chunk.get(k);
            record(out, start & 0xffff, 0x00, payload);
            i = j;
        }
        record(out, 0, 0x01, new int[0]);
        return out.toString();
    }

    private static void record(StringBuilder out, int addr, int type, int[] data) {
        int sum = data.length + ((addr >> 8) & 0xff) + (addr & 0xff) + type;
        StringBuilder line = new StringBuilder(":");
        line.append(String.format("%02X%04X%02X", data.length, addr, type));
        for (int d : data) {
            line.append(String.format("%02X", d));
            sum += d;
        }
        line.append(String.format("%02X", (-sum) & 0xff));
        out.append(line).append('\n');
    }
}
