package com.goldwidget.app;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.transition.Fade;
import android.transition.TransitionManager;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int[] CIRCLE_PALETTE = new int[]{
            Color.parseColor("#8B7CF6"), // 柔紫
            Color.parseColor("#E96D7E"), // 珊瑚粉
            Color.parseColor("#F5A64B"), // 暖杏橙
            Color.parseColor("#92C956"), // 青柠绿
            Color.parseColor("#24B89B"), // 薄荷青
            Color.parseColor("#54A0FF"), // 天空蓝
            Color.parseColor("#A78BFA"), // 丁香紫
            Color.parseColor("#F28C5E")  // 蜜桃橙
    };

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private int activeWidgetId = 0;
    private int currentTab = 0;
    private int fetchSeq = 0;
    private boolean initializing = true;
    private String lastAnimKey = "";
    private String lastPriceSecid = "";
    private double lastDisplayedPrice = -1;
    private ValueAnimator priceAnimator;
    private ObjectAnimator refreshSpinAnimator;
    private boolean playedEntrance = false;
    private boolean barsAnimated = false;

    private ScrollView mainScroll;
    private ViewGroup mainContentRoot;
    private View bottomFloatingBar;
    private View[] pages;
    private FrameLayout[] navTabs;

    private TextView tvEditScope, tvGreetingLine1, tvGreetingLine2, tvPreviewSource;
    private TextView tvPreviewTitle, tvPreviewPrice, tvPreviewUnit, tvPreviewChange, tvPreviewMeta, tvPreviewHolding;
    private TextView tvBentoChartCaption, tvBentoRightLabel, tvBentoRightValue;
    private TextView tvCompanionIcon, tvCompanionTitle, tvCompanionDesc, btnHomeLiveToggle;
    private TextView tvMiuiStatus, tvLedgerSummary, tvAlertTarget, tvAlertSummary, tvVersionSubtitle;
    private ImageView ivPreviewChart;
    private ImageButton btnRefreshNow;
    private LinearLayout llSymbolCircles, llBentoBars, llHomeQuickList, llWatchlistContainer, llLotsContainer;
    private HorizontalScrollView hsSymbolCircles;
    private View navSlidingPill;

    private RadioGroup rgTheme, rgOpacity, rgPeriod, rgPreviewPeriod, rgColor, rgInterval;
    private Switch swHolding, swAlert, swLockSymbol, swSymbolDot;
    private EditText etAddCode, etAddName, etLotPrice, etLotGrams, etAlertLow, etAlertHigh;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setDecorFitsSystemWindows(false);
        setContentView(R.layout.activity_main);

        mainScroll = findViewById(R.id.main_scroll);
        mainContentRoot = findViewById(R.id.ll_main_content);
        bottomFloatingBar = findViewById(R.id.bottom_floating_bar);

        if (mainContentRoot != null) {
            final int baseL = mainContentRoot.getPaddingLeft();
            final int baseT = mainContentRoot.getPaddingTop();
            final int baseR = mainContentRoot.getPaddingRight();
            final int baseB = mainContentRoot.getPaddingBottom();
            final int navBaseB = bottomFloatingBar != null ? bottomFloatingBar.getPaddingBottom() : 0;
            findViewById(R.id.root_frame).setOnApplyWindowInsetsListener((v, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                mainContentRoot.setPadding(baseL + bars.left, baseT + bars.top, baseR + bars.right, baseB + bars.bottom);
                if (bottomFloatingBar != null) {
                    boolean imeOpen = insets.isVisible(WindowInsets.Type.ime());
                    bottomFloatingBar.setVisibility(imeOpen ? View.GONE : View.VISIBLE);
                    bottomFloatingBar.setPadding(
                            bottomFloatingBar.getPaddingLeft(),
                            bottomFloatingBar.getPaddingTop(),
                            bottomFloatingBar.getPaddingRight(),
                            navBaseB + bars.bottom
                    );
                }
                return insets;
            });
        }

        readWidgetIdFromIntent(getIntent());
        bindViews();
        bindActions();
        syncVersionSubtitle();

        syncControlsFromPrefs();
        bindSettingListeners();
        renderWatchlistEditor();
        renderLotsEditor();
        switchTab(0, false);

        GoldSyncJobService.schedule(this);
        renderPreviewCurrent();
        playEntranceAnimation();
        fetchAndRender(false);
        WidgetUpdater.warmUpWatchlistAsync(this);
    }

    private void bindViews() {
        pages = new View[]{
                findViewById(R.id.page_home),
                findViewById(R.id.page_watch),
                findViewById(R.id.page_widgets),
                findViewById(R.id.page_tools)
        };
        navTabs = new FrameLayout[]{
                findViewById(R.id.nav_tab_home),
                findViewById(R.id.nav_tab_watch),
                findViewById(R.id.nav_tab_widgets),
                findViewById(R.id.nav_tab_tools)
        };

        tvEditScope = findViewById(R.id.tv_edit_scope);
        tvGreetingLine1 = findViewById(R.id.tv_greeting_line1);
        tvGreetingLine2 = findViewById(R.id.tv_greeting_line2);
        tvPreviewSource = findViewById(R.id.tv_preview_source);
        tvPreviewTitle = findViewById(R.id.tv_preview_title);
        tvPreviewPrice = findViewById(R.id.tv_preview_price);
        tvPreviewUnit = findViewById(R.id.tv_preview_unit);
        tvPreviewChange = findViewById(R.id.tv_preview_change);
        tvPreviewMeta = findViewById(R.id.tv_preview_meta);
        tvPreviewHolding = findViewById(R.id.tv_preview_holding);

        tvBentoChartCaption = findViewById(R.id.tv_bento_chart_caption);
        tvBentoRightLabel = findViewById(R.id.tv_bento_right_label);
        tvBentoRightValue = findViewById(R.id.tv_bento_right_value);

        tvCompanionIcon = findViewById(R.id.tv_companion_icon);
        tvCompanionTitle = findViewById(R.id.tv_companion_title);
        tvCompanionDesc = findViewById(R.id.tv_companion_desc);
        btnHomeLiveToggle = findViewById(R.id.btn_home_live_toggle);

        tvMiuiStatus = findViewById(R.id.tv_miui_status);
        tvLedgerSummary = findViewById(R.id.tv_ledger_summary);
        tvAlertTarget = findViewById(R.id.tv_alert_target);
        tvAlertSummary = findViewById(R.id.tv_alert_summary);
        tvVersionSubtitle = findViewById(R.id.tv_version_subtitle);

        ivPreviewChart = findViewById(R.id.iv_preview_chart);
        btnRefreshNow = findViewById(R.id.btn_refresh_now);
        llSymbolCircles = findViewById(R.id.ll_symbol_circles);
        hsSymbolCircles = findViewById(R.id.hs_symbol_circles);
        navSlidingPill = findViewById(R.id.nav_sliding_pill);
        llBentoBars = findViewById(R.id.ll_bento_bars);
        llHomeQuickList = findViewById(R.id.ll_home_quick_list);
        llWatchlistContainer = findViewById(R.id.ll_watchlist_container);
        llLotsContainer = findViewById(R.id.ll_lots_container);

        rgTheme = findViewById(R.id.rg_theme);
        rgOpacity = findViewById(R.id.rg_opacity);
        rgPeriod = findViewById(R.id.rg_period);
        rgPreviewPeriod = findViewById(R.id.rg_preview_period);
        rgColor = findViewById(R.id.rg_color);
        rgInterval = findViewById(R.id.rg_interval);

        swHolding = findViewById(R.id.sw_holding);
        swAlert = findViewById(R.id.sw_alert);
        swLockSymbol = findViewById(R.id.sw_lock_symbol);
        swSymbolDot = findViewById(R.id.sw_symbol_dot);

        etAddCode = findViewById(R.id.et_add_code);
        etAddName = findViewById(R.id.et_add_name);
        etLotPrice = findViewById(R.id.et_lot_price);
        etLotGrams = findViewById(R.id.et_lot_grams);
        etAlertLow = findViewById(R.id.et_alert_low);
        etAlertHigh = findViewById(R.id.et_alert_high);
    }

    private void bindActions() {
        for (int i = 0; i < navTabs.length; i++) {
            final int tabIdx = i;
            navTabs[i].setOnClickListener(v -> {
                performHaptic(v, true);
                switchTab(tabIdx, true);
            });
            attachSpringPress(navTabs[i]);
        }

        View fab = findViewById(R.id.fab_quick_add);
        fab.setOnClickListener(v -> {
            performHaptic(v, false);
            showQuickFabMenu();
        });
        attachSpringPress(fab);

        btnRefreshNow.setOnClickListener(v -> {
            performHaptic(v, false);
            fetchAndRender(true);
        });
        attachSpringPress(btnRefreshNow);

        View btnSwap = findViewById(R.id.btn_header_swap);
        btnSwap.setOnClickListener(v -> {
            performHaptic(v, true);
            Prefs.cycleActiveSymbol(this, activeWidgetId);
            refreshFromCacheOnly();
            fetchAndRender(false);
        });
        attachSpringPress(btnSwap);

        findViewById(R.id.btn_switch_scope).setOnClickListener(v -> showScopePicker());
        findViewById(R.id.btn_jump_widgets).setOnClickListener(v -> switchTab(2, true));
        findViewById(R.id.btn_jump_watch).setOnClickListener(v -> switchTab(1, true));
        findViewById(R.id.card_bento_status).setOnClickListener(v -> {
            WatchEntry active = Prefs.getActiveSymbol(this, activeWidgetId);
            boolean showHolding = active.isCnyGold() && Prefs.isHoldingEnabled(this) && Prefs.getHoldGrams(this) > 0;
            switchTab(showHolding ? 3 : 2, true);
        });
        findViewById(R.id.card_bento_chart).setOnClickListener(v -> {
            performHaptic(v, true);
            Prefs.cyclePeriodDays(this, activeWidgetId);
            refreshFromCacheOnly();
        });

        btnHomeLiveToggle.setOnClickListener(v -> {
            performHaptic(v, false);
            LiveWatchService.toggle(this);
            updateCompanionCard(Prefs.getActiveSymbol(this, activeWidgetId),
                    Prefs.loadCacheBySecid(this, Prefs.getActiveSymbol(this, activeWidgetId).secid));
        });

        findViewById(R.id.btn_sync_style).setOnClickListener(v -> {
            Prefs.syncGlobalStyleToAllWidgets(this);
            refreshFromCacheOnly();
            Toast.makeText(this, "已将全局主题与透明度同步到所有桌面小组件", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_pin_gold).setOnClickListener(v ->
                pinPresetCard(GoldWidgetMediumProvider.class, "118.AU9999", "国内金价 4×2"));
        findViewById(R.id.btn_pin_sh).setOnClickListener(v ->
                pinPresetCard(GoldWidgetMediumProvider.class, "1.000001", "上证指数 4×2"));
        findViewById(R.id.btn_pin_dxy).setOnClickListener(v ->
                pinPresetCard(GoldWidgetMediumProvider.class, "100.UDI", "美元指数 4×2"));
        findViewById(R.id.btn_add_strip).setOnClickListener(v ->
                pinPresetCard(GoldWidgetStripProvider.class, null, "超薄单行 4×1"));
        findViewById(R.id.btn_add_list).setOnClickListener(v ->
                pinPresetCard(GoldWidgetListProvider.class, null, "自选行情榜 4×2"));
        findViewById(R.id.btn_add_small).setOnClickListener(v ->
                pinPresetCard(GoldWidgetSmallProvider.class, null, "迷你切换 2×2"));
        findViewById(R.id.btn_add_large).setOnClickListener(v ->
                pinPresetCard(GoldWidgetLargeProvider.class, null, "完整大卡 4×4"));

        bindQuickPresetChip(R.id.chip_gold_cny, "118.AU9999");
        bindQuickPresetChip(R.id.chip_gold_usd, "101.GC00Y");
        bindQuickPresetChip(R.id.chip_dxy, "100.UDI");
        bindQuickPresetChip(R.id.chip_sh_idx, "1.000001");
        bindQuickPresetChip(R.id.chip_sz_idx, "0.399001");
        bindQuickPresetChip(R.id.chip_cyb_idx, "0.399006");
        bindQuickPresetChip(R.id.chip_hs300, "1.000300");
        bindQuickPresetChip(R.id.chip_hsi, "100.HSI");
        bindQuickPresetChip(R.id.chip_ndx, "100.NDX");

        findViewById(R.id.btn_add_watch).setOnClickListener(v -> addWatchEntry());
        findViewById(R.id.btn_add_lot).setOnClickListener(v -> addHoldingLot());
        findViewById(R.id.btn_save_alert).setOnClickListener(v -> saveAlerts());
        findViewById(R.id.btn_battery_opt).setOnClickListener(v -> requestIgnoreBatteryOptimization());
        findViewById(R.id.btn_miui_autostart).setOnClickListener(v -> openMiuiAutoStartOrPower());
        findViewById(R.id.btn_miui_perm).setOnClickListener(v -> openMiuiPermissionEditor());
        findViewById(R.id.btn_miui_notif).setOnClickListener(v -> openAppNotificationSettings());
        findViewById(R.id.btn_export_backup).setOnClickListener(v -> exportBackupToClipboard());
        findViewById(R.id.btn_import_backup).setOnClickListener(v -> importBackupFromClipboard());

        int[] springIds = {
                R.id.btn_pin_gold, R.id.btn_pin_sh, R.id.btn_pin_dxy,
                R.id.btn_add_strip, R.id.btn_add_small, R.id.btn_add_list, R.id.btn_add_large,
                R.id.card_bento_chart, R.id.card_bento_status, R.id.btn_home_live_toggle
        };
        for (int sid : springIds) attachSpringPress(findViewById(sid));

        bindImeDone(etAddCode, this::addWatchEntry);
        bindImeDone(etAddName, this::addWatchEntry);
        bindImeDone(etLotGrams, this::addHoldingLot);
        bindImeDone(etAlertHigh, this::saveAlerts);
    }

    private void syncVersionSubtitle() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (tvVersionSubtitle != null) {
                tvVersionSubtitle.setText("每日金价工具箱  ·  v" + pi.versionName);
            }
        } catch (Exception ignored) {
        }
    }

    private void switchTab(int index, boolean animate) {
        int prev = currentTab;
        currentTab = index;
        for (int i = 0; i < pages.length; i++) {
            if (i == index) {
                pages[i].setVisibility(View.VISIBLE);
                if (animate && prev != index) {
                    float dir = index > prev ? dp(18) : -dp(18);
                    pages[i].setAlpha(0f);
                    pages[i].setTranslationX(dir);
                    pages[i].animate().alpha(1f).translationX(0f).setDuration(210L)
                            .setInterpolator(new DecelerateInterpolator()).start();
                } else {
                    pages[i].setAlpha(1f);
                    pages[i].setTranslationX(0f);
                }
            } else {
                pages[i].setVisibility(View.GONE);
            }
            navTabs[i].setBackground(null);
            navTabs[i].animate().alpha(i == index ? 1f : 0.48f).setDuration(160L).start();
        }
        moveNavSlidingPill(index, animate);
        if (mainScroll != null) mainScroll.scrollTo(0, 0);
    }

    private void moveNavSlidingPill(int index, boolean animate) {
        if (navSlidingPill == null || navTabs == null || index < 0 || index >= navTabs.length) return;
        navSlidingPill.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            int tabW = navTabs[index].getWidth();
            if (tabW <= 0) return;
            ViewGroup.LayoutParams lp = navSlidingPill.getLayoutParams();
            if (lp.width != tabW) {
                lp.width = tabW;
                navSlidingPill.setLayoutParams(lp);
                GradientDrawable pillBg = new GradientDrawable();
                pillBg.setShape(GradientDrawable.RECTANGLE);
                pillBg.setCornerRadius(dp(24));
                pillBg.setColor(getColor(R.color.nav_active_pill));
                navSlidingPill.setBackground(pillBg);
            }
            float targetX = navTabs[index].getLeft();
            if (animate) {
                navSlidingPill.animate().translationX(targetX).setDuration(260L)
                        .setInterpolator(new OvershootInterpolator(0.95f)).start();
            } else {
                navSlidingPill.setTranslationX(targetX);
            }
        });
    }

    private void playEntranceAnimation() {
        if (playedEntrance) return;
        playedEntrance = true;
        View[] cards = new View[]{
                findViewById(R.id.hero_card),
                findViewById(R.id.card_bento_chart),
                findViewById(R.id.card_bento_status),
                findViewById(R.id.card_companion)
        };
        for (int i = 0; i < cards.length; i++) {
            View c = cards[i];
            if (c == null) continue;
            c.setAlpha(0f);
            c.setTranslationY(dp(16));
            c.animate().alpha(1f).translationY(0f)
                    .setStartDelay(i * 45L)
                    .setDuration(280L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        }
    }

    private void startRefreshSpin() {
        if (btnRefreshNow == null) return;
        if (refreshSpinAnimator == null) {
            refreshSpinAnimator = ObjectAnimator.ofFloat(btnRefreshNow, "rotation", 0f, 360f);
            refreshSpinAnimator.setDuration(780L);
            refreshSpinAnimator.setRepeatCount(ValueAnimator.INFINITE);
            refreshSpinAnimator.setInterpolator(new LinearInterpolator());
        }
        if (!refreshSpinAnimator.isRunning()) refreshSpinAnimator.start();
    }

    private void stopRefreshSpin() {
        if (refreshSpinAnimator != null && refreshSpinAnimator.isRunning()) {
            refreshSpinAnimator.cancel();
        }
        if (btnRefreshNow != null) {
            btnRefreshNow.animate().rotation(0f).setDuration(200L)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
    }

    private CharSequence formatSplitPrice(double val, int decimals) {
        String raw = String.format(Locale.US, "%." + decimals + "f", val);
        int dot = raw.indexOf('.');
        if (dot <= 0) return raw;
        SpannableStringBuilder ssb = new SpannableStringBuilder(raw);
        ssb.setSpan(new RelativeSizeSpan(0.72f), dot, raw.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return ssb;
    }

    private void animatePriceTo(WatchEntry entry, double targetPrice) {
        if (priceAnimator != null) priceAnimator.cancel();
        if (entry.secid.equals(lastPriceSecid) && lastDisplayedPrice > 0 && Math.abs(targetPrice - lastDisplayedPrice) > 1e-6) {
            final double from = lastDisplayedPrice;
            priceAnimator = ValueAnimator.ofFloat(0f, 1f);
            priceAnimator.setDuration(320L);
            priceAnimator.setInterpolator(new DecelerateInterpolator());
            priceAnimator.addUpdateListener(anim -> {
                float f = (float) anim.getAnimatedValue();
                double cur = from + (targetPrice - from) * f;
                tvPreviewPrice.setText(formatSplitPrice(cur, entry.decimals));
            });
            priceAnimator.start();
        } else {
            tvPreviewPrice.setText(formatSplitPrice(targetPrice, entry.decimals));
        }
        lastPriceSecid = entry.secid;
        lastDisplayedPrice = targetPrice;
    }

    private void showQuickFabMenu() {
        String[] items = new String[]{
                "添加自选标的（股票/指数/ETF/外汇）",
                "一键推送「国内金价 4×2」到桌面",
                "记一笔黄金定投加仓",
                "立即刷新全部行情"
        };
        new AlertDialog.Builder(this)
                .setTitle("快捷工具")
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        switchTab(1, true);
                        etAddCode.requestFocus();
                    } else if (which == 1) {
                        pinPresetCard(GoldWidgetMediumProvider.class, "118.AU9999", "国内金价 4×2");
                    } else if (which == 2) {
                        switchTab(3, true);
                        etLotPrice.requestFocus();
                    } else if (which == 3) {
                        fetchAndRender(true);
                    }
                })
                .show();
    }

    private void bindQuickPresetChip(int viewId, String secid) {
        View v = findViewById(viewId);
        if (v == null) return;
        v.setOnClickListener(btn -> {
            WatchEntry preset = WatchEntry.findPresetBySecid(secid);
            if (preset == null) return;
            List<WatchEntry> list = Prefs.getWatchlist(this);
            boolean exists = false;
            for (WatchEntry w : list) {
                if (w.secid.equals(preset.secid)) { exists = true; break; }
            }
            if (!exists) {
                list.add(preset);
                Prefs.saveWatchlist(this, list);
            }
            Prefs.setActiveSymbolSecid(this, activeWidgetId, preset.secid);
            refreshFromCacheOnly();
            fetchAndRender(false);
            Toast.makeText(this, exists ? ("已切换到 " + preset.name) : ("已加入关注并切换到 " + preset.name), Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readWidgetIdFromIntent(intent);
        syncControlsFromPrefs();
        renderPreviewCurrent();
    }

    private void readWidgetIdFromIntent(Intent intent) {
        if (intent != null) {
            activeWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (activeWidgetId > 0 && !isWidgetStillActive(activeWidgetId)) {
            activeWidgetId = 0;
            syncControlsFromPrefs();
        }
        renderPreviewCurrent();
        updateSystemStatusText();
    }

    private boolean isWidgetStillActive(int widgetId) {
        int[] ids = collectAllWidgetIds();
        for (int id : ids) if (id == widgetId) return true;
        return false;
    }

    private int[] collectAllWidgetIds() {
        AppWidgetManager mgr = AppWidgetManager.getInstance(this);
        List<Integer> all = new ArrayList<>();
        Class<?>[] providers = new Class<?>[]{
                GoldWidgetStripProvider.class, GoldWidgetSmallProvider.class,
                GoldWidgetMediumProvider.class, GoldWidgetLargeProvider.class, GoldWidgetListProvider.class
        };
        for (Class<?> cls : providers) {
            int[] arr = mgr.getAppWidgetIds(new ComponentName(this, cls));
            if (arr != null) for (int id : arr) all.add(id);
        }
        int[] out = new int[all.size()];
        for (int i = 0; i < all.size(); i++) out[i] = all.get(i);
        return out;
    }

    @Override
    protected void onDestroy() {
        stopRefreshSpin();
        if (priceAnimator != null) priceAnimator.cancel();
        executor.shutdownNow();
        super.onDestroy();
    }

    private void showScopePicker() {
        AppWidgetManager mgr = AppWidgetManager.getInstance(this);
        List<String> labels = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        labels.add("全局默认配置（所有新卡片自动继承）");
        ids.add(0);

        addProviderIds(mgr, GoldWidgetStripProvider.class, "超薄单行 4×1", labels, ids);
        addProviderIds(mgr, GoldWidgetMediumProvider.class, "走势中号 4×2", labels, ids);
        addProviderIds(mgr, GoldWidgetSmallProvider.class, "迷你小号 2×2", labels, ids);
        addProviderIds(mgr, GoldWidgetLargeProvider.class, "完整大号 4×4", labels, ids);
        addProviderIds(mgr, GoldWidgetListProvider.class, "自选行情榜 4×2", labels, ids);

        new AlertDialog.Builder(this)
                .setTitle("选择编辑范围")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    activeWidgetId = ids.get(which);
                    syncControlsFromPrefs();
                    renderPreviewCurrent();
                })
                .show();
    }

    private void addProviderIds(AppWidgetManager mgr, Class<?> cls, String name,
                                List<String> labels, List<Integer> outIds) {
        int[] arr = mgr.getAppWidgetIds(new ComponentName(this, cls));
        if (arr == null) return;
        for (int id : arr) {
            WatchEntry sym = Prefs.getActiveSymbol(this, id);
            String lockTag = (cls != GoldWidgetListProvider.class && Prefs.isSymbolLocked(this, id)) ? " [锁定]" : "";
            String extra = cls == GoldWidgetListProvider.class ? "" : (" · " + sym.name + lockTag);
            labels.add(name + " #" + id + extra);
            outIds.add(id);
        }
    }

    private void updateSystemStatusText() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean ignoring = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        boolean notifOk = Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        String brand = Build.MANUFACTURER != null ? Build.MANUFACTURER : "Android";
        String livePill = "";
        if (Build.VERSION.SDK_INT >= 36) {
            try {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) {
                    boolean canPromote = Boolean.TRUE.equals(nm.getClass().getMethod("canPostPromotedNotifications").invoke(nm));
                    livePill = "  |  实时胶囊：" + (canPromote ? "已开 ✓" : "未开");
                }
            } catch (Exception ignored) {
            }
        }
        tvMiuiStatus.setText("设备：" + brand + " (Android " + Build.VERSION.RELEASE + ")  |  电池优化："
                + (ignoring ? "已放行 ✓" : "受限 ⚠") + "  |  通知：" + (notifOk ? "已开 ✓" : "未开") + livePill);
    }

    private void syncControlsFromPrefs() {
        initializing = true;
        WatchEntry active = Prefs.getActiveSymbol(this, activeWidgetId);
        tvEditScope.setText(activeWidgetId > 0 ? ("组件 #" + activeWidgetId) : "全局配置");

        int tm = Prefs.getThemeMode(this, activeWidgetId);
        rgTheme.check(tm == Prefs.THEME_LIGHT ? R.id.rb_theme_light : (tm == Prefs.THEME_MONET ? R.id.rb_theme_monet : R.id.rb_theme_dark));
        int op = Prefs.getBgOpacity(this, activeWidgetId);
        rgOpacity.check(op <= 50 ? R.id.rb_op_35 : (op <= 85 ? R.id.rb_op_80 : R.id.rb_op_100));
        int p = Prefs.getPeriodDays(this, activeWidgetId);
        rgPeriod.check(p == 1 ? R.id.rb_p1 : (p == 7 ? R.id.rb_p7 : (p == 90 ? R.id.rb_p90 : R.id.rb_p30)));
        rgPreviewPeriod.check(p == 1 ? R.id.rb_prev_p1 : (p == 7 ? R.id.rb_prev_p7 : (p == 90 ? R.id.rb_prev_p90 : R.id.rb_prev_p30)));
        rgColor.check(Prefs.isRedUp(this) ? R.id.rb_red_up : R.id.rb_green_up);
        int m = Prefs.getRefreshMinutes(this);
        rgInterval.check(m == 30 ? R.id.rb_30m : (m == 120 ? R.id.rb_120m : (m == 0 ? R.id.rb_manual : R.id.rb_60m)));

        swLockSymbol.setChecked(Prefs.isSymbolLocked(this, activeWidgetId));
        swSymbolDot.setChecked(Prefs.isSymbolDotEnabled(this));
        swHolding.setChecked(Prefs.isHoldingEnabled(this));
        swAlert.setChecked(Prefs.isAlertEnabled(this));
        tvAlertTarget.setText("当前提醒标的：" + active.name + " (" + active.unit + ")");
        double al = Prefs.getAlertLow(this, active.secid);
        double ah = Prefs.getAlertHigh(this, active.secid);
        etAlertLow.setText(al > 0 ? String.valueOf(al) : "");
        etAlertHigh.setText(ah > 0 ? String.valueOf(ah) : "");
        renderAlertSummary();
        initializing = false;
    }

    private void bindSettingListeners() {
        rgTheme.setOnCheckedChangeListener((g, id) -> {
            if (initializing) return;
            performHaptic(g, true);
            int mode = (id == R.id.rb_theme_light) ? Prefs.THEME_LIGHT
                    : (id == R.id.rb_theme_monet ? Prefs.THEME_MONET : Prefs.THEME_DARK);
            Prefs.setThemeMode(this, activeWidgetId, mode);
            refreshFromCacheOnly();
        });
        rgOpacity.setOnCheckedChangeListener((g, id) -> {
            if (initializing) return;
            performHaptic(g, true);
            int op = (id == R.id.rb_op_35) ? 35 : (id == R.id.rb_op_80 ? 80 : 100);
            Prefs.setBgOpacity(this, activeWidgetId, op);
            refreshFromCacheOnly();
        });
        rgPeriod.setOnCheckedChangeListener((g, id) -> {
            if (initializing) return;
            performHaptic(g, true);
            int days = (id == R.id.rb_p1) ? 1 : (id == R.id.rb_p7 ? 7 : (id == R.id.rb_p90 ? 90 : 30));
            Prefs.setPeriodDays(this, activeWidgetId, days);
            refreshFromCacheOnly();
        });
        rgPreviewPeriod.setOnCheckedChangeListener((g, id) -> {
            if (initializing) return;
            performHaptic(g, true);
            int days = (id == R.id.rb_prev_p1) ? 1 : (id == R.id.rb_prev_p7 ? 7 : (id == R.id.rb_prev_p90 ? 90 : 30));
            Prefs.setPeriodDays(this, activeWidgetId, days);
            refreshFromCacheOnly();
        });
        rgColor.setOnCheckedChangeListener((g, id) -> {
            if (initializing) return;
            performHaptic(g, true);
            Prefs.setRedUp(this, id == R.id.rb_red_up);
            refreshFromCacheOnly();
        });
        rgInterval.setOnCheckedChangeListener((g, id) -> {
            if (initializing) return;
            performHaptic(g, true);
            int mins = (id == R.id.rb_30m) ? 30 : (id == R.id.rb_120m ? 120 : (id == R.id.rb_manual ? 0 : 60));
            Prefs.setRefreshMinutes(this, mins);
            GoldSyncJobService.schedule(this);
        });
        swLockSymbol.setOnCheckedChangeListener((b, checked) -> {
            if (initializing) return;
            Prefs.setSymbolLocked(this, activeWidgetId, checked);
            refreshFromCacheOnly();
        });
        swSymbolDot.setOnCheckedChangeListener((b, checked) -> {
            if (initializing) return;
            Prefs.setSymbolDotEnabled(this, checked);
            refreshFromCacheOnly();
        });
        swHolding.setOnCheckedChangeListener((b, checked) -> {
            if (initializing) return;
            Prefs.setHoldingEnabled(this, checked);
            refreshFromCacheOnly();
        });
        swAlert.setOnCheckedChangeListener((b, checked) -> {
            if (initializing) return;
            Prefs.setAlertEnabled(this, checked);
            if (checked && Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 201);
            }
        });
    }

    // ---------- 彩色圆形标的条（仿参考图顶部日期彩圆） ----------
    private void renderSymbolCircles(WatchEntry active) {
        if (llSymbolCircles == null) return;
        llSymbolCircles.removeAllViews();
        List<WatchEntry> list = Prefs.getWatchlist(this);
        for (int i = 0; i < list.size(); i++) {
            WatchEntry w = list.get(i);
            boolean selected = w.secid.equals(active.secid);
            int color = CIRCLE_PALETTE[i % CIRCLE_PALETTE.length];

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(dp(48), LinearLayout.LayoutParams.WRAP_CONTENT);
            colLp.setMarginEnd(i == list.size() - 1 ? 0 : dp(6));
            col.setLayoutParams(colLp);

            TextView tvTop = new TextView(this);
            tvTop.setText(shortCircleLabel(w));
            tvTop.setTextSize(10.5f);
            tvTop.setMaxLines(1);
            tvTop.setTextColor(getColor(selected ? R.color.text_primary : R.color.text_muted));
            tvTop.setTypeface(null, selected ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            col.addView(tvTop);

            FrameLayout ring = new FrameLayout(this);
            LinearLayout.LayoutParams ringLp = new LinearLayout.LayoutParams(dp(42), dp(42));
            ringLp.topMargin = dp(6);
            ring.setLayoutParams(ringLp);
            if (selected) {
                GradientDrawable ringBg = new GradientDrawable();
                ringBg.setShape(GradientDrawable.OVAL);
                ringBg.setColor(Color.TRANSPARENT);
                ringBg.setStroke(dp(2), getColor(R.color.text_primary));
                ring.setBackground(ringBg);
                ring.setPadding(dp(3), dp(3), dp(3), dp(3));
            }

            TextView circle = new TextView(this);
            circle.setGravity(Gravity.CENTER);
            circle.setText(shortCircleGlyph(w));
            circle.setTextColor(Color.WHITE);
            circle.setTextSize(12.5f);
            circle.setTypeface(null, android.graphics.Typeface.BOLD);
            GradientDrawable fill = new GradientDrawable();
            fill.setShape(GradientDrawable.OVAL);
            fill.setColor(color);
            circle.setBackground(fill);
            ring.addView(circle, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            if (selected) {
                ring.setScaleX(1.08f);
                ring.setScaleY(1.08f);
                final View targetCol = col;
                if (hsSymbolCircles != null) {
                    hsSymbolCircles.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        int x = targetCol.getLeft() - (hsSymbolCircles.getWidth() - targetCol.getWidth()) / 2;
                        hsSymbolCircles.smoothScrollTo(Math.max(0, x), 0);
                    });
                }
            }
            col.addView(ring);
            col.setOnClickListener(v -> {
                performHaptic(v, true);
                Prefs.setActiveSymbolSecid(this, activeWidgetId, w.secid);
                refreshFromCacheOnly();
                fetchAndRender(false);
            });
            attachSpringPress(col);
            llSymbolCircles.addView(col);
        }
    }

    private String shortCircleLabel(WatchEntry w) {
        if (w.isCnyGold()) return "上金";
        if (w.isUsdGold()) return "纽约";
        if ("100.UDI".equals(w.secid)) return "外汇";
        return w.marketTag;
    }

    private String shortCircleGlyph(WatchEntry w) {
        if (w.isCnyGold()) return "金";
        if (w.isUsdGold()) return "Au";
        if ("100.UDI".equals(w.secid)) return "美";
        if ("1.000001".equals(w.secid)) return "上";
        if ("0.399001".equals(w.secid)) return "深";
        if ("0.399006".equals(w.secid)) return "创";
        if ("1.000300".equals(w.secid)) return "沪";
        if ("100.HSI".equals(w.secid)) return "恒";
        if ("100.NDX".equals(w.secid)) return "纳";
        String trimmed = w.name != null ? w.name.trim() : "";
        if (trimmed.isEmpty()) return "•";
        return new String(Character.toChars(trimmed.codePointAt(0)));
    }

    // ---------- Bento 右卡 7 根极简竖条（仿参考图预算进度条） ----------
    private void renderBentoBars(WatchEntry active, GoldData data) {
        if (llBentoBars == null) return;
        llBentoBars.removeAllViews();
        int widgetCount = collectAllWidgetIds().length;
        int watchCount = Math.min(7, Prefs.getWatchlist(this).size());
        boolean isUp = data != null && data.getChangeAmount() >= 0;
        int trendColor = ChartRenderer.getTrendColor(isUp, Prefs.isRedUp(this));

        int bars = 7;
        for (int i = 0; i < bars; i++) {
            FrameLayout slot = new FrameLayout(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(10), dp(64));
            lp.setMarginEnd(i == bars - 1 ? 0 : dp(7));
            slot.setLayoutParams(lp);

            GradientDrawable track = new GradientDrawable();
            track.setShape(GradientDrawable.RECTANGLE);
            track.setCornerRadius(dp(5));
            track.setColor(getColor(R.color.surface_subtle));
            slot.setBackground(track);

            boolean activeBar = i < Math.max(1, watchCount);
            boolean highlightLast = (i == Math.max(0, Math.min(bars - 1, watchCount - 1)));
            if (highlightLast) {
                GradientDrawable fill = new GradientDrawable();
                fill.setShape(GradientDrawable.RECTANGLE);
                fill.setCornerRadius(dp(5));
                fill.setColor(trendColor);
                View v = new View(this);
                v.setBackground(fill);
                if (!barsAnimated) {
                    barsAnimated = true;
                    v.setPivotY(dp(64));
                    v.setScaleY(0.18f);
                    v.animate().scaleY(1f).setDuration(360L).setStartDelay(i * 35L)
                            .setInterpolator(new OvershootInterpolator(1.05f)).start();
                }
                slot.addView(v, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            } else if (activeBar) {
                GradientDrawable dot = new GradientDrawable();
                dot.setShape(GradientDrawable.OVAL);
                dot.setColor(getColor(R.color.accent_fresh));
                View v = new View(this);
                v.setBackground(dot);
                FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(8), dp(8), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                dlp.bottomMargin = dp(2);
                slot.addView(v, dlp);
            }
            llBentoBars.addView(slot);
        }

        if (active.isCnyGold() && Prefs.isHoldingEnabled(this) && Prefs.getHoldGrams(this) > 0 && data != null) {
            double profit = (data.currentPrice - Prefs.getCostPrice(this)) * Prefs.getHoldGrams(this);
            String s = profit >= 0 ? "+" : "";
            tvBentoRightLabel.setText("金价持仓浮盈");
            tvBentoRightValue.setText(String.format(Locale.US, "%s¥%.0f", s, profit));
        } else {
            tvBentoRightLabel.setText("桌面小组件");
            tvBentoRightValue.setText(widgetCount > 0 ? ("已放置 " + widgetCount + " 张") : "点击一键上桌");
        }
    }

    private void renderHomeQuickList(WatchEntry active) {
        if (llHomeQuickList == null) return;
        llHomeQuickList.removeAllViews();
        List<WatchEntry> list = Prefs.getWatchlist(this);
        for (int i = 0; i < list.size(); i++) {
            WatchEntry w = list.get(i);
            boolean selected = w.secid.equals(active.secid);
            GoldData cached = Prefs.loadCacheBySecid(this, w.secid);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(10), dp(10), dp(10));
            if (selected) row.setBackgroundResource(R.drawable.bento_inset_bg);

            View dot = new View(this);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(CIRCLE_PALETTE[i % CIRCLE_PALETTE.length]);
            dot.setBackground(dg);
            row.addView(dot, new LinearLayout.LayoutParams(dp(10), dp(10)));

            TextView tvName = new TextView(this);
            tvName.setText(w.name);
            tvName.setTextColor(getColor(R.color.text_primary));
            tvName.setTextSize(13.5f);
            tvName.setTypeface(null, selected ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            nlp.setMarginStart(dp(10));
            row.addView(tvName, nlp);

            TextView tvVal = new TextView(this);
            tvVal.setFontFeatureSettings("tnum");
            tvVal.setTextSize(13f);
            tvVal.setTypeface(null, android.graphics.Typeface.BOLD);
            if (cached != null && !cached.points.isEmpty()) {
                double pct = cached.getChangePercent();
                String s = pct >= 0 ? "+" : "";
                String fmt = "%." + w.decimals + "f  %s%.2f%%";
                tvVal.setText(String.format(Locale.US, fmt, cached.currentPrice, s, pct));
                tvVal.setTextColor(ChartRenderer.getTrendColor(pct >= 0, Prefs.isRedUp(this)));
            } else {
                tvVal.setText(w.code);
                tvVal.setTextColor(getColor(R.color.text_muted));
            }
            row.addView(tvVal);

            row.setOnClickListener(v -> {
                performHaptic(v, true);
                Prefs.setActiveSymbolSecid(this, activeWidgetId, w.secid);
                refreshFromCacheOnly();
                fetchAndRender(false);
            });
            llHomeQuickList.addView(row);
        }
    }

    private void updateCompanionCard(WatchEntry active, GoldData data) {
        if (tvCompanionIcon == null) return;
        tvCompanionIcon.setText(shortCircleGlyph(active));
        boolean live = Prefs.isLiveWatchActive(this);
        if (live) {
            tvCompanionTitle.setText("实时盯盘守护中");
            tvCompanionDesc.setText("每 20 秒同步小组件与通知胶囊，息屏自动结束");
            btnHomeLiveToggle.setText("● 停止实时盯盘");
        } else {
            tvCompanionTitle.setText(active.name + " · " + MarketSchedule.getSessionLabel(active));
            String src = (data != null && data.sourceName != null && !data.sourceName.isEmpty())
                    ? ("数据源：" + data.sourceName) : "随时点击下方按钮开启 3 分钟盯盘";
            tvCompanionDesc.setText(src);
            btnHomeLiveToggle.setText("● 开启 3 分钟盯盘");
        }
    }

    private void addWatchEntry() {
        WatchEntry entry = WatchEntry.parseUserInput(etAddCode.getText().toString(), etAddName.getText().toString());
        if (entry == null) {
            Toast.makeText(this, "请输入 6 位代码（如 518880 / SH000001）或名称（如 美元指数）", Toast.LENGTH_SHORT).show();
            return;
        }
        List<WatchEntry> list = Prefs.getWatchlist(this);
        for (WatchEntry existing : list) {
            if (existing.secid.equals(entry.secid)) {
                Toast.makeText(this, existing.name + " 已在关注列表中", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        list.add(entry);
        Prefs.saveWatchlist(this, list);
        Prefs.setActiveSymbolSecid(this, activeWidgetId, entry.secid);
        etAddCode.setText("");
        etAddName.setText("");
        hideKeyboard();
        refreshFromCacheOnly();
        fetchAndRender(false);
        Toast.makeText(this, "已加入关注池，正在同步行情", Toast.LENGTH_SHORT).show();
    }

    private void renderWatchlistEditor() {
        llWatchlistContainer.removeAllViews();
        List<WatchEntry> list = Prefs.getWatchlist(this);
        WatchEntry active = Prefs.getActiveSymbol(this, activeWidgetId);
        for (int i = 0; i < list.size(); i++) {
            final int idx = i;
            WatchEntry w = list.get(i);
            boolean isActive = active.secid.equals(w.secid);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(12), dp(8), dp(12));
            if (isActive) row.setBackgroundResource(R.drawable.bento_inset_bg);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = (i == 0 ? 0 : dp(6));
            row.setLayoutParams(rowLp);

            LinearLayout leftCol = new LinearLayout(this);
            leftCol.setOrientation(LinearLayout.VERTICAL);
            leftCol.setOnClickListener(v -> {
                Prefs.setActiveSymbolSecid(this, activeWidgetId, w.secid);
                refreshFromCacheOnly();
                fetchAndRender(false);
                switchTab(0, true);
            });

            SpannableStringBuilder titleSb = new SpannableStringBuilder("● " + w.name);
            titleSb.setSpan(new ForegroundColorSpan(CIRCLE_PALETTE[i % CIRCLE_PALETTE.length]), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            TextView tvName = new TextView(this);
            tvName.setText(titleSb);
            tvName.setTextColor(getColor(R.color.text_primary));
            tvName.setTextSize(14f);
            tvName.setTypeface(null, android.graphics.Typeface.BOLD);
            leftCol.addView(tvName);

            TextView tvCode = new TextView(this);
            tvCode.setText(w.marketTag + " · " + w.code + (isActive ? "  ·  当前查看" : ""));
            tvCode.setTextColor(getColor(isActive ? R.color.accent_fresh : R.color.text_muted));
            tvCode.setTextSize(11f);
            leftCol.addView(tvCode);

            row.addView(leftCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(makePillBtn("上桌", true, v ->
                    pinPresetCard(GoldWidgetMediumProvider.class, w.secid, w.name + " 4×2")));
            row.addView(makePillBtn("⋯", false, v -> showWatchItemMenu(list, idx)));
            llWatchlistContainer.addView(row);
        }
    }

    private void showWatchItemMenu(List<WatchEntry> list, int idx) {
        WatchEntry w = list.get(idx);
        String[] actions = new String[]{"设为当前预览", "修改短名（适合小卡片）", "上移一位", "下移一位", "移出自选"};
        new AlertDialog.Builder(this)
                .setTitle(w.name + " (" + w.code + ")")
                .setItems(actions, (d, which) -> {
                    if (which == 0) {
                        Prefs.setActiveSymbolSecid(this, activeWidgetId, w.secid);
                        refreshFromCacheOnly();
                        fetchAndRender(false);
                        switchTab(0, true);
                    } else if (which == 1) {
                        showRenameWatchDialog(list, idx);
                    } else if (which == 2 && idx > 0) {
                        Collections.swap(list, idx, idx - 1);
                        Prefs.saveWatchlist(this, list);
                        refreshFromCacheOnly();
                        WidgetUpdater.refreshAsync(this, true);
                    } else if (which == 3 && idx < list.size() - 1) {
                        Collections.swap(list, idx, idx + 1);
                        Prefs.saveWatchlist(this, list);
                        refreshFromCacheOnly();
                        WidgetUpdater.refreshAsync(this, true);
                    } else if (which == 4) {
                        if (list.size() <= 1) {
                            Toast.makeText(this, "至少保留 1 个关注标的", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        list.remove(idx);
                        Prefs.saveWatchlist(this, list);
                        refreshFromCacheOnly();
                        WidgetUpdater.refreshAsync(this, true);
                    }
                })
                .show();
    }

    private void showRenameWatchDialog(List<WatchEntry> list, int idx) {
        WatchEntry w = list.get(idx);
        EditText et = new EditText(this);
        et.setText(w.name);
        et.setSelection(w.name.length());
        et.setSingleLine(true);
        et.setPadding(40, 28, 40, 28);
        new AlertDialog.Builder(this)
                .setTitle("修改显示短名")
                .setView(et)
                .setPositiveButton("保存", (d, which) -> {
                    String next = et.getText().toString().trim();
                    if (!next.isEmpty()) {
                        w.name = next;
                        Prefs.saveWatchlist(this, list);
                        refreshFromCacheOnly();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private Button makePillBtn(String text, boolean accent, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(11f);
        b.setStateListAnimator(null);
        b.setTextColor(getColor(accent ? R.color.accent_fresh : R.color.text_secondary));
        b.setBackgroundResource(accent ? R.drawable.btn_accent_soft_bg : R.drawable.chip_pill_bg);
        b.setPadding(dp(12), dp(5), dp(12), dp(5));
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        b.setMinimumHeight(0);
        b.setMinHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(6));
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    private void addHoldingLot() {
        double price = parseDouble(etLotPrice.getText().toString());
        double grams = parseDouble(etLotGrams.getText().toString());
        if (price <= 0 || grams <= 0) {
            Toast.makeText(this, "请填写有效的买入单价与克重", Toast.LENGTH_SHORT).show();
            return;
        }
        List<HoldingLot> lots = Prefs.getHoldingLots(this);
        String today = new SimpleDateFormat("MM-dd", Locale.US).format(new Date());
        lots.add(new HoldingLot(today, price, grams));
        Prefs.saveHoldingLots(this, lots);
        Prefs.setHoldingEnabled(this, true);
        swHolding.setChecked(true);
        etLotPrice.setText("");
        etLotGrams.setText("");
        hideKeyboard();
        renderLotsEditor();
        refreshFromCacheOnly();
        Toast.makeText(this, "已记入加仓流水，均价已同步到成本线", Toast.LENGTH_SHORT).show();
    }

    private void renderLotsEditor() {
        llLotsContainer.removeAllViews();
        List<HoldingLot> lots = Prefs.getHoldingLots(this);
        if (lots.isEmpty()) {
            tvLedgerSummary.setText("暂未记录买入流水（记一笔后自动计算加权成本）");
            return;
        }
        double totalG = HoldingLot.totalGrams(lots);
        double avgP = HoldingLot.weightedAvgPrice(lots);
        tvLedgerSummary.setText(String.format(Locale.US, "共 %d 笔  ·  总克重 %.2f  ·  加权均价 %.2f",
                lots.size(), totalG, avgP));

        for (int i = 0; i < lots.size(); i++) {
            final int idx = i;
            HoldingLot l = lots.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));

            TextView tv = new TextView(this);
            tv.setText(String.format(Locale.US, "%s  买入 %.2f × %.2f", l.date, l.price, l.grams));
            tv.setTextColor(getColor(R.color.text_secondary));
            tv.setTextSize(12f);
            row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(makePillBtn("删除", false, v -> {
                lots.remove(idx);
                Prefs.saveHoldingLots(this, lots);
                renderLotsEditor();
                refreshFromCacheOnly();
            }));
            llLotsContainer.addView(row);
        }
    }

    private void saveAlerts() {
        WatchEntry active = Prefs.getActiveSymbol(this, activeWidgetId);
        boolean alertOn = swAlert.isChecked();
        Prefs.setAlertEnabled(this, alertOn);
        Prefs.setAlertLow(this, active.secid, parseDouble(etAlertLow.getText().toString()));
        Prefs.setAlertHigh(this, active.secid, parseDouble(etAlertHigh.getText().toString()));
        if (alertOn && Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 201);
        }
        PriceAlertManager.checkAndNotify(this, active, Prefs.loadCacheBySecid(this, active.secid));
        renderAlertSummary();
        hideKeyboard();
        Toast.makeText(this, active.name + " 到价提醒已保存", Toast.LENGTH_SHORT).show();
    }

    private void renderAlertSummary() {
        StringBuilder sb = new StringBuilder();
        for (WatchEntry w : Prefs.getWatchlist(this)) {
            double lo = Prefs.getAlertLow(this, w.secid);
            double hi = Prefs.getAlertHigh(this, w.secid);
            if (lo > 0 || hi > 0) {
                if (sb.length() > 0) sb.append("  |  ");
                sb.append(w.name).append(":");
                if (lo > 0) sb.append(" ≤").append(lo);
                if (hi > 0) sb.append(" ≥").append(hi);
            }
        }
        tvAlertSummary.setText(sb.length() > 0 ? ("已设阈值：" + sb) : "暂未设置任何标的阈值");
    }

    private void exportBackupToClipboard() {
        String json = Prefs.exportBackupJson(this);
        if (json.isEmpty()) {
            Toast.makeText(this, "导出失败", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("GoldWidgetBackup", json));
            Toast.makeText(this, "已复制自选、持仓与提醒配置到剪贴板", Toast.LENGTH_SHORT).show();
        }
    }

    private void importBackupFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) {
            Toast.makeText(this, "剪贴板为空，请先复制备份内容", Toast.LENGTH_SHORT).show();
            return;
        }
        CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
        boolean ok = Prefs.importBackupJson(this, cs != null ? cs.toString() : "");
        if (ok) {
            renderLotsEditor();
            refreshFromCacheOnly();
            GoldSyncJobService.schedule(this);
            Toast.makeText(this, "配置已恢复并同步至全部小组件", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "剪贴板内容不是有效的备份格式", Toast.LENGTH_SHORT).show();
        }
    }

    private void refreshFromCacheOnly() {
        Prefs.invalidateRenderSig(this);
        syncControlsFromPrefs();
        renderWatchlistEditor();
        renderPreviewCurrent();
        WidgetUpdater.updateAllWidgetsFromCache(this);
    }

    private void fetchAndRender(boolean showToast) {
        final int seq = ++fetchSeq;
        if (btnRefreshNow != null) btnRefreshNow.setEnabled(false);
        startRefreshSpin();
        tvPreviewSource.setText("● 同步中");
        WatchEntry active = Prefs.getActiveSymbol(this, activeWidgetId);
        executor.execute(() -> {
            GoldData fetched = null;
            try {
                fetched = GoldPriceRepository.fetchByEntry(getApplicationContext(), active);
                Map<String, GoldData> pre = new HashMap<>();
                if (fetched != null && !fetched.points.isEmpty()) pre.put(active.secid, fetched);
                WidgetUpdater.refreshBlocking(getApplicationContext(), true, pre);
                WidgetUpdater.warmUpWatchlistAsync(getApplicationContext());
            } catch (Exception ignored) {
            }
            final GoldData data = fetched;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || seq != fetchSeq) return;
                if (btnRefreshNow != null) btnRefreshNow.setEnabled(true);
                stopRefreshSpin();
                performHaptic(btnRefreshNow, true);
                WatchEntry current = Prefs.getActiveSymbol(this, activeWidgetId);
                if (current.secid.equals(active.secid)) renderPreview(active, data);
                else renderPreviewCurrent();
                renderWatchlistEditor();
                String err = Prefs.getLastFetchError(this, active.secid);
                if (data == null && "未查到该代码".equals(err)) {
                    Toast.makeText(this, "未查到该代码，可尝试 6 位代码(如 518880) 或 SH000001 / DXY", Toast.LENGTH_LONG).show();
                } else if (showToast) {
                    Toast.makeText(this, data != null ? "行情与全部小组件已刷新" : (err != null && !err.isEmpty() ? err : "拉取失败，请检查网络"), Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void renderPreviewCurrent() {
        WatchEntry active = Prefs.getActiveSymbol(this, activeWidgetId);
        renderPreview(active, Prefs.loadCacheBySecid(this, active.secid));
    }

    private void renderPreview(WatchEntry entry, GoldData data) {
        boolean redUp = Prefs.isRedUp(this);
        int period = Prefs.getPeriodDays(this, activeWidgetId);
        String periodText = period == 1 ? "分时" : ("近" + period + "天");
        boolean locked = Prefs.isSymbolLocked(this, activeWidgetId);

        renderSymbolCircles(entry);
        renderHomeQuickList(entry);
        renderBentoBars(entry, data);
        updateCompanionCard(entry, data);

        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String hello = hour < 11 ? "早上好" : (hour < 18 ? "下午好" : "晚上好");
        tvGreetingLine1.setText(hello + "，" + entry.name);
        tvPreviewTitle.setText(entry.name + (locked ? " · 已锁定" : "") + " · " + periodText);
        tvPreviewUnit.setText(entry.unit);
        tvPreviewSource.setText("● " + MarketSchedule.getSessionLabel(entry));

        ThemePalette palette = ThemePalette.resolve(this, activeWidgetId);
        if (data == null || data.points.isEmpty()) {
            String err = Prefs.getLastFetchError(this, entry.secid);
            boolean hasErr = err != null && !err.isEmpty();
            tvGreetingLine2.setText(hasErr ? err : "正在同步最新行情");
            if (priceAnimator != null) priceAnimator.cancel();
            lastPriceSecid = entry.secid;
            lastDisplayedPrice = -1;
            tvPreviewPrice.setText("--");
            tvPreviewChange.setText(hasErr ? err : "同步中");
            tvPreviewChange.setTextColor(palette.mutedText);
            tvPreviewChange.setBackground(null);
            tvPreviewChange.setPadding(0, 0, 0, 0);
            tvPreviewMeta.setText("高 --  低 --");
            tvPreviewHolding.setVisibility(View.GONE);
            tvBentoChartCaption.setText(hasErr ? "点刷新重试" : "加载走势中");
            ivPreviewChart.setImageBitmap(ChartRenderer.render(this, null, 480, 260, false, false, false, 0, redUp, palette, 0,
                    hasErr ? err : "同步走势中..."));
            return;
        }

        String pFmt = "%." + entry.decimals + "f";
        double amt = data.getChangeAmount();
        double pct = data.getChangePercent();
        String sign = amt >= 0 ? "+" : "";
        int trendColor = ChartRenderer.getTrendColor(amt >= 0, redUp);

        String mood = Math.abs(pct) < 0.15 ? "波动平稳" : (amt > 0 ? ("今日上涨 " + sign + String.format(Locale.US, "%.2f%%", pct))
                : ("今日回落 " + String.format(Locale.US, "%.2f%%", pct)));
        tvGreetingLine2.setText(mood);

        animatePriceTo(entry, data.currentPrice);
        tvPreviewChange.setText(String.format(Locale.US, "%s" + pFmt + " (%s%.2f%%)", sign, amt, sign, pct));
        tvPreviewChange.setTextColor(trendColor);
        GradientDrawable chgBg = new GradientDrawable();
        chgBg.setShape(GradientDrawable.RECTANGLE);
        chgBg.setCornerRadius(dp(9));
        chgBg.setColor(Color.argb(30, Color.red(trendColor), Color.green(trendColor), Color.blue(trendColor)));
        tvPreviewChange.setBackground(chgBg);
        tvPreviewChange.setPadding(dp(8), dp(3), dp(8), dp(3));
        tvPreviewMeta.setText(String.format(Locale.US, "高 " + pFmt + "  低 " + pFmt, data.dayHigh, data.dayLow));
        tvBentoChartCaption.setText(periodText + (Math.abs(pct) >= 1.0 ? "波动显著" : "运行平稳"));

        boolean holdEnabled = entry.isCnyGold() && Prefs.isHoldingEnabled(this);
        double cost = Prefs.getCostPrice(this);
        double grams = Prefs.getHoldGrams(this);
        if (holdEnabled && cost > 0 && grams > 0) {
            double profit = (data.currentPrice - cost) * grams;
            double profitPct = (data.currentPrice - cost) / cost * 100.0;
            String ps = profit >= 0 ? "+" : "";
            tvPreviewHolding.setVisibility(View.VISIBLE);
            tvPreviewHolding.setText(String.format(Locale.US, "定投浮盈 %s¥%.2f (%s%.2f%%) · 均价 %.2f",
                    ps, profit, ps, profitPct, cost));
            tvPreviewHolding.setTextColor(ChartRenderer.getTrendColor(profit >= 0, redUp));
        } else {
            tvPreviewHolding.setVisibility(View.GONE);
        }

        boolean isIntraday = (period == 1 && !data.intradayPoints.isEmpty());
        ThemePalette chartPalette = ThemePalette.forInAppChart(this);
        Bitmap bmp = ChartRenderer.render(this, data.slice(period), 480, 260, false, false,
                isIntraday, data.prevClose, redUp, chartPalette, (holdEnabled && cost > 0) ? cost : 0.0);
        ivPreviewChart.setImageBitmap(bmp);
        animateHeroRefresh(entry.secid + "_" + period + "_" + data.updatedAtMs);
    }

    private void animateHeroRefresh(String animKey) {
        if (animKey.equals(lastAnimKey)) return;
        lastAnimKey = animKey;
        tvPreviewPrice.setAlpha(0.35f);
        tvPreviewPrice.setTranslationY(10f);
        tvPreviewPrice.animate().alpha(1f).translationY(0f).setDuration(180L)
                .setInterpolator(new DecelerateInterpolator()).start();
        ivPreviewChart.setAlpha(0.3f);
        ivPreviewChart.animate().alpha(1f).setDuration(220L)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    private void attachSpringPress(View v) {
        if (v == null) return;
        v.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.95f).scaleY(0.95f).setDuration(80L)
                        .setInterpolator(new DecelerateInterpolator()).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(180L)
                        .setInterpolator(new OvershootInterpolator(1.6f)).start();
            }
            return false;
        });
    }

    private void performHaptic(View v, boolean tick) {
        if (v == null) return;
        try {
            v.performHapticFeedback(tick ? HapticFeedbackConstants.CLOCK_TICK : HapticFeedbackConstants.CONTEXT_CLICK);
        } catch (Exception ignored) {
        }
    }

    private void bindImeDone(EditText et, Runnable onDone) {
        if (et == null) return;
        et.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_SEARCH) {
                onDone.run();
                return true;
            }
            return false;
        });
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            focus.clearFocus();
        }
    }

    private double parseDouble(String s) {
        try { return (s == null || s.trim().isEmpty()) ? 0.0 : Double.parseDouble(s.trim()); }
        catch (Exception e) { return 0.0; }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void pinPresetCard(Class<?> providerClass, String presetSecid, String label) {
        if (presetSecid != null && !presetSecid.isEmpty()) {
            WatchEntry preset = WatchEntry.findPresetBySecid(presetSecid);
            if (preset != null) Prefs.ensureInWatchlist(this, preset);
            Prefs.setPendingPinSecid(this, presetSecid);
            renderWatchlistEditor();
        }
        AppWidgetManager mgr = AppWidgetManager.getInstance(this);
        ComponentName cn = new ComponentName(this, providerClass);
        if (mgr.isRequestPinAppWidgetSupported()) {
            PendingIntent callback = null;
            if (presetSecid != null && !presetSecid.isEmpty()) {
                Intent cb = new Intent(this, providerClass);
                cb.setAction(WidgetUpdater.ACTION_WIDGET_PINNED);
                cb.putExtra(WidgetUpdater.EXTRA_PRESET_SECID, presetSecid);
                callback = PendingIntent.getBroadcast(this, (int) (System.currentTimeMillis() & 0xFFFF),
                        cb, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            }
            mgr.requestPinAppWidget(cn, null, callback);
            Toast.makeText(this, "正在推送「" + label + "」上桌（若未弹窗请开启快捷方式权限）", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "请长按桌面空白处 → 小组件 → 选择「每日金价」", Toast.LENGTH_LONG).show();
        }
    }

    private void requestIgnoreBatteryOptimization() {
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } catch (Exception e) { openAppDetails(); }
    }

    private void openMiuiAutoStartOrPower() {
        Intent[] intents = new Intent[]{
                new Intent().setComponent(new ComponentName(
                        "com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
                new Intent().setComponent(new ComponentName(
                        "com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"))
                        .putExtra("package_name", getPackageName())
                        .putExtra("package_label", getString(R.string.app_name))
        };
        for (Intent it : intents) {
            try { startActivity(it); return; } catch (Exception ignored) {}
        }
        openAppDetails();
    }

    private void openMiuiPermissionEditor() {
        try {
            Intent intent = new Intent("miui.intent.action.APP_PERM_EDITOR");
            intent.putExtra("extra_pkgname", getPackageName());
            startActivity(intent);
        } catch (Exception e) { openAppDetails(); }
    }

    private void openAppNotificationSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(intent);
        } catch (Exception e) { openAppDetails(); }
    }

    private void openAppDetails() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }
}
