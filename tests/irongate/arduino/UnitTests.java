package irongate.arduino;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Plain Java tests (no framework). Run with build.sh test from the repo root. */
public final class UnitTests {
    private static int failures;
    private static int passed;

    public static void main(String[] args) throws Exception {
        jsonRoundTrip();
        parseDetectedPorts();
        parseFlatPorts();
        deviceStorePersistsAcrossPortChange();
        flashValidationAndGroups();
        buildReportParsing();
        plotterParsing();
        logFilterAndExport();
        historyRecordsAndPrunes();
        profilesRoundTrip();
        reconnectMatching();
        hexParsing();
        libraryPinsAndIncludes();
        endToEnd();
        System.out.println(passed + " passed, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    static void check(String name, boolean ok) {
        if (ok) {
            passed++;
            System.out.println("PASS " + name);
        } else {
            failures++;
            System.out.println("FAIL " + name);
        }
    }

    static Path tempDir(String prefix) throws Exception {
        return Files.createTempDirectory(prefix);
    }

    static void jsonRoundTrip() {
        Object v = Json.parse("{\"a\":[1,2.5,true,null,\"x\\\"y\\n\"],\"b\":{}}");
        String out = Json.write(v);
        check("json round trip keeps escapes", out.equals("{\"a\":[1,2.5,true,null,\"x\\\"y\\n\"],\"b\":{}}"));
    }

    static void parseDetectedPorts() throws Exception {
        String text = Files.readString(Path.of("tests/fixtures/board-list.json"));
        List<Boards.Port> ports = Boards.parse(text);
        check("detected_ports: two ports parsed", ports.size() == 2);
        Boards.Port first = ports.get(0);
        check("detected_ports: address and serial", first.address().equals("/dev/ttyACM0") && first.serialNumber().equals("SN1"));
        check("detected_ports: vid and pid", "0x2341".equals(first.vid()) && "0x0043".equals(first.pid()));
        check("detected_ports: suggested fqbn", "arduino:avr:uno".equals(first.suggestedFqbn()));
        check("detected_ports: device key by serial", first.deviceKey().equals("sn:SN1"));
    }

    static void parseFlatPorts() {
        String flat = "{\"ports\":[{\"address\":\"COM7\",\"protocol\":\"serial\",\"properties\":{\"vid\":\"0x1a86\",\"pid\":\"0x7523\"}}]}";
        List<Boards.Port> ports = Boards.parse(flat);
        check("flat ports: parsed without serial", ports.size() == 1 && ports.get(0).serialNumber() == null);
        check("flat ports: key falls back to address", ports.get(0).deviceKey().equals("addr:COM7"));
        check("flat ports: unknown board name", ports.get(0).boardName().equals("Unknown board"));
    }

    static void deviceStorePersistsAcrossPortChange() throws Exception {
        Path dir = tempDir("ironc-devices");
        DeviceStore store = new DeviceStore(dir.resolve("devices.json"));
        Boards.Port at0 = Boards.parse(Files.readString(Path.of("tests/fixtures/board-list.json"))).get(0);
        store.setNickname(at0.deviceKey(), "Sensor A");
        store.setFqbn(at0.deviceKey(), "arduino:avr:nano");
        store.setBaud(at0.deviceKey(), 9600);
        store.addCommand(at0.deviceKey(), "status");
        store.rememberAddress(at0.deviceKey(), "/dev/ttyACM0");
        Boards.Port moved = new Boards.Port("/dev/ttyACM5", "serial", "x", "0x2341", "0x0043", "SN1", at0.candidates());
        DeviceStore reloaded = new DeviceStore(dir.resolve("devices.json"));
        check("nickname survives reload and port change", reloaded.nameFor(moved).equals("Sensor A"));
        check("manual board type overrides detection", reloaded.fqbnFor(moved).equals("arduino:avr:nano"));
        DeviceStore.Device d = reloaded.find(moved.deviceKey());
        check("baud and saved commands persist", d.baud == 9600 && d.commands.equals(List.of("status")));
    }

    static void flashValidationAndGroups() throws Exception {
        Path dir = tempDir("ironc-flash");
        Path sketch = dir.resolve("blink").resolve("blink.ino");
        Files.createDirectories(sketch.getParent());
        Files.writeString(sketch, "void setup(){} void loop(){}");
        Path bin = dir.resolve("prebuilt.bin");
        Files.writeString(bin, "x");
        Flash.Assignment a = new Flash.Assignment("sn:1", "A", "/dev/ttyACM0", "arduino:avr:uno", Flash.Source.SKETCH, sketch);
        Flash.Assignment b = new Flash.Assignment("sn:2", "B", "/dev/ttyACM1", "arduino:avr:uno", Flash.Source.SKETCH, sketch);
        Flash.Assignment c = new Flash.Assignment("sn:3", "C", "/dev/ttyACM2", "arduino:avr:uno", Flash.Source.PREBUILT, bin);
        check("two boards with one sketch form one build group", Flash.buildGroups(List.of(a, b, c)).size() == 1);
        check("validate accepts distinct ports", passes(() -> Flash.validate(List.of(a, b, c))));
        Flash.Assignment dup = new Flash.Assignment("sn:4", "D", "/dev/ttyACM0", "arduino:avr:uno", Flash.Source.PREBUILT, bin);
        check("validate rejects two boards on one port", fails(() -> Flash.validate(List.of(a, dup))));
        Flash.Assignment noType = new Flash.Assignment("sn:5", "E", "/dev/ttyACM3", "", Flash.Source.PREBUILT, bin);
        check("validate rejects a missing board type", fails(() -> Flash.validate(List.of(noType))));
        String preview = Flash.preview(List.of(a, b, c));
        check("preview lists every board and port", preview.contains("/dev/ttyACM1") && preview.contains("/dev/ttyACM2"));
        check("preview reports one sketch build", preview.contains("1 sketch build(s)"));
    }

    interface Action { void run() throws Exception; }

    static boolean passes(Action a) {
        try {
            a.run();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean fails(Action a) {
        return !passes(a);
    }

    static void buildReportParsing() {
        String out = "Sketch uses 928 bytes (2%) of program storage space. Maximum is 32256 bytes.\n"
                + "Global variables use 9 bytes (0%) of dynamic memory, leaving 2039 bytes for local variables. Maximum is 2048 bytes.\n";
        BuildReport.Usage u = BuildReport.usage(out);
        check("usage: flash and RAM read", u.flashUsed() == 928 && u.flashMax() == 32256 && u.ramUsed() == 9 && u.ramMax() == 2048);
        String err = "C:\\proj\\blink\\blink.ino:12:5: error: 'lde' was not declared in this scope\n"
                + "/tmp/x/other.cpp:3: warning: unused variable\n";
        List<BuildReport.Diagnostic> d = BuildReport.diagnostics(err);
        check("diagnostics: Windows path and column", d.size() == 2 && d.get(0).file().equals("C:\\proj\\blink\\blink.ino")
                && d.get(0).line() == 12 && d.get(0).column() == 5 && d.get(0).kind().equals("error"));
        check("diagnostics: line without column", d.get(1).column() == 0 && d.get(1).kind().equals("warning"));
    }

    static void plotterParsing() {
        Instant now = Instant.now();
        List<Plotter.Sample> named = Plotter.parse(new LogStore.Line(now, "Sensor A", "p", "temp:21.5 hum=40", false, false));
        check("plotter: named signals", named.size() == 2 && named.get(0).series().equals("Sensor A [p].temp")
                && named.get(0).value() == 21.5 && named.get(1).series().equals("Sensor A [p].hum"));
        List<Plotter.Sample> csv = Plotter.parse(new LogStore.Line(now, "Display", "p", "1.5, 2.5 3", false, false));
        check("plotter: numeric columns", csv.size() == 3 && csv.get(2).series().equals("Display [p].v2"));
        check("plotter: plain text gives nothing", Plotter.parse(new LogStore.Line(now, "x", "p", "boot ok", false, false)).isEmpty());
        check("plotter: sent lines are ignored", Plotter.parse(new LogStore.Line(now, "x", "p", "temp:1", true, false)).isEmpty());
        Plotter.Model model = new Plotter.Model();
        model.add(named);
        check("plotter model keeps series", model.snapshot().get("Sensor A [p].temp").get(0) == 21.5);
        var scientific = Plotter.parse(new LogStore.Line(now, "A", "p", "temp:-2.5e+2, rel=+.5", false, false));
        check("plotter: scientific notation and signed fractions", scientific.size() == 2
                && scientific.get(0).value() == -250 && scientific.get(1).value() == .5);
        check("plotter: excludes non-finite rows",
                Plotter.parse(new LogStore.Line(now, "A", "p", "1, Infinity", false, false)).isEmpty());
        for (int i = 0; i < 2005; i++) model.add(List.of(new Plotter.Sample(now.plusMillis(i), "limited", i)));
        var window = model.samples().get("limited");
        check("plotter: caps history and keeps timestamps", window.size() == 2000
                && window.getFirst().time().equals(now.plusMillis(5)) && window.getLast().value() == 2004);
        for (int i = 0; i < 40; i++) model.add(List.of(new Plotter.Sample(now, "signal" + i, i)));
        var sameBoardDifferentPort = Plotter.parse(new LogStore.Line(now, "Sensor A", "q", "temp:21.5", false, false));
        check("plotter: identical board labels on different ports stay separate",
                !sameBoardDifferentPort.getFirst().series().equals(named.getFirst().series()));
        check("plotter: caps the number of series", model.samples().size() == 32);

    }

    static void logFilterAndExport() throws Exception {
        Instant now = Instant.now();
        List<LogStore.Line> lines = List.of(
                new LogStore.Line(now, "A", "p1", "hello world", false, false),
                new LogStore.Line(now, "B", "p2", "Hello again", false, false),
                new LogStore.Line(now, "A", "p1", "other", false, false));
        check("log filter by board", LogStore.filter(lines, "A", null).size() == 2);
        check("log search is case-insensitive", LogStore.filter(lines, null, "HELLO").size() == 2);
        check("log filter combined", LogStore.filter(lines, "B", "hello").size() == 1);
        Path file = tempDir("ironc-log").resolve("out.txt");
        LogStore.export(file, lines);
        String text = Files.readString(file);
        check("export writes label and text", text.contains("[A] hello world") && text.split("\n").length == 3);
    }

    static void historyRecordsAndPrunes() throws Exception {
        Path dir = tempDir("ironc-history");
        Path fw = dir.resolve("sketch.ino.bin");
        Files.writeString(fw, "one");
        History h = new History(dir.resolve("history"), 2);
        History.Entry first = h.record(fw, "arduino:avr:uno", "blink", "sn:1");
        Files.writeString(fw, "two");
        h.record(fw, "arduino:avr:uno", "blink", "sn:1");
        Files.writeString(fw, "three");
        h.record(fw, "arduino:avr:uno", "blink", "sn:1");
        check("history keeps only the newest N builds", h.list().size() == 2);
        check("history prunes the oldest build folder", !Files.exists(h.fileOf(first)));
        History reloaded = new History(dir.resolve("history"), 2);
        check("history reloads from index", reloaded.list().size() == 2 && Files.exists(reloaded.fileOf(reloaded.list().get(0))));
        check("history entry records a checksum", reloaded.list().get(0).sha256().length() == 64);
        History.Entry recent = reloaded.list().getFirst();
        Path saved = reloaded.verifiedFileOf(recent);
        check("rollback accepts matching firmware", saved.equals(reloaded.fileOf(recent).toRealPath()));
        Files.writeString(saved, "tampered");
        try {
            reloaded.verifiedFileOf(recent);
            check("rollback refuses changed firmware", false);
        } catch (java.io.IOException expected) {
            check("rollback refuses changed firmware", true);
        }

    }

    static void profilesRoundTrip() throws Exception {
        Path file = tempDir("ironc-profiles").resolve("profiles.json");
        Profiles p = new Profiles(file);
        p.add("Uno 16MHz", "arduino:avr:uno");
        p.add("Nano old", "arduino:avr:nano:cpu=atmega328old");
        p.remove("Uno 16MHz");
        Profiles reloaded = new Profiles(file);
        check("profiles persist and remove", reloaded.list().size() == 1 && reloaded.list().get(0).name().equals("Nano old"));
    }

    static void reconnectMatching() {
        PortWatch.DeviceRef bySerial = new PortWatch.DeviceRef("SN1", null, null, "/dev/ttyACM0");
        Boards.Port moved = new Boards.Port("/dev/ttyACM9", "serial", "x", "0x2341", "0x0043", "SN1", List.of());
        Boards.Port other = new Boards.Port("/dev/ttyACM1", "serial", "x", "0x2341", "0x0043", "SN2", List.of());
        check("reconnect: serial finds the board on a new port", PortWatch.matches(moved, bySerial));
        check("reconnect: serial ignores other boards", !PortWatch.matches(other, bySerial));
        PortWatch.DeviceRef noSerial = new PortWatch.DeviceRef(null, "0x2341", "0x0043", "/dev/ttyACM0");
        check("reconnect: without a serial, same VID/PID matches", PortWatch.matches(other, noSerial));
    }

    static void hexParsing() {
        byte[] b = SerialSession.parseHex("0A ff,10");
        check("hex: pairs with spaces and commas", b.length == 3 && b[0] == 0x0A && b[1] == (byte) 0xff && b[2] == 0x10);
        check("hex: rejects odd digits", fails(() -> SerialSession.parseHex("0AF")));
    }

    static void libraryPinsAndIncludes() throws Exception {
        Path dir = tempDir("ironc-libs");
        Libraries.writePins(dir, new Libraries.Pins(Map.of("arduino:avr", "1.8.6"), Map.of("Servo", "1.2.1")));
        Libraries.Pins pins = Libraries.readPins(dir);
        check("pins round trip", "1.8.6".equals(pins.cores().get("arduino:avr")) && "1.2.1".equals(pins.libraries().get("Servo")));
        Files.writeString(dir.resolve("blink.ino"), "#include <Servo.h>\n#include \"local.h\"\nvoid setup(){}\n");
        check("includes: angle and quote forms", Libraries.includes(dir).containsAll(List.of("Servo.h", "local.h")));
    }

    static void endToEnd() throws Exception {
        Path plugin = tempDir("ironc-plugin");
        Path bin = plugin.resolve("bundle").resolve("bin");
        Files.createDirectories(bin);
        Path cli = bin.resolve("arduino-cli");
        Files.copy(Path.of("tests/fixtures/fake-arduino-cli.sh"), cli);
        cli.toFile().setExecutable(true);
        Path state = plugin.resolve("bundle").resolve("state");
        Files.createDirectories(state);
        Files.copy(Path.of("tests/fixtures/board-list.json"), state.resolve("boards.json"));
        Path sketch = plugin.resolve("blink").resolve("blink.ino");
        Files.createDirectories(sketch.getParent());
        Files.writeString(sketch, "void setup(){} void loop(){}");

        App app = new App(plugin, null);
        Path ttyA = Path.of("/dev/ttyACM0");
        Path ttyB = Path.of("/dev/ttyACM1");
        Flash.Assignment a = new Flash.Assignment("sn:SN1", "Sensor A", "/dev/ttyACM0", "arduino:avr:uno", Flash.Source.SKETCH, sketch);
        Flash.Assignment b = new Flash.Assignment("sn:SN2", "Display", "/dev/ttyACM1", "arduino:avr:uno", Flash.Source.SKETCH, sketch);
        List<Flash.Assignment> plan = List.of(a, b);
        check("e2e: plan validates", passes(() -> Flash.validate(plan)));

        List<Flash.Result> first = app.flasher.flash(plan, 2, false, (x, s, d) -> {}, null);
        check("e2e: both boards flash", first.stream().allMatch(Flash.Result::ok));
        String calls = Files.readString(state.resolve("calls.log"));
        check("e2e: sketch compiled once for two boards", count(calls, "compile") == 1);
        check("e2e: each board uploaded once", count(calls, "upload") == 2);
        check("e2e: history recorded both uploads", app.history.list().size() == 2);

        Files.createFile(state.resolve("fail_dev_ttyACM1"));
        List<Flash.Result> second = app.flasher.flash(plan, 2, false, (x, s, d) -> {}, null);
        check("e2e: one board fails when its upload fails", second.stream().filter(r -> !r.ok()).count() == 1);
        String failed = second.stream().filter(r -> !r.ok()).findFirst().orElseThrow().address();
        check("e2e: failure carries the upload error", second.stream().filter(r -> !r.ok()).findFirst().orElseThrow().detail().contains("upload failed"));
        List<Flash.Result> retry = app.flasher.retryFailed(second, 2, (x, s, d) -> {}, null);
        check("e2e: retry succeeds for the failed board", retry.size() == 1 && retry.get(0).ok());
        String calls2 = Files.readString(state.resolve("calls.log"));
        check("e2e: retry does not recompile", count(calls2, "compile") == 2);
        check("e2e: retry uploads only the failed board", count(calls2, "upload") == 2 + 2 + 1 && failed.equals("/dev/ttyACM1"));

        List<HilTests.Verdict> verdicts = HilTests.run(plan, app.flasher, app.cli, null, "PASS", "FAIL",
                Duration.ofSeconds(10), 2, (x, s, d) -> {});
        check("e2e: hardware test reads PASS from both boards", verdicts.size() == 2 && verdicts.stream().allMatch(v -> v.result().equals("PASS")));

        List<BuildMatrix.Row> rows = BuildMatrix.run(app.cli, sketch, plugin.resolve("bundle").resolve("builds"),
                List.of(new Profiles.Profile("Uno", "arduino:avr:uno")));
        check("e2e: profile matrix reports flash use", rows.size() == 1 && rows.get(0).ok() && rows.get(0).usage().flashUsed() == 928);

        app.hub.open("/dev/ttyACM0", "Sensor A", 115200);
        Thread.sleep(1500);
        check("e2e: monitor output reaches the log", app.logs.all().stream().anyMatch(l -> l.text().equals("temp:21.5 hum:40")));
        check("e2e: monitor output feeds the plotter", app.plot.snapshot().containsKey("Sensor A [/dev/ttyACM0].temp"));
        SerialHub.Settings paused = app.hub.pause("/dev/ttyACM0");
        check("e2e: pausing returns the monitor settings", paused != null && paused.baud() == 115200);
        check("e2e: pausing stops only that monitor", app.hub.sessions().isEmpty());
        app.hub.resume("/dev/ttyACM0", paused);
        check("e2e: resume reopens with the same settings", app.hub.sessions().size() == 1);
        app.hub.closeAll();
        Path ttyAtStart = ttyA;
        check("e2e: setup used the test port", ttyAtStart.toString().endsWith("ttyACM0"));
    }

    static int count(String text, String word) {
        int n = 0;
        for (String line : text.split("\n")) {
            if (line.startsWith(word + " ")) n++;
        }
        return n;
    }
}
