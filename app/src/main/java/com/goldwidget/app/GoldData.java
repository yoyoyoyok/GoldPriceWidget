package com.goldwidget.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class GoldData {
    public static class Point {
        public final String date;
        public final double price;
        public final double changePct;

        public Point(String date, double price, double changePct) {
            this.date = date;
            this.price = price;
            this.changePct = changePct;
        }
    }

    public final String market;
    public final double currentPrice;
    public final double prevClose;
    public final double dayHigh;
    public final double dayLow;
    public final String sourceName;
    public final long updatedAtMs;
    public final List<Point> points;
    public final List<Point> intradayPoints;

    public GoldData(String market, double currentPrice, double prevClose,
                    double dayHigh, double dayLow, String sourceName,
                    long updatedAtMs, List<Point> points, List<Point> intradayPoints) {
        this.market = market;
        this.currentPrice = currentPrice;
        this.prevClose = prevClose;
        this.dayHigh = dayHigh;
        this.dayLow = dayLow;
        this.sourceName = sourceName;
        this.updatedAtMs = updatedAtMs;
        this.points = points != null ? points : new ArrayList<>();
        this.intradayPoints = intradayPoints != null ? intradayPoints : new ArrayList<>();
    }

    public double getChangeAmount() {
        return (Double.isFinite(currentPrice) && Double.isFinite(prevClose)) ? (currentPrice - prevClose) : 0.0;
    }
    public double getChangePercent() {
        return (!Double.isFinite(currentPrice) || !Double.isFinite(prevClose) || prevClose <= 0.0001)
                ? 0.0 : (currentPrice - prevClose) / prevClose * 100.0;
    }

    public String dataFingerprint() {
        int n = points.size();
        int m = intradayPoints.size();
        double lastP = n > 0 ? points.get(n - 1).price : 0;
        double lastI = m > 0 ? intradayPoints.get(m - 1).price : 0;
        return market + "|" + Math.round(currentPrice * 1000) + "|" + Math.round(prevClose * 1000)
                + "|" + n + "|" + m + "|" + Math.round(lastP * 100) + "|" + Math.round(lastI * 100);
    }

    public List<Point> slice(int periodDays) {
        if (periodDays == 1) {
            if (intradayPoints.size() >= 2) return intradayPoints;
            return slice(7);
        }
        if (points.isEmpty()) return new ArrayList<>();
        int count = Math.min(periodDays, points.size());
        return points.subList(points.size() - count, points.size());
    }

    private static double safeNum(double v) {
        return Double.isFinite(v) ? v : 0.0;
    }

    public String toJson() {
        try {
            JSONObject obj = new JSONObject();
            obj.put("market", market != null ? market : "");
            obj.put("currentPrice", safeNum(currentPrice));
            obj.put("prevClose", safeNum(prevClose));
            obj.put("dayHigh", safeNum(dayHigh));
            obj.put("dayLow", safeNum(dayLow));
            obj.put("sourceName", sourceName != null ? sourceName : "");
            obj.put("updatedAtMs", updatedAtMs);
            obj.put("points", encodePoints(points));
            obj.put("intradayPoints", encodePoints(intradayPoints));
            return obj.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static JSONArray encodePoints(List<Point> list) throws Exception {
        JSONArray arr = new JSONArray();
        for (Point p : list) {
            if (p == null || !Double.isFinite(p.price)) continue;
            JSONObject po = new JSONObject();
            po.put("d", p.date != null ? p.date : "");
            po.put("p", p.price);
            po.put("c", safeNum(p.changePct));
            arr.put(po);
        }
        return arr;
    }

    private static List<Point> decodePoints(JSONArray arr) {
        List<Point> pts = new ArrayList<>();
        if (arr == null) return pts;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject po = arr.optJSONObject(i);
            if (po == null) continue;
            pts.add(new Point(po.optString("d", ""), po.optDouble("p", 0), po.optDouble("c", 0)));
        }
        return pts;
    }

    public static GoldData fromJson(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            JSONObject obj = new JSONObject(json);
            return new GoldData(
                    obj.getString("market"),
                    obj.getDouble("currentPrice"),
                    obj.getDouble("prevClose"),
                    obj.getDouble("dayHigh"),
                    obj.getDouble("dayLow"),
                    obj.optString("sourceName", "本地缓存"),
                    obj.optLong("updatedAtMs", System.currentTimeMillis()),
                    decodePoints(obj.optJSONArray("points")),
                    decodePoints(obj.optJSONArray("intradayPoints"))
            );
        } catch (Exception e) {
            return null;
        }
    }
}
