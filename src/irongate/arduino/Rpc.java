package irongate.arduino;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.BufferedReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JSON-RPC client over the plugin's stdin and stdout. Nothing else may write to stdout,
 * because IronC reads that stream as protocol. Log to stderr only.
 */
public final class Rpc {
    public static final class RpcException extends RuntimeException {
        public final int code;

        RpcException(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    private final BufferedReader in;
    private final PrintStream out;
    private int nextId;

    public Rpc(InputStream in, OutputStream out) {
        this.in = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        this.out = new PrintStream(out, true, StandardCharsets.UTF_8);
    }

    /** Sends one call and waits for its reply. Calls are serialized, so replies stay in order. */
    public synchronized Object call(String method, Map<String, Object> params) {
        nextId++;
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("jsonrpc", "2.0");
        request.put("id", nextId);
        request.put("method", method);
        request.put("params", params == null ? new LinkedHashMap<String, Object>() : params);
        out.print(Json.write(request) + "\n");
        out.flush();
        try {
            String line = in.readLine();
            if (line == null) throw new RpcException(-32000, "IronC closed the connection");
            Object parsed = Json.parse(line);
            if (!(parsed instanceof Map<?, ?> reply)) throw new RpcException(-32600, "Reply is not an object");
            if (reply.get("error") instanceof Map<?, ?> error) {
                Object code = error.get("code");
                int c = code instanceof Number n ? n.intValue() : -32000;
                throw new RpcException(c, Json.str(error, "message", "IronC call failed"));
            }
            return reply.get("result");
        } catch (IOException e) {
            throw new RpcException(-32000, e.getMessage());
        }
    }
}
