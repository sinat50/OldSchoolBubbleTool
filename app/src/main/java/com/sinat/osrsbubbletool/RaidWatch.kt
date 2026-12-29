package com.sinat.osrsbubbletool

// The ToA Puzzle Helper's Watch for the whole raid: what it does while you're at none of the puzzles. Every few seconds it takes one look, only
// to tell whether you've come to the Path of Scabaras' puzzles or the Path of Het's mirrors; from there on their own Watch takes over
// (ScabarasReader, HetReader), until you've left. Nothing here is Android, so it's tested on the PC (RaidWatchTest).
object RaidWatch {

    enum class Place { SCABARAS, HET }

    // The game's health bar at the top left of its screen: teal for Het's seal, and for Kephri with her shield up and the palm tree on the Path of
    // Crondis; green on red (or yellow) for everything else you fight: the other bosses, and the scarabs at the Path of Scabaras' puzzles. (A whole raid, raid_1.)
    enum class Bar { NONE, TEAL, OTHER }

    fun bar(px: LightBoxReader.PixelSource): Bar {
        if ((HetReader.sealHealth(px) ?: 0f) > BAR_LEAST) return Bar.TEAL
        // a long run of the other bars' colours, which are pure, as nothing in the game's scene is
        val right = px.width * 3 / 10; val bottom = px.height / 5
        for (y in 0 until bottom step 2) {
            var run = 0; var gap = 0
            for (x in 0 until right) {
                val c = px.rgb(x, y)
                val r = c shr 16 and 0xFF; val g = c shr 8 and 0xFF; val b = c and 0xFF
                val pure = b <= 40 && (g >= 110 && r <= 40 || r >= 150 && g <= 35 || r >= 170 && g >= 165)
                // (a short gap is its writing, or where one colour goes over into the next)
                if (pure) { run += gap + 1; gap = 0; if (run >= px.width * BAR_WIDE) return Bar.OTHER } else if (run > 0 && gap < 3) gap++ else { run = 0; gap = 0 }
            }
        }
        return Bar.NONE
    }
    private const val BAR_WIDE = 0.05f      // (the bars are 0.13 of the screen's width, on two phones, but what's missing from a yellow one is nearly black)

    // What a look needs from the ones before it (Memory.lookFrom): where the compass was, how many looks have found nothing, how many of those in
    // a row had the game's health bar on screen, what the last look saw, if anything, and the places done a moment ago
    class From(val dial: HetReader.Dial?, val tries: Int, val barred: Int, val sighted: Place?, val done: Set<Place> = emptySet()) {
        // Is this look for the Path of Het? (With no bar only now and then: it can be turned off, or be under something)
        fun looksForHet(bar: Bar) = when {
            Place.HET in done || bar == Bar.OTHER -> false
            sighted != null -> sighted == Place.HET         // (is it still there?)
            bar == Bar.TEAL -> awake
            else -> tries % HET_EVERY == HET_EVERY - 1
        }

        // ...and for the Path of Scabaras' puzzles?
        fun looksForPath(bar: Bar) = when {
            Place.SCABARAS in done || bar == Bar.TEAL -> false
            bar == Bar.OTHER -> awake || sighted != null
            else -> true
        }

        // With the bar on screen: on every look at first, then only now and then, as it's most likely a boss
        private val awake get() = barred < BAR_LOOKS || barred % BAR_EVERY == 0
    }

    // What one look made out: the place, if any (and what it saw there, on the Path of Scabaras), and the game's health bar
    class Spot(val place: Place?, val bar: Bar, val dial: HetReader.Dial?, val seen: ScabarasReader.Seen? = null) {
        val puzzle get() = seen?.look?.puzzle
    }

    // One look at a picture, on any thread (`skip`: the app's own windows; `turn`: see ScabarasReader.look).
    // The game's health bar says what to look for: with a teal one the Path of Het, else the Path of Scabaras. A boss fight has one too, so then it
    // soon looks only now and then.
    fun look(px: LightBoxReader.PixelSource, skip: ToaReader.Skip, from: From, turn: Float? = null): Spot {
        val bar = bar(px)
        if (from.looksForHet(bar) && HetReader.worthALook(px)) {
            val dial = if (turn == null) HetReader.findDial(px, from.dial) else null
            val room = HetReader.read(px, turn = turn ?: dial?.turn ?: return Spot(null, bar, from.dial))
            if (room != null && room.score >= HET_FIT) return Spot(Place.HET, bar, dial)
        }
        if (!from.looksForPath(bar)) return Spot(null, bar, from.dial)
        // (`tries` goes through the camera angles, one each look)
        val seen = ScabarasReader.look(px, skip, ScabarasReader.From(from.dial, null, 0f, emptyList(), from.tries), turn)
        return Spot(if (seen.look?.puzzle != null) Place.SCABARAS else null, bar, seen.dial, seen)
    }
    private const val BAR_LEAST = 0.02f     // (a dark patch of the scene can pass for an empty teal bar)
    private const val BAR_LOOKS = 6
    private const val BAR_EVERY = 5
    private const val HET_EVERY = 3
    private const val HET_FIT = 0.78f       // (the real room: 0.78 or more in 259 of 261 pictures; other places in the raid 0.76 at most)

    // What the looks have made out so far. Used on the app's main thread; only `look` runs beside it.
    class Memory {
        private var dial: HetReader.Dial? = null
        private var tries = 0
        private var barred = 0
        private var sighted: Place? = null      // what the last look saw: it counts once the next one sees it too
        private val done = HashMap<Place, Long>()   // the paths whose puzzles are all solved, and when that was
        private var away = 0                    // looks in a row, while at a place, that didn't see it
        private var covered = 0                 // ...and those with the app's window open over the game, counted apart

        // Watch is starting: a new raid
        fun start() { dial = null; done.clear(); again() }

        // Between the puzzles (again): where you are isn't known
        fun again() { tries = 0; barred = 0; sighted = null; away = 0; covered = 0 }

        fun lookFrom(now: Long = 0L) = From(dial, tries, barred, sighted, done.filterValues { now - it < DONE_MS }.keys)

        // Something was seen on the last look: the next one, which tells whether it's really there, needn't wait as long
        val close get() = sighted != null

        // Adds a look: where you are, once it's sure
        fun add(spot: Spot): Place? {
            dial = spot.dial ?: dial
            if (spot.place == null) { tries++; if (spot.bar != Bar.NONE) barred++ else barred = 0 }
            val sure = spot.place != null && spot.place == sighted
            sighted = spot.place
            if (!sure) return null
            away = 0; covered = 0
            if (spot.place in done) done.clear()    // (there again, long after it was done: it's another raid, and everything is still to do)
            return spot.place
        }

        // This path's puzzles are all solved: it isn't looked for again, until you could be in another raid (`now`: milliseconds, any clock)
        fun done(place: Place, now: Long = 0L) { done[place] = now }
        val finished get() = done.size == Place.entries.size

        // While at the Path of Scabaras: did this look of its own Watch see a puzzle? False once you've left. (`covered`: the app's window is open, so
        // it may only be hiding the puzzle: that takes much longer to count as left)
        fun stillAtPuzzle(found: Boolean, covered: Boolean = false) = still(found, covered, PUZZLE_AWAY)

        // The same for the Path of Het (`found`: the room was seen, with its walls up or down). With the health bar on screen it waits longer: you
        // may be mining Het's seal, or it's a boss's. (`seal`: what HetReader.sealHealth read)
        fun stillAtHet(found: Boolean, seal: Float?, covered: Boolean = false) = still(found, covered, if (seal != null) HET_MINING else HET_AWAY)

        private fun still(found: Boolean, hidden: Boolean, most: Int): Boolean {
            if (found) { away = 0; covered = 0 } else if (hidden) covered++ else away++
            return away < most && covered < COVERED_MOST
        }
    }
    private const val PUZZLE_AWAY = 6
    private const val COVERED_MOST = 60
    private const val HET_AWAY = 15
    private const val DONE_MS = 5 * 60_000L
    private const val HET_MINING = 45
}
