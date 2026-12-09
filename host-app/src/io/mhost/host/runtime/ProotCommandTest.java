package io.mhost.host.runtime;

/**
 * JVM 单测：不依赖 Android，云电脑直接跑。
 * javac 后：java -cp classes io.mhost.host.runtime.ProotCommandTest
 */
public final class ProotCommandTest {

    private static int failed = 0;

    public static void main(String[] args) {
        String[] cmd = ProotCommand.build(
                "/nativelib/libproot.so",
                "/data/files/rootfs",
                "/data/files/workspace",
                "/data/files/home",
                new String[]{"node", "-v"});

        check("has fake root", "-0".equals(cmd[1]));
        check("has rootfs", idx(cmd, "/data/files/rootfs") > 0);
        check("maps workspace", has(cmd, "/data/files/workspace:/workspace"));
        check("maps home", has(cmd, "/data/files/home:/root"));
        check("workdir", idx(cmd, "/workspace") > 0);
        check("uses env", idx(cmd, "/usr/bin/env") > 0 && has(cmd, "-i"));
        check("passes argv", "node".equals(cmd[cmd.length - 2]) && "-v".equals(cmd[cmd.length - 1]));
        check("describe", ProotCommand.describe(cmd).contains("proot"));
        check("binds dev/proc/sys", has(cmd, "-b") && has(cmd, "/dev") && has(cmd, "/proc") && has(cmd, "/sys"));

        System.out.println(failed == 0 ? "PASS ProotCommandTest" : "FAIL " + failed);
        if (failed > 0) System.exit(1);
    }

    private static int idx(String[] a, String v) {
        for (int i = 0; i < a.length; i++) if (v.equals(a[i])) return i;
        return -1;
    }

    private static boolean has(String[] a, String v) {
        return idx(a, v) >= 0;
    }

    private static void check(String name, boolean ok) {
        if (!ok) {
            failed++;
            System.out.println("FAIL check: " + name);
        }
    }

    private ProotCommandTest() {
    }
}