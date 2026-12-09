package io.mhost.engine;

import org.json.JSONObject;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.mhost.host.Json;

/**
 * 第 1 周的模拟引擎：用最小实现验证 AgentEvent 契约。
 * 它刻意只做四件事：握手、建会话、流式回显、审批请求。
 * 真实 dsh 接入后，本类整体替换为 DshAdapter（同一事件契约）。
 */
final class MockAgent implements Agent {

    public interface Sink {
        void emit(String line);
    }

    private final Sink sink;
    private final AtomicInteger seq = new AtomicInteger();
    private final AtomicInteger sends = new AtomicInteger();
    private final Map<String, AtomicBoolean> sessions = new ConcurrentHashMap<>();

    public MockAgent(Sink sink) {
        this.sink = sink;
    }

    public void hello(String id) {
        result(id, Json.obj(
                "version", "0.2.0-walk",
                "engine", "mock",
                "protocol", 1,
                "capabilities", Json.obj(
                        "streaming", true,
                        "tools", false,
                        "approvals", true,
                        "plugins", false,
                        "subagents", false,
                        "resume", false)));
    }

    public void handle(String id, String method, JSONObject params) {
        switch (method) {
            case "session.create": {
                String sid = params.optString("session", "s1");
                sessions.putIfAbsent(sid, new AtomicBoolean(false));
                result(id, Json.obj("session", sid,
                        "workspace", params.optString("workspace", "/workspace")));
                break;
            }
            case "session.send": {
                String sid = params.optString("session", "s1");
                String text = params.optString("text", "");
                sessions.putIfAbsent(sid, new AtomicBoolean(false));
                result(id, Json.obj("accepted", true));
                stream(sid, text);
                break;
            }
            case "session.cancel": {
                AtomicBoolean flag = sessions.get(params.optString("session", "s1"));
                if (flag != null) flag.set(true);
                result(id, Json.obj("cancelled", true));
                break;
            }
            case "approval.respond": {
                result(id, Json.obj("ok", true, "decision", params.optString("decision")));
                break;
            }
            case "engine.shutdown": {
                result(id, Json.obj("ok", true));
                break;
            }
            default:
                error(id, "method_not_found", method);
        }
    }

    public void result(String id, JSONObject result) {
        sink.emit(Json.obj("id", id, "result", result).toString());
    }

    public void error(String id, String code, String message) {
        sink.emit(Json.obj("id", id, "error", Json.obj("code", code, "message", message)).toString());
    }

    private void event(JSONObject event) {
        sink.emit(Json.obj("event", event).toString());
    }

    private void stream(String sid, String text) {
        final AtomicBoolean cancel = sessions.computeIfAbsent(sid, k -> new AtomicBoolean(false));
        cancel.set(false);
        sends.incrementAndGet();

        Thread t = new Thread(() -> {
            String body = "（走查版模拟引擎）收到：" + text + "\n\n"
                    + "这条回复经过：UI → 前台服务 → :engine 独立进程 → NDJSON 流式返回。"
                    + "第 2 周起，同一位置替换为 PRoot 里的真实 dsh 引擎，事件契约不变。";
            for (int i = 0; i < body.length() && !cancel.get(); i += 5) {
                String chunk = body.substring(i, Math.min(body.length(), i + 5));
                event(Json.obj("t", "assistant.delta", "seq", seq.incrementAndGet(), "text", chunk));
                try {
                    Thread.sleep(40);
                } catch (InterruptedException e) {
                    return;
                }
            }
            if (cancel.get()) return;

            event(Json.obj("t", "assistant.done",
                    "seq", seq.incrementAndGet(),
                    "messageId", "m-" + System.currentTimeMillis()));

            if (sends.get() >= 2) {
                event(Json.obj("t", "approval.request",
                        "seq", seq.incrementAndGet(),
                        "req", Json.obj(
                                "id", "a-" + System.currentTimeMillis(),
                                "kind", "exec",
                                "summary", "执行 npm test（模拟审批）",
                                "detail", "工作区：/workspace/demo\n命令：npm test\n影响：只读，不写文件",
                                "risk", "medium",
                                "rememberable", true)));
            }

            event(Json.obj("t", "session.usage",
                    "seq", seq.incrementAndGet(),
                    "tokensIn", 128,
                    "tokensOut", body.length() / 2));
        }, "mock-stream");
        t.setDaemon(true);
        t.start();
    }
}
