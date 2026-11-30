package irongate.arduino;

import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

/** Over-the-air upload to a network-connected board (feature 23). Not tested without a configured board. */
public final class Ota {
    private static final Pattern IP = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?");

    private Ota() {}

    public static boolean isNetwork(Boards.Port p) {
        return "network".equalsIgnoreCase(p.protocol()) || IP.matcher(p.address()).matches();
    }

    public static List<String> uploadArgs(String fqbn, String address, Path inputDir) {
        return List.of("upload", "-p", address, "-b", fqbn, "--input-dir", inputDir.toString());
    }
}
