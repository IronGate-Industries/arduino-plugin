package irongate.arduino;

import java.nio.file.Path;
import java.util.Map;

/** Wires the plugin's services together. rpc is null when run standalone, outside IronC. */
public final class App {
    public final Path pluginDir;
    public final Path dataDir;
    public final Cli cli;
    public final PortWatch watch;
    public final DeviceStore devices;
    public final Profiles profiles;
    public final History history;
    public final LogStore logs = new LogStore();
    public final Plotter.Model plot = new Plotter.Model();
    public final SerialHub hub;
    public final Flasher flasher;
    public final Libraries libraries;
    private final Rpc rpc;
    /** Receives every serial line (received and sent). Set by the panel controller. */
    public volatile java.util.function.Consumer<LogStore.Line> lineListener;

    public App(Path pluginDir, Rpc rpc) {
        this.pluginDir = pluginDir;
        this.dataDir = pluginDir.resolve("cli-data");
        this.rpc = rpc;
        this.cli = new Cli(pluginDir);
        this.watch = new PortWatch(cli);
        this.devices = new DeviceStore(dataDir.resolve("devices.json"));
        this.profiles = new Profiles(dataDir.resolve("profiles.json"));
        this.history = new History(dataDir.resolve("history"), 20);
        this.hub = new SerialHub(cli, line -> {
            logs.add(line);
            plot.add(Plotter.parse(line));
            java.util.function.Consumer<LogStore.Line> listener = lineListener;
            if (listener != null) listener.accept(line);
        });
        this.flasher = new Flasher(cli, watch, hub, devices, history, dataDir.resolve("builds"));
        this.libraries = new Libraries(cli);
    }

    public boolean connected() {
        return rpc != null;
    }

    /** The project folder IronC has open, or null when none is open or running standalone. */
    public Path projectRoot() {
        if (rpc == null) return null;
        try {
            Object r = rpc.call("getProjectRoot", null);
            return r instanceof String s && !s.isBlank() ? Path.of(s) : null;
        } catch (Rpc.RpcException e) {
            System.err.println("getProjectRoot: " + e.getMessage());
            return null;
        }
    }

    public void openFile(Path file) {
        if (rpc == null) {
            System.err.println("open " + file);
            return;
        }
        try {
            rpc.call("openFile", Map.<String, Object>of("path", file.toString()));
        } catch (Rpc.RpcException e) {
            System.err.println("openFile: " + e.getMessage());
        }
    }

    public void notify(String text) {
        if (rpc == null) return;
        try {
            rpc.call("showMessage", Map.<String, Object>of("text", text));
        } catch (Rpc.RpcException e) {
            System.err.println("showMessage: " + e.getMessage());
        }
    }
}
