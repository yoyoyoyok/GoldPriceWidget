package com.goldwidget.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class QuoteItem {
    public final String name;
    public final String marketTag;
    public final String code;
    public final double price;
    public final double prevClose;
    public final int decimals;
    public final List<Double> spark;

    public QuoteItem(String name, String marketTag, String code,
                     double price, double prevClose, int decimals, List<Double> spark) {
        this.name = name;
        this.marketTag = marketTag;
        this.code = code;
        this.price = price;
        this.prevClose = prevClose;
        this.decimals = decimals;
        this.spark = spark != null ? spark : new ArrayList<>();
    }

    public double getChangePct() {
        return (!Double.isFinite(price) || !Double.isFinite(prevClose) || prevClose <= 0.0001)
                ? 0.0 : (price - prevClose) / prevClose * 100.0;
    }

    public JSONObject toJson() throws Exception {
        JSONObject o = new JSONObject();
        o.put("name", name != null ? name : "--");
        o.put("tag", marketTag != null ? marketTag : "");
        o.put("code", code != null ? code : "");
        o.put("price", Double.isFinite(price) ? price : 0.0);
        o.put("prev", Double.isFinite(prevClose) ? prevClose : 0.0);
        o.put("dec", decimals);
        JSONArray a = new JSONArray();
        for (Double d : spark) {
            if (d != null && Double.isFinite(d)) a.put(d);
        }
        o.put("spark", a);
        return o;
    }

    public static QuoteItem fromJson(JSONObject o) {
        List<Double> sp = new ArrayList<>();
        JSONArray a = o.optJSONArray("spark");
        if (a != null) {
            for (int i = 0; i < a.length(); i++) sp.add(a.optDouble(i, 0));
        }
        return new QuoteItem(
                o.optString("name", "--"),
                o.optString("tag", ""),
                o.optString("code", ""),
                o.optDouble("price", 0),
                o.optDouble("prev", 0),
                o.optInt("dec", 2),
                sp
        );
    }

    public static String listToJson(List<QuoteItem> items) {
        try {
            JSONArray arr = new JSONArray();
            for (QuoteItem it : items) arr.put(it.toJson());
            return arr.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static List<QuoteItem> listFromJson(String raw) {
        List<QuoteItem> list = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) list.add(fromJson(arr.getJSONObject(i)));
        } catch (Exception ignored) {
        }
        return list;
    }
}
