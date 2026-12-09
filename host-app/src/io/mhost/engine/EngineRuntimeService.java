package io.mhost.engine;

import android.app.Service;
import android.content.Intent;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Binder;
import android.os.IBinder;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.mhost.host.ipc.Protocol;
import io.mhost.host.runtime.ProotCommand;
import io.mhost.host.runtime.RuntimeManager;

/**
 * :engine 独立进程。
 * v0.2：rootfs 就绪 → 真实 PRoot 引擎（node 起进程，dsh 安装检测）；
 *       rootfs 未就绪 → Mock 引擎（与 v0.1 行为一致）。
 * IPC 协议保持 NDJSON v1，宿主无感知切换。
 */
public class EngineRuntimeService extends Service {

    private static final String TAG = "MHostEngine";

    private volatile boolean running = true;
    private LocalServerSocket server;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final IBinder binder = new Binder();

    @Override
    public void onCreate() {
        super.onCreate();
        Thread t = new Thread(this::serve, "engine-accept");
        t.setDaemon(true);
        t.start();
    }

    private void serve() {
        try {
            File dir = new File(getFilesDir(), "ipc");
            if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("mkdir ipc failed");

            File tokenFile = new File(dir, "engine.token");
            String token = UUID.randomUUID().toString();
            try (FileOutputStream fos = new FileOutputStream(tokenFile)) {
                fos.write(token.getBytes(StandardCharsets.UTF_8));
            }
            tokenFile.setReadable(false, false);
            tokenFile.setWritable(false, false);
            tokenFile.setReadable(true, true);
            tokenFile.setWritable(true, true);

            server = new LocalServerSocket(Protocol.SOCKET_NAME);

            while (running) {
                LocalSocket socket = server.accept();
                pool.execute(() -> handle(socket, token));
            }
        } catch (Exception e) {
            android.util.Log.e(TAG, "server failed", e);
        }
    }

    private void handle(LocalSocket socket, String expectedToken) {
        RuntimeManager rt = new RuntimeManager(this);
        boolean realEngine = rt.isReady();

        try (BufferedReader in = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
             BufferedWriter out = new BufferedWriter(
                     new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))) {

            Agent agent = realEngine
                    ? new ProotAgent(this, rt, line -> emit(out, line))
                    : new MockAgent(line -> emit(out, line));

            android.util.Log.i(TAG, "engine mode: " + (realEngine ? "proot" : "mock"));

            // 心跳
            Thread hb = new Thread(() -> {
                try {
                    while (true) {
                        Thread.sleep(10_000L);
                        synchronized (out) {
                            out.write(io.mhost.host.Json.obj("event", io.mhost.host.Json.obj(
                                    "t", "engine.ping", "ts", System.currentTimeMillis())).toString());
                            out.write('\n');
                            out.flush();
                        }
                    }
                } catch (Exception ignored) {
                }
            }, "engine-heartbeat");
            hb.setDaemon(true);
            hb.start();

            boolean authed = false;
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isEmpty()) continue;
                JSONObject msg;
                try {
                    msg = new JSONObject(line);
                } catch (Exception e) {
                    continue;
                }
                String id = msg.optString("id", null);
                String method = msg.optString("method", "");
                JSONObject params = msg.optJSONObject("params");
                if (params == null) params = new JSONObject();

                if (Protocol.M_HELLO.equals(method)) {
                    if (!expectedToken.equals(params.optString("token"))) {
                        agent.error(id, "auth", "invalid token");
                        break;
                    }
                    authed = true;
                    agent.hello(id);
                    continue;
                }
                if (!authed) {
                    agent.error(id, "auth", "hello required");
                    break;
                }
                agent.handle(id, method, params);
            }
        } catch (Exception e) {
            android.util.Log.e(TAG, "client error", e);
        }
    }

    private void emit(BufferedWriter out, String line) {
        synchronized (out) {
            try {
                out.write(line);
                out.write('\n');
                out.flush();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        running = false;
        try {
            if (server != null) server.close();
        } catch (Exception ignored) {
        }
        pool.shutdownNow();
        super.onDestroy();
    }
}