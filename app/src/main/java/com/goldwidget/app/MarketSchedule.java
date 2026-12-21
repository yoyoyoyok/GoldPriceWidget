package com.goldwidget.app;

import android.content.Context;
import android.os.PowerManager;

import java.util.Calendar;
import java.util.TimeZone;

public class MarketSchedule {
    public static boolean shouldAutoRefreshNow(Context ctx) {
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) return false;
        return isTradingHours();
    }

    public static boolean isTradingHours() {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        int dow = cal.get(Calendar.DAY_OF_WEEK);
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        if (dow == Calendar.SUNDAY) return false;
        if (dow == Calendar.SATURDAY && hour >= 4) return false;
        if (dow == Calendar.MONDAY && hour < 6) return false;
        return true;
    }

    /** 返回对应品种当前的交易状态短标签：盘中 / 夜盘 / 午休 / 休市 */
    public static String getSessionLabel(WatchEntry entry) {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        int dow = cal.get(Calendar.DAY_OF_WEEK);
        int h = cal.get(Calendar.HOUR_OF_DAY);
        int m = cal.get(Calendar.MINUTE);
        int mins = h * 60 + m;

        if (entry == null || entry.isCnyGold()) {
            // 上金所 Au99.99：日盘 09:00-15:30，夜盘 20:00-次日02:30（周一早无夜盘，周六02:30后休市）
            if (dow == Calendar.SUNDAY) return "休市";
            if (dow == Calendar.SATURDAY) return mins < 150 ? "夜盘" : "休市";
            if (dow == Calendar.MONDAY && mins < 540) return "休市";
            if (mins >= 540 && mins <= 930) return "盘中";
            if (mins >= 1200 || mins < 150) return "夜盘";
            return "休市";
        }

        if (entry.isUsdGold() || "US".equals(entry.marketTag) || "FX".equals(entry.marketTag)) {
            // 国际金 / 美股指数（按北京时间近似）
            if (dow == Calendar.SUNDAY) return "休市";
            if (dow == Calendar.SATURDAY && h >= 5) return "休市";
            if (dow == Calendar.MONDAY && h < 6) return "休市";
            if ("US".equals(entry.marketTag)) {
                return (h >= 21 || h < 5) ? "盘中" : "休市";
            }
            return "盘中";
        }

        if ("HK".equals(entry.marketTag)) {
            if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) return "休市";
            if ((mins >= 570 && mins <= 720) || (mins >= 780 && mins <= 960)) return "盘中";
            if (mins > 720 && mins < 780) return "午休";
            return "休市";
        }

        // A股指数 / ETF / LOF：周一至周五 09:30-11:30, 13:00-15:00
        if (dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) return "休市";
        if ((mins >= 570 && mins <= 690) || (mins >= 780 && mins <= 900)) return "盘中";
        if (mins > 690 && mins < 780) return "午休";
        return "休市";
    }

    public static boolean isSessionOpen(WatchEntry entry) {
        String s = getSessionLabel(entry);
        return "盘中".equals(s) || "夜盘".equals(s);
    }
}
