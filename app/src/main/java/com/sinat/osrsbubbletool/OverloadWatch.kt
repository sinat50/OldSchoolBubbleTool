package com.sinat.osrsbubbletool

import com.sinat.osrsbubbletool.LightBoxReader.PixelSource
import com.sinat.osrsbubbletool.OverloadReader.Square
import kotlin.math.abs

// The Overload Timer from look to look: where the overload's square is (OverloadReader), how long until its next
// refresh (OverloadClock), when to look again, and when to buzz. The tool (OverloadTool) only takes the screen
// pictures and draws what this says.
//
// No Android parts, so it's tested on a computer (OverloadWatchTest).
class OverloadWatch(private val looks: OverloadReader.Looks) {

    companion object {
        const val FOLLOW_MS = 100L       // the square is on screen (or was a moment ago): 10 looks a second, to follow it
        const val HIDDEN_MS = 500L       // an overload runs, but its square hasn't been seen for LOST_MS
        const val SEARCH_MS = 900L       // no overload: just under a look a second, as "5m", which gives the sip away,
                                         // only shows for 1.2 s
        const val LOST_MS = 3_000L
        private const val MISSES = 2     // looks running without the square before the number goes (one can be a glitch)
        private const val PLACES = 4     // how many places it's been in are remembered
        private const val BUZZ_SEEN_MS = 10_000L   // no buzz for a square not seen for this long
    }

    private val clock = OverloadClock()
    private var places = emptyList<Square>()   // where the square has been, the latest first
    private var misses = 0
    private var seenAt: Long? = null
    private var buzzed = false                 // already buzzed for this refresh

    // Where the number goes: the overload's square, or null while it isn't on the screen
    var square: Square? = null
        private set

    // One look at the screen
    fun look(p: PixelSource, now: Long) {
        val seen = OverloadReader.look(p, looks, places, square)
        if (seen == null) { clock.miss(now); hideSoon(); return }
        misses = 0
        seenAt = now
        // (back in a place it's been in: exactly there again, so the number doesn't hop about by a pixel)
        val at = places.firstOrNull { samePlace(it, seen.square) } ?: seen.square
        square = at
        // (a place it has only just left by a little isn't one it goes back to: the whole buff bar moved)
        places = (listOf(at) + places.filter { abs(it.left - at.left) > at.size / 2 || abs(it.top - at.top) > at.size / 2 }).take(PLACES)
        clock.see(now, seen.label)
    }

    // The game can't be seen now (the phone's screen is off, or another app is in front)
    fun unseen(now: Long) {
        clock.unseen(now)
        hideSoon()
    }

    private fun hideSoon() { if (++misses >= MISSES) square = null }

    // (no further than a square is still recognised off its place: OverloadReader looks a pixel either side)
    private fun samePlace(a: Square, b: Square) = abs(a.left - b.left) < 1 && abs(a.top - b.top) < 1

    fun shown(now: Long): OverloadClock.Shown = clock.shown(now)

    // When "drink now" starts: when the count shows this number
    fun drinkAt(number: Int, inSeconds: Boolean) = clock.drinkAt(number, inSeconds)

    // How long until the next look
    fun nextLookMs(now: Long): Long {
        val seen = seenAt
        return when {
            seen != null && now - seen < LOST_MS -> FOLLOW_MS
            shown(now).look != OverloadClock.Look.NONE -> HIDDEN_MS
            else -> SEARCH_MS
        }
    }

    // Whether to buzz now: once each time "drink now" starts
    fun buzzDue(now: Long): Boolean {
        val drink = shown(now).look == OverloadClock.Look.NOW && seenAt?.let { now - it < BUZZ_SEEN_MS } == true
        val due = drink && !buzzed
        buzzed = drink
        return due
    }

    // The phone turned: the squares are somewhere else (the overload runs on)
    fun forgetPlaces() {
        places = emptyList()
        square = null
    }
}
