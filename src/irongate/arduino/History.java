package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Recent firmware builds with their board settings, so a known-good build can be reflashed. */
public final class History {
    public record Entry(String id, long epochMillis, String fqbn, String sketch, String deviceKey,
                        String file, String sha256) {}

    private final Path dir;
    private final int keep;
    private final List<Entry> entries = new ArrayList<>();

    public History(Path dir, int keep) {
        this.dir = dir;
        this.keep = keep;
        load();
    }

    public synchronized Entry record(Path firmware, String fqbn, String sketch, String deviceKey) throws IOException {
        byte[] bytes = Files.readAllBytes(firmware);
        String sha = FileIo.sha256Hex(bytes);
        long now = System.currentTimeMillis();
        String id = now + "-" + java.util.UUID.randomUUID();
        String name = firmware.getFileName().toString();
        Path target = dir.resolve(id).resolve(name);
        Files.createDirectories(target.getParent());
        Files.copy(firmware, target, StandardCopyOption.REPLACE_EXISTING);
        Entry e = new Entry(id, now, fqbn, sketch, deviceKey, id + "/" + name, sha);
        entries.add(0, e);
        while (entries.size() > keep) {
            Entry old = entries.remove(entries.size() - 1);
            deleteTree(dir.resolve(old.id()));
        }
        save();
        return e;
    }

    public synchronized List<Entry> list() {
        return List.copyOf(entries);
    }

    public Path fileOf(Entry e) {
        return dir.resolve(e.file());
    }

    Path verifiedFileOf(Entry entry) throws IOException {
        Path path = fileOf(entry).toRealPath();
        if (!path.startsWith(dir.toRealPath()) || !Files.isRegularFile(path)
                || !FileIo.sha256Hex(Files.readAllBytes(path)).equals(entry.sha256())) {
            throw new IOException("Saved firmware checksum or location does not match history.");
        }
        return path;
    }

    public static Instant timeOf(Entry e) {
        return Instant.ofEpochMilli(e.epochMillis());
    }

    private void save() throws IOException {
        List<Object> list = new ArrayList<>();
        for (Entry e : entries) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", e.id());
            m.put("time", e.epochMillis());
            m.put("fqbn", e.fqbn());
            m.put("sketch", e.sketch());
            m.put("deviceKey", e.deviceKey());
            m.put("file", e.file());
            m.put("sha256", e.sha256());
            list.add(m);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("entries", list);
        FileIo.write(dir.resolve("index.json"), Json.write(root));
    }

    private void load() {
        Path index = dir.resolve("index.json");
        if (!Files.isRegularFile(index)) return;
        try {
            Object root = Json.parse(Files.readString(index));
            if (!(root instanceof Map<?, ?> rootMap)) return;
            for (Object o : Json.list(rootMap, "entries")) {
                if (!(o instanceof Map<?, ?> m)) continue;
                long time = m.get("time") instanceof Number n ? n.longValue() : 0L;
                entries.add(new Entry(Json.str(m, "id", ""), time, Json.str(m, "fqbn", ""), Json.str(m, "sketch", ""),
                        Json.str(m, "deviceKey", ""), Json.str(m, "file", ""), Json.str(m, "sha256", "")));
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Could not read " + index + ": " + e.getMessage());
        }
    }

    private static void deleteTree(Path p) {
        if (!Files.exists(p)) return;
        try (Stream<Path> walk = Files.walk(p)) {
            walk.sorted(Comparator.reverseOrder()).forEach(x -> {
                try {
                    Files.deleteIfExists(x);
                } catch (IOException ignored) {
                    // Best effort: a locked file stays until the next prune.
                }
            });
        } catch (IOException ignored) {
            // Best effort.
        }
    }
}
