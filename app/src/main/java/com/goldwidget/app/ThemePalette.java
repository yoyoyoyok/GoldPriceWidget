package com.goldwidget.app;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;

public class ThemePalette {
    public final int bgDrawableRes;
    public final int primaryText;
    public final int secondaryText;
    public final int mutedText;
    public final int accentColor;
    public final int gridColor;
    public final boolean isDark;

    private ThemePalette(int bgDrawableRes, int primaryText, int secondaryText,
                         int mutedText, int accentColor, int gridColor, boolean isDark) {
        this.bgDrawableRes = bgDrawableRes;
        this.primaryText = primaryText;
        this.secondaryText = secondaryText;
        this.mutedText = mutedText;
        this.accentColor = accentColor;
        this.gridColor = gridColor;
        this.isDark = isDark;
    }

    public static ThemePalette forInAppChart(Context ctx) {
        boolean sysDark = (ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        return new ThemePalette(0,
                ctx.getColor(R.color.text_primary),
                ctx.getColor(R.color.text_secondary),
                ctx.getColor(R.color.text_muted),
                ctx.getColor(R.color.accent_fresh),
                ctx.getColor(R.color.divider),
                sysDark);
    }

    public static ThemePalette resolve(Context ctx, int widgetId) {
        int mode = Prefs.getThemeMode(ctx, widgetId);
        int op = Prefs.getBgOpacity(ctx, widgetId);
        boolean sysDark = (ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;

        if (mode == Prefs.THEME_DARK) {
            int bgRes = op <= 50 ? R.drawable.widget_bg_dark_35
                    : (op <= 85 ? R.drawable.widget_bg_dark_80 : R.drawable.widget_bg_dark_100);
            return new ThemePalette(bgRes,
                    Color.parseColor("#F4F6F9"), Color.parseColor("#A3ADB8"),
                    Color.parseColor("#707985"), Color.parseColor("#2DD4BF"),
                    Color.parseColor("#2A2E35"), true);
        } else if (mode == Prefs.THEME_LIGHT) {
            int bgRes = op <= 50 ? R.drawable.widget_bg_light_35
                    : (op <= 85 ? R.drawable.widget_bg_light_80 : R.drawable.widget_bg_light_100);
            return new ThemePalette(bgRes,
                    Color.parseColor("#181A1F"), Color.parseColor("#5E6775"),
                    Color.parseColor("#8F98A6"), Color.parseColor("#0EA5A4"),
                    Color.parseColor("#E3EAEF"), false);
        } else {
            int bgRes = op <= 50 ? R.drawable.widget_bg_monet_35
                    : (op <= 85 ? R.drawable.widget_bg_monet_80 : R.drawable.widget_bg_monet_100);
            if (sysDark) {
                return new ThemePalette(bgRes,
                        ctx.getColor(android.R.color.system_neutral1_50),
                        ctx.getColor(android.R.color.system_neutral2_200),
                        ctx.getColor(android.R.color.system_neutral2_400),
                        ctx.getColor(android.R.color.system_accent1_200),
                        ctx.getColor(android.R.color.system_neutral2_700), true);
            } else {
                return new ThemePalette(bgRes,
                        ctx.getColor(android.R.color.system_neutral1_900),
                        ctx.getColor(android.R.color.system_neutral2_600),
                        ctx.getColor(android.R.color.system_neutral2_500),
                        ctx.getColor(android.R.color.system_accent1_600),
                        ctx.getColor(android.R.color.system_neutral2_200), false);
            }
        }
    }
}
