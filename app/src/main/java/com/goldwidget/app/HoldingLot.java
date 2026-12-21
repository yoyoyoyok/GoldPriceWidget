package com.goldwidget.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class HoldingLot {
    public final String date;
    public final double price;
    public final double grams;

    public HoldingLot(String date, double price, double grams) {
        this.date = date;
        this.price = price;
        this.grams = grams;
    }

    public static String toJson(List<HoldingLot> list) {
        try {
            JSONArray arr = new JSONArray();
            for (HoldingLot l : list) {
                JSONObject o = new JSONObject();
                o.put("d", l.date);
                o.put("p", l.price);
                o.put("g", l.grams);
                arr.put(o);
            }
            return arr.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static List<HoldingLot> fromJson(String raw) {
        List<HoldingLot> list = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                double p = o.optDouble("p", 0);
                double g = o.optDouble("g", 0);
                if (Double.isFinite(p) && Double.isFinite(g) && p > 0 && g > 0) {
                    list.add(new HoldingLot(o.optString("d", ""), p, g));
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static double totalGrams(List<HoldingLot> list) {
        double g = 0;
        for (HoldingLot l : list) if (Double.isFinite(l.grams) && l.grams > 0) g += l.grams;
        return g;
    }

    public static double weightedAvgPrice(List<HoldingLot> list) {
        double totalCost = 0, totalG = 0;
        for (HoldingLot l : list) {
            if (Double.isFinite(l.price) && Double.isFinite(l.grams) && l.price > 0 && l.grams > 0) {
                totalCost += l.price * l.grams;
                totalG += l.grams;
            }
        }
        return totalG > 0.0001 ? (totalCost / totalG) : 0.0;
    }
}
