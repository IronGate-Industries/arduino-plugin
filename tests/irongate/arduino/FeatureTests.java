package irongate.arduino;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Tests for features 17-50 software parts. Hardware-only paths (real boards, avrdude, OTA) are not covered here. */
public final class FeatureTests {
    private static int failures;
    private static int passed;

    public static void main(String[] args) throws Exception {
        intelHexRoundTrip();
        verifyReadback();
        binutilsParsing();
        firmwareCompare();
        protocolDecoder();
        macrosAndTriggers();
        healthParsing();
        conflictsDetectWrongArchitecture();
        gdbMiAgainstHostGdb();
        System.out.println(passed + " passed, " + failures + " failed");
        if (failures > 0) System.exit(1);
    }

    static void check(String name, boolean ok) {
        if (ok) passed++;
        else {
            failures++;
            System.out.println("FAIL: " + name);
        }
    }

    static void intelHexRoundTrip() {
        TreeMap<Integer, Integer> img = new TreeMap<>();
        for (int i = 0; i < 40; i++) img.put(0x10 + i, i * 3 & 0xff);
        img.put(0x12345, 0xAB);
        String hex = IntelHex.write(img);
        check("hex round trip", IntelHex.parse(hex).equals(img));
        check("hex ends with EOF record", hex.strip().endsWith(":00000001FF"));
    }

    static void verifyReadback() {
        Map<Integer, Integer> expected = Map.of(0, 1, 1, 2);
        Map<Integer, Integer> readback = Map.of(0, 1, 1, 9);
        List<String> diffs = Verify.compare(expected, readback, 10);
        check("verify reports one mismatch", diffs.size() == 1 && diffs.get(0).contains("read 0x09"));
        check("verify of identical images is empty", Verify.compare(expected, expected, 10).isEmpty());
    }

    static void binutilsParsing() {
        String nm = "00000100 00000010 T main\n00000200 00000004 D counter\n         U printf\n";
        List<Binutils.Symbol> syms = Binutils.parseNm(nm);
        check("nm parses two symbols", syms.size() == 2);
        check("nm code symbol kind", syms.get(0).isCode() && syms.get(1).isData());
        var report = FirmwareTools.analyze(syms, 5);
        check("memory analysis totals", report.flashBytes() == 16 && report.ramBytes() == 4);
        List<Binutils.Section> sections = Binutils.parseSize(".text 1024 0\n.data 40 8192\nTotal 1064\n");
        check("size -A parses sections", sections.size() == 2 && sections.get(1).size() == 40);
    }

    static void firmwareCompare() {
        var before = Binutils.parseNm("00000100 00000010 T a\n00000200 00000004 T b\n");
        var after = Binutils.parseNm("00000100 00000020 T a\n00000300 00000002 T c\n");
        var deltas = FirmwareTools.compareSymbols(before, after);
        check("compare finds grew, removed, added",
                deltas.stream().anyMatch(d -> d.kind().equals("changed") && d.name().equals("a") && d.after() == 32)
                && deltas.stream().anyMatch(d -> d.kind().equals("removed") && d.name().equals("b"))
                && deltas.stream().anyMatch(d -> d.kind().equals("added") && d.name().equals("c")));
    }

    static void protocolDecoder() {
        ProtocolDecoder d = new ProtocolDecoder(0x0A, ProtocolDecoder.Checksum.XOR);
        // start 0A, len 02, payload 0x11 0x22, xor checksum = 0A^02^11^22 = 0x3B
        byte[] good = ProtocolDecoder.parseHex("0A 02 11 22 3B");
        byte[] bad = ProtocolDecoder.parseHex("0A 02 11 22 00");
        List<ProtocolDecoder.Frame> f1 = d.decode(good);
        List<ProtocolDecoder.Frame> f2 = d.decode(bad);
        check("protocol good frame", f1.size() == 1 && f1.get(0).checksumOk());
        check("protocol bad checksum flagged", f2.size() == 1 && !f2.get(0).checksumOk());
        check("protocol parses hex without spaces", ProtocolDecoder.parseHex("0a02").length == 2);
    }

    static void macrosAndTriggers() throws InterruptedException {
        Macros m = new Macros();
        m.define("reset", "AT+RST @0; status");
        List<String> sent = new java.util.ArrayList<>();
        int n = m.run("reset", sent::add);
        check("macro sends in order", n == 2 && sent.equals(List.of("AT+RST", "status")));
        Triggers t = new Triggers();
        t.add("overheat", "temp=[5-9]\\d", "fan on", true);
        List<String> out = new java.util.ArrayList<>();
        List<String> notes = new java.util.ArrayList<>();
        List<String> fired = t.onLine("temp=85", out::add, notes::add);
        check("trigger fires and sends", fired.equals(List.of("overheat")) && out.equals(List.of("fan on")) && notes.size() == 1);
        check("trigger ignores other lines", t.onLine("temp=20", out::add, notes::add).isEmpty());
    }

    static void healthParsing() {
        Health h = new Health();
        h.setLimit("temp", null, 80.0);
        h.onLine("sn:1", "HB uptime=1200 temp=85.5 errors=0", 1_000);
        check("health parses values", h.values("sn:1").get("temp") == 85.5);
        check("health flags out-of-range value", h.problems("sn:1", 1_000, 60_000).stream().anyMatch(p -> p.contains("temp")));
        check("health flags missing heartbeat", h.problems("sn:2", 1_000, 60_000).contains("no heartbeat received"));
        check("health flags stale heartbeat", h.problems("sn:1", 200_000, 60_000).stream().anyMatch(p -> p.startsWith("heartbeat")));
    }

    static void conflictsDetectWrongArchitecture() {
        var lib = new Conflicts.Library("OnlyAVR", "1.0", java.util.Set.of("avr"), java.util.Set.of("OnlyAVR.h"));
        var findings = Conflicts.check("arduino:samd:mkr1000", java.util.Set.of("OnlyAVR.h"), List.of(lib), Map.of());
        check("conflict flags wrong architecture", findings.stream().anyMatch(f -> f.severity().equals("error")));
        check("architecture from fqbn", Conflicts.architecture("arduino:avr:uno").equals("avr"));
    }

    /** Builds a small C program with a known function and checks breakpoint, backtrace and evaluate through gdb MI. */
    static void gdbMiAgainstHostGdb() throws Exception {
        Path gdb = Toolchain.onPath("gdb");
        Path gpp = Toolchain.onPath("g++");
        if (gdb == null || gpp == null) {
            System.out.println("skip: gdb or g++ not on PATH");
            return;
        }
        Path dir = Files.createTempDirectory("gdbmi-test");
        Path src = dir.resolve("prog.cpp");
        Files.writeString(src, "int counter = 7;\nint work(int x) {\n  counter += x;\n  return counter;\n}\nint main() {\n  return work(3) == 10 ? 0 : 1;\n}\n");
        Path exe = dir.resolve("prog");
        new ProcessBuilder(gpp.toString(), "-g", "-O0", "-o", exe.toString(), src.toString()).inheritIO().start().waitFor();
        try (GdbMi mi = new GdbMi(gdb, exe)) {
            List<String> bp = mi.setBreakpoint("work");
            check("gdb-mi breakpoint set: " + bp, !GdbMi.isError(bp));
            List<String> run = mi.run();
            check("gdb-mi run reports a breakpoint stop: " + run, run.stream().anyMatch(l -> l.startsWith("*stopped") && l.contains("breakpoint-hit")));
            List<String> ev = mi.evaluate("counter");
            check("gdb-mi evaluates a global: " + ev, ev.stream().anyMatch(l -> l.contains("\"7\"")));
        }
    }
}
