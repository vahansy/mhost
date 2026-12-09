package io.mhost.host.contract;

/**
 * AVF / pKVM 后端的空槽（架构 §6.1）。
 * 只回答「可不可用」，其余一律 Unsupported —— 成本 40 行，保留未来可能性。
 */
public final class AvfBackend implements RuntimeBackend {

    @Override
    public String id() {
        return "avf";
    }

    @Override
    public boolean available() {
        return false;
    }

    @Override
    public String unavailableReason() {
        return "需要 Android 13+ 且厂商开启 pKVM 并对应用暴露；实际可用设备占比个位数，按架构决定只留空槽";
    }

    @Override
    public void prepare(Progress progress) {
        throw new UnsupportedOperationException("AVF backend not implemented");
    }

    @Override
    public void start() {
        throw new UnsupportedOperationException("AVF backend not implemented");
    }

    @Override
    public void stop(boolean graceful) {
        throw new UnsupportedOperationException("AVF backend not implemented");
    }

    @Override
    public String exec(String[] argv, String cwd) {
        throw new UnsupportedOperationException("AVF backend not implemented");
    }
}