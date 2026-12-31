package com.goldwidget.app;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Android-Framework modern Bottom Sheet (HyperOS / iOS inspired),
 * replacing all retro AlertDialog popups with zero third-party dependencies.
 */
public final class BentoBottomSheet {

    public static final class GridItem {
        public final int iconRes;
        public final int badgeTintColor;
        public final int iconTintColor;
        public final String title;
        public final String subtitle;
        public final Runnable onClick;

        public GridItem(int iconRes, int badgeTintColor, int iconTintColor,
                        String title, String subtitle, Runnable onClick) {
            this.iconRes = iconRes;
            this.badgeTintColor = badgeTintColor;
            this.iconTintColor = iconTintColor;
            this.title = title;
            this.subtitle = subtitle;
            this.onClick = onClick;
        }
    }

    public static final class ActionItem {
        public final int iconRes;
        public final int badgeBgColor;
        public final int iconTintColor;
        public final String title;
        public final String subtitle;
        public final boolean selected;
        public final boolean enabled;
        public final Runnable onClick;

        public ActionItem(int iconRes, int badgeBgColor, int iconTintColor,
                          String title, String subtitle, boolean selected, boolean enabled, Runnable onClick) {
            this.iconRes = iconRes;
            this.badgeBgColor = badgeBgColor;
            this.iconTintColor = iconTintColor;
            this.title = title;
            this.subtitle = subtitle;
            this.selected = selected;
            this.enabled = enabled;
            this.onClick = onClick;
        }
    }

    public static final class InputField {
        public final String label;
        public final String hint;
        public final String initialValue;
        public final int inputType;

        public InputField(String label, String hint, String initialValue, int inputType) {
            this.label = label;
            this.hint = hint;
            this.initialValue = initialValue;
            this.inputType = inputType;
        }
    }

    public interface OnInputSubmit {
        /** Return true to dismiss the sheet, false to keep it open (e.g. validation failed). */
        boolean onSubmit(List<String> values);
    }

    private BentoBottomSheet() {}

    public static Dialog showGridSheet(Context ctx, String title, String subtitle, List<GridItem> items) {
        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);

        final Dialog[] holder = new Dialog[1];
        for (int i = 0; i < items.size(); i += 2) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rlp.topMargin = dp(ctx, 10);
            row.setLayoutParams(rlp);

            row.addView(buildGridTile(ctx, items.get(i), holder, true));
            if (i + 1 < items.size()) {
                row.addView(buildGridTile(ctx, items.get(i + 1), holder, false));
            } else {
                View spacer = new View(ctx);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, 1, 1f);
                slp.setMarginStart(dp(ctx, 10));
                row.addView(spacer, slp);
            }
            content.addView(row);
        }

        holder[0] = showSheetInternal(ctx, title, subtitle, content, false);
        return holder[0];
    }

    private static View buildGridTile(Context ctx, GridItem item, Dialog[] holder, boolean isLeft) {
        LinearLayout tile = new LinearLayout(ctx);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setBackgroundResource(R.drawable.ripple_card_bg);
        tile.setPadding(dp(ctx, 14), dp(ctx, 14), dp(ctx, 14), dp(ctx, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (!isLeft) lp.setMarginStart(dp(ctx, 10));
        tile.setLayoutParams(lp);

        FrameLayout badge = new FrameLayout(ctx);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(dp(ctx, 14));
        bg.setColor(item.badgeTintColor);
        badge.setBackground(bg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(ctx, 42), dp(ctx, 42));
        badge.setLayoutParams(blp);

        ImageView iv = new ImageView(ctx);
        iv.setImageResource(item.iconRes);
        iv.setImageTintList(ColorStateList.valueOf(item.iconTintColor));
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22), Gravity.CENTER);
        badge.addView(iv, ilp);
        tile.addView(badge);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(item.title);
        tvTitle.setTextColor(ctx.getColor(R.color.text_primary));
        tvTitle.setTextSize(14.5f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(ctx, 10);
        tile.addView(tvTitle, tlp);

        if (item.subtitle != null && !item.subtitle.isEmpty()) {
            TextView tvSub = new TextView(ctx);
            tvSub.setText(item.subtitle);
            tvSub.setTextColor(ctx.getColor(R.color.text_muted));
            tvSub.setTextSize(11.5f);
            tvSub.setMaxLines(1);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(ctx, 2);
            tile.addView(tvSub, slp);
        }

        final boolean[] acted = {false};
        tile.setOnClickListener(v -> {
            if (acted[0]) return;
            acted[0] = true;
            if (holder[0] != null) holder[0].dismiss();
            if (item.onClick != null) item.onClick.run();
        });
        return tile;
    }

    public static Dialog showActionSheet(Context ctx, String title, String subtitle,
                                         List<ActionItem> items, ActionItem destructiveItem) {
        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);

        final Dialog[] holder = new Dialog[1];

        LinearLayout groupCard = new LinearLayout(ctx);
        groupCard.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable gbg = new GradientDrawable();
        gbg.setShape(GradientDrawable.RECTANGLE);
        gbg.setCornerRadius(dp(ctx, 20));
        gbg.setColor(ctx.getColor(R.color.surface_inset));
        gbg.setStroke(dp(ctx, 1), ctx.getColor(R.color.card_border));
        groupCard.setBackground(gbg);
        groupCard.setPadding(dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6));

        for (int i = 0; i < items.size(); i++) {
            ActionItem item = items.get(i);
            if (i > 0) {
                View div = new View(ctx);
                div.setBackgroundColor(ctx.getColor(R.color.divider));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 1) / 2));
                dlp.setMarginStart(dp(ctx, 54));
                dlp.setMarginEnd(dp(ctx, 14));
                groupCard.addView(div, dlp);
            }

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.ripple_row_bg);
            row.setPadding(dp(ctx, 10), dp(ctx, 11), dp(ctx, 12), dp(ctx, 11));
            row.setAlpha(item.enabled ? 1f : 0.42f);

            if (item.iconRes != 0) {
                FrameLayout badge = new FrameLayout(ctx);
                GradientDrawable bbg = new GradientDrawable();
                bbg.setShape(GradientDrawable.RECTANGLE);
                bbg.setCornerRadius(dp(ctx, 11));
                bbg.setColor(item.badgeBgColor != 0 ? item.badgeBgColor : ctx.getColor(R.color.surface_subtle));
                badge.setBackground(bbg);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36));
                badge.setLayoutParams(blp);

                ImageView iv = new ImageView(ctx);
                iv.setImageResource(item.iconRes);
                iv.setImageTintList(ColorStateList.valueOf(
                        item.iconTintColor != 0 ? item.iconTintColor : ctx.getColor(R.color.text_primary)));
                badge.addView(iv, new FrameLayout.LayoutParams(dp(ctx, 19), dp(ctx, 19), Gravity.CENTER));
                row.addView(badge);
            }

            LinearLayout textCol = new LinearLayout(ctx);
            textCol.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tlp.setMarginStart(item.iconRes != 0 ? dp(ctx, 12) : dp(ctx, 4));
            textCol.setLayoutParams(tlp);

            TextView tvTitle = new TextView(ctx);
            tvTitle.setText(item.title);
            tvTitle.setTextColor(ctx.getColor(item.selected ? R.color.accent_fresh : R.color.text_primary));
            tvTitle.setTextSize(14.5f);
            tvTitle.setTypeface(null, item.selected ? Typeface.BOLD : Typeface.NORMAL);
            textCol.addView(tvTitle);

            if (item.subtitle != null && !item.subtitle.isEmpty()) {
                TextView tvSub = new TextView(ctx);
                tvSub.setText(item.subtitle);
                tvSub.setTextColor(ctx.getColor(R.color.text_muted));
                tvSub.setTextSize(11.5f);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                slp.topMargin = dp(ctx, 2);
                textCol.addView(tvSub, slp);
            }
            row.addView(textCol);

            if (item.selected) {
                ImageView check = new ImageView(ctx);
                check.setImageResource(R.drawable.ic_check);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20));
                clp.setMarginStart(dp(ctx, 8));
                row.addView(check, clp);
            }

            if (item.enabled) {
                final boolean[] acted = {false};
                row.setOnClickListener(v -> {
                    if (acted[0]) return;
                    acted[0] = true;
                    if (holder[0] != null) holder[0].dismiss();
                    if (item.onClick != null) item.onClick.run();
                });
            }
            groupCard.addView(row);
        }
        content.addView(groupCard);

        if (destructiveItem != null) {
            LinearLayout delBtn = new LinearLayout(ctx);
            delBtn.setOrientation(LinearLayout.HORIZONTAL);
            delBtn.setGravity(Gravity.CENTER);
            delBtn.setBackgroundResource(R.drawable.btn_danger_soft_bg);
            delBtn.setPadding(dp(ctx, 16), dp(ctx, 13), dp(ctx, 16), dp(ctx, 13));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.topMargin = dp(ctx, 12);
            delBtn.setLayoutParams(dlp);

            if (destructiveItem.iconRes != 0) {
                ImageView iv = new ImageView(ctx);
                iv.setImageResource(destructiveItem.iconRes);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18));
                ilp.setMarginEnd(dp(ctx, 6));
                delBtn.addView(iv, ilp);
            }

            TextView tvDel = new TextView(ctx);
            tvDel.setText(destructiveItem.title);
            tvDel.setTextColor(ctx.getColor(R.color.danger_text));
            tvDel.setTextSize(14.5f);
            tvDel.setTypeface(null, Typeface.BOLD);
            delBtn.addView(tvDel);

            final boolean[] delActed = {false};
            delBtn.setOnClickListener(v -> {
                if (delActed[0]) return;
                delActed[0] = true;
                if (holder[0] != null) holder[0].dismiss();
                if (destructiveItem.onClick != null) destructiveItem.onClick.run();
            });
            content.addView(delBtn);
        }

        holder[0] = showSheetInternal(ctx, title, subtitle, content, false);
        return holder[0];
    }

    public static Dialog showInputSheet(Context ctx, String title, String subtitle,
                                        List<InputField> fields, String primaryBtnLabel,
                                        OnInputSubmit onSubmit) {
        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);

        final List<EditText> edits = new ArrayList<>();
        final Dialog[] holder = new Dialog[1];

        final boolean[] submitted = {false};
        Runnable doSubmit = () -> {
            if (submitted[0]) return;
            List<String> vals = new ArrayList<>();
            for (EditText et : edits) vals.add(et.getText().toString().trim());
            if (onSubmit == null || onSubmit.onSubmit(vals)) {
                submitted[0] = true;
                if (holder[0] != null) holder[0].dismiss();
            }
        };

        for (int i = 0; i < fields.size(); i++) {
            InputField f = fields.get(i);
            if (f.label != null && !f.label.isEmpty()) {
                TextView lbl = new TextView(ctx);
                lbl.setText(f.label);
                lbl.setTextColor(ctx.getColor(R.color.text_secondary));
                lbl.setTextSize(12.5f);
                lbl.setTypeface(null, Typeface.BOLD);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) llp.topMargin = dp(ctx, 12);
                llp.bottomMargin = dp(ctx, 6);
                content.addView(lbl, llp);
            }

            EditText et = new EditText(ctx);
            et.setBackgroundResource(R.drawable.input_bg);
            et.setHint(f.hint);
            if (f.initialValue != null) {
                et.setText(f.initialValue);
                et.setSelection(f.initialValue.length());
            }
            et.setTextColor(ctx.getColor(R.color.text_primary));
            et.setHintTextColor(ctx.getColor(R.color.text_muted));
            et.setTextSize(14.5f);
            et.setSingleLine(true);
            et.setInputType(f.inputType != 0 ? f.inputType : InputType.TYPE_CLASS_TEXT);
            et.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
            et.setImeOptions(i == fields.size() - 1 ? EditorInfo.IME_ACTION_DONE : EditorInfo.IME_ACTION_NEXT);
            if (i == fields.size() - 1) {
                et.setOnEditorActionListener((v, actionId, event) -> {
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        doSubmit.run();
                        return true;
                    }
                    return false;
                });
            }
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 48));
            content.addView(et, elp);
            edits.add(et);
        }

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brlp.topMargin = dp(ctx, 18);
        btnRow.setLayoutParams(brlp);

        Button cancelBtn = new Button(ctx);
        cancelBtn.setText("取消");
        cancelBtn.setTextSize(14f);
        cancelBtn.setStateListAnimator(null);
        cancelBtn.setTextColor(ctx.getColor(R.color.text_secondary));
        cancelBtn.setBackgroundResource(R.drawable.chip_pill_bg);
        cancelBtn.setOnClickListener(v -> {
            if (holder[0] != null) holder[0].dismiss();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, dp(ctx, 46), 1f);
        btnRow.addView(cancelBtn, clp);

        Button okBtn = new Button(ctx);
        okBtn.setText(primaryBtnLabel != null ? primaryBtnLabel : "保存");
        okBtn.setTextSize(14.5f);
        okBtn.setTypeface(null, Typeface.BOLD);
        okBtn.setStateListAnimator(null);
        okBtn.setTextColor(Color.WHITE);
        okBtn.setBackgroundResource(R.drawable.btn_brand_grad_bg);
        okBtn.setOnClickListener(v -> doSubmit.run());
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, dp(ctx, 46), 1.6f);
        olp.setMarginStart(dp(ctx, 10));
        btnRow.addView(okBtn, olp);

        content.addView(btnRow);

        holder[0] = showSheetInternal(ctx, title, subtitle, content, true);
        if (!edits.isEmpty()) {
            EditText first = edits.get(0);
            first.postDelayed(() -> {
                first.requestFocus();
                InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(first, InputMethodManager.SHOW_IMPLICIT);
            }, 140L);
        }
        return holder[0];
    }

    public static Dialog showCustomSheet(Context ctx, String title, String subtitle, View customContent) {
        return showSheetInternal(ctx, title, subtitle, customContent, false);
    }

    private static Dialog showSheetInternal(Context ctx, String title, String subtitle,
                                            View body, boolean hasInput) {
        Dialog dialog = new Dialog(ctx, R.style.Theme_GoldPriceWidget_BottomSheet);
        dialog.setCanceledOnTouchOutside(true);

        FrameLayout outer = new FrameLayout(ctx);
        outer.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        outer.setOnClickListener(v -> dialog.dismiss());

        LinearLayout sheet = new LinearLayout(ctx);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackgroundResource(R.drawable.sheet_bg);
        sheet.setClickable(true);
        final int padH = dp(ctx, 20);
        final int padT = dp(ctx, 10);
        final int padB = dp(ctx, 22);
        sheet.setPadding(padH, padT, padH, padB);

        // Top drag handle
        View handle = new View(ctx);
        handle.setBackgroundResource(R.drawable.sheet_handle_bg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(ctx, 14);
        sheet.addView(handle, hlp);

        if (title != null && !title.isEmpty()) {
            TextView tvTitle = new TextView(ctx);
            tvTitle.setText(title);
            tvTitle.setTextColor(ctx.getColor(R.color.text_primary));
            tvTitle.setTextSize(17.5f);
            tvTitle.setTypeface(null, Typeface.BOLD);
            sheet.addView(tvTitle);
        }

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView tvSub = new TextView(ctx);
            tvSub.setText(subtitle);
            tvSub.setTextColor(ctx.getColor(R.color.text_secondary));
            tvSub.setTextSize(12.5f);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(ctx, 3);
            sheet.addView(tvSub, slp);
        }

        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroll.addView(body, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        svlp.topMargin = dp(ctx, 14);
        sheet.addView(scroll, svlp);

        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        outer.addView(sheet, sheetLp);

        outer.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Insets bottomIme = insets.getInsets(WindowInsets.Type.navigationBars() | WindowInsets.Type.ime());
            outer.setPadding(bars.left, bars.top + dp(ctx, 24), bars.right, 0);
            sheet.setPadding(padH, padT, padH, padB + bottomIme.bottom);
            return insets;
        });

        dialog.setOnDismissListener(d -> {
            View focused = dialog.getCurrentFocus();
            if (focused != null) {
                InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(focused.getWindowToken(), 0);
                focused.clearFocus();
            }
        });

        dialog.setContentView(outer);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setGravity(Gravity.BOTTOM);
            w.setDecorFitsSystemWindows(false);
            if (hasInput) {
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
            }
        }

        sheet.setTranslationY(dp(ctx, 180));
        sheet.setAlpha(0.5f);
        dialog.show();
        outer.requestApplyInsets();
        sheet.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(240L)
                .setInterpolator(new DecelerateInterpolator(1.6f))
                .start();
        return dialog;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
