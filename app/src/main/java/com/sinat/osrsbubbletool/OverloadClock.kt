package com.sinat.osrsbubbletool

import kotlin.math.abs

// The Overload Timer's counting: works out from what the overload's square in the buff bar says, look after look,
// when the overload ends, and so how long until its next refresh (every 25 game ticks from the sip).
//
// The square only says "4m" for a whole minute, but each look narrows down when the overload can end: while it says
// "4m" there are between 399 and 498 ticks left. When the number changes, the two looks either side of the change
// leave only a moment between them. So a sip ("5m" shows for just 1.2 s) or any change of the number lines it up.
//
// A look that doesn't fit what's known is only believed once the next look agrees with it, so one misread number
// changes nothing. If it's a little off, the world is lagging (its ticks take longer than 0.6 s) and the end moves
// just enough to fit. If it's far off, and stays so for half a second, another overload was drunk, and it starts again
// from what the looks say.
//
// No Android parts, so it's tested on a computer (OverloadClockTest).
class OverloadClock {

    enum class Look {
        NONE,       // no overload known
        WAITING,    // one is running, but not lined up yet ("...")
        COUNTING,   // counting down to the next refresh
        NOW,        // just before it, from when the player picked: drink now
        ENDING      // the last 15 seconds, which end in the overload running out
    }

    // What to show: how, and the time to the next refresh, in game ticks and in seconds (both rounded up)
    class Shown(val look: Look, val ticks: Int, val seconds: Int)

    companion object {
        const val TICK_MS = 600L
        const val OVERLOAD_TICKS = 500       // 300 seconds
        const val REFRESH_TICKS = 25         // 15 seconds
        const val DRINK_SECONDS = 3          // "drink now" starts at this number, unless the player picks another
        const val DRINK_TICKS = 5            // ...and counting in ticks, at the same moment
        const val PAST_END_MS = 1_000L       // this long after the latest it could end, an overload is forgotten
        private const val UNEVEN_MS = 200L   // the game's numbers change this much sooner or later than its ticks (measured):
                                             // a look this far out still fits, so the count doesn't wobble
        private const val SURE_MS = 1_700L   // the end is known this closely ("5m" alone gives it to 1.6 s): it counts
        private const val CERTAIN_MS = 500L  // looks that disagree by more must agree with each other for this long
        private const val ABSENT_MS = 2_000L // no overload for this long, up to no longer ago than this: a new one was just drunk
        private const val LAG_MS = 5_000L    // the looks disagree with the count by less than this: lag, not a new sip
    }

    // The overload ends between these two times
    private class End(val earliest: Long, val latest: Long) {
        fun and(other: End) = End(maxOf(earliest, other.earliest), minOf(latest, other.latest))
        val possible get() = earliest <= latest
        val middle get() = (earliest + latest) / 2
    }

    private var drinkMs = DRINK_SECONDS * 1000L   // "drink now" starts this long before a refresh
    private var end: End? = null
    private var fitAt = 0L               // the last look that fitted it
    private var odd: End? = null         // what the last looks said, if they didn't fit `end` but agreed with each other,
    private var oddSince = 0L            // ...since this look
    private var absentSince: Long? = null   // looks have found no overload since then,
    private var absentAt = 0L               // ...the last of them then

    // "Drink now" starts when the count shows `number`, in seconds or in game ticks
    fun drinkAt(number: Int, inSeconds: Boolean) { drinkMs = number * (if (inSeconds) 1000L else TICK_MS) }

    // A look at `now` found the overload's square, saying `label` ("4m", "25s"; null: it couldn't be read)
    fun see(now: Long, label: String?) {
        val ticks = label?.let { ticksLeft(it) } ?: return
        val said = End(now + (ticks.first - 1) * TICK_MS, now + ticks.last * TICK_MS)
        val about = End(said.earliest - UNEVEN_MS, said.latest + UNEVEN_MS)
        val known = end
        if (known == null) {
            // none a moment ago, after looking for a while, and nearly all its time left: just drunk
            val absent = absentSince
            val justDrunk = label == "4m" && absent != null && absentAt - absent >= ABSENT_MS && now - absentAt <= ABSENT_MS
            end = if (justDrunk) drunkAfter(absentAt, about) else about
            fitAt = now
            absentSince = null
            return
        }
        val both = known.and(about)
        if (both.possible) {
            end = both
            fitAt = now
            odd = null
            return
        }
        val agreed = odd?.and(said)?.takeIf { it.possible }
        if (agreed == null) { odd = said; oddSince = now; return }
        odd = agreed
        // Looks running that agree with each other and not with the count
        val nearest = known.middle.coerceIn(agreed.earliest, agreed.latest)
        if (abs(nearest - known.middle) < LAG_MS) end = End(nearest, nearest)
        // (whatever made one look misread the number can still be there on the next ones: far off needs longer. "5m"
        // only ever means a fresh sip.)
        else if (label == "5m" || now - oddSince >= CERTAIN_MS) end = if (nearest > known.middle) drunkAfter(fitAt, agreed) else agreed
        else return
        fitAt = now
        odd = null
    }

    // An overload drunk after `time` runs out at least 300 seconds after it
    private fun drunkAfter(time: Long, said: End) =
        said.and(End(time + OVERLOAD_TICKS * TICK_MS - UNEVEN_MS, Long.MAX_VALUE)).takeIf { it.possible } ?: said

    // A look at `now` found no overload. It may only be out of sight (a tooltip over its square, a black screen
    // between rooms), so the count carries on until the overload would be over. If it did end early, the next one
    // drunk puts that right.
    fun miss(now: Long) {
        if (end?.let { now > it.latest + PAST_END_MS } == true) forget()
        if (end != null) return
        if (absentSince == null || now - absentAt > ABSENT_MS) absentSince = now
        absentAt = now
    }

    // The game couldn't be seen at `now` (another app is in front, the screen is off): that says nothing about whether
    // there's an overload
    fun unseen(now: Long) {
        absentSince = null
        if (end?.let { now > it.latest + PAST_END_MS } == true) forget()
    }

    private fun forget() {
        end = null
        odd = null
        absentSince = null
    }

    fun shown(now: Long): Shown {
        val known = end ?: return Shown(Look.NONE, 0, 0)
        val left = known.middle - now
        if (left <= 0) return Shown(Look.NONE, 0, 0)
        if (known.latest - known.earliest > SURE_MS) return Shown(Look.WAITING, 0, 0)
        val toRefresh = (left - 1).mod(REFRESH_TICKS * TICK_MS) + 1
        val ticks = roundUp(toRefresh, TICK_MS)
        val look = when {
            left <= REFRESH_TICKS * TICK_MS -> Look.ENDING   // no refresh after this: the overload runs out
            toRefresh <= drinkMs -> Look.NOW
            else -> Look.COUNTING
        }
        return Shown(look, ticks, roundUp(toRefresh, 1000L))
    }

    private fun roundUp(ms: Long, unit: Long) = ((ms + unit - 1) / unit).toInt()

    // How many ticks can be left while the square says this. The game rounds the seconds up: "25s" is more than 24
    // and up to 25 seconds, "4m" everything from "240s" to "299s".
    private fun ticksLeft(label: String): IntRange? {
        val n = label.dropLast(1).toIntOrNull() ?: return null
        val (low, high) = if (label.endsWith("m")) n * 60 to n * 60 + 59 else n to n
        return (low - 1) * 1000 / 600 + 1..minOf(high * 1000 / 600, OVERLOAD_TICKS)
    }
}
