package irongate.arduino;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Finds a board again after it resets or re-enumerates on a different port. */
public final class PortWatch {
    /** Picks one board when several could be the one. Return null to cancel. */
    public interface Chooser {
        Boards.Port choose(List<Boards.Port> candidates);
    }

    /** What we knew about the board before it reset. */
    public record DeviceRef(String serialNumber, String vid, String pid, String lastAddress) {}

    private final Cli cli;

    public PortWatch(Cli cli) {
        this.cli = cli;
    }

    public List<Boards.Port> list() throws IOException {
        Cli.Result r = cli.run(List.of("board", "list", "--format", "json"), Duration.ofSeconds(60));
        if (!r.ok()) throw new IOException("board list failed: " + r.summary());
        return Boards.parse(r.stdout());
    }

    /**
     * Waits for the board to show up again. One match is returned directly. Several matches go to the
     * chooser, so the user picks. No match before the timeout returns null.
     */
    public Boards.Port waitFor(DeviceRef ref, Duration timeout, Chooser chooser)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            List<Boards.Port> matches = new ArrayList<>();
            for (Boards.Port p : list()) {
                if (matches(p, ref)) matches.add(p);
            }
            if (matches.size() == 1) return matches.get(0);
            if (matches.size() > 1) return chooser == null ? null : chooser.choose(matches);
            if (System.nanoTime() >= deadline) return null;
            Thread.sleep(1000);
        }
    }

    public static boolean matches(Boards.Port p, DeviceRef ref) {
        if (ref.serialNumber() != null && !ref.serialNumber().isBlank()) {
            return ref.serialNumber().equals(p.serialNumber());
        }
        if (ref.vid() != null && ref.pid() != null && ref.vid().equals(p.vid()) && ref.pid().equals(p.pid())) {
            return true;
        }
        return ref.lastAddress() != null && ref.lastAddress().equals(p.address());
    }
}
