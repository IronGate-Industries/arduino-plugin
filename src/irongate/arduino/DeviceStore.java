package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-board settings keyed by device, so they survive port changes: nickname, manually identified
 * board type, last port, monitor baud rate and saved console commands.
 */
public final class DeviceStore {
    public static final class Device {
        public final String key;
        public String nickname = "";
        public String fqbn;
        public String lastAddress;
        public int baud = 115200;
        public final List<String> commands = new ArrayList<>();

        Device(String key) { this.key = key; }
    }

    private final Path file;
    private final Map<String, Device> devices = new LinkedHashMap<>();

    public DeviceStore(Path file) {
        this.file = file;
        load();
    }

    public synchronized Device device(String key) {
        return devices.computeIfAbsent(key, Device::new);
    }

    public synchronized Device find(String key) {
        return devices.get(key);
    }

    public synchronized void setNickname(String key, String nickname) throws IOException {
        device(key).nickname = nickname == null ? "" : nickname.strip();
        save();
    }

    public synchronized void setFqbn(String key, String fqbn) throws IOException {
        device(key).fqbn = blankToNull(fqbn);
        save();
    }

    public synchronized void setBaud(String key, int baud) throws IOException {
        device(key).baud = baud;
        save();
    }

    public synchronized void rememberAddress(String key, String address) throws IOException {
        Device d = device(key);
        if (address.equals(d.lastAddress)) return;
        d.lastAddress = address;
        save();
    }

    public synchronized void addCommand(String key, String command) throws IOException {
        device(key).commands.add(command);
        save();
    }

    public synchronized void removeCommand(String key, int index) throws IOException {
        List<String> c = device(key).commands;
        if (index >= 0 && index < c.size()) {
            c.remove(index);
            save();
        }
    }

    /** Manual board type if set, otherwise what arduino-cli detected. */
    public synchronized String fqbnFor(Boards.Port port) {
        Device d = devices.get(port.deviceKey());
        if (d != null && d.fqbn != null) return d.fqbn;
        return port.suggestedFqbn();
    }

    /** Nickname if set, otherwise the detected board name. */
    public synchronized String nameFor(Boards.Port port) {
        Device d = devices.get(port.deviceKey());
        if (d != null && !d.nickname.isBlank()) return d.nickname;
        return port.boardName();
    }

    private void save() throws IOException {
        List<Object> list = new ArrayList<>();
        for (Device d : devices.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", d.key);
            m.put("nickname", d.nickname);
            m.put("fqbn", d.fqbn);
            m.put("lastAddress", d.lastAddress);
            m.put("baud", d.baud);
            m.put("commands", d.commands);
            list.add(m);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("devices", list);
        FileIo.write(file, Json.write(root));
    }

    private void load() {
        if (!Files.isRegularFile(file)) return;
        try {
            Object root = Json.parse(Files.readString(file));
            if (!(root instanceof Map<?, ?> rootMap)) return;
            for (Object o : Json.list(rootMap, "devices")) {
                if (!(o instanceof Map<?, ?> m)) continue;
                String key = Json.str(m, "key");
                if (key == null) continue;
                Device d = new Device(key);
                d.nickname = Json.str(m, "nickname", "");
                d.fqbn = blankToNull(Json.str(m, "fqbn"));
                d.lastAddress = Json.str(m, "lastAddress");
                if (m.get("baud") instanceof Number n) d.baud = n.intValue();
                for (Object c : Json.list(m, "commands")) d.commands.add(String.valueOf(c));
                devices.put(key, d);
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("Could not read " + file + ": " + e.getMessage());
        }
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
