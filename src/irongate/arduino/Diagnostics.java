package irongate.arduino;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** USB connection checks (feature 49). Rules are heuristics; they explain likely causes, they do not prove them. */
public final class Diagnostics {
    private Diagnostics() {}

    public static List<String> report(List<Boards.Port> ports, boolean linux) {
        List<String> out = new ArrayList<>();
        if (ports.isEmpty()) {
            out.add("No serial ports found. Use a data cable (some are charge-only), try another USB port, and check the driver.");
            return out;
        }
        Map<String, Integer> serials = new HashMap<>();
        for (Boards.Port p : ports) {
            if (p.serialNumber() != null && !p.serialNumber().isBlank()) serials.merge(p.serialNumber(), 1, Integer::sum);
        }
        for (Boards.Port p : ports) {
            String vid = p.vid() == null ? "" : p.vid().toLowerCase();
            if (p.candidates().isEmpty()) {
                if (vid.equals("0x2341") || vid.equals("0x2a03")) {
                    out.add(p.address() + ": Arduino USB ID but the board type is not recognized. It may be in bootloader mode "
                            + "(press reset once, or double-tap reset on some boards), or its board core is not installed.");
                } else {
                    out.add(p.address() + ": board not recognized. Set the board type manually.");
                }
            }
            switch (vid) {
                case "0x1a86" -> out.add(p.address() + ": CH340 USB-serial chip. On Windows and macOS it may need the CH340 driver.");
                case "0x10c4" -> out.add(p.address() + ": CP210x USB-serial chip. Some systems need the Silicon Labs driver.");
                case "0x0403" -> out.add(p.address() + ": FTDI USB-serial chip. Some systems need the FTDI driver.");
                default -> { }
            }
            if (p.serialNumber() == null || p.serialNumber().isBlank()) {
                out.add(p.address() + ": no serial number reported, so this board cannot be tracked across port changes.");
            } else if (serials.get(p.serialNumber()) > 1) {
                out.add(p.address() + ": another port reports the same serial number " + p.serialNumber()
                        + ". Identify the boards manually.");
            }
            if (linux && p.address().startsWith("/dev/")) {
                Path dev = Path.of(p.address());
                if (Files.exists(dev) && !Files.isWritable(dev)) {
                    out.add(p.address() + ": no write permission. Add your user to the dialout group "
                            + "(sudo usermod -aG dialout $USER), then log out and back in.");
                }
            }
        }
        if (out.isEmpty()) out.add("No problems found in " + ports.size() + " port(s).");
        return out;
    }
}
