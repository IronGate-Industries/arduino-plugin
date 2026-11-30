package irongate.arduino;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;
import java.util.concurrent.TimeUnit;

/** One open serial monitor, run through "arduino-cli monitor". */
public final class SerialSession {
    public enum LineEnding {
        NONE(""), LF("\n"), CRLF("\r\n"), CR("\r");

        public final String text;

        LineEnding(String text) { this.text = text; }

        @Override
        public String toString() {
            return name();
        }
    }

    private final Cli cli;
    private final String address;
    private final String label;
    private final int baud;
    private final Consumer<LogStore.Line> sink;
    private Process process;

    public SerialSession(Cli cli, String address, String label, int baud, Consumer<LogStore.Line> sink) {
        this.cli = cli;
        this.address = address;
        this.label = label;
        this.baud = baud;
        this.sink = sink;
    }

    public String address() { return address; }

    public String label() { return label; }

    public int baud() { return baud; }

    public synchronized void start() throws IOException {
        if (process != null && process.isAlive()) return;
        process = cli.start(List.of("monitor", "-p", address, "-c", "baudrate=" + baud));
        pump(process.getInputStream(), false);
        pump(process.getErrorStream(), true);
    }

    private void pump(InputStream in, boolean error) {
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    sink.accept(new LogStore.Line(Instant.now(), label, address, line, false, error));
                }
            } catch (IOException ignored) {
                // Port closed; the session is over.
            }
        }, "monitor-" + address);
        t.setDaemon(true);
        t.start();
    }

    public synchronized boolean running() {
        return process != null && process.isAlive();
    }

    public synchronized void send(byte[] bytes) throws IOException {
        if (process == null || !process.isAlive()) throw new IOException("Monitor for " + address + " is not running");
        process.getOutputStream().write(bytes);
        process.getOutputStream().flush();
        sink.accept(new LogStore.Line(Instant.now(), label, address, printable(bytes), true, false));
    }

    private static String printable(byte[] bytes) {
        StringBuilder b = new StringBuilder();
        for (byte x : bytes) {
            if (x == '\n') b.append("\\n");
            else if (x == '\r') b.append("\\r");
            else if (x >= 0x20 && x < 0x7f) b.append((char) x);
            else b.append(String.format("\\x%02x", x & 0xff));
        }
        return b.toString();
    }

    /** Parses "0A FF 10" or "0AFF10" into bytes. */
    public static byte[] parseHex(String text) {
        String clean = text.replaceAll("[\\s,]", "");
        if (clean.isEmpty() || clean.length() % 2 != 0 || !clean.matches("[0-9A-Fa-f]+")) {
            throw new IllegalArgumentException("Hex needs pairs of digits, like 0A FF 10");
        }
        byte[] out = new byte[clean.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(clean.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    public synchronized void stop() {
        if (process == null) return;
        process.destroy();
        try {
            if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly();
            process.waitFor(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
        process = null;
    }
}
