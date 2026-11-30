package irongate.arduino;

import java.nio.file.Path;
import java.util.Arrays;
import javax.swing.SwingUtilities;

/**
 * Entry point. IronC starts this from the plugin folder and talks over stdin/stdout.
 * Run with --standalone to open the window without IronC.
 */
public final class ArduinoPlugin {
    private ArduinoPlugin() {}

    public static void main(String[] args) {
        boolean standalone = Arrays.asList(args).contains("--standalone");
        Path pluginDir = Path.of("").toAbsolutePath();
        Rpc rpc = standalone ? null : new Rpc(System.in, System.out);
        App app = new App(pluginDir, rpc);
        if (rpc != null) {
            Thread hello = new Thread(() -> {
                try {
                    rpc.call("hello", null);
                } catch (RuntimeException e) {
                    System.err.println("hello failed: " + e.getMessage());
                }
            }, "ironc-hello");
            hello.setDaemon(true);
            hello.start();
        }
        SwingUtilities.invokeLater(() -> new MainWindow(app).setVisible(true));
    }
}
