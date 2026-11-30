package irongate.arduino;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Owns the open monitors. Flashing pauses only the target board's monitor and reopens it on its
 * (possibly new) port with the same settings. Other monitors keep running.
 */
public final class SerialHub {
    public record Settings(String label, int baud) {}

    private final Cli cli;
    private final Consumer<LogStore.Line> sink;
    private final Map<String, SerialSession> sessions = new LinkedHashMap<>();

    public SerialHub(Cli cli, Consumer<LogStore.Line> sink) {
        this.cli = cli;
        this.sink = sink;
    }

    public synchronized SerialSession open(String address, String label, int baud) throws IOException {
        SerialSession existing = sessions.remove(address);
        if (existing != null) existing.stop();
        SerialSession s = new SerialSession(cli, address, label, baud, sink);
        s.start();
        sessions.put(address, s);
        return s;
    }

    public synchronized void close(String address) {
        SerialSession s = sessions.remove(address);
        if (s != null) s.stop();
    }

    /** Stops the monitor on this port and returns its settings, or null if none was open. */
    public synchronized Settings pause(String address) {
        SerialSession s = sessions.remove(address);
        if (s == null) return null;
        s.stop();
        return new Settings(s.label(), s.baud());
    }

    public synchronized void resume(String address, Settings settings) {
        if (settings == null) return;
        try {
            open(address, settings.label(), settings.baud());
        } catch (IOException e) {
            sink.accept(new LogStore.Line(Instant.now(), "IronC", address,
                    "Could not reopen monitor: " + e.getMessage(), false, true));
        }
    }

    public synchronized List<SerialSession> sessions() {
        return new ArrayList<>(sessions.values());
    }

    public synchronized void closeAll() {
        for (SerialSession s : sessions.values()) s.stop();
        sessions.clear();
    }
}
