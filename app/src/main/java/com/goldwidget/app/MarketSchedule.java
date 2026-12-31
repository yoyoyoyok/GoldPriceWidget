package com.goldwidget.app;

import android.content.Context;
import android.os.PowerManager;

import java.util.Calendar;
import java.util.TimeZone;

public class MarketSchedule {
    public static boolean shouldAutoRefreshNow(Context ctx) {
        if (!isTradingHours()) return false;
        PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
        if (pm != null && !pm.isInteractive()) {
            // 息屏期间仅当用户开启了有效的到价/异动提醒规则时才允许后台拉取，其余情况保持零耗电
            return Prefs.hasAnyAlertRule(ctx);
        }
        return true;
    }

    public static boolean isTradingHours() {
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        int dow = cal.get(Calendar.DAY_OF_WEEK);
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        if (dow == Calendar.SUNDAY) return false;
        if (dow == Calendar.SATURDAY && hour >= 5) return false;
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
            // 浙商银行积存金（主流银行中交易时段最长）：周一 09:00 至周六 02:30 连续交易，每日 23:50-00:10 系统清算暂停
            if (dow == Calendar.SUNDAY) return "休市";
            if (dow == Calendar.SATURDAY) {
                if (mins < 10) return "清算";
                return mins < 150 ? "夜盘" : "休市";
            }
            if (dow == Calendar.MONDAY) {
                if (mins < 540) return "休市";
                if (mins >= 1430) return "清算";
                return mins >= 1200 ? "夜盘" : "盘中";
            }
            // 周二至周五 24 小时连续交易（仅 23:50-00:10 系统清算暂停）
            if (mins < 10 || mins >= 1430) return "清算";
            if (mins < 360 || mins >= 1200) return "夜盘";
            return "盘中";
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
