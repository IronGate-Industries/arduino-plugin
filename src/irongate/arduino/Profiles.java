package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Saved build profiles: a name and a full FQBN, including board options such as CPU or partition. */
public final class Profiles {
    public record Profile(String name, String fqbn) {}

    private final Path file;
    private final List<Profile> profiles = new ArrayList<>();

    public Profiles(Path file) {
        this.file = file;
        load();
    }

    public synchronized List<Profile> list() {
        return List.copyOf(profiles);
    }

    public synchronized void add(String name, String fqbn) throws IOException {
        String n = name.strip();
        profiles.removeIf(p -> p.name().equals(n));
        profiles.add(new Profile(n, fqbn.strip()));
        save();
    }

    public synchronized void remove(String name) throws IOException {
        profiles.removeIf(p -> p.name().equals(name));
        save();
    }

    private void save() throws IOException {
        List<Object> list = new ArrayList<>();
        for (Profile p : profiles) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", p.name());
            m.put("fqbn", p.fqbn());
            list.add(m);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("profiles", list);
        FileIo.write(file, Json.write(root));
    }

    private void load() {
        if (!Files.isRegularFile(file)) return;
        try {
            Object root = Json.parse(Files.readString(file));
            if (!(root instanceof Map<?, ?> rootMap)) return;
            for (Object o : Json.list(rootMap, "profiles")) {
                if (o instanceof Map<?, ?> m && Json.str(m, "name") != null && Json.str(m, "fqbn") != null) {
                    profiles.add(new Profile(Json.str(m, "name"), Json.str(m, "fqbn")));
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Could not read " + file + ": " + e.getMessage());
        }
    }
}
