package io.mhost.engine;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.mhost.host.Json;
import io.mhost.host.runtime.ProotCommand;
import io.mhost.host.runtime.RuntimeManager;

/**
 * 真实引擎：宿主请求 → PRoot 内 node 进程执行 → 输出转为 AgentEvent。
 * v0.2 范围：node -v / npm dsh 安装 / dsh --version 探测。
 * 会话级聊天（dsh-sdk-app JSON-RPC）接在 v0.3。
 */
public final class ProotAgent implements Agent {

    public interface Sink {
        void emit(String line);
    }

    private final Context ctx;
    private final RuntimeManager rt;
    private final Sink sink;
    private final AtomicInteger seq = new AtomicInteger();
    private final AtomicBoolean installing = new AtomicBoolean(false);
    private volatile boolean dshInstalled = false;

    ProotAgent(Context ctx, RuntimeManager rt, Sink sink) {
        this.ctx = ctx;
        this.rt = rt;
        this.sink = sink;
        this.dshInstalled = detectDsh();
    }

    /** dsh 是否已装：以文件系统为准（重启引擎不丢）。 */
    private boolean detectDsh() {
        return new File(rt.rootfsDir(),
                "usr/local/lib/node_modules/@deepseek-ai/dsh/package.json").exists();
    }

    @Override
    public void hello(String id) {
        result(id, Json.obj(
                "version", "0.3.1-walk",
                "engine", "proot",
                "protocol", 1,
                "rootfs", "rootfs-arm64-0.2.0",
                "dsh", dshInstalled ? RuntimeManager.DSH_VERSION : "not-installed",
                "capabilities", Json.obj(
                        "streaming", true,
                        "tools", false,
                        "approvals", false,
                        "plugins", false,
                        "subagents", false,
                        "resume", false)));
    }

    @Override
    public void handle(String id, String method, JSONObject params) {
        switch (method) {
            case "runtime.health":
                health(id);
                break;
            case "runtime.install-dsh":
                installDsh(id);
                break;
            case "runtime.exec":
                exec(id, params.optJSONArray("argv"));
                break;
            case "session.create":
                result(id, Json.obj("session", params.optString("session", "s1"),
                        "workspace", "/workspace"));
                break;
            case "session.send": {
                String text = params.optString("text", "");
                result(id, Json.obj("accepted", true));
                streamEcho(text);
                break;
            }
            case "session.cancel":
                result(id, Json.obj("cancelled", true));
                break;
            case "approval.respond":
                result(id, Json.obj("ok", true));
                break;
            case "engine.shutdown":
                result(id, Json.obj("ok", true));
                break;
            default:
                error(id, "method_not_found", method);
        }
    }

    private void health(String id) {
        RuntimeManager.HealthResult h = rt.healthCheck();
        if (h.ok) {
            result(id, Json.obj("ok", true, "output", h.output));
        } else {
            error(id, "health_failed", h.output);
        }
    }

    private void installDsh(String id) {
        if (dshInstalled) {
            result(id, Json.obj("ok", true, "cached", true));
            return;
        }
        if (!installing.compareAndSet(false, true)) {
            error(id, "busy", "install in progress");
            return;
        }
        new Thread(() -> {
            try {
                event("engine.log", "npm install @deepseek-ai/dsh@"
                        + RuntimeManager.DSH_VERSION + "（npmmirror）… 3–10 分钟，期间可切后台");
                String[] argv = {"npm", "install", "-g",
                        "@deepseek-ai/dsh@" + RuntimeManager.DSH_VERSION,
                        "--no-audit", "--no-fund", "--loglevel", "info"};
                final int[] lines = {0};
                RunResult r = runInProot(argv, 30 * 60_000L, line -> {
                    if (line == null || line.isEmpty()) return;
                    lines[0]++;
                    // 每 10 行透传一次，既能看到心跳又不刷屏
                    if (lines[0] % 10 == 1) {
                        event("engine.log", line.length() > 200 ? line.substring(0, 200) + "…" : line);
                    }
                });
                if (r.code == 0) {
                    dshInstalled = true;
                    event("engine.log", "dsh 安装完成（exit 0，共 " + lines[0] + " 行输出）");
                    result(id, Json.obj("ok", true, "lines", lines[0],
                            "output", tail(r.output, 600)));
                } else {
                    event("engine.log", "dsh 安装失败 exit=" + r.code);
                    error(id, "install_failed", tail(r.output, 600));
                }
            } catch (Exception e) {
                event("engine.log", "dsh 安装异常：" + e);
                error(id, "install_failed", String.valueOf(e));
            } finally {
                installing.set(false);
            }
        }, "dsh-install").start();
    }

    private void exec(String id, org.json.JSONArray argvJson) {
        if (argvJson == null || argvJson.length() == 0) {
            error(id, "bad_params", "argv required");
            return;
        }
        final String[] argv = new String[argvJson.length()];
        for (int i = 0; i < argv.length; i++) argv[i] = argvJson.optString(i);
        new Thread(() -> {
            try {
                RunResult r = runInProot(argv, 60_000L);
                result(id, Json.obj("code", r.code, "output", tail(r.output, 2000)));
            } catch (Exception e) {
                error(id, "exec_failed", String.valueOf(e));
            }
        }, "proot-exec").start();
    }

    private void streamEcho(String text) {
        String body = "（PRoot 引擎）" + text;
        for (int i = 0; i < body.length(); i += 6) {
            event("assistant.delta", body.substring(i, Math.min(body.length(), i + 6)));
            try {
                Thread.sleep(30);
            } catch (InterruptedException e) {
                return;
            }
        }
        event("assistant.done", "m-" + System.currentTimeMillis());
        event("session.usage", null);
    }

    private RunResult runInProot(String[] argv, long timeoutMs) throws Exception {
        return runInProot(argv, timeoutMs, null);
    }

    private RunResult runInProot(String[] argv, long timeoutMs,
                                 java.util.function.Consumer<String> onLine) throws Exception {
        File nativeDir = new File(rt.nativeLibDir());
        String[] cmd = ProotCommand.build(
                nativeDir.getAbsolutePath() + "/libproot.so",
                rt.rootfsDir().getAbsolutePath(),
                rt.workspace().getAbsolutePath(),
                rt.home().getAbsolutePath(),
                argv);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.put("PROOT_LOADER", nativeDir.getAbsolutePath() + "/libproot-loader.so");
        env.put("PROOT_TMP_DIR", new File(ctx.getFilesDir(), "tmp").getAbsolutePath());
        env.put("LD_LIBRARY_PATH", nativeDir.getAbsolutePath());
        env.put("PROOT_NO_SECCOMP", "1");

        Process proc = pb.start();
        StringBuilder out = new StringBuilder();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new BufferedInputStream(proc.getInputStream()), "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                out.append(line).append('\n');
                if (onLine != null) {
                    try {
                        onLine.accept(line);
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            try {
                int code = proc.exitValue();
                return new RunResult(code, out.toString());
            } catch (IllegalThreadStateException e) {
                if (System.currentTimeMillis() > deadline) {
                    proc.destroy();
                    return new RunResult(-1, out + "\n(timeout)");
                }
                Thread.sleep(100);
            }
        }
    }

    private void event(String t, String extra) {
        JSONObject e = Json.obj("t", t, "seq", seq.incrementAndGet());
        if (extra != null) try {
            e.put("text", extra);
        } catch (org.json.JSONException ignored) {
        }
        sink.emit(Json.obj("event", e).toString());
    }

    @Override
    public void result(String id, JSONObject result) {
        sink.emit(Json.obj("id", id, "result", result).toString());
    }

    @Override
    public void error(String id, String code, String message) {
        sink.emit(Json.obj("id", id, "error", Json.obj("code", code, "message", message)).toString());
    }

    private static String tail(String s, int n) {
        if (s == null) return "";
        s = s.trim();
        return s.length() > n ? s.substring(s.length() - n) : s;
    }

    private static final class RunResult {
        final int code;
        final String output;

        RunResult(int code, String output) {
            this.code = code;
            this.output = output;
        }
    }
}