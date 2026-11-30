package irongate.arduino;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * compile_commands.json for editor IntelliSense (feature 40). Partial: the entries are built from the compile command
 * the Arduino CLI prints with --verbose. Indexers that need exact flags should be checked against a real build.
 */
public final class CompileDb {
    private static final Pattern COMPILE = Pattern.compile("^\\s*(\\S+(?:gcc|g\\+\\+|clang\\S*|cc|c\\+\\+))\\s+(.*)$");

    private CompileDb() {}

    /** Takes verbose compile output, returns one entry per compiler line that names a .cpp or .c file. */
    public static List<Map<String, Object>> fromVerbose(String verbose, Path sketchDir) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String line : verbose.split("\\R")) {
            Matcher m = COMPILE.matcher(line);
            if (!m.matches()) continue;
            String args = m.group(2);
            String src = null;
            for (String tok : args.split("\\s+")) {
                String t = tok.replace("\"", "");
                if (t.endsWith(".cpp") || t.endsWith(".c")) src = t;
            }
            if (src == null) continue;
            Map<String, Object> e = new java.util.LinkedHashMap<>();
            e.put("directory", sketchDir.toString());
            e.put("file", src);
            e.put("command", m.group(1) + " " + args);
            out.add(e);
        }
        return out;
    }

    public static void write(Path file, List<Map<String, Object>> entries) throws IOException {
        Files.createDirectories(file.getParent());
        FileIo.write(file, Json.write(entries));
    }
}
