package io.mhost.host.runtime;

import java.util.ArrayList;
import java.util.List;

/**
 * PRoot 启动命令的纯函数构造器。
 * 不依赖 Android API —— 在云电脑上被 JVM 单测覆盖，不等真机才发现 argv 拼错。
 */
public final class ProotCommand {

    private ProotCommand() {
    }

    /**
     * @param prootBin  nativeLibraryDir/libproot.so（Android 10+ 只允许 exec 原生库目录）
     * @param rootfs    rootfs 根目录
     * @param workspace 宿主侧工作区（映射到 /workspace）
     * @param home      宿主侧 home（映射到 /root）
     * @param argv      在 guest 内执行的命令
     */
    public static String[] build(String prootBin,
                                 String rootfs,
                                 String workspace,
                                 String home,
                                 String[] argv) {
        List<String> cmd = new ArrayList<>();
        cmd.add(prootBin);
        cmd.add("-0");
        cmd.add("-r");
        cmd.add(rootfs);
        cmd.add("-b");
        cmd.add("/dev");
        cmd.add("-b");
        cmd.add("/proc");
        cmd.add("-b");
        cmd.add("/sys");
        cmd.add("-b");
        cmd.add(home + ":/root");
        cmd.add("-b");
        cmd.add(workspace + ":/workspace");
        cmd.add("-w");
        cmd.add("/workspace");
        cmd.add("/usr/bin/env");
        cmd.add("-i");
        cmd.add("HOME=/root");
        cmd.add("PATH=/usr/local/bin:/usr/bin:/bin");
        cmd.add("TERM=xterm-256color");
        for (String a : argv) cmd.add(a);
        return cmd.toArray(new String[0]);
    }

    /** 供日志展示用，不用于执行。 */
    public static String describe(String[] argv) {
        StringBuilder sb = new StringBuilder();
        for (String a : argv) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(a.contains(" ") ? "\"" + a + "\"" : a);
        }
        return sb.toString();
    }
}