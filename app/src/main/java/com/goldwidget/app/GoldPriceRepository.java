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
import java.util.TimeZone;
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
        String sourceLabel = entry.isCnyGold() ? "上金所 Au99.99 (备源)"
                : (entry.isLondonGold() ? "伦敦金现 (XAU)"
                : (entry.isUsdGold() ? "COMEX 黄金"
                : ("100.UDI".equals(entry.secid) ? "ICE 美元指数" : (entry.marketTag + " " + entry.code))));

        boolean[] serverResponded = new boolean[]{false};
        JicunQuote jcQuote = entry.isCnyGold() ? fetchZheshangJicunGold(serverResponded) : null;

        GoldData data = null;
        if (entry.isCnyGold()) {
            // 国内金走势优先走新浪财经沪金日K+5分钟分时（国内直连稳定，避免东财断连导致退化为两点直线）
            data = fetchSinaGoldBase(serverResponded);
        } else if (entry.isLondonGold()) {
            // 伦敦金现（XAU）：新浪全球黄金实时报价 + 完整日K + 1分钟分时（国内直连稳定）
            data = fetchSinaGlobalGold(ctx, entry, "XAU", "伦敦金现 (XAU)", serverResponded);
        } else if (entry.isUsdGold()) {
            // COMEX 国际金（GC）：优先走新浪全球期货直连通道，避开东财 503 断连
            data = fetchSinaGlobalGold(ctx, entry, "GC", "COMEX 黄金", serverResponded);
        } else if ("100.UDI".equals(entry.secid)) {
            // 美元指数（DXY）：新浪外汇直连 DINIW 实时 + 日K（避开东财 503 与 Yahoo 不可达）
            data = fetchSinaDxy(ctx, entry, serverResponded);
        }
        if ((data == null || data.points.isEmpty()) && mapToTencentSymbol(entry.secid) != null) {
            // A股指数/ETF/LOF/恒生/纳指优先走腾讯财经直连（0.3s 级响应，避开东财 503 限流）
            data = fetchFromTencent(ctx, entry, serverResponded);
        }
        if (data == null || data.points.isEmpty()) {
            data = fetchFromEastMoney(ctx, entry, sourceLabel, serverResponded);
        }
        if (data == null || data.points.isEmpty()) {
            data = fetchYahooFallback(entry);
        }
        if (jcQuote != null) {
            data = mergeZheshangJicunGold(ctx, entry, jcQuote, data);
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
                JicunQuote jc = w.isCnyGold() ? fetchZheshangJicunGold(null) : null;
                QuoteItem item = null;
                if (w.isCnyGold()) {
                    List<GoldData.Point> sinaIntra = fetchSinaGoldIntraday();
                    if (sinaIntra.size() >= 2) {
                        List<Double> sp = new ArrayList<>(sinaIntra.size());
                        double lastS = sinaIntra.get(sinaIntra.size() - 1).price;
                        double shift = (jc != null && Math.abs(jc.price - lastS) < 30.0) ? (jc.price - lastS) : 0.0;
                        for (GoldData.Point p : sinaIntra) sp.add(p.price + shift);
                        double curP = jc != null ? jc.price : lastS;
                        double prevP = (jc != null && jc.prevClose > 0) ? jc.prevClose : sp.get(0);
                        return new QuoteItem(w.name, w.marketTag, w.code, curP, prevP, w.decimals, sp);
                    }
                } else if (w.isLondonGold()) {
                    QuoteItem ldn = fetchSinaGlobalGoldQuote(w, "XAU");
                    if (ldn != null) return ldn;
                } else if (w.isUsdGold()) {
                    QuoteItem gc = fetchSinaGlobalGoldQuote(w, "GC");
                    if (gc != null) return gc;
                } else if ("100.UDI".equals(w.secid)) {
                    QuoteItem dxy = fetchSinaDxyQuote(ctx, w);
                    if (dxy != null) return dxy;
                }
                if (jc == null && mapToTencentSymbol(w.secid) != null) {
                    GoldData tg = fetchFromTencent(ctx, w, null);
                    if (tg != null) item = fromGoldData(w, tg);
                }
                if (item == null) {
                    item = fetchEastMoneyQuote(w);
                }
                if (item == null && jc == null) {
                    GoldData g = fetchYahooFallback(w);
                    if (g != null) item = fromGoldData(w, g);
                }
                if (jc != null) {
                    List<Double> sp = new ArrayList<>();
                    if (item != null && !item.spark.isEmpty()) {
                        sp.addAll(item.spark);
                    } else {
                        GoldData cached = Prefs.loadCacheBySecid(ctx, w.secid);
                        if (cached != null && cached.intradayPoints.size() >= 2) {
                            for (GoldData.Point p : cached.intradayPoints) sp.add(p.price);
                        } else if (jc.prevClose > 0) {
                            sp.add(jc.prevClose);
                        }
                    }
                    sp.add(jc.price);
                    double prev = jc.prevClose > 0 ? jc.prevClose : (item != null ? item.prevClose : jc.price);
                    item = new QuoteItem(w.name, w.marketTag, w.code, jc.price, prev, w.decimals, sp);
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
        try {
            double v = Double.parseDouble(s);
            return Double.isFinite(v) ? v : 0;
        } catch (Exception e) {
            return 0;
        }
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

    private static class JicunQuote {
        final double price;
        final double prevClose;
        final long timeMs;
        JicunQuote(double price, double prevClose, long timeMs) {
            this.price = price;
            this.prevClose = prevClose;
            this.timeMs = timeMs;
        }
    }

    /** 新浪财经沪金主力（AU0）5分钟分时：仅取最近一个交易日（20:00 切日）用于平滑分时图 */
    private static List<GoldData.Point> fetchSinaGoldIntraday() {
        List<GoldData.Point> out = new ArrayList<>();
        try {
            String url = "https://stock2.finance.sina.com.cn/futures/api/jsonp.php/cb/InnerFuturesNewService.getFewMinLine?symbol=AU0&type=5";
            String body = httpGet(url, 4500, "https://finance.sina.com.cn/");
            if (body == null) return out;
            int l = body.indexOf('[');
            int r = body.lastIndexOf(']');
            if (l < 0 || r <= l) return out;
            JSONArray arr = new JSONArray(body.substring(l, r + 1));
            int len = arr.length();
            if (len < 2) return out;

            // 从末尾回溯，保留最近 1 个完整交易日（夜盘+日盘约 114 根 5 分钟 K 线，遇跨日截断）
            int start = Math.max(0, len - 130);
            List<GoldData.Point> raw = new ArrayList<>();
            int prevKey = -1;
            int cutIdx = start;
            for (int i = len - 1; i >= start; i--) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String d = o.optString("d", "");
                if (d.length() < 16) continue;
                String hm = d.substring(11, 16);
                int k = intradaySortKey(hm);
                if (prevKey >= 0 && k > prevKey) {
                    // 跨入上一个交易日，在此截断
                    cutIdx = i + 1;
                    break;
                }
                prevKey = k;
                cutIdx = i;
            }
            for (int i = cutIdx; i < len; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String d = o.optString("d", "");
                if (d.length() < 16) continue;
                double c = parseSafe(o.optString("c", "0"));
                if (c > 0) raw.add(new GoldData.Point(d.substring(11, 16), c, 0.0));
            }
            int step = Math.max(1, raw.size() / 65);
            for (int i = 0; i < raw.size(); i++) {
                if (i % step == 0 || i == raw.size() - 1) out.add(raw.get(i));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 新浪财经沪金主力（AU0）日K + 5分钟分时：为积存金提供稳定的 7D/30D/90D 日线与日内走势基底 */
    private static GoldData fetchSinaGoldBase(boolean[] responded) {
        try {
            String url = "https://stock2.finance.sina.com.cn/futures/api/jsonp.php/cb/InnerFuturesNewService.getDailyKLine?symbol=AU0";
            String body = httpGet(url, 6500, "https://finance.sina.com.cn/");
            if (body == null) return null;
            if (responded != null) responded[0] = true;
            int l = body.indexOf('[');
            int r = body.lastIndexOf(']');
            if (l < 0 || r <= l) return null;
            JSONArray arr = new JSONArray(body.substring(l, r + 1));
            int len = arr.length();
            if (len < 2) return null;

            int start = Math.max(0, len - 95);
            List<GoldData.Point> points = new ArrayList<>();
            double lastHigh = 0, lastLow = 0;
            for (int i = start; i < len; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String date = o.optString("d", "");
                double close = parseSafe(o.optString("c", "0"));
                double high = parseSafe(o.optString("h", "0"));
                double low = parseSafe(o.optString("l", "0"));
                if (close <= 0 || date.isEmpty()) continue;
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

            List<GoldData.Point> intra = fetchSinaGoldIntraday();
            double current = !intra.isEmpty() ? intra.get(intra.size() - 1).price : points.get(points.size() - 1).price;
            double prevClose = points.get(points.size() - 2).price;
            for (GoldData.Point ip : intra) {
                if (ip.price > lastHigh) lastHigh = ip.price;
                if (lastLow <= 0 || ip.price < lastLow) lastLow = ip.price;
            }
            return new GoldData(Prefs.MARKET_CNY, current, prevClose, lastHigh, lastLow,
                    "国内金 (沪金备源)", System.currentTimeMillis(), points, intra);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static class LondonSpotQuote {
        final double price;
        final double prevClose;
        final double high;
        final double low;
        final String dateStr;
        final String hmStr;
        LondonSpotQuote(double price, double prevClose, double high, double low, String dateStr, String hmStr) {
            this.price = price;
            this.prevClose = prevClose;
            this.high = high;
            this.low = low;
            this.dateStr = dateStr;
            this.hmStr = hmStr;
        }
    }

    /** 新浪财经全球黄金实时报价（支持 hf_XAU 伦敦金现 / hf_GC COMEX 黄金） */
    private static LondonSpotQuote fetchSinaGlobalRealtime(String sinaSym, boolean[] responded) {
        try {
            String body = httpGet("https://hq.sinajs.cn/list=hf_" + sinaSym, 4000, "https://finance.sina.com.cn/");
            if (body == null) return null;
            int q1 = body.indexOf('"');
            int q2 = body.lastIndexOf('"');
            if (q1 < 0 || q2 <= q1 + 1) return null;
            if (responded != null) responded[0] = true;
            String[] f = body.substring(q1 + 1, q2).split(",");
            if (f.length < 8) return null;
            double price = parseSafe(f[0]);
            if (price <= 0) return null;
            double prev = parseSafe(f[1]);
            if (prev <= 0) prev = parseSafe(f[7]);
            double hi = parseSafe(f[4]);
            double lo = parseSafe(f[5]);
            String rawT = f[6].trim();
            String hm = rawT.length() >= 5 ? rawT.substring(0, 5) : "";
            String dateStr = f.length > 12 ? f[12].trim() : "";
            return new LondonSpotQuote(price, prev, hi > 0 ? hi : price, lo > 0 ? lo : price, dateStr, hm);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 新浪财经全球黄金 1分钟分时（降采样至 ~65 点，支持 XAU / GC） */
    private static IntradayResult fetchSinaGlobalIntraday(String sinaSym) {
        IntradayResult res = new IntradayResult();
        try {
            String url = "https://stock2.finance.sina.com.cn/futures/api/jsonp.php/cb/GlobalFuturesService.getGlobalFuturesMinLine?symbol=" + sinaSym;
            String body = httpGet(url, 4500, "https://finance.sina.com.cn/");
            if (body == null) return res;
            int l = body.indexOf('{');
            int r = body.lastIndexOf('}');
            if (l < 0 || r <= l) return res;
            JSONObject obj = new JSONObject(body.substring(l, r + 1));
            JSONArray arr = obj.optJSONArray("minLine_1d");
            if (arr == null || arr.length() == 0) return res;
            int step = Math.max(1, arr.length() / 65);
            for (int i = 0; i < arr.length(); i++) {
                JSONArray row = arr.optJSONArray(i);
                if (row == null) continue;
                boolean isHeaderRow = row.length() >= 6
                        && row.optString(0, "").length() == 10
                        && row.optString(0, "").charAt(4) == '-';
                if (isHeaderRow && res.preClose <= 0) {
                    res.preClose = parseSafe(row.optString(1, "0"));
                }
                if (i % step != 0 && i != arr.length() - 1) continue;
                String t = isHeaderRow ? row.optString(4, "") : row.optString(0, "");
                double p = isHeaderRow ? parseSafe(row.optString(5, "0")) : parseSafe(row.optString(1, "0"));
                if (p > 0 && !t.isEmpty()) {
                    res.points.add(new GoldData.Point(t, p, 0.0));
                }
            }
        } catch (Exception ignored) {
        }
        return res;
    }

    /** 全球黄金完整数据：新浪实时价 + 近95日K线 + 完整分时（覆盖伦敦金 XAU 与 COMEX GC） */
    private static GoldData fetchSinaGlobalGold(Context ctx, WatchEntry entry, String sinaSym, String sourceLabel, boolean[] responded) {
        LondonSpotQuote rt = fetchSinaGlobalRealtime(sinaSym, responded);
        List<GoldData.Point> points = new ArrayList<>();
        double lastHigh = 0, lastLow = 0;
        try {
            String url = "https://stock2.finance.sina.com.cn/futures/api/jsonp.php/cb/GlobalFuturesService.getGlobalFuturesDailyKLine?symbol=" + sinaSym;
            String body = httpGet(url, 6500, "https://finance.sina.com.cn/");
            if (body != null) {
                if (responded != null) responded[0] = true;
                int l = body.indexOf('[');
                int r = body.lastIndexOf(']');
                if (l >= 0 && r > l) {
                    JSONArray arr = new JSONArray(body.substring(l, r + 1));
                    int start = Math.max(0, arr.length() - 95);
                    for (int i = start; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o == null) continue;
                        String date = o.optString("date", "");
                        double close = parseSafe(o.optString("close", "0"));
                        double high = parseSafe(o.optString("high", "0"));
                        double low = parseSafe(o.optString("low", "0"));
                        if (close <= 0 || date.isEmpty()) continue;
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
                }
            }
        } catch (Exception ignored) {
        }

        // 单次日K大文件请求若偶发超时或断流，优先复用本地已缓存的历史日K，避免 7D/30D/90D 退化为两点直线
        if (points.size() < 2 && ctx != null && entry != null) {
            GoldData cached = Prefs.loadCacheBySecid(ctx, entry.secid);
            if (cached != null && cached.points != null && cached.points.size() >= 2) {
                points.clear();
                points.addAll(cached.points);
            }
        }
        IntradayResult intra = fetchSinaGlobalIntraday(sinaSym);
        if (rt == null && points.size() < 2) return null;

        double current = rt != null ? rt.price
                : (!intra.points.isEmpty() ? intra.points.get(intra.points.size() - 1).price
                : points.get(points.size() - 1).price);
        double prevClose = (rt != null && rt.prevClose > 0) ? rt.prevClose
                : (intra.preClose > 0 ? intra.preClose
                : (points.size() >= 2 ? points.get(points.size() - 2).price : current));

        if (rt != null) {
            // 仅使用实时报价自身的今日高低价，避免混入尚未滚动的昨日 K 线极值
            lastHigh = rt.high;
            lastLow = rt.low;
            double todayPct = prevClose > 0 ? (current - prevClose) / prevClose * 100.0 : 0.0;
            if (points.isEmpty()) {
                points.add(new GoldData.Point("昨收", prevClose, 0.0));
                points.add(new GoldData.Point(rt.dateStr.isEmpty() ? "今日" : rt.dateStr, current, todayPct));
            } else if (!rt.dateStr.isEmpty()) {
                GoldData.Point lastPt = points.get(points.size() - 1);
                if (rt.dateStr.compareTo(lastPt.date) <= 0) {
                    points.set(points.size() - 1, new GoldData.Point(lastPt.date, current, todayPct));
                } else {
                    points.add(new GoldData.Point(rt.dateStr, current, todayPct));
                }
            }
            if (!rt.hmStr.isEmpty()) {
                if (!intra.points.isEmpty() && rt.hmStr.equals(intra.points.get(intra.points.size() - 1).date)) {
                    intra.points.set(intra.points.size() - 1, new GoldData.Point(rt.hmStr, current, 0.0));
                } else {
                    intra.points.add(new GoldData.Point(rt.hmStr, current, 0.0));
                }
            }
        }
        for (GoldData.Point ip : intra.points) {
            if (ip.price > lastHigh) lastHigh = ip.price;
            if (lastLow <= 0 || ip.price < lastLow) lastLow = ip.price;
        }
        if (lastHigh <= 0) lastHigh = current;
        if (lastLow <= 0) lastLow = current;

        return new GoldData(Prefs.MARKET_USD, current, prevClose, lastHigh, lastLow,
                sourceLabel, System.currentTimeMillis(), points, intra.points);
    }

    /** 全球黄金列表小组件快速行情（支持 XAU / GC） */
    private static QuoteItem fetchSinaGlobalGoldQuote(WatchEntry w, String sinaSym) {
        LondonSpotQuote rt = fetchSinaGlobalRealtime(sinaSym, null);
        IntradayResult intra = fetchSinaGlobalIntraday(sinaSym);
        if (rt == null && intra.points.isEmpty()) return null;
        List<Double> sp = new ArrayList<>();
        for (GoldData.Point p : intra.points) sp.add(p.price);
        double cur = rt != null ? rt.price : sp.get(sp.size() - 1);
        double prev = (rt != null && rt.prevClose > 0) ? rt.prevClose
                : (intra.preClose > 0 ? intra.preClose : (sp.isEmpty() ? cur : sp.get(0)));
        if (sp.isEmpty() && prev > 0) sp.add(prev);
        sp.add(cur);
        return new QuoteItem(w.name, w.marketTag, w.code, cur, prev, w.decimals, sp);
    }

    /** 新浪外汇美元指数（DINIW）实时报价 + 近95日K线，国内直连稳定 */
    private static GoldData fetchSinaDxy(Context ctx, WatchEntry entry, boolean[] responded) {
        LondonSpotQuote rt = fetchSinaDxyRealtime(responded);
        List<GoldData.Point> points = new ArrayList<>();
        double lastHigh = 0, lastLow = 0;
        try {
            String url = "https://vip.stock.finance.sina.com.cn/forex/api/jsonp.php/cb/NewForexService.getDayKLine?symbol=DINIW";
            String body = httpGet(url, 6500, "https://finance.sina.com.cn/");
            if (body != null) {
                if (responded != null) responded[0] = true;
                int q1 = body.indexOf('"');
                int q2 = body.lastIndexOf('"');
                if (q1 >= 0 && q2 > q1 + 1) {
                    String[] rows = body.substring(q1 + 1, q2).split("\\|");
                    int start = Math.max(0, rows.length - 95);
                    for (int i = start; i < rows.length; i++) {
                        String[] cols = rows[i].split(",");
                        if (cols.length < 5) continue;
                        String date = cols[0].trim();
                        double low = parseSafe(cols[2]);
                        double high = parseSafe(cols[3]);
                        double close = parseSafe(cols[4]);
                        if (close <= 0 || date.isEmpty()) continue;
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
                }
            }
        } catch (Exception ignored) {
        }

        GoldData cached = (ctx != null && entry != null) ? Prefs.loadCacheBySecid(ctx, entry.secid) : null;
        if (points.size() < 2 && cached != null && cached.points != null && cached.points.size() >= 2) {
            points.clear();
            points.addAll(cached.points);
        }
        if (rt == null && points.size() < 2) return null;

        double current = rt != null ? rt.price : points.get(points.size() - 1).price;
        double prevClose = (rt != null && rt.prevClose > 0) ? rt.prevClose
                : (points.size() >= 2 ? points.get(points.size() - 2).price : current);

        List<GoldData.Point> intraday = new ArrayList<>();
        if (rt != null) {
            lastHigh = rt.high;
            lastLow = rt.low;
            double todayPct = prevClose > 0 ? (current - prevClose) / prevClose * 100.0 : 0.0;
            if (points.isEmpty()) {
                points.add(new GoldData.Point("昨收", prevClose, 0.0));
                points.add(new GoldData.Point(rt.dateStr.isEmpty() ? "今日" : rt.dateStr, current, todayPct));
            } else if (!rt.dateStr.isEmpty()) {
                GoldData.Point lastPt = points.get(points.size() - 1);
                if (rt.dateStr.compareTo(lastPt.date) <= 0) {
                    points.set(points.size() - 1, new GoldData.Point(lastPt.date, current, todayPct));
                } else {
                    points.add(new GoldData.Point(rt.dateStr, current, todayPct));
                }
            }
            // 延续同日缓存分时轨迹，避免单点直线
            TimeZone bj = TimeZone.getTimeZone("Asia/Shanghai");
            String todayKey = tradingDayKey(System.currentTimeMillis(), bj);
            if (cached != null && cached.updatedAtMs > 0
                    && todayKey.equals(tradingDayKey(cached.updatedAtMs, bj))
                    && cached.intradayPoints != null) {
                for (GoldData.Point cp : cached.intradayPoints) {
                    if (cp != null && Double.isFinite(cp.price) && cp.price > 0) intraday.add(cp);
                }
            }
            if (!rt.hmStr.isEmpty()) {
                if (!intraday.isEmpty() && rt.hmStr.equals(intraday.get(intraday.size() - 1).date)) {
                    intraday.set(intraday.size() - 1, new GoldData.Point(rt.hmStr, current, 0.0));
                } else {
                    intraday.add(new GoldData.Point(rt.hmStr, current, 0.0));
                }
            }
            if (intraday.size() == 1 && prevClose > 0) {
                intraday.add(0, new GoldData.Point("昨收", prevClose, 0.0));
            }
            while (intraday.size() > 96) intraday.remove(0);
        }
        if (lastHigh <= 0) lastHigh = current;
        if (lastLow <= 0) lastLow = current;

        return new GoldData(Prefs.MARKET_CNY, current, prevClose, lastHigh, lastLow,
                "ICE 美元指数", System.currentTimeMillis(), points, intraday);
    }

    private static LondonSpotQuote fetchSinaDxyRealtime(boolean[] responded) {
        try {
            String body = httpGet("https://hq.sinajs.cn/list=DINIW", 4000, "https://finance.sina.com.cn/");
            if (body == null) return null;
            int q1 = body.indexOf('"');
            int q2 = body.lastIndexOf('"');
            if (q1 < 0 || q2 <= q1 + 1) return null;
            if (responded != null) responded[0] = true;
            String[] f = body.substring(q1 + 1, q2).split(",");
            if (f.length < 8) return null;
            double price = parseSafe(f[1]);
            if (price <= 0) return null;
            double prev = parseSafe(f[3]);
            double hi = parseSafe(f[6]);
            double lo = parseSafe(f[7]);
            String rawT = f[0].trim();
            String hm = rawT.length() >= 5 ? rawT.substring(0, 5) : "";
            String dateStr = f.length > 10 ? f[10].trim() : "";
            return new LondonSpotQuote(price, prev > 0 ? prev : price, hi > 0 ? hi : price, lo > 0 ? lo : price, dateStr, hm);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static QuoteItem fetchSinaDxyQuote(Context ctx, WatchEntry w) {
        LondonSpotQuote rt = fetchSinaDxyRealtime(null);
        if (rt == null) return null;
        List<Double> sp = new ArrayList<>();
        GoldData cached = ctx != null ? Prefs.loadCacheBySecid(ctx, w.secid) : null;
        if (cached != null && cached.intradayPoints.size() >= 2) {
            for (GoldData.Point p : cached.intradayPoints) sp.add(p.price);
        } else if (cached != null && cached.points.size() >= 2) {
            for (GoldData.Point p : cached.slice(15)) sp.add(p.price);
        } else if (rt.prevClose > 0) {
            sp.add(rt.prevClose);
        }
        sp.add(rt.price);
        return new QuoteItem(w.name, w.marketTag, w.code, rt.price, rt.prevClose, w.decimals, sp);
    }

    /** 浙商银行积存金实时报价（周一 09:00 至周六 02:30 连续报价，元/克） */
    private static JicunQuote fetchZheshangJicunGold(boolean[] responded) {
        try {
            String url = "https://api.jdjygold.com/gw2/generic/jrm/h5/m/stdLatestPrice?productSku=1961543816";
            String body = httpGet(url, 4000, "https://m.jdjygold.com/");
            if (body == null) return null;
            if (responded != null) responded[0] = true;
            JSONObject root = new JSONObject(body);
            JSONObject rd = root.optJSONObject("resultData");
            if (rd == null) return null;
            JSONObject datas = rd.optJSONObject("datas");
            if (datas == null) return null;
            double price = parseSafe(datas.optString("price", "0"));
            if (price <= 0) return null;
            double prev = parseSafe(datas.optString("yesterdayPrice", "0"));
            long ts = System.currentTimeMillis();
            try {
                long parsedTs = Long.parseLong(datas.optString("time", "0"));
                if (parsedTs > 1_600_000_000_000L) ts = parsedTs;
            } catch (Exception ignored) {
            }
            return new JicunQuote(price, prev, ts);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 以 20:00 为国内黄金交易日起点，将 HH:mm 映射为单调递增分钟序号（避免跨午夜 23:55 > 00:05 排序错乱） */
    private static int intradaySortKey(String hhmm) {
        if (hhmm == null || hhmm.length() < 5 || hhmm.charAt(2) != ':') return -1;
        try {
            int h = Integer.parseInt(hhmm.substring(0, 2));
            int m = Integer.parseInt(hhmm.substring(3, 5));
            int mins = h * 60 + m;
            return mins >= 1200 ? (mins - 1200) : (mins + 240);
        } catch (Exception e) {
            return -1;
        }
    }

    /** 计算北京时间对应的黄金交易日标识（20:00 及以后归入次日交易日） */
    private static String tradingDayKey(long ms, TimeZone bj) {
        SimpleDateFormat dayFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        dayFmt.setTimeZone(bj);
        // 20:00 起算下一个交易日，等价于 +4 小时后的自然日
        return dayFmt.format(new Date(ms + 4L * 3600_000L));
    }

    /** 将浙商银行积存金实时价与历史日K/分时融合，休盘间隙自动延续实时分时轨迹 */
    private static GoldData mergeZheshangJicunGold(Context ctx, WatchEntry entry, JicunQuote jc, GoldData base) {
        long fetchNowMs = System.currentTimeMillis();
        long quoteMs = Math.min(jc.timeMs, fetchNowMs);
        TimeZone bj = TimeZone.getTimeZone("Asia/Shanghai");
        SimpleDateFormat dayFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        dayFmt.setTimeZone(bj);
        SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm", Locale.US);
        timeFmt.setTimeZone(bj);

        Date quoteDate = new Date(quoteMs);
        String todayStr = dayFmt.format(quoteDate);
        String nowHm = timeFmt.format(quoteDate);
        int nowKey = intradaySortKey(nowHm);
        String curTradeDay = tradingDayKey(quoteMs, bj);

        List<GoldData.Point> points = new ArrayList<>();
        boolean baseMatchesToday = false;
        if (base != null && base.points != null && !base.points.isEmpty()) {
            points.addAll(base.points);
            String lastBaseDate = base.points.get(base.points.size() - 1).date;
            baseMatchesToday = lastBaseDate != null && todayStr.compareTo(lastBaseDate) <= 0;
        }
        double prevClose = jc.prevClose > 0 ? jc.prevClose
                : (base != null && base.prevClose > 0 ? base.prevClose : jc.price);

        if (points.isEmpty()) {
            String yestStr = dayFmt.format(new Date(quoteMs - 86_400_000L));
            points.add(new GoldData.Point(yestStr, prevClose, 0.0));
            double pct = prevClose > 0 ? (jc.price - prevClose) / prevClose * 100.0 : 0.0;
            points.add(new GoldData.Point(todayStr, jc.price, pct));
        } else {
            GoldData.Point lastPt = points.get(points.size() - 1);
            double refPrev = prevClose > 0 ? prevClose : (points.size() >= 2 ? points.get(points.size() - 2).price : lastPt.price);
            double pct = refPrev > 0 ? (jc.price - refPrev) / refPrev * 100.0 : 0.0;
            if (lastPt.date != null && todayStr.compareTo(lastPt.date) <= 0) {
                points.set(points.size() - 1, new GoldData.Point(lastPt.date, jc.price, pct));
            } else {
                points.add(new GoldData.Point(todayStr, jc.price, pct));
            }
        }

        List<GoldData.Point> intraday = new ArrayList<>();
        double basisShift = 0.0;
        if (base != null && base.intradayPoints != null && !base.intradayPoints.isEmpty()) {
            // 按当前实时积存金价对齐分时基差，保持完整波动曲线且末端无断层跳变
            double lastBaseP = base.intradayPoints.get(base.intradayPoints.size() - 1).price;
            basisShift = Math.abs(jc.price - lastBaseP) < 30.0 ? (jc.price - lastBaseP) : 0.0;
            for (GoldData.Point bp : base.intradayPoints) {
                intraday.add(new GoldData.Point(bp.date, bp.price + basisShift, bp.changePct));
            }
        }
        // 仅合并同一黄金交易日（20:00 切日）且时间顺序晚于 base 末点的缓存点位，避免跨午夜倒流重复
        GoldData cached = Prefs.loadCacheBySecid(ctx, entry.secid);
        if (cached != null && cached.updatedAtMs > 0
                && curTradeDay.equals(tradingDayKey(cached.updatedAtMs, bj))
                && cached.intradayPoints != null && !cached.intradayPoints.isEmpty()) {
            if (intraday.isEmpty()) {
                for (GoldData.Point cp : cached.intradayPoints) {
                    if (intradaySortKey(cp.date) >= 0) intraday.add(cp);
                }
            } else {
                int lastKey = intradaySortKey(intraday.get(intraday.size() - 1).date);
                for (GoldData.Point cp : cached.intradayPoints) {
                    int ck = intradaySortKey(cp.date);
                    if (ck >= 0 && ck > lastKey && (nowKey < 0 || ck <= nowKey)) {
                        intraday.add(cp);
                        lastKey = ck;
                    }
                }
            }
        }
        if (!intraday.isEmpty()) {
            int lastKey = intradaySortKey(intraday.get(intraday.size() - 1).date);
            if (nowHm.equals(intraday.get(intraday.size() - 1).date)) {
                intraday.set(intraday.size() - 1, new GoldData.Point(nowHm, jc.price, 0.0));
            } else if (nowKey < 0 || lastKey < 0 || nowKey > lastKey) {
                intraday.add(new GoldData.Point(nowHm, jc.price, 0.0));
            }
        } else {
            intraday.add(new GoldData.Point(nowHm, jc.price, 0.0));
        }
        if (intraday.size() == 1 && prevClose > 0) {
            intraday.add(0, new GoldData.Point("昨收", prevClose, 0.0));
        }
        while (intraday.size() > 96) {
            intraday.remove(0);
        }

        double dayHigh = jc.price;
        double dayLow = jc.price;
        if (base != null && baseMatchesToday) {
            double shiftedHi = base.dayHigh + basisShift;
            double shiftedLo = base.dayLow > 0 ? (base.dayLow + basisShift) : 0.0;
            if (shiftedHi > dayHigh) dayHigh = shiftedHi;
            if (shiftedLo > 0 && shiftedLo < dayLow) dayLow = shiftedLo;
        }
        for (GoldData.Point ip : intraday) {
            if (ip.price > dayHigh) dayHigh = ip.price;
            if (ip.price > 0 && ip.price < dayLow) dayLow = ip.price;
        }

        return new GoldData(Prefs.MARKET_CNY, jc.price, prevClose, dayHigh, dayLow,
                "浙商积存金", fetchNowMs, points, intraday);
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
        if ("118.AU9999".equals(secid) || "101.GC00Y".equals(secid) || "122.XAU".equals(secid)) return "GC=F";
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
            for (int i = 0; i < ts.length(); i++) {
                if (i % step != 0 && i != ts.length() - 1) continue;
                if (closes.isNull(i)) continue;
                double p = closes.optDouble(i, -1);
                if (!Double.isFinite(p) || p <= 0) continue;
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
