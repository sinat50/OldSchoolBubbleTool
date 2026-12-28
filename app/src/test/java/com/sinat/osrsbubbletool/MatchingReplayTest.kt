package com.sinat.osrsbubbletool

import com.sinat.osrsbubbletool.ToaPuzzles.Symbol
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

// The matching puzzle's Watch on the owner's two recorded solves (October 2026): picture by picture through the app's
// reader and its memory (ToaReader), carrying the boards from one picture to the next as Watch does. The pictures aren't
// part of the project: they're in Documents\Androiddev\toa_recordings (f_<time>.png). Skipped without them.
//
// What's right was read off the pictures by eye. The tiles: L0 to L8 on the left board and R0 to R8 on the right, row by
// row from the top left, seen facing east.
//
// Any change to the reader must keep both right. To see which boards it considered in one picture, set MATCH_DEBUG to its
// solve and number ("matching_2 62") and run this test with --rerun: they're printed.
class MatchingReplayTest {

    // A solve: the symbols you turned over, and the tiles that are matched by the end, each with the first picture it can be
    // glowing in (the one before still shows it unmatched, or 0 if it was matched from the start).
    // today: what Watch still gets wrong (27 December 2026): tiles it takes for matched or gives a symbol that aren't, and
    // symbols it never sees. A to-do list: shorten it when Watch gets better.
    private class Solve(val name: String, val symbols: Map<String, Symbol>, val matched: Map<String, Int>,
                        val wrongToday: Set<String> = emptySet(), val missedToday: Set<String> = emptySet())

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
            matched = setOf("L0", "L1", "L2", "L8", "R0", "R4", "R7", "R8").associateWith { 0 },
            wrongToday = setOf("L4 matched", "L7 matched", "R1 matched", "R2 matched", "R1 is STAR"),
            missedToday = setOf("L3 DIAMOND", "L6 KNIVES")))

    @Test
    fun watchSolvesTheMatchingPuzzle() {
        val root = File(System.getenv("TOA_RECORDINGS") ?: "C:/Users/Tanis/Documents/Androiddev/toa_recordings")
        assumeTrue(solves.all { File(root, it.name).isDirectory })
        val wrong = solves.parallelStream().map { check(it, File(root, it.name)) }.toList().flatten()
        assertEquals("", wrong.joinToString("\n"))
    }

    private fun check(solve: Solve, folder: File): List<String> {
        val memory = ToaReader.MatchMemory()
        val work = ToaReader.MatchWork()
        var previous: ToaReader.MatchBoards? = null
        val wrong = LinkedHashSet<String>()
        val debug = System.getenv("MATCH_DEBUG")
        for ((n, f) in folder.listFiles { f -> f.name.startsWith("f_") && f.name.endsWith(".png") }!!.sortedBy { it.name }.withIndex()) {
            val shot = Shot(f)
            val w = shot.width; val h = shot.height
            // the app's own Stop button (top left) and boards (bottom middle) are in these pictures
            val skip = ToaReader.Skip { x, y -> (x < w * 0.1f && y < h * 0.13f) || (y > h * 0.76f && x > w * 0.38f && x < w * 0.66f) }
            if (debug == "${solve.name} $n") ToaReader.debugLog = { println(it) }
            val boards = ToaReader.findMatchBoards(shot, skip, previous, work)
            if (debug == "${solve.name} $n") ToaReader.debugLog = null
            if (boards == null) continue
            previous = boards
            memory.merge(ToaReader.readMatchTiles(shot, boards, skip, memory.allowed), boards, w, f.name.removePrefix("f_").removeSuffix(".png").toLong())
            for ((t, symbol) in memory.symbols) if (solve.symbols[tiles[t]] != symbol) wrong.add("${tiles[t]} is ${symbol.name}")
            for (t in memory.done) {
                val from = solve.matched[tiles[t]]
                if (from == null) wrong.add("${tiles[t]} matched") else if (n < from) wrong.add("${tiles[t]} matched too early")
            }
        }
        val missed = solve.symbols.filter { (tile, symbol) -> memory.symbols[tiles.indexOf(tile)] != symbol }.map { (tile, symbol) -> "$tile ${symbol.name}" } +
            solve.matched.keys.filter { tiles.indexOf(it) !in memory.done }.map { "$it matched" }
        return (wrong - solve.wrongToday).map { "${solve.name}: says $it" } + (missed - solve.missedToday).map { "${solve.name}: missed $it" }
    }

    private class Shot(file: File) : LightBoxReader.PixelSource {
        private val image = ImageIO.read(file)
        override val width: Int = image.width
        override val height: Int = image.height
        private val pixels = image.getRGB(0, 0, width, height, null, 0, width)
        override fun rgb(x: Int, y: Int) = pixels[y * width + x] and 0xFFFFFF
    }
}
