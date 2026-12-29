package com.sinat.osrsbubbletool

import java.util.concurrent.Callable
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Path of Het: reads the room from pictures of the screen for the page's Watch: which of the known rooms
// (ToaPuzzles.HET_ROOMS) is on screen, its cracked walls, the fixed mirrors and which way they face (`read`, and the
// quicker `followLook` round the last camera); whether the walls are down; and Het's seal's health. `Memory` adds the
// looks up. Nothing here is Android, so it's tested on the PC with the owner's screenshots and recordings
// (HetReaderTest, HetReplayTest).
//
// How: every pixel is sorted into wall stone (dark slate blue), sandy floor, or something else (statues, mirrors,
// the orbs, which are near black, the player). The game's compass tells which way the camera faces. Then the game's
// camera (Camera) is searched for: it always looks at you, so every spot you could be standing on is tried, at every
// zoom. For each guess, each floor square's middle is looked up on screen, and each room scores how well its walls and
// floor match (+1 a square that matches, -1 one that doesn't, divided by the squares seen). The square just behind a wall
// counts as stone (the wall's top and front cover it); the next one is skipped. From the best guess the camera is then found
// exactly, by the edges of the walls in their real shape (refine), and how well those fit says whether it's that room at all. With
// the exact camera the mirrors are read (readMirrors): where each part of one must be on screen is known from the game's own models.
object HetReader {

    // `cracked`: for each wall of the room (ToaPuzzles.HetRoom.blocks), 1 cracked, 0 smooth, -1 couldn't tell.
    // `fixedMirrors`: the squares (ToaPuzzles.hetSquare) where a fixed mirror stands out on the floor this raid.
    // `unseen`: open floor squares that couldn't be seen (behind a statue or a wall, or off screen), so a fixed mirror
    // could stand there unnoticed. `facing`: which way each fixed mirror faces, where its disc could be made out.
    // `score`: how well the room fits, along its walls' edges (refine): only a room that fits (MIN_FIT) is ever read.
    // `brightness` (the brightness curve's power, 1 at the middle setting, see brightnessCurve) is for the tests.
    class Reading(val room: Int, val score: Float, val cracked: IntArray, val fixedMirrors: List<Int>,
                  val unseen: List<Int> = emptyList(), val camera: Camera? = null,
                  val facing: Map<Int, ToaPuzzles.Facing> = emptyMap(), val focusZoom: Float = 0f,
                  val brightness: Double = 1.0, val plates: Plates? = null)

    // What one look saw on every square: a fixed mirror (`gold`: 1, or 0 if there's none), and whether it could tell (`seen`: 1, or 0)
    class Plates(val gold: FloatArray, val seen: FloatArray)

    // The game's camera: the room's middle on screen (`x`, `y`, in pixels of the full-size picture), how big a square is
    // drawn at the spot the camera looks at, which is you, in the middle of the screen (`zoom`: times its usual width,
    // BASE_SCALE, scaled for the screen's size: it only changes when you zoom), how steeply it looks down (`tilt`: the sine
    // of the angle) and which way it faces (`turn`, an angle). It always stands CAMERA_AWAY squares from you, so how much
    // smaller squares further away look follows from these (Lens).
    class Camera(val x: Float, val y: Float, val zoom: Float, val tilt: Float, val turn: Float) {
        override fun toString() = "%.1f,%.1f,%.3f,%.3f,%.4f".format(x, y, zoom, tilt, turn)
    }

    // The game's compass as a look read it (MixologyLevers.findCompass, from the marks on its rim), and how big the game
    // draws its interface (`size`: screen pixels per game pixel), which the compass is read with
    class Dial(val compass: MixologyLevers.Compass, val size: Double) {
        // the way the camera faces, as Camera.turn: facing west the needle's red half points right (0 degrees)
        val turn get() = Math.toRadians(180 + compass.angle).toFloat()
    }

    // Reads the compass: where it was on the last look, or else anywhere, at a few sizes (it can be read with a size up to
    // a fifth out). Null if it can't be read surely.
    fun findDial(px: LightBoxReader.PixelSource, last: Dial?): Dial? {
        if (last != null) MixologyLevers.findCompass(px, last.size, last.compass)?.let { if (it.exact) return Dial(it, last.size) }
        for (times in DIAL_SIZES) {
            val size = px.height / 1080.0 * DIAL_USUAL * times
            MixologyLevers.findCompass(px, size)?.let { if (it.exact) return Dial(it, size) }
        }
        return null
    }
    private const val DIAL_USUAL = 2.1      // the interface's size on the owner's phone (1080 pixels tall)
    private val DIAL_SIZES = doubleArrayOf(1.0, 1.25, 0.8, 1.55, 0.65)

    // What Watch has made out so far, look by look (the page's Watch; tested on the PC).
    // The fixed mirrors: every look adds which squares it saw one on, and which it saw none on (Plates). A square where more than half
    // of the looks saw one, two at least (PLATE_LOOKS), has a mirror, four at the most, as every layout has four. One look can
    // be wrong, while the camera turns fast: 7 of about 500 were, on eight recordings, and never two the same (December 2026). One
    // seen surely (PLATE_SURE, SURE_LOOKS) stays: fixed mirrors never move. And a square seen bare CLEAR_LOOKS times never gets one.
    // A look that makes out another room is only believed once ROOM_CHANGE_LOOKS looks in a row agree on it. Once the
    // room has settled (`locked`) a full read is only tried when the room stops fitting (a full read from deep in the
    // room, with the camera turned, can be sure of the wrong room several looks in a row: the owner's tries, October
    // 2026).
    // A mirror's facing settles the same way: once two looks agree and no other look has disagreed, it stays.
    // A new layout (after a round, if the seal isn't broken): the walls seen down WALLS_DOWN_LOOKS times clear
    // everything. If that was missed (the camera turned away while you mined), any long gap without seeing the room
    // makes the next looks check the room against what's settled: NEW_LAYOUT_LOOKS looks in a row with a wall cracked
    // that had settled smooth start afresh, which also catches a new layout of the same room (unless no smooth wall
    // became cracked in it).
    class Memory {
        var room = -1
            private set
        var camera: Camera? = null          // the last look's camera, for the next quick look (followLook)
            private set
        var zoom = 0f                       // a square's width on screen at the first look of this layout
            private set
        var dial: Dial? = null              // the game's compass, as last read
            private set
        // the cracked walls (1 cracked, 0 smooth, -1 not known), voted on look by look like the squares: the first
        // look often comes while the walls are still rising and misreads some (the owner's recording of a round)
        val cracked: IntArray? get() = if (room < 0) null else IntArray(ToaPuzzles.HET_ROOMS[room].blocks.size) { i ->
            val smooth = crackVotes[i * 2]; val crack = crackVotes[i * 2 + 1]
            when { crack > smooth -> 1; smooth > crack -> 0; else -> -1 }
        }
        private val crackVotes = IntArray(64)      // each wall's looks that saw it smooth, and cracked
        var looks = 0
            private set
        private val goldSum = FloatArray(N * N)     // each square's gold and how much of it was seen, over all the looks,
        private val seenSum = FloatArray(N * N)
        private val seenLooks = IntArray(N * N)     // ...and how many looks saw it
        private val clear = BooleanArray(N * N)     // seen bare often enough: never a fixed mirror
        private val sure = LinkedHashSet<Int>()     // the fixed mirrors that stay
        private val facingVotes = IntArray(N * N * 4)   // the looks that saw each square's mirror face each way
        private val facingSettled = ByteArray(N * N) { -1 }   // each square's settled facing (-1 not yet)
        private var otherRoom = -1          // another room some looks in a row have made out, and how many
        private var otherLooks = 0

        var downLooks = 0       // looks in a row that saw the walls down
            private set
        var lostLooks = 0       // looks in a row that read nothing, with the walls up
            private set
        var seal = -1f              // Het's seal's health, as last settled (-1: not seen yet)
            private set
        var broken = false          // the seal's health went to nothing: the room is done
            private set
        private var sealLow = 0     // looks in a row that showed it lower
        private var gap = false     // the room went unseen a while (or the walls were down): it may be a new layout
        private var doubtLooks = 0  // looks in a row since then that disagreed with what's settled

        // What one look did
        enum class Outcome { CHANGED, SAME, WALLS_DOWN, CLEARED, LOST }

        // Takes one of Watch's looks (HetReader.watchLook): a reading is added; walls seen down WALLS_DOWN_LOOKS looks in
        // a row clear what was known (the next layout is read afresh, any room); anything else is a lost look
        fun use(look: Look): Outcome {
            look.dial?.let { dial = it }
            // Het's seal losing health: you're mining it, so the walls are down. The layout is forgotten at once, and
            // the next one is read when it rises (if the seal isn't broken)
            // (a drop has to show on two looks in a row: a beam or a hit splash over the bar can misread it once)
            look.seal?.let { now ->
                // the bar shows up as the walls rise: a room read before it was the bare floor fitting a room by chance
                // (the owner's recordings of 26 October 2026, from the doorway before the room started)
                if (seal < 0f && room >= 0) reset()
                if (seal < 0f || !hit(now, seal)) { seal = maxOf(seal, now); sealLow = 0 }
                else if (++sealLow >= 2) {
                    seal = now; sealLow = 0
                    if (now <= SEAL_GONE) broken = true
                    if (room >= 0) { reset(); return Outcome.CLEARED }
                }
            }
            val r = look.reading
            if (r != null && room >= 0 && r.room != room && locked) {
                // another room, read once this one stopped fitting (watchLook): it takes over after ROOM_CHANGE_LOOKS
                // looks in a row (a new layout that rose while the camera was lost), seen at about the zoom this layout
                // was first read at: zoomed in close or out far, part of the room can fit another room well (the owner's
                // recording of 26 October 2026: room 1 read 3 times at 25-28% off while solving room 2, against 7% at most
                // for room 2's own readings)
                if (zoom > 0f && abs(r.focusZoom / zoom - 1) > ROOM_CHANGE_ZOOM) { lostLooks++; return Outcome.LOST }
                if (!otherRoomAgreed(r.room)) { lostLooks++; return Outcome.LOST }
                reset(); downLooks = 0; lostLooks = 0
                add(r)
                return Outcome.CHANGED
            }
            if (r != null) {
                downLooks = 0; lostLooks = 0
                if (gap && room >= 0 && r.room == room) {
                    when (compare(r)) {
                        Compare.DIFFERENT -> {
                            // not added (it may be the old layout misread) until enough looks agree it's a new one
                            if (++doubtLooks < NEW_LAYOUT_LOOKS) return Outcome.SAME
                            reset(); add(r)
                            return Outcome.CHANGED
                        }
                        Compare.SAME -> { gap = false; doubtLooks = 0 }
                        Compare.UNKNOWN -> {}
                    }
                }
                return if (add(r)) Outcome.CHANGED else Outcome.SAME
            }
            if (look.wallsDown) {
                look.camera?.let { camera = it }    // keep following the camera on the bare floor
                gap = true
                // (a lost look in between doesn't start the count again: only seeing the room does)
                if (++downLooks >= WALLS_DOWN_LOOKS && room >= 0) { reset(); return Outcome.CLEARED }
                return Outcome.WALLS_DOWN
            }
            if (++lostLooks >= GAP_LOOKS) gap = true
            return Outcome.LOST
        }

        private enum class Compare { SAME, DIFFERENT, UNKNOWN }

        // Whether a reading of this room is the layout that's settled. Different: a wall settled smooth now cracked (a
        // new layout's walls crack differently; the other way round proves nothing, as you mine cracked walls away, and
        // nor does a settled fixed mirror not seen: from deep in the room or at an angle they're often missed, the
        // owner's recording). The same: the cracks agree and the settled fixed
        // mirrors it could see are in place (one within a square counts).
        private fun compare(r: Reading): Compare {
            var agree = 0; var differ = 0
            cracked?.let { old ->
                for (i in old.indices) {
                    val a = old[i]; val b = r.cracked.getOrElse(i) { -1 }
                    // (only a smooth wall now cracked: cracked walls you've mined away read as smooth)
                    if (a >= 0 && b >= 0) { if (a == b) agree++ else if (a == 0) differ++ }
                }
            }
            for (s in fixed) if (s !in r.unseen && r.fixedMirrors.any { near(it, s) }) agree++
            return when {
                differ >= 1 -> Compare.DIFFERENT
                differ == 0 && agree >= 3 -> Compare.SAME
                else -> Compare.UNKNOWN
            }
        }

        // A new Watch: forgets everything, Het's seal too (a seal broken in an earlier raid this bubble session would
        // otherwise stop the new Watch on its first look)
        fun start() {
            reset()
            seal = -1f; broken = false; sealLow = 0; downLooks = 0; lostLooks = 0; otherRoom = -1; otherLooks = 0
        }

        fun reset() {
            room = -1; camera = null; looks = 0; otherRoom = -1; otherLooks = 0; zoom = 0f; crackVotes.fill(0)
            gap = false; doubtLooks = 0
            goldSum.fill(0f); seenSum.fill(0f); seenLooks.fill(0); clear.fill(false); sure.clear(); fixed = emptyList()
            facingVotes.fill(0); facingSettled.fill(-1)
        }

        // Another room made out (not this one): true once ROOM_CHANGE_LOOKS looks in a row have made it out
        private fun otherRoomAgreed(other: Int): Boolean {
            if (other == otherRoom) otherLooks++ else { otherRoom = other; otherLooks = 1 }
            return otherLooks >= ROOM_CHANGE_LOOKS
        }

        // Adds one look; true if what's settled changed
        private fun add(r: Reading): Boolean {
            if (room >= 0 && r.room != room) {
                if (!otherRoomAgreed(r.room)) return false      // (a settled room: see `use`)
            }
            otherRoom = -1; otherLooks = 0
            if (r.room != room) { reset(); room = r.room; zoom = r.focusZoom }
            camera = r.camera
            looks++
            // (a cracked wall or a fixed mirror's facing can change its mind without anything new settling: the map
            // has to hear about that too)
            val crackedBefore = cracked
            val facingBefore = if (r.facing.isEmpty()) null else facing
            for (i in r.cracked.indices) if (r.cracked[i] >= 0 && i < crackVotes.size / 2) crackVotes[i * 2 + r.cracked[i]]++
            var changed = false
            for ((s, facing) in r.facing) {
                val f = facing.ordinal
                facingVotes[s * 4 + f]++
                val all = (0 until 4).sumOf { facingVotes[s * 4 + it] }
                if (facingSettled[s] < 0 && facingVotes[s * 4 + f] >= 2 && facingVotes[s * 4 + f] == all) {
                    facingSettled[s] = f.toByte(); changed = true
                }
            }
            val unseenBefore = unseen.size
            val plates = r.plates ?: platesOf(r)
            // (a look that fits less well can have everything a square off)
            if (r.score >= PLATE_SCORE) for (s in 0 until N * N) if (inside[s] && !walls[room][s] && plates.seen[s] >= PLATE_SEEN) {
                goldSum[s] += plates.gold[s]; seenSum[s] += plates.seen[s]; seenLooks[s]++
                if (seenLooks[s] >= CLEAR_LOOKS && gold(s) < BARE) clear[s] = true
            }
            val now = mirrors()
            if (now != fixed) { fixed = now; changed = true }
            if (unseen.size != unseenBefore) changed = true
            if (!changed && !cracked.contentEquals(crackedBefore)) changed = true
            if (!changed && facingBefore != null && facing != facingBefore) changed = true
            return changed
        }

        // the room is settled: enough looks have agreed on it (Watch then only follows it)
        val locked get() = looks >= ROOM_CHANGE_LOOKS

        // What the next look needs to know (watchLook), copied: the look is worked on away from the screen while this
        // memory goes on changing
        fun lookFrom() = LookFrom(room, camera, locked, lostLooks, zoom, seal, dial)

        // How gold a square's floor has been on average, of what was seen of it
        private fun gold(s: Int) = if (seenSum[s] <= 0f) 0f else goldSum[s] / seenSum[s]

        // The fixed mirrors made out so far, in order of their squares
        var fixed: List<Int> = emptyList()
            private set

        // ...worked out again after a look: the sure ones, then the most golden squares (never two side by side, nor two
        // behind the caster: that's one mirror seen a square off)
        private fun mirrors(): List<Int> {
            val out = ArrayList(sure)
            for (s in (0 until N * N).filter { seenLooks[it] >= PLATE_LOOKS && !clear[it] && gold(it) >= PLATE_GOLD }
                .sortedByDescending { gold(it) }) {
                if (out.size >= FIXED_MIRRORS) break
                if (out.any { near(it, s) || (behindCaster(it) && behindCaster(s)) }) continue
                out.add(s)
                if (gold(s) >= PLATE_SURE && seenLooks[s] >= SURE_LOOKS) sure.add(s)
            }
            return out.sorted()
        }

        // A reading without plates (made up, for the tests): its mirrors all gold, the squares beside them not seen
        private fun platesOf(r: Reading): Plates {
            val seen = FloatArray(N * N) { s -> if (s in r.unseen || (s !in r.fixedMirrors && r.fixedMirrors.any { near(it, s) })) 0f else 1f }
            return Plates(FloatArray(N * N) { if (it in r.fixedMirrors) 0.9f else 0f }, seen)
        }

        // ...and which way they face: the settled facing, or else the way at least two thirds of the looks saw (else
        // not known: such a mirror is used only as a last resort, facing the way the map shows)
        val facing: Map<Int, ToaPuzzles.Facing> get() = fixed.mapNotNull { s ->
            if (facingSettled[s] >= 0) return@mapNotNull s to ToaPuzzles.Facing.entries[facingSettled[s].toInt()]
            val votes = (0 until 4).map { facingVotes[s * 4 + it] }
            val best = votes.indices.maxByOrNull { votes[it] }!!
            if (votes[best] > 0 && votes[best] * 3 >= votes.sum() * 2) s to ToaPuzzles.Facing.entries[best] else null
        }.toMap()
        // The open squares not known yet: seen fewer than twice (behind the caster three times), or gold, but not made out as
        // a mirror (yet: after KNOWN_LOOKS looks it's something else, a statue's trim say)
        val unseen: List<Int> get() = if (room < 0) emptyList() else (0 until N * N).filter { s ->
            inside[s] && !walls[room][s] && !clear[s] && s !in fixed && (seenLooks[s] < (if (behindCaster(s)) 3 else 2) || (gold(s) >= BARE && seenLooks[s] < KNOWN_LOOKS))
        }
    }

    const val SEAL_DROP = 0.05f         // a drop in the seal's health this big (out of 1) is a hit (alone, one hit takes about 0.15; a video's blur moves it by 0.04)
    const val SEAL_GONE = 0.01f         // ...and this little left is broken
    // The seal's been hit: its health is well below what it was before, or nothing's left of it
    private fun hit(now: Float, before: Float) = now < before - SEAL_DROP || now <= SEAL_GONE && before > SEAL_GONE
    const val WALLS_DOWN_LOOKS = 4      // looks that must see the walls down (with no look at the room between) before
                                        // Watch forgets the layout
    const val GAP_LOOKS = 3             // lost looks in a row after which the room is checked for a new layout...
    const val NEW_LAYOUT_LOOKS = 3      // ...and the looks in a row that must disagree with it to start afresh
    private const val EMPTY_FIT = 0.88f     // the room with no walls must fit this well (see followLook; the owner's
                                            // recording: 0.92-0.97 with the walls down)...
    private const val EMPTY_MARGIN = 0.08f  // ...and this much better than the room with its walls, which must still
    private const val WALLED_FIT = 0.5f     // fit this well (its floor is right: 0.58-0.67 with the walls down)
    private val NO_WALLS = BooleanArray(N * N)  // the room with its walls down
    private const val DOWN_ZOOM = 0.15f         // how far the bare room's size may be from the first read's
    private const val DOWN_WALL_POINTS = 12     // wall squares that must be on screen to tell the walls are down...
    private const val DOWN_STONE_PERCENT = 20   // ...and the most of them that may still show stone
    const val ROOM_CHANGE_LOOKS = 3     // looks in a row that must agree on another room before Watch believes it...
    private const val ROOM_CHANGE_ZOOM = 0.15f  // ...each with the room's size on screen this close to the first read's
    // How well a room must fit along its walls' edges to be read. On the owner's five recordings the right room fitted 0.7 to 1
    // in 262 of 326 tries (the rest: hardly any wall in view), and another room, or the bare floor, never over 0.62
    // (December 2026; this one limit took the place of six, on how well the squares' middles fitted, each wrong now and then)
    const val MIN_FIT = 0.7f
    private const val WORTH = 0.65f         // the least the squares' middles must fit for the edges to be looked at
    private const val HOPELESS = 0.4f       // a rough look that fits worse than this isn't looked at closer
    private const val MINING = 3f           // you mine Het's seal from this close to the room's middle, in squares
    private const val RUN = 4f              // squares you can run in a second (3.3, and the spot found is a little out)
    private const val ACROSS = 24f          // ...and the furthest you can be from where you were
    private const val FLATTER = 0.25f       // how much a flatter camera counts against a fit (for each 1 of Camera.tilt): nearly
                                            // everyone plays looking down as steeply as it goes, and a little flatter and
                                            // bigger fits nearly as well
    private const val N = ToaPuzzles.HET_SIZE
    private const val BASE_SCALE = 35.5f    // a square's width in pixels where you stand (zoomed out, 1080 tall)
    // The game's own numbers for its camera, the same on every phone: how far it is from you, in squares, and the steepest it
    // looks down (67.3 degrees, as nearly everyone plays). Checked on the plates of five mirrors measured by hand in one picture:
    // they gave 17.04 and 0.9221, to half a pixel (December 2026)
    private const val CAMERA_AWAY = 17.08f
    private const val STEEPEST = 0.9226f
    // The maze walls' shape, from the game's own models: a square wide at the foot, this tall, and this much narrower at the top
    // on every side that has no wall beside it. And how tall the room's outer wall is
    private const val WALL_TALL = 2.25f
    private const val WALL_NARROWS = 0.24f
    private const val OUTER_TALL = 2.4f
    private const val TALLEST = 4.1f        // Het's seal; nothing in the room is taller
    private const val MIN_SEEN = 80         // squares that must be seen (wall or floor) for a guess to count

    private const val CRACK_SHARE = 0.06f  // a wall with more very dark pixels than this is cracked: smooth walls showed
                                            // 0-1% on the owner's screenshots, cracked ones 20% or more
    private const val FLOOR_SHADE = 88.0   // the floor's typical shade at the middle brightness setting (86-92 on the
                                           // owner's 50% screenshots; 64 at the lowest setting, 128 at the highest)
    // The fixed mirrors (see Memory): how well a look must fit to count, how much of a square's floor it must see, how gold it must be
    // on average, over how many looks; when it's sure; and when a square is bare
    private const val PLATE_SCORE = 0.83f
    private const val PLATE_SEEN = 0.35f
    private const val PLATE_GOLD = 0.5f
    private const val PLATE_LOOKS = 2
    private const val PLATE_SURE = 0.6f
    private const val SURE_LOOKS = 4
    private const val BARE = 0.2f
    private const val CLEAR_LOOKS = 4
    private const val KNOWN_LOOKS = 8
    private const val FIXED_MIRRORS = 4
    // where the three mirrors you carry stand when the walls rise, in every room
    private val MIRROR_STARTS = setOf(5 * N + 1, 5 * N + 19, 19 * N + 15)
    // The mirrors, from the game's own models (.scratch/toa-helper/het-mirror-models.md), in squares: the plate's top, how far behind
    // the mirror's middle its plate reaches, and the disc's middle, top and bottom
    private const val PLATE_UP = 0.08f
    private const val DISC_HEIGHT = 2.09f
    private const val DISC_TOP = 2.5f
    private const val DISC_BOTTOM = 1.7f
    private const val BEHIND_PLATE = 0.52f  // the plate reaches this far behind the mirror's middle
    private const val POLE_OUT = 0.29f      // the poles stand 0.41 of a square from the middle, along a diagonal
    // (of 36 points of a plate: how many must be in sight to say anything about a square, and how many gold for a mirror)
    private const val PLATE_POINTS = 6
    private const val PLATE_SOME = 10
    private const val PLATE_FEW = 5         // (or this many, if hardly any of the plate in sight is anything else)
    private const val PLATE_FIT = 0.45f     // how well a plate must fit once lined up (its gold, less the gold round it)
    private const val SAME_PLATE = 0.55f    // two squares claiming plates this close, in squares, claim the same one
    private const val DISC_FIT = 0.6f       // how well a disc must fit, and how much better leaning that way than the other
    private const val DISC_CLEAR = 0.1f
    // (more for a small one: on a screen 720 pixels tall it's a dozen pixels across, on one of 1080 about 25)
    private fun clearly(wide: Float) = maxOf(DISC_CLEAR, 4.5f / wide)
    private const val DISC_LEAST = 0.25f    // ...and the least of one that must be there for a mirror
    private const val DISC_NOT_SEEN = -1f   // (its place isn't in sight)
    private const val DISC_ALONE = 0.8f     // ...and to be sure of it with nothing else in sight
    private const val DISC_ALONE_CLEAR = 0.15f
    private const val DISC_ALONE_CLEARER = 0.4f     // (with neither its glass nor its back to be seen)
    private const val PLATE_HIDDEN = 12     // (a plate with fewer of its 36 points in sight is hidden)
    private const val OTHER: Byte = 0
    private const val STONE: Byte = 1
    private const val SAND: Byte = 2
    // ...and what a point of a mirror shows (Picture.mirrorColour)
    private const val BLANK = 0
    private const val GOLD = 1
    private const val BROWN = 2
    private const val GLASS = 3
    private const val SAND_FLOOR = 4
    private const val OTHER_COLOUR = 5
    private const val DIRTY = 6

    // Whether each square is floor to look at (the room's real floor, less the three statues across the middle),
    // and each room's walls
    private val inside = BooleanArray(N * N) { s ->
        val x = s / N; val y = s % N
        ToaPuzzles.isHetFloor(x, y) && !(x in 6..14 && y in 9..11)
    }
    private val walls = ToaPuzzles.HET_ROOMS.map { r -> BooleanArray(N * N) { r.walls[it] != ToaPuzzles.HET_NO_WALL } }
    // the squares just west of the caster, hidden behind it from the doorway, where every way starts
    private fun behindCaster(s: Int) = s / N in 2..5 && s % N in 9..11
    // two squares side by side or corner to corner (or the same one)
    private fun near(a: Int, b: Int) = abs(a / N - b / N) <= 1 && abs(a % N - b % N) <= 1
    // the squares under the caster and the shielded statue (their slate plinths; Het's seal between them is pale)
    private fun isStatue(s: Int) = (s / N in 6..8 || s / N in 12..14) && s % N in 9..11

    // The camera's sums, worked out once: a point of the floor `f` squares further away than the room's middle and `r` to
    // its right is at (cx + (x - cx + size * r) / d, cy + (y - cy - size * tilt * f) / d) on screen, with d = 1 + far * f
    // and (cx, cy) the middle of the screen
    private class Lens(x: Float, y: Float, zoom: Float, tilt: Float, scale: Float, cx: Float, cy: Float) {
        val flat = sqrt(maxOf(0f, 1 - tilt * tilt))                                  // the cosine of the angle it looks down
        val size = scale * zoom - flat * (cy - y) / (tilt * CAMERA_AWAY)             // a square's width at the room's middle
        val away = CAMERA_AWAY + flat * (cy - y) / (tilt * maxOf(size, 0.01f))       // how far the room's middle is from the camera
        val far = flat / away
        val ok get() = size > 1f && away > 3f       // (else the room's middle would be behind the camera)
        val right = x - cx; val down = y - cy
    }

    // A picture, sorted: each pixel's kind (stone, sand, other) and wall shade, at half size
    // (and the picture itself, with its brightness curve, for the mirrors, which are read at full size)
    // (`power`: the brightness curve's, for the tests)
    private class Picture(val kind: ByteArray, val shade: ByteArray, val w: Int, val h: Int, val k: Float,
                          val px: LightBoxReader.PixelSource, val tone: IntArray, val power: Double) {
        val scale get() = BASE_SCALE * k   // a square's usual width in this picture

        fun isGolden(x: Float, y: Float): Boolean { val c = mirrorColour(x, y); return c == GOLD || c == BROWN }

        // what one pixel of the full-size picture shows of a mirror: GOLD, BROWN (a disc's back, or gold in the shade), GLASS (pale, with a
        // blue-green tint), DIRTY (a dirty one's brown glass: it says a disc is there, not which way it faces), SAND, OTHER, or BLANK (off the picture, blanked out, or lit up white by the beam)
        fun mirrorColour(x: Float, y: Float): Int {
            val ix = floor(x).toInt(); val iy = floor(y).toInt()
            if (ix < 0 || iy < 0 || ix >= px.width || iy >= px.height) return BLANK
            val c = px.rgb(ix, iy)
            if (c and 0xFFFFFF == 0) return BLANK
            val r = tone[c shr 16 and 0xFF]; val g = tone[c shr 8 and 0xFF]; val b = tone[c and 0xFF]
            val lum = 0.3f * r + 0.59f * g + 0.11f * b
            return when {
                lum > 200 -> BLANK
                r >= 50 && b * 100 <= r * 50 && g * 100 >= r * 60 && g * 100 <= r * 88 ->
                    if (r <= 175 && b * 100 >= r * 27 && g * 100 >= r * 65) BROWN else GOLD
                g >= r + 8 && r * 10 >= g * 6 && b >= r - 4 && g >= b - 6 && lum >= 70 -> GLASS
                // (between the back's brown and the floor's: a fifth less green than red, two fifths less blue)
                r in 50..125 && b * 100 >= r * 50 && b * 100 <= r * 66 && g * 100 >= r * 76 && g * 100 <= r * 86 -> DIRTY
                r > b + 15 && r in 85..200 && g >= 75 -> SAND_FLOOR
                else -> OTHER_COLOUR
            }
        }
    }

    private fun kindOf(r: Int, g: Int, b: Int) = when {
        b in 45..115 && b > r + 6 && r < 95 && g < 100 -> STONE
        r > b + 15 && r in 85..200 && g >= 75 -> SAND
        else -> OTHER
    }

    // Where points of the room fall in the full-size picture, for one camera: the camera's sums are worked out once,
    // and no new object is made for each point (the loops below look up thousands; a pair of numbers for each made
    // about 9,000 objects a look). `at` sets x and y; `cell` then gives where that point is in the
    // half-size sorted picture (y * w + x), or -1 if it's off it.
    private class Projection(g: Camera, scale: Float, width: Int, height: Int) {
        private val cx = width / 2f; private val cy = height / 2f
        private val lens = Lens(g.x, g.y, g.zoom, g.tilt, scale, cx, cy)
        private val fx = cos(g.turn); private val fy = sin(g.turn)
        private val tilt = g.tilt
        var x = 0f
            private set
        var y = 0f
            private set

        // the point x, y (in squares), z squares up from the floor
        fun at(px: Float, py: Float, z: Float): Projection {
            val dx = px - 10.5f; val dy = py - 10.5f
            val f = dx * fx + dy * fy
            val r = dx * fy - dy * fx
            val d = maxOf(1 + lens.far * f - z * tilt / lens.away, 0.05f)
            x = cx + (lens.right + lens.size * r) / d
            y = cy + (lens.down - lens.size * (tilt * f + lens.flat * z)) / d
            return this
        }

        fun cell(w: Int, h: Int): Int {
            val ix = floor(x / 2).toInt(); val iy = floor(y / 2).toInt()
            return if (ix < 0 || iy < 0 || ix >= w || iy >= h) -1 else iy * w + ix
        }
    }

    // Sorts every other pixel of a picture into its kind (wall stone, sand, other) and wall shade
    private fun sortPixels(px: LightBoxReader.PixelSource): Picture {
        val k = px.height / 1080f   // pictures from other screen sizes
        val w = px.width / 2; val h = px.height / 2
        // Half size is plenty: every other pixel, sorted
        val power = brightnessPower(px)
        val tone = brightnessCurve(power)
        val kind = ByteArray(w * h)
        // and for telling cracked walls from smooth ones: any wall stone (0 not stone, 1 stone, 2 very dark stone, as
        // in the cracks of a cracked wall)
        val shade = ByteArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val c = px.rgb(x * 2, y * 2)
            val r = tone[c shr 16 and 0xFF]; val g = tone[c shr 8 and 0xFF]; val b = tone[c and 0xFF]
            kind[y * w + x] = kindOf(r, g, b)
            val lum = 0.3f * r + 0.59f * g + 0.11f * b
            if (b > r + 4 && r < 120 && lum < 90) shade[y * w + x] = if (lum < 26) 2 else 1
        }
        return Picture(kind, shade, w, h, k, px, tone, power ?: 1.0)
    }

    // Could this picture be of the Path of Het's room at all? A glance at its colours, for the raid's Watch, before it searches: the room is mostly sand with
    // some of its walls' stone in sight. (In about 500 pictures of it, on two phones: stone 0.028 to 0.204 of the picture, sand 0.065 to 0.434. It rules out
    // about a third of the pictures from the rest of a raid, most of those with another teal health bar among them.)
    fun worthALook(px: LightBoxReader.PixelSource): Boolean {
        val tone = brightnessCurve(brightnessPower(px))
        var all = 0; var stone = 0; var sand = 0
        for (y in 0 until px.height step GLANCE) for (x in 0 until px.width step GLANCE) {
            val c = px.rgb(x, y)
            if (c == 0) continue            // (pure black: the app's own windows, painted over, or what's round a smaller game window)
            all++
            when (kindOf(tone[c shr 16 and 0xFF], tone[c shr 8 and 0xFF], tone[c and 0xFF])) { STONE -> stone++; SAND -> sand++ }
        }
        return stone >= all * 0.014f && stone <= all * 0.28f && sand >= all * 0.045f && sand <= all * 0.55f
    }
    private const val GLANCE = 24           // (every so many pixels each way)

    // `room`: only this room is looked for (Watch, once it knows the room, after a quick look lost it: the camera turned
    // too fast to follow). Null if no room fits.
    // `turn`: the way the camera faces, from the compass (Dial.turn), if it could be read: then only that way is tried.
    // (Without it a room can be taken for one facing another way: turned half round they look much the same, and a part of
    // one fits almost anything.)
    fun read(px: LightBoxReader.PixelSource, room: Int = -1, turn: Float? = null): Reading? {
        val pic = sortPixels(px)
        return read(pic, wideLook(pic, turn), room, turn)
    }

    // A wide look (every other floor square, the camera facing every way round unless the compass was read, shared out
    // between the phone's processor cores), trying every spot you could be standing on
    private fun wideLook(pic: Picture, turn: Float?): Search {
        val turns = if (turn != null) listOf(turn - TURN_STEP, turn, turn + TURN_STEP)
            else steps(0f, 352f, 8f).map { Math.toRadians(it.toDouble()).toFloat() }
        return wideSearch(pic.kind, pic.w, pic.h, pic.scale, SPOTS, turns, if (turn != null) ZOOMS else ZOOMS.filter { it in 0.75f..1.3f },
            listOf(STEEPEST, 0.86f, 0.77f))
    }

    // ...then a closer look around each room's best camera, the likeliest room first (or only `room`, or any but `not`): the one
    // that fits is it. Without the compass (`turn`) it's also tried turned half round, which looks much the same (room 3 fitted 0.78 that way,
    // and 0.98 the right way), and the better one counts
    private fun read(pic: Picture, search: Search, room: Int, turn: Float?, not: Int = -1): Reading? {
        val rooms = if (room >= 0) listOf(room) else walls.indices.filter { it != not }.sortedByDescending { search.best[it] }
        return rooms.firstNotNullOfOrNull { r -> search.bestGuess[r]?.takeIf { search.best[r] >= HOPELESS }?.let { g ->
            val one = closer(pic, r, g)
            val other = if (turn != null || (one != null && one.score >= SPOT_ON)) null
                else turnedRound(pic, one?.camera ?: g)?.let { closer(pic, r, it) }
            if (one == null || (other != null && other.score > one.score)) other else one
        } }
    }

    // The camera that would see the room much the same if it were turned half round
    private fun turnedRound(pic: Picture, g: Camera): Camera? {
        val (x, y) = floorPoint(g, pic.scale, pic.px.width / 2f, pic.px.height / 2f, pic.px) ?: return null
        return lookingAt(N - x, N - y, g.zoom, g.tilt, g.turn + Math.PI.toFloat(), pic.scale, pic.w.toFloat(), pic.h.toFloat())
    }

    // A tilt, and one step flatter and steeper (never steeper than the game allows)
    private fun tilts(tilt: Float, step: Float) = listOf(tilt - step, tilt, tilt + step).map { minOf(it, STEEPEST) }.distinct()

    // How far you can zoom in and out (0.7 to 2.3 times the usual, in steps of a twelfth), and the spots you can stand on: the
    // room's floor, and the way in from the east, where Watch is started
    private val ZOOMS = generateSequence(0.7f) { it * 1.085f }.takeWhile { it < 2.35f }.toList()
    private val SPOTS = (0..23).flatMap { x -> (0 until N).filter { y -> if (x < N) ToaPuzzles.isHetFloor(x, y) else y in 9..11 }.map { y -> x + 0.5f to y + 0.5f } }

    private const val TURN_STEP = 0.05f     // 3 degrees: the compass is read to a degree or two

    // The closer looks at one room, from a rough camera: null if it doesn't fit
    private fun closer(pic: Picture, room: Int, g: Camera): Reading? {
        val search = Search(pic.kind, pic.w, pic.h, pic.scale)
        closeSearch(search, g, pic.k, room)
        if (search.best[room] < WORTH) return null
        return finish(pic, room, search.bestGuess[room]!!)
    }

    // One of Watch's looks: what it read (null if nothing), and if not, whether the walls are down (and where the
    // camera was found then, to keep following it); and how much health Het's seal has left (0-1, null: not on screen).
    // `bareFit`, `walledFit`: how well the room with no walls and with its walls fitted, when followLook lost the room
    // (for the tests). `dial`: the compass, if it could be read.
    class Look(val reading: Reading?, val wallsDown: Boolean, val camera: Camera? = null, val seal: Float? = null,
               val bareFit: Float = 0f, val walledFit: Float = 0f, val dial: Dial? = null)

    // What Watch knew when it took a picture (Memory.lookFrom): the room, the last camera, whether the room is settled,
    // the looks in a row that lost it, a square's width at the first look (`zoom`), Het's seal's health (`seal`) and the
    // compass (`dial`)
    class LookFrom(val room: Int, val camera: Camera?, val locked: Boolean, val lost: Int, val zoom: Float, val seal: Float,
                   val dial: Dial? = null)

    // Watch's look at one picture (on any thread), from what Watch knew when it took it (LookFrom): the quick look
    // round the last camera (which also tells when the walls are down). If that lost it:
    // before the room is settled, any room; after, that room alone searched afresh, and once it hasn't fitted for a
    // couple of looks, any room too (a new layout of another room, risen while the camera was lost). Whether the walls
    // are down is only told round the last camera: searched all round, a bare room fit too many views with the walls
    // up, even pinned by the statues and the zoom (the owner's recordings). `zoom`: a square's width on screen when
    // Watch first read the room (see followLook). `sealBefore`: Het's seal's health as Memory last settled it (-1: not
    // seen): while it's lower now, you're mining the obelisk and the walls are down, so there's nothing to read and the
    // look ends there (a search with the room lost took several seconds on the owner's phone, which made Watch slow to
    // see you mining, the owner's recording of 26 October 2026)
    // `facing`: which way the camera faces, if it's known already (the tests' video, whose compass is too smeared to read)
    fun watchLook(px: LightBoxReader.PixelSource, from: LookFrom, facing: Float? = null): Look {
        val room = from.room; val camera = from.camera; val locked = from.locked; val lost = from.lost
        val zoom = from.zoom; val sealBefore = from.seal
        val seal = sealHealth(px)
        if (seal != null && sealBefore >= 0f && hit(seal, sealBefore)) return Look(null, false, seal = seal)
        val dial = findDial(px, from.dial)
        val turn = facing ?: dial?.turn
        var bare = 0f; var walled = 0f
        val pic = sortPixels(px)
        if (room >= 0 && camera != null) {
            val f = followLook(pic, room, camera, zoom, turn, lost)
            // (with Het's seal's bar on screen, that tells when you're mining, for sure: a bare floor is only believed without)
            if (f.reading != null || (f.wallsDown && seal == null)) return Look(f.reading, f.wallsDown, f.camera, seal, dial = dial)
            bare = f.bareFit; walled = f.walledFit
        }
        fun look(r: Reading?) = Look(r, false, seal = seal, bareFit = bare, walledFit = walled, dial = dial)
        val wide = wideLook(pic, turn)
        if (!locked) return look(read(pic, wide, -1, turn))
        read(pic, wide, room, turn)?.let { return look(it) }
        return look(if (lost >= 2) read(pic, wide, -1, turn, not = room) else null)
    }

    // How much health Het's seal has left (0-1), from its bar at the top left of the game's screen ("Het's Seal",
    // 119 / 119): a teal fill on a dark track, with a paler stretch for a hit just taken (the owner's recording of a
    // round, 26 October 2026: (0, 206, 166), track (0, 31, 31), a hit (0, 150, 119)). The longest run of bar colours
    // across a row of the top left is found; rows with the numbers written over it are left out by taking the row
    // where the run is longest. Null if there's no bar (before the room starts, or another screen).
    fun sealHealth(px: LightBoxReader.PixelSource): Float? {
        val right = px.width * 3 / 10; val bottom = px.height / 5
        var bestRun = 0; var bestFill = 0
        for (y in 0 until bottom step 2) {
            var run = 0; var fill = 0; var gap = 0
            for (x in 0 until right) {
                val c = px.rgb(x, y)
                val r = c shr 16 and 0xFF; val g = c shr 8 and 0xFF; val b = c and 0xFF
                val teal = r <= 70 && g >= 170 && b >= 125
                val bar = teal || (r <= 40 && g in 120..169 && b >= 90) || (r <= 20 && g in 18..55 && b in 18..55 && g >= r + 12)
                if (bar) {
                    run += gap + 1; gap = 0
                    if (teal) fill++
                } else if (run > 0 && gap < 3) {
                    gap++
                } else {
                    if (run > bestRun) { bestRun = run; bestFill = fill }
                    run = 0; fill = 0; gap = 0
                }
            }
            if (run > bestRun) { bestRun = run; bestFill = fill }
        }
        if (bestRun < px.width / 20) return null
        return (bestFill.toFloat() / bestRun).coerceIn(0f, 1f)
    }

    // Whether the room's walls are down, seen with this camera (`g`, the bare room's best, round the last camera): the
    // bare room fits well and
    // clearly better than the room with its walls, which still fits its floor, and enough of the room's wall squares
    // are on screen, nearly all showing floor (with only a wall or two in view, the bare room fits nearly as well with
    // them up)
    private fun wallsDown(pic: Picture, room: Int, g: Camera, bare: Float, walled: Float): Boolean {
        if (bare < EMPTY_FIT || bare - walled < EMPTY_MARGIN || walled < WALLED_FIT) return false
        val (stone, sand) = wallPoints(room, g, pic)
        return stone + sand >= DOWN_WALL_POINTS && stone * 100 < (stone + sand) * DOWN_STONE_PERCENT
    }

    // While watching (the page's Watch): the room is known and the camera was found a moment ago, so only a small
    // search round it is needed (the camera follows you smoothly as you walk), several times quicker than read.
    // `last` is the last Reading's camera. No reading if the room doesn't fit well any more (lost: read it afresh next time).
    // It also tells when the room's walls are down: after the beam reaches the statue the walls and mirrors
    // sink away while you mine the obelisk, and if it isn't destroyed a new layout rises. Round the last camera the
    // room is tried as it is and with no walls at all: the walls are down when the bare one fits well and clearly
    // better (with the walls up, the wall squares show stone). Only round the last camera: searched freely, a bare
    // room fits almost any view, some camera putting only floor on screen (the owner's recording of a whole round,
    // October 2026). While they're down the camera is followed on the bare floor. `firstZoom`: a square's width on screen
    // when the room was first read (0: not known); the bare room must be seen at about that size (squeezed smaller, it
    // fits the bare patches of floor between the walls). `turn`: the way the camera faces now, from the compass, if it
    // could be read: the room is then looked for facing that way, from every spot you can have run to since the
    // last look that read it (`lost` looks before this one didn't).
    fun followLook(px: LightBoxReader.PixelSource, room: Int, last: Camera, firstZoom: Float, turn: Float? = null, lost: Int = 0) =
        followLook(sortPixels(px), room, last, firstZoom, turn, lost)
    private fun followLook(pic: Picture, room: Int, last: Camera, firstZoom: Float, turn: Float?, lost: Int): Look {
        val px = pic.px
        val k = pic.k
        // a rough look first (every other square), then a close one
        fun search() = Search(pic.kind, pic.w, pic.h, BASE_SCALE * k, everyOther = true, rooms = listOf(walls[room], NO_WALLS), statues = true)
        var rough = search()
        val here = floorPoint(last, BASE_SCALE * k, px.width / 2f, px.height / 2f, px)
        if (turn != null && here != null) {
            // everywhere you can have run to in a second, zoomed in or out (the wide look sees to anywhere further away)
            val tilts = listOf(STEEPEST, last.tilt).distinct()
            fun spots(reach: Float) = steps(-reach, reach, 0.8f).flatMap { a -> steps(-reach, reach, 0.8f).map { b -> here.first + a to here.second + b } }
                .filter { (x, y) -> SPOTS.any { (a, b) -> abs(a - x) <= 0.5f && abs(b - y) <= 0.5f } }
            rough.stand(spots(RUN), turn, ZOOMS, tilts)
            if (rough.best[0] >= HOPELESS) rough.bestGuess[0]?.let { g0 -> closer(pic, room, g0)?.let { return Look(it, false) } }
            // not the room: are its walls down? Then you're mining the seal, right beside it in the middle of the room.
            // (Tried only from there, and at about the zoom the room was first read at: close up, or from the sides, a
            // bare room fits any patch of floor.)
            rough = search()
            if (firstZoom > 0f) rough.stand(spots(minOf(RUN * (lost + 1), ACROSS)).filter { (x, y) -> abs(x - 10.5f) <= MINING && abs(y - 10.5f) <= MINING }, turn,
                listOf(0.9f, 1f, 1.1f).map { it * firstZoom / (BASE_SCALE * k) }, tilts)
        } else {
            rough.run(steps(last.x - 40 * k, last.x + 40 * k, 10 * k), steps(last.y - 40 * k, last.y + 40 * k, 10 * k),
                steps(last.turn - 0.07f, last.turn + 0.07f, 0.035f), listOf(last.zoom - 0.05f, last.zoom, last.zoom + 0.05f),
                tilts(last.tilt, 0.04f))
            if (rough.best[0] >= HOPELESS) rough.bestGuess[0]?.let { g0 -> closer(pic, room, g0)?.let { return Look(it, false) } }
        }
        val bare = rough.best[1]; val walled = rough.best[0]
        val g = rough.bestGuess[1]
        val sameZoom = firstZoom <= 0f || g == null || abs(g.zoom * BASE_SCALE * k / firstZoom - 1) <= DOWN_ZOOM
        if (g != null && sameZoom && wallsDown(pic, room, g, bare, walled))
            return Look(null, true, g, bareFit = bare, walledFit = walled)
        return Look(null, false, bareFit = bare, walledFit = walled)
    }

    // The camera that looks at a spot of the room (in squares)
    private fun lookingAt(x: Float, y: Float, zoom: Float, tilt: Float, turn: Float, scale: Float, cx: Float, cy: Float): Camera {
        val dx = 10.5f - x; val dy = 10.5f - y       // the room's middle, from there
        val f = dx * cos(turn) + dy * sin(turn); val r = dx * sin(turn) - dy * cos(turn)
        val size = scale * zoom / (1 + sqrt(maxOf(0f, 1 - tilt * tilt)) * f / CAMERA_AWAY)
        return Camera(cx + size * r, cy - size * tilt * f, zoom, tilt, turn)
    }

    // A closer look round a wide look's camera, which is at most half a square, a few degrees and a step of zoom out
    private fun closeSearch(search: Search, g: Camera, k: Float, room: Int) {
        val near = 0.6f * BASE_SCALE * k * g.zoom
        search.run(steps(g.x - near, g.x + near, near / 2), steps(g.y - near, g.y + near, near / 2),
            steps(g.turn - 0.035f, g.turn + 0.035f, 0.0175f), listOf(0.96f, 1f, 1.04f).map { it * g.zoom },
            tilts(g.tilt, 0.03f), only = room)
    }

    // The rest of a reading, once the room and its camera are found: whether it really fits, cracked walls, the fixed
    // mirrors and the squares that can't be seen
    private fun finish(pic: Picture, room: Int, rough: Camera): Reading? {
        val (g, fit) = refine(pic, room, rough)
        if (fit < MIN_FIT) return null
        val (plates, facing) = readMirrors(room, g, pic)
        val fixed = (0 until N * N).filter { s -> plates.seen[s] > 0f && plates.gold[s] >= PLATE_GOLD }
        val unseen = (0 until N * N).filter { s -> inside[s] && !walls[room][s] && plates.seen[s] <= 0f }
        return Reading(room, fit, readCracks(ToaPuzzles.HET_ROOMS[room], g, pic), fixed, unseen, g, facing,
            g.zoom * pic.scale, pic.power, plates)
    }

    // What the camera can't see of the room: the walls, the statues and seal, the outer wall, and the mirrors found so far, standing
    // between it and a point. Their sizes are from the game's own models.
    private class Sight(room: Int, val fromX: Float, val fromY: Float, val fromUp: Float) {
        private val wall = walls[room]
        private val mirrors = ArrayList<Int>(); private val fixed = ArrayList<Boolean>()
        private fun wallAt(x: Int, y: Int) = x in 0 until N && y in 0 until N && wall[x * N + y]

        fun far(s: Int): Float { val x = s / N + 0.5f - fromX; val y = s % N + 0.5f - fromY; return x * x + y * y }

        // A mirror stands on this square: a fixed one, on its cone, or one to carry, with only its disc in the way
        fun stands(s: Int, isFixed: Boolean) { mirrors.add(s); fixed.add(isFixed) }

        // what hides the point x, y, `up` squares above the floor: NOTHING, A_WALL (it may be inside one), or SOMETHING else
        fun hides(x: Float, y: Float, up: Float): Int {
            val dx = fromX - x; val dy = fromY - y
            val dist = sqrt(dx * dx + dy * dy)
            if (dist < 0.5f) return NOTHING
            val rise = (fromUp - up) / dist
            var t = 0.02f
            while (t < dist) {
                val h = up + rise * t
                if (h >= TALLEST) return NOTHING
                val qx = x + dx / dist * t; val qy = y + dy / dist * t
                val ix = floor(qx).toInt(); val iy = floor(qy).toInt()
                if (h < WALL_TALL && wallAt(ix, iy)) {
                    val narrow = WALL_NARROWS * h / WALL_TALL
                    val a = qx - ix; val b = qy - iy
                    if ((a >= narrow || wallAt(ix - 1, iy)) && (a <= 1 - narrow || wallAt(ix + 1, iy)) &&
                        (b >= narrow || wallAt(ix, iy - 1)) && (b <= 1 - narrow || wallAt(ix, iy + 1))) return A_WALL
                }
                if (h < OUTER_TALL && !ToaPuzzles.isHetFloor(ix, iy) && iy !in 9..11) return SOMETHING
                val side = abs(qy - 10.5f)
                if (side < 1.05f && qx in 6f..15f) {
                    val caster = qx - 7.5f; val seal = abs(qx - 10.5f); val shielded = abs(qx - 13.5f)
                    if (h < 0.5f) return SOMETHING          // their plinths
                    if (maxOf(seal, side) < (if (h < 1) 0.85f else 0.5f)) return SOMETHING
                    if (h < 3 && maxOf(shielded, side) < (if (h < 2.5f) 0.85f else 0.4f)) return SOMETHING
                    if (h < 3.4f && abs(caster) < 0.45f && side < (if (h < 2) 0.42f else if (h < 2.5f) 0.52f else if (h < 3) 0.39f else 0.2f)) return SOMETHING
                    if (h in 1.5f..2.5f && caster in -1.25f..0f && side < 0.25f) return SOMETHING   // (the caster holds an orb out to the west)
                }
                if (h < DISC_TOP) for (i in mirrors.indices) {
                    val m = mirrors[i]
                    val a = qx - m / N - 0.5f; val b = qy - m % N - 0.5f
                    val r = when { h > DISC_BOTTOM -> 0.42f; !fixed[i] -> 0f; h < 0.45f -> 0.42f; h < 0.9f -> 0.28f; else -> 0.42f }
                    if (a * a + b * b < r * r) return SOMETHING
                }
                t += 0.1f
            }
            return NOTHING
        }
    }
    private const val NOTHING = 0
    private const val A_WALL = 1
    private const val SOMETHING = 2

    private fun sight(room: Int, g: Camera, pic: Picture): Sight? {
        val you = floorPoint(g, pic.scale, pic.px.width / 2f, pic.px.height / 2f, pic.px) ?: return null
        val back = CAMERA_AWAY * sqrt(maxOf(0f, 1 - g.tilt * g.tilt))
        return Sight(room, you.first - cos(g.turn) * back, you.second - sin(g.turn) * back, CAMERA_AWAY * g.tilt)
    }

    // The exact camera, once the room is known. The searches above look only at each square's middle, and take it that a
    // wall hides the square behind it: that leaves the floor up to a square out of place, and a mirror on the wrong square. Here
    // the points along the walls' edges are looked at (EDGE_POINTS to a square each way), and which of them a wall hides
    // follows from its real shape and where the camera is: 0.7 of a square of floor behind a wall near you, 2 far away.
    // The camera is nudged (where you stand, the zoom, the tilt, the turn) as long as that makes more of the points
    // fit, in smaller and smaller steps; with the better camera the points are worked out once more. It also gives how well
    // the room fits then (1: every point; MIN_FIT).
    private fun refine(pic: Picture, room: Int, g: Camera): Pair<Camera, Float> {
        var best = nudge(pic, room, g)
        if (best.second >= SPOT_ON || best.second < NEARLY) return best
        // it may have settled beside the right spot: tried again from half a square to each side
        val you = floorPoint(best.first, pic.scale, pic.px.width / 2f, pic.px.height / 2f, pic.px) ?: return best
        for (dx in WAYS) for (dy in WAYS) {
            val from = lookingAt(you.first + dx * 0.4f, you.second + dy * 0.4f, best.first.zoom, best.first.tilt, best.first.turn, pic.scale, pic.w.toFloat(), pic.h.toFloat())
            val other = nudge(pic, room, from)
            if (other.second > best.second) best = other
            if (best.second >= SPOT_ON) break
        }
        return best
    }
    private const val SPOT_ON = 0.96f       // a fit this good is the right spot...
    private const val NEARLY = 0.5f         // ...and one this bad isn't near it

    private fun nudge(pic: Picture, room: Int, g: Camera): Pair<Camera, Float> {
        val kind = pic.kind; val w = pic.w; val h = pic.h; val scale = pic.scale
        val mx = w.toFloat(); val my = h.toFloat()      // (the middle of the full-size picture)
        var best = g; var fit = -9f
        for (round in 0..1) {
            val edge = edges(room, best, pic) ?: return best to -9f
            // (Projection's sums, written out here: this runs for thousands of points on hundreds of cameras)
            var enough = MIN_SEEN * 3; var saw = 0
            fun score(c: Camera): Float {
                val cf = cos(c.turn); val sf = sin(c.turn)
                val lens = Lens(c.x, c.y, c.zoom, c.tilt, scale, mx, my)
                if (!lens.ok) return -9f
                val s = lens.size
                var sum = 0; var seen = 0
                for (i in edge.x.indices) {
                    val dx = edge.x[i]; val dy = edge.y[i]
                    val f = dx * cf + dy * sf; val r = dx * sf - dy * cf
                    val d = 1 + lens.far * f
                    if (d < 0.05f) continue
                    val ix = floor((mx + (lens.right + s * r) / d) / 2).toInt(); val iy = floor((my + (lens.down - s * c.tilt * f) / d) / 2).toInt()
                    if (ix < 0 || iy < 0 || ix >= w || iy >= h) continue
                    val kd = kind[iy * w + ix]
                    if (kd == OTHER) continue
                    seen++
                    if ((kd == STONE) == edge.wall[i]) sum++ else sum--
                }
                saw = seen
                return if (seen < enough) -9f else sum.toFloat() / seen - FLATTER * (STEEPEST - c.tilt)
            }
            val you = floorPoint(best, scale, mx, my, pic.px) ?: return best to -9f
            // (x, y where you stand, zoom, tilt, turn)
            val at = floatArrayOf(you.first, you.second, best.zoom, best.tilt, best.turn)
            fun camera(p: FloatArray) = lookingAt(p[0], p[1], p[2], minOf(p[3], STEEPEST), p[4], scale, mx, my)
            var bestScore = score(camera(at))
            enough = maxOf(enough, saw * 4 / 5)     // (it mustn't drift to where little of the room shows)
            val start = at.clone()
            fun near(p: FloatArray) = p.indices.all { abs(p[it] - start[it]) <= NUDGE_MOST * NUDGES[it] }
            var step = if (round == 0) 1f else 0.5f
            while (step > 0.06f) {
                val before = at.clone(); val beforeScore = bestScore
                for (i in at.indices) for (way in WAYS) {
                    val old = at[i]
                    at[i] = old + way * step * NUDGES[i]
                    val sc = if (near(at)) score(camera(at)) else -9f
                    if (sc > bestScore) { bestScore = sc; break }
                    at[i] = old
                }
                if (bestScore <= beforeScore) { step /= 2; continue }
                // the same way once more, as long as it helps
                while (true) {
                    val on = FloatArray(at.size) { 2 * at[it] - before[it] }
                    val sc = if (near(on)) score(camera(on)) else -9f
                    if (sc <= bestScore) break
                    at.copyInto(before); on.copyInto(at); bestScore = sc
                }
            }
            best = camera(at); fit = bestScore
        }
        return best to fit
    }
    private val NUDGES = floatArrayOf(0.2f, 0.2f, 0.02f, 0.015f, 0.012f)
    private val WAYS = floatArrayOf(1f, -1f)
    private const val NUDGE_MOST = 5f       // (a square, a tenth of the zoom, 4 degrees)
    private const val EDGE_POINTS = 5       // points to a square, each way

    // The points of the floor near the walls' edges as this camera sees them (from the room's middle, in squares), and whether
    // there's wall to be seen there or floor
    private class Edges(val x: FloatArray, val y: FloatArray, val wall: BooleanArray)
    private fun edges(room: Int, g: Camera, pic: Picture): Edges? {
        val sight = sight(room, g, pic) ?: return null
        val n = N * EDGE_POINTS
        val looks = ByteArray(n * n)        // 0 not looked at, 1 floor, 2 wall
        for (i in 0 until n) for (j in 0 until n) {
            if (!inside[i / EDGE_POINTS * N + j / EDGE_POINTS]) continue
            looks[i * n + j] = when (sight.hides((i + 0.5f) / EDGE_POINTS, (j + 0.5f) / EDGE_POINTS, 0f)) { NOTHING -> 1; A_WALL -> 2; else -> 0 }
        }
        val keep = IntArray(n * n); var count = 0
        for (i in 0 until n) for (j in 0 until n) {
            val here = looks[i * n + j].toInt()
            if (here == 0) continue
            val other = (3 - here).toByte()
            for (k in 1..3) if ((i + k < n && looks[(i + k) * n + j] == other) || (i - k >= 0 && looks[(i - k) * n + j] == other) ||
                (j + k < n && looks[i * n + j + k] == other) || (j - k >= 0 && looks[i * n + j - k] == other)) { keep[count++] = i * n + j; break }
        }
        return Edges(FloatArray(count) { (keep[it] / n + 0.5f) / EDGE_POINTS - 10.5f }, FloatArray(count) { (keep[it] % n + 0.5f) / EDGE_POINTS - 10.5f },
            BooleanArray(count) { looks[keep[it]].toInt() == 2 })
    }

    // The mirrors. Every one stands on a square gold plate, nearly as big as its square. A fixed one has a gold body on it; the ones
    // you carry hang between two thin poles, taller than anything on a fixed one. All their sizes are from the game's own models.
    //  1. Every square whose plate shows some gold is a place a mirror could be. The camera can still be a tenth or two of a square
    //     out, too much for a thin disc, so each is lined up with its own plate: moved about a little until the plate is as gold as
    //     it gets, and the floor in front of it and beside it isn't.
    //  2. The best ones first; another square claiming the same plate says nothing.
    //  3. From the nearest to you to the furthest: a mirror covers what's behind it (from the doorway, a whole square and more),
    //     and one whose plate is only seen where another stands in front of it says nothing.
    //  4. Its poles and its body tell a fixed one from one you carry. The three squares where the ones you carry start never have
    //     a fixed one.
    //  5. A fixed one's disc is looked for where it must be, leaning one way or the other, and showing its glass or its brown back:
    //     that gives the way it faces (seen edge on it doesn't show; that look then says nothing about it).
    //  6. Where the caster or a wall hides a plate, the disc often shows above it. That's enough if it's there without a doubt.
    private fun readMirrors(room: Int, g: Camera, pic: Picture): Pair<Plates, Map<Int, ToaPuzzles.Facing>> {
        val out = Plates(FloatArray(N * N), FloatArray(N * N))
        val facing = HashMap<Int, ToaPuzzles.Facing>()
        val sight = sight(room, g, pic) ?: return out to facing
        val view = View(pic, Projection(g, pic.scale, pic.px.width, pic.px.height), sight, g.turn)
        val found = ArrayList<Stand>(); val hidden = ArrayList<Int>()
        for (s in 0 until N * N) {
            if (!inside[s] || walls[room][s]) continue
            var gold = 0; var seen = 0; var all = 0
            view.stand = Stand(s, 0f, 0f, 0f, 0f, 0f)
            view.plate { c, _ -> if (c != BLANK) all++; if (c == GOLD || c == BROWN) gold++; if (c != OTHER_COLOUR && c != BLANK) seen++ }
            if (all < PLATE_HIDDEN) hidden.add(s)
            if (gold >= PLATE_SOME || (gold >= PLATE_FEW && gold * 10 >= all * 7)) { lineUp(view, s)?.let { found.add(it) }; continue }
            if (seen >= PLATE_POINTS && gold * 5 < seen) out.seen[s] = 1f
        }
        found.sortByDescending { it.score }
        val kept = ArrayList<Stand>()
        for (f in found) if (kept.none { abs(it.x - f.x) + abs(it.y - f.y) < SAME_PLATE * f.wide }) kept.add(f)
        kept.sortBy { sight.far(it.s) }
        for (m in kept) {
            view.stand = m
            var seen = 0
            view.plate { c, _ -> if (c == GOLD || c == BROWN) seen++ }
            if (seen < PLATE_FEW) continue
            var fixed: Boolean? = false; var disc: Disc? = null
            if (m.s !in MIRROR_STARTS) {
                // (its disc must be there too, if that's in sight: gold on the floor alone may be the body of a nearer mirror whose own
                // plate is covered, by the bar over Het's seal say)
                disc = disc(view)
                if (disc.score > DISC_NOT_SEEN && disc.score < DISC_LEAST) continue
                fixed = isFixed(view)
            }
            if (fixed != null) out.seen[m.s] = 1f
            if (fixed == true) { out.gold[m.s] = 1f; disc?.takeIf { it.score >= DISC_FIT && it.clear >= clearly(m.wide) }?.facing?.let { facing[m.s] = it } }
            sight.stands(m.s, fixed == true)      // (only now, or it would stand in its own way)
        }
        // the ones whose plate is hidden, by their disc, the surest first: not beside a mirror found, nor where that mirror's own
        // disc is on the screen
        val alone = ArrayList<Pair<Stand, Disc>>()
        for (s in hidden) if (out.seen[s] == 0f && s !in MIRROR_STARTS) discAlone(view, s)?.let { alone.add(it) }
        for ((m, d) in alone.sortedByDescending { it.second.score }) {
            if (kept.any { near(it.s, m.s) || abs(it.discX - m.discX) + abs(it.discY - m.discY) < 0.8f * m.wide }) continue
            view.stand = m
            if (isFixed(view) != true) continue
            kept.add(m)
            out.seen[m.s] = 1f; out.gold[m.s] = 1f; d.facing?.let { facing[m.s] = it }
        }
        return out to facing
    }

    // A mirror's place: its square, how well its plate fits, how far the picture has it from where the camera says (`moveX`,
    // `moveY`, in pixels), where the plate's middle is on screen, how wide a square is there, and where the disc's middle is
    private class Stand(val s: Int, val score: Float, val moveX: Float, val moveY: Float, val x: Float, val y: Float, val wide: Float = 1f,
                        val discX: Float = 0f, val discY: Float = 0f)

    // Looks up points of one mirror in the picture: `at` gives the colour of a point so far east and north of its square's
    // middle, and so far up, moved as its plate was found to be (`stand`); BLANK if something stands in front of it
    private class View(val pic: Picture, val screen: Projection, val sight: Sight, turn: Float) {
        var stand = Stand(0, 0f, 0f, 0f, 0f, 0f)
        val awayX = cos(turn); val awayY = sin(turn)            // away from you, and to the right, on the floor
        val rightX = awayY; val rightY = -awayX
        val x get() = stand.s / N + 0.5f
        val y get() = stand.s % N + 0.5f

        fun at(east: Float, north: Float, up: Float, near: Float = 0f): Int {
            val px = x + east; val py = y + north
            if (sight.hides(px, py, up) != NOTHING) return BLANK
            screen.at(px, py, up)
            val c = pic.mirrorColour(screen.x + stand.moveX, screen.y + stand.moveY)
            if (near == 0f || c == GOLD || c == BROWN) return c
            // (a thin pole: a pixel or two to the sides will do)
            for (d in WAYS) { val c2 = pic.mirrorColour(screen.x + stand.moveX + d * near, screen.y + stand.moveY); if (c2 == GOLD || c2 == BROWN) return c2 }
            return c
        }

        // every point of the plate that's in sight
        inline fun plate(look: (Int, Int) -> Unit) {
            for (i in 0 until 36) look(at((i / 6) * 0.16f - 0.4f, (i % 6) * 0.16f - 0.4f, PLATE_UP), i)
        }
    }

    // Lines a square's mirror up with its plate, up to a quarter of a square each way; null if there's no plate like that
    private fun lineUp(view: View, s: Int): Stand? {
        val screen = view.screen; val pic = view.pic
        view.stand = Stand(s, 0f, 0f, 0f, 0f, 0f)
        val x = view.x; val y = view.y
        // where its points are in the picture: the plate's, then the floor beside it and in front of it
        val px = FloatArray(49); val py = FloatArray(49); var n = 0
        fun add(east: Float, north: Float, up: Float) {
            if (view.sight.hides(x + east, y + north, up) != NOTHING) return
            screen.at(x + east, y + north, up); px[n] = screen.x; py[n] = screen.y; n++
        }
        for (i in 0 until 36) add((i / 6) * 0.16f - 0.4f, (i % 6) * 0.16f - 0.4f, PLATE_UP)
        val plate = n
        if (plate < PLATE_FEW) return null
        for (side in WAYS) for (i in 0..3) { val a = 0.2f * i - 0.4f; add(view.rightX * side * 0.6f + view.awayX * a, view.rightY * side * 0.6f + view.awayY * a, 0f) }
        for (i in 0..4) { val a = 0.2f * i - 0.4f; add(view.rightX * a - view.awayX * 0.62f, view.rightY * a - view.awayY * 0.62f, 0f) }
        val left = screen.at(x - view.rightX / 2, y - view.rightY / 2, 0f).x
        val wide = maxOf(8f, abs(screen.at(x + view.rightX / 2, y + view.rightY / 2, 0f).x - left))
        var best = 0f; var bestX = 0f; var bestY = 0f
        for (i in -4..4) for (j in -4..4) {
            val mx = i * 0.06f * wide; val my = j * 0.06f * wide
            var gold = 0; var round = 0
            for (k in 0 until n) {
                val c = pic.mirrorColour(px[k] + mx, py[k] + my)
                if (c != GOLD && c != BROWN) continue
                if (k >= plate) round++ else gold++
            }
            val score = gold.toFloat() / plate - (if (n > plate) 0.7f * round / (n - plate) else 0f) - 0.0054f * (i * i + j * j)
            if (gold * 10 >= plate * 7 && score > best) { best = score; bestX = mx; bestY = my }
        }
        if (best < PLATE_FIT) return null
        val high = screen.at(x, y, DISC_HEIGHT); val discX = high.x; val discY = high.y
        screen.at(x, y, 0f)
        return Stand(s, best, bestX, bestY, screen.x + bestX, screen.y + bestY, wide, discX + bestX, discY + bestY)
    }

    // The mirror on a square whose plate is hidden, if its disc shows there without a doubt: moved about a little until it fits best
    private fun discAlone(view: View, s: Int): Pair<Stand, Disc>? {
        val screen = view.screen
        view.stand = Stand(s, 0f, 0f, 0f, 0f, 0f)
        val x = view.x; val y = view.y
        val left = screen.at(x - view.rightX / 2, y - view.rightY / 2, DISC_HEIGHT).x
        val wide = maxOf(8f, abs(screen.at(x + view.rightX / 2, y + view.rightY / 2, DISC_HEIGHT).x - left))
        val high = screen.at(x, y, DISC_HEIGHT); val discX = high.x; val discY = high.y
        // (a quick check first: most hidden squares have no disc anywhere near)
        if ((0..8).none { i -> isDisc(view.pic.mirrorColour(discX + (i / 3 - 1) * 0.15f * wide, discY + (i % 3 - 1) * 0.15f * wide)) }) return null
        var best: Pair<Stand, Disc>? = null; var faced: Disc? = null
        for (i in -3..3) for (j in -3..3) {
            val moveX = i * 0.05f * wide; val moveY = j * 0.05f * wide
            view.stand = Stand(s, 0f, moveX, moveY, 0f, 0f, wide, discX + moveX, discY + moveY)
            val d = disc(view)
            if (d.score >= DISC_ALONE && d.clear >= (if (d.facing != null) DISC_ALONE_CLEAR else DISC_ALONE_CLEARER) && d.score > (best?.second?.score ?: 0f))
                best = view.stand to d
            if (d.facing != null && d.score >= DISC_FIT && d.clear >= clearly(wide) && d.score > (faced?.score ?: 0f)) faced = d
        }
        // (which side of it shows can be plain a hair's breadth from where it fits best)
        best?.let { (m, d) -> if (d.facing == null) return m to Disc(d.score, d.clear, faced?.facing) }
        return best
    }
    private fun isDisc(c: Int) = c == GOLD || c == BROWN || c == GLASS || c == DIRTY

    // Whether the mirror is a fixed one (null: can't tell)
    private fun isFixed(view: View): Boolean? {
        // its body fills the middle of its square with bright gold (the game marks the square you've tapped with an orange line
        // round it, and plain brown inside)
        var bright = 0; var middle = 0; var allBright = 0; var all = 0
        view.plate { c, i ->
            if (c != BLANK) {
                all++; if (c == GOLD) allBright++
                if (i / 6 in 1..4 && i % 6 in 1..4) { middle++; if (c == GOLD) bright++ }
            }
        }
        if (if (middle >= 4) bright * 3 < middle * 2 else allBright * 2 < all) return false
        val slant = sqrt(view.sight.far(view.stand.s)) / view.sight.fromUp
        // the two poles, along one of the square's diagonals, above the disc. Both have to show: one of the spots alone often
        // falls on a fixed mirror's own disc. (They're thin, and high up, where the camera being a little out shows most: so
        // they may be a little to any side, both the same)
        var poles = 0f; var inSight = true
        val pic = view.pic; val step = 0.05f * view.stand.wide
        val px = FloatArray(14); val py = FloatArray(14)
        for (way in WAYS) {
            var n = 0; var first = 0
            for (side in WAYS) for (k in 0..6) {
                val east = side * POLE_OUT; val north = side * way * POLE_OUT; val up = 2.55f + 0.06f * k
                if (view.at(east, north, up) == BLANK) continue
                view.screen.at(view.x + east, view.y + north, up)
                px[n] = view.screen.x + view.stand.moveX; py[n] = view.screen.y + view.stand.moveY; n++
                if (side == WAYS[0]) first++
            }
            if (first < 5 || n - first < 5) { inSight = false; continue }
            for (i in -3..3) for (j in -3..3) {
                var one = 0; var two = 0
                for (k in 0 until n) if (pic.isGolden(px[k] + i * step, py[k] + j * step)) { if (k < first) one++ else two++ }
                poles = maxOf(poles, minOf(one.toFloat() / first, two.toFloat() / (n - first)))
            }
        }
        // Where they'd be in plain view, no poles means a fixed one (measured on 1,200 looks at mirrors, December 2026: only about 10
        // of 460 to carry showed so little). Poles mean one to carry when you look down on it, with only floor behind them (149
        // of 155, against 1 of 187 fixed ones); from further off the outer wall's gold edge is often behind them.
        if (inSight && poles <= 0.25f) return true
        if (inSight && slant < 0.7f && poles >= 0.6f) return false
        // the body, up its middle, as far as what's behind it isn't its own plate (from close by, looking down on it, it is)
        var gold = 0; all = 0
        for (k in 0..7) for (side in -1..1) {
            if ((0.7f + 0.07f * k) * slant < BEHIND_PLATE) continue
            val c = view.at(view.rightX * side * 0.1f, view.rightY * side * 0.1f, 0.7f + 0.07f * k)
            if (c == BLANK) continue
            all++; if (c == GOLD || c == BROWN) gold++
        }
        // (0.55 or more on four fixed ones in five, and on 7 of 460 to carry)
        val body = if (all < 6) return null else gold.toFloat() / all
        return if (body >= 0.7f || (body >= 0.55f && poles < 0.6f)) true
            else if (body < 0.3f || (body < 0.45f && poles >= 0.6f)) false else null
    }

    // How well a disc fits at a mirror's place, leaning the way it fits best, how much better that is than leaning the other way, and
    // which way it faces then (null: neither glass nor its brown back shows). The facing was right on all but 2 of 314 looks at
    // mirrors whose facings are known
    private class Disc(val score: Float, val clear: Float, val facing: ToaPuzzles.Facing?)
    private fun disc(view: View): Disc {
        val sight = view.sight
        var best = DISC_NOT_SEEN; var next = DISC_NOT_SEEN; var facing: ToaPuzzles.Facing? = null
        for (first in arrayOf(ToaPuzzles.Facing.NORTH_EAST, ToaPuzzles.Facing.SOUTH_EAST)) {
            // the way it would face, and the line its disc stands along
            val nx = 0.7071f; val ny = if (first == ToaPuzzles.Facing.NORTH_EAST) 0.7071f else -0.7071f
            var on = 0; var all = 0; var glass = 0; var brown = 0; var middle = 0; var round = 0; var roundAll = 0
            // (its middle, its rim, and just outside it but for the bottom, where its stand is)
            for (ring in 0..3) for (k in 0 until 16) {
                if (ring == 0 && k % 2 == 1) continue
                val r = when (ring) { 0 -> 0.1f; 1 -> 0.2f; 2 -> 0.33f; else -> 0.5f }
                val along = r * cos(k * 0.3927f); val up = r * sin(k * 0.3927f)
                if (ring == 3 && up < -0.25f) continue
                val c = view.at(-ny * along, nx * along, DISC_HEIGHT + up)
                if (c == BLANK) continue
                val disc = isDisc(c)
                if (ring == 3) { roundAll++; if (disc) round++; continue }
                all++; if (disc) on++
                if (ring < 2) { middle++; if (c == GLASS) glass++ else if (c == BROWN) brown++ }
            }
            if (middle < 8 || all - middle < 6) continue
            val score = on.toFloat() / all - 0.5f * (if (roundAll >= 4) round.toFloat() / roundAll else 0.3f)
            if (score <= best) { next = maxOf(next, score); continue }
            next = best; best = score
            val towardsYou = nx * (sight.fromX - view.x) + ny * (sight.fromY - view.y) > 0
            facing = when {
                glass * 100 >= middle * 12 && glass * 10 > brown * 8 -> if (towardsYou) first else first.opposite
                brown * 10 >= middle * 4 && glass * 20 < middle -> if (towardsYou) first.opposite else first
                else -> null
            }
        }
        return Disc(best, best - maxOf(next, 0f), facing)
    }
    private val ToaPuzzles.Facing.opposite get() = ToaPuzzles.Facing.entries[(ordinal + 2) % 4]

    // Of the middles of the room's wall squares, a square up (on the wall's face or top): how many show stone, and how many sandy
    // floor (with the walls down)
    private fun wallPoints(room: Int, g: Camera, pic: Picture): Pair<Int, Int> {
        val screen = Projection(g, pic.scale, pic.px.width, pic.px.height)
        var stone = 0; var sand = 0
        for (s in 0 until N * N) {
            if (!walls[room][s] || !inside[s]) continue
            val i = screen.at(s / N + 0.5f, s % N + 0.5f, 1f).cell(pic.w, pic.h)
            if (i < 0) continue
            when (pic.kind[i]) { STONE -> stone++; SAND -> sand++ }
        }
        return stone to sand
    }

    // The point of the floor under a point of the full-size picture (the camera's sums run backwards)
    private fun floorPoint(g: Camera, scale: Float, sx: Float, sy: Float, px: LightBoxReader.PixelSource): Pair<Float, Float>? {
        val cx = px.width / 2f; val cy = px.height / 2f
        val lens = Lens(g.x, g.y, g.zoom, g.tilt, scale, cx, cy)
        val below = (sy - cy) * lens.far + lens.size * g.tilt
        if (!lens.ok || below <= 0) return null
        val f = (lens.down - (sy - cy)) / below
        val r = ((sx - cx) * (1 + lens.far * f) - lens.right) / lens.size
        val fx = cos(g.turn); val fy = sin(g.turn)
        return (10.5f + f * fx + r * fy) to (10.5f + f * fy - r * fx)
    }

    // Each wall of the room, cracked or smooth: points all through the wall (27 to a square: across it, and from
    // near the floor to near its top) are looked up in the picture, and a wall whose stone is more than CRACK_SHARE
    // very dark is cracked (the cracks are near black; smooth walls have none that dark)
    private fun readCracks(room: ToaPuzzles.HetRoom, g: Camera, pic: Picture): IntArray {
        val screen = Projection(g, pic.scale, pic.px.width, pic.px.height)
        return IntArray(room.blocks.size) { i ->
            val r = room.blocks[i]
            var stone = 0; var dark = 0
            for (x in r[0]..r[1]) for (y in r[2]..r[3]) {
                if (!ToaPuzzles.isHetFloor(x, y)) continue
                for (u in 1..3) for (v in 1..3) for (z in 1..3) {
                    val c = screen.at(x + u * 0.25f, y + v * 0.25f, z * 0.4f).cell(pic.w, pic.h)
                    if (c < 0) continue
                    when (pic.shade[c].toInt()) { 1 -> stone++; 2 -> { stone++; dark++ } }
                }
            }
            when {
                stone < 15 -> -1
                dark > stone * CRACK_SHARE -> 1
                else -> 0
            }
        }
    }

    // The game's brightness setting bends every colour along one curve (colour = 255 * (colour / 255) ^ power: the
    // owner's screenshots at the lowest, middle and highest setting fit it exactly, power 0.74 and 1.55). The colours
    // above were picked at the middle setting, so the picture is bent back to it: the sandy floor in the middle of the
    // screen (warm pixels: redder than blue) has a typical shade of FLOOR_SHADE at the middle setting. Which pixels look
    // warm shifts a little as the curve squashes the colours together, so the curve is found in a few rounds: bend,
    // measure the floor again, adjust (it lands within 0.005 of the true power). A table: colour in -> colour as at
    // the middle setting.
    // (The power, or null if there isn't enough floor to tell)
    private fun brightnessPower(px: LightBoxReader.PixelSource): Double? {
        val ys = px.height / 10 until px.height * 9 / 10 step 4
        val xs = px.width / 4 until px.width * 72 / 100 step 4
        val samples = IntArray(ys.count() * xs.count())
        var n = 0
        for (y in ys) for (x in xs) samples[n++] = px.rgb(x, y)
        val count = IntArray(256)
        var power = 1.0
        repeat(5) {
            val bend = IntArray(256) { v -> (255 * (v / 255.0).pow(power)).roundToInt().coerceIn(0, 255) }
            count.fill(0)
            var n = 0
            for (c in samples) {
                val r = bend[c shr 16 and 0xFF]; val g = bend[c shr 8 and 0xFF]; val b = bend[c and 0xFF]
                if (r > b + 10 && r >= g && r > 25) { count[((3 * r + 6 * g + b) / 10).coerceIn(0, 255)]++; n++ }
            }
            if (n < 500) return null   // not enough floor to tell: the colours are left as they are
            var seen = 0; var median = 0
            while (median < 255 && seen + count[median] < n / 2) { seen += count[median]; median++ }
            if (median < 8 || median > 247) return null
            power = (power * ln(FLOOR_SHADE / 255.0) / ln(median / 255.0)).coerceIn(0.4, 2.5)
        }
        return power
    }

    // ...and the table for it
    // (at the middle setting the picture is left exactly as it is; the setting doesn't change the game's side
    // panels and buttons, which get bent too)
    private fun brightnessCurve(power: Double?): IntArray {
        if (power == null || abs(power - 1) < 0.05) return IntArray(256) { it }
        return IntArray(256) { v -> (255 * (v / 255.0).pow(power)).roundToInt().coerceIn(0, 255) }
    }

    private fun steps(from: Float, to: Float, step: Float): List<Float> {
        val out = ArrayList<Float>()
        var v = from
        while (v <= to + step * 0.01f) { out.add(v); v += step }
        return out
    }

    // The wide look, split by camera direction and zoom between the processor cores (each part has its own Search), then the
    // best of each room from all of them. The phone is only busy for the moment it takes. The threads are kept for
    // the next look (Watch looks every second or two) and end by themselves after WIDE_THREADS_IDLE_S without one.
    private val wideThreads by lazy {
        ThreadPoolExecutor(WIDE_PARTS, WIDE_PARTS, WIDE_THREADS_IDLE_S, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
            Thread(r, "HetSearch").apply { isDaemon = true }
        }.apply { allowCoreThreadTimeOut(true) }
    }
    private val WIDE_PARTS = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)
    private const val WIDE_THREADS_IDLE_S = 30L

    private fun wideSearch(kind: ByteArray, w: Int, h: Int, scale: Float, spots: List<Pair<Float, Float>>, turns: List<Float>, zooms: List<Float>, tilts: List<Float>): Search {
        // each part takes some of the turns and zooms
        val jobs = turns.flatMap { t -> zooms.map { z -> t to z } }
        val parts = WIDE_PARTS.coerceAtMost(jobs.size)
        val searches = List(parts) { Search(kind, w, h, scale, everyOther = true) }
        wideThreads.invokeAll(List(parts) { i ->
            Callable {
                for ((turn, some) in jobs.filterIndexed { j, _ -> j % parts == i }.groupBy({ it.first }, { it.second })) {
                    searches[i].stand(spots, turn, some, tilts)
                }
            }
        }).forEach { it.get() }
        val all = Search(kind, w, h, scale)
        for (s in searches) for (room in walls.indices) {
            if (s.best[room] > all.best[room]) {
                all.best[room] = s.best[room]; all.bestGuess[room] = s.bestGuess[room]
            }
        }
        return all
    }

    // The search, keeping each room's best score and the camera that gave it
    // (`rooms`: each room's walls, normally the three rooms; Watch also tries a room with no walls, see followLook.
    // `statues`: the caster's and the shielded statue's squares are looked at too, and must show their slate plinths:
    // that pins the camera when there are no walls to go by)
    private class Search(private val kind: ByteArray, private val w: Int, private val h: Int, private val scale: Float,
                         everyOther: Boolean = false, private val rooms: List<BooleanArray> = walls,
                         private val statues: Boolean = false) {
        // the floor squares looked at: all of them, or every other one like a chessboard (for the quick wide look)
        private val squares = (0 until N * N).filter {
            (inside[it] || (statues && isStatue(it))) && (!everyOther || (it / N + it % N) % 2 == 0)
        }.toIntArray()
        private val minSeen = if (everyOther) MIN_SEEN / 2 else MIN_SEEN
        val best = FloatArray(rooms.size) { -9f }
        val bestGuess = arrayOfNulls<Camera>(rooms.size)
        private val rx = FloatArray(N * N)
        private val near = FloatArray(N * N)
        private val row = IntArray(N * N)
        private val use = Array(rooms.size) { BooleanArray(N * N) }
        private val looksStone = Array(rooms.size) { BooleanArray(N * N) }
        private val sum = IntArray(rooms.size)
        private val seen = IntArray(rooms.size)
        private var fx = 0f; private var fy = 0f
        private var turn = 0f; private var zoom = 0f; private var tilt = 0f; private var cy = 0f; private var ok = false

        fun run(cxs: List<Float>, cys: List<Float>, phis: List<Float>, zooms: List<Float>, tilts: List<Float>, only: Int = -1) {
            for (phi in phis) {
                face(phi)
                for (zoom in zooms) for (tilt in tilts) for (cy in cys) {
                    aim(phi, zoom, tilt, cy)
                    for (cx in cxs) tryAt(cx, only)
                }
            }
        }

        // Tries every camera that looks at these spots
        fun stand(spots: List<Pair<Float, Float>>, turn: Float, zooms: List<Float>, tilts: List<Float>) {
            face(turn)
            for (zoom in zooms) for (tilt in tilts) for ((x, y) in spots) {
                val g = lookingAt(x, y, zoom, tilt, turn, scale, w.toFloat(), h.toFloat())
                aim(turn, zoom, tilt, g.y)
                tryAt(g.x, -1)
            }
        }

        // The cameras tried next face this way: which squares look like stone from there
        fun face(turn: Float) {
            fx = cos(turn); fy = sin(turn)
            // Walls are one square thick and about two tall, so from the camera a wall also covers the square
            // just behind it (its top and front face): that square looks like stone too. The one behind that may
            // or may not be hidden, so it's skipped.
            val nx = -fx.roundToInt(); val ny = -fy.roundToInt()
            for (room in rooms.indices) {
                val wall = rooms[room]
                for (s in 0 until N * N) {
                    fun wallAt(step: Int): Boolean {
                        val x = s / N + nx * step; val y = s % N + ny * step
                        return x in 0 until N && y in 0 until N && wall[x * N + y]
                    }
                    val looks = wall[s] || wallAt(1)
                    looksStone[room][s] = looks
                    use[room][s] = inside[s] && (looks || !wallAt(2))
                }
            }
        }

        // ...with this zoom and tilt, and the room's middle this far down the screen: where each square's middle is on
        // screen when the room's middle is straight above or below the screen's (rx), how much of a move sideways it takes
        // (near), and its row of the sorted picture (-1: off it)
        fun aim(turn: Float, zoom: Float, tilt: Float, cy: Float) {
            this.turn = turn; this.zoom = zoom; this.tilt = tilt; this.cy = cy
            val lens = Lens(0f, cy, zoom, tilt, scale, 0f, h.toFloat())   // (h: the middle of the full-size picture)
            ok = lens.ok
            if (!ok) return
            for (s in squares) {
                val dx = s / N + 0.5f - 10.5f; val dy = s % N + 0.5f - 10.5f
                val f = dx * fx + dy * fy           // further away
                val r = dx * fy - dy * fx           // to the right
                val d = 1 + lens.far * f
                if (d < 0.05f) { row[s] = -1; continue }
                near[s] = 1 / d
                rx[s] = w + lens.size * r / d
                val iy = floor((h + (lens.down - lens.size * tilt * f) / d) / 2).toInt()
                row[s] = if (iy < 0 || iy >= h) -1 else iy * w
            }
        }

        // ...and this far across it: scores the rooms (or `only` one)
        fun tryAt(cx: Float, only: Int) {
            if (!ok) return
            sum.fill(0); seen.fill(0)
            for (s in squares) {
                if (row[s] < 0) continue
                val ix = floor((rx[s] + (cx - w) * near[s]) / 2).toInt()
                if (ix < 0 || ix >= w) continue
                val kd = kind[row[s] + ix]
                if (statues && isStatue(s)) {
                    // the caster's and the shielded statue's slate plinths (stone), not floor; anything else (the
                    // statues themselves, the app's blanked-out windows) doesn't count
                    if (kd == OTHER) continue
                    for (room in rooms.indices) { seen[room]++; sum[room] += if (kd == STONE) 1 else -1 }
                    continue
                }
                if (kd == OTHER) continue
                val stone = kd == STONE
                for (room in rooms.indices) {
                    if (!use[room][s]) continue
                    seen[room]++
                    sum[room] += if (stone == looksStone[room][s]) 1 else -1
                }
            }
            for (room in rooms.indices) {
                if (only >= 0 && room != only) continue
                if (seen[room] < minSeen) continue
                val score = sum[room].toFloat() / seen[room] - FLATTER * (STEEPEST - tilt)
                if (score > best[room]) {
                    best[room] = score
                    bestGuess[room] = Camera(cx, cy, zoom, tilt, turn)
                }
            }
        }
    }
}
