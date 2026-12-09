package io.mhost.host.runtime;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;

/**
 * v0.2 运行时管理器：rootfs 导入 / sha256 校验 / 解包 / PRoot 健康检查。
 */
public final class RuntimeManager {

    public static final String ROOTFS_NAME = "rootfs-arm64-0.3.0.tar.gz";
    public static final String ROOTFS_SHA256 =
            "47511bf964d7706a93c5d3953b1564de0fae3e33985cbcbc2dec0c40e40cc3ba";
    public static final String DSH_VERSION = "0.2.2-rc.5";

    /** 默认在线下载地址（可在 App 内设置页覆盖）。 */
    public static final String DEFAULT_ROOTFS_URL =
            "https://github.com/vahansy/mhost/releases/latest/download/rootfs-arm64-0.3.0.tar.gz";

    public android.content.SharedPreferences prefs() {
        return ctx.getSharedPreferences("mhost", Context.MODE_PRIVATE);
    }

    public String rootfsUrl() {
        return prefs().getString("rootfs_url", DEFAULT_ROOTFS_URL);
    }

    public String rootfsSha() {
        return prefs().getString("rootfs_sha", "");
    }

    public interface Progress {
        void onProgress(String stage, int pct);
    }

    private final Context ctx;

    public RuntimeManager(Context ctx) {
        this.ctx = ctx;
    }

    public File rootfsDir() {
        return new File(ctx.getFilesDir(), "rootfs");
    }

    public File stagingDir() {
        return new File(ctx.getFilesDir(), "staging");
    }

    public File incomingFile() {
        return new File(ctx.getExternalFilesDir(null), ROOTFS_NAME);
    }

    public boolean isReady() {
        return isReadyFor(RuntimeManager.ROOTFS_NAME);
    }

    /** 检查已安装 rootfs 是否为指定包（含版本），旧版本视为未就绪以触发重装。 */
    public boolean isReadyFor(String packName) {
        File node = new File(rootfsDir(), "usr/local/bin/node");
        File release = new File(rootfsDir(), "etc/mhost-release");
        if (!node.exists() || !release.exists()) return false;
        try {
            String json = new String(java.nio.file.Files.readAllBytes(release.toPath()), "UTF-8");
            org.json.JSONObject o = new org.json.JSONObject(json);
            return packName.startsWith(o.optString("pack"));
        } catch (Exception e) {
            return false;
        }
    }

    /** APK assets 内置 rootfs（v0.2.6 起随包发行，无需下载/导入）。 */
    public boolean hasBundledRootfs() {
        try (java.io.InputStream in = ctx.getAssets().open("rootfs/" + ROOTFS_NAME)) {
            return in != null;
        } catch (Exception e) {
            return false;
        }
    }

    /** 把 assets 里的 rootfs 拷到 incoming 位置，返回 tar 文件。 */
    public File extractBundledRootfs(Progress p) throws Exception {
        File dest = incomingFile();
        File dir = dest.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs()) throw new IOException("mkdir incoming");
        p.onProgress("释放内置 rootfs", 2);
        try (java.io.InputStream in = new java.io.BufferedInputStream(
                ctx.getAssets().open("rootfs/" + ROOTFS_NAME), 1 << 16);
             FileOutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        p.onProgress("内置 rootfs 已释放", 5);
        return dest;
    }

    /** 导入：校验 + 解包。调用方保证在后台线程。 */
    public void install(File tarball, Progress p) throws Exception {
        File root = rootfsDir();
        if (root.exists()) deleteRecursive(root);
        File stage = stagingDir();
        if (stage.exists()) deleteRecursive(stage);
        if (!stage.mkdirs()) throw new IOException("mkdir staging");

        p.onProgress("校验 sha256", 5);
        String actual = sha256(tarball);
        if (!ROOTFS_SHA256.equalsIgnoreCase(actual)) {
            throw new SecurityException("sha256 mismatch: got " + actual);
        }

        p.onProgress("解包 rootfs", 10);
        final int[] lastStep = {0};
        TarExtract.extract(tarGzSafe(tarball), stage, (done, total) -> {
            int pct = 10 + (int) (Math.min(1.0, done / Math.max(1.0, total)) * 85);
            // report each 5% slice only, not every file
            if (pct / 5 > lastStep[0] / 5) {
                lastStep[0] = pct;
                p.onProgress("解包 rootfs", pct);
            }
        });

        if (!new File(stage, "usr/local/bin/node").exists()) {
            throw new IllegalStateException("解包后缺 node，rootfs 损坏");
        }
        writeReleaseFile(stage);

        p.onProgress("切换目录", 96);
        if (!stage.renameTo(root)) {
            copyRecursive(stage, root);
            deleteRecursive(stage);
        }

        File tmp = new File(ctx.getFilesDir(), "tmp");
        if (!tmp.exists() && !tmp.mkdirs()) throw new IOException("mkdir tmp");
        p.onProgress("完成", 100);
    }

    private File tarGzSafe(File f) {
        return f;
    }

    /** PRoot + node 健康检查，返回 node 版本输出。 */
    public HealthResult healthCheck() {
        File nativeDir = new File(ctx.getApplicationInfo().nativeLibraryDir);
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (String lib : new String[]{"libproot.so", "libproot-loader.so", "libtalloc.so.2", "libandroid-shmem.so"}) {
            if (!new File(nativeDir, lib).exists()) missing.add(lib);
        }
        if (!missing.isEmpty()) return HealthResult.fail("native libs missing: " + missing);
        if (!isReady()) return HealthResult.fail("rootfs not installed");

        String[] cmd = ProotCommand.build(
                nativeDir.getAbsolutePath() + "/libproot.so",
                rootfsDir().getAbsolutePath(),
                workspace().getAbsolutePath(),
                home().getAbsolutePath(),
                new String[]{"node", "-e", "console.log('node-in-proot', process.version, process.arch)"});
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            java.util.Map<String, String> env = pb.environment();
            env.put("PROOT_LOADER", nativeDir.getAbsolutePath() + "/libproot-loader.so");
            env.put("PROOT_TMP_DIR", new File(ctx.getFilesDir(), "tmp").getAbsolutePath());
            env.put("LD_LIBRARY_PATH", nativeDir.getAbsolutePath());
            env.put("PROOT_NO_SECCOMP", "1");
            env.put("HOME", home().getAbsolutePath());
            Process proc = pb.start();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            try (InputStream in = proc.getInputStream()) {
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            int code = proc.waitFor();
            String output = new String(out.toByteArray()).trim();
            if (code != 0) {
                return HealthResult.fail("proot exit=" + code + " out=" + output.substring(0, Math.min(300, output.length())));
            }
            return HealthResult.ok(output);
        } catch (Exception e) {
            return HealthResult.fail("health: " + e);
        }
    }

    public File workspace() {
        File f = new File(ctx.getExternalFilesDir(null), "workspace");
        if (!f.exists() && !f.mkdirs()) {
            f = new File(ctx.getFilesDir(), "workspace");
            //noinspection ResultOfMethodCallIgnored
            f.mkdirs();
        }
        return f;
    }

    public File home() {
        File f = new File(ctx.getFilesDir(), "home");
        if (!f.exists()) //noinspection ResultOfMethodCallIgnored
            f.mkdirs();
        return f;
    }

    public String nativeLibDir() {
        String base = ctx.getApplicationInfo().nativeLibraryDir;
        File f = new File(base);
        if (f.exists() && f.isDirectory() && containsProot(f)) return base;
        // OEM variants: some ROMs map lib/<abi> differently; search siblings
        File parent = f.getParentFile();
        if (parent != null && parent.isDirectory()) {
            File[] cands = parent.listFiles();
            if (cands != null) {
                for (File cand : cands) {
                    if (cand.isDirectory() && containsProot(cand)) return cand.getAbsolutePath();
                }
            }
        }
        // last resort: applicationInfo.sourceDir + lib/<abi>
        File apkParent = new File(ctx.getApplicationInfo().sourceDir).getParentFile();
        if (apkParent != null && apkParent.isDirectory()) {
            File[] abiDirs = new File(apkParent, "lib").listFiles();
            if (abiDirs != null) {
                for (File cand : abiDirs) {
                    if (cand.isDirectory() && containsProot(cand)) return cand.getAbsolutePath();
                }
            }
        }
        return base;
    }

    private static boolean containsProot(File dir) {
        return new File(dir, "libproot.so").exists();
    }

    private void writeReleaseFile(File stageRoot) {
        try {
            JSONObject rel = new JSONObject();
            rel.put("pack", "rootfs-arm64-0.3.0");
            rel.put("node", "v24.9.0");
            rel.put("proot", "5.1.107.104");
            rel.put("importedAt", System.currentTimeMillis());
            File f = new File(stageRoot, "etc/mhost-release");
            try (FileOutputStream os = new FileOutputStream(f)) {
                os.write(rel.toString().getBytes("UTF-8"));
            }
        } catch (Exception ignored) {
        }
    }

    public static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new java.io.BufferedInputStream(new FileInputStream(f), 1 << 16)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    static void deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteRecursive(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    static void copyRecursive(File src, File dst) throws IOException {
        if (src.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            dst.mkdirs();
            File[] children = src.listFiles();
            if (children != null) for (File c : children) copyRecursive(c, new File(dst, c.getName()));
        } else {
            try (InputStream in = new FileInputStream(src);
                 FileOutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
        }
    }

    public static final class HealthResult {
        public final boolean ok;
        public final String output;

        private HealthResult(boolean ok, String output) {
            this.ok = ok;
            this.output = output;
        }

        public static HealthResult ok(String out) {
            return new HealthResult(true, out);
        }

        public static HealthResult fail(String why) {
            return new HealthResult(false, why);
        }
    }
}