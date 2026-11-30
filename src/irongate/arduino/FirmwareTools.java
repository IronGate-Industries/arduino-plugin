package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Firmware inspection, memory analysis, comparison and export (features 26, 27, 28, 36). */
public final class FirmwareTools {
    public record MemoryReport(List<Binutils.Symbol> topFlash, List<Binutils.Symbol> topRam, long flashBytes, long ramBytes) {}

    public record SymbolDelta(String kind, String name, long before, long after) {
        public String format() {
            return switch (kind) {
                case "added" -> "+ " + name + " (" + after + " bytes)";
                case "removed" -> "- " + name + " (" + before + " bytes)";
                default -> (after > before ? "~ grew " : "~ shrank ") + name + " " + before + " -> " + after + " bytes";
            };
        }
    }

    private FirmwareTools() {}

    /** Sections and addresses from size -A. */
    public static List<Binutils.Section> inspect(Path sizeTool, Path elf) throws IOException, InterruptedException {
        return Binutils.parseSize(Toolchain.run(sizeTool, "-A", elf.toString()));
    }

    /** Largest functions (flash) and variables (RAM). Sizes are the symbol sizes nm reports. */
    public static MemoryReport analyze(List<Binutils.Symbol> symbols, int top) {
        List<Binutils.Symbol> code = new ArrayList<>();
        List<Binutils.Symbol> data = new ArrayList<>();
        long flash = 0;
        long ram = 0;
        for (Binutils.Symbol s : symbols) {
            if (s.size() <= 0) continue;
            if (s.isCode()) {
                code.add(s);
                flash += s.size();
            } else if (s.isData()) {
                data.add(s);
                ram += s.size();
            }
        }
        Comparator<Binutils.Symbol> bySize = Comparator.comparingLong(Binutils.Symbol::size).reversed();
        code.sort(bySize);
        data.sort(bySize);
        return new MemoryReport(code.subList(0, Math.min(top, code.size())),
                data.subList(0, Math.min(top, data.size())), flash, ram);
    }

    /** Symbol differences between two builds, largest change first. */
    public static List<SymbolDelta> compareSymbols(List<Binutils.Symbol> before, List<Binutils.Symbol> after) {
        Map<String, Long> a = new LinkedHashMap<>();
        Map<String, Long> b = new LinkedHashMap<>();
        for (Binutils.Symbol s : before) a.merge(s.name(), s.size(), Long::sum);
        for (Binutils.Symbol s : after) b.merge(s.name(), s.size(), Long::sum);
        List<SymbolDelta> out = new ArrayList<>();
        for (Map.Entry<String, Long> e : a.entrySet()) {
            Long now = b.get(e.getKey());
            if (now == null) out.add(new SymbolDelta("removed", e.getKey(), e.getValue(), 0));
            else if (!now.equals(e.getValue())) out.add(new SymbolDelta("changed", e.getKey(), e.getValue(), now));
        }
        for (Map.Entry<String, Long> e : b.entrySet()) {
            if (!a.containsKey(e.getKey())) out.add(new SymbolDelta("added", e.getKey(), 0, e.getValue()));
        }
        out.sort(Comparator.comparingLong((SymbolDelta d) -> Math.abs(d.after() - d.before())).reversed());
        return out;
    }

    /** Copies the build artifacts of one build folder to an export folder. Returns the file names copied. */
    public static List<String> export(Path buildDir, Path exportDir) throws IOException {
        Files.createDirectories(exportDir);
        List<String> copied = new ArrayList<>();
        try (Stream<Path> s = Files.list(buildDir)) {
            for (Path p : s.filter(Files::isRegularFile).filter(Integrity::isArtifact).sorted().toList()) {
                Files.copy(p, exportDir.resolve(p.getFileName()), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                copied.add(p.getFileName().toString());
            }
        }
        return copied;
    }

    /** Size and hash of the firmware file in a build folder, for comparisons. */
    public static String fingerprint(Path buildDir) throws IOException {
        Path fw = Flash.findFirmware(buildDir);
        if (fw == null) return "no firmware file in " + buildDir;
        byte[] bytes = Files.readAllBytes(fw);
        return fw.getFileName() + ": " + bytes.length + " bytes, SHA-256 " + FileIo.sha256Hex(bytes);
    }
}
