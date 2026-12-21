package com.goldwidget.app;

import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 小米控制中心下拉快捷磁贴：
 * 随时下拉一眼查看当前金价/指数与涨跌幅，轻点原地刷新并同步桌面小组件，长按打开 App。
 */
public class GoldQuickTileService extends TileService {
    private static final ExecutorService TILE_EXEC = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onStartListening() {
        super.onStartListening();
        WatchEntry entry = Prefs.getActiveSymbol(getApplicationContext(), 0);
        GoldData cached = Prefs.loadCacheBySecid(getApplicationContext(), entry.secid);
        updateTileOnMain(entry, cached);
    }

    @Override
    public void onClick() {
        super.onClick();
        Tile tile = getQsTile();
        if (tile != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.setSubtitle("刷新中...");
            }
            tile.updateTile();
        }
        TILE_EXEC.execute(() -> {
            WidgetUpdater.refreshBlocking(getApplicationContext(), true);
            WatchEntry entry = Prefs.getActiveSymbol(getApplicationContext(), 0);
            GoldData fresh = Prefs.loadCacheBySecid(getApplicationContext(), entry.secid);
            if (fresh == null || fresh.points.isEmpty()) {
                fresh = GoldPriceRepository.fetchByEntry(getApplicationContext(), entry);
            }
            final GoldData result = fresh;
            mainHandler.post(() -> updateTileOnMain(entry, result));
        });
    }

    private void updateTileOnMain(WatchEntry entry, GoldData data) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setIcon(Icon.createWithResource(this, R.drawable.ic_tile_gold));
        tile.setLabel(entry.name);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (data != null && !data.points.isEmpty()) {
                double pct = data.getChangePercent();
                String sign = pct >= 0 ? "+" : "";
                String fmt = "%." + entry.decimals + "f %s%.2f%%";
                tile.setSubtitle(String.format(Locale.US, fmt, data.currentPrice, sign, pct));
            } else {
                tile.setSubtitle("点按刷新");
            }
        }
        tile.setState(MarketSchedule.isSessionOpen(entry) ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }
}
