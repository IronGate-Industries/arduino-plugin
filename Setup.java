// Compatibility entry point for source checkouts. The JAR also installs directly.
import java.util.ArrayList;
import java.util.List;

public class Setup {
    public static void main(String[] args) throws Exception {
        var command = new ArrayList<>(List.of("java", "-jar", "dist/arduino-plugin.jar"));
        command.addAll(List.of(args));
        System.exit(new ProcessBuilder(command).inheritIO().start().waitFor());
    }
}
