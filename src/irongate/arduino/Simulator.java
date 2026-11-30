package irongate.arduino;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Hardware simulator integration (feature 44). The user supplies a command template; {elf} and {hex} are replaced.
 * The simulator's own output is not interpreted, so this is partial: it launches the tool and captures output.
 */
public final class Simulator {
    private Simulator() {}

    public static List<String> command(String template, Path elf, Path hex) {
        String filled = template.replace("{elf}", elf == null ? "" : elf.toString())
                .replace("{hex}", hex == null ? "" : hex.toString());
        List<String> parts = new ArrayList<>();
        for (String p : filled.split("\\s+")) if (!p.isBlank()) parts.add(p);
        return parts;
    }

    public static Process start(String template, Path elf, Path hex, Path workDir) throws IOException {
        List<String> cmd = command(template, elf, hex);
        if (cmd.isEmpty()) throw new IOException("No simulator command is set");
        return new ProcessBuilder(cmd).directory(workDir.toFile()).redirectErrorStream(true).start();
    }
}
