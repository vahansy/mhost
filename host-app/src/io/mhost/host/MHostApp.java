package io.mhost.host;

import android.app.Application;
import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 崩溃兜底：任何未捕获异常先落盘到 files/crash/，再交回系统。
 * 没有这一步，真机闪退只能靠猜。
 */
public class MHostApp extends Application {

    private static Context APP;

    @Override
    public void onCreate() {
        super.onCreate();
        APP = this;
        boot(this, "app.create");
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            boot(APP, "uncaught in " + t.getName());
            writeCrash(APP, e);
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    /** 启动面包屑：崩得早时至少知道走到了哪一步。 */
    public static void boot(Context c, String stage) {
        if (c == null) return;
        try {
            File dir = new File(c.getExternalFilesDir(null), "crash");
            if (!dir.exists() && !dir.mkdirs()) return;
            File f = new File(dir, "boot.log");
            String line = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date())
                    + " " + stage + "\n";
            try (FileOutputStream os = new FileOutputStream(f, true)) {
                os.write(line.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
    }

    public static File writeCrash(Context c, Throwable e) {
        if (c == null) return null;
        try {
            File dir = new File(c.getExternalFilesDir(null), "crash");
            if (!dir.exists() && !dir.mkdirs()) return null;
            String ts = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            File f = new File(dir, "crash-" + ts + ".txt");
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            e.printStackTrace(pw);
            pw.flush();
            String body = "MHost crash\nversion=0.2.1-walk\nthread=" + Thread.currentThread().getName()
                    + "\ntime=" + ts + "\n\n" + sw.toString();
            try (FileOutputStream os = new FileOutputStream(f)) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            return f;
        } catch (Throwable ignored) {
            return null;
        }
    }
}