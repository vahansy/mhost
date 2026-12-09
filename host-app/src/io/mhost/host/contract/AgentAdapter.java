package io.mhost.host.contract;

/**
 * 引擎适配器契约。第 1 周由 HostEngineAdapter（Mock）实现；
 * 第 2 周替换为 DshAdapter，宿主 UI 不感知。
 */
public interface AgentAdapter {

    String id();

    String version();

    void boot() throws Exception;

    String createSession(String workspace) throws Exception;

    void send(String session, String text) throws Exception;

    void respondApproval(String session, String approvalId, String decision) throws Exception;

    void cancel(String session) throws Exception;
}