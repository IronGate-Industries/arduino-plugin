package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * EEPROM inspection, edit and export (feature 25). The .eep file a build produces is the default image.
 * Reading from or writing to a chip uses avrdude from the board toolchain, which is not tested here.
 */
public final class Eeprom {
    private Eeprom() {}

    public static TreeMap<Integer, Integer> load(Path eepFile) throws IOException {
        return IntelHex.parse(Files.readString(eepFile));
    }

    /** Hex dump, 16 bytes per row. */
    public static List<String> dump(Map<Integer, Integer> image, int from, int length) {
        List<String> rows = new ArrayList<>();
        for (int row = from; row < from + length; row += 16) {
            StringBuilder b = new StringBuilder(String.format("%04X  ", row));
            StringBuilder ascii = new StringBuilder();
            for (int a = row; a < row + 16; a++) {
                Integer v = image.get(a);
                if (v == null) {
                    b.append("   ");
                    ascii.append(' ');
                } else {
                    b.append(String.format("%02X ", v));
                    ascii.append(v >= 0x20 && v < 0x7f ? (char) v.intValue() : '.');
                }
            }
            rows.add(b.append(" ").append(ascii).toString());
        }
        return rows;
    }

    public static void set(Map<Integer, Integer> image, int address, int value) {
        if (value < 0 || value > 0xff) throw new IllegalArgumentException("A byte is 0..255");
        image.put(address, value);
    }

    public static void export(Map<Integer, Integer> image, Path out) throws IOException {
        FileIo.write(out, IntelHex.write(image));
    }

    /** avrdude arguments that read the EEPROM into a file. Not tested here. */
    public static List<String> readArgs(String mcu, String programmer, String port, Path out) {
        return List.of("-p", mcu, "-c", programmer, "-P", port, "-U", "eeprom:r:" + out + ":i");
    }

    /** avrdude arguments that write an EEPROM hex file to the chip. Not tested here. */
    public static List<String> writeArgs(String mcu, String programmer, String port, Path hex) {
        return List.of("-p", mcu, "-c", programmer, "-P", port, "-U", "eeprom:w:" + hex + ":i");
    }

    /** avrdude arguments that read the flash back, for feature 29. Not tested here. */
    public static List<String> flashReadbackArgs(String mcu, String programmer, String port, Path out) {
        return List.of("-p", mcu, "-c", programmer, "-P", port, "-U", "flash:r:" + out + ":i");
    }
}
