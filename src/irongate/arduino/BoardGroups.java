package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Named groups of boards, such as Sensors or Displays (feature 21). Members are device keys. */
public final class BoardGroups {
    private final Path file;
    private final Map<String, Set<String>> groups = new LinkedHashMap<>();

    public BoardGroups(Path file) {
        this.file = file;
        load();
    }

    public synchronized List<String> names() { return new ArrayList<>(groups.keySet()); }

    public synchronized List<String> members(String group) {
        Set<String> s = groups.get(group);
        return s == null ? List.of() : List.copyOf(s);
    }

    public synchronized void create(String group) throws IOException {
        String g = group.strip();
        if (g.isEmpty()) throw new IllegalArgumentException("Group name is empty");
        groups.putIfAbsent(g, new LinkedHashSet<>());
        save();
    }

    public synchronized void add(String group, String deviceKey) throws IOException {
        create(group);
        groups.get(group.strip()).add(deviceKey);
        save();
    }

    public synchronized void remove(String group, String deviceKey) throws IOException {
        Set<String> s = groups.get(group);
        if (s != null && s.remove(deviceKey)) save();
    }

    public synchronized void delete(String group) throws IOException {
        if (groups.remove(group) != null) save();
    }

    private void save() throws IOException {
        Map<String, Object> root = new LinkedHashMap<>();
        for (Map.Entry<String, Set<String>> e : groups.entrySet()) root.put(e.getKey(), new ArrayList<>(e.getValue()));
        FileIo.write(file, Json.write(root));
    }

    private void load() {
        try {
            String text = FileIo.readIfExists(file);
            if (text == null) return;
            if (Json.parse(text) instanceof Map<?, ?> root) {
                for (Map.Entry<?, ?> e : root.entrySet()) {
                    Set<String> s = new LinkedHashSet<>();
                    if (e.getValue() instanceof List<?> l) for (Object o : l) s.add(String.valueOf(o));
                    groups.put(String.valueOf(e.getKey()), s);
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Could not read " + file + ": " + e.getMessage());
        }
    }
}
