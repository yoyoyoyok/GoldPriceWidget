package com.goldwidget.app;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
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
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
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
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int[] DOT_PALETTE = new int[]{
            Color.parseColor("#27C2CA"), // 品牌青
            Color.parseColor("#3A96EE"), // 品牌蓝
            Color.parseColor("#4EE0A8"), // 薄荷绿
            Color.parseColor("#F59E0B"), // 琥珀金
            Color.parseColor("#8B7CF6"), // 柔紫
            Color.parseColor("#EC6B7E"), // 珊瑚粉
            Color.parseColor("#0EA5E9"), // 天空蓝
            Color.parseColor("#10B981")  // 翡翠绿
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

    private TextView tvEditScope, tvPreviewSource;
    private TextView tvPreviewTitle, tvPreviewPrice, tvPreviewUnit, tvPreviewChange, tvPreviewMeta, tvPreviewHolding;
    private TextView tvBentoChartCaption, tvBentoRightLabel, tvBentoRightValue;
    private TextView tvCompanionTitle, tvCompanionDesc, btnHomeLiveToggle;
    private TextView tvMiuiStatus, tvLedgerTarget, tvLedgerSummary, tvAlertTarget, tvAlertSummary;
    private TextView tvVersionSubtitle, tvLiveSettingsSub;
    private ImageView ivPreviewChart;
    private ImageButton btnRefreshNow;
    private LinearLayout llSymbolCircles, llBentoBars, llHomeQuickList, llWatchlistContainer, llLotsContainer;
    private HorizontalScrollView hsSymbolCircles;
    private View navSlidingPill;

    private RadioGroup rgTheme, rgOpacity, rgPeriod, rgPreviewPeriod, rgColor, rgInterval;
    private Switch swHolding, swAlert, swLockSymbol, swSymbolDot;
    private EditText etAddCode, etAddName;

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

        tvCompanionTitle = findViewById(R.id.tv_companion_title);
        tvCompanionDesc = findViewById(R.id.tv_companion_desc);
        btnHomeLiveToggle = findViewById(R.id.btn_home_live_toggle);

        tvMiuiStatus = findViewById(R.id.tv_miui_status);
        tvLedgerTarget = findViewById(R.id.tv_ledger_target);
        tvLedgerSummary = findViewById(R.id.tv_ledger_summary);
        tvAlertTarget = findViewById(R.id.tv_alert_target);
        tvAlertSummary = findViewById(R.id.tv_alert_summary);
        tvVersionSubtitle = findViewById(R.id.tv_version_subtitle);
        tvLiveSettingsSub = findViewById(R.id.tv_live_settings_sub);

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

        findViewById(R.id.btn_switch_scope).setOnClickListener(v -> {
            performHaptic(v, true);
            showScopePicker();
        });
        findViewById(R.id.btn_jump_widgets).setOnClickListener(v -> switchTab(2, true));
        findViewById(R.id.btn_jump_watch).setOnClickListener(v -> switchTab(1, true));
        findViewById(R.id.card_bento_status).setOnClickListener(v -> {
            WatchEntry active = Prefs.getActiveSymbol(this, activeWidgetId);
            boolean showHolding = Prefs.isHoldingEnabled(this) && Prefs.getHoldGrams(this, active.secid) > 0;
            switchTab(showHolding ? 3 : 2, true);
        });
        findViewById(R.id.card_bento_chart).setOnClickListener(v -> {
            performHaptic(v, true);
            Prefs.cyclePeriodDays(this, activeWidgetId);
            refreshFromCacheOnly();
        });

        View.OnClickListener liveToggleClick = v -> {
            performHaptic(v, false);
            WatchEntry active = Prefs.getActiveSymbol(this, activeWidgetId);
            LiveWatchService.toggle(this, active.secid);
            updateCompanionCard(active, Prefs.loadCacheBySecid(this, active.secid));
        };
        btnHomeLiveToggle.setOnClickListener(liveToggleClick);
        findViewById(R.id.card_companion).setOnClickListener(liveToggleClick);

        findViewById(R.id.btn_sync_style).setOnClickListener(v -> {
            performHaptic(v, false);
            Prefs.syncGlobalStyleToAllWidgets(this);
            refreshFromCacheOnly();
            Toast.makeText(this, "已将全局主题与透明度同步到所有桌面小组件", Toast.LENGTH_SHORT).show();
        });

        findViewById(R.id.btn_pin_gold).setOnClickListener(v ->
                pinPresetCard(GoldWidgetMediumProvider.class, "118.AU9999", "浙商积存金 4×2"));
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
        bindQuickPresetChip(R.id.chip_gold_ldn, "122.XAU");
        bindQuickPresetChip(R.id.chip_gold_usd, "101.GC00Y");
        bindQuickPresetChip(R.id.chip_dxy, "100.UDI");
        bindQuickPresetChip(R.id.chip_sh_idx, "1.000001");
        bindQuickPresetChip(R.id.chip_sz_idx, "0.399001");
        bindQuickPresetChip(R.id.chip_cyb_idx, "0.399006");
        bindQuickPresetChip(R.id.chip_hs300, "1.000300");
        bindQuickPresetChip(R.id.chip_hsi, "100.HSI");
        bindQuickPresetChip(R.id.chip_ndx, "100.NDX");

        findViewById(R.id.btn_add_watch).setOnClickListener(v -> addWatchEntry());
        findViewById(R.id.btn_open_add_lot).setOnClickListener(v -> {
            performHaptic(v, true);
            showAddLotSheet();
        });
        findViewById(R.id.btn_open_edit_alert).setOnClickListener(v -> {
            performHaptic(v, true);
            showEditAlertSheet();
        });
        findViewById(R.id.row_live_settings).setOnClickListener(v -> {
            performHaptic(v, true);
            showLiveWatchSettingsSheet();
        });
        findViewById(R.id.row_backup_settings).setOnClickListener(v -> {
            performHaptic(v, true);
            showBackupSheet();
        });
        findViewById(R.id.row_keepalive_settings).setOnClickListener(v -> {
            performHaptic(v, true);
            showKeepAliveSheet();
        });

        int[] springIds = {
                R.id.btn_pin_gold, R.id.btn_pin_sh, R.id.btn_pin_dxy,
                R.id.btn_add_strip, R.id.btn_add_small, R.id.btn_add_list, R.id.btn_add_large,
                R.id.card_bento_chart, R.id.card_bento_status, R.id.btn_home_live_toggle
        };
        for (int sid : springIds) attachSpringPress(findViewById(sid));

        bindImeDone(etAddCode, this::addWatchEntry);
        bindImeDone(etAddName, this::addWatchEntry);
    }

    private void syncVersionSubtitle() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (tvVersionSubtitle != null) {
                tvVersionSubtitle.setText("每日金价  ·  v" + pi.versionName);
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
                findViewById(R.id.card_companion),
                findViewById(R.id.card_bento_chart),
                findViewById(R.id.card_bento_status)
        };
        for (int i = 0; i < cards.length; i++) {
            View c = cards[i];
            if (c == null) continue;
            c.setAlpha(0f);
            c.setTranslationY(dp(14));
            c.animate().alpha(1f).translationY(0f)
                    .setStartDelay(i * 40L)
                    .setDuration(260L)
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
        ssb.setSpan(new RelativeSizeSpan(0.70f), dot, raw.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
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

    // ==================== Modern Bottom Sheets ====================

    private void showQuickFabMenu() {
        List<BentoBottomSheet.GridItem> grid = new ArrayList<>();
        grid.add(new BentoBottomSheet.GridItem(
                R.drawable.ic_plus,
                Color.parseColor("#2227C2CA"),
                Color.parseColor("#1AA8B8"),
                "添加自选标的",
                "股票 / 指数 / ETF / 外汇",
                () -> {
                    switchTab(1, true);
                    if (etAddCode != null) etAddCode.requestFocus();
                }
        ));
        grid.add(new BentoBottomSheet.GridItem(
                R.drawable.ic_widget_add,
                Color.parseColor("#223A96EE"),
                Color.parseColor("#3A96EE"),
                "推送金价上桌",
                "一键添加 4×2 走势卡片",
                () -> pinPresetCard(GoldWidgetMediumProvider.class, "118.AU9999", "浙商积存金 4×2")
        ));
        grid.add(new BentoBottomSheet.GridItem(
                R.drawable.ic_wallet,
                Color.parseColor("#22F59E0B"),
                Color.parseColor("#E58A00"),
                "记一笔定投",
                "自动计算均价与成本线",
                this::showAddLotSheet
        ));
        grid.add(new BentoBottomSheet.GridItem(
                R.drawable.ic_sync_refresh,
                Color.parseColor("#2210B981"),
                Color.parseColor("#10B981"),
                "立即刷新行情",
                "同步全部桌面小组件",
                () -> fetchAndRender(true)
        ));
        BentoBottomSheet.showGridSheet(this, "快捷工具", "选择常用操作", grid);
    }

    private void showScopePicker() {
        AppWidgetManager mgr = AppWidgetManager.getInstance(this);
        List<BentoBottomSheet.ActionItem> items = new ArrayList<>();
        items.add(new BentoBottomSheet.ActionItem(
                R.drawable.ic_palette,
                Color.parseColor("#2227C2CA"),
                Color.parseColor("#1AA8B8"),
                "全局默认配置",
                "所有新添加的桌面卡片自动继承",
                activeWidgetId == 0,
                true,
                () -> {
                    activeWidgetId = 0;
                    syncControlsFromPrefs();
                    renderPreviewCurrent();
                }
        ));

        addProviderActionItems(mgr, GoldWidgetStripProvider.class, "超薄单行 4×1", items);
        addProviderActionItems(mgr, GoldWidgetMediumProvider.class, "走势中号 4×2", items);
        addProviderActionItems(mgr, GoldWidgetSmallProvider.class, "迷你小号 2×2", items);
        addProviderActionItems(mgr, GoldWidgetLargeProvider.class, "完整大号 4×4", items);
        addProviderActionItems(mgr, GoldWidgetListProvider.class, "自选行情榜 4×2", items);

        BentoBottomSheet.showActionSheet(this, "选择编辑范围", "可针对单张桌面小组件独立调整外观与标的", items, null);
    }

    private void addProviderActionItems(AppWidgetManager mgr, Class<?> cls, String name,
                                        List<BentoBottomSheet.ActionItem> out) {
        int[] arr = mgr.getAppWidgetIds(new ComponentName(this, cls));
        if (arr == null) return;
        for (int id : arr) {
            final int wid = id;
            WatchEntry sym = Prefs.getActiveSymbol(this, id);
            String lockTag = (cls != GoldWidgetListProvider.class && Prefs.isSymbolLocked(this, id)) ? " · 已锁定" : "";
            String sub = cls == GoldWidgetListProvider.class ? "多标的排行卡片" : (sym.name + " (" + sym.code + ")" + lockTag);
            out.add(new BentoBottomSheet.ActionItem(
                    R.drawable.ic_widget_add,
                    Color.parseColor("#223A96EE"),
                    Color.parseColor("#3A96EE"),
                    name + " #" + id,
                    sub,
                    activeWidgetId == id,
                    true,
                    () -> {
                        activeWidgetId = wid;
                        syncControlsFromPrefs();
                        renderPreviewCurrent();
                    }
            ));
        }
    }

    private void showWatchItemMenu(List<WatchEntry> list, int idx) {
        WatchEntry w = list.get(idx);
        WatchEntry active = Prefs.getActiveSymbol(this, activeWidgetId);
        boolean isCurrent = w.secid.equals(active.secid);

        List<BentoBottomSheet.ActionItem> actions = new ArrayList<>();
        actions.add(new BentoBottomSheet.ActionItem(
                R.drawable.ic_spark,
                Color.parseColor("#2227C2CA"),
                Color.parseColor("#1AA8B8"),
                "设为当前预览",
                "切换到首页主行情卡片查看",
                isCurrent,
                true,
                () -> {
                    Prefs.setActiveSymbolSecid(this, activeWidgetId, w.secid);
                    refreshFromCacheOnly();
                    fetchAndRender(false);
                    switchTab(0, true);
                }
        ));
        actions.add(new BentoBottomSheet.ActionItem(
                R.drawable.ic_pin_top,
                Color.parseColor("#223A96EE"),
                Color.parseColor("#3A96EE"),
                "置顶到首位",
                "同步到 4×2 自选行情榜第一行",
                false,
                idx > 0,
                () -> {
                    WatchEntry moved = list.remove(idx);
                    list.add(0, moved);
                    Prefs.saveWatchlist(this, list);
                    Prefs.invalidateRenderSig(this);
                    refreshFromCacheOnly();
                    WidgetUpdater.refreshAsync(this, true);
                    Toast.makeText(this, "已置顶 " + moved.name, Toast.LENGTH_SHORT).show();
                }
        ));
        actions.add(new BentoBottomSheet.ActionItem(
                R.drawable.ic_edit,
                Color.parseColor("#22F59E0B"),
                Color.parseColor("#E58A00"),
                "修改显示短名",
                "缩短名称更适合小尺寸桌面卡片",
                false,
                true,
                () -> showRenameWatchDialog(list, idx)
        ));
        actions.add(new BentoBottomSheet.ActionItem(
                R.drawable.ic_arrow_up,
                getColor(R.color.surface_subtle),
                getColor(R.color.text_secondary),
                "上移一位",
                null,
                false,
                idx > 0,
                () -> {
                    Collections.swap(list, idx, idx - 1);
                    Prefs.saveWatchlist(this, list);
                    Prefs.invalidateRenderSig(this);
                    refreshFromCacheOnly();
                    WidgetUpdater.refreshAsync(this, true);
                }
        ));
        actions.add(new BentoBottomSheet.ActionItem(
                R.drawable.ic_arrow_down,
                getColor(R.color.surface_subtle),
                getColor(R.color.text_secondary),
                "下移一位",
                null,
                false,
                idx < list.size() - 1,
                () -> {
                    Collections.swap(list, idx, idx + 1);
                    Prefs.saveWatchlist(this, list);
                    Prefs.invalidateRenderSig(this);
                    refreshFromCacheOnly();
                    WidgetUpdater.refreshAsync(this, true);
                }
        ));

        BentoBottomSheet.ActionItem destructive = new BentoBottomSheet.ActionItem(
                R.drawable.ic_trash,
                0, 0,
                "移出自选",
                null,
                false,
                true,
                () -> {
                    if (list.size() <= 1) {
                        Toast.makeText(this, "至少保留 1 个关注标的", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    WatchEntry removed = list.remove(idx);
                    Prefs.saveWatchlist(this, list);
                    if (Prefs.isLiveWatchActive(this) && removed.secid.equals(Prefs.getLiveWatchSecid(this))) {
                        LiveWatchService.toggle(this, list.get(0).secid);
                    }
                    Prefs.invalidateRenderSig(this);
                    refreshFromCacheOnly();
                    WidgetUpdater.refreshAsync(this, true);
                }
        );

        BentoBottomSheet.showActionSheet(this, w.name, w.marketTag + " · " + w.code, actions, destructive);
    }

    private void showRenameWatchDialog(List<WatchEntry> list, int idx) {
        WatchEntry w = list.get(idx);
        List<BentoBottomSheet.InputField> fields = new ArrayList<>();
        fields.add(new BentoBottomSheet.InputField(
                "卡片显示短名",
                "如：浙商积存金 / 黄金ETF",
                w.name,
                InputType.TYPE_CLASS_TEXT
        ));
        BentoBottomSheet.showInputSheet(this, "修改显示短名", w.marketTag + " · " + w.code, fields, "保存短名", vals -> {
            String next = vals.isEmpty() ? "" : vals.get(0).trim();
            if (next.isEmpty()) {
                Toast.makeText(this, "名称不能为空", Toast.LENGTH_SHORT).show();
                return false;
            }
            w.name = next;
            Prefs.saveWatchlist(this, list);
            refreshFromCacheOnly();
            return true;
        });
    }

    private void showAddLotSheet() {
        WatchEntry active = Prefs.getActiveSymbol(this, activeWidgetId);
        String unitQty = HoldingLot.qtyUnitLabel(active);
        List<BentoBottomSheet.InputField> fields = new ArrayList<>();
        fields.add(new BentoBottomSheet.InputField(
                "买入单价 (" + active.unit + ")",
                "请输入成交单价",
                "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
        ));
        fields.add(new BentoBottomSheet.InputField(
                "买入数量 (" + unitQty + ")",
                "请输入克重或份额",
                "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
        ));

        BentoBottomSheet.showInputSheet(this, "记一笔定投买入", "当前标的：" + active.name + " (" + active.code + ")", fields, "保存流水", vals -> {
            double price = parseDouble(vals.get(0));
            double qty = parseDouble(vals.get(1));
            if (price <= 0 || qty <= 0) {
                Toast.makeText(this, "请填写有效的买入单价与数量", Toast.LENGTH_SHORT).show();
                return false;
            }
            List<HoldingLot> lots = Prefs.getHoldingLots(this);
            String today = new SimpleDateFormat("MM-dd", Locale.US).format(new Date());
            lots.add(new HoldingLot(active.secid, today, price, qty));
            Prefs.saveHoldingLots(this, lots);
            Prefs.setHoldingEnabled(this, true);
            if (swHolding != null) swHolding.setChecked(true);
            renderLotsEditor();
            refreshFromCacheOnly();
            Toast.makeText(this, "已记入 " + active.name + " 持仓，均价已同步到成本线", Toast.LENGTH_SHORT).show();
            return true;
        });
    }

    private void showEditAlertSheet() {
        WatchEntry active = Prefs.getActiveSymbol(this, activeWidgetId);
        double al = Prefs.getAlertLow(this, active.secid);
        double ah = Prefs.getAlertHigh(this, active.secid);
        double ap = Prefs.getAlertPct(this, active.secid);

        List<BentoBottomSheet.InputField> fields = new ArrayList<>();
        fields.add(new BentoBottomSheet.InputField(
                "低价提醒 (" + active.unit + "，留空关闭)",
                "价格跌破此值时提醒",
                al > 0 ? String.valueOf(al) : "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
        ));
        fields.add(new BentoBottomSheet.InputField(
                "高价提醒 (" + active.unit + "，留空关闭)",
                "价格突破此值时提醒",
                ah > 0 ? String.valueOf(ah) : "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
        ));
        fields.add(new BentoBottomSheet.InputField(
                "日内涨跌幅异动提醒 ±%（如 1.5，留空关闭）",
                "单日涨跌幅达到此百分比时提醒",
                ap > 0 ? String.valueOf(ap) : "",
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
        ));

        BentoBottomSheet.showInputSheet(this, "编辑提醒阈值", "当前标的：" + active.name + " (" + active.code + ")", fields, "保存阈值", vals -> {
            double lo = parseOptionalPositive(vals.get(0));
            double hi = parseOptionalPositive(vals.get(1));
            double pct = parseOptionalPositive(vals.get(2));
            if (lo < 0 || hi < 0 || pct < 0) {
                Toast.makeText(this, "请输入有效的正数阈值，留空则关闭对应提醒", Toast.LENGTH_SHORT).show();
                return false;
            }
            if (lo > 0 && hi > 0 && lo >= hi) {
                Toast.makeText(this, "低价提醒需低于高价提醒", Toast.LENGTH_SHORT).show();
                return false;
            }
            Prefs.setAlertLow(this, active.secid, lo);
            Prefs.setAlertHigh(this, active.secid, hi);
            Prefs.setAlertPct(this, active.secid, pct);
            if (lo > 0 || hi > 0 || pct > 0) {
                Prefs.setAlertEnabled(this, true);
                if (swAlert != null) swAlert.setChecked(true);
                if (Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 201);
                }
            }
            PriceAlertManager.checkAndNotify(this, active, Prefs.loadCacheBySecid(this, active.secid));
            renderAlertSummary();
            Toast.makeText(this, active.name + " 到价与异动提醒已保存", Toast.LENGTH_SHORT).show();
            return true;
        });
    }

    private void showLiveWatchSettingsSheet() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        // Duration
        body.addView(makeSheetLabel("单次盯盘时长"));
        RadioGroup rgDur = makeSegmentedGroup(
                new String[]{"3分钟", "10分钟", "30分钟"},
                new int[]{3, 10, 30},
                Prefs.getLiveDurationMinutes(this),
                val -> {
                    Prefs.setLiveDurationMinutes(this, val);
                    syncLiveSettingsSubtitle();
                    renderPreviewCurrent();
                }
        );
        body.addView(rgDur);

        // Tick interval
        TextView lblTick = makeSheetLabel("盯盘刷新频率");
        ((LinearLayout.LayoutParams) lblTick.getLayoutParams()).topMargin = dp(14);
        body.addView(lblTick);
        RadioGroup rgTick = makeSegmentedGroup(
                new String[]{"10秒", "20秒", "30秒"},
                new int[]{10, 20, 30},
                Prefs.getLiveTickSeconds(this),
                val -> {
                    Prefs.setLiveTickSeconds(this, val);
                    syncLiveSettingsSubtitle();
                    renderPreviewCurrent();
                }
        );
        body.addView(rgTick);

        // Screen off switch
        Switch swOff = new Switch(this);
        swOff.setText("息屏后继续保持盯盘（耗电略增）");
        swOff.setTextColor(getColor(R.color.text_primary));
        swOff.setTextSize(13.5f);
        swOff.setThumbResource(R.drawable.switch_thumb);
        swOff.setTrackResource(R.drawable.switch_track);
        swOff.setChecked(Prefs.isLiveKeepScreenOff(this));
        swOff.setOnCheckedChangeListener((b, checked) -> {
            Prefs.setLiveKeepScreenOff(this, checked);
            syncLiveSettingsSubtitle();
            renderPreviewCurrent();
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(16);
        body.addView(swOff, slp);

        BentoBottomSheet.showCustomSheet(this, "超级岛与实时盯盘", "控制状态栏实时胶囊的持续时间与刷新频率", body);
    }

    private void showBackupSheet() {
        List<BentoBottomSheet.ActionItem> items = new ArrayList<>();
        items.add(new BentoBottomSheet.ActionItem(
                R.drawable.ic_backup,
                Color.parseColor("#2227C2CA"),
                Color.parseColor("#1AA8B8"),
                "复制备份配置到剪贴板",
                "包含全部自选标的、持仓流水与提醒阈值",
                false, true,
                this::exportBackupToClipboard
        ));
        items.add(new BentoBottomSheet.ActionItem(
                R.drawable.ic_check,
                Color.parseColor("#223A96EE"),
                Color.parseColor("#3A96EE"),
                "从剪贴板恢复配置",
                "覆盖当前自选与持仓，并同步至全部小组件",
                false, true,
                this::importBackupFromClipboard
        ));
        BentoBottomSheet.showActionSheet(this, "备份与数据恢复", "换机或重装时可快速迁移全部配置", items, null);
    }

    private void showKeepAliveSheet() {
        List<BentoBottomSheet.ActionItem> items = new ArrayList<>();
        items.add(new BentoBottomSheet.ActionItem(
                R.drawable.ic_shield,
                Color.parseColor("#2210B981"),
                Color.parseColor("#10B981"),
                "电池优化设为「无限制」",
                "防止 HyperOS 后台冻结导致小组件停更",
                false, true,
                this::requestIgnoreBatteryOptimization
        ));
        items.add(new BentoBottomSheet.ActionItem(
                R.drawable.ic_spark,
                Color.parseColor("#2227C2CA"),
                Color.parseColor("#1AA8B8"),
                "自启动与省电策略管理",
                "重启手机后自动恢复后台行情定时刷新",
                false, true,
                this::openMiuiAutoStartOrPower
        ));
        items.add(new BentoBottomSheet.ActionItem(
                R.drawable.ic_widget_add,
                Color.parseColor("#223A96EE"),
                Color.parseColor("#3A96EE"),
                "桌面快捷方式权限",
                "开启后支持在应用内「一键上桌」添加小组件",
                false, true,
                this::openMiuiPermissionEditor
        ));
        items.add(new BentoBottomSheet.ActionItem(
                R.drawable.ic_bell,
                Color.parseColor("#22F59E0B"),
                Color.parseColor("#E58A00"),
                "通知与超级岛焦点胶囊",
                "管理到价提醒与状态栏实时胶囊显示权限",
                false, true,
                this::openAppNotificationSettings
        ));
        String sub = tvMiuiStatus != null ? tvMiuiStatus.getText().toString() : "";
        BentoBottomSheet.showActionSheet(this, "HyperOS 后台保活与权限", sub, items, null);
    }

    private TextView makeSheetLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(getColor(R.color.text_secondary));
        tv.setTextSize(12.5f);
        tv.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private interface IntConsumer {
        void accept(int val);
    }

    private RadioGroup makeSegmentedGroup(String[] labels, int[] values, int currentVal, IntConsumer onSelect) {
        RadioGroup rg = new RadioGroup(this);
        rg.setOrientation(LinearLayout.HORIZONTAL);
        rg.setBackgroundResource(R.drawable.seg_track_bg);
        int pad = dp(3);
        rg.setPadding(pad, pad, pad, pad);
        rg.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)));
        int checkId = View.NO_ID;
        for (int i = 0; i < labels.length; i++) {
            RadioButton rb = new RadioButton(this);
            int id = View.generateViewId();
            rb.setId(id);
            rb.setTag(values[i]);
            rb.setButtonDrawable(null);
            rb.setBackgroundResource(R.drawable.seg_item_bg);
            rb.setGravity(Gravity.CENTER);
            rb.setText(labels[i]);
            rb.setTextSize(13f);
            rb.setTextColor(getColorStateList(R.color.seg_text_color));
            rb.setLayoutParams(new RadioGroup.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            rg.addView(rb);
            if (values[i] == currentVal) checkId = id;
        }
        if (checkId != View.NO_ID) rg.check(checkId);
        rg.setOnCheckedChangeListener((g, id) -> {
            View checked = g.findViewById(id);
            if (checked != null && checked.getTag() instanceof Integer) {
                performHaptic(g, true);
                onSelect.accept((Integer) checked.getTag());
            }
        });
        return rg;
    }

    private void syncLiveSettingsSubtitle() {
        if (tvLiveSettingsSub == null) return;
        int dur = Prefs.getLiveDurationMinutes(this);
        int tick = Prefs.getLiveTickSeconds(this);
        boolean off = Prefs.isLiveKeepScreenOff(this);
        tvLiveSettingsSub.setText(dur + "分钟 · 每" + tick + "秒刷新 · " + (off ? "息屏保持" : "息屏结束"));
    }

    // ==================== Preset Chips & Lifecycle ====================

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
        boolean focused = readWidgetIdFromIntent(intent);
        syncControlsFromPrefs();
        renderLotsEditor();
        renderWatchlistEditor();
        renderPreviewCurrent();
        if (focused) {
            switchTab(0, true);
            fetchAndRender(false);
        }
    }

    private boolean readWidgetIdFromIntent(Intent intent) {
        if (intent != null) {
            String focusSecid = intent.getStringExtra(LiveWatchService.EXTRA_FOCUS_SECID);
            if (focusSecid != null && !focusSecid.isEmpty()) {
                intent.removeExtra(LiveWatchService.EXTRA_FOCUS_SECID);
                activeWidgetId = 0;
                Prefs.setActiveSymbolSecid(this, 0, focusSecid);
                return true;
            }
            activeWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0);
        }
        return false;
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

    private void updateSystemStatusText() {
        if (tvMiuiStatus == null) return;
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean ignoring = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        boolean notifOk = Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        String livePill = "";
        if (Build.VERSION.SDK_INT >= 36) {
            try {
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) {
                    boolean canPromote = Boolean.TRUE.equals(nm.getClass().getMethod("canPostPromotedNotifications").invoke(nm));
                    livePill = " · 胶囊" + (canPromote ? "已开" : "未开");
                }
            } catch (Exception ignored) {
            }
        }
        tvMiuiStatus.setText("电池" + (ignoring ? "无限制 ✓" : "受限 ⚠")
                + " · 通知" + (notifOk ? "已开 ✓" : "未开") + livePill);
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
        rgInterval.check(m == 0 ? R.id.rb_manual : (m >= 60 ? R.id.rb_60m : (m == 30 ? R.id.rb_30m : R.id.rb_15m)));

        swLockSymbol.setChecked(Prefs.isSymbolLocked(this, activeWidgetId));
        swSymbolDot.setChecked(Prefs.isSymbolDotEnabled(this));
        swHolding.setChecked(Prefs.isHoldingEnabled(this));
        swAlert.setChecked(Prefs.isAlertEnabled(this));
        tvAlertTarget.setText("当前标的：" + active.name + " (" + active.unit + ")");

        syncLiveSettingsSubtitle();
        renderAlertSummary();
        renderLotsEditor();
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
            int mins = (id == R.id.rb_manual) ? 0 : (id == R.id.rb_60m ? 60 : (id == R.id.rb_30m ? 30 : 15));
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

    // ---------- 极简横向标的胶囊条（V9 取代彩色圆球） ----------
    private void renderSymbolPills(WatchEntry active) {
        if (llSymbolCircles == null) return;
        llSymbolCircles.removeAllViews();
        List<WatchEntry> list = Prefs.getWatchlist(this);
        for (int i = 0; i < list.size(); i++) {
            WatchEntry w = list.get(i);
            boolean selected = w.secid.equals(active.secid);
            int dotColor = DOT_PALETTE[i % DOT_PALETTE.length];

            LinearLayout pill = new LinearLayout(this);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setPadding(dp(12), dp(8), dp(14), dp(8));

            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(99));
            if (selected) {
                bg.setColor(getColor(R.color.surface_pill_active));
            } else {
                bg.setColor(getColor(R.color.card_bg));
                bg.setStroke(dp(1), getColor(R.color.card_border));
            }
            pill.setBackground(bg);

            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < list.size() - 1) plp.setMarginEnd(dp(8));
            pill.setLayoutParams(plp);

            View dot = new View(this);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(selected ? getColor(R.color.brand_start) : dotColor);
            dot.setBackground(dg);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(7), dp(7));
            dlp.setMarginEnd(dp(7));
            pill.addView(dot, dlp);

            TextView tv = new TextView(this);
            tv.setText(w.name);
            tv.setTextSize(13f);
            tv.setMaxLines(1);
            tv.setTextColor(getColor(selected ? R.color.fab_fg : R.color.text_primary));
            tv.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
            pill.addView(tv);

            if (selected && hsSymbolCircles != null) {
                final View targetPill = pill;
                hsSymbolCircles.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    int x = targetPill.getLeft() - (hsSymbolCircles.getWidth() - targetPill.getWidth()) / 2;
                    hsSymbolCircles.smoothScrollTo(Math.max(0, x), 0);
                });
            }

            pill.setOnClickListener(v -> {
                performHaptic(v, true);
                Prefs.setActiveSymbolSecid(this, activeWidgetId, w.secid);
                refreshFromCacheOnly();
                fetchAndRender(false);
            });
            attachSpringPress(pill);
            llSymbolCircles.addView(pill);
        }
    }

    // ---------- Bento 右卡 7 根极简竖条 ----------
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

        double activeQty = Prefs.getHoldGrams(this, active.secid);
        double activeCost = Prefs.getCostPrice(this, active.secid);
        if (Prefs.isHoldingEnabled(this) && activeQty > 0 && activeCost > 0 && data != null) {
            double profit = (data.currentPrice - activeCost) * activeQty;
            String s = profit >= 0 ? "+" : "";
            String curr = HoldingLot.currencySymbol(active);
            tvBentoRightLabel.setText(active.name + "持仓浮盈");
            tvBentoRightValue.setText(String.format(Locale.US, "%s%s%.0f", s, curr, profit));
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
            row.setPadding(dp(12), dp(11), dp(12), dp(11));
            row.setBackgroundResource(selected ? R.drawable.bento_inset_bg : R.drawable.ripple_row_bg);

            View dot = new View(this);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(DOT_PALETTE[i % DOT_PALETTE.length]);
            dot.setBackground(dg);
            row.addView(dot, new LinearLayout.LayoutParams(dp(9), dp(9)));

            TextView tvName = new TextView(this);
            tvName.setText(w.name);
            tvName.setTextColor(getColor(R.color.text_primary));
            tvName.setTextSize(14f);
            tvName.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            nlp.setMarginStart(dp(10));
            row.addView(tvName, nlp);

            TextView tvVal = new TextView(this);
            tvVal.setFontFeatureSettings("tnum");
            tvVal.setTextSize(13.5f);
            tvVal.setTypeface(null, Typeface.BOLD);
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
        if (tvCompanionTitle == null) return;
        boolean live = Prefs.isLiveWatchActive(this);
        int durMin = Prefs.getLiveDurationMinutes(this);
        int tickSec = Prefs.getLiveTickSeconds(this);
        boolean keepOff = Prefs.isLiveKeepScreenOff(this);
        if (live) {
            WatchEntry liveEntry = Prefs.getLiveWatchEntry(this);
            if (liveEntry.secid.equals(active.secid)) {
                tvCompanionTitle.setText("正在盯盘 · " + liveEntry.name);
                tvCompanionDesc.setText("每 " + tickSec + " 秒同步胶囊" + (keepOff ? " · 息屏保持" : " · 息屏结束"));
                btnHomeLiveToggle.setText("停止盯盘");
            } else {
                tvCompanionTitle.setText("当前盯盘：" + liveEntry.name);
                tvCompanionDesc.setText("点击切换为实时盯盘 " + active.name);
                btnHomeLiveToggle.setText("切换盯盘");
            }
        } else {
            tvCompanionTitle.setText(active.name + " · 超级岛实时盯盘");
            String src = (data != null && data.sourceName != null && !data.sourceName.isEmpty())
                    ? (data.sourceName + " · " + durMin + "分钟")
                    : ("点击开启 " + durMin + " 分钟状态栏胶囊盯盘");
            tvCompanionDesc.setText(src);
            btnHomeLiveToggle.setText("开启盯盘");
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
            row.setBackgroundResource(isActive ? R.drawable.bento_inset_bg : R.drawable.ripple_row_bg);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.topMargin = (i == 0 ? 0 : dp(6));
            row.setLayoutParams(rowLp);

            row.setOnClickListener(v -> {
                performHaptic(v, true);
                Prefs.setActiveSymbolSecid(this, activeWidgetId, w.secid);
                refreshFromCacheOnly();
                fetchAndRender(false);
                switchTab(0, true);
            });

            LinearLayout leftCol = new LinearLayout(this);
            leftCol.setOrientation(LinearLayout.VERTICAL);

            SpannableStringBuilder titleSb = new SpannableStringBuilder("● " + w.name);
            titleSb.setSpan(new ForegroundColorSpan(DOT_PALETTE[i % DOT_PALETTE.length]), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            TextView tvName = new TextView(this);
            tvName.setText(titleSb);
            tvName.setTextColor(getColor(R.color.text_primary));
            tvName.setTextSize(14.5f);
            tvName.setTypeface(null, Typeface.BOLD);
            leftCol.addView(tvName);

            TextView tvCode = new TextView(this);
            tvCode.setText(w.marketTag + " · " + w.code + (isActive ? "  ·  当前查看" : ""));
            tvCode.setTextColor(getColor(isActive ? R.color.accent_fresh : R.color.text_muted));
            tvCode.setTextSize(11.5f);
            leftCol.addView(tvCode);

            row.addView(leftCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (i > 0) {
                row.addView(makePillBtn("↑", false, v -> {
                    performHaptic(v, true);
                    Collections.swap(list, idx, idx - 1);
                    Prefs.saveWatchlist(this, list);
                    Prefs.invalidateRenderSig(this);
                    refreshFromCacheOnly();
                    WidgetUpdater.refreshAsync(this, true);
                }));
            }
            row.addView(makePillBtn("上桌", true, v ->
                    pinPresetCard(GoldWidgetMediumProvider.class, w.secid, w.name + " 4×2")));
            row.addView(makePillBtn("⋯", false, v -> {
                performHaptic(v, true);
                showWatchItemMenu(list, idx);
            }));
            llWatchlistContainer.addView(row);
        }
    }

    private Button makePillBtn(String text, boolean accent, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(11.5f);
        b.setStateListAnimator(null);
        b.setTextColor(getColor(accent ? R.color.accent_fresh : R.color.text_secondary));
        b.setBackgroundResource(accent ? R.drawable.btn_accent_soft_bg : R.drawable.chip_pill_bg);
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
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

    private void renderLotsEditor() {
        if (llLotsContainer == null) return;
        llLotsContainer.removeAllViews();
        WatchEntry active = Prefs.getActiveSymbol(this, activeWidgetId);
        String unitQty = HoldingLot.qtyUnitLabel(active);
        if (tvLedgerTarget != null) {
            tvLedgerTarget.setText("当前标的：" + active.name + " (" + active.unit + ")");
        }

        List<HoldingLot> allLots = Prefs.getHoldingLots(this);
        List<HoldingLot> curLots = HoldingLot.forSecid(allLots, active.secid);

        StringBuilder summary = new StringBuilder();
        if (curLots.isEmpty()) {
            summary.append(active.name).append(" 暂未记录买入流水");
        } else {
            double totalQ = HoldingLot.totalGrams(curLots);
            double avgP = HoldingLot.weightedAvgPrice(curLots);
            String pFmt = "%." + active.decimals + "f";
            summary.append(String.format(Locale.US, "%s：共 %d 笔 · %.2f%s · 均价 " + pFmt,
                    active.name, curLots.size(), totalQ, unitQty, avgP));
        }

        java.util.Set<String> heldSecids = HoldingLot.uniqueSecids(allLots);
        if (heldSecids.size() >= 2) {
            List<WatchEntry> wl = Prefs.getWatchlist(this);
            double totalCnyPnl = 0.0;
            int pricedCount = 0;
            for (String s : heldSecids) {
                WatchEntry matched = WatchEntry.findPresetBySecid(s);
                for (WatchEntry w : wl) {
                    if (w.secid.equals(s)) { matched = w; break; }
                }
                if (matched == null || !HoldingLot.isCnyDenominated(matched)) continue;
                GoldData gd = Prefs.loadCacheBySecid(this, s);
                double q = HoldingLot.totalGrams(allLots, s);
                double avg = HoldingLot.weightedAvgPrice(allLots, s);
                if (gd != null && gd.currentPrice > 0 && q > 0 && avg > 0) {
                    totalCnyPnl += (gd.currentPrice - avg) * q;
                    pricedCount++;
                }
            }
            if (pricedCount >= 2) {
                String ps = totalCnyPnl >= 0 ? "+" : "";
                summary.append(String.format(Locale.US, "\n人民币持仓汇总（%d个标的）：总浮盈 %s¥%.1f",
                        pricedCount, ps, totalCnyPnl));
            }
        }
        tvLedgerSummary.setText(summary.toString());

        String pFmt = "%." + active.decimals + "f";
        for (int i = 0; i < allLots.size(); i++) {
            final int globalIdx = i;
            HoldingLot l = allLots.get(i);
            if (!active.secid.equals(l.secid)) continue;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(4), dp(6), dp(2), dp(6));

            TextView tv = new TextView(this);
            tv.setFontFeatureSettings("tnum");
            tv.setText(String.format(Locale.US, "%s  买入 " + pFmt + " × %.2f%s", l.date, l.price, l.grams, unitQty));
            tv.setTextColor(getColor(R.color.text_secondary));
            tv.setTextSize(12.5f);
            row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(makePillBtn("删除", false, v -> {
                if (globalIdx >= 0 && globalIdx < allLots.size()) {
                    allLots.remove(globalIdx);
                    Prefs.saveHoldingLots(this, allLots);
                    refreshFromCacheOnly();
                }
            }));
            llLotsContainer.addView(row);
        }
    }

    private void renderAlertSummary() {
        StringBuilder sb = new StringBuilder();
        for (WatchEntry w : Prefs.getWatchlist(this)) {
            double lo = Prefs.getAlertLow(this, w.secid);
            double hi = Prefs.getAlertHigh(this, w.secid);
            double pct = Prefs.getAlertPct(this, w.secid);
            if (lo > 0 || hi > 0 || pct > 0) {
                if (sb.length() > 0) sb.append("  |  ");
                sb.append(w.name).append(":");
                if (lo > 0) sb.append(" ≤").append(lo);
                if (hi > 0) sb.append(" ≥").append(hi);
                if (pct > 0) sb.append(" ±").append(pct).append("%");
            }
        }
        tvAlertSummary.setText(sb.length() > 0 ? ("已设阈值：" + sb) : "暂未设置任何标的阈值，点击右上角编辑");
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

        renderSymbolPills(entry);
        renderHomeQuickList(entry);
        renderBentoBars(entry, data);
        updateCompanionCard(entry, data);

        tvPreviewTitle.setText(entry.name + (locked ? " · 已锁定" : "") + " · " + periodText);
        tvPreviewUnit.setText(entry.unit);
        tvPreviewSource.setText("● " + MarketSchedule.getSessionLabel(entry));

        ThemePalette palette = ThemePalette.resolve(this, activeWidgetId);
        if (data == null || data.points.isEmpty()) {
            String err = Prefs.getLastFetchError(this, entry.secid);
            boolean hasErr = err != null && !err.isEmpty();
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
            ivPreviewChart.setImageBitmap(ChartRenderer.render(this, null, 480, 260, false, false, false, 0, redUp, ThemePalette.forInAppChart(this), 0,
                    hasErr ? err : "同步走势中..."));
            return;
        }

        String pFmt = "%." + entry.decimals + "f";
        double amt = data.getChangeAmount();
        double pct = data.getChangePercent();
        String sign = amt >= 0 ? "+" : "";
        int trendColor = ChartRenderer.getTrendColor(amt >= 0, redUp);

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

        boolean holdEnabled = Prefs.isHoldingEnabled(this);
        double cost = Prefs.getCostPrice(this, entry.secid);
        double grams = Prefs.getHoldGrams(this, entry.secid);
        if (holdEnabled && cost > 0 && grams > 0) {
            double profit = (data.currentPrice - cost) * grams;
            double profitPct = (data.currentPrice - cost) / cost * 100.0;
            String ps = profit >= 0 ? "+" : "";
            String curr = HoldingLot.currencySymbol(entry);
            tvPreviewHolding.setVisibility(View.VISIBLE);
            tvPreviewHolding.setText(String.format(Locale.US, "定投浮盈 %s%s%.2f (%s%.2f%%) · 均价 " + pFmt,
                    ps, curr, profit, ps, profitPct, cost));
            tvPreviewHolding.setTextColor(ChartRenderer.getTrendColor(profit >= 0, redUp));
        } else {
            tvPreviewHolding.setVisibility(View.GONE);
        }

        boolean isIntraday = (period == 1 && data.intradayPoints.size() >= 2);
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
                view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80L)
                        .setInterpolator(new DecelerateInterpolator()).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(180L)
                        .setInterpolator(new OvershootInterpolator(1.5f)).start();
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
        if (s == null || s.trim().isEmpty()) return 0.0;
        try {
            double v = Double.parseDouble(s.trim());
            return Double.isFinite(v) ? v : 0.0;
        } catch (Exception e) {
            return 0.0;
        }
    }

    private double parseOptionalPositive(String s) {
        if (s == null || s.trim().isEmpty()) return 0.0;
        try {
            double v = Double.parseDouble(s.trim());
            return (Double.isFinite(v) && v >= 0) ? v : -1.0;
        } catch (Exception e) {
            return -1.0;
        }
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
