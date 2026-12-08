package com.sinat.osrsbubbletool

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToLong

// Better GE's prices, from the OSRS Wiki's real-time prices service (prices.runescape.wiki; since 30 September 2026
// its prices come from Jagex and cover every game client, mobile too). Its one rule: say who's asking (USER_AGENT,
// the owner's choice: the app, its version and its GitHub page; nothing about the player). One item at a time, only
// when it's looked at, each answer kept for a while (a minute for the latest prices, longer for graphs), never two
// requests for the same thing at once, and a pause for everything when the wiki says it's busy (`Busy`).
//
// The reading of the answers has no Android parts, so it's tested on a computer (GePricesTest).
object GePrices {

    private const val BASE = "https://prices.runescape.wiki/api/v2/osrs"

    fun userAgent(version: String) = "OldSchoolBubbleTool/$version Better GE (github.com/sinat50/OldSchoolBubbleTool)"

    // The last instant buy (someone paid the seller's asking price: the "high" price) and instant sell (someone took
    // a buyer's offer: the "low" price), each with when it happened (seconds since 1970); null = never traded
    class Latest(val buy: Long?, val buyTime: Long?, val sell: Long?, val sellTime: Long?)

    // One step of a price graph: its start (seconds since 1970), the average buy and sell prices (null = no trades
    // that way in it) and how many were bought and sold
    class Point(val time: Long, val buy: Double?, val sell: Double?, val bought: Long, val sold: Long)

    // How long the latest prices are kept before they're asked for again (the wiki's own pages: the same)
    const val LATEST_KEEP_MS = 60_000L

    // The graph's time spans (the service's "lookback"), and how long each is kept: about as long as one of its
    // steps (the day's are 5 minutes, the week's an hour), as asking sooner would only get the same graph back
    enum class Span(val label: String, val lookback: String, val keepMs: Long) {
        DAY("1D", "24h", 5 * 60_000L), WEEK("1W", "7d", 30 * 60_000L),
        MONTH("1M", "30d", 60 * 60_000L), YEAR("1Y", "1y", 60 * 60_000L)
    }

    // The wiki said "too many requests" (429) or is having trouble (500 and up): nothing more is asked for until
    // `waitMs` has passed, for every item, so the app never adds to the wiki's trouble
    class Busy(val waitMs: Long) : java.io.IOException("The wiki's prices asked us to wait")

    // How long to wait after an answer like that: as long as the wiki says (Retry-After, in seconds), else 5 minutes
    // after "too many requests" and 2 after trouble, never more than 30 minutes; null = not that kind of answer
    fun busyWait(code: Int, retryAfter: String?): Long? {
        if (code != 429 && code < 500) return null
        val said = retryAfter?.trim()?.toLongOrNull()?.times(1000)
        return (said ?: if (code == 429) 5 * 60_000L else 2 * 60_000L).coerceIn(60_000L, 30 * 60_000L)
    }

    // ---------------- Asking (on a background thread) ----------------

    fun latest(id: Int, agent: String): Latest = parseLatest(get("$BASE/latest?id=$id", agent), id)

    fun series(id: Int, span: Span, agent: String): List<Point> =
        parseSeries(get("$BASE/timeseries?id=$id&lookback=${span.lookback}", agent))

    private fun get(url: String, agent: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", agent)
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        try {
            val code = c.responseCode
            busyWait(code, c.getHeaderField("Retry-After"))?.let { throw Busy(it) }
            if (code != 200) throw java.io.IOException("HTTP $code")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    // ---------------- Reading the answers ----------------

    private fun JSONObject.longOrNull(key: String): Long? =
        if (!has(key) || isNull(key)) null else getDouble(key).roundToLong()

    private fun JSONObject.doubleOrNull(key: String): Double? =
        if (!has(key) || isNull(key)) null else getDouble(key)

    // {"data":{"385":{"high":800,"highTime":1796708568,"low":780,"lowTime":1796708299}}}; an item never traded isn't
    // in it at all
    fun parseLatest(json: String, id: Int): Latest {
        val item = JSONObject(json).getJSONObject("data").optJSONObject(id.toString()) ?: return Latest(null, null, null, null)
        return Latest(item.longOrNull("high"), item.longOrNull("highTime"), item.longOrNull("low"), item.longOrNull("lowTime"))
    }

    // {"data":[{"timestamp":..., "avgHighPrice":761.45, "avgLowPrice":744.41, "highPriceVolume":6084,
    // "lowPriceVolume":10374}, ...], ...}, oldest first
    fun parseSeries(json: String): List<Point> {
        val data = JSONObject(json).getJSONArray("data")
        return (0 until data.length()).map { i ->
            val p = data.getJSONObject(i)
            Point(p.getLong("timestamp"), p.doubleOrNull("avgHighPrice"), p.doubleOrNull("avgLowPrice"),
                p.longOrNull("highPriceVolume") ?: 0, p.longOrNull("lowPriceVolume") ?: 0)
        }
    }

    // The points joined into at most `count` equal steps of time, for a graph that reads well at a glance: a rarely
    // traded item has no trades at all in most of its 5-minute steps, and drawn as they are its lines were only
    // scattered dashes (the owner's phone, Armadyl chestplate). Each step's price is its points' average, weighted
    // by how many traded at each (or a plain average when none were counted); amounts are added up.
    fun steps(points: List<Point>, count: Int): List<Point> {
        if (points.size <= count || count < 1) return points
        val t0 = points.first().time
        val span = points.last().time - t0 + 1
        val out = ArrayList<Point>(count)
        var i = 0
        for (k in 0 until count) {
            var buySum = 0.0; var buyWeight = 0.0; var buyPlain = 0.0; var buyN = 0
            var sellSum = 0.0; var sellWeight = 0.0; var sellPlain = 0.0; var sellN = 0
            var bought = 0L; var sold = 0L
            val start = i
            while (i < points.size && (points[i].time - t0) * count / span <= k) {
                val p = points[i]
                p.buy?.let { buySum += it * p.bought; buyWeight += p.bought; buyPlain += it; buyN++ }
                p.sell?.let { sellSum += it * p.sold; sellWeight += p.sold; sellPlain += it; sellN++ }
                bought += p.bought; sold += p.sold
                i++
            }
            if (i == start) continue
            fun avg(sum: Double, weight: Double, plain: Double, n: Int) =
                if (n == 0) null else if (weight > 0) sum / weight else plain / n
            out.add(Point(points[start].time, avg(buySum, buyWeight, buyPlain, buyN), avg(sellSum, sellWeight, sellPlain, sellN), bought, sold))
        }
        return out
    }

    // How many were traded in the day's graph (bought and sold, both counted, as the wiki's own pages count them)
    fun tradedInDay(points: List<Point>): Long = points.sumOf { it.bought + it.sold }

    // ---------------- Writing them ----------------

    // (always written the English way, 1,200.5, whatever the phone's language: the app is in English)
    private fun fmt(pattern: String, vararg values: Any): String = String.format(java.util.Locale.US, pattern, *values)

    // Short prices for small spaces: 832, 12,345, 123.4K, 1.25M, 996.1M, 1.002B
    fun short(price: Double): String {
        val v = kotlin.math.abs(price)
        return when {
            v >= 1e9 -> fmt("%.3fB", price / 1e9)
            v >= 1e7 -> fmt("%.1fM", price / 1e6)
            v >= 1e6 -> fmt("%.2fM", price / 1e6)
            v >= 1e5 -> fmt("%.1fK", price / 1e3)
            else -> fmt("%,d", price.roundToLong())
        }
    }

    // A whole number with commas: 1,200,000
    fun full(n: Long): String = fmt("%,d", n)

    // Amounts traded, short: 41, 9,876, 123.4K, 1.2M
    fun amount(n: Long): String = when {
        n >= 1_000_000 -> fmt("%.1fM", n / 1e6)
        n >= 100_000 -> fmt("%.1fK", n / 1e3)
        else -> full(n)
    }

    // How long ago, short: now, 3m, 2h, 5d (`then` and `now` in seconds)
    fun ago(then: Long, now: Long): String {
        val s = (now - then).coerceAtLeast(0)
        return when {
            s < 60 -> "now"
            s < 3600 -> "${s / 60}m"
            s < 86_400 -> "${s / 3600}h"
            else -> "${s / 86_400}d"
        }
    }
}
