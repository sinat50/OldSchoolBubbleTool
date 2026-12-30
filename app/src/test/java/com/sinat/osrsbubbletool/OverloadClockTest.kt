package com.sinat.osrsbubbletool

import com.sinat.osrsbubbletool.OverloadClock.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

// The Overload Timer's counting (OverloadClock): what it shows from what the overload's square says, look after look.
// The expected answers come from the game: an overload lasts 300 s (500 game ticks of 0.6 s), and gives the boost back
// every 25 ticks (15 s) from the sip. Under its icon the game writes the time left: whole minutes ("5m" for the first
// 1.2 s, then "4m"), and every second in the last minute, rounded up.
class OverloadClockTest {

    // What the game writes with this many seconds left (its own rule, checked against the recorded raid)
    private fun written(left: Double): String {
        val seconds = Math.ceil(Math.ceil(left / 0.6 - 1e-6) * 0.6 - 1e-6).toInt()
        return if (seconds >= 60) "${seconds / 60}m" else "${seconds}s"
    }

    // Looks at an overload drunk at `sip`, 10 times a second, from `from` to `to` (seconds)
    private fun OverloadClock.watch(sip: Double, from: Double, to: Double) {
        var t = Math.round(from * 10)
        while (t <= Math.round(to * 10)) { see(t * 100, written(sip + 300 - t / 10.0)); t++ }
    }

    private fun OverloadClock.at(seconds: Double) = shown((seconds * 1000).toLong())

    @Test
    fun countsToTheNextRefreshFromTheSip() {
        val clock = OverloadClock()
        clock.miss(99_900)
        clock.watch(sip = 100.0, from = 100.0, to = 105.0)
        // 10 seconds before the refresh at 115: 16.7 ticks, so the 17th tick before it is running
        val shown = clock.at(105.0)
        assertEquals(Look.COUNTING, shown.look)
        assertEquals(17, shown.ticks)
        assertEquals(10, shown.seconds)
    }

    // Yellow means "drink now": the last 3 seconds before a refresh (the owner's choice; exactly 5 ticks), then white
    // again from the refresh on
    @Test
    fun saysNowForTheLastThreeSeconds() {
        val clock = OverloadClock()
        clock.miss(99_900)
        clock.watch(sip = 100.0, from = 100.0, to = 116.0)
        fun said(at: Double) = clock.at(at).let { "${it.seconds} s, ${it.ticks} ticks, ${it.look}" }
        assertEquals("4 s, 6 ticks, COUNTING", said(111.7))
        assertEquals("3 s, 5 ticks, NOW", said(112.3))
        assertEquals("1 s, 1 ticks, NOW", said(114.6))
        assertEquals("15 s, 25 ticks, COUNTING", said(115.3))
    }

    // Players choose when it turns yellow, in seconds or in game ticks: from the moment the count shows that number
    @Test
    fun yellowStartsAtTheNumberThePlayerPicked() {
        val clock = OverloadClock()
        clock.miss(99_900)
        clock.watch(sip = 100.0, from = 100.0, to = 116.0)
        // the numbers the player sees between 101 and 115 (the refresh), and which of them are yellow
        fun yellow(number: (OverloadClock.Shown) -> Int) = (1010..1149).map { clock.at(it / 10.0) }
            .filter { it.look == Look.NOW }.map(number).distinct()
        clock.drinkAt(6, inSeconds = true)
        assertEquals(listOf(6, 5, 4, 3, 2, 1), yellow { it.seconds })
        clock.drinkAt(1, inSeconds = true)
        assertEquals(listOf(1), yellow { it.seconds })
        clock.drinkAt(2, inSeconds = false)
        assertEquals(listOf(2, 1), yellow { it.ticks })
        clock.drinkAt(10, inSeconds = false)
        assertEquals((10 downTo 1).toList(), yellow { it.ticks })
    }

    // The last 15 seconds end in the overload running out, not in a refresh (the last one is at 4:45), so they're red
    // to the end and never yellow: a drink then wouldn't be made up for
    @Test
    fun theLastFifteenSecondsAreTheOverloadEnding() {
        val clock = OverloadClock()
        clock.miss(99_900)
        clock.watch(sip = 100.0, from = 100.0, to = 399.0)
        assertEquals(Look.NOW, clock.at(384.5).look)        // the last refresh is at 385
        assertEquals(Look.ENDING, clock.at(385.2).look)
        assertEquals(Look.ENDING, clock.at(399.0).look)     // 1 second to go
        assertEquals(2, clock.at(399.0).ticks)
        clock.drinkAt(10, inSeconds = true)                 // however early the player wants yellow
        assertEquals(Look.ENDING, clock.at(392.0).look)
    }

    // Started with an overload already running: "4m" could be anywhere in that minute, so it waits ("...") until the
    // number changes
    @Test
    fun waitsForTheNumberToChangeWhenStartedMidOverload() {
        val clock = OverloadClock()
        clock.watch(sip = 100.0, from = 130.0, to = 161.0)
        assertEquals(Look.WAITING, clock.at(161.0).look)
        clock.watch(sip = 100.0, from = 161.1, to = 161.4)     // "4m" becomes "3m" 2 ticks after the refresh at 160
        assertEquals(Look.COUNTING, clock.at(161.4).look)
        assertEquals(14, clock.at(161.4).seconds)              // 13.6 s to the refresh at 175
    }

    // The square can be out of sight while the overload still runs (8.5 s in the recording, behind a tooltip): the count
    // carries on without it, until the overload would have run out
    @Test
    fun theCountCarriesOnWithoutTheSquare() {
        val clock = OverloadClock()
        clock.miss(99_900)
        clock.watch(sip = 100.0, from = 100.0, to = 105.0)
        for (t in 105_100L..121_600L step 100) clock.miss(t)
        clock.watch(sip = 100.0, from = 121.7, to = 121.8)
        assertEquals(Look.COUNTING, clock.at(121.8).look)
        assertEquals(14, clock.at(121.8).ticks)                // 8.2 s to the refresh at 130
        clock.miss(399_000)
        assertEquals(Look.ENDING, clock.at(399.0).look)
        clock.miss(400_500)
        assertEquals(Look.NONE, clock.at(400.5).look)
    }

    // One misread number doesn't move the count, and neither does a look where it couldn't be read
    @Test
    fun oneMisreadNumberChangesNothing() {
        val clock = OverloadClock()
        clock.miss(99_900)
        clock.watch(sip = 100.0, from = 100.0, to = 105.0)
        clock.see(105_100, "1m")
        clock.see(105_200, null)
        clock.watch(sip = 100.0, from = 105.3, to = 106.0)
        clock.see(106_100, "9s")
        assertEquals(Look.COUNTING, clock.at(106.1).look)
        assertEquals(15, clock.at(106.1).ticks)                // 8.9 s to the refresh at 115
    }

    // Another overload drunk before the last one ran out (48 s early in the recording): the refreshes start again
    // from that sip
    @Test
    fun anEarlySecondSipStartsAgain() {
        val clock = OverloadClock()
        clock.miss(99_900)
        clock.watch(sip = 100.0, from = 100.0, to = 351.9)
        clock.watch(sip = 352.0, from = 352.0, to = 357.0)
        assertEquals(Look.COUNTING, clock.at(357.0).look)
        assertEquals(17, clock.at(357.0).ticks)                // 10 s to the refresh at 367
    }

    // A laggy world: the game's ticks take longer (0.63 s here), so the refreshes come later and later than 15 s
    // apart. Each time the number changes the count is lined up again.
    @Test
    fun aLaggyWorldIsLinedUpAgainEachMinute() {
        val clock = OverloadClock()
        clock.miss(99_900)
        // the look at `t` in a world whose clock runs 0.6 / 0.63 as fast since the sip at 100
        var t = 1000L
        while (t <= 2282L) { clock.see(t * 100, written(300 - (t / 10.0 - 100) * 0.6 / 0.63)); t++ }
        // Tick 202 (2 after the refresh at tick 200) starts at 100 + 202 x 0.63 = 227.3 s: "3m" becomes "2m". The next
        // refresh is 23 ticks later, at 241.8 s; at 228.2 that's 21.6 ticks away. Lined up to within a tick: the world is
        // 6 seconds behind by then, so a count that only went by the sip would say 12.
        assertEquals(Look.COUNTING, clock.at(228.2).look)
        assertTrue("${clock.at(228.2).ticks} ticks", clock.at(228.2).ticks in 21..22)
    }

    // The whole recorded raid (Documents\Androiddev\overload_recordings, described in its notes.md; skipped without it):
    // what the reader saw, 10 looks a second, against when the player's boosted stats really went up. Those times were
    // read from the stats row, which the timer never looks at.
    @Test
    fun everyRefreshOfARealRaidIsCountedDownTo() {
        val dir = File(System.getenv("OVERLOAD_SHOTS")?.let { "$it/.." } ?: "C:\\Users\\Tanis\\Documents\\Androiddev\\overload_recordings")
        assumeTrue(File(dir, "cox_1_looks.tsv").isFile)
        val refreshes = listOf(340.1, 400.0, 460.1, 520.1, 623.3, 638.3, 683.3, 698.3, 758.3, 818.3, 874.7, 889.7, 934.7, 949.7, 964.7,
            994.7, 1054.7, 1144.7, 1190.9, 1206.0, 1265.9, 1295.9, 1326.0, 1386.0, 1416.0, 1431.1, 1446.0, 1536.0, 1566.0, 1626.0,
            1686.0, 1746.0, 1806.0, 1869.6, 1929.6, 1989.6, 2049.7, 2109.6, 2171.5, 2231.5, 2246.4, 2291.5, 2306.5, 2321.5, 2336.5, 2351.5)
        val overloads = listOf(280.0 to 580.1, 608.3 to 1159.7, 1160.9 to 1461.0, 1521.1 to 1821.0, 1824.6 to 2124.6, 2126.4 to 2359.4)
        val clock = OverloadClock()
        val counted = ArrayList<Double>()      // when the count went from "1" back to "25"
        var before = Look.NONE; var waiting = 0; var none = 0; var running = 0
        var ticks = 0; val back = ArrayList<Double>()   // when the count went up other than at a refresh or a sip
        File(dir, "cox_1_looks.tsv").readLines().filter { !it.startsWith("#") }.forEach { line ->
            val (time, label) = line.split('\t')
            val t = time.toDouble(); val now = Math.round(t * 1000)
            if (label.isEmpty()) clock.miss(now) else clock.see(now, label.takeIf { it != "?" })
            val shown = clock.shown(now)
            val look = shown.look
            if (shown.ticks > ticks && ticks > 1 && overloads.none { Math.abs(t - it.first) < 2 } && Math.abs(t - 859.7) > 2) back.add(t)
            ticks = shown.ticks
            if (before == Look.NOW && look != Look.NOW) counted.add(t)
            before = look
            if (overloads.any { t > it.first + 1 && t < it.second - 1 }) {
                running++
                if (look == Look.WAITING) waiting++ else if (look == Look.NONE) none++
            }
        }
        val off = refreshes.map { real -> real to counted.minOf { Math.abs(it - real) } }.filter { it.second > 0.35 }
        assertEquals("refreshes counted down to more than 0.35 s off", emptyList<Pair<Double, Double>>(), off)
        assertEquals("looks at a running overload with no count (of $running)", 0, waiting + none)
        assertEquals("times the count went back up a tick", emptyList<Double>(), back)
    }

    // The "5m" of a fresh sip, which shows for only 1.2 s, was missed (something over it, a slow look): there was no
    // overload a moment before, so "4m" must be a new one, and it's lined up all the same
    @Test
    fun aSipIsKnownEvenWithoutSeeing5m() {
        val clock = OverloadClock()
        for (t in 95_000L..100_000L step 900) clock.miss(t)     // the last at 99.5
        clock.watch(sip = 100.0, from = 101.3, to = 102.0)
        assertEquals(Look.COUNTING, clock.at(102.0).look)
        assertTrue("${clock.at(102.0).ticks} ticks", clock.at(102.0).ticks in 21..23)   // 13 s to the refresh at 115: 22
    }

    // The same after an early second sip that nobody saw happen
    @Test
    fun anEarlySecondSipIsKnownEvenWithoutSeeing5m() {
        val clock = OverloadClock()
        clock.miss(99_900)
        clock.watch(sip = 100.0, from = 100.0, to = 351.9)
        clock.watch(sip = 352.0, from = 353.3, to = 354.5)
        assertEquals(Look.COUNTING, clock.at(354.5).look)
        assertTrue("${clock.at(354.5).ticks} ticks", clock.at(354.5).ticks in 20..22)   // 12.5 s to the refresh at 367: 21
    }

    // A number misread for a few looks running (something half over it for a moment) doesn't cost the count either
    @Test
    fun aMisreadingThatLastsAMomentChangesNothing() {
        val clock = OverloadClock()
        clock.miss(99_900)
        clock.watch(sip = 100.0, from = 100.0, to = 190.0)      // "3m" by now
        for (t in 190_100L..190_400L step 100) clock.see(t, "2m")
        assertEquals(Look.COUNTING, clock.at(190.4).look)
        clock.watch(sip = 100.0, from = 190.5, to = 192.0)
        assertEquals(Look.COUNTING, clock.at(192.0).look)
        assertEquals(22, clock.at(192.0).ticks)                 // 13 s to the refresh at 205 (100 + 7 x 15)
    }
}
