package com.goldwidget.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class WatchEntry {
    public final String secid;
    public String name;
    public final String marketTag;
    public final String code;
    public final int decimals;
    public final String unit;

    public WatchEntry(String secid, String name, String marketTag, String code, int decimals, String unit) {
        this.secid = secid;
        this.name = name;
        this.marketTag = marketTag;
        this.code = code;
        this.decimals = decimals;
        this.unit = (unit != null && !unit.isEmpty()) ? unit : inferUnit(secid, code);
    }

    public boolean isGold() {
        return "118.AU9999".equals(secid) || "101.GC00Y".equals(secid) || "122.XAU".equals(secid);
    }

    public boolean isCnyGold() {
        return "118.AU9999".equals(secid);
    }

    public boolean isLondonGold() {
        return "122.XAU".equals(secid);
    }

    public boolean isUsdGold() {
        return "101.GC00Y".equals(secid) || "122.XAU".equals(secid);
    }

    /** 叠放露边视觉区分微色点：黄金暖金 / A股指数天蓝 / 港美指数靛紫 / ETF薄荷绿 / 个股珊瑚红 */
    public int getCategoryDotColor() {
        if (isGold()) return 0xFFF59E0B;
        if ("100.UDI".equals(secid) || "FX".equals(marketTag)) return 0xFF22D3EE;
        if (secid != null && secid.startsWith("100.")) return 0xFFA78BFA;
        if ("点".equals(unit)) return 0xFF38BDF8;
        if (decimals == 3 || (code != null && (code.startsWith("51") || code.startsWith("58")
                || code.startsWith("15") || code.startsWith("16")))) {
            return 0xFF10B981;
        }
        return 0xFFFB7185;
    }

    public static String inferUnit(String secid, String code) {
        if ("118.AU9999".equals(secid)) return "元/克";
        if ("101.GC00Y".equals(secid) || "122.XAU".equals(secid)) return "USD/oz";
        if (secid != null && (secid.equals("1.000001") || secid.equals("0.399001")
                || secid.equals("0.399006") || secid.equals("1.000300")
                || secid.startsWith("100."))) {
            return "点";
        }
        return "元";
    }

    /** 内置热门全市场快捷标的（金价 + A股大盘指数 + 全球指数 + 黄金ETF） */
    public static List<WatchEntry> builtInPresets() {
        List<WatchEntry> list = new ArrayList<>();
        list.add(new WatchEntry("118.AU9999", "浙商积存金", "积存金", "CZB", 2, "元/克"));
        list.add(new WatchEntry("122.XAU", "伦敦金价", "LDN", "XAU", 2, "USD/oz"));
        list.add(new WatchEntry("101.GC00Y", "国际金价", "CMX", "XAUUSD", 1, "USD/oz"));
        list.add(new WatchEntry("100.UDI", "美元指数", "FX", "DXY", 2, "点"));
        list.add(new WatchEntry("1.000001", "上证指数", "SH", "000001", 2, "点"));
        list.add(new WatchEntry("0.399001", "深证成指", "SZ", "399001", 2, "点"));
        list.add(new WatchEntry("0.399006", "创业板指", "SZ", "399006", 2, "点"));
        list.add(new WatchEntry("1.000300", "沪深300", "SH", "000300", 2, "点"));
        list.add(new WatchEntry("100.HSI", "恒生指数", "HK", "HSI", 1, "点"));
        list.add(new WatchEntry("100.NDX", "纳斯达克100", "US", "NDX", 1, "点"));
        list.add(new WatchEntry("1.518850", "黄金ETF华夏", "SH", "518850", 3, "元"));
        list.add(new WatchEntry("0.160719", "嘉实黄金LOF", "SZ", "160719", 3, "元"));
        return list;
    }

    public static WatchEntry findPresetBySecid(String secid) {
        if (secid == null) return null;
        for (WatchEntry w : builtInPresets()) {
            if (w.secid.equals(secid)) return w;
        }
        return null;
    }

    /** 智能识别用户输入的代码或关键词（支持金价、大盘指数、SH/SZ前缀、原始secid及6位代码） */
    public static WatchEntry parseUserInput(String rawCode, String customName) {
        if (rawCode == null) return null;
        String raw = rawCode.trim();
        String c = raw.toUpperCase(Locale.US);
        if (c.isEmpty()) return null;

        String label = customName != null ? customName.trim() : "";

        // 常见名称与别名直接识别
        if (c.equals("AU9999") || c.equals("AU99.99") || c.equals("118.AU9999") || c.equals("CZB")
                || raw.contains("积存金") || raw.contains("浙商") || raw.contains("国内金")) {
            return new WatchEntry("118.AU9999", label.isEmpty() ? "浙商积存金" : label, "积存金", "CZB", 2, "元/克");
        }
        if (c.equals("XAU") || c.equals("LLG") || c.equals("LDN") || c.equals("122.XAU")
                || raw.contains("伦敦金") || raw.contains("现货黄金")) {
            return new WatchEntry("122.XAU", label.isEmpty() ? "伦敦金价" : label, "LDN", "XAU", 2, "USD/oz");
        }
        if (c.equals("XAUUSD") || c.equals("GC") || c.equals("GC00Y") || c.equals("101.GC00Y") || raw.contains("国际金")) {
            return new WatchEntry("101.GC00Y", label.isEmpty() ? "国际金价" : label, "CMX", "XAUUSD", 1, "USD/oz");
        }
        if (c.equals("SH000001") || c.equals("1.000001") || raw.contains("上证")) {
            return new WatchEntry("1.000001", label.isEmpty() ? "上证指数" : label, "SH", "000001", 2, "点");
        }
        if (c.equals("SZ399001") || c.equals("0.399001") || c.equals("399001") || raw.contains("深证")) {
            return new WatchEntry("0.399001", label.isEmpty() ? "深证成指" : label, "SZ", "399001", 2, "点");
        }
        if (c.equals("SZ399006") || c.equals("0.399006") || c.equals("399006") || raw.contains("创业板")) {
            return new WatchEntry("0.399006", label.isEmpty() ? "创业板指" : label, "SZ", "399006", 2, "点");
        }
        if (c.equals("SH000300") || c.equals("1.000300") || c.equals("000300") || raw.contains("沪深300")) {
            return new WatchEntry("1.000300", label.isEmpty() ? "沪深300" : label, "SH", "000300", 2, "点");
        }
        if (c.equals("HSI") || c.equals("100.HSI") || raw.contains("恒生")) {
            return new WatchEntry("100.HSI", label.isEmpty() ? "恒生指数" : label, "HK", "HSI", 1, "点");
        }
        if (c.equals("NDX") || c.equals("100.NDX") || raw.contains("纳斯达克") || raw.contains("纳指")) {
            return new WatchEntry("100.NDX", label.isEmpty() ? "纳斯达克100" : label, "US", "NDX", 1, "点");
        }
        if (c.equals("DXY") || c.equals("UDI") || c.equals("100.UDI") || raw.contains("美元指数") || raw.contains("美指")) {
            return new WatchEntry("100.UDI", label.isEmpty() ? "美元指数" : label, "FX", "DXY", 2, "点");
        }

        // 显式 SH/SZ 前缀（如 SH518880 / SZ159934）
        if ((c.startsWith("SH") || c.startsWith("SZ")) && c.length() == 8 && c.substring(2).matches("\\d{6}")) {
            boolean isSh = c.startsWith("SH");
            String digits = c.substring(2);
            String secid = (isSh ? "1." : "0.") + digits;
            int dec = (digits.startsWith("5") || digits.startsWith("1")) ? 3 : 2;
            String unit = (isSh && digits.startsWith("000")) || (!isSh && digits.startsWith("399")) ? "点" : "元";
            return new WatchEntry(secid, label.isEmpty() ? ("品种 " + digits) : label,
                    isSh ? "SH" : "SZ", digits, dec, unit);
        }

        // 原始东方财富 secid（如 1.000001 / 100.SPX）
        if (c.matches("\\d+\\.[A-Z0-9]+")) {
            int dot = c.indexOf('.');
            String mkt = c.substring(0, dot);
            String sym = c.substring(dot + 1);
            String tag = mkt.equals("1") ? "SH" : (mkt.equals("0") ? "SZ" : (mkt.equals("100") ? "IDX" : "MKT"));
            int dec = (sym.startsWith("5") || sym.startsWith("1")) && sym.length() == 6 ? 3 : 2;
            return new WatchEntry(c, label.isEmpty() ? ("品种 " + sym) : label, tag, sym, dec, inferUnit(c, sym));
        }

        // 6位纯数字代码
        if (c.matches("\\d{6}")) {
            boolean isSh = c.startsWith("5") || c.startsWith("6");
            String secid = (isSh ? "1." : "0.") + c;
            String tag = isSh ? "SH" : "SZ";
            int dec = (c.startsWith("5") || c.startsWith("1")) ? 3 : 2;
            return new WatchEntry(secid, label.isEmpty() ? ("品种 " + c) : label, tag, c, dec, "元");
        }
        return null;
    }

    public static List<WatchEntry> defaultList() {
        List<WatchEntry> list = new ArrayList<>();
        list.add(new WatchEntry("118.AU9999", "浙商积存金", "积存金", "CZB", 2, "元/克"));
        list.add(new WatchEntry("122.XAU", "伦敦金价", "LDN", "XAU", 2, "USD/oz"));
        list.add(new WatchEntry("1.000001", "上证指数", "SH", "000001", 2, "点"));
        list.add(new WatchEntry("1.518850", "黄金ETF华夏", "SH", "518850", 3, "元"));
        list.add(new WatchEntry("101.GC00Y", "国际金价", "CMX", "XAUUSD", 1, "USD/oz"));
        return list;
    }

    public static String toJson(List<WatchEntry> list) {
        try {
            JSONArray arr = new JSONArray();
            for (WatchEntry w : list) {
                JSONObject o = new JSONObject();
                o.put("secid", w.secid);
                o.put("name", w.name);
                o.put("tag", w.marketTag);
                o.put("code", w.code);
                o.put("dec", w.decimals);
                o.put("unit", w.unit);
                arr.put(o);
            }
            return arr.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static List<WatchEntry> fromJson(String raw) {
        List<WatchEntry> list = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return defaultList();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String secid = o.getString("secid");
                String code = o.getString("code");
                list.add(new WatchEntry(
                        secid,
                        o.getString("name"),
                        o.getString("tag"),
                        code,
                        o.optInt("dec", 2),
                        o.optString("unit", inferUnit(secid, code))
                ));
            }
        } catch (Exception ignored) {
        }
        return list.isEmpty() ? defaultList() : list;
    }
}
