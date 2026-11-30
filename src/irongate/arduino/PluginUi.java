package irongate.arduino;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * Drives the plugin's panels inside IronC's terminal area. Each panel takes typed lines. In the serial panel a
 * line that does not start with "/" is sent to the selected port; other panels take only commands. Long work
 * runs on worker threads and reports back to its panel. The build tool "flash" is used from IronC run configurations.
 */
final class PluginUi {
    static final String BOARDS = "boards";
    static final String SERIAL = "serial";
    static final String BUILD = "build";
    static final String HISTORY = "history";
    static final String TESTS = "tests";
    static final String FLASH_TOOL = "flash";

    static final String HELP_BOARDS = """
            Boards & Flash commands:
              boards                      list connected boards
              nick <port> <name>          name a board
              fqbn <port> <fqbn>          set a board type, for example arduino:avr:uno
              add <port> <file>           add a board to the plan (.ino is compiled, other files are flashed as they are)
              remove <port>               remove a board from the plan
              clear                       empty the plan
              plan                        show the plan
              flash                       flash the plan
              retry                       flash only the boards that failed last time
              help                        this list
            """;
    static final String HELP_SERIAL = """
            Serial output: type a line to send it to the selected port (add /hex to send hex bytes).
              /open <port> [baud]   open a monitor      /close <port>   close it
              /use <port>           choose the port     /ports          list open monitors
              /hex on|off           send input as hex   /find <text>    search the log
              /export <file>        save the log        /clear          clear the log
              /plot                 open the live Serial Plotter
            """;
    static final String HELP_BUILD = """
            Build commands:
              /compile <file.ino> <fqbn>     compile a sketch
              /cores                         installed board cores
              /libs                          installed libraries
              /core install <spec>           install a board core
              /lib install <spec>            install a library
            """;
    static final String HELP_HISTORY = """
            History commands:
              /list                        recent builds
              /reflash <id> <port>         flash an old build to a board (checks the saved checksum)
            """;
    static final String HELP_TESTS = """
            Tests: /hil flashes the plan and watches each board for PASS or FAIL lines.
            """;

    private final App app;
    private final Rpc rpc;
    private final SerialPlotWindow plotter;
    private final ExecutorService work = Executors.newCachedThreadPool(r -> daemon(r, "arduino-work"));
    private final ExecutorService serialOut = new java.util.concurrent.ThreadPoolExecutor(
            1, 1, 0, java.util.concurrent.TimeUnit.MILLISECONDS,
            new java.util.concurrent.ArrayBlockingQueue<>(512), r -> daemon(r, "arduino-serial-out"),
            new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    private final List<Flash.Assignment> plan = Collections.synchronizedList(new ArrayList<>());
    private List<Flash.Result> lastResults = List.of();
    private String selectedPort;
    private boolean sendHex;

    PluginUi(App app, Rpc rpc) {
        this.app = app;
        this.rpc = rpc;
        this.plotter = new SerialPlotWindow(app.plot);
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    /** Creates the panels and the build tool, and starts routing serial lines. */
    void start() {
        panel(BOARDS, "Boards & Flash");
        panel(SERIAL, "Serial output");
        panel(BUILD, "Build");
        panel(HISTORY, "History");
        panel(TESTS, "Tests");
        call("registerBuildTool", params("id", FLASH_TOOL, "name", "Arduino: compile and flash"));
        app.lineListener = line -> serialOut.execute(() -> write(SERIAL, LogStore.format(line) + "\n"));
        write(BOARDS, HELP_BOARDS);
        write(SERIAL, HELP_SERIAL);
        write(BUILD, HELP_BUILD);
        write(HISTORY, HELP_HISTORY);
        write(TESTS, HELP_TESTS);
    }

    void close() {
        app.lineListener = null;
        app.hub.closeAll();
        plotter.close();
        work.shutdownNow();
        serialOut.shutdownNow();
    }

    /** Requests from IronC: panelInput (typed lines) and buildRequested (an IronC run configuration). */
    void onRequest(String method, Map<?, ?> params) {
        if ("panelInput".equals(method)) {
            String id = text(params, "id");
            String line = text(params, "text").strip();
            work.execute(() -> runSafely(id, () -> command(id, line)));
        } else if ("buildRequested".equals(method)) {
            work.execute(() -> runBuildTool(params));
        }
    }

    private interface Action {
        void run() throws Exception;
    }

    private void runSafely(String panel, Action action) {
        try {
            action.run();
        } catch (Exception e) {
            write(panel, "Error: " + e.getMessage() + "\n");
        }
    }

    private void command(String panel, String line) throws Exception {
        if (line.isEmpty()) return;
        switch (panel) {
            case BOARDS -> boardsCommand(line);
            case SERIAL -> serialCommand(line);
            case BUILD -> buildCommand(line);
            case HISTORY -> historyCommand(line);
            case TESTS -> testsCommand(line);
            default -> { }
        }
    }

    // ---- Boards & Flash ----

    private void boardsCommand(String line) throws Exception {
        String[] p = line.split("\\s+", 3);
        switch (p[0].toLowerCase()) {
            case "help" -> write(BOARDS, HELP_BOARDS);
            case "boards" -> printBoards();
            case "nick" -> {
                need(p, 3, "nick <port> <name>");
                Boards.Port port = port(p[1]);
                app.devices.setNickname(port.deviceKey(), p[2]);
                write(BOARDS, "Named " + p[1] + " \"" + p[2] + "\"\n");
            }
            case "fqbn" -> {
                need(p, 3, "fqbn <port> <fqbn>");
                Boards.Port port = port(p[1]);
                app.devices.setFqbn(port.deviceKey(), p[2]);
                write(BOARDS, "Board type for " + p[1] + " is " + p[2] + "\n");
            }
            case "add" -> {
                need(p, 3, "add <port> <file>");
                addToPlan(p[1], Path.of(p[2]).toAbsolutePath().normalize());
            }
            case "remove" -> {
                need(p, 2, "remove <port>");
                synchronized (plan) {
                    plan.removeIf(a -> a.address().equals(p[1]));
                }
                write(BOARDS, "Removed " + p[1] + " from the plan\n");
            }
            case "clear" -> {
                plan.clear();
                write(BOARDS, "The plan is empty\n");
            }
            case "plan" -> write(BOARDS, plan.isEmpty() ? "The plan is empty\n" : Flash.preview(snapshot()) + "\n");
            case "flash" -> flashPlan(snapshot(), false);
            case "retry" -> flashPlan(List.of(), true);
            default -> write(BOARDS, "Unknown command. Type help.\n");
        }
    }

    private void printBoards() throws Exception {
        List<Boards.Port> ports = app.watch.list();
        if (ports.isEmpty()) {
            write(BOARDS, "No boards found. Plug one in, then type boards again.\n");
            return;
        }
        StringBuilder out = new StringBuilder();
        for (Boards.Port port : ports) {
            String fqbn = app.devices.fqbnFor(port);
            out.append(port.address()).append("  ")
                    .append(app.devices.nameFor(port)).append("  ")
                    .append(fqbn == null ? "(no board type)" : fqbn).append("  serial ")
                    .append(port.serialNumber() == null ? "-" : port.serialNumber()).append('\n');
        }
        write(BOARDS, out.toString());
    }

    private void addToPlan(String address, Path file) throws Exception {
        Boards.Port port = port(address);
        String fqbn = app.devices.fqbnFor(port);
        if (fqbn == null) fqbn = port.suggestedFqbn();
        if (fqbn == null) throw new IllegalArgumentException("Set the board type first: fqbn " + address + " <fqbn>");
        if (!Files.isRegularFile(file)) throw new IllegalArgumentException("File not found: " + file);
        boolean sketch = file.getFileName().toString().endsWith(".ino");
        Flash.Assignment a = new Flash.Assignment(port.deviceKey(), app.devices.nameFor(port), address, fqbn,
                sketch ? Flash.Source.SKETCH : Flash.Source.PREBUILT, file);
        synchronized (plan) {
            plan.removeIf(x -> x.address().equals(address));
            plan.add(a);
        }
        write(BOARDS, address + " added: " + (sketch ? "compile " : "flash ") + file.getFileName() + "\n");
    }

    private void flashPlan(List<Flash.Assignment> assignments, boolean retry) throws Exception {
        List<Flash.Assignment> targets = assignments;
        if (retry) {
            List<Flash.Result> failed = lastResults.stream().filter(r -> !r.ok()).toList();
            if (failed.isEmpty()) {
                write(BOARDS, "Nothing failed last time.\n");
                return;
            }
            targets = failed.stream().map(Flash.Result::assignment).toList();
        }
        if (targets.isEmpty()) {
            write(BOARDS, "The plan is empty. Add boards first.\n");
            return;
        }
        Flash.validate(targets);
        List<Flash.Result> results = retry
                ? app.flasher.retryFailed(lastResults, 2, progress(BOARDS), chooser())
                : app.flasher.flash(targets, 2, false, progress(BOARDS), chooser());
        lastResults = results;
        long failed = results.stream().filter(r -> !r.ok()).count();
        write(BOARDS, (results.size() - failed) + " of " + results.size() + " board(s) flashed"
                + (failed == 0 ? "\n" : ", " + failed + " failed. Fix them and type retry.\n"));
    }

    private Flasher.Progress progress(String panel) {
        return (a, state, detail) -> write(panel, a.address() + "  " + a.name() + "  " + state
                + (detail == null || detail.isBlank() ? "" : "  " + detail) + "\n");
    }

    private PortWatch.Chooser chooser() {
        return candidates -> {
            Boards.Port pick = candidates.get(0);
            write(BOARDS, "More than one board could be the one just flashed. Using " + pick.address()
                    + ". Name the boards to tell them apart.\n");
            return pick;
        };
    }

    // ---- Serial output ----

    private void serialCommand(String line) throws IOException {
        if (!line.startsWith("/")) {
            sendToSelected(line);
            return;
        }
        String[] p = line.substring(1).strip().split("\\s+", 3);
        switch (p[0].toLowerCase()) {
            case "help" -> write(SERIAL, HELP_SERIAL);
            case "plot" -> plotter.show();
            case "open" -> {
                need(p, 2, "/open <port> [baud]");
                Boards.Port port = port(p[1]);
                int baud = p.length > 2 ? Integer.parseInt(p[2].strip()) : app.devices.device(port.deviceKey()).baud;
                app.hub.open(p[1], app.devices.nameFor(port), baud);
                synchronized (this) {
                    selectedPort = p[1];
                }
                write(SERIAL, "Opened " + p[1] + " at " + baud + " baud\n");
            }
            case "close" -> {
                need(p, 2, "/close <port>");
                app.hub.close(p[1]);
                write(SERIAL, "Closed " + p[1] + "\n");
            }
            case "use" -> {
                need(p, 2, "/use <port>");
                synchronized (this) {
                    selectedPort = p[1];
                }
                write(SERIAL, "Sending to " + p[1] + "\n");
            }
            case "ports" -> {
                StringBuilder out = new StringBuilder();
                for (SerialSession s : app.hub.sessions()) {
                    out.append(s.address()).append("  ").append(s.label()).append("  ").append(s.baud())
                            .append(" baud  ").append(s.running() ? "running" : "stopped").append('\n');
                }
                write(SERIAL, out.length() == 0 ? "No monitors are open\n" : out.toString());
            }
            case "hex" -> {
                need(p, 2, "/hex on|off");
                synchronized (this) {
                    sendHex = p[1].equalsIgnoreCase("on");
                }
                write(SERIAL, "Hex sending " + (sendHex ? "on" : "off") + "\n");
            }
            case "find" -> {
                String needle = p.length > 1 ? line.substring(line.indexOf(p[1])) : "";
                StringBuilder out = new StringBuilder();
                for (LogStore.Line l : LogStore.filter(app.logs.all(), null, needle)) {
                    out.append(LogStore.format(l)).append('\n');
                }
                write(SERIAL, out.length() == 0 ? "No matches\n" : out.toString());
            }
            case "export" -> {
                need(p, 2, "/export <file>");
                LogStore.export(Path.of(p[1]).toAbsolutePath(), app.logs.all());
                write(SERIAL, "Saved the log to " + p[1] + "\n");
            }
            case "clear" -> {
                app.logs.clear();
                call("clearPanel", params("id", SERIAL));
            }
            default -> write(SERIAL, "Unknown command. Type /help.\n");
        }
    }

    private void sendToSelected(String text) throws IOException {
        String address;
        boolean hex;
        synchronized (this) {
            address = selectedPort;
            hex = sendHex;
        }
        if (address == null) {
            write(SERIAL, "Pick a port first with /open <port> or /use <port>.\n");
            return;
        }
        SerialSession session = app.hub.sessions().stream().filter(s -> s.address().equals(address)).findFirst().orElse(null);
        if (session == null) {
            write(SERIAL, address + " is not open. Use /open " + address + ".\n");
            return;
        }
        byte[] bytes = hex ? SerialSession.parseHex(text) : (text + "\n").getBytes(StandardCharsets.UTF_8);
        session.send(bytes);
    }

    // ---- Build ----

    private void buildCommand(String line) throws Exception {
        String[] p = line.split("\\s+", 3);
        switch (p[0].toLowerCase()) {
            case "help" -> write(BUILD, HELP_BUILD);
            case "compile" -> {
                need(p, 3, "/compile <file.ino> <fqbn>");
                compile(Path.of(p[1]).toAbsolutePath(), p[2]);
            }
            case "cores" -> write(BUILD, app.libraries.coreList().stdout());
            case "libs" -> write(BUILD, app.libraries.libList().stdout());
            case "core" -> {
                need(p, 3, "/core install <spec>");
                if (!"install".equals(p[1])) throw new IllegalArgumentException("Use /core install <spec>");
                write(BUILD, app.libraries.installCore(p[2]).summary() + "\n");
            }
            case "lib" -> {
                need(p, 3, "/lib install <spec>");
                if (!"install".equals(p[1])) throw new IllegalArgumentException("Use /lib install <spec>");
                write(BUILD, app.libraries.installLibrary(p[2]).summary() + "\n");
            }
            default -> write(BUILD, "Unknown command. Type /help.\n");
        }
    }

    /** Compiles a sketch and reports usage and diagnostics. Returns true when the build succeeded. */
    private boolean compile(Path sketch, String fqbn) throws Exception {
        Path build = app.dataDir.resolve("builds").resolve("manual");
        Cli.Result r = app.cli.run(List.of("compile", "-b", fqbn, "--build-path", build.toString(),
                sketch.getParent().toString()), Duration.ofMinutes(15));
        String all = r.stdout() + "\n" + r.stderr();
        BuildReport.Usage usage = BuildReport.usage(all);
        StringBuilder out = new StringBuilder((r.ok() ? "Compile OK" : "Compile FAILED") + " for " + fqbn + "\n");
        if (usage.flashUsed() >= 0) out.append("Flash: ").append(usage.flashUsed()).append(" of ").append(usage.flashMax()).append(" bytes\n");
        if (usage.ramUsed() >= 0) out.append("RAM: ").append(usage.ramUsed()).append(" of ").append(usage.ramMax()).append(" bytes\n");
        for (BuildReport.Diagnostic d : BuildReport.diagnostics(all)) out.append(d.format()).append('\n');
        if (!r.ok()) out.append(r.summary()).append('\n');
        write(BUILD, out.toString());
        return r.ok();
    }

    // ---- History ----

    private void historyCommand(String line) throws Exception {
        String[] p = line.split("\\s+", 3);
        switch (p[0].toLowerCase()) {
            case "help" -> write(HISTORY, HELP_HISTORY);
            case "list" -> {
                StringBuilder out = new StringBuilder();
                for (History.Entry e : app.history.list()) {
                    out.append(e.id()).append("  ").append(History.timeOf(e)).append("  ").append(e.fqbn())
                            .append("  ").append(e.sketch()).append('\n');
                }
                write(HISTORY, out.length() == 0 ? "No builds yet\n" : out.toString());
            }
            case "reflash" -> {
                need(p, 3, "/reflash <id> <port>");
                History.Entry entry = app.history.list().stream().filter(e -> e.id().equals(p[1])).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("No build with id " + p[1]));
                Boards.Port port = port(p[2]);
                Flash.Assignment a = new Flash.Assignment(port.deviceKey(), app.devices.nameFor(port), p[2],
                        entry.fqbn(), Flash.Source.PREBUILT, app.history.verifiedFileOf(entry));
                flashPlan(List.of(a), false);
            }
            default -> write(HISTORY, "Unknown command. Type /help.\n");
        }
    }

    // ---- Tests ----

    private void testsCommand(String line) throws Exception {
        if (!line.equals("/hil")) {
            write(TESTS, line.equals("help") ? HELP_TESTS : "Type /hil to run the hardware tests.\n");
            return;
        }
        List<Flash.Assignment> targets = snapshot();
        if (targets.isEmpty()) {
            write(TESTS, "The plan is empty. Add boards on the Boards & Flash tab first.\n");
            return;
        }
        List<HilTests.Verdict> verdicts = HilTests.run(targets, app.flasher, app.cli, chooser(), "PASS", "FAIL",
                Duration.ofSeconds(60), 2, progress(TESTS));
        StringBuilder out = new StringBuilder();
        for (HilTests.Verdict v : verdicts) out.append(v.address()).append("  ").append(v.result()).append("  ").append(v.evidence()).append('\n');
        Path file = app.dataDir.resolve("hil-results.json");
        HilTests.save(file, verdicts);
        write(TESTS, out.append("Saved to ").append(file).append('\n').toString());
    }

    // ---- Build tool for IronC run configurations ----

    private void runBuildTool(Map<?, ?> params) {
        String buildId = text(params, "buildId");
        String action = text(params, "action");
        boolean ok = false;
        String message;
        try {
            Path root = Path.of(text(params, "projectRoot"));
            if ("build".equals(action)) {
                Path sketch = findSketch(root);
                if (sketch == null) throw new IllegalStateException("No .ino sketch in " + root);
                Boards.Port port = firstKnownPort();
                String fqbn = port == null ? null : fqbnOf(port);
                if (fqbn == null) throw new IllegalStateException("Connect a board and set its board type on the Boards & Flash tab.");
                ok = compile(sketch, fqbn);
                message = ok ? "Compiled for " + fqbn : "Compile failed. See the Build tab.";
            } else if ("run".equals(action)) {
                List<Flash.Assignment> targets = snapshot();
                if (targets.isEmpty()) throw new IllegalStateException("Add boards and firmware in Boards & Flash before running.");
                Flash.validate(targets);
                List<Flash.Result> results = app.flasher.flash(targets, 2, false, progress(BOARDS), chooser());
                lastResults = results;
                long failed = results.stream().filter(r -> !r.ok()).count();
                ok = failed == 0;
                message = (results.size() - failed) + " of " + results.size() + " board(s) flashed"
                        + (ok ? "" : ", " + failed + " failed. See the Boards & Flash tab.");
            } else {
                throw new IllegalArgumentException("Unsupported Arduino build action.");
            }
        } catch (Exception e) {
            ok = false;
            message = String.valueOf(e.getMessage());
        }
        call("finishBuild", params("buildId", buildId, "ok", ok, "message", message));
    }

    private static Path findSketch(Path root) throws IOException {
        try (Stream<Path> s = Files.list(root)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".ino")).sorted().findFirst().orElse(null);
        }
    }

    private String fqbnOf(Boards.Port port) {
        String fqbn = app.devices.fqbnFor(port);
        return fqbn != null ? fqbn : port.suggestedFqbn();
    }

    private Boards.Port firstKnownPort() throws IOException {
        for (Boards.Port port : app.watch.list()) {
            if (fqbnOf(port) != null) return port;
        }
        return null;
    }

    // ---- Helpers ----

    private Boards.Port port(String address) throws IOException {
        for (Boards.Port port : app.watch.list()) {
            if (port.address().equals(address)) return port;
        }
        throw new IllegalArgumentException("No board on " + address + ". Type boards to see what is connected.");
    }

    private List<Flash.Assignment> snapshot() {
        synchronized (plan) {
            return new ArrayList<>(plan);
        }
    }

    private static void need(String[] p, int count, String usage) {
        if (p.length < count) throw new IllegalArgumentException("Usage: " + usage);
    }

    private static String text(Map<?, ?> params, String key) {
        return params != null && params.get(key) instanceof String s ? s : "";
    }

    private void panel(String id, String title) {
        call("createPanel", params("id", id, "title", title));
    }

    private void write(String panel, String text) {
        call("appendPanel", params("id", panel, "text", text));
    }

    private void call(String method, Map<String, Object> params) {
        try {
            rpc.call(method, params);
        } catch (Rpc.RpcException e) {
            System.err.println(method + ": " + e.getMessage());
        }
    }

    private static Map<String, Object> params(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) m.put((String) keyValues[i], keyValues[i + 1]);
        return m;
    }
}
