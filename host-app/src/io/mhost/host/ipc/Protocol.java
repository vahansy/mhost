package io.mhost.host.ipc;

/** 宿主进程与 :engine 进程共享的 IPC 常量。改动 = 破坏性变更，需同步升 schema。 */
public final class Protocol {

    public static final String SOCKET_NAME = "mhost.engine.v1";
    public static final int PROTOCOL_VERSION = 1;

    public static final String M_HELLO = "host.hello";
    public static final String M_BOOT = "engine.boot";
    public static final String M_SHUTDOWN = "engine.shutdown";

    private Protocol() {
    }
}