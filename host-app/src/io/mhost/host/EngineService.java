package io.mhost.host;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import java.io.File;

import io.mhost.host.ipc.EngineClient;

/**
 * 主进程内的引擎管理者：前台服务 + 绑定 :engine 进程 + 断线重连。
 *
 * 关键修正（v0.1.1）：引擎进程从「startService 的后台 Service」改为
 * 「bindService 绑定」，使其 oom 优先级跟随宿主前台服务，不再被系统
 * 在切后台 10 余秒后回收。
 */
public class EngineService extends Service {

    private static final String CHANNEL_ID = "engine";
    private static final int NOTIFICATION_ID = 1001;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile EngineClient sClient;

    private volatile boolean stopping = false;
    private volatile boolean connecting = false;
    private boolean bound = false;
    private int bindAttempts = 0;

    /** 心跳看门狗：引擎静默死亡时 socket 不一定立即可见，靠 ping 超时兜底。 */
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (stopping) return;
            EngineClient c = sClient;
            if (c != null && System.currentTimeMillis() - c.lastPingAt() > 45_000L) {
                EngineBus.log("心跳超时 45s · 重建连接");
                sClient = null;
                c.closeQuietly();
                connectWithRetry(0);
            }
            MAIN.postDelayed(this, 15_000L);
        }
    };

    public static EngineClient client() {
        return sClient;
    }

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            EngineBus.log("引擎进程已绑定：" + name.getShortClassName());
            bound = true;
            bindAttempts = 0;
            connectWithRetry(0);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            if (stopping) return;
            EngineBus.status("引擎进程断开 · 正在重连");
            sClient = null;
            bound = false;
            if (!stopping && bindAttempts++ < 6) {
                MAIN.postDelayed(EngineService.this::bindEngine, 700);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "引擎", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("本地 Agent 引擎常驻通知");
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIFICATION_ID, buildNotification());
        stopping = false;
        if (!bound) bindEngine();
        MAIN.removeCallbacks(watchdog);
        MAIN.postDelayed(watchdog, 15_000L);
        return START_STICKY;
    }

    private Notification buildNotification() {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("MHost 引擎运行中")
                .setContentText("引擎进程已绑定 · 点按返回")
                .setOngoing(true)
                .setContentIntent(pi);
        return b.build();
    }

    private void bindEngine() {
        if (stopping || bound) return;
        Intent i = new Intent(this, io.mhost.engine.EngineRuntimeService.class);
        try {
            boolean ok = bindService(i, conn, Context.BIND_AUTO_CREATE);
            EngineBus.log("bindService -> " + ok);
            if (!ok) {
                bound = false;
                MAIN.postDelayed(this::bindEngine, 1200);
            }
        } catch (Exception e) {
            EngineBus.log("绑定异常：" + e);
            bound = false;
        }
    }

    private void connectWithRetry(final int round) {
        if (connecting || sClient != null || stopping) return;
        connecting = true;

        Thread t = new Thread(() -> {
            try {
                File token = new File(getFilesDir(), "ipc/engine.token");
                for (int i = 0; i < 60; i++) {
                    if (stopping || sClient != null) return;
                    try {
                        if (token.exists()) {
                            EngineClient c = new EngineClient(token, EngineBus::event);
                            c.setOnDisconnect(() -> {
                                EngineBus.log("IPC 断开 · 准备重连");
                                sClient = null;
                                if (!stopping) {
                                    MAIN.postDelayed(() -> {
                                        connecting = false;
                                        connectWithRetry(0);
                                    }, 800);
                                }
                            });
                            c.connect();
                            sClient = c;
                            EngineBus.markBoot();
                            EngineBus.log("IPC 已连接（第 " + (i + 1) + " 次尝试）");
                            return;
                        }
                    } catch (Exception e) {
                        EngineBus.log("连接重试 #" + (i + 1) + " · " + e.getMessage());
                    }
                    try {
                        Thread.sleep(250);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                }
                EngineBus.status("引擎未就绪：15 秒内未连上 IPC");
            } finally {
                connecting = false;
            }
        }, "engine-connect");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void onDestroy() {
        stopping = true;
        if (sClient != null) {
            sClient.close();
            sClient = null;
        }
        if (bound) {
            try {
                unbindService(conn);
            } catch (Exception ignored) {
            }
            bound = false;
        }
        EngineBus.status("引擎已停止");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}