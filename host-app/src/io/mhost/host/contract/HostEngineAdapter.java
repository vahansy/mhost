package io.mhost.host.contract;

import io.mhost.host.ipc.EngineClient;

/**
 * 把 EngineClient 适配成 AgentAdapter。
 * 现在指向 MockAgent；第 2 周 EngineRuntimeService 里换成 PRoot + dsh 后，本类不变。
 */
public final class HostEngineAdapter implements AgentAdapter {

    private final EngineClient client;

    public HostEngineAdapter(EngineClient client) {
        this.client = client;
    }

    @Override
    public String id() {
        return "mock";
    }

    @Override
    public String version() {
        return "0.1.0-walk";
    }

    @Override
    public void boot() {
        // 握手在 EngineClient.connect() 内完成，这里保留生命周期位置
    }

    @Override
    public String createSession(String workspace) {
        // 走查版由引擎固定 s1；正式版会等 result 回来再返回
        client.call("session.create", io.mhost.host.Json.obj("session", "s1", "workspace", workspace), null);
        return "s1";
    }

    @Override
    public void send(String session, String text) {
        client.sendText(session, text);
    }

    @Override
    public void respondApproval(String session, String approvalId, String decision) {
        client.respondApproval(session, approvalId, decision);
    }

    @Override
    public void cancel(String session) {
        client.call("session.cancel", io.mhost.host.Json.obj("session", session), null);
    }
}