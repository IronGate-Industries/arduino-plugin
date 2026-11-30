package irongate.arduino;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Plugin-wide settings: offline mode (feature 38), simulator command (feature 44), signing key (feature 45). */
public final class Settings {
    private final Path file;
    private boolean offline;
    private String simulatorCommand = "";
    private String signingKey = "";

    public Settings(Path file) {
        this.file = file;
        load();
    }

    public synchronized boolean offline() { return offline; }

    public synchronized void setOffline(boolean on) throws IOException {
        offline = on;
        save();
    }

    public synchronized String simulatorCommand() { return simulatorCommand; }

    public synchronized void setSimulatorCommand(String cmd) throws IOException {
        simulatorCommand = cmd == null ? "" : cmd.strip();
        save();
    }

    public synchronized String signingKey() { return signingKey; }

    public synchronized void setSigningKey(String key) throws IOException {
        signingKey = key == null ? "" : key.strip();
        save();
    }

    private void save() throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("offline", offline);
        m.put("simulatorCommand", simulatorCommand);
        m.put("signingKey", signingKey);
        FileIo.write(file, Json.write(m));
    }

    private void load() {
        try {
            String text = FileIo.readIfExists(file);
            if (text == null) return;
            if (Json.parse(text) instanceof Map<?, ?> m) {
                offline = "true".equals(Json.str(m, "offline", "false"));
                simulatorCommand = Json.str(m, "simulatorCommand", "");
                signingKey = Json.str(m, "signingKey", "");
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Could not read " + file + ": " + e.getMessage());
        }
    }
}
