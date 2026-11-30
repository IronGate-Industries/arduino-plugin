package irongate.arduino;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Compiles one sketch against several profiles and reports flash and RAM use for each. */
public final class BuildMatrix {
    public record Row(String profile, String fqbn, boolean ok, BuildReport.Usage usage, String error) {}

    private BuildMatrix() {}

    public static List<Row> run(Cli cli, Path sketchFile, Path buildRoot, List<Profiles.Profile> profiles)
            throws IOException {
        List<Row> rows = new ArrayList<>();
        Path sketchDir = sketchFile.toAbsolutePath().getParent();
        for (Profiles.Profile p : profiles) {
            Path dir = buildRoot.resolve("matrix").resolve(p.name().replaceAll("[^A-Za-z0-9_.-]", "_"));
            Cli.Result r = cli.run(List.of("compile", "-b", p.fqbn(), "--build-path", dir.toString(),
                    sketchDir.toString()), Duration.ofMinutes(15));
            BuildReport.Usage usage = BuildReport.usage(r.stdout() + "\n" + r.stderr());
            rows.add(new Row(p.name(), p.fqbn(), r.ok(), usage, r.ok() ? null : r.summary()));
        }
        return rows;
    }
}
