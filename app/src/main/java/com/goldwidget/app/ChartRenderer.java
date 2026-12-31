package com.goldwidget.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;

import java.util.List;
import java.util.Locale;

public class ChartRenderer {

    public static int getTrendColor(boolean isUp, boolean redUp) {
        int red = Color.parseColor("#E54D42");
        int green = Color.parseColor("#49BE5B");
        return isUp ? (redUp ? red : green) : (redUp ? green : red);
    }

    public static Bitmap renderMiniSpark(List<Double> values, double prevClose,
                                         int widthPx, int heightPx,
                                         boolean isUp, boolean redUp) {
        int w = Math.max(80, widthPx);
        int h = Math.max(40, heightPx);
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        if (values == null || values.size() < 2) return bmp;
        java.util.List<Double> clean = new java.util.ArrayList<>(values.size());
        for (Double v : values) {
            if (v != null && Double.isFinite(v)) clean.add(v);
        }
        if (clean.size() < 2) return bmp;

        int color = getTrendColor(isUp, redUp);
        double safePrev = (Double.isFinite(prevClose) && prevClose > 0) ? prevClose : 0.0;
        double min = safePrev > 0 ? safePrev : Double.MAX_VALUE;
        double max = safePrev > 0 ? safePrev : -Double.MAX_VALUE;
        for (double v : clean) {
            if (v < min) min = v;
            if (v > max) max = v;
        }
        if (min > max) return bmp;
        double range = max - min;
        double ref = Math.max(0.001, Math.abs(clean.get(clean.size() - 1)));
        double minRange = Math.max(0.0005, ref * 0.002);
        if (range < minRange) {
            max += minRange * 0.5;
            min -= minRange * 0.5;
            range = max - min;
        }

        float padY = h * 0.14f;
        float padX = w * 0.05f;
        float cw = w - padX * 2f;
        float ch = h - padY * 2f;

        if (safePrev > 0) {
            float refY = (float) (padY + ch * (1.0 - (safePrev - min) / range));
            Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
            dash.setColor(color);
            dash.setAlpha(155);
            dash.setStrokeWidth(2f);
            dash.setStyle(Paint.Style.STROKE);
            dash.setPathEffect(new DashPathEffect(new float[]{6f, 5f}, 0));
            canvas.drawLine(padX, refY, w - padX, refY, dash);
        }

        Path linePath = new Path();
        Path fillPath = new Path();
        int n = clean.size();
        for (int i = 0; i < n; i++) {
            float x = padX + cw * i / (n - 1);
            float y = (float) (padY + ch * (1.0 - (clean.get(i) - min) / range));
            if (i == 0) {
                linePath.moveTo(x, y);
                fillPath.moveTo(x, h - padY);
                fillPath.lineTo(x, y);
            } else {
                linePath.lineTo(x, y);
                fillPath.lineTo(x, y);
            }
        }
        fillPath.lineTo(padX + cw, h - padY);
        fillPath.close();

        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setShader(new LinearGradient(0, padY, 0, h - padY,
                Color.argb(68, Color.red(color), Color.green(color), Color.blue(color)),
                Color.argb(0, Color.red(color), Color.green(color), Color.blue(color)),
                Shader.TileMode.CLAMP));
        canvas.drawPath(fillPath, fill);

        Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setColor(color);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(3.2f);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(linePath, stroke);

        return bmp;
    }

    /**
     * 完整走势图渲染：
     * - 分时模式（isIntraday=true）：以昨收（prevClose）为涨跌锚点并绘制「昨收 xxx」基准虚线；
     * - 日线模式（isIntraday=false）：绘制「成本 xxx」（若开启持仓）或「均 xxx」参考虚线；
     * - 自适应小数精度与最小纵轴跨度，兼容低价 ETF/LOF（如 1.611）和高位大盘指数（如 21500）。
     */
    public static Bitmap render(Context ctx, List<GoldData.Point> points,
                                int widthPx, int heightPx,
                                boolean showAxes, boolean showExtremes,
                                boolean isIntraday, double prevClose,
                                boolean redUp, ThemePalette palette,
                                double costLinePrice) {
        return render(ctx, points, widthPx, heightPx, showAxes, showExtremes,
                isIntraday, prevClose, redUp, palette, costLinePrice, "正在同步走势...");
    }

    public static Bitmap render(Context ctx, List<GoldData.Point> points,
                                int widthPx, int heightPx,
                                boolean showAxes, boolean showExtremes,
                                boolean isIntraday, double prevClose,
                                boolean redUp, ThemePalette palette,
                                double costLinePrice, String emptyHint) {
        int w = Math.max(120, widthPx);
        int h = Math.max(70, heightPx);
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        List<GoldData.Point> clean = new java.util.ArrayList<>();
        if (points != null) {
            for (GoldData.Point pt : points) {
                if (pt != null && Double.isFinite(pt.price)) clean.add(pt);
            }
        }
        if (clean.size() < 2) {
            Paint emptyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            emptyPaint.setColor(palette.mutedText);
            emptyPaint.setTextSize(Math.max(18f, h * 0.14f));
            emptyPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(emptyHint != null && !emptyHint.isEmpty() ? emptyHint : "正在同步走势...", w / 2f, h / 2f, emptyPaint);
            return bmp;
        }
        points = clean;

        double first = points.get(0).price;
        double last = points.get(points.size() - 1).price;
        boolean isUp = (isIntraday && prevClose > 0) ? (last >= prevClose) : (last >= first);
        int lineColor = getTrendColor(isUp, redUp);

        double min = Double.MAX_VALUE;
        double max = -Double.MAX_VALUE;
        double sum = 0;
        int maxIdx = 0, minIdx = 0;
        for (int i = 0; i < points.size(); i++) {
            double p = points.get(i).price;
            sum += p;
            if (p < min) { min = p; minIdx = i; }
            if (p > max) { max = p; maxIdx = i; }
        }
        double avgPrice = sum / points.size();

        double primaryRefPrice;
        String primaryRefPrefix;
        int primaryRefColor;
        if (isIntraday && prevClose > 0) {
            primaryRefPrice = prevClose;
            primaryRefPrefix = "昨收 ";
            primaryRefColor = lineColor;
        } else if (costLinePrice > 0) {
            primaryRefPrice = costLinePrice;
            primaryRefPrefix = "成本 ";
            primaryRefColor = Color.parseColor("#F59E0B");
        } else {
            primaryRefPrice = avgPrice;
            primaryRefPrefix = "均 ";
            primaryRefColor = palette.mutedText;
        }

        double plotMin = Math.min(min, primaryRefPrice > 0 ? Math.min(min, primaryRefPrice) : min);
        double plotMax = Math.max(max, primaryRefPrice > 0 ? Math.max(max, primaryRefPrice) : max);
        double range = plotMax - plotMin;
        double minRange = Math.max(0.0005, Math.abs(last) * 0.002);
        if (range < minRange) {
            plotMax += minRange * 0.5;
            plotMin -= minRange * 0.5;
            range = plotMax - plotMin;
        } else {
            plotMax += range * 0.08;
            plotMin -= range * 0.08;
            range = plotMax - plotMin;
        }

        float padLeft = showAxes ? w * 0.14f : w * 0.03f;
        float padRight = w * 0.04f;
        float padTop = showExtremes ? h * 0.16f : h * 0.10f;
        float padBottom = showAxes ? h * 0.18f : (showExtremes ? h * 0.15f : h * 0.08f);
        float chartW = w - padLeft - padRight;
        float chartH = h - padTop - padBottom;

        if (showAxes) {
            Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            gridPaint.setColor(palette.gridColor);
            gridPaint.setStrokeWidth(1.5f);
            gridPaint.setStyle(Paint.Style.STROKE);
            gridPaint.setPathEffect(new DashPathEffect(new float[]{8f, 6f}, 0));

            Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            labelPaint.setColor(palette.mutedText);
            labelPaint.setTextSize(Math.max(18f, h * 0.072f));
            labelPaint.setTextAlign(Paint.Align.RIGHT);

            int rows = 3;
            for (int r = 0; r <= rows; r++) {
                float y = padTop + chartH * r / rows;
                canvas.drawLine(padLeft, y, w - padRight, y, gridPaint);
                double v = plotMax - range * r / rows;
                canvas.drawText(fmtSmart(v), padLeft - 8f, y + labelPaint.getTextSize() * 0.35f, labelPaint);
            }

            Paint datePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            datePaint.setColor(palette.mutedText);
            datePaint.setTextSize(Math.max(18f, h * 0.072f));
            float dateY = h - padBottom * 0.22f;

            datePaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(shortLabel(points.get(0).date), padLeft, dateY, datePaint);
            datePaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(shortLabel(points.get(points.size() / 2).date), padLeft + chartW / 2f, dateY, datePaint);
            datePaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(shortLabel(points.get(points.size() - 1).date), w - padRight, dateY, datePaint);
        }

        boolean hasRefLine = (showExtremes || isIntraday) && primaryRefPrice >= plotMin && primaryRefPrice <= plotMax;
        float refY = hasRefLine ? (float) (padTop + chartH * (1.0 - (primaryRefPrice - plotMin) / range)) : -1f;
        if (hasRefLine) {
            Paint refPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            refPaint.setColor(primaryRefColor);
            refPaint.setAlpha(isIntraday ? 195 : 190);
            refPaint.setStrokeWidth(2f);
            refPaint.setStyle(Paint.Style.STROKE);
            refPaint.setPathEffect(new DashPathEffect(new float[]{10f, 6f}, 0));
            canvas.drawLine(padLeft, refY, w - padRight, refY, refPaint);
        }

        Path linePath = new Path();
        Path fillPath = new Path();
        int n = points.size();
        float[] xs = new float[n];
        float[] ys = new float[n];
        for (int i = 0; i < n; i++) {
            float x = padLeft + chartW * i / (n - 1);
            float y = (float) (padTop + chartH * (1.0 - (points.get(i).price - plotMin) / range));
            xs[i] = x;
            ys[i] = y;
            if (i == 0) {
                linePath.moveTo(x, y);
                fillPath.moveTo(x, padTop + chartH);
                fillPath.lineTo(x, y);
            } else {
                linePath.lineTo(x, y);
                fillPath.lineTo(x, y);
            }
        }
        fillPath.lineTo(xs[n - 1], padTop + chartH);
        fillPath.close();

        Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setShader(new LinearGradient(0, padTop, 0, padTop + chartH,
                Color.argb(palette.isDark ? 88 : 62, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor)),
                Color.argb(0, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor)),
                Shader.TileMode.CLAMP));
        canvas.drawPath(fillPath, fillPaint);

        Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        linePaint.setColor(lineColor);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(showAxes ? Math.max(4f, w * 0.0055f) : Math.max(3.5f, w * 0.009f));
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        canvas.drawPath(linePath, linePaint);

        float endX = xs[n - 1], endY = ys[n - 1];
        Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        haloPaint.setColor(Color.argb(72, Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor)));
        float dotR = showAxes ? 7.5f : 5.5f;
        canvas.drawCircle(endX, endY, dotR * 1.9f, haloPaint);
        Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        dotPaint.setColor(lineColor);
        canvas.drawCircle(endX, endY, dotR, dotPaint);

        if (showExtremes) {
            Paint extPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            extPaint.setColor(palette.primaryText);
            extPaint.setTextSize(Math.max(17f, h * 0.072f));
            extPaint.setFakeBoldText(true);

            Paint dotExt = new Paint(Paint.ANTI_ALIAS_FLAG);
            dotExt.setColor(palette.accentColor);
            canvas.drawCircle(xs[maxIdx], ys[maxIdx], 4.5f, dotExt);
            canvas.drawCircle(xs[minIdx], ys[minIdx], 4.5f, dotExt);

            drawClampedLabel(canvas, extPaint, "高 " + fmtSmart(max), xs[maxIdx], ys[maxIdx] - 8f, padLeft, w - padRight);
            drawClampedLabel(canvas, extPaint, "低 " + fmtSmart(min), xs[minIdx], ys[minIdx] + extPaint.getTextSize() + 5f, padLeft, w - padRight);
        }

        if (hasRefLine && showExtremes) {
            Paint refTxt = new Paint(Paint.ANTI_ALIAS_FLAG);
            refTxt.setColor(primaryRefColor);
            refTxt.setTextSize(Math.max(16f, h * 0.068f));
            refTxt.setFakeBoldText(true);
            String refLabel = primaryRefPrefix + fmtSmart(primaryRefPrice);
            float tw = refTxt.measureText(refLabel);
            float th = refTxt.getTextSize();

            // 自动避让终点圆点：若右端折线靠近参考线，则将标签放到左端，并加半透明胶囊底衬
            boolean placeLeft = Math.abs(endY - refY) < th * 2.2f;
            float pillPadX = 7f;
            float pillPadY = 3f;
            float boxLeft = placeLeft ? (padLeft + 2f) : (w - padRight - tw - pillPadX * 2f - 2f);
            float textY = refY > padTop + th + 10f ? (refY - 6f) : (refY + th + 6f);
            float boxTop = textY - th + 1f - pillPadY;
            float boxRight = boxLeft + tw + pillPadX * 2f;
            float boxBottom = textY + 3f + pillPadY;

            Paint pillBg = new Paint(Paint.ANTI_ALIAS_FLAG);
            pillBg.setColor(palette.isDark ? Color.argb(205, 20, 23, 28) : Color.argb(215, 255, 255, 255));
            canvas.drawRoundRect(boxLeft, boxTop, boxRight, boxBottom, 8f, 8f, pillBg);

            refTxt.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(refLabel, boxLeft + pillPadX, textY, refTxt);
        }

        return bmp;
    }

    private static void drawClampedLabel(Canvas canvas, Paint paint, String text, float x, float y, float minX, float maxX) {
        float tw = paint.measureText(text);
        float drawX = Math.max(minX, Math.min(maxX - tw, x - tw / 2f));
        paint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText(text, drawX, y, paint);
    }

    private static String fmtSmart(double v) {
        double abs = Math.abs(v);
        if (abs >= 1000) return String.format(Locale.US, "%.0f", v);
        if (abs >= 100) return String.format(Locale.US, "%.1f", v);
        if (abs >= 10) return String.format(Locale.US, "%.2f", v);
        return String.format(Locale.US, "%.3f", v);
    }

    private static String shortLabel(String raw) {
        if (raw == null) return "";
        if (raw.length() >= 10 && raw.charAt(4) == '-') return raw.substring(5);
        return raw;
    }
}
