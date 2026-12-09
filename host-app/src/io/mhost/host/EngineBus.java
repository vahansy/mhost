package io.mhost.host;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 宿主进程内的事件总线。
 * 只暴露「状态 / 日志 / 引擎事件」，不暴露任何 View ——
 * 这是第 3 周替换 UI 技术栈时下层不需要改的原因。
 */
public final class EngineBus {

    public interface Listener {
        void onStatus(String status);
        void onLog(String line);
        void onEvent(JSONObject event);
    }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int MAX_LOG_CHARS = 120_000;
    private static final StringBuilder LOG = new StringBuilder();
    private static final SimpleDateFormat TS = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private static volatile String status = "空闲";
    private static volatile long lastEventAt = System.currentTimeMillis();
    private static volatile long bootAt = 0;

    private EngineBus() {
    }

    public static void register(Listener l) {
        if (!LISTENERS.contains(l)) LISTENERS.add(l);
    }

    public static void unregister(Listener l) {
        LISTENERS.remove(l);
    }

    public static void status(String s) {
        status = s;
        append("STATUS " + s);
        MAIN.post(() -> {
            for (Listener l : LISTENERS) l.onStatus(s);
        });
    }

    public static String status() {
        return status;
    }

    public static void log(String line) {
        append(line);
        MAIN.post(() -> {
            for (Listener l : LISTENERS) l.onLog(line);
        });
    }

    public static void event(JSONObject e) {
        lastEventAt = System.currentTimeMillis();
        MAIN.post(() -> {
            for (Listener l : LISTENERS) l.onEvent(e);
        });
    }

    public static void markBoot() {
        bootAt = System.currentTimeMillis();
    }

    public static long bootAt() {
        return bootAt;
    }

    public static long lastEventAt() {
        return lastEventAt;
    }

    public static synchronized String logSnapshot() {
        return LOG.toString();
    }

    private static synchronized void append(String line) {
        String stamped = "[" + TS.format(new Date()) + "] " + line + "\n";
        LOG.append(stamped);
        if (LOG.length() > MAX_LOG_CHARS) {
            LOG.delete(0, LOG.length() - MAX_LOG_CHARS);
        }
    }
}