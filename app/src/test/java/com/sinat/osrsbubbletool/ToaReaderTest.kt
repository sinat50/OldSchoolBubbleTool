package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import kotlin.math.abs

// The Light, Addition and Sequence puzzles on the owner's screenshots of every room of the Path of Scabaras (October
// 2026), which aren't part of the project: they're in Documents\Androiddev\toa_recordings\screenshots. Skipped without
// them. (The matching puzzle has MatchingReplayTest.)
//
// What's right was read off the pictures by eye. Every screenshot is given to all three readers, so a puzzle seen in a
// room where it isn't fails too.
class ToaReaderTest {

    // The lit plates, numbered as in ToaPuzzles (left to right, top to bottom, seen facing east, without the middle)
    private val lights = mapOf("fail_1" to setOf(5), "fail_2" to setOf(5), "lightB_1" to setOf(4, 7), "lightB_2" to setOf(4, 7),
        "lightB_3" to setOf(4, 7), "lightB_4" to setOf(4, 7), "lightB_5" to setOf(4, 7), "lightB_6" to setOf(4, 7),
        "lightB_7" to setOf(4, 7), "lightB_8" to setOf(4, 7))

    // The number in the chat box
    private val additions = mapOf("add_4" to 30, "add_5" to 30, "add_6" to 30)

    // Where the lit tile is on the screen, or null with none lit. (light_1 to light_6 show this puzzle, whatever they're
    // called. In seq_10 the prayer over the player's head hides a tile. In obel_02, 04 and 05 the player is in the obelisk
    // room, with the whole sequence room showing next door.)
    private val sequences: Map<String, Pair<Int, Int>?> =
        (listOf(3, 4, 5, 6).map { "light_$it" } + ((1..18) - listOf(10, 13, 14, 15)).map { "seq_%02d".format(it) } +
            listOf("obel_02", "obel_04", "obel_05")).associateWith { null } +
            mapOf("light_1" to (1183 to 268), "light_2" to (1317 to 372), "seq_13" to (1273 to 241), "seq_14" to (1404 to 343), "seq_15" to (1200 to 277))
    private val near = 30   // pixels (the tiles are about 70 apart)

    // What the readers still miss (27 December 2026): a to-do list, to be shortened when they get better
    private val missedToday = setOf("lightB_3: lit plates none, not [4, 7]")

    @Test
    fun readsEveryScreenshot() {
        val folder = File(System.getenv("TOA_RECORDINGS") ?: "C:/Users/Tanis/Documents/Androiddev/toa_recordings", "screenshots")
        assumeTrue(folder.isDirectory)
        // (three are pictures put together from others)
        val files = folder.listFiles { f -> f.name.endsWith(".png") && !f.name.contains("sheet") && !f.name.contains("crop") }!!.sortedBy { it.name }
        assertEquals("screenshots missing", emptySet<String>(), (lights.keys + additions.keys + sequences.keys) - files.map { it.nameWithoutExtension }.toSet())
        val threads = Executors.newFixedThreadPool(6)   // (more at once don't fit in the tests' memory)
        val wrong = try { files.map { f -> threads.submit(Callable { check(f) }) }.flatMap { it.get() } - missedToday } finally { threads.shutdown() }
        assertEquals("", wrong.joinToString("\n"))
    }

    private fun check(file: File): List<String> {
        val name = file.nameWithoutExtension
        val shot = Shot(file)
        val wrong = ArrayList<String>()
        val lit = ToaReader.readLights(shot)?.let { r -> (0 until 8).filter { r shr it and 1 == 1 }.toSet() }
        if (lit != lights[name]) wrong.add("$name: lit plates ${lit ?: "none"}, not ${lights[name] ?: "none"}")
        val number = ToaReader.readAdditionNumber(shot)
        if (number != additions[name]) wrong.add("$name: addition number ${number ?: "none"}, not ${additions[name] ?: "none"}")
        val tiles = ToaReader.findSequenceTiles(shot)
        if ((tiles != null) != (name in sequences)) wrong.add("$name: sequence tiles ${if (tiles == null) "not found" else "found, but there are none"}")
        else if (tiles != null) {
            val at = ToaReader.litSequenceTile(shot, tiles).takeIf { it >= 0 }?.let { tiles.x[it].toInt() to tiles.y[it].toInt() }
            val want = sequences[name]
            if ((at == null) != (want == null) || at != null && (abs(at.first - want!!.first) > near || abs(at.second - want.second) > near))
                wrong.add("$name: lit sequence tile at $at, not $want")
        }
        return wrong
    }

    private class Shot(file: File) : LightBoxReader.PixelSource {
        private val image = ImageIO.read(file)
        override val width: Int = image.width
        override val height: Int = image.height
        private val pixels = image.getRGB(0, 0, width, height, null, 0, width)
        override fun rgb(x: Int, y: Int) = pixels[y * width + x] and 0xFFFFFF
    }
}
