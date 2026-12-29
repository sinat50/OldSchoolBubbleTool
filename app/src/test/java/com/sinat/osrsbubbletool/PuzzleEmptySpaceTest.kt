package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Test

// Finding a puzzle box's empty space by its plain wood (PuzzleFinder.emptySpace), on made-up puzzles. The browns are the game's own.
class PuzzleEmptySpaceTest {

    // A 500 x 500 puzzle of plain grey tiles, with these places painted one colour each
    private fun plainPuzzle(vararg painted: Pair<Int, Int>) = object : LightBoxReader.PixelSource {
        override val width = 500
        override val height = 500
        override fun rgb(x: Int, y: Int) = painted.firstOrNull { it.first == (y / 100) * 5 + x / 100 }?.second ?: 0x707070
    }
    private val wholePuzzle = PanelFinder.Box(0, 0, 500, 500)

    // The empty space is plain brown: 55,28,0 in six puzzles and 73,46,4 in the Theatre of Blood one (the game's own
    // script for the puzzle window sets them; the brightness setting doesn't change them)
    @Test
    fun theEmptySpaceIsFoundByEitherBrown() {
        assertEquals(7, PuzzleFinder.emptySpace(plainPuzzle(7 to 0x371C00), wholePuzzle))
        assertEquals(18, PuzzleFinder.emptySpace(plainPuzzle(18 to 0x492E04), wholePuzzle))
        // no brown tile: none
        assertEquals(-1, PuzzleFinder.emptySpace(plainPuzzle(), wholePuzzle))
        // two: can't tell
        assertEquals(-1, PuzzleFinder.emptySpace(plainPuzzle(7 to 0x371C00, 18 to 0x492E04), wholePuzzle))
    }

    // The Tree puzzle's trunk is a plain brown too: 79,37,3 at the lowest brightness (it was once taken for a second
    // empty space). Raised to the other brightness settings' powers, as the game does to a picture's colours (1.158 /
    // 1.548 for 50%, 0.736 / 1.548 for the highest), it's 106,60,9 and 146,102,31. None of them is an empty space.
    @Test
    fun theTreesTrunkIsNotAnEmptySpace() {
        for (trunk in intArrayOf(0x4F2503, 0x6A3C09, 0x92661F)) {
            assertEquals(-1, PuzzleFinder.emptySpace(plainPuzzle(3 to trunk), wholePuzzle))
            // and with the real empty space beside it, that one is found
            assertEquals(12, PuzzleFinder.emptySpace(plainPuzzle(3 to trunk, 12 to 0x371C00), wholePuzzle))
        }
        // nor is a brown between the two empty-space browns (64,37,2), or one a little lighter than Theatre of Blood's
        assertEquals(-1, PuzzleFinder.emptySpace(plainPuzzle(3 to 0x402502), wholePuzzle))
        assertEquals(-1, PuzzleFinder.emptySpace(plainPuzzle(3 to 0x553808), wholePuzzle))
    }
}
