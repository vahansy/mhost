package io.mhost.host.ipc;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import io.mhost.host.EngineBus;
import io.mhost.host.Json;

/**
 * NDJSON 客户端：一行一条 JSON-RPC 消息。
 * 握手用 token（写在应用私有目录，0600），防止同机其他应用连上引擎 socket。
 */
public final class EngineClient {

    public interface EventSink {
        void onEvent(JSONObject event);
    }

    private final File tokenFile;
    private final AtomicLong seq = new AtomicLong();
    private final Map<String, Consumer<JSONObject>> pending = new ConcurrentHashMap<>();

    private LocalSocket socket;
    private BufferedWriter out;
    private volatile boolean running;
    private volatile boolean userClosed;
    private volatile long lastPingAt = System.currentTimeMillis();
    private Runnable onDisconnect;
    private final EventSink eventSink;

    public EngineClient(File tokenFile, EventSink eventSink) {
        this.tokenFile = tokenFile;
        this.eventSink = eventSink;
    }

    public void setOnDisconnect(Runnable r) {
        this.onDisconnect = r;
    }

    public long lastPingAt() {
        return lastPingAt;
    }

    public void connect() throws Exception {
        socket = new LocalSocket();
        socket.connect(new LocalSocketAddress(Protocol.SOCKET_NAME, LocalSocketAddress.Namespace.ABSTRACT));
        out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
        running = true;

        Thread reader = new Thread(this::readLoop, "engine-reader");
        reader.setDaemon(true);
        reader.start();

        String token = readToken();
        call(Protocol.M_HELLO, Json.obj(
                "token", token,
                "protocol", Protocol.PROTOCOL_VERSION,
                "client", "mhost-host/0.1.2-walk"
        ), resp -> {
            if (resp.has("error")) {
                EngineBus.status("握手失败：" + resp.optJSONObject("error"));
            } else {
                EngineBus.status("引擎就绪 · " + resp.optJSONObject("result"));
            }
        });
    }

    public void call(String method, JSONObject params, Consumer<JSONObject> cb) {
        String id = String.valueOf(seq.incrementAndGet());
        JSONObject msg = Json.obj(
                "id", id,
                "method", method,
                "params", params == null ? new JSONObject() : params
        );
        if (cb != null) pending.put(id, cb);
        send(msg.toString());
    }

    public void sendText(String session, String text) {
        call("session.send", Json.obj("session", session, "text", text), resp -> {
            if (resp.has("error")) EngineBus.log("session.send 错误: " + resp.optJSONObject("error"));
        });
    }

    public void respondApproval(String session, String id, String decision) {
        call("approval.respond", Json.obj("session", session, "id", id, "decision", decision),
                resp -> EngineBus.log("审批已提交：" + decision + " " + id));
    }

    private void send(String line) {
        synchronized (this) {
            try {
                if (out != null) {
                    out.write(line);
                    out.write('\n');
                    out.flush();
                }
            } catch (Exception e) {
                EngineBus.log("IPC 发送失败：" + e);
            }
        }
    }

    private void readLoop() {
        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while (running && (line = in.readLine()) != null) {
                if (line.isEmpty()) continue;
                JSONObject msg;
                try {
                    msg = new JSONObject(line);
                } catch (Exception e) {
                    EngineBus.log("非法报文：" + line);
                    continue;
                }
                if (msg.has("event")) {
                    JSONObject ev = msg.getJSONObject("event");
                    if ("engine.ping".equals(ev.optString("t"))) {
                        lastPingAt = System.currentTimeMillis();
                        continue;
                    }
                    if (eventSink != null) eventSink.onEvent(msg.getJSONObject("event"));
                    continue;
                }
                String id = msg.optString("id", null);
                Consumer<JSONObject> cb = id == null ? null : pending.remove(id);
                if (cb != null) cb.accept(msg);
            }
        } catch (Exception e) {
            if (running) EngineBus.status("IPC 断开：" + e.getMessage());
        } finally {
            running = false;
            if (!userClosed && onDisconnect != null) {
                onDisconnect.run();
            }
        }
    }

    private String readToken() throws Exception {
        for (int i = 0; i < 100; i++) {
            if (tokenFile.exists() && tokenFile.length() > 0) {
                byte[] buf = new byte[(int) tokenFile.length()];
                try (FileInputStream in = new FileInputStream(tokenFile)) {
                    //noinspection ResultOfMethodCallIgnored
                    in.read(buf);
                }
                return new String(buf, StandardCharsets.UTF_8).trim();
            }
            Thread.sleep(100);
        }
        throw new IllegalStateException("engine token 不存在");
    }

    public void closeQuietly() {
        userClosed = true;
        running = false;
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {
        }
        socket = null;
        out = null;
    }

    public void close() {
        userClosed = true;
        running = false;
        try {
            call(Protocol.M_SHUTDOWN, new JSONObject(), null);
        } catch (Exception ignored) {
        }
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {
        }
        socket = null;
        out = null;
    }
}