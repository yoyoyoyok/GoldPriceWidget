package com.goldwidget.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.service.quicksettings.TileService;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public class WidgetUpdater {
    public static final String ACTION_REFRESH = "com.goldwidget.app.ACTION_REFRESH";
    public static final String ACTION_LIVE_WATCH = "com.goldwidget.app.ACTION_LIVE_WATCH";
    public static final String ACTION_CYCLE_PERIOD = "com.goldwidget.app.ACTION_CYCLE_PERIOD";
    public static final String ACTION_SET_PERIOD = "com.goldwidget.app.ACTION_SET_PERIOD";
    public static final String ACTION_CYCLE_SYMBOL = "com.goldwidget.app.ACTION_CYCLE_SYMBOL";
    public static final String ACTION_WIDGET_PINNED = "com.goldwidget.app.ACTION_WIDGET_PINNED";
    public static final String EXTRA_PERIOD_DAYS = "extra_period_days";
    public static final String EXTRA_TARGET_WIDGET_ID = "extra_target_widget_id";
    public static final String EXTRA_PRESET_SECID = "extra_preset_secid";

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final ExecutorService WARMUP_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final ExecutorService FETCH_POOL = Executors.newFixedThreadPool(3);

    public static void refreshAsync(Context ctx, boolean forceRedraw) {
        refreshAsync(ctx, forceRedraw, null);
    }

    public static void refreshAsync(Context ctx, boolean forceRedraw, Runnable onComplete) {
        Context appCtx = ctx.getApplicationContext();
        EXECUTOR.execute(() -> {
            try {
                refreshBlocking(appCtx, forceRedraw);
            } finally {
                if (onComplete != null) onComplete.run();
            }
        });
    }

    /** 小米 HyperOS 叠放滑出曝光刷新：仅拉取并重绘当前展示的特定 widgetIds */
    public static void refreshSpecificWidgetsAsync(Context ctx, int[] targetIds, Runnable onComplete) {
        Context appCtx = ctx.getApplicationContext();
        EXECUTOR.execute(() -> {
            try {
                refreshSpecificWidgetsBlocking(appCtx, targetIds);
            } finally {
                if (onComplete != null) onComplete.run();
            }
        });
    }

    public static void refreshSpecificWidgetsBlocking(Context appCtx, int[] targetIds) {
        if (targetIds == null || targetIds.length == 0) {
            refreshBlocking(appCtx, true);
            return;
        }
        Set<Integer> targetSet = new HashSet<>();
        for (int id : targetIds) {
            if (id > 0) targetSet.add(id);
        }
        if (targetSet.isEmpty()) {
            refreshBlocking(appCtx, true);
            return;
        }

        AppWidgetManager mgr = AppWidgetManager.getInstance(appCtx);
        Map<String, WatchEntry> needed = new LinkedHashMap<>();
        boolean needList = false;

        int[] listIds = mgr.getAppWidgetIds(new ComponentName(appCtx, GoldWidgetListProvider.class));
        if (listIds != null) {
            for (int id : listIds) {
                if (targetSet.contains(id)) {
                    needList = true;
                    break;
                }
            }
        }

        Class<?>[] trendProviders = new Class<?>[]{
                GoldWidgetSmallProvider.class,
                GoldWidgetMediumProvider.class,
                GoldWidgetLargeProvider.class,
                GoldWidgetStripProvider.class
        };
        for (Class<?> cls : trendProviders) {
            int[] ids = mgr.getAppWidgetIds(new ComponentName(appCtx, cls));
            if (ids != null) {
                for (int id : ids) {
                    if (targetSet.contains(id)) {
                        WatchEntry w = Prefs.getActiveSymbol(appCtx, id);
                        needed.put(w.secid, w);
                    }
                }
            }
        }

        Map<String, GoldData> dataMap = fetchEntriesConcurrently(appCtx, needed);

        updateTrendProvider(appCtx, mgr, GoldWidgetSmallProvider.class, 1, dataMap, targetSet);
        updateTrendProvider(appCtx, mgr, GoldWidgetMediumProvider.class, 2, dataMap, targetSet);
        updateTrendProvider(appCtx, mgr, GoldWidgetLargeProvider.class, 3, dataMap, targetSet);
        updateStripWidgets(appCtx, mgr, dataMap, targetSet);

        if (needList) {
            List<QuoteItem> listItems = GoldPriceRepository.fetchCustomQuoteList(appCtx);
            if (listItems == null || listItems.isEmpty()) {
                listItems = Prefs.loadListCache(appCtx);
            }
            updateListWidgets(appCtx, mgr, listItems, targetSet);
        }
    }

    /** 仅在打开 App 或手动点刷新时后台静默预热关注池前 4 项缓存，实现桌面切换零等待且不增后台耗电 */
    public static void warmUpWatchlistAsync(Context ctx) {
        Context appCtx = ctx.getApplicationContext();
        WARMUP_EXECUTOR.execute(() -> {
            if (!GoldPriceRepository.isNetworkAvailable(appCtx)) return;
            List<WatchEntry> list = Prefs.getWatchlist(appCtx);
            int limit = Math.min(4, list.size());
            long now = System.currentTimeMillis();
            for (int i = 0; i < limit; i++) {
                WatchEntry w = list.get(i);
                GoldData cached = Prefs.loadCacheBySecid(appCtx, w.secid);
                if (cached == null || cached.points.isEmpty() || (now - cached.updatedAtMs > 10 * 60 * 1000L)) {
                    GoldPriceRepository.fetchByEntry(appCtx, w);
                }
            }
        });
    }

    /** 轻量 3 线程并发拉取多标的（离线秒回本地缓存，单任务上限 8 秒防广播超时） */
    private static Map<String, GoldData> fetchEntriesConcurrently(Context appCtx, Map<String, WatchEntry> needed) {
        Map<String, GoldData> dataMap = new HashMap<>();
        if (needed == null || needed.isEmpty()) return dataMap;
        if (!GoldPriceRepository.isNetworkAvailable(appCtx)) {
            for (Map.Entry<String, WatchEntry> e : needed.entrySet()) {
                GoldData cached = Prefs.loadCacheBySecid(appCtx, e.getKey());
                if (cached == null || cached.points.isEmpty()) {
                    Prefs.setLastFetchError(appCtx, e.getKey(), "当前无网络·请连接后重试");
                }
                dataMap.put(e.getKey(), cached);
            }
            return dataMap;
        }
        if (needed.size() == 1) {
            Map.Entry<String, WatchEntry> only = needed.entrySet().iterator().next();
            GoldData fresh = GoldPriceRepository.fetchByEntry(appCtx, only.getValue());
            if (fresh == null || fresh.points.isEmpty()) fresh = Prefs.loadCacheBySecid(appCtx, only.getKey());
            dataMap.put(only.getKey(), fresh);
            return dataMap;
        }
        Map<String, Future<GoldData>> futures = new LinkedHashMap<>();
        for (Map.Entry<String, WatchEntry> e : needed.entrySet()) {
            final WatchEntry entry = e.getValue();
            futures.put(e.getKey(), FETCH_POOL.submit(() -> GoldPriceRepository.fetchByEntry(appCtx, entry)));
        }
        for (Map.Entry<String, Future<GoldData>> f : futures.entrySet()) {
            GoldData fresh = null;
            try {
                fresh = f.getValue().get(8, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
            if (fresh == null || fresh.points.isEmpty()) {
                fresh = Prefs.loadCacheBySecid(appCtx, f.getKey());
            }
            dataMap.put(f.getKey(), fresh);
        }
        return dataMap;
    }

    public static void refreshBlocking(Context appCtx, boolean forceRedraw) {
        refreshBlocking(appCtx, forceRedraw, null);
    }

    public static void refreshBlocking(Context appCtx, boolean forceRedraw, Map<String, GoldData> preFetched) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(appCtx);
        Map<String, WatchEntry> needed = collectNeededEntries(appCtx, mgr);
        Map<String, GoldData> dataMap = new HashMap<>();
        Map<String, WatchEntry> toFetch = new LinkedHashMap<>();
        for (Map.Entry<String, WatchEntry> e : needed.entrySet()) {
            GoldData pre = preFetched != null ? preFetched.get(e.getKey()) : null;
            if (pre != null && !pre.points.isEmpty()) dataMap.put(e.getKey(), pre);
            else toFetch.put(e.getKey(), e.getValue());
        }
        if (!toFetch.isEmpty()) dataMap.putAll(fetchEntriesConcurrently(appCtx, toFetch));

        boolean hasList = hasAny(mgr, appCtx, GoldWidgetListProvider.class);
        List<QuoteItem> listItems = hasList ? GoldPriceRepository.fetchCustomQuoteList(appCtx) : null;
        if (hasList && (listItems == null || listItems.isEmpty())) {
            listItems = Prefs.loadListCache(appCtx);
        }

        String sig = buildRenderSignature(appCtx, needed, dataMap, listItems);
        if (!forceRedraw && sig.equals(Prefs.getLastRenderSig(appCtx))) return;
        Prefs.setLastRenderSig(appCtx, sig);

        updateTrendWidgets(appCtx, mgr, dataMap, null);
        updateStripWidgets(appCtx, mgr, dataMap, null);
        if (hasList) updateListWidgets(appCtx, mgr, listItems, null);

        try {
            TileService.requestListeningState(appCtx, new ComponentName(appCtx, GoldQuickTileService.class));
        } catch (Exception ignored) {
        }
    }

    public static void updateAllWidgetsFromCache(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        Map<String, WatchEntry> needed = collectNeededEntries(ctx, mgr);
        Map<String, GoldData> dataMap = new HashMap<>();
        for (String secid : needed.keySet()) {
            dataMap.put(secid, Prefs.loadCacheBySecid(ctx, secid));
        }
        updateTrendWidgets(ctx, mgr, dataMap, null);
        updateStripWidgets(ctx, mgr, dataMap, null);
        updateListWidgets(ctx, mgr, Prefs.loadListCache(ctx), null);
    }

    private static Map<String, WatchEntry> collectNeededEntries(Context ctx, AppWidgetManager mgr) {
        Map<String, WatchEntry> map = new LinkedHashMap<>();
        Class<?>[] providers = new Class<?>[]{
                GoldWidgetSmallProvider.class,
                GoldWidgetMediumProvider.class,
                GoldWidgetLargeProvider.class,
                GoldWidgetStripProvider.class
        };
        for (Class<?> cls : providers) {
            int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, cls));
            if (ids != null) {
                for (int id : ids) {
                    WatchEntry w = Prefs.getActiveSymbol(ctx, id);
                    map.put(w.secid, w);
                }
            }
        }
        if (Prefs.isLiveWatchActive(ctx)) {
            WatchEntry liveEntry = Prefs.getLiveWatchEntry(ctx);
            map.put(liveEntry.secid, liveEntry);
        }
        if (Prefs.isAlertEnabled(ctx)) {
            for (WatchEntry w : Prefs.getWatchlist(ctx)) {
                if (Prefs.getAlertLow(ctx, w.secid) > 0
                        || Prefs.getAlertHigh(ctx, w.secid) > 0
                        || Prefs.getAlertPct(ctx, w.secid) > 0) {
                    map.put(w.secid, w);
                }
            }
        }
        if (map.isEmpty()) {
            WatchEntry def = Prefs.getActiveSymbol(ctx, 0);
            map.put(def.secid, def);
        }
        return map;
    }

    private static boolean hasAny(AppWidgetManager mgr, Context ctx, Class<?> cls) {
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, cls));
        return ids != null && ids.length > 0;
    }

    private static String buildRenderSignature(Context ctx, Map<String, WatchEntry> needed, Map<String, GoldData> map, List<QuoteItem> list) {
        StringBuilder sb = new StringBuilder();
        sb.append(Prefs.isRedUp(ctx)).append("|")
          .append(Prefs.isLiveWatchActive(ctx)).append("|")
          .append(Prefs.getLiveWatchSecid(ctx)).append("|")
          .append(Prefs.isHoldingEnabled(ctx)).append("|")
          .append(Prefs.isSymbolDotEnabled(ctx)).append("|")
          .append(Prefs.getHoldingLotsRaw(ctx).hashCode()).append("|");
        for (Map.Entry<String, GoldData> e : map.entrySet()) {
            WatchEntry we = needed != null ? needed.get(e.getKey()) : null;
            sb.append(e.getKey()).append("@").append(MarketSchedule.getSessionLabel(we)).append("=");
            if (e.getValue() != null) {
                sb.append(e.getValue().dataFingerprint()).append("#").append(e.getValue().updatedAtMs / 60_000L);
            }
            sb.append(";");
        }
        if (list != null) {
            sb.append("L#").append(Prefs.loadListUpdatedMs(ctx) / 60_000L).append("|");
            for (QuoteItem q : list) sb.append(q.code).append(":").append(Math.round(q.price * 1000)).append(",");
        }
        return sb.toString();
    }

    private static float computePriceTextSp(int sizeType, String priceStr) {
        int len = priceStr != null ? priceStr.length() : 6;
        if (sizeType == 1) { // 2x2
            return len <= 6 ? 20f : (len == 7 ? 17f : 15f);
        } else if (sizeType == 2) { // 4x2
            return len <= 6 ? 24f : (len == 7 ? 20.5f : 18f);
        } else if (sizeType == 3) { // 4x4
            return len <= 6 ? 26f : (len == 7 ? 23f : 20f);
        } else { // 4x1 strip
            return len <= 6 ? 17f : (len == 7 ? 15.5f : 14f);
        }
    }

    private static String buildStatusPrefix(WatchEntry entry, GoldData data) {
        String session = MarketSchedule.getSessionLabel(entry);
        boolean stale = data != null && MarketSchedule.isSessionOpen(entry)
                && (System.currentTimeMillis() - data.updatedAtMs > 2 * 60 * 60 * 1000L);
        return stale ? (session + "·缓存") : session;
    }

    /** 构造顶栏标题：支持叠放露边标的微色点 + 锁定标的时自动隐藏 ⇄ 角标 */
    private static CharSequence buildTitleText(Context ctx, WatchEntry entry, boolean locked,
                                               boolean compact, int symIdx, int total) {
        SpannableStringBuilder ssb = new SpannableStringBuilder();
        if (Prefs.isSymbolDotEnabled(ctx)) {
            ssb.append("● ");
            ssb.setSpan(new ForegroundColorSpan(entry.getCategoryDotColor()), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            ssb.setSpan(new RelativeSizeSpan(0.76f), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        ssb.append(entry.name);
        if (!locked && total > 1) {
            ssb.append(compact ? " ⇄" : (" ⇄ " + (symIdx + 1) + "/" + total));
        }
        return ssb;
    }

    private static void updateTrendWidgets(Context ctx, AppWidgetManager mgr, Map<String, GoldData> map, Set<Integer> filterIds) {
        updateTrendProvider(ctx, mgr, GoldWidgetSmallProvider.class, 1, map, filterIds);
        updateTrendProvider(ctx, mgr, GoldWidgetMediumProvider.class, 2, map, filterIds);
        updateTrendProvider(ctx, mgr, GoldWidgetLargeProvider.class, 3, map, filterIds);
    }

    private static void updateTrendProvider(Context ctx, AppWidgetManager mgr, Class<?> cls,
                                            int sizeType, Map<String, GoldData> map, Set<Integer> filterIds) {
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, cls));
        if (ids == null || ids.length == 0) return;

        for (int id : ids) {
            if (filterIds != null && !filterIds.contains(id)) continue;
            Bundle opts = mgr.getAppWidgetOptions(id);
            int defW = sizeType == 1 ? 150 : 320;
            int defH = sizeType == 3 ? 320 : 150;
            int wDp = opts != null ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, defW) : defW;
            int hDp = opts != null ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, defH) : defH;
            if (wDp <= 0) wDp = Prefs.getWidgetWidthDp(ctx, id, defW);
            if (hDp <= 0) hDp = Prefs.getWidgetHeightDp(ctx, id, defH);
            Prefs.saveWidgetSizeDp(ctx, id, wDp, hDp);

            WatchEntry entry = Prefs.getActiveSymbol(ctx, id);
            GoldData data = map.get(entry.secid);
            if (data == null || data.points.isEmpty()) data = Prefs.loadCacheBySecid(ctx, entry.secid);
            mgr.updateAppWidget(id, buildTrendViews(ctx, cls, id, sizeType, wDp, hDp, entry, data));
        }
    }

    private static RemoteViews buildTrendViews(Context ctx, Class<?> cls, int widgetId,
                                               int sizeType, int wDp, int hDp,
                                               WatchEntry entry, GoldData data) {
        int layoutId = sizeType == 1 ? R.layout.widget_small
                : (sizeType == 2 ? R.layout.widget_medium : R.layout.widget_large);
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), layoutId);

        boolean redUp = Prefs.isRedUp(ctx);
        int periodDays = Prefs.getPeriodDays(ctx, widgetId);
        boolean liveActive = Prefs.isLiveWatchActive(ctx)
                && entry.secid.equals(Prefs.getLiveWatchEntry(ctx).secid);
        boolean locked = Prefs.isSymbolLocked(ctx, widgetId);
        ThemePalette palette = ThemePalette.resolve(ctx, widgetId);
        List<WatchEntry> watchlist = Prefs.getWatchlist(ctx);
        int symIdx = Prefs.getActiveSymbolIndex(ctx, widgetId);

        rv.setInt(android.R.id.background, "setBackgroundResource", palette.bgDrawableRes);
        rv.setTextColor(R.id.tv_title, palette.secondaryText);
        rv.setTextColor(R.id.tv_price, palette.primaryText);
        rv.setTextColor(R.id.tv_unit, palette.mutedText);
        rv.setTextColor(R.id.tv_time, palette.mutedText);

        PendingIntent openPi = createOpenAppPendingIntent(ctx, widgetId);
        rv.setOnClickPendingIntent(android.R.id.background, openPi);
        bindWidgetAction(ctx, cls, rv, R.id.btn_refresh, ACTION_REFRESH, widgetId, 1, 0);
        if (locked) {
            rv.setOnClickPendingIntent(R.id.tv_title, openPi);
        } else {
            bindWidgetAction(ctx, cls, rv, R.id.tv_title, ACTION_CYCLE_SYMBOL, widgetId, 4, 0);
        }

        if (sizeType >= 2) {
            rv.setTextViewText(R.id.btn_live, liveActive ? "● 盯盘中" : "● 盯盘");
            rv.setTextColor(R.id.btn_live, liveActive ? palette.accentColor : palette.mutedText);
            bindWidgetAction(ctx, cls, rv, R.id.btn_live, ACTION_LIVE_WATCH, widgetId, 2, 0);
        }

        rv.setTextViewText(R.id.tv_title, buildTitleText(ctx, entry, locked, sizeType == 1, symIdx, watchlist.size()));
        rv.setTextViewText(R.id.tv_unit, entry.unit);

        if (sizeType == 2) {
            rv.setTextViewText(R.id.btn_period, periodDays == 1 ? "分时 ↻" : (periodDays + "天 ↻"));
            rv.setTextColor(R.id.btn_period, palette.secondaryText);
            bindWidgetAction(ctx, cls, rv, R.id.btn_period, ACTION_CYCLE_PERIOD, widgetId, 3, 0);
        } else if (sizeType == 3) {
            bindPeriodBtn(ctx, cls, rv, R.id.btn_p1, widgetId, 1, periodDays == 1, palette);
            bindPeriodBtn(ctx, cls, rv, R.id.btn_p7, widgetId, 7, periodDays == 7, palette);
            bindPeriodBtn(ctx, cls, rv, R.id.btn_p30, widgetId, 30, periodDays == 30, palette);
            bindPeriodBtn(ctx, cls, rv, R.id.btn_p90, widgetId, 90, periodDays == 90, palette);
        }

        if (data == null || data.points.isEmpty()) {
            String err = Prefs.getLastFetchError(ctx, entry.secid);
            boolean hasErr = err != null && !err.isEmpty();
            rv.setTextViewText(R.id.tv_price, "--");
            rv.setTextViewText(R.id.tv_change, hasErr ? err : "正在同步...");
            rv.setTextColor(R.id.tv_change, palette.mutedText);
            if (sizeType >= 2) {
                rv.setTextViewText(R.id.tv_holding, "高 -- · 低 --");
                rv.setTextColor(R.id.tv_holding, palette.mutedText);
            }
            if (sizeType == 3) {
                rv.setTextViewText(R.id.tv_recent_rows, hasErr ? ("状态：" + err) : "正在同步近期收盘数据...");
            }
            rv.setTextViewText(R.id.tv_time, MarketSchedule.getSessionLabel(entry) + (hasErr ? " · 请重试" : " · 等待数据"));
            rv.setImageViewBitmap(R.id.iv_chart, ChartRenderer.render(ctx, null, 240, 120, false, false, false, 0, redUp, palette, 0,
                    hasErr ? err : "正在同步走势..."));
            return rv;
        }

        String pFmt = "%." + entry.decimals + "f";
        double price = data.currentPrice;
        double chgAmt = data.getChangeAmount();
        double chgPct = data.getChangePercent();
        boolean isUp = chgAmt >= 0;
        int trendColor = ChartRenderer.getTrendColor(isUp, redUp);

        String priceStr = String.format(Locale.US, pFmt, price);
        rv.setTextViewTextSize(R.id.tv_price, TypedValue.COMPLEX_UNIT_SP, computePriceTextSp(sizeType, priceStr));
        rv.setTextViewText(R.id.tv_price, priceStr);

        String sign = isUp ? "+" : "";
        String chgStr = sizeType == 1
                ? String.format(Locale.US, "%s%.2f%%", sign, chgPct)
                : String.format(Locale.US, "%s" + pFmt + " (%s%.2f%%)", sign, chgAmt, sign, chgPct);
        rv.setTextViewText(R.id.tv_change, chgStr);
        rv.setTextColor(R.id.tv_change, trendColor);

        String hhmm = new SimpleDateFormat("HH:mm", Locale.US).format(new Date(data.updatedAtMs));
        String fullTime = new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(data.updatedAtMs));
        String statusPrefix = buildStatusPrefix(entry, data);
        if (sizeType == 1) {
            rv.setTextViewText(R.id.tv_time, statusPrefix + " · " + hhmm);
        } else if (sizeType == 2) {
            String shortTag = entry.isCnyGold() ? "积存金" : (entry.isLondonGold() ? "伦敦金" : (entry.isUsdGold() ? "COMEX" : entry.code));
            rv.setTextViewText(R.id.tv_time, statusPrefix + " · " + shortTag + " · " + hhmm);
        } else {
            rv.setTextViewText(R.id.tv_time, statusPrefix + " · " + data.sourceName + " · " + fullTime);
        }

        boolean holdEnabled = Prefs.isHoldingEnabled(ctx);
        double costPrice = Prefs.getCostPrice(ctx, entry.secid);
        double holdGrams = Prefs.getHoldGrams(ctx, entry.secid);
        if (sizeType >= 2) {
            if (holdEnabled && costPrice > 0 && holdGrams > 0) {
                double profit = (price - costPrice) * holdGrams;
                double profitPct = (price - costPrice) / costPrice * 100.0;
                String pSign = profit >= 0 ? "+" : "";
                String curr = HoldingLot.currencySymbol(entry);
                rv.setTextViewText(R.id.tv_holding,
                        String.format(Locale.US, "持仓 %s%s%.1f (%s%.1f%%)",
                                pSign, curr, profit, pSign, profitPct));
                rv.setTextColor(R.id.tv_holding, ChartRenderer.getTrendColor(profit >= 0, redUp));
            } else {
                rv.setTextViewText(R.id.tv_holding,
                        String.format(Locale.US, "高 " + pFmt + " · 低 " + pFmt, data.dayHigh, data.dayLow));
                rv.setTextColor(R.id.tv_holding, palette.secondaryText);
            }
        }

        float density = ctx.getResources().getDisplayMetrics().density;
        float chartWDp = sizeType == 2 ? (wDp * 0.54f) : (wDp - 26f);
        float chartHDp = sizeType == 1 ? (hDp * 0.36f) : (sizeType == 2 ? (hDp * 0.62f) : (hDp * 0.42f));
        int pxW = Math.max(220, Math.min(960, Math.round(chartWDp * density)));
        int pxH = Math.max(110, Math.min(540, Math.round(chartHDp * density)));

        boolean isIntraday = (periodDays == 1 && data.intradayPoints.size() >= 2);
        Bitmap chart = ChartRenderer.render(ctx, data.slice(periodDays), pxW, pxH,
                sizeType == 3, sizeType >= 2, isIntraday, data.prevClose,
                redUp, palette, (holdEnabled && costPrice > 0) ? costPrice : 0.0);
        rv.setImageViewBitmap(R.id.iv_chart, chart);

        if (sizeType == 3) {
            rv.setTextColor(R.id.tv_recent_rows, palette.secondaryText);
            StringBuilder sb = new StringBuilder();
            int total = data.points.size();
            int start = Math.max(0, total - 4);
            for (int i = total - 1; i >= start; i--) {
                GoldData.Point p = data.points.get(i);
                String ps = p.changePct >= 0 ? "+" : "";
                sb.append(String.format(Locale.US, "%s   %8." + entry.decimals + "f %s   %s%.2f%%",
                        p.date, p.price, entry.unit, ps, p.changePct));
                if (i > start) sb.append("\n");
            }
            rv.setTextViewText(R.id.tv_recent_rows, sb.toString());
        }
        return rv;
    }

    /** 4×1 超薄单行条渲染：极简不占桌面，点左侧直接切标的（锁定时跳转配置） */
    private static void updateStripWidgets(Context ctx, AppWidgetManager mgr, Map<String, GoldData> map, Set<Integer> filterIds) {
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, GoldWidgetStripProvider.class));
        if (ids == null || ids.length == 0) return;

        boolean redUp = Prefs.isRedUp(ctx);
        List<WatchEntry> watchlist = Prefs.getWatchlist(ctx);

        for (int id : ids) {
            if (filterIds != null && !filterIds.contains(id)) continue;
            ThemePalette palette = ThemePalette.resolve(ctx, id);
            WatchEntry entry = Prefs.getActiveSymbol(ctx, id);
            boolean locked = Prefs.isSymbolLocked(ctx, id);
            int symIdx = Prefs.getActiveSymbolIndex(ctx, id);
            GoldData data = map.get(entry.secid);
            if (data == null || data.points.isEmpty()) data = Prefs.loadCacheBySecid(ctx, entry.secid);

            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_strip);
            rv.setInt(android.R.id.background, "setBackgroundResource", palette.bgDrawableRes);
            rv.setTextColor(R.id.tv_title, palette.primaryText);
            rv.setTextColor(R.id.tv_status, palette.mutedText);
            rv.setTextColor(R.id.tv_price, palette.primaryText);

            PendingIntent openPi = createOpenAppPendingIntent(ctx, id);
            rv.setOnClickPendingIntent(android.R.id.background, openPi);
            bindWidgetAction(ctx, GoldWidgetStripProvider.class, rv, R.id.btn_refresh, ACTION_REFRESH, id, 1, 0);
            if (locked) {
                rv.setOnClickPendingIntent(R.id.btn_switch_area, openPi);
            } else {
                bindWidgetAction(ctx, GoldWidgetStripProvider.class, rv, R.id.btn_switch_area, ACTION_CYCLE_SYMBOL, id, 4, 0);
            }

            rv.setTextViewText(R.id.tv_title, buildTitleText(ctx, entry, locked, true, symIdx, watchlist.size()));

            if (data == null || data.points.isEmpty()) {
                String err = Prefs.getLastFetchError(ctx, entry.secid);
                rv.setTextViewText(R.id.tv_status, (err != null && !err.isEmpty()) ? err : (MarketSchedule.getSessionLabel(entry) + " · 加载中"));
                rv.setTextViewText(R.id.tv_price, "--");
                rv.setTextViewText(R.id.tv_pill, "--");
                rv.setImageViewBitmap(R.id.iv_spark, ChartRenderer.renderMiniSpark(null, 0, 120, 48, true, redUp));
                mgr.updateAppWidget(id, rv);
                continue;
            }

            String pFmt = "%." + entry.decimals + "f";
            String priceStr = String.format(Locale.US, pFmt, data.currentPrice);
            rv.setTextViewTextSize(R.id.tv_price, TypedValue.COMPLEX_UNIT_SP, computePriceTextSp(4, priceStr));
            rv.setTextViewText(R.id.tv_price, priceStr);

            String hhmm = new SimpleDateFormat("HH:mm", Locale.US).format(new Date(data.updatedAtMs));
            rv.setTextViewText(R.id.tv_status, buildStatusPrefix(entry, data) + " · " + hhmm);

            double pct = data.getChangePercent();
            boolean isUp = pct >= 0;
            String sign = isUp ? "+" : "";
            rv.setTextViewText(R.id.tv_pill, String.format(Locale.US, "%s%.2f%%", sign, pct));
            boolean useRedPill = isUp ? redUp : !redUp;
            rv.setInt(R.id.tv_pill, "setBackgroundResource", useRedPill ? R.drawable.pill_red : R.drawable.pill_green);

            List<Double> sp = new ArrayList<>();
            List<GoldData.Point> src = data.intradayPoints.size() >= 2 ? data.intradayPoints : data.slice(15);
            for (GoldData.Point p : src) sp.add(p.price);
            Bitmap spark = ChartRenderer.renderMiniSpark(sp, data.prevClose, 180, 72, isUp, redUp);
            rv.setImageViewBitmap(R.id.iv_spark, spark);

            mgr.updateAppWidget(id, rv);
        }
    }

    private static void updateListWidgets(Context ctx, AppWidgetManager mgr, List<QuoteItem> items, Set<Integer> filterIds) {
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, GoldWidgetListProvider.class));
        if (ids == null || ids.length == 0) return;

        boolean redUp = Prefs.isRedUp(ctx);
        boolean liveActive = Prefs.isLiveWatchActive(ctx);
        long updatedMs = Prefs.loadListUpdatedMs(ctx);

        for (int id : ids) {
            if (filterIds != null && !filterIds.contains(id)) continue;
            ThemePalette palette = ThemePalette.resolve(ctx, id);
            Bundle opts = mgr.getAppWidgetOptions(id);
            int hDp = opts != null ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 140) : 140;
            boolean showThirdRow = hDp >= 190;

            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_list);
            rv.setInt(android.R.id.background, "setBackgroundResource", palette.bgDrawableRes);
            rv.setOnClickPendingIntent(android.R.id.background, createOpenAppPendingIntent(ctx, id));
            bindWidgetAction(ctx, GoldWidgetListProvider.class, rv, R.id.btn_refresh, ACTION_REFRESH, id, 1, 0);
            bindWidgetAction(ctx, GoldWidgetListProvider.class, rv, R.id.btn_live, ACTION_LIVE_WATCH, id, 2, 0);

            rv.setTextViewText(R.id.btn_live, liveActive ? "● 盯盘中" : "● 实时盯盘");
            rv.setTextColor(R.id.btn_live, liveActive ? palette.accentColor : palette.mutedText);
            rv.setTextColor(R.id.tv_time, palette.mutedText);
            if (updatedMs > 0) {
                rv.setTextViewText(R.id.tv_time, "更新于 " + new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(updatedMs)));
            }

            if (items != null && !items.isEmpty()) {
                bindQuoteRow(rv, items.get(0), R.id.row_1, R.id.tv_r1_name, R.id.tv_r1_tag,
                        R.id.tv_r1_code, R.id.iv_r1_spark, R.id.tv_r1_price, R.id.tv_r1_pill, palette, redUp, true);
                if (items.size() >= 2) {
                    bindQuoteRow(rv, items.get(1), R.id.row_2, R.id.tv_r2_name, R.id.tv_r2_tag,
                            R.id.tv_r2_code, R.id.iv_r2_spark, R.id.tv_r2_price, R.id.tv_r2_pill, palette, redUp, true);
                } else {
                    rv.setViewVisibility(R.id.row_2, View.GONE);
                }
                if (items.size() >= 3 && showThirdRow) {
                    bindQuoteRow(rv, items.get(2), R.id.row_3, R.id.tv_r3_name, R.id.tv_r3_tag,
                            R.id.tv_r3_code, R.id.iv_r3_spark, R.id.tv_r3_price, R.id.tv_r3_pill, palette, redUp, true);
                } else {
                    rv.setViewVisibility(R.id.row_3, View.GONE);
                }
            }
            mgr.updateAppWidget(id, rv);
        }
    }

    private static void bindQuoteRow(RemoteViews rv, QuoteItem item, int rowId,
                                     int nameId, int tagId, int codeId,
                                     int sparkId, int priceId, int pillId,
                                     ThemePalette palette, boolean redUp, boolean visible) {
        rv.setViewVisibility(rowId, visible ? View.VISIBLE : View.GONE);
        rv.setTextViewText(nameId, item.name);
        rv.setTextColor(nameId, palette.primaryText);
        rv.setTextViewText(tagId, item.marketTag);
        rv.setTextViewText(codeId, item.code);
        rv.setTextColor(codeId, palette.mutedText);

        String fmt = "%." + item.decimals + "f";
        String priceStr = String.format(Locale.US, fmt, item.price);
        rv.setTextViewTextSize(priceId, TypedValue.COMPLEX_UNIT_SP, priceStr.length() <= 6 ? 17f : (priceStr.length() == 7 ? 15f : 13.5f));
        rv.setTextViewText(priceId, priceStr);
        rv.setTextColor(priceId, palette.primaryText);

        double pct = item.getChangePct();
        boolean isUp = pct >= 0;
        String sign = isUp ? "+" : "";
        rv.setTextViewText(pillId, String.format(Locale.US, "%s%.2f%%", sign, pct));
        boolean useRedPill = isUp ? redUp : !redUp;
        rv.setInt(pillId, "setBackgroundResource", useRedPill ? R.drawable.pill_red : R.drawable.pill_green);

        Bitmap spark = ChartRenderer.renderMiniSpark(item.spark, item.prevClose, 180, 90, isUp, redUp);
        rv.setImageViewBitmap(sparkId, spark);
    }

    private static PendingIntent createOpenAppPendingIntent(Context ctx, int widgetId) {
        Intent openIntent = new Intent(ctx, MainActivity.class);
        openIntent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(ctx, widgetId * 100, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void bindWidgetAction(Context ctx, Class<?> cls, RemoteViews rv, int viewId,
                                         String action, int widgetId, int slot, int periodExtra) {
        Intent it = new Intent(ctx, cls);
        it.setAction(action);
        it.putExtra(EXTRA_TARGET_WIDGET_ID, widgetId);
        if (periodExtra > 0) it.putExtra(EXTRA_PERIOD_DAYS, periodExtra);
        PendingIntent pi = PendingIntent.getBroadcast(ctx, widgetId * 100 + slot, it,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(viewId, pi);
    }

    private static void bindPeriodBtn(Context ctx, Class<?> cls, RemoteViews rv,
                                      int viewId, int widgetId, int days, boolean active, ThemePalette palette) {
        rv.setTextColor(viewId, active ? palette.accentColor : palette.mutedText);
        int slot = days == 1 ? 11 : (days == 7 ? 12 : (days == 30 ? 13 : 14));
        bindWidgetAction(ctx, cls, rv, viewId, ACTION_SET_PERIOD, widgetId, slot, days);
    }
}
