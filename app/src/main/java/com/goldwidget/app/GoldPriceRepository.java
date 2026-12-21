package com.goldwidget.app;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

public class GoldPriceRepository {
    private static final double GRAMS_PER_OUNCE = 31.1034768;
    private static final String UA = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/128.0 Mobile Safari/537.36";
    private static final ExecutorService LIST_POOL = Executors.newFixedThreadPool(3);

    /** 断网零等待预检：离线时直接秒出本地缓存，避免白等网络超时 */
    public static boolean isNetworkAvailable(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return true;
        }
    }

    /** 统一全市场抓取引擎：断网预检 -> 东方财富主源 -> 腾讯财经国内备源 -> Yahoo 备源 -> 本地缓存 */
    public static GoldData fetchByEntry(Context ctx, WatchEntry entry) {
        if (entry == null) entry = WatchEntry.defaultList().get(0);
        if (!isNetworkAvailable(ctx)) {
            GoldData cached = Prefs.loadCacheBySecid(ctx, entry.secid);
            if (cached == null || cached.points.isEmpty()) {
                Prefs.setLastFetchError(ctx, entry.secid, "当前无网络·请连接后重试");
            }
            return cached;
        }
        String sourceLabel = entry.isCnyGold() ? "上金所 Au99.99"
                : (entry.isUsdGold() ? "COMEX 黄金"
                : ("100.UDI".equals(entry.secid) ? "ICE 美元指数" : (entry.marketTag + " " + entry.code)));

        boolean[] serverResponded = new boolean[]{false};
        GoldData data = fetchFromEastMoney(ctx, entry, sourceLabel, serverResponded);
        if (data == null || data.points.isEmpty()) {
            data = fetchFromTencent(ctx, entry, serverResponded);
        }
        if (data == null || data.points.isEmpty()) {
            data = fetchYahooFallback(entry);
        }
        if (data != null && !data.points.isEmpty()) {
            Prefs.setLastFetchError(ctx, entry.secid, "");
            Prefs.saveCacheBySecid(ctx, entry.secid, data);
            PriceAlertManager.checkAndNotify(ctx, entry, data);
            return data;
        }
        Prefs.setLastFetchError(ctx, entry.secid,
                serverResponded[0] ? "未查到该代码" : "网络超时·点刷新重试");
        return Prefs.loadCacheBySecid(ctx, entry.secid);
    }

    /** 按用户关注标的池并发拉取行情列表（前 3 项），断网秒回缓存并自动补全官方中文名称 */
    public static List<QuoteItem> fetchCustomQuoteList(Context ctx) {
        if (!isNetworkAvailable(ctx)) {
            return Prefs.loadListCache(ctx);
        }
        List<WatchEntry> entries = Prefs.getWatchlist(ctx);
        int limit = Math.min(3, entries.size());
        List<Future<QuoteItem>> futures = new ArrayList<>();
        for (int i = 0; i < limit; i++) {
            final WatchEntry w = entries.get(i);
            futures.add(LIST_POOL.submit(() -> {
                QuoteItem item = fetchEastMoneyQuote(w);
                if (item == null) {
                    GoldData g = fetchFromTencent(ctx, w, null);
                    if (g == null) g = fetchYahooFallback(w);
                    if (g != null) item = fromGoldData(w, g);
                }
                return item;
            }));
        }

        List<QuoteItem> result = new ArrayList<>();
        for (int i = 0; i < limit; i++) {
            QuoteItem item = null;
            try {
                item = futures.get(i).get(8, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
            if (item != null) {
                WatchEntry w = entries.get(i);
                if (w.name.startsWith("品种 ") && !item.name.startsWith("品种 ")) {
                    updateWatchlistName(ctx, w.secid, item.name);
                    w.name = item.name;
                }
                result.add(item);
            }
        }

        if (!result.isEmpty()) {
            Prefs.saveListCache(ctx, result);
            return result;
        }
        return Prefs.loadListCache(ctx);
    }

    private static QuoteItem fromGoldData(WatchEntry w, GoldData g) {
        List<Double> sp = new ArrayList<>();
        List<GoldData.Point> src = !g.intradayPoints.isEmpty() ? g.intradayPoints : g.slice(15);
        for (GoldData.Point p : src) sp.add(p.price);
        return new QuoteItem(w.name, w.marketTag, w.code, g.currentPrice, g.prevClose, w.decimals, sp);
    }

    private static QuoteItem fetchEastMoneyQuote(WatchEntry w) {
        try {
            String url = "https://push2.eastmoney.com/api/qt/stock/trends2/get?secid="
                    + w.secid + "&fields1=f1,f2,f3,f4,f5,f6,f7,f8&fields2=f51,f52,f53,f54,f55,f56,f57,f58";
            String body = httpGet(url, 4000, "https://quote.eastmoney.com/");
            if (body == null) return null;
            JSONObject data = new JSONObject(body).optJSONObject("data");
            if (data == null) return null;
            double preClose = data.optDouble("preClose", 0);
            String remoteName = data.optString("name", "");
            String finalName = (w.name.startsWith("品种 ") && !remoteName.isEmpty()) ? remoteName : w.name;
            JSONArray trends = data.optJSONArray("trends");
            if (trends == null || trends.length() == 0) return null;

            List<Double> spark = new ArrayList<>();
            int step = Math.max(1, trends.length() / 36);
            double lastPrice = preClose;
            for (int i = 0; i < trends.length(); i++) {
                String[] parts = trends.getString(i).split(",");
                if (parts.length < 3) continue;
                double p = parseSafe(parts[2]);
                if (p <= 0) continue;
                lastPrice = p;
                if (i % step == 0 || i == trends.length() - 1) spark.add(p);
            }
            if (preClose <= 0 && !spark.isEmpty()) preClose = spark.get(0);
            return new QuoteItem(finalName, w.marketTag, w.code, lastPrice, preClose, w.decimals, spark);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static GoldData fetchFromEastMoney(Context ctx, WatchEntry entry, String sourceLabel, boolean[] responded) {
        try {
            String urlStr = "https://push2his.eastmoney.com/api/qt/stock/kline/get?secid="
                    + entry.secid
                    + "&fields1=f1,f2,f3,f4,f5,f6&fields2=f51,f52,f53,f54,f55,f56,f57,f58&klt=101&fqt=0&end=20500101&lmt=95";
            String body = httpGet(urlStr, 4500, "https://quote.eastmoney.com/");
            if (body == null) return null;
            if (responded != null) responded[0] = true;
            JSONObject dataObj = new JSONObject(body).optJSONObject("data");
            if (dataObj == null) return null;

            String remoteName = dataObj.optString("name", "");
            if (entry.name.startsWith("品种 ") && !remoteName.isEmpty()) {
                updateWatchlistName(ctx, entry.secid, remoteName);
                entry.name = remoteName;
            }

            JSONArray klines = dataObj.optJSONArray("klines");
            if (klines == null || klines.length() < 2) return null;

            List<GoldData.Point> points = new ArrayList<>();
            double lastHigh = 0, lastLow = 0;
            for (int i = 0; i < klines.length(); i++) {
                String[] parts = klines.getString(i).split(",");
                if (parts.length < 5) continue;
                String date = parts[0];
                double close = parseSafe(parts[2]);
                double high = parseSafe(parts[3]);
                double low = parseSafe(parts[4]);
                if (close <= 0) continue;
                if (high <= 0) high = close;
                if (low <= 0) low = close;
                double pct = 0.0;
                if (!points.isEmpty()) {
                    double prev = points.get(points.size() - 1).price;
                    if (prev > 0) pct = (close - prev) / prev * 100.0;
                }
                points.add(new GoldData.Point(date, close, pct));
                lastHigh = high;
                lastLow = low;
            }
            if (points.size() < 2) return null;
            double current = points.get(points.size() - 1).price;
            double prevClose = points.get(points.size() - 2).price;

            IntradayResult intra = fetchEastMoneyIntraday(entry.secid);
            if (!intra.points.isEmpty()) {
                current = intra.points.get(intra.points.size() - 1).price;
                if (intra.preClose > 0) prevClose = intra.preClose;
                for (GoldData.Point ip : intra.points) {
                    if (ip.price > lastHigh) lastHigh = ip.price;
                    if (lastLow <= 0 || ip.price < lastLow) lastLow = ip.price;
                }
            }

            String marketKey = entry.isUsdGold() ? Prefs.MARKET_USD : Prefs.MARKET_CNY;
            return new GoldData(marketKey, current, prevClose, lastHigh, lastLow,
                    sourceLabel, System.currentTimeMillis(), points, intra.points);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 腾讯财经国内备用源：覆盖 A 股指数、ETF/LOF、个股、恒生及纳指，国内直连稳定 */
    private static GoldData fetchFromTencent(Context ctx, WatchEntry entry, boolean[] responded) {
        String tsym = mapToTencentSymbol(entry.secid);
        if (tsym == null) return null;
        try {
            String kUrl = "https://web.ifzq.gtimg.cn/appstock/app/fqkline/get?param=" + tsym + ",day,,,95,qfq";
            String kBody = httpGet(kUrl, 4500, "https://gu.qq.com/");
            if (kBody == null) return null;
            if (responded != null) responded[0] = true;
            JSONObject root = new JSONObject(kBody).optJSONObject("data");
            if (root == null) return null;
            JSONObject symObj = root.optJSONObject(tsym);
            if (symObj == null) return null;

            JSONArray days = symObj.optJSONArray("qfqday");
            if (days == null || days.length() < 2) days = symObj.optJSONArray("day");
            if (days == null || days.length() < 2) return null;

            List<GoldData.Point> points = new ArrayList<>();
            double lastHigh = 0, lastLow = 0;
            for (int i = 0; i < days.length(); i++) {
                JSONArray row = days.optJSONArray(i);
                if (row == null || row.length() < 5) continue;
                String date = row.optString(0, "");
                double close = parseSafe(row.optString(2, "0"));
                double high = parseSafe(row.optString(3, "0"));
                double low = parseSafe(row.optString(4, "0"));
                if (close <= 0) continue;
                if (high <= 0) high = close;
                if (low <= 0) low = close;
                double pct = 0.0;
                if (!points.isEmpty()) {
                    double prev = points.get(points.size() - 1).price;
                    if (prev > 0) pct = (close - prev) / prev * 100.0;
                }
                points.add(new GoldData.Point(date, close, pct));
                lastHigh = high;
                lastLow = low;
            }
            if (points.size() < 2) return null;

            double current = points.get(points.size() - 1).price;
            double prevClose = points.get(points.size() - 2).price;

            // 拉取腾讯分时与实时 qt 字段
            List<GoldData.Point> intraday = new ArrayList<>();
            try {
                String mUrl = "https://web.ifzq.gtimg.cn/appstock/app/minute/query?code=" + tsym;
                String mBody = httpGet(mUrl, 4000, "https://gu.qq.com/");
                if (mBody != null) {
                    JSONObject mSym = new JSONObject(mBody).optJSONObject("data");
                    if (mSym != null) mSym = mSym.optJSONObject(tsym);
                    if (mSym != null) {
                        JSONObject qt = mSym.optJSONObject("qt");
                        if (qt != null) {
                            JSONArray qArr = qt.optJSONArray(tsym);
                            if (qArr != null && qArr.length() > 34) {
                                String qName = qArr.optString(1, "");
                                if (entry.name.startsWith("品种 ") && !qName.isEmpty()) {
                                    updateWatchlistName(ctx, entry.secid, qName);
                                    entry.name = qName;
                                }
                                double liveP = parseSafe(qArr.optString(3, "0"));
                                double pClose = parseSafe(qArr.optString(4, "0"));
                                double hi = parseSafe(qArr.optString(33, "0"));
                                double lo = parseSafe(qArr.optString(34, "0"));
                                if (liveP > 0) current = liveP;
                                if (pClose > 0) prevClose = pClose;
                                if (hi > 0) lastHigh = hi;
                                if (lo > 0) lastLow = lo;
                            }
                        }
                        JSONObject mData = mSym.optJSONObject("data");
                        JSONArray lines = mData != null ? mData.optJSONArray("data") : null;
                        if (lines != null && lines.length() > 0) {
                            int step = Math.max(1, lines.length() / 60);
                            for (int i = 0; i < lines.length(); i++) {
                                if (i % step != 0 && i != lines.length() - 1) continue;
                                String[] parts = lines.optString(i, "").split("\\s+");
                                if (parts.length < 2) continue;
                                String rawT = parts[0];
                                String t = rawT.length() == 4 ? (rawT.substring(0, 2) + ":" + rawT.substring(2, 4)) : rawT;
                                double p = parseSafe(parts[1]);
                                if (p > 0) {
                                    intraday.add(new GoldData.Point(t, p, 0));
                                    if (p > lastHigh) lastHigh = p;
                                    if (lastLow <= 0 || p < lastLow) lastLow = p;
                                }
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            }

            String marketKey = entry.isUsdGold() ? Prefs.MARKET_USD : Prefs.MARKET_CNY;
            return new GoldData(marketKey, current, prevClose, lastHigh, lastLow,
                    entry.marketTag + " " + entry.code, System.currentTimeMillis(), points, intraday);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String mapToTencentSymbol(String secid) {
        if (secid == null) return null;
        if (secid.startsWith("1.") && secid.length() == 8) return "sh" + secid.substring(2);
        if (secid.startsWith("0.") && secid.length() == 8) return "sz" + secid.substring(2);
        if ("100.HSI".equals(secid)) return "hkHSI";
        if ("100.NDX".equals(secid)) return "us.NDX";
        return null;
    }

    private static double parseSafe(String s) {
        try { return Double.parseDouble(s); } catch (Exception e) { return 0; }
    }

    private static synchronized void updateWatchlistName(Context ctx, String secid, String newName) {
        List<WatchEntry> list = Prefs.getWatchlist(ctx);
        boolean changed = false;
        for (WatchEntry w : list) {
            if (w.secid.equals(secid) && w.name.startsWith("品种 ")) {
                w.name = newName;
                changed = true;
            }
        }
        if (changed) Prefs.saveWatchlist(ctx, list);
    }

    private static class IntradayResult {
        final List<GoldData.Point> points = new ArrayList<>();
        double preClose = 0;
    }

    private static IntradayResult fetchEastMoneyIntraday(String secid) {
        IntradayResult res = new IntradayResult();
        try {
            String url = "https://push2.eastmoney.com/api/qt/stock/trends2/get?secid="
                    + secid + "&fields1=f1,f2,f3,f4,f5,f6,f7,f8&fields2=f51,f52,f53,f54,f55,f56,f57,f58";
            String body = httpGet(url, 3800, "https://quote.eastmoney.com/");
            if (body == null) return res;
            JSONObject data = new JSONObject(body).optJSONObject("data");
            if (data == null) return res;
            res.preClose = data.optDouble("preClose", 0);
            JSONArray trends = data.optJSONArray("trends");
            if (trends == null) return res;
            int step = Math.max(1, trends.length() / 60);
            for (int i = 0; i < trends.length(); i++) {
                if (i % step != 0 && i != trends.length() - 1) continue;
                String[] parts = trends.getString(i).split(",");
                if (parts.length < 3) continue;
                String t = parts[0];
                if (t.length() >= 16) t = t.substring(11, 16);
                double p = parseSafe(parts[2]);
                if (p > 0) res.points.add(new GoldData.Point(t, p, 0));
            }
        } catch (Exception ignored) {
        }
        return res;
    }

    /** Yahoo Finance 备源：覆盖金价及主流大盘指数 */
    private static GoldData fetchYahooFallback(WatchEntry entry) {
        String yahooSym = mapToYahooSymbol(entry.secid);
        if (yahooSym == null) return null;
        try {
            String body = httpGet("https://query1.finance.yahoo.com/v8/finance/chart/"
                    + yahooSym + "?range=4mo&interval=1d", 5500, null);
            if (body == null) return null;

            double fxRate = 1.0;
            String sourceName = entry.name + " (备源)";
            if (entry.isCnyGold()) {
                fxRate = fetchUsdCnyRate() / GRAMS_PER_OUNCE;
                sourceName = "国际金换算 (元/克)";
            } else if (entry.isUsdGold()) {
                sourceName = "COMEX 国际金";
            }

            JSONObject result = new JSONObject(body).getJSONObject("chart").getJSONArray("result").getJSONObject(0);
            JSONObject meta = result.getJSONObject("meta");
            JSONArray timestamps = result.getJSONArray("timestamp");
            JSONArray closes = result.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close");

            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            List<GoldData.Point> points = new ArrayList<>();
            for (int i = 0; i < timestamps.length(); i++) {
                if (closes.isNull(i)) continue;
                double rawClose = closes.optDouble(i, -1);
                if (rawClose <= 0) continue;
                double val = rawClose * fxRate;
                String date = sdf.format(new Date(timestamps.getLong(i) * 1000L));
                double pct = 0.0;
                if (!points.isEmpty()) {
                    double prev = points.get(points.size() - 1).price;
                    if (prev > 0) pct = (val - prev) / prev * 100.0;
                }
                points.add(new GoldData.Point(date, val, pct));
            }
            if (points.size() < 2) return null;

            double regPrice = meta.optDouble("regularMarketPrice", -1);
            double current = (regPrice > 0) ? regPrice * fxRate : points.get(points.size() - 1).price;
            double prevClose = points.get(points.size() - 2).price;
            double rawHi = meta.optDouble("regularMarketDayHigh", -1);
            double rawLo = meta.optDouble("regularMarketDayLow", -1);
            double dayHigh = (rawHi > 0 && !Double.isNaN(rawHi)) ? rawHi * fxRate : current;
            double dayLow = (rawLo > 0 && !Double.isNaN(rawLo)) ? rawLo * fxRate : current;

            String marketKey = entry.isUsdGold() ? Prefs.MARKET_USD : Prefs.MARKET_CNY;
            return new GoldData(marketKey, current, prevClose, dayHigh, dayLow,
                    sourceName, System.currentTimeMillis(), points, fetchYahooIntraday(yahooSym, fxRate));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String mapToYahooSymbol(String secid) {
        if ("118.AU9999".equals(secid) || "101.GC00Y".equals(secid)) return "GC=F";
        if ("1.000001".equals(secid)) return "000001.SS";
        if ("0.399001".equals(secid)) return "399001.SZ";
        if ("0.399006".equals(secid)) return "399006.SZ";
        if ("1.000300".equals(secid)) return "000300.SS";
        if ("100.HSI".equals(secid)) return "%5EHSI";
        if ("100.NDX".equals(secid)) return "%5ENDX";
        if ("100.UDI".equals(secid)) return "DX-Y.NYB";
        return null;
    }

    private static List<GoldData.Point> fetchYahooIntraday(String yahooSym, double fxRate) {
        List<GoldData.Point> list = new ArrayList<>();
        try {
            String body = httpGet("https://query1.finance.yahoo.com/v8/finance/chart/"
                    + yahooSym + "?range=1d&interval=5m", 4500, null);
            if (body == null) return list;
            JSONObject result = new JSONObject(body).getJSONObject("chart").getJSONArray("result").getJSONObject(0);
            JSONArray ts = result.getJSONArray("timestamp");
            JSONArray closes = result.getJSONObject("indicators").getJSONArray("quote").getJSONObject(0).getJSONArray("close");
            SimpleDateFormat tf = new SimpleDateFormat("HH:mm", Locale.US);
            int step = Math.max(1, ts.length() / 65);
            for (int i = 0; i < ts.length(); i += step) {
                if (closes.isNull(i)) continue;
                double p = closes.optDouble(i, -1);
                if (p <= 0) continue;
                list.add(new GoldData.Point(tf.format(new Date(ts.getLong(i) * 1000L)), p * fxRate, 0));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private static double fetchUsdCnyRate() {
        try {
            String body = httpGet("https://query1.finance.yahoo.com/v8/finance/chart/CNY=X?range=5d&interval=1d", 4000, null);
            if (body != null) {
                double rate = new JSONObject(body).getJSONObject("chart").getJSONArray("result")
                        .getJSONObject(0).getJSONObject("meta").optDouble("regularMarketPrice", -1);
                if (rate > 5.0 && rate < 10.0) return rate;
            }
        } catch (Exception ignored) {
        }
        return 7.25;
    }

    private static String httpGet(String urlStr, int timeoutMs, String referer) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Accept", "application/json, text/plain, */*");
            if (referer != null) conn.setRequestProperty("Referer", referer);
            if (conn.getResponseCode() != 200) return null;
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            reader.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
