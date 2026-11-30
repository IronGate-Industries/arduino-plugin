package irongate.arduino;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Append-only record of every upload: which firmware, to which board, when, and whether it worked (feature 41). */
public final class Deployments {
    public record Record(Instant time, String deviceKey, String name, String address, String fqbn, String sketch,
                         String firmwareSha256, boolean ok, String detail) {}

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    private final Path file;

    public Deployments(Path file) {
        this.file = file;
    }

    public synchronized void append(Record r) throws IOException {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("time", r.time().toString());
        m.put("deviceKey", r.deviceKey());
        m.put("name", r.name());
        m.put("address", r.address());
        m.put("fqbn", r.fqbn());
        m.put("sketch", r.sketch());
        m.put("sha256", r.firmwareSha256());
        m.put("ok", r.ok());
        m.put("detail", r.detail());
        if (file.getParent() != null) Files.createDirectories(file.getParent());
        Files.writeString(file, Json.write(m) + "\n", StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
    }

    public synchronized List<Record> readAll() throws IOException {
        List<Record> out = new ArrayList<>();
        if (!Files.isRegularFile(file)) return out;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isBlank()) continue;
            if (!(Json.parse(line) instanceof Map<?, ?> m)) continue;
            out.add(new Record(Instant.parse(Json.str(m, "time", Instant.EPOCH.toString())), Json.str(m, "deviceKey", ""),
                    Json.str(m, "name", ""), Json.str(m, "address", ""), Json.str(m, "fqbn", ""), Json.str(m, "sketch", ""),
                    Json.str(m, "sha256", ""), "true".equals(Json.str(m, "ok", "false")), Json.str(m, "detail", "")));
        }
        return out;
    }

    /** Writes a self-contained HTML report, newest first. */
    public synchronized void exportHtml(Path out) throws IOException {
        List<Record> rows = readAll();
        StringBuilder b = new StringBuilder();
        b.append("<!doctype html><html><head><meta charset=\"utf-8\"><title>Firmware deployments</title>");
        b.append("<style>body{font-family:sans-serif;margin:24px}table{border-collapse:collapse;width:100%}")
                .append("td,th{border:1px solid #ccc;padding:4px 8px;font-size:13px;text-align:left}")
                .append(".ok{color:#166534}.fail{color:#b91c1c}</style></head><body>");
        b.append("<h1>Firmware deployments</h1><p>").append(rows.size()).append(" upload(s).</p>");
        b.append("<table><tr><th>Time</th><th>Board</th><th>Port</th><th>Board type</th><th>Sketch</th><th>SHA-256</th><th>Result</th><th>Detail</th></tr>");
        for (int i = rows.size() - 1; i >= 0; i--) {
            Record r = rows.get(i);
            b.append("<tr><td>").append(TS.format(r.time())).append("</td><td>").append(esc(r.name()))
                    .append("</td><td>").append(esc(r.address())).append("</td><td>").append(esc(r.fqbn()))
                    .append("</td><td>").append(esc(r.sketch())).append("</td><td><code>")
                    .append(esc(r.firmwareSha256().length() > 16 ? r.firmwareSha256().substring(0, 16) + "..." : r.firmwareSha256()))
                    .append("</code></td><td class=\"").append(r.ok() ? "ok\">OK" : "fail\">FAILED").append("</td><td>")
                    .append(esc(r.detail())).append("</td></tr>");
        }
        b.append("</table></body></html>\n");
        FileIo.write(out, b.toString());
    }

    public synchronized void exportCsv(Path out) throws IOException {
        StringBuilder b = new StringBuilder("time,name,address,fqbn,sketch,sha256,ok,detail\n");
        for (Record r : readAll()) {
            b.append(csv(r.time().toString())).append(',').append(csv(r.name())).append(',').append(csv(r.address())).append(',')
                    .append(csv(r.fqbn())).append(',').append(csv(r.sketch())).append(',').append(csv(r.firmwareSha256())).append(',')
                    .append(r.ok()).append(',').append(csv(r.detail())).append('\n');
        }
        FileIo.write(out, b.toString());
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String csv(String s) {
        String v = s == null ? "" : s;
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }
}
