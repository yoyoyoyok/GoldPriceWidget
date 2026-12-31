package com.goldwidget.app;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

public abstract class BaseGoldWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_MIUI_UPDATE = "miui.appwidget.action.APPWIDGET_UPDATE";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        if (appWidgetIds != null) {
            for (int id : appWidgetIds) {
                if (!Prefs.hasExplicitSymbol(context, id)) {
                    String pending = Prefs.consumePendingPinSecid(context);
                    if (pending != null && !pending.isEmpty()) {
                        Prefs.setActiveSymbolSecid(context, id, pending);
                        // 通过预设一键上桌的卡片默认锁定标的，避免叠放时误触切换
                        Prefs.setSymbolLocked(context, id, true);
                    }
                }
            }
        }
        WidgetUpdater.updateAllWidgetsFromCache(context);
        GoldSyncJobService.schedule(context);
        runRefreshWithGoAsync(context, false);
    }

    @Override
    public void onDeleted(Context context, int[] appWidgetIds) {
        super.onDeleted(context, appWidgetIds);
        if (appWidgetIds != null) {
            for (int id : appWidgetIds) Prefs.clearWidgetConfig(context, id);
        }
    }

    @Override
    public void onRestored(Context context, int[] oldWidgetIds, int[] newWidgetIds) {
        super.onRestored(context, oldWidgetIds, newWidgetIds);
        if (oldWidgetIds != null && newWidgetIds != null) {
            Prefs.migrateWidgetConfigs(context, oldWidgetIds, newWidgetIds);
            Prefs.invalidateRenderSig(context);
            WidgetUpdater.updateAllWidgetsFromCache(context);
        }
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager appWidgetManager,
                                          int appWidgetId, Bundle newOptions) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions);
        if (newOptions != null) {
            // 小米 HyperOS 叠放 / 布局迁移时自动重映射 Widget ID，防止配置重置
            if (newOptions.getBoolean("miuiIdChanged", false)
                    && !newOptions.getBoolean("miuiIdChangedComplete", false)) {
                int[] oldIds = newOptions.getIntArray("miuiOldIds");
                int[] newIds = newOptions.getIntArray("miuiNewIds");
                if (oldIds != null && newIds != null) {
                    Prefs.migrateWidgetConfigs(context, oldIds, newIds);
                }
                Bundle updated = new Bundle(newOptions);
                updated.putBoolean("miuiIdChangedComplete", true);
                appWidgetManager.updateAppWidgetOptions(appWidgetId, updated);
            }

            int w = newOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0);
            int h = newOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
            if (w > 0 && h > 0) Prefs.saveWidgetSizeDp(context, appWidgetId, w, h);
        }
        Prefs.invalidateRenderSig(context);
        WidgetUpdater.updateAllWidgetsFromCache(context);
        if (appWidgetId > 0) {
            runTargetedRefreshWithGoAsync(context, new int[]{appWidgetId});
        }
    }

    @Override
    public void onEnabled(Context context) {
        super.onEnabled(context);
        GoldSyncJobService.schedule(context);
        runRefreshWithGoAsync(context, false);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        int targetId = intent.getIntExtra(WidgetUpdater.EXTRA_TARGET_WIDGET_ID, 0);

        if (ACTION_MIUI_UPDATE.equals(action)) {
            // 小米 HyperOS 曝光刷新：兼容数组与单 ID，仅刷新当前被滑出/展示的特定卡片
            int[] ids = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS);
            if (ids == null || ids.length == 0) {
                int singleId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
                if (singleId > 0) ids = new int[]{singleId};
            }
            runTargetedRefreshWithGoAsync(context, ids);
        } else if (WidgetUpdater.ACTION_REFRESH.equals(action)) {
            runRefreshWithGoAsync(context, true);
        } else if (WidgetUpdater.ACTION_LIVE_WATCH.equals(action)) {
            String targetSecid = null;
            if (targetId > 0 && !(this instanceof GoldWidgetListProvider)) {
                targetSecid = Prefs.getActiveSymbol(context, targetId).secid;
            }
            LiveWatchService.toggle(context, targetSecid);
        } else if (WidgetUpdater.ACTION_CYCLE_PERIOD.equals(action)) {
            Prefs.cyclePeriodDays(context, targetId);
            Prefs.invalidateRenderSig(context);
            WidgetUpdater.updateAllWidgetsFromCache(context);
        } else if (WidgetUpdater.ACTION_SET_PERIOD.equals(action)) {
            Prefs.setPeriodDays(context, targetId, intent.getIntExtra(WidgetUpdater.EXTRA_PERIOD_DAYS, 30));
            Prefs.invalidateRenderSig(context);
            WidgetUpdater.updateAllWidgetsFromCache(context);
        } else if (WidgetUpdater.ACTION_CYCLE_SYMBOL.equals(action)) {
            if (Prefs.isSymbolLocked(context, targetId)) return;
            Prefs.cycleActiveSymbol(context, targetId);
            Prefs.invalidateRenderSig(context);
            WidgetUpdater.updateAllWidgetsFromCache(context);
            runRefreshWithGoAsync(context, false);
        } else if (WidgetUpdater.ACTION_WIDGET_PINNED.equals(action)) {
            int pinnedId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
            String presetSecid = intent.getStringExtra(WidgetUpdater.EXTRA_PRESET_SECID);
            if (pinnedId > 0 && presetSecid != null && !presetSecid.isEmpty()) {
                Prefs.setActiveSymbolSecid(context, pinnedId, presetSecid);
                Prefs.setSymbolLocked(context, pinnedId, true);
                Prefs.invalidateRenderSig(context);
                WidgetUpdater.updateAllWidgetsFromCache(context);
                runRefreshWithGoAsync(context, false);
            }
        }
    }

    /** 使用 goAsync() 保活广播生命周期，防止小米 HyperOS 提前冻结后台网络线程 */
    private void runRefreshWithGoAsync(Context context, boolean warmUp) {
        PendingResult pr = null;
        try {
            pr = goAsync();
        } catch (Exception ignored) {
        }
        final PendingResult pendingResult = pr;
        WidgetUpdater.refreshAsync(context, true, () -> {
            if (warmUp) WidgetUpdater.warmUpWatchlistAsync(context);
            if (pendingResult != null) {
                try { pendingResult.finish(); } catch (Exception ignored) {}
            }
        });
    }

    /** 仅针对当前曝光的小组件执行定向拉取与渲染，压在叠放底部的卡片零消耗 */
    private void runTargetedRefreshWithGoAsync(Context context, int[] targetIds) {
        PendingResult pr = null;
        try {
            pr = goAsync();
        } catch (Exception ignored) {
        }
        final PendingResult pendingResult = pr;
        WidgetUpdater.refreshSpecificWidgetsAsync(context, targetIds, () -> {
            if (pendingResult != null) {
                try { pendingResult.finish(); } catch (Exception ignored) {}
            }
        });
    }
}
