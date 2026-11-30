package irongate.arduino;

import java.util.ArrayList;
import java.util.List;

/**
 * Frame decoding for the serial monitor (feature 31). A frame is a byte string with a start byte, a length byte,
 * payload, and a checksum byte (XOR or sum of the bytes before it). Hex text in the monitor is parsed to bytes first.
 * The frame layout is configurable; this is a generic decoder, not a specific protocol.
 */
public final class ProtocolDecoder {
    public record Frame(int offset, byte[] raw, boolean checksumOk, String detail) {
        public String hex() {
            StringBuilder b = new StringBuilder();
            for (byte x : raw) b.append(String.format("%02X ", x & 0xff));
            return b.toString().strip();
        }
    }

    public enum Checksum { XOR, SUM8 }

    private final int startByte;
    private final Checksum checksum;

    public ProtocolDecoder(int startByte, Checksum checksum) {
        this.startByte = startByte;
        this.checksum = checksum;
    }

    /** Parses "0A 03 FF 10" or "0A03FF10" into bytes. Non-hex characters other than spaces make it fail. */
    public static byte[] parseHex(String text) {
        String s = text.replaceAll("\\s+", "");
        if (s.length() % 2 != 0 || !s.matches("[0-9a-fA-F]*")) throw new IllegalArgumentException("Not hex bytes: " + text);
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    /** Finds frames in a byte buffer. Layout: start, length (payload size), payload, checksum over start..payload. */
    public List<Frame> decode(byte[] data) {
        List<Frame> out = new ArrayList<>();
        int i = 0;
        while (i < data.length) {
            if ((data[i] & 0xff) != startByte) {
                i++;
                continue;
            }
            if (i + 2 >= data.length) break;
            int len = data[i + 1] & 0xff;
            int end = i + 2 + len + 1;
            if (end > data.length) break;
            int sum = 0;
            int xor = 0;
            for (int k = i; k < end - 1; k++) {
                sum = (sum + (data[k] & 0xff)) & 0xff;
                xor ^= data[k] & 0xff;
            }
            int got = data[end - 1] & 0xff;
            int want = checksum == Checksum.XOR ? xor : sum;
            byte[] raw = java.util.Arrays.copyOfRange(data, i, end);
            out.add(new Frame(i, raw, got == want,
                    "payload " + len + " bytes, checksum " + (got == want ? "ok" : String.format("bad (got %02X, want %02X)", got, want))));
            i = end;
        }
        return out;
    }
}
