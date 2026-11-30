package irongate.arduino;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * JSON-RPC over the plugin's stdin and stdout. A reader thread matches replies to calls by id and passes
 * requests from IronC (such as panelInput and buildRequested) to a handler, one at a time, in arrival order.
 * Nothing else may write to stdout, because IronC reads that stream as protocol. Log to stderr only.
 */
public final class Rpc {
    public interface Handler {
        void handle(String method, Map<?, ?> params);
    }

    public static final class RpcException extends RuntimeException {
        public final int code;

        RpcException(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    private final BufferedReader in;
    private final PrintStream out;
    private final AtomicInteger nextId = new AtomicInteger();
    private final Map<Integer, CompletableFuture<Map<?, ?>>> pending = new ConcurrentHashMap<>();
    private final ExecutorService inbound = Executors.newSingleThreadExecutor(r -> daemon(r, "ironc-inbound"));
    private final Thread reader;
    private volatile Handler handler = (method, params) -> { };

    public Rpc(InputStream in, OutputStream out) {
        this.in = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        this.out = new PrintStream(out, true, StandardCharsets.UTF_8);
        this.reader = daemon(this::readLoop, "ironc-rpc-reader");
        this.reader.start();
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    /** Sets the handler for requests from IronC. Set it before any request can arrive. */
    public void onRequest(Handler h) {
        handler = h;
    }

    /** Sends one call and waits up to 60 seconds for its reply. Calls may run from several threads at once. */
    public Object call(String method, Map<String, Object> params) {
        int id = nextId.incrementAndGet();
        CompletableFuture<Map<?, ?>> reply = new CompletableFuture<>();
        pending.put(id, reply);
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("jsonrpc", "2.0");
        request.put("id", id);
        request.put("method", method);
        request.put("params", params == null ? new LinkedHashMap<String, Object>() : params);
        write(request);
        try {
            Map<?, ?> message = reply.get(60, TimeUnit.SECONDS);
            if (message.get("error") instanceof Map<?, ?> error) {
                Object code = error.get("code");
                int c = code instanceof Number n ? n.intValue() : -32000;
                throw new RpcException(c, Json.str(error, "message", "IronC call failed"));
            }
            return message.get("result");
        } catch (TimeoutException e) {
            pending.remove(id);
            throw new RpcException(-32000, "IronC did not answer " + method);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RpcException(-32000, "Interrupted during " + method);
        } catch (ExecutionException e) {
            throw new RpcException(-32000, String.valueOf(e.getCause().getMessage()));
        }
    }

    private synchronized void write(Map<String, Object> message) {
        out.print(Json.write(message) + "\n");
        out.flush();
    }

    /** Blocks until IronC closes the connection, which is when the plugin should exit. */
    public void awaitClose() throws InterruptedException {
        reader.join();
    }

    private void readLoop() {
        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) continue;
                Object parsed;
                try {
                    parsed = Json.parse(line);
                } catch (RuntimeException e) {
                    System.err.println("Bad message from IronC: " + e.getMessage());
                    continue;
                }
                if (!(parsed instanceof Map<?, ?> message)) continue;
                if (message.get("method") instanceof String method) {
                    Map<?, ?> params = message.get("params") instanceof Map<?, ?> p ? p : Map.of();
                    inbound.execute(() -> {
                        try {
                            handler.handle(method, params);
                        } catch (RuntimeException e) {
                            System.err.println("Request " + method + " failed: " + e);
                        }
                    });
                } else if (message.get("id") instanceof Number n) {
                    CompletableFuture<Map<?, ?>> reply = pending.remove(n.intValue());
                    if (reply != null) reply.complete(message);
                }
            }
        } catch (IOException e) {
            System.err.println("Read from IronC failed: " + e.getMessage());
        } finally {
            for (CompletableFuture<Map<?, ?>> reply : pending.values()) {
                reply.completeExceptionally(new RpcException(-32000, "IronC closed the connection"));
            }
            pending.clear();
            inbound.shutdown();
        }
    }
}
