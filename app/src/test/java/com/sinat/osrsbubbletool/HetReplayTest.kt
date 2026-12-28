package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import kotlin.math.abs

// The Path of Het's Watch on the owner's recorded raids (October 2026): a look a second, through exactly what the phone
// runs (HetReader.watchLook and Memory). The pictures aren't part of the project: they're in
// Documents\Androiddev\toa_recordings\het, one folder a recording, f<second in the video>.png (its notes.md says how they
// were made). Without them these tests are skipped.
//
// What's right was read off the videos themselves, by eye, and from the owner's notes: never from what the app says. (Each
// mirror's square was worked out from the corners of the walls in the picture, mostly from two sides.)
//
// The way each mirror faces, and the ones hidden behind walls, come from a public list of the room's mirrors made from 96 recorded
// rounds (.scratch/toa-helper/het-rules-research.md), which agrees with every square read off these videos. The last three recordings
// were kept back while the reader was being made, and read right the first time (28 December 2026).
class HetReplayTest {

    // One layout of the room: which of the three it is (1 to 3), the seconds its walls stand, and its four fixed mirrors: each one's
    // square (row,column as in ToaPuzzles.HET_ROOMS) and the way it faces. atOnce: the ones that can be seen from the first
    // seconds on, if only their disc above the caster or a wall. hidden: the ones that are never in sight.
    private class Layout(val room: Int, val stands: IntRange, mirrors: String, val atOnce: String, hidden: String = "") {
        val facing = mirrors.split("; ").associate { it.substringBefore(' ') to it.substringAfter(' ') }
        val mirrors get() = facing.keys
        val inSight = this.mirrors - hidden.split(' ').toSet()
    }

    // A recording. windowBelow: Watch's own window is at the bottom left (from 26 October 2026), not the top left. map: the
    // seconds the app's map is on the screen, and caption: with a line of writing above it, as it had at first. bubble: the left
    // and top of the bubble's gold ring, 90 pixels across.
    private class Recording(val name: String, val windowBelow: Boolean, val map: List<IntRange>, val layouts: List<Layout>,
                            val bubble: Pair<Int, Int>, val caption: Boolean = false)

    // What Watch knew after a look: the room (0: none), its fixed mirrors and the ways they face; and if the look read the room, how many
    // degrees the way it had the camera facing was off the game's own compass, and the fixed mirrors that look alone made out
    private class Known(val room: Int, val mirrors: Set<String>, val facing: Map<String, String>, val offCompass: Double?, val looked: Set<String>?)

    // A picture of the recording, with what the app itself drew over the game left out (black), as the app does: its
    // window, as wide as its message made it then, and its map
    private class Shot(file: File, recording: Recording, second: Int) : LightBoxReader.PixelSource {
        private val image = ImageIO.read(file)
        override val width: Int = image.width
        override val height: Int = image.height
        private val pixels = image.getRGB(0, 0, width, height, null, 0, width)
        init {
            val top = if (recording.windowBelow) 885 else 0
            // (its right edge: the furthest its brown reaches in the rows above its buttons)
            val right = (6..16).maxOf { row -> var x = 0; while (x < width && isWindow(rgb(x, top + row))) x++; x }
            blank(0, top, right, if (recording.windowBelow) height else 190)
            blank(recording.bubble.first - 7, recording.bubble.second - 7, recording.bubble.first + 97, recording.bubble.second + 97)
            if (recording.map.any { second in it }) {
                blank(1003, 625, 1450, height)
                if (recording.caption) blank(880, 583, 1575, 645)
            }
        }
        // (the window's own dark brown)
        private fun isWindow(c: Int) = abs((c shr 16) - 29) + abs((c shr 8 and 0xFF) - 22) + abs((c and 0xFF) - 15) < 24
        private fun blank(left: Int, top: Int, right: Int, bottom: Int) {
            for (y in top until bottom) pixels.fill(0, y * width + left, y * width + right)
        }
        override fun rgb(x: Int, y: Int) = pixels[y * width + x] and 0xFFFFFF
    }

    private companion object {
        val folder = File(System.getenv("TOA_RECORDINGS") ?: "C:/Users/Tanis/Documents/Androiddev/toa_recordings", "het")

        private const val ROOM_1_A = "3,7 NE; 16,9 NW; 18,12 SE; 19,14 SW"
        private const val ROOM_1_C = "3,10 SE; 6,5 NW; 12,13 SE; 12,19 SW"
        private const val ROOM_2_A = "4,10 SE; 7,19 SE; 10,7 SW; 14,19 SW"
        private const val ROOM_2_B = "5,3 NE; 14,6 SE; 18,6 NW; 18,16 SW"
        private const val ROOM_2_C = "3,7 NE; 7,12 SE; 13,2 NW; 19,10 NW"
        private const val ROOM_3_A = "3,10 SE; 5,3 SE; 14,7 SW; 17,11 SW"
        private const val ROOM_3_B = "3,16 SE; 4,3 NE; 14,3 NW; 15,15 SW"
        private const val ROOM_3_C = "3,10 NE; 9,2 NW; 14,17 SW; 18,6 NW"

        val recordings = listOf(
            Recording("room2", false, listOf(9..44), bubble = 1624 to 132, caption = true, layouts = listOf(
                Layout(2, 8..44, ROOM_2_A, atOnce = "4,10 7,19 14,19"))),
            Recording("room3", false, listOf(5..58), bubble = 1544 to 272, caption = true, layouts = listOf(
                Layout(3, 9..58, ROOM_3_C, atOnce = "3,10 9,2 14,17 18,6"))),
            Recording("room2_then_1", false, listOf(7..127), bubble = 1618 to 208, layouts = listOf(
                Layout(2, 12..65, ROOM_2_C, atOnce = "3,7 7,12 13,2 19,10"),
                Layout(1, 80..127, ROOM_1_C, atOnce = "3,10 6,5 12,19"))),
            Recording("room3_then_2", true, listOf(10..76, 88..113), bubble = 1680 to 160, layouts = listOf(
                Layout(3, 14..57, ROOM_3_C, atOnce = "3,10 9,2 14,17 18,6"),
                Layout(2, 72..113, ROOM_2_A, atOnce = "14,19"))),
            // (zoomed in close while solving. In room2_then_1 above, Watch's window covers Het's seal's health bar, so there
            // it can only tell from the floor that the walls went down.)
            Recording("room2_then_1_zoomed", true, listOf(24..101, 116..133), bubble = 1680 to 160, layouts = listOf(
                Layout(2, 21..85, ROOM_2_A, atOnce = "4,10 7,19 14,19"),
                Layout(1, 100..133, ROOM_1_A, atOnce = "3,7 19,14", hidden = "16,9 18,12"))),
            Recording("room3_doorway", true, listOf(15..60), bubble = 1602 to 166, layouts = listOf(
                Layout(3, 14..60, ROOM_3_A, atOnce = "3,10 14,7 17,11"))),
            Recording("room3_then_2_late", true, listOf(130..239), bubble = 1602 to 166, layouts = listOf(
                Layout(3, 130..179, ROOM_3_A, atOnce = "3,10 14,7 17,11"),
                Layout(2, 191..239, ROOM_2_B, atOnce = "14,6 18,6 18,16"))),
            Recording("room3_then_2_b", true, listOf(19..54, 67..83), bubble = 1680 to 160, layouts = listOf(
                Layout(3, 17..50, ROOM_3_C, atOnce = "3,10 9,2 14,17 18,6"),
                Layout(2, 66..83, ROOM_2_A, atOnce = "14,19", hidden = "7,19"))))

        // the looks (of about 500) that alone put a mirror where there's none, all while the camera turns fast: Watch needs two
        // that agree. A to-do list: shorten it when the reader gets better
        val strays = setOf("room2_then_1 at 99 s: [12,18]", "room2_then_1_zoomed at 71 s: [6,17]", "room3_then_2_late at 150 s: [3,2]", "room3_then_2_late at 155 s: [5,18]",
            "room3_then_2_late at 158 s: [4,10, 6,19]", "room3_then_2_late at 191 s: [18,17]")

        private fun name(square: Int) = "${square / ToaPuzzles.HET_SIZE},${square % ToaPuzzles.HET_SIZE}"
        private fun names(squares: List<Int>) = squares.map { name(it) }.toSet()
        private val WAYS = listOf("NE", "SE", "SW", "NW")     // (ToaPuzzles.Facing's order)

        // Every recording played through Watch, once for all the tests: what it knew at each second
        val played: Map<Recording, Map<Int, Known>> by lazy {
            val threads = Executors.newFixedThreadPool(recordings.size)
            try {
                recordings.map { r -> r to threads.submit(Callable { play(r) }) }.associate { (r, known) -> r to known.get() }
            } finally { threads.shutdown() }
        }

        fun play(recording: Recording): Map<Int, Known> {
            val watch = HetReader.Memory()
            return File(folder, recording.name).listFiles { f -> f.name.endsWith(".png") }!!.sortedBy { it.name }.associate { f ->
                val second = f.name.substring(1, 4).toInt()
                val shot = Shot(f, recording, second)
                val look = HetReader.watchLook(shot, watch.lookFrom())
                watch.use(look)
                // (2.1066: screen pixels per game pixel on the owner's phone. Facing west, the needle points right: 0.)
                val compass = MixologyLevers.findCompass(shot, 2.1066)?.angle
                val off = look.reading?.camera?.let { if (compass == null) null else MixologyLevers.turn(Math.toDegrees(it.turn.toDouble()) - 180, compass) }
                second to Known(watch.room + 1, names(watch.fixed), watch.facing.entries.associate { name(it.key) to WAYS[it.value.ordinal] }, off, look.reading?.let { names(it.fixedMirrors) })
            }
        }
    }

    // Another player's raid on another phone, from a video (raid_1, its notes.md): room 3 from 1194 to 1296 s, then room 2 from 1311 to 1366 s, with a
    // set of mirrors the owner's recordings don't have. (The compass, which the video smears, comes from a file: seconds without one are left out.)
    @Test
    fun readsAnotherPlayersRoundsToo() {
        val raid = File(folder.parentFile, "raid_1")
        assumeTrue(File(raid, "all").isDirectory)
        val compass = File(raid, "compass.txt").readLines().associate { l -> l.split(" ").let { it[0].toInt() to it[1].toDouble() } }
        val watch = HetReader.Memory()
        val wrong = ArrayList<String>()
        for (layout in listOf(Layout(3, 1194..1296, ROOM_3_B, atOnce = ""), Layout(2, 1311..1366, ROOM_2_C, atOnce = ""))) {
            for (second in layout.stands.first - 14..layout.stands.last) {
                val image = ImageIO.read(File(raid, "all/f%04d.jpg".format(second)))
                val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
                val shot = object : LightBoxReader.PixelSource {
                    override val width = image.width
                    override val height = image.height
                    override fun rgb(x: Int, y: Int) = pixels[y * width + x] and 0xFFFFFF
                }
                watch.use(HetReader.watchLook(shot, watch.lookFrom(), Math.toRadians(180 + (compass[second] ?: continue)).toFloat()))
                if (second !in layout.stands || watch.room < 0) continue
                if (watch.room + 1 != layout.room) { wrong.add("$second s: room ${watch.room + 1}, not ${layout.room}"); continue }
                for (m in names(watch.fixed) - layout.mirrors) wrong.add("$second s: no mirror at $m")
                for ((m, way) in watch.facing) if (layout.facing[name(m)] != WAYS[way.ordinal]) wrong.add("$second s: ${name(m)} doesn't face ${WAYS[way.ordinal]}")
            }
            if (watch.room + 1 != layout.room || names(watch.fixed) != layout.mirrors) wrong.add("room ${layout.room}: ends with ${names(watch.fixed)}")
        }
        assertNothingNew(wrong)
    }

    private fun assertNothingNew(wrong: List<String>) = assertEquals("", wrong.joinToString("\n"))

    // From 2 seconds after the walls have risen until they go down
    @Test
    fun watchKnowsWhichRoomItIs() {
        assumeTrue(recordings.all { File(folder, it.name).isDirectory })
        val wrong = ArrayList<String>()
        for ((recording, known) in played) for (layout in recording.layouts)
            for (second in layout.stands) {
                val room = known.getValue(second).room
                // (until it has read the room, nothing is fine, but never another room)
                val waiting = second < layout.stands.first + 2
                if (room != layout.room && !(waiting && room == 0)) wrong.add("${recording.name} at $second s: $room, not ${layout.room}")
            }
        assertNothingNew(wrong)
    }

    // A room read the wrong way round has its mirrors and the way through it in the wrong places. (The rooms look much the
    // same turned half round, and part of one can fit almost any way: in December 2026, 60 of 232 readings were out by 15
    // degrees or more, 35 of them nearly back to front.)
    @Test
    fun theRoomIsNeverTheWrongWayRound() {
        assumeTrue(recordings.all { File(folder, it.name).isDirectory })
        val wrong = played.flatMap { (recording, known) -> known.filter { (_, k) -> (k.offCompass ?: 0.0) > 10 }
            .map { (second, k) -> "${recording.name} at $second s: %.0f degrees off".format(k.offCompass) } }
        assertNothingNew(wrong)
    }

    // When the beam reaches the statue the walls sink, you mine Het's seal, and another layout rises. Watch must have
    // forgotten the old one before that.
    @Test
    fun watchNoticesTheWallsGoingDown() {
        assumeTrue(recordings.all { File(folder, it.name).isDirectory })
        val wrong = ArrayList<String>()
        for ((recording, known) in played) for ((old, new) in recording.layouts.zipWithNext())
            if ((old.stands.last + 1 until new.stands.first).none { known.getValue(it).room == 0 })
                wrong.add("${recording.name}: still room ${old.room} when the next layout rose at ${new.stands.first} s")
        assertNothingNew(wrong)
    }

    // Never a mirror that isn't there (one you carried or placed counts as that too), and all of them known by the end
    @Test
    fun watchFindsTheFixedMirrors() {
        assumeTrue(recordings.all { File(folder, it.name).isDirectory })
        val wrong = ArrayList<String>()
        for ((recording, known) in played) for (layout in recording.layouts) {
            val where = "${recording.name}, room ${layout.room}"
            val said = layout.stands.filter { known.getValue(it).room == layout.room }.flatMap { known.getValue(it).mirrors }.toSet()
            val notThere = said - layout.mirrors
            val missed = layout.inSight - known.getValue(layout.stands.last).mirrors
            if (notThere.isNotEmpty()) wrong.add("$where: no mirror at ${notThere.sorted()}")
            if (missed.isNotEmpty()) wrong.add("$where: missed ${missed.sorted()}")
        }
        assertNothingNew(wrong)
    }

    // The ones in sight are known within 4 seconds of the walls rising: the way through the room can hang on them, above all on the
    // one behind the caster, where the beam starts
    @Test
    fun mirrorsInSightAreKnownAtOnce() {
        assumeTrue(recordings.all { File(folder, it.name).isDirectory })
        val wrong = ArrayList<String>()
        for ((recording, known) in played) for (layout in recording.layouts) {
            val missed = layout.atOnce.split(' ').toSet() - known.getValue(layout.stands.first + 4).mirrors
            if (missed.isNotEmpty()) wrong.add("${recording.name}, room ${layout.room}: not yet ${missed.sorted()}")
        }
        assertNothingNew(wrong)
    }

    // The way the mirrors face decides where the beam goes: never shown wrong, and known for nearly all by the end
    @Test
    fun theWayMirrorsFaceIsRight() {
        assumeTrue(recordings.all { File(folder, it.name).isDirectory })
        val wrong = ArrayList<String>(); var known = 0; var all = 0
        for ((recording, seconds) in played) for (layout in recording.layouts) {
            for (second in layout.stands) for ((mirror, way) in seconds.getValue(second).facing)
                if (layout.facing[mirror] != way) wrong.add("${recording.name} at $second s: $mirror faces ${layout.facing[mirror]}, not $way")
            all += layout.inSight.size; known += seconds.getValue(layout.stands.last).facing.size
        }
        assertNothingNew(wrong)
        assertTrue("$known of $all", known >= all * 9 / 10)
    }

    // Any one look by itself puts fixed mirrors only where they stand: never a square off, and never one you've carried there
    @Test
    fun aLookNeverPutsAMirrorOnAnotherSquare() {
        assumeTrue(recordings.all { File(folder, it.name).isDirectory })
        val wrong = ArrayList<String>()
        for ((recording, known) in played) for (layout in recording.layouts) for (second in layout.stands) {
            val more = (known.getValue(second).looked ?: continue) - layout.mirrors
            if (more.isNotEmpty()) wrong.add("${recording.name} at $second s: ${more.sorted()}")
        }
        assertNothingNew(wrong - strays)
    }

    // Once it follows the room Watch looks only every 2 seconds (every second once it's lost it), and you can run almost 7
    // squares in that time. It still has to end every layout with the right room and mirrors.
    @Test
    fun watchCopesWithLooksTwoSecondsApart() {
        assumeTrue(recordings.all { File(folder, it.name).isDirectory })
        val wrong = Executors.newFixedThreadPool(recordings.size).run {
            try { recordings.map { r -> submit(Callable { endsAtItsOwnPace(r) }) }.flatMap { it.get() } } finally { shutdown() }
        }
        assertNothingNew(wrong)
    }

    private fun endsAtItsOwnPace(recording: Recording): List<String> {
        val watch = HetReader.Memory()
        val wrong = ArrayList<String>()
        var next = 0
        for (second in 0..recording.layouts.last().stands.last) {
            val picture = File(folder, "${recording.name}/f%03d.png".format(second))
            if (second >= next && picture.exists()) {
                val outcome = watch.use(HetReader.watchLook(Shot(picture, recording, second), watch.lookFrom()))
                val following = outcome == HetReader.Memory.Outcome.SAME || outcome == HetReader.Memory.Outcome.CHANGED
                next = second + if (following && watch.looks >= 3) 2 else 1
            }
            val layout = recording.layouts.firstOrNull { it.stands.last == second } ?: continue
            val mirrors = names(watch.fixed)
            val missed = layout.inSight - mirrors
            if (watch.room + 1 != layout.room) wrong.add("${recording.name}: room ${watch.room + 1}, not ${layout.room}")
            else if (missed.isNotEmpty()) wrong.add("${recording.name}, room ${layout.room}: missed ${missed.sorted()}")
        }
        return wrong
    }
}
