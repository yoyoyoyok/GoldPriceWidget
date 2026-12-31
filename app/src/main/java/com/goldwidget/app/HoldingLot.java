package com.goldwidget.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class HoldingLot {
    public static final String DEFAULT_SECID = "118.AU9999";

    public final String secid;
    public final String date;
    public final double price;
    public final double grams;

    public HoldingLot(String date, double price, double grams) {
        this(DEFAULT_SECID, date, price, grams);
    }

    public HoldingLot(String secid, String date, double price, double grams) {
        this.secid = (secid == null || secid.trim().isEmpty()) ? DEFAULT_SECID : secid.trim();
        this.date = date != null ? date : "";
        this.price = price;
        this.grams = grams;
    }

    public static String toJson(List<HoldingLot> list) {
        try {
            JSONArray arr = new JSONArray();
            for (HoldingLot l : list) {
                JSONObject o = new JSONObject();
                o.put("s", l.secid);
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
                String s = o.optString("s", DEFAULT_SECID);
                if (Double.isFinite(p) && Double.isFinite(g) && p > 0 && g > 0) {
                    list.add(new HoldingLot(s, o.optString("d", ""), p, g));
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static List<HoldingLot> forSecid(List<HoldingLot> list, String secid) {
        List<HoldingLot> out = new ArrayList<>();
        String target = (secid == null || secid.isEmpty()) ? DEFAULT_SECID : secid;
        for (HoldingLot l : list) {
            if (target.equals(l.secid)) out.add(l);
        }
        return out;
    }

    public static Set<String> uniqueSecids(List<HoldingLot> list) {
        Set<String> set = new LinkedHashSet<>();
        for (HoldingLot l : list) set.add(l.secid);
        return set;
    }

    public static double totalGrams(List<HoldingLot> list) {
        double g = 0;
        for (HoldingLot l : list) if (Double.isFinite(l.grams) && l.grams > 0) g += l.grams;
        return g;
    }

    public static double totalGrams(List<HoldingLot> list, String secid) {
        return totalGrams(forSecid(list, secid));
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

    public static double weightedAvgPrice(List<HoldingLot> list, String secid) {
        return weightedAvgPrice(forSecid(list, secid));
    }

    public static String qtyUnitLabel(WatchEntry entry) {
        if (entry == null) return "份";
        if (entry.isCnyGold()) return "克";
        if (entry.isUsdGold()) return "盎司";
        return "份";
    }

    public static String currencySymbol(WatchEntry entry) {
        if (entry == null) return "¥";
        String u = entry.unit != null ? entry.unit : "";
        if ("点".equals(u)) return "";
        if (entry.isUsdGold() || u.contains("美元") || u.contains("USD")
                || entry.secid.startsWith("105.") || entry.secid.startsWith("106.") || entry.secid.startsWith("107.")) {
            return "$";
        }
        if (u.contains("港元") || u.contains("HKD") || entry.secid.startsWith("116.")) {
            return "HK$";
        }
        return "¥";
    }

    public static boolean isCnyDenominated(WatchEntry entry) {
        return "¥".equals(currencySymbol(entry));
    }
}
