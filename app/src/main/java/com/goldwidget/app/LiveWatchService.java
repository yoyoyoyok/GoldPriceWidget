package com.goldwidget.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.service.quicksettings.TileService;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/**
 * 极简实时盯盘前台服务（Android 14-17 / HyperOS 4 超级岛适配）：
 * 支持自定义时长/刷新频率、息屏保持开关、展开卡片「切换标的 / +3分钟 / 停止」快捷按钮，
 * 以及点击通知直达当前盯盘标的。
 */
public class LiveWatchService extends Service {
    public static final String ACTION_STOP_LIVE = "com.goldwidget.app.ACTION_STOP_LIVE";
    public static final String ACTION_SWITCH_NEXT_LIVE = "com.goldwidget.app.ACTION_SWITCH_NEXT_LIVE";
    public static final String ACTION_EXTEND_LIVE = "com.goldwidget.app.ACTION_EXTEND_LIVE";
    public static final String EXTRA_TARGET_SECID = "extra_target_secid";
    public static final String EXTRA_FOCUS_SECID = "extra_focus_secid";

    private static final String CHANNEL_ID = "gold_live_watch_silent";
    private static final int NOTIF_ID = 2001;
    private static final long EXTEND_MS = 3 * 60 * 1000L;
    private static final long MAX_REMAIN_MS = 60 * 60 * 1000L;

    private static void syncQuickTile(Context ctx) {
        try {
            TileService.requestListeningState(ctx.getApplicationContext(),
                    new ComponentName(ctx.getApplicationContext(), GoldQuickTileService.class));
        } catch (Exception ignored) {
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private long stopAtMs = 0L;
    private boolean registered = false;

    private final BroadcastReceiver screenOffReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())
                    && !Prefs.isLiveKeepScreenOff(context)) {
                stopLiveWatch();
            }
        }
    };

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            boolean screenOffStop = !Prefs.isLiveKeepScreenOff(LiveWatchService.this)
                    && pm != null && !pm.isInteractive();
            if (System.currentTimeMillis() >= stopAtMs || screenOffStop) {
                stopLiveWatch();
                return;
            }
            WidgetUpdater.refreshAsync(getApplicationContext(), false, () ->
                    handler.post(() -> {
                        if (System.currentTimeMillis() < stopAtMs) {
                            updateForegroundNotification();
                        }
                    }));
            handler.postDelayed(this, getTickMs(LiveWatchService.this));
        }
    };

    private static long getDurationMs(Context ctx) {
        return Prefs.getLiveDurationMinutes(ctx) * 60_000L;
    }

    private static long getTickMs(Context ctx) {
        return Prefs.getLiveTickSeconds(ctx) * 1000L;
    }

    public static void toggle(Context ctx) {
        toggle(ctx, null);
    }

    public static void toggle(Context ctx, String targetSecid) {
        String normalized = (targetSecid != null && !targetSecid.trim().isEmpty()) ? targetSecid.trim() : null;
        if (Prefs.isLiveWatchActive(ctx)) {
            String curSecid = Prefs.getLiveWatchSecid(ctx);
            boolean switchTarget = normalized != null && !normalized.equals(curSecid);
            if (!switchTarget) {
                Prefs.setLiveWatchUntil(ctx, 0L);
                Prefs.setLiveWatchSecid(ctx, "");
                ctx.stopService(new Intent(ctx, LiveWatchService.class));
                Prefs.invalidateRenderSig(ctx);
                WidgetUpdater.updateAllWidgetsFromCache(ctx);
                syncQuickTile(ctx);
                return;
            }
        }
        String effectiveSecid = normalized != null ? normalized : Prefs.getActiveSymbol(ctx, 0).secid;
        Prefs.setLiveWatchSecid(ctx, effectiveSecid);
        Prefs.setLiveWatchUntil(ctx, System.currentTimeMillis() + getDurationMs(ctx));
        Prefs.invalidateRenderSig(ctx);
        WidgetUpdater.updateAllWidgetsFromCache(ctx);
        try {
            Intent svc = new Intent(ctx, LiveWatchService.class);
            svc.putExtra(EXTRA_TARGET_SECID, effectiveSecid);
            ctx.startForegroundService(svc);
        } catch (Exception ignored) {
            Prefs.setLiveWatchUntil(ctx, 0L);
            Prefs.setLiveWatchSecid(ctx, "");
            Prefs.invalidateRenderSig(ctx);
            WidgetUpdater.updateAllWidgetsFromCache(ctx);
            WidgetUpdater.refreshAsync(ctx, true);
            new Handler(Looper.getMainLooper()).post(() ->
                    Toast.makeText(ctx.getApplicationContext(),
                            "已执行单次刷新（开启后台盯盘请先在 App 放行电池优化）",
                            Toast.LENGTH_SHORT).show());
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP_LIVE.equals(action)) {
            stopLiveWatch();
            return START_NOT_STICKY;
        }

        if (ACTION_EXTEND_LIVE.equals(action)) {
            long now = System.currentTimeMillis();
            long base = Math.max(stopAtMs, Prefs.getLiveWatchUntil(this));
            stopAtMs = Math.min(now + MAX_REMAIN_MS, Math.max(now, base) + EXTEND_MS);
            Prefs.setLiveWatchUntil(this, stopAtMs);
            if (!ensureForegroundAndReceiver()) {
                stopLiveWatch();
                return START_NOT_STICKY;
            }
            handler.removeCallbacks(tickRunnable);
            handler.postDelayed(tickRunnable, getTickMs(this));
            return START_NOT_STICKY;
        }

        if (ACTION_SWITCH_NEXT_LIVE.equals(action)) {
            List<WatchEntry> list = Prefs.getWatchlist(this);
            if (!list.isEmpty()) {
                WatchEntry cur = Prefs.getLiveWatchEntry(this);
                int curIdx = 0;
                for (int i = 0; i < list.size(); i++) {
                    if (list.get(i).secid.equals(cur.secid)) {
                        curIdx = i;
                        break;
                    }
                }
                WatchEntry next = list.get((curIdx + 1) % list.size());
                Prefs.setLiveWatchSecid(this, next.secid);
            }
            if (stopAtMs <= System.currentTimeMillis()) {
                stopAtMs = System.currentTimeMillis() + getDurationMs(this);
                Prefs.setLiveWatchUntil(this, stopAtMs);
            }
            Prefs.invalidateRenderSig(this);
            WidgetUpdater.updateAllWidgetsFromCache(this);
            syncQuickTile(this);
            if (!ensureForegroundAndReceiver()) {
                stopLiveWatch();
                return START_NOT_STICKY;
            }
            handler.removeCallbacks(tickRunnable);
            handler.post(tickRunnable);
            return START_NOT_STICKY;
        }

        if (intent != null) {
            String target = intent.getStringExtra(EXTRA_TARGET_SECID);
            if (target != null && !target.isEmpty()) {
                Prefs.setLiveWatchSecid(this, target);
            }
        }
        stopAtMs = System.currentTimeMillis() + getDurationMs(this);
        Prefs.setLiveWatchUntil(this, stopAtMs);

        if (!ensureForegroundAndReceiver()) {
            stopLiveWatch();
            return START_NOT_STICKY;
        }
        syncQuickTile(this);
        handler.removeCallbacks(tickRunnable);
        handler.post(tickRunnable);
        return START_NOT_STICKY;
    }

    private boolean ensureForegroundAndReceiver() {
        Notification notif = buildLiveNotification();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Exception e) {
            return false;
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
        return true;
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

        WatchEntry entry = Prefs.getLiveWatchEntry(this);
        GoldData data = Prefs.loadCacheBySecid(this, entry.secid);
        long remainSec = Math.max(0L, (stopAtMs - System.currentTimeMillis()) / 1000L);
        String remainStr = (remainSec / 60) + "分" + String.format(Locale.US, "%02d", remainSec % 60) + "秒";

        String title;
        String content;
        String subText = "实时盯盘 · 剩余 " + remainStr;
        boolean redUp = Prefs.isRedUp(this);
        int smallIconRes = R.drawable.ic_tile_gold;
        int accentColor = 0xFF10B981;

        if (data != null && !data.points.isEmpty()) {
            double pct = data.getChangePercent();
            double diff = data.getChangeAmount();
            boolean isUp = pct >= 0;
            smallIconRes = isUp ? R.drawable.ic_tile_gold : R.drawable.ic_live_down;
            accentColor = isUp ? (redUp ? 0xFFEF4444 : 0xFF10B981) : (redUp ? 0xFF10B981 : 0xFFEF4444);

            // 超级岛 / 灵动岛右侧胶囊直接展示 contentTitle，严格控制在 15 半角宽度内防止截断渐隐
            title = buildIslandTitle(entry, data, pct);

            String sign = isUp ? "+" : "";
            String detailFmt = "%s %." + entry.decimals + "f %s · %s%." + entry.decimals + "f (%s%.2f%%)";
            content = String.format(Locale.US, detailFmt,
                    entry.name, data.currentPrice, entry.unit, sign, diff, sign, pct);
        } else {
            title = buildShortTag(entry) + " 同步中";
            content = entry.name + " · 正在获取最新行情";
        }

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        openIntent.putExtra(EXTRA_FOCUS_SECID, entry.secid);
        PendingIntent openPi = PendingIntent.getActivity(this, 2001, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent nextIt = new Intent(this, LiveWatchService.class);
        nextIt.setAction(ACTION_SWITCH_NEXT_LIVE);
        PendingIntent nextPi = PendingIntent.getForegroundService(this, 2003, nextIt,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent extendIt = new Intent(this, LiveWatchService.class);
        extendIt.setAction(ACTION_EXTEND_LIVE);
        PendingIntent extendPi = PendingIntent.getForegroundService(this, 2004, extendIt,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopIt = new Intent(this, LiveWatchService.class);
        stopIt.setAction(ACTION_STOP_LIVE);
        PendingIntent stopPi = PendingIntent.getService(this, 2002, stopIt,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder nb = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(smallIconRes)
                .setColor(accentColor)
                .setContentTitle(title)
                .setContentText(content)
                .setSubText(subText)
                .setCategory(Notification.CATEGORY_STATUS)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setWhen(stopAtMs)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(null, "切换标的", nextPi).build())
                .addAction(new Notification.Action.Builder(null, "+3分钟", extendPi).build())
                .addAction(new Notification.Action.Builder(null, "停止", stopPi).build());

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

    private String buildShortTag(WatchEntry entry) {
        if (entry.isCnyGold()) return "金";
        if (entry.isLondonGold()) return "XAU";
        if (entry.isUsdGold()) return "CMX";
        if ("1.000001".equals(entry.secid)) return "沪";
        if ("0.399001".equals(entry.secid)) return "深";
        if ("0.399006".equals(entry.secid)) return "创";
        if ("100.UDI".equals(entry.secid)) return "美指";
        if ("100.NDX".equals(entry.secid) || "100.IXIC".equals(entry.secid)) return "纳指";
        if ("100.SPX".equals(entry.secid)) return "标普";
        if ("100.HSI".equals(entry.secid)) return "恒指";
        return safePrefix(entry.name, 2);
    }

    /** 专为 HyperOS 超级岛胶囊排版：标签 + 价格 + 涨跌幅，严格压在 ≤15 半角宽度内不截断 */
    private String buildIslandTitle(WatchEntry entry, GoldData data, double pct) {
        String tag = buildShortTag(entry);
        double price = data.currentPrice;
        String sign = pct >= 0 ? "+" : "";
        String pctStr = Math.abs(pct) >= 10.0
                ? String.format(Locale.US, "%s%.0f%%", sign, pct)
                : String.format(Locale.US, "%s%.1f%%", sign, pct);

        String priceStr;
        if (price >= 10000.0) {
            priceStr = String.format(Locale.US, "%.0f", price);
        } else if (price >= 1000.0) {
            priceStr = String.format(Locale.US, "%.1f", price);
        } else if (entry.decimals >= 3 && price < 10.0) {
            priceStr = String.format(Locale.US, "%.3f", price);
        } else {
            priceStr = String.format(Locale.US, "%.2f", price);
        }

        String candidate = tag + " " + priceStr + " " + pctStr;
        if (visualWidth(candidate) <= 15) return candidate;

        if (price >= 1000.0) {
            priceStr = String.format(Locale.US, "%.0f", price);
        } else if (price >= 10.0) {
            priceStr = String.format(Locale.US, "%.1f", price);
        } else {
            priceStr = String.format(Locale.US, "%.2f", price);
        }
        candidate = tag + " " + priceStr + " " + pctStr;
        if (visualWidth(candidate) <= 15) return candidate;

        return safePrefix(tag, 1) + " " + priceStr + " " + pctStr;
    }

    private static int visualWidth(String s) {
        int w = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            w += (cp > 0x7F) ? 2 : 1;
            i += Character.charCount(cp);
        }
        return w;
    }

    private String buildShortPillText(WatchEntry entry, GoldData data) {
        String tag = safePrefix(buildShortTag(entry), 1);
        if (entry.isLondonGold()) tag = "XAU";
        else if (entry.isUsdGold()) tag = "CMX";
        if (data != null && !data.points.isEmpty()) {
            String fmt = data.currentPrice >= 1000 ? "%.0f" : (data.currentPrice >= 100 ? "%.1f" : "%.2f");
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
        Prefs.setLiveWatchSecid(this, "");
        Prefs.invalidateRenderSig(this);
        WidgetUpdater.updateAllWidgetsFromCache(this);
        syncQuickTile(this);
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Exception ignored) {
        }
        stopSelf();
    }

    /** Android 15-17 (HyperOS 4) dataSync 前台服务配额超时保护，避免系统抛出 ForegroundServiceDidNotStopInTimeException */
    public void onTimeout(int startId, int fgsType) {
        stopLiveWatch();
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
        Prefs.setLiveWatchSecid(this, "");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
