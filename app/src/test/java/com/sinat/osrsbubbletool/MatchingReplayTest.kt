package com.sinat.osrsbubbletool

import com.sinat.osrsbubbletool.ToaPuzzles.Symbol
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

// The matching puzzle's Watch on the owner's two recorded solves (October 2026) and another player's (scabaras_1, December 2026): picture by
// picture through the app's reader and its memory (ScabarasReader.Memory), as Watch does. The pictures aren't part of the project: they're in
// Documents\Androiddev\toa_recordings. Skipped without them.
//
// What's right was read off the pictures by eye. The tiles: L0 to L8 on the left board and R0 to R8 on the right, row by
// row from the top left, seen facing east.
//
// Any change to the reader must keep them all right.
class MatchingReplayTest {

    // A solve: the symbols you turned over, and the tiles that are matched by the end, each with the first picture it can be
    // glowing in (the one before still shows it unmatched, or 0 if it was matched from the start).
    private class Solve(val name: String, val symbols: Map<String, Symbol>, val matched: Map<String, Int>)

    private val tiles = (0 until 18).map { (if (it < 9) "L" else "R") + it % 9 }

    private val solves = listOf(
        // a whole solo solve: four pairs matched to start with, then these five
        Solve("matching_1",
            mapOf("L0" to Symbol.DIAMOND, "R2" to Symbol.DIAMOND, "L2" to Symbol.STAR, "R5" to Symbol.STAR, "L5" to Symbol.KNIVES,
                "R0" to Symbol.KNIVES, "L6" to Symbol.WIGGLE, "R3" to Symbol.WIGGLE, "L8" to Symbol.FOOT, "R8" to Symbol.FOOT),
            matched = listOf("L1", "L3", "L4", "L7", "R1", "R4", "R6", "R7").associateWith { 0 } + mapOf("L2" to 93, "R5" to 93,
                "L8" to 105, "R8" to 105, "L6" to 127, "R3" to 127, "L5" to 142, "R0" to 142, "L0" to 158, "R2" to 158)),
        // only the left board turned over, no new pair matched
        Solve("matching_2",
            mapOf("L3" to Symbol.DIAMOND, "L4" to Symbol.STAR, "L5" to Symbol.FOOT, "L6" to Symbol.KNIVES, "L7" to Symbol.WIGGLE),
            matched = setOf("L0", "L1", "L2", "L8", "R0", "R4", "R7", "R8").associateWith { 0 }),
        // another player's whole solo solve, on another phone, three pictures a second: the camera turns and zooms much more
        Solve("scabaras_1/matching",
            mapOf("L1" to Symbol.DIAMOND, "R8" to Symbol.DIAMOND, "L4" to Symbol.STAR, "R5" to Symbol.STAR, "L6" to Symbol.WIGGLE,
                "R4" to Symbol.WIGGLE, "L7" to Symbol.KNIVES, "R0" to Symbol.KNIVES, "L8" to Symbol.FOOT, "R2" to Symbol.FOOT),
            matched = listOf("L0", "L2", "L3", "L5", "R1", "R3", "R6", "R7").associateWith { 0 } + mapOf("L6" to 117, "R4" to 117,
                "L7" to 135, "R0" to 135, "L4" to 153, "R5" to 153, "L1" to 171, "R8" to 171, "L8" to 195, "R2" to 195)))

    @Test
    fun watchSolvesTheMatchingPuzzle() {
        val root = File(System.getenv("TOA_RECORDINGS") ?: "C:/Users/Tanis/Documents/Androiddev/toa_recordings")
        assumeTrue(solves.all { File(root, it.name).isDirectory })
        val wrong = solves.parallelStream().map { check(it, File(root, it.name)) }.toList().flatten()
        assertEquals("", wrong.joinToString("\n"))
    }

    private fun check(solve: Solve, folder: File): List<String> {
        val video = solve.name.startsWith("scabaras")
        val memory = ScabarasReader.Memory()
        val wrong = LinkedHashSet<String>()
        // (the video smears the compass, so its direction, read off with softer rules, comes from a file)
        val compass = if (!video) emptyMap() else File(folder.parentFile, "compass.txt").readLines()
            .associate { l -> l.split(" ").let { it[0].toInt() to Math.toRadians(180 + it[1].toDouble()).toFloat() } }
        val files = folder.listFiles { f -> f.name.startsWith("f") && (f.name.endsWith(".png") || f.name.endsWith(".jpg")) }!!.sortedBy { it.name }
        for ((n, f) in files.withIndex()) {
            val shot = Shot(f)
            val w = shot.width; val h = shot.height
            // the app's own Stop button (top left) and boards (bottom middle) are in the owner's pictures
            val skip = ToaReader.Skip { x, y -> !video && ((x < w * 0.1f && y < h * 0.13f) || (y > h * 0.76f && x > w * 0.38f && x < w * 0.66f)) }
            val now = if (video) n * 333L else f.name.removePrefix("f_").removeSuffix(".png").toLong()
            memory.look(shot, skip, now, compass[390 + n / 3])
            val seen = memory.matching
            for ((t, symbol) in seen.symbols) if (solve.symbols[tiles[t]] != symbol) wrong.add("${tiles[t]} is ${symbol.name}")
            for (t in seen.done) {
                val from = solve.matched[tiles[t]]
                if (from == null) wrong.add("${tiles[t]} matched") else if (n < from) wrong.add("${tiles[t]} matched too early ($n)")
            }
        }
        val seen = memory.matching
        val missed = solve.symbols.filter { (tile, symbol) -> seen.symbols[tiles.indexOf(tile)] != symbol }.map { (tile, symbol) -> "$tile ${symbol.name}" } +
            solve.matched.keys.filter { tiles.indexOf(it) !in seen.done }.map { "$it matched" }
        return wrong.map { "${solve.name}: says $it" } + missed.map { "${solve.name}: missed $it" }
    }

    private class Shot(file: File) : LightBoxReader.PixelSource {
        private val image = ImageIO.read(file)
        override val width: Int = image.width
        override val height: Int = image.height
        private val pixels = image.getRGB(0, 0, width, height, null, 0, width)
        override fun rgb(x: Int, y: Int) = pixels[y * width + x] and 0xFFFFFF
    }
}
