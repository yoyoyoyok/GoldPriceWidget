package com.goldwidget.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.Locale;

public class PriceAlertManager {
    private static final String CHANNEL_ID = "gold_price_alerts";
    private static final long COOLDOWN_MS = 2 * 60 * 60 * 1000L;

    /** 支持任意自选标的独立高低阈值到价提醒，不同标的互不误触发 */
    public static void checkAndNotify(Context ctx, WatchEntry entry, GoldData data) {
        if (entry == null || data == null || !Prefs.isAlertEnabled(ctx)) return;
        if (Build.VERSION.SDK_INT >= 33 &&
                ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        double cur = data.currentPrice;
        if (cur <= 0 || Double.isNaN(cur)) return;
        double low = Prefs.getAlertLow(ctx, entry.secid);
        double high = Prefs.getAlertHigh(ctx, entry.secid);
        if (low <= 0 && high <= 0) return;

        String pFmt = "%." + entry.decimals + "f";
        long now = System.currentTimeMillis();
        int baseId = (entry.secid.hashCode() & 0x7fffffff) % 5000;

        String lowKey = entry.secid + "_low";
        if (low > 0 && cur <= low && now - Prefs.getLastAlertTime(ctx, lowKey) > COOLDOWN_MS) {
            Prefs.setLastAlertTime(ctx, lowKey, now);
            sendNotification(ctx, 3000 + baseId,
                    entry.name + " 跌破目标提醒",
                    String.format(Locale.US, "当前 " + pFmt + " %s，已触及低价阈值 " + pFmt, cur, entry.unit, low));
        }
        String highKey = entry.secid + "_high";
        if (high > 0 && cur >= high && now - Prefs.getLastAlertTime(ctx, highKey) > COOLDOWN_MS) {
            Prefs.setLastAlertTime(ctx, highKey, now);
            sendNotification(ctx, 8000 + baseId,
                    entry.name + " 涨破目标提醒",
                    String.format(Locale.US, "当前 " + pFmt + " %s，已触及高价阈值 " + pFmt, cur, entry.unit, high));
        }
    }

    private static void sendNotification(Context ctx, int id, String title, String content) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CHANNEL_ID, "行情到价提醒", NotificationManager.IMPORTANCE_HIGH));
        PendingIntent pi = PendingIntent.getActivity(ctx, id, new Intent(ctx, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notif = new Notification.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile_gold)
                .setContentTitle(title)
                .setContentText(content)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build();
        nm.notify(id, notif);
    }
}
