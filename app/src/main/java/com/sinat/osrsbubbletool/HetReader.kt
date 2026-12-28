package com.sinat.osrsbubbletool

import java.util.concurrent.Callable
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.atan2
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
// counts as stone (the wall's top and front cover it); the next one is skipped. The room that fits best is the answer, if
// it fits well and clearly better than the others (`sure`).
object HetReader {

    // `cracked`: for each wall of the room (ToaPuzzles.HetRoom.blocks), 1 cracked, 0 smooth, -1 couldn't tell.
    // `fixedMirrors`: the squares (ToaPuzzles.hetSquare) where a fixed mirror stands out on the floor this raid.
    // `unseen`: open floor squares that couldn't be seen (behind a statue or a wall, or off screen), so a fixed mirror
    // could stand there unnoticed. `facing`: which way each fixed mirror faces, where its disc could be made out.
    // `wallsUp` (how much of the room's walls stood, see wallsUp) and `brightness` (the brightness curve's power, 1 at
    // the middle setting, see brightnessCurve) are for the tests.
    class Reading(val room: Int, val score: Float, val margin: Float, val cracked: IntArray, val fixedMirrors: List<Int>,
                  val unseen: List<Int> = emptyList(), val camera: Camera? = null,
                  val facing: Map<Int, ToaPuzzles.Facing> = emptyMap(), val focusZoom: Float = 0f,
                  val wallsUp: Float = 1f, val brightness: Double = 1.0, val plates: Plates? = null) {
        // good enough to show without asking: the walls fit well, and much better than any other room's
        val sure get() = score >= MIN_SCORE && margin >= MIN_MARGIN
    }

    // What one look saw of every square's floor: how much of it was gold (`gold`, 0 to 1), as a mirror's base plate is, and
    // how much of it was in sight, gold or bare (`seen`; under PLATE_SEEN counts as not seen)
    class Plates(val gold: FloatArray, val seen: FloatArray)

    // The game's camera: the room's middle on screen (`x`, `y`, in pixels of the full-size picture), how big a square is
    // drawn at the spot the camera looks at, which is you, in the middle of the screen (`zoom`: times its usual width,
    // BASE_SCALE, scaled for the screen's size: it only changes when you zoom), how steeply it looks down (`tilt`: the sine
    // of the angle) and which way it faces (`turn`, an angle). It always stands CAMERA_AWAY squares from you, so how much
    // smaller squares further away look follows from these (Lens).
    // (Until December 2026 that was the same number for every camera, right only from the doorway: deeper in the room
    // everything came out up to a square off. This one was fitted to the corners of walls measured by hand on 11 of the
    // owner's pictures, facing three ways: it's right to about a pixel on all of them.)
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
    private fun findDial(px: LightBoxReader.PixelSource, last: Dial?): Dial? {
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
    // The fixed mirrors: every look adds how gold each square's floor is (Plates), and the squares that are gold on average,
    // over PLATE_LOOKS looks or more, have a mirror, four at the most, as every layout has four. One look can be wrong (its
    // camera a square out, a statue's trim over the floor); over a few, the real ones stand out (December 2026: tried on five
    // recordings, a wrong one showed for 15 of 1,278 seconds; taking the first two looks that agreed got a third of them a
    // square off for good). One seen surely (PLATE_SURE, SURE_LOOKS) stays: fixed mirrors never move. And a square
    // seen bare CLEAR_LOOKS times never gets one: gold there later is a mirror you've put down.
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
                if (seal < 0f || now >= seal - SEAL_DROP) { seal = maxOf(seal, now); sealLow = 0 }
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
        fun add(r: Reading): Boolean {
            if (room >= 0 && r.room != room) {
                if (locked) return false
                if (!otherRoomAgreed(r.room)) return false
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
            for (s in (0 until N * N).filter { seenLooks[it] >= PLATE_LOOKS && !clear[it] && gold(it) >= PLATE_GOLD && it !in MIRROR_STARTS }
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

    const val SEAL_DROP = 0.02f         // a drop in the seal's health this big (out of 1) is a hit
    const val SEAL_GONE = 0.01f         // ...and this little left is broken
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
    const val MIN_WALLS_UP = 0.5f    // the share of the room's walls that must show standing (see wallsUp)
    const val MIN_SCORE = 0.8f      // following you, the room must fit this well (looks with the camera right: 0.9-1.0 mostly,
                                    // deep in the room 0.8; with it wrong 0.75-0.89, on the owner's recordings)...
    private const val HOPELESS = 0.4f       // a rough look that fits worse than this isn't looked at closer
    private const val FRESH_SCORE = 0.86f    // ...and this well when it's found without knowing where you were,
    private const val FAR_SCORE = 0.93f     // or further from where you were than you can have run
    private const val MINING = 3f           // you mine Het's seal from this close to the room's middle, in squares
    private const val RUN = 4f              // squares you can run in a second (3.3, and the spot found is a little out)
    private const val ACROSS = 24f          // ...and the furthest you can be from where you were
    private const val FLATTER = 0.25f       // how much a flatter camera counts against a fit (for each 1 of Camera.tilt): nearly
                                            // everyone plays looking down as steeply as it goes, and a little flatter and
                                            // bigger fits nearly as well
    const val MIN_MARGIN = 0.12f    // ... and beat the next best by 0.12 or more
    private const val N = ToaPuzzles.HET_SIZE
    private const val BASE_SCALE = 35.5f    // a square's width in pixels where you stand (zoomed out, 1080 tall)
    private const val CAMERA_AWAY = 17.5f   // how far the game's camera is from you, in squares (see Camera)
    private const val STEEPEST = 0.923f     // the steepest it looks down (67.3 degrees), as nearly everyone plays
    private const val MIN_SEEN = 80         // squares that must be seen (wall or floor) for a guess to count

    private const val CRACK_SHARE = 0.06f  // a wall with more very dark pixels than this is cracked: smooth walls showed
                                            // 0-1% on the owner's screenshots, cracked ones 20% or more
    private const val FLOOR_SHADE = 88.0   // the floor's typical shade at the middle brightness setting (86-92 on the
                                           // owner's 50% screenshots; 64 at the lowest setting, 128 at the highest)
    private const val FLOOR_HIDDEN = 2f     // a floor point this many squares behind a wall is hidden by it (refine)
    // The fixed mirrors (see Memory): how well a look must fit to count, how much of a square's floor it must see, how gold it must be
    // on average, over how many looks; when it's sure; and when a square is bare
    private const val PLATE_SCORE = 0.85f
    private const val PLATE_SEEN = 0.35f
    private const val PLATE_GOLD = 0.5f
    private const val PLATE_LOOKS = 4
    private const val PLATE_SURE = 0.6f
    private const val SURE_LOOKS = 4
    private const val BARE = 0.2f
    private const val CLEAR_LOOKS = 4
    private const val KNOWN_LOOKS = 8
    private const val FIXED_MIRRORS = 4
    // where the three movable mirrors (A-frames) stand when the room starts (5,1, 5,19 and 19,15), and the squares
    // round them (an A-frame's base can read a square off)
    private val MIRROR_STARTS = listOf(5 to 1, 5 to 19, 19 to 15).flatMap { (x, y) ->
        (x - 1..x + 1).flatMap { a -> (y - 1..y + 1).map { b -> a * N + b } }
    }.toSet()
    // The mirrors' discs: how many squares up the disc's middle stands (2.09 in the game's own model,
    // .scratch/toa-helper/het-mirror-models.md), and how high the part of it the reader finds shows: 1.6 to 1.9 for the four
    // seen by eye behind the caster from the doorway, whose squares are known from other sides
    private const val DISC_HEIGHT = 2.09f
    private const val DISC_SHOWS = 1.75f
    private const val FACING_FIT = 0.5f      // a disc's shape must fit one way this well (0 = exactly; the owner's
                                             // screenshots fit 0.04-0.43)...
    private const val FACING_MARGIN = 0.4f   // ...and fit it this much better than the other way it could face
    private const val OTHER: Byte = 0
    private const val STONE: Byte = 1
    private const val SAND: Byte = 2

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

    // A picture, sorted: each pixel's kind (stone, sand, other), wall shade and gold, at half size
    // (and the picture itself, with its brightness curve, for the mirrors' discs, which are read at full size)
    // (`power`: the brightness curve's, for the tests)
    private class Picture(val kind: ByteArray, val shade: ByteArray, val gold: BooleanArray, val w: Int, val h: Int, val k: Float,
                          val px: LightBoxReader.PixelSource, val tone: IntArray, val power: Double) {
        val scale get() = BASE_SCALE * k   // a square's usual width in this picture
    }

    // Where points of the room fall in the full-size picture, for one camera: the camera's sums are worked out once,
    // and no new object is made for each point (the loops below look up thousands; a pair of numbers for each made
    // about 9,000 objects per unseenSquares). `at` sets x and y; `cell` then gives where that point is in the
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

    // Sorts every other pixel of a picture into its kind (wall stone, sand, other), wall shade and gold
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
        // and the gold of the mirrors (and the statues' gold trim)
        val gold = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val c = px.rgb(x * 2, y * 2)
            val r = tone[c shr 16 and 0xFF]; val g = tone[c shr 8 and 0xFF]; val b = tone[c and 0xFF]
            kind[y * w + x] = when {
                b in 45..115 && b > r + 6 && r < 95 && g < 100 -> STONE
                r > b + 15 && r in 85..200 && g >= 75 -> SAND
                else -> OTHER
            }
            val lum = 0.3f * r + 0.59f * g + 0.11f * b
            if (b > r + 4 && r < 120 && lum < 90) shade[y * w + x] = if (lum < 26) 2 else 1
            // gold, lit or shaded (the mirrors' cones are shaded down to about (114, 81, 8))
            gold[y * w + x] = r >= 90 && b * 10 <= r * 4 && g * 2 >= r && g * 100 <= r * 85
        }
        return Picture(kind, shade, gold, w, h, k, px, tone, power ?: 1.0)
    }

    // `room`: only this room is looked for (Watch, once it knows the room, after a quick look lost it: the camera turned
    // too fast to follow). Then the reading is null unless the room fits well.
    // `turn`: the way the camera faces, from the compass (Dial.turn), if it could be read: then only that way is tried.
    // (Without it a room can be taken for one facing another way: turned half round they look much the same, and a part of
    // one fits almost anything.)
    fun read(px: LightBoxReader.PixelSource, room: Int = -1, turn: Float? = null): Reading? {
        val pic = sortPixels(px)
        return read(pic, wideLook(pic, turn), room)
    }

    // A wide look (every other floor square, the camera facing every way round unless the compass was read, shared out
    // between the phone's processor cores), trying every spot you could be standing on
    private fun wideLook(pic: Picture, turn: Float?): Search {
        val turns = if (turn != null) listOf(turn - TURN_STEP, turn, turn + TURN_STEP)
            else steps(0f, 352f, 8f).map { Math.toRadians(it.toDouble()).toFloat() }
        return wideSearch(pic.kind, pic.w, pic.h, pic.scale, SPOTS, turns, if (turn != null) ZOOMS else ZOOMS.filter { it in 0.75f..1.3f },
            listOf(STEEPEST, 0.86f, 0.77f))
    }

    // ...then a closer look around the best room's camera (or `room`'s)
    private fun read(pic: Picture, search: Search, room: Int): Reading? {
        if (room >= 0) return readAs(pic, search, room, true)
        // the best room of the wide look first; if its camera doesn't hold up (its walls not standing, or no room clearly
        // best), the runner-up's camera (on the owner's recording of 26 October 2026, a new layout of room 2 seen whole
        // with the camera facing north: room 3's camera won the wide look, and nothing fitted with it, 5 looks running)
        val order = walls.indices.sortedByDescending { search.best[it] }
        val best = readAs(pic, search, order[0], false)
        if (best == null || best.sure || search.bestGuess[order[1]] == null) return best
        return readAs(pic, search, order[1], false)?.takeIf { it.sure } ?: best
    }

    // A tilt, and one step flatter and steeper (never steeper than the game allows)
    private fun tilts(tilt: Float, step: Float) = listOf(tilt - step, tilt, tilt + step).map { minOf(it, STEEPEST) }.distinct()

    // How far you can zoom in and out (0.7 to 2.3 times the usual, in steps of a twelfth), and the spots you can stand on: the
    // room's floor, and the way in from the east, where Watch is started
    private val ZOOMS = generateSequence(0.7f) { it * 1.085f }.takeWhile { it < 2.35f }.toList()
    private val SPOTS = (0..23).flatMap { x -> (0 until N).filter { y -> if (x < N) ToaPuzzles.isHetFloor(x, y) else y in 9..11 }.map { y -> x + 0.5f to y + 0.5f } }

    private const val TURN_STEP = 0.05f     // 3 degrees: the compass is read to a degree or two

    // The rest of read, from the wide look's camera for `first`: closer looks round it, then (unless `only`) every room
    // scored with that one camera
    private fun readAs(pic: Picture, search: Search, first: Int, only: Boolean): Reading? {
        val kind = pic.kind; val w = pic.w; val h = pic.h; val k = pic.k
        val g = search.bestGuess[first] ?: return null
        if (search.best[first] < HOPELESS) return null
        // (a search of its own: the wide look is used again for another room)
        @Suppress("NAME_SHADOWING") val search = Search(kind, w, h, pic.scale)
        closeSearch(search, g, k, first)
        // and a finer one still (the crack check needs the camera close: its points are through each wall)
        fineSearch(search, search.bestGuess[first] ?: return null, k, first)
        if (only) {
            val g1 = search.bestGuess[first]!!
            return if (search.best[first] < FAR_SCORE) null else finish(pic, first, g1, search.best[first], 1f).takeIf { it.sure }
        }
        // It's one picture, so one camera: every room is scored with that camera (allowing only a nudge). Letting each
        // room find its own camera let a wrong room shift it until a few of its thin walls lined up with real ones.
        val c = search.bestGuess[first]!!
        val final = Search(kind, w, h, BASE_SCALE * k)
        final.run(steps(c.x - 5 * k, c.x + 5 * k, 5 * k), steps(c.y - 5 * k, c.y + 5 * k, 5 * k),
            listOf(c.turn - 0.0131f, c.turn, c.turn + 0.0131f), listOf(c.zoom - 0.015f, c.zoom, c.zoom + 0.015f), listOf(c.tilt))
        val order = walls.indices.sortedByDescending { final.best[it] }
        val g2 = final.bestGuess[order[0]] ?: return null
        return finish(pic, order[0], g2, final.best[order[0]], final.best[order[0]] - final.best[order[1]])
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
    fun watchLook(px: LightBoxReader.PixelSource, from: LookFrom): Look {
        val room = from.room; val camera = from.camera; val locked = from.locked; val lost = from.lost
        val zoom = from.zoom; val sealBefore = from.seal
        val seal = sealHealth(px)
        if (seal != null && sealBefore >= 0f && seal < sealBefore - SEAL_DROP) return Look(null, false, seal = seal)
        val dial = findDial(px, from.dial)
        val turn = dial?.turn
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
        if (!locked) return look(read(pic, wide, -1)?.takeIf { it.sure && it.score >= FRESH_SCORE })
        read(pic, wide, room)?.let { return look(it) }
        return look(if (lost >= 2) read(pic, wide, -1)?.takeIf { it.sure && it.score >= FAR_SCORE } else null)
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
            // everywhere you can have run to in a second, zoomed in or out (further away some spot fits a little by chance:
            // the wide look sees to that, asking for a better fit)
            val tilts = listOf(STEEPEST, last.tilt).distinct()
            fun spots(reach: Float) = steps(-reach, reach, 0.8f).flatMap { a -> steps(-reach, reach, 0.8f).map { b -> here.first + a to here.second + b } }
                .filter { (x, y) -> SPOTS.any { (a, b) -> abs(a - x) <= 0.5f && abs(b - y) <= 0.5f } }
            rough.stand(spots(RUN), turn, ZOOMS, tilts)
            if (rough.best[0] >= HOPELESS) rough.bestGuess[0]?.let { g0 -> followRoom(pic, room, g0)?.let { return Look(it, false) } }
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
            if (rough.best[0] >= HOPELESS) rough.bestGuess[0]?.let { g0 -> followRoom(pic, room, g0)?.let { return Look(it, false) } }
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

    // The close look of follow, from the rough one's camera
    private fun followRoom(pic: Picture, room: Int, g0: Camera): Reading? {
        val k = pic.k
        val search = Search(pic.kind, pic.w, pic.h, BASE_SCALE * k)
        closeSearch(search, g0, k, room)
        if (search.best[room] < MIN_SCORE - 0.1f) return null
        fineSearch(search, search.bestGuess[room] ?: return null, k, room)
        val g2 = search.bestGuess[room] ?: return null
        if (search.best[room] < MIN_SCORE) return null
        return finish(pic, room, g2, search.best[room], 1f).takeIf { it.sure }
    }

    // A closer look round a wide look's camera, which is at most half a square, a few degrees and a step of zoom out
    private fun closeSearch(search: Search, g: Camera, k: Float, room: Int) {
        val near = 0.6f * BASE_SCALE * k * g.zoom
        search.run(steps(g.x - near, g.x + near, near / 4), steps(g.y - near, g.y + near, near / 4),
            steps(g.turn - 0.035f, g.turn + 0.035f, 0.0175f), listOf(0.95f, 0.975f, 1f, 1.025f, 1.05f).map { it * g.zoom },
            tilts(g.tilt, 0.03f), only = room)
    }

    // The last, finest step of the camera search round `g`, for one room
    private fun fineSearch(search: Search, g: Camera, k: Float, room: Int) =
        search.run(steps(g.x - 6 * k, g.x + 6 * k, 2 * k), steps(g.y - 6 * k, g.y + 6 * k, 2 * k),
            steps(g.turn - 0.0175f, g.turn + 0.0175f, 0.00873f), steps(g.zoom - 0.02f, g.zoom + 0.02f, 0.01f),
            tilts(g.tilt, 0.02f), only = room)

    // The rest of a reading, once the room and its camera are found: cracked walls, the finer camera, the fixed
    // mirrors and the squares that can't be seen
    private fun finish(pic: Picture, room: Int, g2: Camera, score: Float, margin: Float): Reading {
        val cracked = readCracks(ToaPuzzles.HET_ROOMS[room], g2, pic)
        val g3 = refine(pic, room, g2)
        val plates = readPlates(room, g3, pic)
        val fixed = (0 until N * N).filter { s -> plates.seen[s] >= PLATE_SEEN && plates.gold[s] >= PLATE_GOLD * plates.seen[s] && s !in MIRROR_STARTS }
        val unseen = unseenSquares(room, g3, pic).filter { it !in fixed }
        // the room's walls must be standing: with them down (before they rise, or after the beam reached the statue),
        // the bare floor fits the room with the fewest walls well
        val up = wallsUp(room, g3, pic)
        return Reading(room, if (up < MIN_WALLS_UP) 0f else score, margin, cracked, fixed, unseen, g3,
            readFacings(g3, fixed, pic), g3.zoom * pic.scale, up, pic.power, plates)
    }

    // A finer fit of the floor, once the room is known. The search above looks only at each square's middle and
    // guesses which squares the walls hide, which leaves the floor grid sitting up to a square too far up the screen
    // (the walls' faces pull it up: found against the RuneLite plugin's exact squares, October 2026). Here 16 points
    // in every square are looked at, and a floor point counts as hidden when a wall stands within FLOOR_HIDDEN squares
    // in front of it (towards the camera): walls are about two squares tall. Only the floor's position, zoom, tilt
    // and a hair of turn are adjusted, a few at a time.
    private fun refine(pic: Picture, room: Int, g: Camera): Camera {
        val kind = pic.kind; val w = pic.w; val h = pic.h; val scale = pic.scale
        val wall = walls[room]
        val fx = cos(g.turn); val fy = sin(g.turn)
        // (plain number arrays: they're gone through hundreds of times)
        val count = inside.count { it } * 16
        val px = FloatArray(count); val py = FloatArray(count); val want = BooleanArray(count)
        var n = 0
        for (s in 0 until N * N) {
            if (!inside[s]) continue
            for (i in 0 until 4) for (j in 0 until 4) {
                val x = s / N + (i + 0.5f) / 4; val y = s % N + (j + 0.5f) / 4
                var stone = wall[s]
                var t = 0.1f
                while (!stone && t <= FLOOR_HIDDEN) {
                    val qx = floor(x - fx * t).toInt(); val qy = floor(y - fy * t).toInt()
                    if (qx in 0 until N && qy in 0 until N && wall[qx * N + qy]) stone = true
                    t += 0.1f
                }
                px[n] = x; py[n] = y; want[n] = stone; n++
            }
        }
        // (Projection's sums, written out here: this runs for thousands of points on hundreds of cameras)
        fun score(c: Camera): Float {
            val cf = cos(c.turn); val sf = sin(c.turn)
            val mx = w.toFloat(); val my = h.toFloat()      // (the middle of the full-size picture)
            val lens = Lens(c.x, c.y, c.zoom, c.tilt, scale, mx, my)
            if (!lens.ok) return -9f
            val s = lens.size
            var sum = 0; var seen = 0
            for (i in px.indices) {
                val dx = px[i] - 10.5f; val dy = py[i] - 10.5f
                val f = dx * cf + dy * sf; val r = dx * sf - dy * cf
                val d = 1 + lens.far * f
                if (d < 0.05f) continue
                val ix = floor((mx + (lens.right + s * r) / d) / 2).toInt(); val iy = floor((my + (lens.down - s * c.tilt * f) / d) / 2).toInt()
                if (ix < 0 || iy < 0 || ix >= w || iy >= h) continue
                val kd = kind[iy * w + ix]
                if (kd == OTHER) continue
                seen++
                sum += if ((kd == STONE) == want[i]) 1 else -1
            }
            return if (seen < MIN_SEEN * 8) -9f else sum.toFloat() / seen - FLATTER * (STEEPEST - c.tilt)
        }
        val k = h * 2 / 1080f
        var best = g; var bestScore = score(best)
        fun tryAll(cxs: List<Float>, cys: List<Float>, zooms: List<Float>, tilts: List<Float>, phis: List<Float>) {
            val c0 = best
            for (cx in cxs) for (cy in cys) for (zoom in zooms) for (tilt in tilts) for (phi in phis) {
                val c = Camera(c0.x + cx, c0.y + cy, c0.zoom * zoom, tilt, c0.turn + phi)
                val sc = score(c)
                if (sc > bestScore) { bestScore = sc; best = c }
            }
        }
        val none = listOf(0f)
        // up and down, tilt and zoom together (they trade off against each other), then sideways and the turn, then
        // all of them a little
        tryAll(none, steps(-12 * k, 24 * k, 2 * k), listOf(0.96f, 0.98f, 1f, 1.02f),
            steps(g.tilt - 0.09f, g.tilt + 0.09f, 0.03f).map { minOf(it, STEEPEST) }.distinct(), none)
        tryAll(steps(-9 * k, 9 * k, 3 * k), none, none.map { 1f }, listOf(best.tilt), listOf(-0.01f, 0f, 0.01f))
        tryAll(steps(-2 * k, 2 * k, 1 * k), steps(-3 * k, 3 * k, 1 * k), listOf(0.99f, 1f, 1.01f), tilts(best.tilt, 0.01f), none)
        return best
    }

    // How gold each square's floor is. Every mirror stands on a square gold plate as big as its square: the fixed ones, with a
    // cone on it, and the ones you carry, on two thin legs (those start on the same three squares in every room, MIRROR_STARTS).
    // 36 points of each square are looked up.
    // From the doorway the caster hides the squares behind it, where the beam starts, and the gold there is its own or a
    // mirror's further up. So these don't count as seen from there, but a mirror's disc shows above the caster: it shows
    // DISC_SHOWS up, so where it's seen tells which square it's on.
    private fun readPlates(room: Int, g: Camera, pic: Picture): Plates {
        val screen = Projection(g, pic.scale, pic.px.width, pic.px.height)
        val out = Plates(FloatArray(N * N), FloatArray(N * N))
        val you = floorPoint(g, pic.scale, pic.px.width / 2f, pic.px.height / 2f, pic.px)
        val casterHides = you != null && you.first > 8 && cos(g.turn) < -0.75f && abs(you.second - 10.5f) < 4
        for (s in 0 until N * N) {
            if (!inside[s] || walls[room][s] || (casterHides && s / N <= 5 && s % N in 9..11)) continue
            var gold = 0; var sand = 0
            for (i in 0..5) for (j in 0..5) {
                val c = screen.at(s / N + 0.1f + 0.16f * i, s % N + 0.1f + 0.16f * j, 0f).cell(pic.w, pic.h)
                if (c < 0) continue
                if (pic.gold[c]) gold++ else if (pic.kind[c] == SAND) sand++
            }
            out.gold[s] = gold / 36f; out.seen[s] = (gold + sand) / 36f
        }
        if (casterHides) {
            val near = screen.at(6f, 10.5f, DISC_SHOWS); val x = near.x; val bottom = near.y
            val sq = abs(screen.at(6f, 11.5f, DISC_SHOWS).x - x)
            val top = screen.at(2f, 10.5f, DISC_SHOWS + 0.5f).y
            findDisc(pic, (x - 0.8f * sq).toInt(), top.toInt(), (x + 0.8f * sq).toInt(), bottom.toInt(), (0.04f * sq * sq).toInt())?.let { disc ->
                val s = (2..5).minByOrNull { abs(screen.at(it + 0.5f, 10.5f, DISC_SHOWS).y - disc.y) }!! * N + 10
                out.gold[s] = 0.9f; out.seen[s] = 1f
            }
        }
        return out
    }

    // Which way each fixed mirror faces, from its disc: a flat round mirror standing on edge, high above the cone. Its
    // front is pale blue-green glass, its back plain brown (both in a gold rim, which looks like the cone's gold and is
    // left out). From the game's models (.scratch/toa-helper/het-mirror-models.md): a mirror facing the camera shows
    // its glass, one facing away its back, and the disc's outline shows which of the two lines it stands along (north-
    // east to south-west, or north-west to south-east). So: the biggest patch of glass or back colour above the square
    // is found, and its shape measured (how it leans, and how thin it is: a disc seen face on is round, one seen edge
    // on a thin line). That's compared with how each of the two ways it could face (glass or back decides which two)
    // would look from where the camera is, and the closer one is the answer, when it fits well and clearly better.
    // Checked against a raid whose answer RuneLite showed (October 2026), and against the same mirrors seen again from
    // other places and from the north side.
    private fun readFacings(g: Camera, fixed: List<Int>, pic: Picture): Map<Int, ToaPuzzles.Facing> {
        val px = pic.px; val scale = pic.scale
        val screen = Projection(g, scale, pic.px.width, pic.px.height)
        val out = HashMap<Int, ToaPuzzles.Facing>()
        val fx = cos(g.turn); val fy = sin(g.turn)
        val focus = floorPoint(g, scale, px.width / 2f, px.height / 2f, px) ?: return out
        val back = CAMERA_AWAY * sqrt(maxOf(0f, 1 - g.tilt * g.tilt))
        val camX = focus.first - fx * back; val camY = focus.second - fy * back
        for (s in fixed) {
            val x = s / N + 0.5f; val y = s % N + 0.5f
            val mx = screen.at(x, y, 0f).x
            val sq = abs(screen.at(x + fy, y - fx, 0f).x - mx)     // a square's width on screen here
            // the disc is looked for well above and below where it should be (the camera here is simpler than the
            // game's, which puts tall things further up the screen far away, and less near)
            val top = screen.at(x, y, 4.5f).y; val bottom = screen.at(x, y, 0.9f).y
            val disc = findDisc(pic, (mx - 0.8f * sq).toInt(), top.toInt(), (mx + 0.8f * sq).toInt(), bottom.toInt(),
                (0.04f * sq * sq).toInt()) ?: continue
            // which way the camera is, from the mirror, and how steeply it looks down at the disc
            var vx = camX - x; var vy = camY - y
            val dist = sqrt(vx * vx + vy * vy)
            if (dist < 0.5f) continue
            vx /= dist; vy /= dist
            val down = atan2(CAMERA_AWAY * g.tilt - DISC_HEIGHT, dist)
            var best = -1; var bestFit = 9f; var nextFit = 9f
            for (f in 0 until 4) {
                // the way it faces: north-east, south-east, south-west, north-west
                val nx = if (f < 2) 0.7071f else -0.7071f; val ny = if (f == 0 || f == 3) 0.7071f else -0.7071f
                if ((nx * vx + ny * vy > 0) != disc.glass) continue    // facing the camera shows the glass
                // the disc's edge-to-edge line along the floor, on screen: across (to the right) and up the screen
                // (further away); and the disc's height, straight up the screen
                val ux = -ny; val uy = nx
                val across = ux * -vy + uy * vx
                val away = -(ux * vx + uy * vy) * sin(down)
                val upright = cos(down)
                val xx = across * across; val yy = away * away + upright * upright; val xy = -across * away
                val lean = -xy / sqrt(xx * yy + 1e-9f)
                val fit = abs(lean - disc.lean) + 1.5f * abs(thinness(xx, yy, xy) - disc.thin)
                if (fit < bestFit) { nextFit = bestFit; bestFit = fit; best = f } else if (fit < nextFit) nextFit = fit
            }
            if (best >= 0 && bestFit < FACING_FIT && nextFit - bestFit > FACING_MARGIN) out[s] = ToaPuzzles.Facing.entries[best]
        }
        return out
    }

    // A disc as seen: glass or back showing, how it leans (up to +1 like a "/", down to -1 the other way, 0 upright
    // or flat) and how thin it is (its width over its length: 1 round, 0 a line)
    // (and where its middle is in the picture)
    private class Disc(val glass: Boolean, val lean: Float, val thin: Float, val x: Float = 0f, val y: Float = 0f)

    // How thin a shape with these spreads (across, up, and the two together) looks: its narrowest over its widest
    private fun thinness(xx: Float, yy: Float, xy: Float): Float {
        val half = (xx + yy) / 2
        val d = sqrt(maxOf(0f, half * half - (xx * yy - xy * xy)))
        return sqrt(maxOf(0f, half - d) / (half + d + 1e-9f))
    }

    // The biggest patch of a mirror disc's glass or back colour in this part of the full-size picture, if it's at least
    // `least` pixels
    private fun findDisc(pic: Picture, left: Int, top: Int, right: Int, bottom: Int, least: Int): Disc? {
        val px = pic.px; val tone = pic.tone
        val x0 = maxOf(0, left); val y0 = maxOf(0, top)
        val x1 = minOf(px.width - 1, right); val y1 = minOf(px.height - 1, bottom)
        val w = x1 - x0 + 1; val h = y1 - y0 + 1
        if (w < 3 || h < 3) return null
        // 0 neither, 1 glass, 2 back
        val kind = ByteArray(w * h)
        val either = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val c = px.rgb(x0 + x, y0 + y)
            val r = tone[c shr 16 and 0xFF]; val g = tone[c shr 8 and 0xFF]; val b = tone[c and 0xFF]
            val lum = 0.3f * r + 0.59f * g + 0.11f * b
            kind[y * w + x] = when {
                // glass: pale, with a blue-green tint (not the beam's strong green)
                g >= r + 8 && r * 10 >= g * 6 && b >= r - 4 && g >= b - 6 && lum in 70f..235f -> 1
                // the back: brown, with a little more blue than the cone's and the rim's gold
                r in 50..175 && r * 25 <= b * 100 && b * 100 <= r * 50 && r * 65 <= g * 100 && g * 100 <= r * 88 -> 2
                else -> 0
            }
            either[y * w + x] = kind[y * w + x].toInt() != 0
        }
        // the patches of either (pixels touching side by side), keeping the biggest
        val patch = IntArray(w * h)
        val label = PatchLabels(patch)
        var bestSize = 0; var bestId = 0
        forEachPatch(either, w, h, onSquare = label) { p ->
            if (p.count > bestSize) { bestSize = p.count; bestId = label.id }
            label.id++
            true
        }
        if (bestSize < maxOf(least, 4)) return null
        // its shape: how its pixels spread across, up, and the two together
        var n = 0; var glass = 0; var sx = 0.0; var sy = 0.0
        for (p in patch.indices) if (patch[p] == bestId) { n++; sx += p % w; sy += p / w; if (kind[p].toInt() == 1) glass++ }
        val mx = sx / n; val my = sy / n
        var xx = 0.0; var yy = 0.0; var xy = 0.0
        for (p in patch.indices) if (patch[p] == bestId) {
            val dx = p % w - mx; val dy = p / w - my
            xx += dx * dx; yy += dy * dy; xy += dx * dy
        }
        if (xx <= 0 || yy <= 0) return null
        // (the picture's y runs down the screen, so a "/" lean has x and y going opposite ways)
        return Disc(glass * 2 > n, (-xy / sqrt(xx * yy)).toFloat(), thinness((xx / n).toFloat(), (yy / n).toFloat(), (xy / n).toFloat()),
            (x0 + mx).toFloat(), (y0 + my).toFloat())
    }

    // How much of the room's walls stands: the middle of each wall square, a square up (on the wall's face or top), is
    // looked up in the picture, and this is the share of those that show stone rather than sandy floor (the owner's
    // screenshots with the walls up: 0.8-1; the bare floor before they rise: about 0)
    private fun wallsUp(room: Int, g: Camera, pic: Picture): Float {
        val (stone, sand) = wallPoints(room, g, pic)
        return if (stone + sand < 8) 0f else stone.toFloat() / (stone + sand)
    }

    // ...as counts: the wall squares that show stone, and those that show sandy floor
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

    // The open floor squares that can't be seen: where less than half of the square's middle shows as sand or gold
    // (a mirror's plate). From the doorway the squares just west of the caster are always hidden by it. Watch's looks
    // add them up as you walk (Memory), and while any square on the way shown is still unseen it looks every second
    // instead of every 2 (they're no longer drawn on the map).
    private fun unseenSquares(room: Int, g: Camera, pic: Picture): List<Int> {
        val kind = pic.kind; val gold = pic.gold
        val screen = Projection(g, pic.scale, pic.px.width, pic.px.height)
        val wall = walls[room]
        val out = ArrayList<Int>()
        for (s in 0 until N * N) {
            if (!inside[s] || wall[s]) continue
            var n = 0; var shows = 0
            for (i in 0..4) for (j in 0..4) {
                val c = screen.at(s / N + 0.1f + 0.2f * i, s % N + 0.1f + 0.2f * j, 0f).cell(pic.w, pic.h)
                n++
                if (c >= 0 && (kind[c] == SAND || gold[c])) shows++
            }
            if (shows * 2 < n) out.add(s)
        }
        return out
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

    // Writes which patch each pixel is in (1, 2, ...: `id` is moved on after each patch), for forEachPatch
    private class PatchLabels(private val patch: IntArray) : PatchSquare {
        var id = 1
        override fun at(i: Int) { patch[i] = id }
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
