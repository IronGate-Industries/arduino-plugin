package irongate.arduino;

import java.nio.file.Path;

/**
 * Entry point. IronC starts this from the plugin folder and talks over stdin and stdout. The plugin has no window:
 * its tabs are panels inside IronC's terminal area, and its build tool appears in IronC's run configuration menu.
 */
public final class ArduinoPlugin {
    private ArduinoPlugin() {}

    public static void main(String[] args) throws InterruptedException {
        Path pluginDir = Path.of("").toAbsolutePath();
        Rpc rpc = new Rpc(System.in, System.out);
        App app = new App(pluginDir, rpc);
        PluginUi ui = new PluginUi(app, rpc);
        rpc.onRequest(ui::onRequest);
        try {
            rpc.call("hello", null);
        } catch (Rpc.RpcException e) {
            System.err.println("hello failed: " + e.getMessage());
        }
        ui.start();
        rpc.awaitClose();
    }
}
