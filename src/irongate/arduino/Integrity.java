package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * SHA-256 manifests for firmware artifacts (feature 45). The manifest uses the sha256sum format,
 * so it can also be checked with standard tools. Signing uses gpg if it is installed; it is not tested here.
 */
public final class Integrity {
    public static final String MANIFEST = "SHA256SUMS";

    private Integrity() {}

    public static boolean isArtifact(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".hex") || n.endsWith(".bin") || n.endsWith(".elf") || n.endsWith(".eep") || n.endsWith(".uf2");
    }

    /** Writes SHA256SUMS for every artifact in dir. Returns the number of files listed. */
    public static int writeManifest(Path dir) throws IOException {
        List<String> lines = new ArrayList<>();
        for (Path p : artifacts(dir)) {
            lines.add(FileIo.sha256Hex(Files.readAllBytes(p)) + "  " + p.getFileName());
        }
        FileIo.write(dir.resolve(MANIFEST), String.join("\n", lines) + (lines.isEmpty() ? "" : "\n"));
        return lines.size();
    }

    /** Returns one problem per mismatch, missing file, or unlisted artifact. Empty means all good. */
    public static List<String> verify(Path dir) throws IOException {
        List<String> problems = new ArrayList<>();
        Path manifest = dir.resolve(MANIFEST);
        if (!Files.isRegularFile(manifest)) {
            problems.add("no " + MANIFEST + " in " + dir);
            return problems;
        }
        java.util.Set<String> listed = new java.util.HashSet<>();
        for (String line : Files.readAllLines(manifest)) {
            if (line.isBlank()) continue;
            int sep = line.indexOf("  ");
            if (sep < 0) {
                problems.add("bad manifest line: " + line);
                continue;
            }
            String expected = line.substring(0, sep).trim();
            String name = line.substring(sep + 2).trim();
            listed.add(name);
            Path f = dir.resolve(name);
            if (!Files.isRegularFile(f)) {
                problems.add("missing: " + name);
            } else if (!FileIo.sha256Hex(Files.readAllBytes(f)).equals(expected)) {
                problems.add("CHANGED: " + name);
            }
        }
        for (Path p : artifacts(dir)) {
            if (!listed.contains(p.getFileName().toString())) problems.add("not in manifest: " + p.getFileName());
        }
        return problems;
    }

    /** Creates name.asc next to the file with gpg. Returns gpg's error text on failure, or null on success. */
    public static String sign(Path file, String keyId) throws IOException, InterruptedException {
        Path gpg = Toolchain.onPath("gpg");
        if (gpg == null) return "gpg is not installed or not on PATH";
        List<String> cmd = new ArrayList<>(List.of(gpg.toString(), "--batch", "--yes", "--armor", "--detach-sign"));
        if (keyId != null && !keyId.isBlank()) {
            cmd.add("--local-user");
            cmd.add(keyId);
        }
        cmd.add("--output");
        cmd.add(file.resolveSibling(file.getFileName() + ".asc").toString());
        cmd.add(file.toString());
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes());
        return p.waitFor() == 0 ? null : out.strip();
    }

    private static List<Path> artifacts(Path dir) throws IOException {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(Files::isRegularFile).filter(Integrity::isArtifact).sorted().forEach(out::add);
        }
        return out;
    }
}
