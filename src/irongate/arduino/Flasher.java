package irongate.arduino;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Builds each sketch once, uploads to every board with a concurrency limit, and tracks boards that reset to a new port. */
public final class Flasher {
    public interface Progress {
        void update(Flash.Assignment a, String state, String detail);
    }

    private final Cli cli;
    private final PortWatch watch;
    private final SerialHub hub;
    private final DeviceStore devices;
    private final History history;
    private final Path buildRoot;
    private final Map<Flash.BuildKey, Path> builds = new HashMap<>();

    public Flasher(Cli cli, PortWatch watch, SerialHub hub, DeviceStore devices, History history, Path buildRoot) {
        this.cli = cli;
        this.watch = watch;
        this.hub = hub;
        this.devices = devices;
        this.history = history;
        this.buildRoot = buildRoot;
    }

    /**
     * Flashes the plan. Each sketch build runs once. With reuseBuilds, builds from earlier runs in this
     * session are reused, which is how a retry avoids recompiling.
     */
    public List<Flash.Result> flash(List<Flash.Assignment> plan, int concurrency, boolean reuseBuilds,
                                    Progress progress, PortWatch.Chooser chooser) throws InterruptedException {
        Flash.validate(plan);
        Map<Flash.BuildKey, Path> dirs = new HashMap<>();
        Map<Flash.BuildKey, String> buildErrors = new HashMap<>();
        for (Map.Entry<Flash.BuildKey, List<Flash.Assignment>> e : Flash.buildGroups(plan).entrySet()) {
            Flash.BuildKey key = e.getKey();
            for (Flash.Assignment a : e.getValue()) {
                progress.update(a, "building", "compiling once for " + e.getValue().size() + " board(s)");
            }
            if (reuseBuilds && builds.containsKey(key)) {
                dirs.put(key, builds.get(key));
                continue;
            }
            Path dir = buildRoot.resolve(Flash.buildDirName(key));
            try {
                Cli.Result r = cli.run(List.of("compile", "-b", key.fqbn(), "--build-path", dir.toString(),
                        key.sketch().getParent().toString()), Duration.ofMinutes(15));
                if (r.ok()) {
                    dirs.put(key, dir);
                    builds.put(key, dir);
                } else {
                    buildErrors.put(key, compileFailure(r));
                }
            } catch (IOException ex) {
                buildErrors.put(key, ex.getMessage());
            }
        }

        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, concurrency));
        List<Future<Flash.Result>> futures = new ArrayList<>();
        try {
            for (Flash.Assignment a : plan) {
                Callable<Flash.Result> job = () -> upload(a, dirs, buildErrors, progress, chooser);
                futures.add(pool.submit(job));
            }
            List<Flash.Result> results = new ArrayList<>();
            for (int i = 0; i < futures.size(); i++) {
                Flash.Assignment a = plan.get(i);
                try {
                    results.add(futures.get(i).get());
                } catch (ExecutionException ex) {
                    String msg = ex.getCause() == null ? ex.getMessage() : ex.getCause().getMessage();
                    progress.update(a, "failed", msg);
                    results.add(new Flash.Result(a, false, a.address(), msg));
                }
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    /** Re-runs only the boards that failed in an earlier result set, reusing their builds. */
    public List<Flash.Result> retryFailed(List<Flash.Result> previous, int concurrency, Progress progress,
                                          PortWatch.Chooser chooser) throws InterruptedException {
        List<Flash.Assignment> failed = new ArrayList<>();
        for (Flash.Result r : previous) {
            if (!r.ok()) failed.add(r.assignment());
        }
        return flash(failed, concurrency, true, progress, chooser);
    }

    private Flash.Result upload(Flash.Assignment a, Map<Flash.BuildKey, Path> dirs,
                                Map<Flash.BuildKey, String> buildErrors, Progress progress,
                                PortWatch.Chooser chooser) {
        Path input;
        Path firmware;
        if (a.source() == Flash.Source.SKETCH) {
            Flash.BuildKey key = new Flash.BuildKey(a.fqbn(), a.path().toAbsolutePath().normalize());
            if (buildErrors.containsKey(key)) {
                return fail(a, a.address(), "build failed: " + buildErrors.get(key), progress);
            }
            input = dirs.get(key);
            try {
                firmware = Flash.findFirmware(input);
            } catch (IOException e) {
                return fail(a, a.address(), e.getMessage(), progress);
            }
            if (firmware == null) return fail(a, a.address(), "build produced no firmware file", progress);
        } else {
            input = a.path();
            firmware = a.path();
        }

        String address = a.address();
        SerialHub.Settings monitor = null;
        try {
            progress.update(a, "uploading", "pausing serial monitor");
            monitor = hub.pause(address);
            PortWatch.DeviceRef ref = identify(a);
            List<String> args = new ArrayList<>(List.of("upload", "-p", address, "-b", a.fqbn()));
            args.add(a.source() == Flash.Source.SKETCH ? "--input-dir" : "--input-file");
            args.add(input.toString());
            Cli.Result r = cli.run(args, Duration.ofMinutes(5));
            if (!r.ok()) return fail(a, address, "upload failed: " + r.summary(), progress);

            progress.update(a, "waiting", "waiting for the board to reconnect");
            Boards.Port after = watch.waitFor(ref, Duration.ofSeconds(20), chooser);
            if (after == null) {
                return fail(a, address, "uploaded, but the board did not come back on a port", progress);
            }
            address = after.address();
            devices.rememberAddress(a.deviceKey(), address);
            try {
                history.record(firmware, a.fqbn(), a.path().toAbsolutePath().getParent().getFileName().toString(),
                        a.deviceKey());
            } catch (IOException e) {
                System.err.println("Could not save firmware history: " + e.getMessage());
            }
            progress.update(a, "done", "uploaded to " + address);
            return new Flash.Result(a, true, address, "uploaded");
        } catch (IOException e) {
            return fail(a, address, e.getMessage(), progress);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return fail(a, address, "interrupted", progress);
        } finally {
            if (monitor != null) hub.resume(address, monitor);
        }
    }

    /** Reads the board's current serial and VID/PID before upload, so it can be found again. */
    private PortWatch.DeviceRef identify(Flash.Assignment a) throws IOException {
        for (Boards.Port p : watch.list()) {
            if (p.address().equals(a.address())) {
                return new PortWatch.DeviceRef(p.serialNumber(), p.vid(), p.pid(), a.address());
            }
        }
        return new PortWatch.DeviceRef(null, null, null, a.address());
    }

    private static Flash.Result fail(Flash.Assignment a, String address, String detail, Progress progress) {
        progress.update(a, "failed", detail);
        return new Flash.Result(a, false, address, detail);
    }

    private static String compileFailure(Cli.Result r) {
        List<BuildReport.Diagnostic> diags = BuildReport.diagnostics(r.stdout() + "\n" + r.stderr());
        if (diags.isEmpty()) return r.summary();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(3, diags.size()); i++) {
            if (i > 0) b.append('\n');
            b.append(diags.get(i).format());
        }
        return b.toString();
    }
}
