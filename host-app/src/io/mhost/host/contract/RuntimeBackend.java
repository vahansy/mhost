package io.mhost.host.contract;

/**
 * 运行时候选实现（契约见 contracts/contracts.ts）。
 * 第 1 周只定义接口 + 空槽，避免把 PRoot 写死进宿主。
 */
public interface RuntimeBackend {

    String id();

    boolean available();

    String unavailableReason();

    void prepare(Progress progress) throws Exception;

    void start() throws Exception;

    void stop(boolean graceful) throws Exception;

    String exec(String[] argv, String cwd) throws Exception;

    interface Progress {
        void onProgress(int percent, String stage);
    }
}