package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// The Puzzle Box Solver's file of tile summaries: it has every puzzle, and says which tiles look alike. (Whether the tiles
// are recognised on a screen: PuzzleAllBoxesTest, from the wiki's pictures, and PuzzleScreenshotsTest.)
class PuzzleTilesTest {

    private val puzzles by lazy { TileMatcher.readPuzzles(File("src/main/assets/puzzle_tiles.bin").readBytes()) }

    @Test fun the_file_has_all_seven_puzzles() {
        assertEquals(listOf("Castle", "Tree", "Troll", "Zulrah", "Cerberus", "Gnome child", "Theatre of Blood"), puzzles.map { it.name })
        for (puzzle in puzzles) assertEquals(25, puzzle.tiles.size)
    }

    // The look-alike tiles, as the game's own files show them (.scratch/puzzle-box-cache/findings.md, part 4): the
    // Castle's 5 and 9 differ only in a strip along the top, the Tree's 0 and 4 only in the bottom right corner, and
    // its 10 and 14 only in the top left corner. No other puzzle has any.
    @Test fun the_file_lists_the_look_alike_tiles_and_their_corners() {
        val pairs = puzzles.associate { p -> p.name to p.lookAlikes.map { it.a to it.b } }
        assertEquals(listOf(5 to 9), pairs["Castle"])
        assertEquals(listOf(0 to 4, 10 to 14), pairs["Tree"])
        for (name in listOf("Troll", "Zulrah", "Cerberus", "Gnome child", "Theatre of Blood")) {
            assertEquals(name, emptyList<Pair<Int, Int>>(), pairs[name])
        }
        val castle = puzzles[0].lookAlikes[0]
        assertTrue("the Castle's strip is along the top", castle.top < 0.1f && castle.bottom < 0.25f && castle.left < 0.1f)
        val treetop = puzzles[1].lookAlikes[0]
        assertTrue("the Tree's 0 and 4: bottom right", treetop.left > 0.5f && treetop.top > 0.7f && treetop.right > 0.9f && treetop.bottom > 0.9f)
        val sky = puzzles[1].lookAlikes[1]
        assertTrue("the Tree's 10 and 14: top left", sky.left < 0.1f && sky.top < 0.1f && sky.right < 0.25f && sky.bottom < 0.25f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun turns_away_another_file() { TileMatcher.readPuzzles(ByteArray(40)) }
}
