package irongate.arduino;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Minimal GDB machine-interface client (feature 20). Runs gdb --interpreter=mi3 on an ELF file and sends commands.
 * Responses start with ^ (result), *stopped marks a stop. Only the commands the debugger panel uses are wrapped.
 * Tested here against host gdb; AVR and ARM targets need the board's gdb and a debug probe, which are not tested.
 */
public final class GdbMi implements AutoCloseable {
    private final Process process;
    private final BufferedWriter in;
    private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
    private final Thread reader;
    private int token = 1;

    public GdbMi(Path gdb, Path elf) throws IOException {
        process = new ProcessBuilder(gdb.toString(), "--interpreter=mi3", "-q", "--nx", elf.toString()).start();
        in = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        reader = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) lines.add(line);
            } catch (IOException ignored) {
                // Process closed.
            }
            lines.add("(closed)");
        }, "gdb-mi-reader");
        reader.setDaemon(true);
        reader.start();
    }

    /** Sends a command and collects the lines up to and including the result record (^done, ^error, ...). */
    public List<String> command(String cmd, long timeoutMs) throws IOException, InterruptedException {
        int t = token++;
        in.write(t + cmd + "\n");
        in.flush();
        List<String> out = new ArrayList<>();
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) throw new IOException("gdb did not answer: " + cmd);
            String line = lines.poll(left, TimeUnit.MILLISECONDS);
            if (line == null) continue;
            if (line.equals("(closed)")) throw new IOException("gdb exited");
            out.add(line);
            if (line.startsWith(t + "^")) return out;
        }
    }

    public List<String> command(String cmd) throws IOException, InterruptedException {
        return command(cmd, 10_000);
    }

    /** Lines that arrived since the last call, for example *stopped records. */
    public List<String> drain() {
        List<String> out = new ArrayList<>();
        lines.drainTo(out);
        return out;
    }

    public static boolean isError(List<String> response) {
        return response.stream().anyMatch(l -> l.contains("^error"));
    }

    public List<String> setBreakpoint(String location) throws IOException, InterruptedException {
        return command("-break-insert " + location);
    }

    /** Starts the program and waits for the *stopped record (the result ^running arrives first). */
    public List<String> run() throws IOException, InterruptedException {
        List<String> out = command("-exec-run");
        out.addAll(waitForStop(10_000));
        return out;
    }

    public List<String> cont() throws IOException, InterruptedException {
        List<String> out = command("-exec-continue");
        out.addAll(waitForStop(10_000));
        return out;
    }

    /** Collects asynchronous records until a *stopped (or *exited) record arrives. */
    public List<String> waitForStop(long timeoutMs) throws IOException, InterruptedException {
        List<String> out = new ArrayList<>();
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) throw new IOException("program did not stop within " + timeoutMs + " ms");
            String line = lines.poll(left, TimeUnit.MILLISECONDS);
            if (line == null) continue;
            if (line.equals("(closed)")) throw new IOException("gdb exited");
            out.add(line);
            if (line.startsWith("*stopped") || line.startsWith("*exited")) return out;
        }
    }

    public List<String> backtrace() throws IOException, InterruptedException {
        return command("-stack-list-frames");
    }

    public List<String> evaluate(String expr) throws IOException, InterruptedException {
        return command("-data-evaluate-expression \"" + expr.replace("\"", "\\\"") + "\"");
    }

    @Override
    public void close() {
        try {
            in.write("-gdb-exit\n");
            in.flush();
        } catch (IOException ignored) {
            // Already closed.
        }
        process.destroy();
    }
}
