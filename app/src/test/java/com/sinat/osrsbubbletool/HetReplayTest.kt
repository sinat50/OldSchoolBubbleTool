package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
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
// `today` is what Watch still gets wrong (27 December 2026): a to-do list, not what's right. The tests fail if it gets
// anything else wrong; when it gets better, shorten the list.
class HetReplayTest {

    // One layout of the room: which of the three it is (1 to 3), the seconds its walls stand, and the squares of its fixed
    // mirrors (row,column as in ToaPuzzles.HET_ROOMS). allSeen: whether that's all of them (each layout has four)
    private class Layout(val room: Int, val stands: IntRange, vararg val mirrors: String, val allSeen: Boolean = true, val today: Today = Today())

    // What Watch still gets wrong in a layout: how many seconds it takes to read the room, mirrors that aren't there, and
    // ones it doesn't know when the walls go down
    private class Today(val slow: Int = 5, val notThere: Set<String> = emptySet(), val missed: Set<String> = emptySet())

    // A recording. windowBelow: Watch's own window is at the bottom left (from 26 October 2026), not the top left. map: the
    // seconds the app's map is on the screen, and caption: with a line of writing above it, as it had at first.
    // sealHidden: Watch's window covers Het's seal's health bar, so Watch can't see that you're mining. Today it then
    // keeps the old layout to the end, so the next one isn't checked. (The window is out of the way now.)
    private class Recording(val name: String, val windowBelow: Boolean, val map: List<IntRange>, val layouts: Array<Layout>,
                            val caption: Boolean = false, val sealHidden: Boolean = false) {
        val checked get() = if (sealHidden) layouts.take(1) else layouts.toList()
    }

    // What Watch knew after a look: the room (0: none) and its fixed mirrors
    private class Known(val room: Int, val mirrors: Set<String>)

    // A picture of the recording, with what the app itself drew over the game left out (black), as the app does: its
    // window, as wide as its message made it then, and its map
    private class Shot(file: File, recording: Recording, second: Int) : LightBoxReader.PixelSource {
        private val image = ImageIO.read(file)
        override val width: Int = image.width
        override val height: Int = image.height
        private val pixels = image.getRGB(0, 0, width, height, null, 0, width)
        init {
            val top = if (recording.windowBelow) 885 else 0
            var right = 0
            while (right < width && isWindow(rgb(right, top + 6))) right++
            blank(0, top, right, if (recording.windowBelow) height else 190)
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

        val recordings = listOf(
            Recording("room2", false, listOf(9..44), caption = true, layouts = arrayOf(
                Layout(2, 8..44, "4,10", "10,7", "7,19", "14,19",
                    today = Today(notThere = setOf("2,10", "3,10", "7,18", "9,7", "14,18"), missed = setOf("7,19", "14,19"))))),
            Recording("room3", false, listOf(5..58), caption = true, layouts = arrayOf(
                Layout(3, 9..58, "3,10", "9,2", "14,17", "18,6",
                    today = Today(notThere = setOf("2,10"), missed = setOf("3,10"))))),
            Recording("room2_then_1", false, listOf(7..127), sealHidden = true, layouts = arrayOf(
                Layout(2, 12..65, "3,7", "7,12", "13,2", "19,10",
                    today = Today(notThere = setOf("6,12", "13,3"), missed = setOf("7,12", "19,10"))),
                Layout(1, 80..127, "3,10", "6,5", "12,13", "12,19"))),
            Recording("room3_then_2", true, listOf(10..76, 88..113), layouts = arrayOf(
                Layout(3, 14..57, "3,10", "9,2", "14,17", "18,6",
                    today = Today(notThere = setOf("1,9", "1,10", "2,10", "14,16"), missed = setOf("3,10", "9,2", "14,17", "18,6"))),
                Layout(2, 72..113, "4,10", "10,7", "7,19", "14,19",
                    today = Today(slow = 7, missed = setOf("4,10", "10,7", "7,19", "14,19"))))),
            // (zoomed in close while solving)
            Recording("room2_then_1_zoomed", true, listOf(24..101, 116..133), layouts = arrayOf(
                Layout(2, 21..85, "4,10", "10,7", "7,19", "14,19"),
                Layout(1, 100..133, "3,7", "19,14", allSeen = false, today = Today(slow = 7, missed = setOf("19,14"))))))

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
                watch.use(HetReader.watchLook(Shot(f, recording, second), watch.lookFrom()))
                second to Known(watch.room + 1, watch.fixed.map { "${it / ToaPuzzles.HET_SIZE},${it % ToaPuzzles.HET_SIZE}" }.toSet())
            }
        }
    }

    private fun assertNothingNew(wrong: List<String>) = assertEquals("", wrong.joinToString("\n"))

    // From a few seconds after the walls have risen (5, once it's as good as it should be) until they go down
    @Test
    fun watchKnowsWhichRoomItIs() {
        assumeTrue(recordings.all { File(folder, it.name).isDirectory })
        val wrong = ArrayList<String>()
        for ((recording, known) in played) for (layout in recording.checked)
            for (second in layout.stands.first + layout.today.slow..layout.stands.last)
                if (known.getValue(second).room != layout.room) wrong.add("${recording.name} at $second s: ${known.getValue(second).room}, not ${layout.room}")
        assertNothingNew(wrong)
    }

    // When the beam reaches the statue the walls sink, you mine Het's seal, and another layout rises. Watch must have
    // forgotten the old one before that.
    @Test
    fun watchNoticesTheWallsGoingDown() {
        assumeTrue(recordings.all { File(folder, it.name).isDirectory })
        val wrong = ArrayList<String>()
        for ((recording, known) in played) for ((old, new) in recording.checked.zipWithNext())
            if ((old.stands.last + 1 until new.stands.first).none { known.getValue(it).room == 0 })
                wrong.add("${recording.name}: still room ${old.room} when the next layout rose at ${new.stands.first} s")
        assertNothingNew(wrong)
    }

    // Never a mirror that isn't there (one you carried or placed counts as that too), and all of them known by the end
    @Test
    fun watchFindsTheFixedMirrors() {
        assumeTrue(recordings.all { File(folder, it.name).isDirectory })
        val wrong = ArrayList<String>()
        for ((recording, known) in played) for (layout in recording.checked) {
            val where = "${recording.name}, room ${layout.room}"
            val said = layout.stands.filter { known.getValue(it).room == layout.room }.flatMap { known.getValue(it).mirrors }.toSet()
            val notThere = said - layout.mirrors.toSet() - layout.today.notThere
            val missed = layout.mirrors.toSet() - known.getValue(layout.stands.last).mirrors - layout.today.missed
            if (layout.allSeen && notThere.isNotEmpty()) wrong.add("$where: no mirror at ${notThere.sorted()}")
            if (missed.isNotEmpty()) wrong.add("$where: missed ${missed.sorted()}")
        }
        assertNothingNew(wrong)
    }
}
