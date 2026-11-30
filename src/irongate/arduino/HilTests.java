package irongate.arduino;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Hardware-in-the-loop: flash test firmware to every board, then watch each board's serial output
 * for a pass or fail marker. Each board gets PASS, FAIL, TIMEOUT or ERROR.
 */
public final class HilTests {
    public record Verdict(Instant time, String device, String address, String result, String evidence) {}

    private HilTests() {}

    public static List<Verdict> run(List<Flash.Assignment> plan, Flasher flasher, Cli cli, PortWatch.Chooser chooser,
                                    String passMarker, String failMarker, Duration timeout, int concurrency,
                                    Flasher.Progress progress) throws InterruptedException, IOException {
        List<Flash.Result> flashed = flasher.flash(plan, concurrency, false, progress, chooser);
        List<Verdict> verdicts = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, flashed.size()));
        try {
            List<Future<Verdict>> futures = new ArrayList<>();
            for (Flash.Result r : flashed) {
                if (!r.ok()) {
                    verdicts.add(new Verdict(Instant.now(), r.assignment().name(), r.address(), "ERROR", r.detail()));
                    continue;
                }
                futures.add(pool.submit(() -> watch(r, cli, passMarker, failMarker, timeout)));
            }
            for (Future<Verdict> f : futures) {
                try {
                    verdicts.add(f.get());
                } catch (ExecutionException e) {
                    verdicts.add(new Verdict(Instant.now(), "?", "?", "ERROR",
                            String.valueOf(e.getCause() == null ? e.getMessage() : e.getCause().getMessage())));
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return verdicts;
    }

    private static Verdict watch(Flash.Result r, Cli cli, String passMarker, String failMarker, Duration timeout)
            throws InterruptedException {
        LinkedBlockingQueue<LogStore.Line> lines = new LinkedBlockingQueue<>();
        SerialSession session = new SerialSession(cli, r.address(), r.assignment().name(), 115200, lines::add);
        String device = r.assignment().name();
        try {
            session.start();
        } catch (IOException e) {
            return new Verdict(Instant.now(), device, r.address(), "ERROR", "monitor: " + e.getMessage());
        }
        try {
            long deadline = System.nanoTime() + timeout.toNanos();
            while (System.nanoTime() < deadline) {
                LogStore.Line line = lines.poll(100, TimeUnit.MILLISECONDS);
                if (line == null || line.sent()) continue;
                if (failMarker != null && !failMarker.isBlank() && line.text().contains(failMarker)) {
                    return new Verdict(Instant.now(), device, r.address(), "FAIL", line.text());
                }
                if (passMarker != null && !passMarker.isBlank() && line.text().contains(passMarker)) {
                    return new Verdict(Instant.now(), device, r.address(), "PASS", line.text());
                }
            }
            return new Verdict(Instant.now(), device, r.address(), "TIMEOUT", "no marker within " + timeout.toSeconds() + " s");
        } finally {
            session.stop();
        }
    }

    /** Writes results as a JSON file, one entry per board. */
    public static void save(java.nio.file.Path file, List<Verdict> verdicts) throws IOException {
        List<Object> list = new ArrayList<>();
        for (Verdict v : verdicts) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("time", v.time().toString());
            m.put("device", v.device());
            m.put("address", v.address());
            m.put("result", v.result());
            m.put("evidence", v.evidence());
            list.add(m);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("results", list);
        FileIo.write(file, Json.write(root));
    }
}
