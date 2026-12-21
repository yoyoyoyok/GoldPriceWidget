package com.goldwidget.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.Iterator;
import java.util.List;
import java.util.Map;

public class Prefs {
    // 保持与 V4 相同的 SharedPreferences 名称，确保覆盖安装后配置与持仓账本无损继承
    private static final String NAME = "gold_widget_v4_prefs";
    public static final String MARKET_CNY = "CNY";
    public static final String MARKET_USD = "USD";

    public static final int THEME_MONET = 0;
    public static final int THEME_DARK = 1;
    public static final int THEME_LIGHT = 2;

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    private static String key(int widgetId, String base) {
        return widgetId > 0 ? ("wid_" + widgetId + "_" + base) : base;
    }

    // ---------- 单卡片当前激活标的（支持点按切换 + 一键上桌预设绑定） ----------
    public static WatchEntry getActiveSymbol(Context ctx, int widgetId) {
        List<WatchEntry> list = getWatchlist(ctx);
        String savedSecid = null;
        if (widgetId > 0 && sp(ctx).contains(key(widgetId, "sym_secid"))) {
            savedSecid = sp(ctx).getString(key(widgetId, "sym_secid"), null);
        } else if (widgetId <= 0 && sp(ctx).contains("sym_secid")) {
            savedSecid = sp(ctx).getString("sym_secid", null);
        } else if (widgetId > 0 && sp(ctx).contains(key(widgetId, "market"))) {
            // 兼容 V4 升级：若旧卡片独立配置过 USD，则自动映射到国际金价
            String legacyMkt = sp(ctx).getString(key(widgetId, "market"), MARKET_CNY);
            savedSecid = MARKET_USD.equals(legacyMkt) ? "101.GC00Y" : "118.AU9999";
        }

        if (savedSecid != null && !savedSecid.isEmpty()) {
            for (WatchEntry w : list) {
                if (w.secid.equals(savedSecid)) return w;
            }
            WatchEntry preset = WatchEntry.findPresetBySecid(savedSecid);
            if (preset != null) return preset;
        }
        return list.get(0);
    }

    public static int getActiveSymbolIndex(Context ctx, int widgetId) {
        WatchEntry active = getActiveSymbol(ctx, widgetId);
        List<WatchEntry> list = getWatchlist(ctx);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).secid.equals(active.secid)) return i;
        }
        return 0;
    }

    public static void setActiveSymbolSecid(Context ctx, int widgetId, String secid) {
        if (secid == null || secid.isEmpty()) return;
        sp(ctx).edit().putString(key(widgetId, "sym_secid"), secid).apply();
    }

    public static boolean hasExplicitSymbol(Context ctx, int widgetId) {
        return widgetId > 0 && sp(ctx).contains(key(widgetId, "sym_secid"));
    }

    /** 点按小组件标题：在关注标的池中顺滑切换到下一个标的 */
    public static WatchEntry cycleActiveSymbol(Context ctx, int widgetId) {
        List<WatchEntry> list = getWatchlist(ctx);
        if (list.isEmpty()) return WatchEntry.defaultList().get(0);
        int curIdx = getActiveSymbolIndex(ctx, widgetId);
        int nextIdx = (curIdx + 1) % list.size();
        WatchEntry next = list.get(nextIdx);
        setActiveSymbolSecid(ctx, widgetId, next.secid);
        return next;
    }

    /** 确保某个预设 secid 存在于关注列表中（用于一键上桌时自动加入） */
    public static WatchEntry ensureInWatchlist(Context ctx, WatchEntry target) {
        if (target == null) return getWatchlist(ctx).get(0);
        List<WatchEntry> list = getWatchlist(ctx);
        for (WatchEntry w : list) {
            if (w.secid.equals(target.secid)) return w;
        }
        list.add(target);
        saveWatchlist(ctx, list);
        return target;
    }

    // ---------- 小米桌面一键上桌预设暂存（20 秒内自动绑定新创建的 widgetId） ----------
    public static void setPendingPinSecid(Context ctx, String secid) {
        sp(ctx).edit()
                .putString("pending_pin_secid", secid != null ? secid : "")
                .putLong("pending_pin_ts", System.currentTimeMillis())
                .apply();
    }

    public static String consumePendingPinSecid(Context ctx) {
        long ts = sp(ctx).getLong("pending_pin_ts", 0L);
        String secid = sp(ctx).getString("pending_pin_secid", "");
        if (secid == null || secid.isEmpty() || System.currentTimeMillis() - ts > 20_000L) {
            return null;
        }
        sp(ctx).edit().remove("pending_pin_secid").remove("pending_pin_ts").apply();
        return secid;
    }

    // ---------- 兼容旧接口：按 widgetId 独立配置 & 全局样式继承 ----------
    public static String getMarket(Context ctx, int widgetId) {
        WatchEntry e = getActiveSymbol(ctx, widgetId);
        return e.isUsdGold() ? MARKET_USD : MARKET_CNY;
    }

    public static int getPeriodDays(Context ctx, int widgetId) {
        if (widgetId > 0 && sp(ctx).contains(key(widgetId, "period_days"))) {
            return sp(ctx).getInt(key(widgetId, "period_days"), 30);
        }
        return sp(ctx).getInt("period_days", 30);
    }
    public static void setPeriodDays(Context ctx, int widgetId, int days) {
        sp(ctx).edit().putInt(key(widgetId, "period_days"), days).apply();
    }
    public static int cyclePeriodDays(Context ctx, int widgetId) {
        int cur = getPeriodDays(ctx, widgetId);
        int next = (cur == 1) ? 7 : (cur == 7 ? 30 : (cur == 30 ? 90 : 1));
        setPeriodDays(ctx, widgetId, next);
        return next;
    }

    public static int getThemeMode(Context ctx, int widgetId) {
        if (widgetId > 0 && sp(ctx).contains(key(widgetId, "theme_mode"))) {
            return sp(ctx).getInt(key(widgetId, "theme_mode"), THEME_DARK);
        }
        return sp(ctx).getInt("theme_mode", THEME_DARK);
    }
    public static void setThemeMode(Context ctx, int widgetId, int mode) {
        sp(ctx).edit().putInt(key(widgetId, "theme_mode"), mode).apply();
    }

    public static int getBgOpacity(Context ctx, int widgetId) {
        if (widgetId > 0 && sp(ctx).contains(key(widgetId, "bg_opacity"))) {
            return sp(ctx).getInt(key(widgetId, "bg_opacity"), 100);
        }
        return sp(ctx).getInt("bg_opacity", 100);
    }
    public static void setBgOpacity(Context ctx, int widgetId, int opacity) {
        sp(ctx).edit().putInt(key(widgetId, "bg_opacity"), opacity).apply();
    }

    /** 一键将全局主题与透明度同步到所有桌面小组件（清除单卡外观覆盖，方便小米堆叠视觉统一） */
    public static void syncGlobalStyleToAllWidgets(Context ctx) {
        SharedPreferences prefs = sp(ctx);
        SharedPreferences.Editor editor = prefs.edit();
        Map<String, ?> all = prefs.getAll();
        for (String k : all.keySet()) {
            if (k.startsWith("wid_") && (k.endsWith("_theme_mode") || k.endsWith("_bg_opacity"))) {
                editor.remove(k);
            }
        }
        editor.apply();
    }

    public static boolean isSymbolLocked(Context ctx, int widgetId) {
        if (widgetId > 0 && sp(ctx).contains(key(widgetId, "sym_locked"))) {
            return sp(ctx).getBoolean(key(widgetId, "sym_locked"), false);
        }
        return sp(ctx).getBoolean("sym_locked", false);
    }

    public static void setSymbolLocked(Context ctx, int widgetId, boolean locked) {
        sp(ctx).edit().putBoolean(key(widgetId, "sym_locked"), locked).apply();
    }

    public static boolean isSymbolDotEnabled(Context ctx) {
        return sp(ctx).getBoolean("symbol_dot_enabled", true);
    }

    public static void setSymbolDotEnabled(Context ctx, boolean enabled) {
        sp(ctx).edit().putBoolean("symbol_dot_enabled", enabled).apply();
    }

    /** 小米 HyperOS 叠放或恢复布局导致 appWidgetId 变更时，无损迁移单卡配置 */
    /** 批量原子迁移多张叠放卡片配置：先读取全部旧值再统一写入，避免链式 ID 互覆 */
    public static void migrateWidgetConfigs(Context ctx, int[] oldIds, int[] newIds) {
        if (oldIds == null || newIds == null) return;
        int len = Math.min(oldIds.length, newIds.length);
        if (len == 0) return;
        SharedPreferences prefs = sp(ctx);
        SharedPreferences.Editor ed = prefs.edit();
        String[] strKeys = {"market", "sym_secid"};
        String[] intKeys = {"period_days", "theme_mode", "bg_opacity"};
        for (int i = 0; i < len; i++) {
            int oldId = oldIds[i], newId = newIds[i];
            if (oldId <= 0 || newId <= 0 || oldId == newId) continue;
            for (String k : strKeys) {
                if (prefs.contains(key(oldId, k))) ed.putString(key(newId, k), prefs.getString(key(oldId, k), ""));
            }
            for (String k : intKeys) {
                if (prefs.contains(key(oldId, k))) ed.putInt(key(newId, k), prefs.getInt(key(oldId, k), 0));
            }
            if (prefs.contains(key(oldId, "sym_locked"))) {
                ed.putBoolean(key(newId, "sym_locked"), prefs.getBoolean(key(oldId, "sym_locked"), false));
            }
            if (prefs.contains("w_" + oldId)) ed.putInt("w_" + newId, prefs.getInt("w_" + oldId, 0));
            if (prefs.contains("h_" + oldId)) ed.putInt("h_" + newId, prefs.getInt("h_" + oldId, 0));
        }
        ed.apply();
    }

    public static void migrateWidgetConfig(Context ctx, int oldId, int newId) {
        if (oldId <= 0 || newId <= 0 || oldId == newId) return;
        SharedPreferences prefs = sp(ctx);
        SharedPreferences.Editor ed = prefs.edit();
        String[] strKeys = {"market", "sym_secid"};
        for (String k : strKeys) {
            if (prefs.contains(key(oldId, k))) {
                ed.putString(key(newId, k), prefs.getString(key(oldId, k), ""));
            }
        }
        String[] intKeys = {"period_days", "theme_mode", "bg_opacity"};
        for (String k : intKeys) {
            if (prefs.contains(key(oldId, k))) {
                ed.putInt(key(newId, k), prefs.getInt(key(oldId, k), 0));
            }
        }
        if (prefs.contains(key(oldId, "sym_locked"))) {
            ed.putBoolean(key(newId, "sym_locked"), prefs.getBoolean(key(oldId, "sym_locked"), false));
        }
        if (prefs.contains("w_" + oldId)) ed.putInt("w_" + newId, prefs.getInt("w_" + oldId, 0));
        if (prefs.contains("h_" + oldId)) ed.putInt("h_" + newId, prefs.getInt("h_" + oldId, 0));
        ed.apply();
    }

    public static void clearWidgetConfig(Context ctx, int widgetId) {
        if (widgetId <= 0) return;
        sp(ctx).edit()
                .remove(key(widgetId, "market"))
                .remove(key(widgetId, "sym_secid"))
                .remove(key(widgetId, "period_days"))
                .remove(key(widgetId, "theme_mode"))
                .remove(key(widgetId, "bg_opacity"))
                .remove(key(widgetId, "sym_locked"))
                .remove("w_" + widgetId)
                .remove("h_" + widgetId)
                .apply();
    }

    // ---------- 全局设置 ----------
    public static boolean isRedUp(Context ctx) { return sp(ctx).getBoolean("red_up", true); }
    public static void setRedUp(Context ctx, boolean redUp) { sp(ctx).edit().putBoolean("red_up", redUp).apply(); }

    public static int getRefreshMinutes(Context ctx) { return sp(ctx).getInt("refresh_minutes", 60); }
    public static void setRefreshMinutes(Context ctx, int minutes) { sp(ctx).edit().putInt("refresh_minutes", minutes).apply(); }

    public static boolean isLiveWatchActive(Context ctx) {
        return System.currentTimeMillis() < sp(ctx).getLong("live_until_ms", 0L);
    }
    public static void setLiveWatchUntil(Context ctx, long untilMs) {
        sp(ctx).edit().putLong("live_until_ms", untilMs).apply();
    }

    // ---------- 全市场关注标的池（走势图切换 & 行情列表共用） ----------
    public static List<WatchEntry> getWatchlist(Context ctx) {
        return WatchEntry.fromJson(sp(ctx).getString("custom_watchlist", ""));
    }
    public static void saveWatchlist(Context ctx, List<WatchEntry> list) {
        sp(ctx).edit().putString("custom_watchlist", WatchEntry.toJson(list)).apply();
    }

    // ---------- 多笔加仓定投账本 ----------
    public static boolean isHoldingEnabled(Context ctx) { return sp(ctx).getBoolean("holding_enabled", false); }
    public static void setHoldingEnabled(Context ctx, boolean enabled) { sp(ctx).edit().putBoolean("holding_enabled", enabled).apply(); }

    public static List<HoldingLot> getHoldingLots(Context ctx) {
        return HoldingLot.fromJson(sp(ctx).getString("holding_lots", ""));
    }
    public static void saveHoldingLots(Context ctx, List<HoldingLot> lots) {
        sp(ctx).edit().putString("holding_lots", HoldingLot.toJson(lots)).apply();
    }
    public static double getCostPrice(Context ctx) {
        return HoldingLot.weightedAvgPrice(getHoldingLots(ctx));
    }
    public static double getHoldGrams(Context ctx) {
        return HoldingLot.totalGrams(getHoldingLots(ctx));
    }

    // ---------- 多标的独立到价提醒（向后兼容旧版国内金价阈值） ----------
    public static boolean isAlertEnabled(Context ctx) { return sp(ctx).getBoolean("alert_enabled", false); }
    public static void setAlertEnabled(Context ctx, boolean enabled) { sp(ctx).edit().putBoolean("alert_enabled", enabled).apply(); }

    public static double getAlertLow(Context ctx, String secid) {
        if (secid == null || secid.isEmpty()) secid = "118.AU9999";
        String k = "alert_low_" + secid;
        if (sp(ctx).contains(k)) return Double.longBitsToDouble(sp(ctx).getLong(k, Double.doubleToRawLongBits(0.0)));
        if ("118.AU9999".equals(secid)) return Double.longBitsToDouble(sp(ctx).getLong("alert_low", Double.doubleToRawLongBits(0.0)));
        return 0.0;
    }

    public static void setAlertLow(Context ctx, String secid, double v) {
        if (secid == null || secid.isEmpty()) secid = "118.AU9999";
        sp(ctx).edit().putLong("alert_low_" + secid, Double.doubleToRawLongBits(v)).apply();
    }

    public static double getAlertHigh(Context ctx, String secid) {
        if (secid == null || secid.isEmpty()) secid = "118.AU9999";
        String k = "alert_high_" + secid;
        if (sp(ctx).contains(k)) return Double.longBitsToDouble(sp(ctx).getLong(k, Double.doubleToRawLongBits(0.0)));
        if ("118.AU9999".equals(secid)) return Double.longBitsToDouble(sp(ctx).getLong("alert_high", Double.doubleToRawLongBits(0.0)));
        return 0.0;
    }

    public static void setAlertHigh(Context ctx, String secid, double v) {
        if (secid == null || secid.isEmpty()) secid = "118.AU9999";
        sp(ctx).edit().putLong("alert_high_" + secid, Double.doubleToRawLongBits(v)).apply();
    }

    public static long getLastAlertTime(Context ctx, String k) { return sp(ctx).getLong("last_alert_" + k, 0L); }
    public static void setLastAlertTime(Context ctx, String k, long ms) { sp(ctx).edit().putLong("last_alert_" + k, ms).apply(); }

    // ---------- 精准异常诊断状态 ----------
    public static void setLastFetchError(Context ctx, String secid, String msg) {
        if (secid == null) return;
        if (msg == null || msg.isEmpty()) sp(ctx).edit().remove("err_" + secid).apply();
        else sp(ctx).edit().putString("err_" + secid, msg).apply();
    }
    public static String getLastFetchError(Context ctx, String secid) {
        return secid == null ? "" : sp(ctx).getString("err_" + secid, "");
    }

    // ---------- 一键剪贴板备份 / 恢复（自选池 + 定投账本 + 多标的提醒 + 全局样式） ----------
    public static String exportBackupJson(Context ctx) {
        try {
            JSONObject root = new JSONObject();
            root.put("ver", 630);
            root.put("watchlist", sp(ctx).getString("custom_watchlist", WatchEntry.toJson(getWatchlist(ctx))));
            root.put("holding_enabled", isHoldingEnabled(ctx));
            root.put("holding_lots", sp(ctx).getString("holding_lots", "[]"));
            root.put("red_up", isRedUp(ctx));
            root.put("refresh_minutes", getRefreshMinutes(ctx));
            root.put("theme_mode", getThemeMode(ctx, 0));
            root.put("bg_opacity", getBgOpacity(ctx, 0));
            root.put("period_days", getPeriodDays(ctx, 0));
            root.put("symbol_dot_enabled", isSymbolDotEnabled(ctx));
            root.put("alert_enabled", isAlertEnabled(ctx));
            JSONObject alerts = new JSONObject();
            for (WatchEntry w : getWatchlist(ctx)) {
                double lo = getAlertLow(ctx, w.secid);
                double hi = getAlertHigh(ctx, w.secid);
                if (lo > 0 || hi > 0) {
                    JSONObject ao = new JSONObject();
                    ao.put("low", lo);
                    ao.put("high", hi);
                    alerts.put(w.secid, ao);
                }
            }
            root.put("alerts", alerts);
            return root.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean importBackupJson(Context ctx, String raw) {
        if (raw == null || raw.trim().isEmpty()) return false;
        try {
            JSONObject root = new JSONObject(raw.trim());
            if (!root.has("watchlist") && !root.has("holding_lots")) return false;
            SharedPreferences.Editor ed = sp(ctx).edit();
            if (root.has("watchlist")) {
                List<WatchEntry> list = WatchEntry.fromJson(root.optString("watchlist", ""));
                if (!list.isEmpty()) ed.putString("custom_watchlist", WatchEntry.toJson(list));
            }
            if (root.has("holding_enabled")) ed.putBoolean("holding_enabled", root.optBoolean("holding_enabled", false));
            if (root.has("holding_lots")) {
                List<HoldingLot> lots = HoldingLot.fromJson(root.optString("holding_lots", ""));
                ed.putString("holding_lots", HoldingLot.toJson(lots));
            }
            if (root.has("red_up")) ed.putBoolean("red_up", root.optBoolean("red_up", true));
            if (root.has("refresh_minutes")) ed.putInt("refresh_minutes", root.optInt("refresh_minutes", 60));
            if (root.has("theme_mode")) ed.putInt("theme_mode", root.optInt("theme_mode", THEME_DARK));
            if (root.has("bg_opacity")) ed.putInt("bg_opacity", root.optInt("bg_opacity", 100));
            if (root.has("period_days")) ed.putInt("period_days", root.optInt("period_days", 30));
            if (root.has("symbol_dot_enabled")) ed.putBoolean("symbol_dot_enabled", root.optBoolean("symbol_dot_enabled", true));
            if (root.has("alert_enabled")) ed.putBoolean("alert_enabled", root.optBoolean("alert_enabled", false));
            JSONObject alerts = root.optJSONObject("alerts");
            if (alerts != null) {
                Iterator<String> keys = alerts.keys();
                while (keys.hasNext()) {
                    String secid = keys.next();
                    JSONObject ao = alerts.optJSONObject(secid);
                    if (ao != null) {
                        ed.putLong("alert_low_" + secid, Double.doubleToRawLongBits(ao.optDouble("low", 0.0)));
                        ed.putLong("alert_high_" + secid, Double.doubleToRawLongBits(ao.optDouble("high", 0.0)));
                    }
                }
            }
            ed.apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ---------- 尺寸与缓存 ----------
    public static void saveWidgetSizeDp(Context ctx, int widgetId, int wDp, int hDp) {
        sp(ctx).edit().putInt("w_" + widgetId, wDp).putInt("h_" + widgetId, hDp).apply();
    }
    public static int getWidgetWidthDp(Context ctx, int widgetId, int fallback) { return sp(ctx).getInt("w_" + widgetId, fallback); }
    public static int getWidgetHeightDp(Context ctx, int widgetId, int fallback) { return sp(ctx).getInt("h_" + widgetId, fallback); }

    public static String getLastRenderSig(Context ctx) { return sp(ctx).getString("last_render_sig", ""); }
    public static void setLastRenderSig(Context ctx, String sig) { sp(ctx).edit().putString("last_render_sig", sig).apply(); }
    public static void invalidateRenderSig(Context ctx) { sp(ctx).edit().remove("last_render_sig").apply(); }

    public static void saveCacheBySecid(Context ctx, String secid, GoldData data) {
        if (data == null || secid == null) return;
        sp(ctx).edit().putString("cache_sec_" + secid, data.toJson()).apply();
    }
    public static GoldData loadCacheBySecid(Context ctx, String secid) {
        if (secid == null) return null;
        GoldData d = GoldData.fromJson(sp(ctx).getString("cache_sec_" + secid, ""));
        if (d != null) return d;
        // 兼容 V4 旧缓存
        if ("118.AU9999".equals(secid)) return GoldData.fromJson(sp(ctx).getString("cache_" + MARKET_CNY, ""));
        if ("101.GC00Y".equals(secid)) return GoldData.fromJson(sp(ctx).getString("cache_" + MARKET_USD, ""));
        return null;
    }

    public static void saveListCache(Context ctx, List<QuoteItem> items) {
        if (items == null || items.isEmpty()) return;
        sp(ctx).edit().putString("list_cache_custom", QuoteItem.listToJson(items))
                .putLong("list_time_custom", System.currentTimeMillis()).apply();
    }
    public static List<QuoteItem> loadListCache(Context ctx) {
        return QuoteItem.listFromJson(sp(ctx).getString("list_cache_custom", ""));
    }
    public static long loadListUpdatedMs(Context ctx) {
        return sp(ctx).getLong("list_time_custom", 0L);
    }
}
