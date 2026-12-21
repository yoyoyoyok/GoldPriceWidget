package com.goldwidget.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.Toast;

import java.util.Locale;

/**
 * 极简 3 分钟实时盯盘前台服务（Android 14-17 / HyperOS 防冻结）：
 * 仅在开启盯盘期间显示一条静音低优先级状态通知，顺便展示当前行情与剩余时长，
 * 3 分钟到期、息屏或点通知内「停止」后自动移除通知并销毁服务。
 */
public class LiveWatchService extends Service {
    public static final String ACTION_STOP_LIVE = "com.goldwidget.app.ACTION_STOP_LIVE";
    private static final String CHANNEL_ID = "gold_live_watch_silent";
    private static final int NOTIF_ID = 2001;
    private static final long DURATION_MS = 3 * 60 * 1000L;
    private static final long TICK_MS = 20 * 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private long stopAtMs = 0L;
    private boolean registered = false;

    private final BroadcastReceiver screenOffReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) stopLiveWatch();
        }
    };

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (System.currentTimeMillis() >= stopAtMs || (pm != null && !pm.isInteractive())) {
                stopLiveWatch();
                return;
            }
            WidgetUpdater.refreshAsync(getApplicationContext(), false, () ->
                    handler.post(() -> {
                        if (System.currentTimeMillis() < stopAtMs) {
                            updateForegroundNotification();
                        }
                    }));
            handler.postDelayed(this, TICK_MS);
        }
    };

    public static void toggle(Context ctx) {
        if (Prefs.isLiveWatchActive(ctx)) {
            Prefs.setLiveWatchUntil(ctx, 0L);
            ctx.stopService(new Intent(ctx, LiveWatchService.class));
            Prefs.invalidateRenderSig(ctx);
            WidgetUpdater.updateAllWidgetsFromCache(ctx);
        } else {
            Prefs.setLiveWatchUntil(ctx, System.currentTimeMillis() + DURATION_MS);
            Prefs.invalidateRenderSig(ctx);
            WidgetUpdater.updateAllWidgetsFromCache(ctx);
            try {
                ctx.startForegroundService(new Intent(ctx, LiveWatchService.class));
            } catch (Exception ignored) {
                Prefs.setLiveWatchUntil(ctx, 0L);
                Prefs.invalidateRenderSig(ctx);
                WidgetUpdater.updateAllWidgetsFromCache(ctx);
                WidgetUpdater.refreshAsync(ctx, true);
                new Handler(Looper.getMainLooper()).post(() ->
                        Toast.makeText(ctx.getApplicationContext(),
                                "已执行单次刷新（开启后台盯盘请先在 App 放行电池优化）",
                                Toast.LENGTH_SHORT).show());
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP_LIVE.equals(intent.getAction())) {
            stopLiveWatch();
            return START_NOT_STICKY;
        }

        stopAtMs = System.currentTimeMillis() + DURATION_MS;
        Prefs.setLiveWatchUntil(this, stopAtMs);

        Notification notif = buildLiveNotification();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Exception e) {
            stopLiveWatch();
            return START_NOT_STICKY;
        }

        if (!registered) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenOffReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(screenOffReceiver, filter);
            }
            registered = true;
        }
        handler.removeCallbacks(tickRunnable);
        handler.post(tickRunnable);
        return START_NOT_STICKY;
    }

    private Notification buildLiveNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "实时盯盘（静音）", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ch.setSound(null, null);
            ch.enableVibration(false);
            nm.createNotificationChannel(ch);
        }

        WatchEntry entry = Prefs.getActiveSymbol(this, 0);
        GoldData data = Prefs.loadCacheBySecid(this, entry.secid);
        long remainSec = Math.max(0L, (stopAtMs - System.currentTimeMillis()) / 1000L);
        String remainStr = (remainSec / 60) + "分" + String.format(Locale.US, "%02d", remainSec % 60) + "秒";

        String title;
        String content;
        if (data != null && !data.points.isEmpty()) {
            double pct = data.getChangePercent();
            String sign = pct >= 0 ? "+" : "";
            String fmt = "%s %." + entry.decimals + "f (%s%.2f%%)";
            title = String.format(Locale.US, fmt, entry.name, data.currentPrice, sign, pct);
            content = "每 20 秒同步小组件 · 剩余 " + remainStr;
        } else {
            title = "实时盯盘中 · " + entry.name;
            content = "正在同步行情 · 剩余 " + remainStr;
        }

        PendingIntent openPi = PendingIntent.getActivity(this, 2001,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIt = new Intent(this, LiveWatchService.class);
        stopIt.setAction(ACTION_STOP_LIVE);
        PendingIntent stopPi = PendingIntent.getService(this, 2002, stopIt,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder nb = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile_gold)
                .setContentTitle(title)
                .setContentText(content)
                .setCategory(Notification.CATEGORY_STATUS)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setWhen(stopAtMs)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(null, "停止盯盘", stopPi).build());

        // Android 16/17 (HyperOS 4) 标准实时活动 / 焦点通知胶囊通道（反射兼容 compileSdk 34）
        if (Build.VERSION.SDK_INT >= 36) {
            try {
                nb.getClass().getMethod("setRequestPromotedOngoing", boolean.class).invoke(nb, true);
                String chipTxt = buildShortPillText(entry, data);
                nb.getClass().getMethod("setShortCriticalText", CharSequence.class).invoke(nb, chipTxt);
            } catch (Exception ignored) {
            }
        }
        return nb.build();
    }

    private String buildShortPillText(WatchEntry entry, GoldData data) {
        String tag = entry.isCnyGold() ? "金" : (entry.isUsdGold() ? "XAU"
                : ("100.UDI".equals(entry.secid) ? "美指"
                : safePrefix(entry.name, 2)));
        if (data != null && !data.points.isEmpty()) {
            String fmt = data.currentPrice >= 1000 ? "%.0f" : "%.1f";
            return tag + " " + String.format(Locale.US, fmt, data.currentPrice);
        }
        return tag + " 盯盘";
    }

    private static String safePrefix(String s, int maxCodePoints) {
        if (s == null) return "";
        String t = s.trim();
        if (t.isEmpty()) return "";
        int count = t.codePointCount(0, t.length());
        if (count <= maxCodePoints) return t;
        int end = t.offsetByCodePoints(0, maxCodePoints);
        return t.substring(0, end);
    }

    private void updateForegroundNotification() {
        if (stopAtMs <= 0L || System.currentTimeMillis() >= stopAtMs) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIF_ID, buildLiveNotification());
        }
    }

    private void stopLiveWatch() {
        stopAtMs = 0L;
        handler.removeCallbacks(tickRunnable);
        Prefs.setLiveWatchUntil(this, 0L);
        Prefs.invalidateRenderSig(this);
        WidgetUpdater.updateAllWidgetsFromCache(this);
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Exception ignored) {
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        stopAtMs = 0L;
        handler.removeCallbacks(tickRunnable);
        if (registered) {
            try { unregisterReceiver(screenOffReceiver); } catch (Exception ignored) {}
            registered = false;
        }
        Prefs.setLiveWatchUntil(this, 0L);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
