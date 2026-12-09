package io.mhost.host;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.net.Uri;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import io.mhost.host.runtime.RuntimeManager;

import java.io.BufferedInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity implements EngineBus.Listener {

    private static final int BG = 0xFF0F1216;
    private static final int CARD = 0xFF161B22;
    private static final int INK = 0xFFE6EDF3;
    private static final int MUTED = 0xFF8B949E;
    private static final int ACCENT = 0xFF3FD0C9;

    private TextView statusView;
    private TextView chatView;
    private TextView logView;
    private ScrollView chatScroll;
    private ScrollView logScroll;

    private final StringBuilder chatBuf = new StringBuilder();
    private static final int REQ_PICK_ROOTFS = 41;

    private RuntimeManager runtime;
    private TextView runtimeView;
    private int logLines = 0;
    private int promptIndex = 0;

    private static final String[] PROMPTS = {
            "帮我看下这个工作区，列一下目录结构",
            "写一个划词翻译插件，装好我要直接用",
            "把这轮会话整理成可回放的技能脚本"
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MHostApp.boot(this, "activity.create");
        try {
            runtime = new RuntimeManager(this);
            buildUi();
            MHostApp.boot(this, "ui.built");
            EngineBus.register(this);
            onStatus(EngineBus.status());
            if (chatBuf.length() > 0) chatView.setText(chatBuf.toString());
            replayLogTail();
            requestNotificationPermission();
            ensureRootfs();
            MHostApp.boot(this, "activity.ready");
        } catch (Throwable t) {
            MHostApp.boot(this, "bootstrap.failed");
            showCrash(t);
        }
    }

    private void showCrash(Throwable t) {
        File f = MHostApp.writeCrash(this, t);
        java.io.StringWriter sw = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(sw));
        TextView tv = new TextView(this);
        tv.setTextSize(10);
        tv.setTextColor(0xFFFF6B6B);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(14), dp(14), dp(14), dp(14));
        tv.setText("启动失败\n\n" + sw + "\n\n崩溃已写入：\n"
                + (f == null ? "(写文件失败)" : f.getAbsolutePath()));
        android.widget.Button copy = new android.widget.Button(this);
        copy.setText("复制错误信息");
        copy.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("mhost-crash", sw.toString()));
            toast("已复制到剪贴板");
        });
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(copy);
        box.addView(tv);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        setContentView(sv);
    }

    @Override
    protected void onDestroy() {
        EngineBus.unregister(this);
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 手机竖屏 / 手机横屏 / 平板横屏 / 分屏：全都重排，状态与日志不丢
        buildUi();
        onStatus(EngineBus.status());
        if (chatBuf.length() > 0) chatView.setText(chatBuf.toString());
        replayLogTail();
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    /** 断点：>=600dp 视为平板/大屏，用两栏；否则单栏。 */
    private boolean isWide() {
        return getResources().getConfiguration().smallestScreenWidthDp >= 600;
    }

    private void buildUi() {
        boolean wide = isWide();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = wide ? 22 : 16;
        root.setPadding(dp(pad), dp(14), dp(pad), dp(12));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("MHost");
        title.setTextSize(wide ? 24 : 22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(INK);

        TextView sub = new TextView(this);
        sub.setText("走查版 0.1 · 独立引擎进程 · NDJSON IPC" + (wide ? " · 平板双栏" : ""));
        sub.setTextSize(11);
        sub.setTextColor(MUTED);
        sub.setPadding(dp(10), 0, 0, 0);

        header.addView(title);
        header.addView(sub);
        root.addView(header);

        if (wide) {
            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.HORIZONTAL);
            int mt = dp(12);
            LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
            bodyLp.topMargin = mt;

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            body.addView(left, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.MATCH_PARENT, 3f));

            LinearLayout right = new LinearLayout(this);
            right.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.MATCH_PARENT, 2f);
            rightLp.leftMargin = dp(12);
            body.addView(right, rightLp);

            left.addView(buildStatusCard());
            left.addView(buildChatCard(0, 1f));
            left.addView(buildButtons());
            right.addView(buildLogCard(1f));

            root.addView(body, bodyLp);
        } else {
            root.addView(buildStatusCard());
            root.addView(buildChatCard(dp(150), 0f));
            root.addView(buildButtons());
            root.addView(buildLogCard(1f));
        }

        setContentView(root);
    }

    private TextView buildStatusCard() {
        statusView = new TextView(this);
        statusView.setTextSize(12);
        statusView.setTextColor(INK);
        statusView.setLineSpacing(dp(3), 1f);
        statusView.setPadding(dp(12), dp(10), dp(12), dp(10));
        statusView.setBackground(card());
        statusView.setText("运行时    PRoot / rootfs 未安装（第 1 周模拟引擎）\n"
                + "引擎      空闲\n"
                + "IPC       独立进程 · NDJSON v1\n"
                + "插件      0 · 插件宿主未接入");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusView.setLayoutParams(lp);
        return statusView;
    }

    private ScrollView buildChatCard(int fixedHeight, float weight) {
        chatView = new TextView(this);
        chatView.setTextSize(14);
        chatView.setTextColor(INK);
        chatView.setLineSpacing(dp(4), 1f);
        chatView.setText("（尚未连接引擎）");

        chatScroll = new ScrollView(this);
        chatScroll.setBackground(card());
        chatScroll.setPadding(dp(14), dp(12), dp(14), dp(12));
        chatScroll.addView(chatView);

        if (fixedHeight > 0) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, fixedHeight);
            lp.topMargin = dp(10);
            chatScroll.setLayoutParams(lp);
        } else {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, weight);
            lp.topMargin = dp(10);
            chatScroll.setLayoutParams(lp);
        }
        return chatScroll;
    }

    private LinearLayout buildButtons() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        LinearLayout row0 = new LinearLayout(this);
        row0.setOrientation(LinearLayout.HORIZONTAL);
        row0.setPadding(0, dp(10), 0, 0);
        row0.addView(button("导入rootfs", 0xFF1B2A33, ACCENT, v -> importRootfs()));
        row0.addView(button("下载rootfs", 0xFF1B2A33, ACCENT, v -> downloadRootfs()));
        row0.addView(button("设置URL", 0xFF21262D, INK, v -> setRootfsUrl()));
        wrap.addView(row0);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, dp(10), 0, 0);
        row1.addView(button("启动引擎", ACCENT, 0xFF06110F, v -> startEngine()));
        row1.addView(button("停止", 0xFF21262D, INK, v -> stopEngine()));
        row1.addView(button("发消息", 0xFF21262D, INK, v -> sendText()));
        wrap.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, dp(8), 0, 0);
        row2.addView(button("装dsh", 0xFF1B2A33, ACCENT, v -> installDsh()));
        row2.addView(button("健康检查", 0xFF21262D, INK, v -> healthCheck()));
        row2.addView(button("导出诊断", 0xFF21262D, INK, v -> exportDiag()));
        row2.addView(button("清屏", 0xFF21262D, MUTED, v -> clear()));
        row2.addView(button("占位", 0x0016161B, 0xFF161B22, v -> { }));
        wrap.addView(row2);
        return wrap;
    }

    private ScrollView buildLogCard(float weight) {
        logView = new TextView(this);
        logView.setTextSize(10);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextColor(0xFF9DA7B3);
        logView.setText("日志就绪。\n");

        logScroll = new ScrollView(this);
        logScroll.setBackground(card());
        logScroll.setPadding(dp(10), dp(8), dp(10), dp(8));
        logScroll.addView(logView);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, weight);
        lp.topMargin = dp(10);
        logScroll.setLayoutParams(lp);
        logLines = 1;
        return logScroll;
    }

    private GradientDrawable card() {
        GradientDrawable d = new GradientDrawable();
        d.setColor(CARD);
        d.setCornerRadius(dp(10));
        d.setStroke(dp(1), 0xFF232A33);
        return d;
    }

    private TextView button(String text, int bg, int fg, View.OnClickListener l) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(12);
        v.setTextColor(fg);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(12), dp(9), dp(12), dp(9));
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(dp(9));
        v.setBackground(d);
        v.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(6);
        v.setLayoutParams(lp);
        return v;
    }

    private void replayLogTail() {
        String snap = EngineBus.logSnapshot();
        if (snap.isEmpty()) return;
        String[] lines = snap.split("\n");
        int from = Math.max(0, lines.length - 80);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.length; i++) sb.append(lines[i]).append('\n');
        logView.setText(sb.toString());
        logLines = lines.length - from;
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void startEngine() {
        EngineBus.log("用户操作 · 启动引擎");
        ensureRootfs();
        Intent i = new Intent(this, EngineService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        appendLog("已请求启动引擎服务 · 模式：" + (runtime.isReady() ? "PRoot" : "Mock"));
    }

    // ---- v0.2 运行时操作 ----

    private void ensureRootfs() {
        if (runtime.isReady()) return;
        if (!runtime.hasBundledRootfs()) return;
        appendLog("检测到内置 rootfs，开始自动安装（首次约 1–3 分钟）…");
        new Thread(() -> {
            try {
                File tar = runtime.extractBundledRootfs((stage, pct) ->
                        EngineBus.log("[" + pct + "%] " + stage));
                runtime.install(tar, (stage, pct) ->
                        EngineBus.log("[" + pct + "%] " + stage));
                runOnUiThread(() -> {
                    appendLog("rootfs 就绪（内置版）");
                    onStatus(EngineBus.status());
                });
            } catch (Exception e) {
                runOnUiThread(() -> appendLog("内置 rootfs 安装失败：" + e.getMessage()));
            }
        }, "auto-rootfs").start();
    }

    private void importRootfs() {
        EngineBus.log("用户操作 · 导入 rootfs");
        File incoming = runtime.incomingFile();
        if (!incoming.exists()) {
            appendLog("请选择 " + RuntimeManager.ROOTFS_NAME + "（系统文件选择器）");
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("*/*");
            try {
                startActivityForResult(pick, REQ_PICK_ROOTFS);
            } catch (Exception e) {
                appendLog("打不开文件选择器：" + e);
            }
            return;
        }
        doInstall(incoming);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_ROOTFS || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        new Thread(() -> {
            try {
                File dest = runtime.incomingFile();
                File dir = dest.getParentFile();
                if (dir != null && !dir.exists() && !dir.mkdirs()) throw new IllegalStateException("mkdir");
                try (java.io.InputStream in = getContentResolver().openInputStream(uri);
                     java.io.FileOutputStream out = new java.io.FileOutputStream(dest)) {
                    if (in == null) throw new IllegalStateException("open stream failed");
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                runOnUiThread(() -> {
                    appendLog("已拷贝 rootfs：" + dest.getAbsolutePath());
                    doInstall(dest);
                });
            } catch (Throwable t) {
                runOnUiThread(() -> appendLog("拷贝失败：" + t));
            }
        }, "copy-rootfs").start();
    }

    private void downloadRootfs() {
        final String url0 = runtime.rootfsUrl();
        EngineBus.log("用户操作 · 在线下载 rootfs\nURL: " + url0);
        File dest = new File(getFilesDir(), RuntimeManager.ROOTFS_NAME);
        new Thread(() -> {
            try {
                // manually follow redirects: HttpURLConnection refuses cross-domain jumps
                String url = url0;
                HttpURLConnection conn = null;
                int hops = 0;
                while (true) {
                    conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setInstanceFollowRedirects(false);
                    conn.setConnectTimeout(20000);
                    conn.setReadTimeout(30000);
                    int code = conn.getResponseCode();
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        String next = conn.getHeaderField("Location");
                        conn.disconnect();
                        hops++;
                        if (hops > 6 || next == null || next.isEmpty()) {
                            final int hopCount = hops;
                        runOnUiThread(() -> appendLog("重定向过多或丢失（" + hopCount + "跳）"));
                            return;
                        }
                        EngineBus.log("重定向 #" + hops + " → " + next);
                        url = next;
                        continue;
                    }
                    if (code != 200) {
                        final String failUrl = url;
                        runOnUiThread(() -> appendLog("下载失败：HTTP " + code + " @ " + failUrl));
                        conn.disconnect();
                        return;
                    }
                    break;
                }
                long total = conn.getContentLength();
                EngineBus.log("开始下载 " + String.format(Locale.US, "%.1f MB", total / 1048576.0));
                InputStream in = new BufferedInputStream(conn.getInputStream(), 1 << 16);
                FileOutputStream out = new FileOutputStream(dest);
                byte[] buf = new byte[1 << 16];
                long read = 0;
                int n;
                int lastPct = -1;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    read += n;
                    if (total > 0) {
                        int pct = (int) (read * 100 / total);
                        if (pct / 5 > lastPct / 5) {
                            lastPct = pct;
                            EngineBus.log("[下载 " + pct + "%] "
                                    + String.format(Locale.US, "%.1f/%.1f MB",
                                    read / 1048576.0, total / 1048576.0));
                        }
                    } else if (read % (16 << 20) < (1 << 16)) {
                        EngineBus.log("[已下载 " + String.format(Locale.US, "%.0f MB", read / 1048576.0) + "]");
                    }
                }
                out.close();
                in.close();
                conn.disconnect();
                EngineBus.log("下载完成 " + String.format(Locale.US, "%.1f MB", read / 1048576.0));

                String want = runtime.rootfsSha().trim();
                if (!want.isEmpty()) {
                    String got = RuntimeManager.sha256(dest);
                    if (!got.equalsIgnoreCase(want)) {
                        EngineBus.log("sha256 不匹配，已删除下载文件\n期望 " + want + "\n实际 " + got);
                        //noinspection ResultOfMethodCallIgnored
                        dest.delete();
                        runOnUiThread(() -> appendLog("校验失败，请检查「设置URL」里的 sha256"));
                        return;
                    }
                    EngineBus.log("sha256 校验通过");
                } else {
                    // no sha configured: verify against the built-in pack hash if name matches
                    if (RuntimeManager.ROOTFS_NAME.equals(dest.getName())
                            && dest.length() > 0
                            && !RuntimeManager.ROOTFS_SHA256.equalsIgnoreCase(RuntimeManager.sha256(dest))) {
                        EngineBus.log("下载包与内置 sha256 不符（可能是新版在线包，继续安装但仍记录）");
                    }
                }
                runOnUiThread(() -> doInstall(dest));
            } catch (Exception e) {
                runOnUiThread(() -> appendLog("下载异常：" + e.getMessage()));
                EngineBus.log("下载异常: " + e);
            }
        }, "download-rootfs").start();
    }

    private void setRootfsUrl() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), 0);

        TextView l1 = new TextView(this);
        l1.setText("下载 URL");
        l1.setTextColor(MUTED);
        l1.setTextSize(11);
        final android.widget.EditText urlEt = new android.widget.EditText(this);
        urlEt.setText(runtime.rootfsUrl());
        urlEt.setTextSize(11);
        urlEt.setSingleLine(false);
        urlEt.setMaxLines(3);

        TextView l2 = new TextView(this);
        l2.setText("sha256（留空则跳过校验）");
        l2.setTextColor(MUTED);
        l2.setTextSize(11);
        l2.setPadding(0, dp(10), 0, 0);
        final android.widget.EditText shaEt = new android.widget.EditText(this);
        shaEt.setText(runtime.rootfsSha());
        shaEt.setTextSize(11);
        shaEt.setSingleLine(false);
        shaEt.setMaxLines(3);

        box.addView(l1);
        box.addView(urlEt);
        box.addView(l2);
        box.addView(shaEt);

        new AlertDialog.Builder(this)
                .setTitle("rootfs 下载设置")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    runtime.prefs().edit()
                            .putString("rootfs_url", urlEt.getText().toString().trim())
                            .putString("rootfs_sha", shaEt.getText().toString().trim())
                            .apply();
                    EngineBus.log("设置已保存：url=" + urlEt.getText().toString().trim()
                            + " sha=" + (shaEt.getText().toString().trim().isEmpty() ? "(空)" : "(已设置)"));
                    appendLog("下载设置已保存");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void doInstall(File incoming) {
        appendLog("开始导入（校验 + 解包，约 1–3 分钟）…");
        new Thread(() -> {
            try {
                runtime.install(incoming, (stage, pct) ->
                        EngineBus.log("[" + pct + "%] " + stage));
                runOnUiThread(() -> {
                    appendLog("rootfs 导入完成");
                    onStatus(EngineBus.status());
                    toast("rootfs 就绪");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    appendLog("导入失败：" + e.getMessage());
                    toast("导入失败，看日志");
                });
            }
        }, "import-rootfs").start();
    }

    private void healthCheck() {
        EngineBus.log("用户操作 · 健康检查");
        new Thread(() -> {
            RuntimeManager.HealthResult h = runtime.healthCheck();
            EngineBus.log(h.ok
                    ? "健康检查通过：" + h.output
                    : "健康检查失败：" + h.output);
        }, "health").start();
    }

    private void installDsh() {
        EngineBus.log("用户操作 · 安装 dsh");
        if (!runtime.isReady()) {
            appendLog("rootfs 未就绪，先装运行时（打开 App 时会自动装）");
            toast("rootfs 未就绪");
            return;
        }
        startEngineIfNeeded();
        if (EngineService.client() == null) {
            // engine may take a second to bind; retry shortly
            appendLog("引擎连接中…2 秒后自动重试");
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(this::installDsh, 2000);
            return;
        }
        EngineBus.log("npm install @deepseek-ai/dsh@" + RuntimeManager.DSH_VERSION + " 已提交给引擎");
        EngineService.client().call("runtime.install-dsh", new org.json.JSONObject(), resp -> {
            if (resp.has("error")) {
                EngineBus.log("dsh 安装失败：" + resp.optJSONObject("error"));
            } else {
                EngineBus.log("dsh 安装结果：" + resp.optJSONObject("result"));
            }
        });
    }

    private void startEngineIfNeeded() {
        if (EngineService.client() == null && !runtime.isReady()) return;
        if (EngineService.client() == null) {
            Intent i = new Intent(this, EngineService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        }
    }

    private void stopEngine() {
        EngineBus.log("用户操作 · 停止引擎");
        stopService(new Intent(this, EngineService.class));
        appendLog("已请求停止引擎服务");
        onStatus("引擎已停止");
    }

    private void sendText() {
        if (EngineService.client() == null) {
            appendLog("引擎未连接：请先点「启动引擎」");
            return;
        }
        String text = PROMPTS[promptIndex++ % PROMPTS.length];
        EngineBus.log("用户操作 · 发消息：“" + text + "”");
        chatBuf.setLength(0);
        chatView.setText("你：" + text + "\n\n");
        EngineService.client().sendText("s1", text);
        appendLog("→ session.send: " + text);
    }

    private void clear() {
        chatBuf.setLength(0);
        logView.setText("");
        logLines = 0;
        chatView.setText("");
    }

    private void exportDiag() {
        try {
            File dir = new File(getExternalFilesDir(null), "diag");
            if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("mkdir failed");
            String ts = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            String body = "MHost diagnostics\n"
                    + "version=" + BuildConfigVersion.VERSION + "\n"
                    + "device=" + Build.MANUFACTURER + " " + Build.MODEL + "\n"
                    + "android=" + Build.VERSION.RELEASE + " sdk=" + Build.VERSION.SDK_INT + "\n"
                    + "abi=" + (Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "?") + "\n"
                    + "screen=" + getResources().getConfiguration().screenWidthDp + "x"
                    + getResources().getConfiguration().screenHeightDp + "dp sw="
                    + getResources().getConfiguration().smallestScreenWidthDp + "\n"
                    + "uptimeMs=" + (EngineBus.bootAt() == 0 ? 0 : System.currentTimeMillis() - EngineBus.bootAt()) + "\n"
                    + "lastEventAgoMs=" + (System.currentTimeMillis() - EngineBus.lastEventAt()) + "\n"
                    + "chatChars=" + chatBuf.length() + "\n"
                    + "status=" + EngineBus.status() + "\n\n"
                    + EngineBus.logSnapshot();
            File f = new File(dir, "mhost-diag-" + ts + ".txt");
            try (FileOutputStream os = new FileOutputStream(f)) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            toast("已导出：" + f.getAbsolutePath());
            appendLog("诊断已导出：" + f.getAbsolutePath());
        } catch (Exception e) {
            toast("导出失败：" + e.getMessage());
        }
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_LONG).show();
    }

    @Override
    public void onStatus(String status) {
        if (statusView == null) return;
        statusView.setText("运行时    " + runtimeLine() + "\n"
                + "引擎      " + status + "\n"
                + "IPC       独立进程 · NDJSON v1\n"
                + "插件      0 · 插件宿主未接入");
    }

    private String runtimeLine() {
        boolean ready = runtime.isReady();
        return ready ? "PRoot · rootfs 0.2.0 · 就绪" : "rootfs 未安装（待导入 tar.gz）";
    }

    @Override
    public void onLog(String line) {
        appendLog(line);
    }

    private void appendLog(String line) {
        if (logView == null) return;
        if (logLines > 350) {
            logView.setText("(较早日志已截断)\n");
            logLines = 0;
        }
        logView.append(line + "\n");
        logLines++;
        logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    @Override
    public void onEvent(JSONObject e) {
        String t = e.optString("t");
        switch (t) {
            case "assistant.delta":
                chatBuf.append(e.optString("text"));
                chatView.setText(chatBuf.toString());
                chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
                break;
            case "assistant.done":
                chatBuf.append("\n");
                appendLog("assistant.done messageId=" + e.optString("messageId"));
                break;
            case "approval.request": {
                JSONObject req = e.optJSONObject("req");
                if (req == null) break;
                String id = req.optString("id");
                String summary = req.optString("summary");
                String detail = req.optString("detail");
                appendLog("审批请求：" + summary);
                new AlertDialog.Builder(this)
                        .setTitle("需要批准 · " + req.optString("risk"))
                        .setMessage(summary + "\n\n" + detail)
                        .setPositiveButton("允许", (d, w) -> respond(id, "allow"))
                        .setNeutralButton("仅一次", (d, w) -> respond(id, "allow_once"))
                        .setNegativeButton("拒绝", (d, w) -> respond(id, "deny"))
                        .show();
                break;
            }
            case "session.usage":
                appendLog("usage in=" + e.optInt("tokensIn") + " out=" + e.optInt("tokensOut"));
                break;
            case "tool.call":
                appendLog("tool.call " + e.optString("name"));
                break;
            case "tool.result":
                appendLog("tool.result " + e.optString("preview"));
                break;
            case "engine.log":
                EngineBus.log("引擎 · " + e.optString("text"));
                break;
            default:
                appendLog("event " + t);
        }
    }

    private void respond(String id, String decision) {
        EngineBus.log("用户操作 · 审批 " + decision + " / " + id);
        if (EngineService.client() != null) {
            EngineService.client().respondApproval("s1", id, decision);
        }
        appendLog("审批决定：" + decision);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    static final class BuildConfigVersion {
        static final String VERSION = "0.3.1-walk";
    }
}