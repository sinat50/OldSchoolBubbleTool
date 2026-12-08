package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Better GE: reading the wiki's price answers (copied from real answers, December 2026) and writing the numbers short
class GePricesTest {

    @Test
    fun readsTheLatestPrices() {
        val l = GePrices.parseLatest("""{"data":{"385":{"high":800,"highTime":1796708568,"low":780,"lowTime":1796708299}}}""", 385)
        assertEquals(800L, l.buy)
        assertEquals(780L, l.sell)
        assertEquals(1796708568L, l.buyTime)
        // more than a 32-bit number holds (the wiki warns prices can be)
        val big = GePrices.parseLatest("""{"data":{"20997":{"high":2400000000,"highTime":1,"low":null,"lowTime":null}}}""", 20997)
        assertEquals(2_400_000_000L, big.buy)
        assertNull(big.sell)
        // never traded: not in the answer at all
        assertNull(GePrices.parseLatest("""{"data":{}}""", 1).buy)
    }

    @Test
    fun readsAGraphAndAddsUpTheDaysTrades() {
        val points = GePrices.parseSeries("""{"data":[
            {"timestamp":1796621400,"avgHighPrice":761.45,"avgLowPrice":744.41,"highPriceVolume":6084,"lowPriceVolume":10374},
            {"timestamp":1796621700,"avgHighPrice":null,"avgLowPrice":753.76,"highPriceVolume":0,"lowPriceVolume":884}],
            "itemId":385,"startTimestamp":1796621400,"endTimestamp":1796707800,"timestep":300}""")
        assertEquals(2, points.size)
        assertEquals(761.45, points[0].buy!!, 1e-9)
        assertNull(points[1].buy)
        assertEquals(6084L + 10374 + 0 + 884, GePrices.tradedInDay(points))
    }

    @Test
    fun joinsARarelyTradedItemsStepsForItsGraph() {
        // 12 five-minute steps, trades in only three of them: joined into 3 steps of 20 minutes
        val points = (0 until 12).map { i ->
            when (i) {
                1 -> GePrices.Point(i * 300L, 100.0, null, 1, 0)
                2 -> GePrices.Point(i * 300L, 130.0, 90.0, 3, 2)   // the buys: (100 x 1 + 130 x 3) / 4 = 122.5
                9 -> GePrices.Point(i * 300L, null, 80.0, 0, 5)
                else -> GePrices.Point(i * 300L, null, null, 0, 0)
            }
        }
        val steps = GePrices.steps(points, 3)
        assertEquals(3, steps.size)
        assertEquals(122.5, steps[0].buy!!, 1e-9)
        assertEquals(90.0, steps[0].sell!!, 1e-9)
        assertNull(steps[1].buy)
        assertNull(steps[1].sell)
        assertEquals(80.0, steps[2].sell!!, 1e-9)
        assertEquals(11L, steps.sumOf { it.bought + it.sold })   // nothing lost
        // already few enough: left as they are
        assertEquals(points, GePrices.steps(points, 20))
    }

    @Test
    fun writesNumbersShort() {
        assertEquals("832", GePrices.short(832.0))
        assertEquals("12,345", GePrices.short(12_345.0))
        assertEquals("123.4K", GePrices.short(123_400.0))
        assertEquals("1.25M", GePrices.short(1_250_000.0))
        assertEquals("996.1M", GePrices.short(996_100_000.0))
        assertEquals("1.002B", GePrices.short(1_002_400_000.0))
        assertEquals("41", GePrices.amount(41))
        assertEquals("1.2M", GePrices.amount(1_234_567))
        assertEquals("now", GePrices.ago(100, 130))
        assertEquals("3m", GePrices.ago(0, 200))
        assertEquals("2h", GePrices.ago(0, 7300))
        assertEquals("5d", GePrices.ago(0, 5 * 86_400 + 5))
    }

    @Test
    fun saysWhoIsAsking() {
        assertEquals("OldSchoolBubbleTool/1.3.0 Better GE (github.com/sinat50/OldSchoolBubbleTool)", GePrices.userAgent("1.3.0"))
    }

    @Test
    fun waitsWhenTheWikiIsBusy() {
        // a normal answer or a plain failure: no pause
        assertEquals(null, GePrices.busyWait(200, null))
        assertEquals(null, GePrices.busyWait(404, "600"))
        // "too many requests": 5 minutes, or as long as the wiki says (at least 1 minute, at most 30)
        assertEquals(300_000L, GePrices.busyWait(429, null))
        assertEquals(120_000L, GePrices.busyWait(429, " 120 "))
        assertEquals(60_000L, GePrices.busyWait(429, "5"))
        assertEquals(1_800_000L, GePrices.busyWait(429, "99999"))
        assertEquals(300_000L, GePrices.busyWait(429, "Wed, 21 Oct 2026 07:28:00 GMT"))   // (a date isn't read)
        // the wiki having trouble: 2 minutes
        assertEquals(120_000L, GePrices.busyWait(503, null))
        assertEquals(120_000L, GePrices.busyWait(500, ""))
    }
}
