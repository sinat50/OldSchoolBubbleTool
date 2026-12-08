package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Test

// How many planned moves a look shows were made (PuzzleFinder.movesMade). A fast player can make several moves within
// one game tick, so the guide allows for being a few moves behind; the tiles that changed tell which moves really
// happened. Both cases below were found with the practice puzzle on the emulator (November 2026). Worked out by hand
// on a 5 x 5 board, places numbered 0-24 left to right, top to bottom.
class PuzzleRoundTripTest {

    // From 18, the plan goes round the square 18, 19, 24, 23 (tap 19, 24, 23, then 18 again), then on to 13 and 12
    private val square = listOf(19, 24, 23, 18, 13, 12)

    @Test
    fun roundASquareCountsAsFourMoves() {
        // the empty space is back at 18; the tiles at 19, 24 and 23 moved round
        assertEquals(4, PuzzleFinder.movesMade(square, 0, 18, 18, setOf(19, 24, 23), 6))
        // two of the three changed visibly (the third looks like the tile before it)
        assertEquals(4, PuzzleFinder.movesMade(square, 0, 18, 18, setOf(19, 23), 6))
    }

    @Test
    fun nothingHappensUntilTheTilesChange() {
        assertEquals(0, PuzzleFinder.movesMade(square, 0, 18, 18, emptySet(), 6))
        assertEquals(0, PuzzleFinder.movesMade(square, 0, 18, 18, null, 6))
        // something over tile 7 (the bubble dragged over the puzzle, say): not a move
        assertEquals(0, PuzzleFinder.movesMade(square, 0, 18, 18, setOf(7), 6))
        assertEquals(0, PuzzleFinder.movesMade(square, 0, 18, 18, setOf(19, 24, 23, 7), 6))
        // going round takes 4 moves; with only 3 looked ahead it can't be counted
        assertEquals(0, PuzzleFinder.movesMade(square, 0, 18, 18, setOf(19, 24, 23), 3))
    }

    @Test
    fun plannedMovesAhead() {
        // one move: the empty space goes from 18 to 19, the tile from 19 is now at 18
        assertEquals(1, PuzzleFinder.movesMade(square, 0, 18, 19, setOf(18, 19), 6))
        // two at once: 18 -> 19 -> 24; the tile at 19 changed on the way
        assertEquals(2, PuzzleFinder.movesMade(square, 0, 18, 24, setOf(18, 19, 24), 6))
        // without the tiles' looks, as before
        assertEquals(2, PuzzleFinder.movesMade(square, 0, 18, 24, null, 6))
    }

    // The empty space at 6, the plan: 1, 0, 5, 10, 11, 12 (round the square 0, 1, 5, 6, then 10, 11 below it)
    private val plan = listOf(1, 0, 5, 10, 11, 12)

    @Test
    fun oneStepOffThePlanIsNotFiveMovesAlongIt() {
        // the plan `square` goes round and back through 18, then on to 13. A tap on 13 straight away leaves the empty
        // space where 5 planned moves would, but only 18 and 13 changed: the two ends, which change with any move
        assertEquals(0, PuzzleFinder.movesMade(square, 0, 18, 13, setOf(18, 13), 6))
        // the 5 moves really made: tiles on the way round changed too
        assertEquals(5, PuzzleFinder.movesMade(square, 0, 18, 13, setOf(18, 13, 19, 24, 23), 6))
    }

    // Steps back (PuzzleFinder.movesBack): the trail is where the empty space has been, ending where it is now
    @Test
    fun stepsBackAlongTheTrail() {
        // 18 -> 19 -> 24, then the last move undone: the empty space back at 19, those two tiles changed
        assertEquals(1, PuzzleFinder.movesBack(listOf(18, 19, 24), 24, 19, setOf(19, 24), 6))
        // both undone at once: back at 18, with 19 changed on the way
        assertEquals(2, PuzzleFinder.movesBack(listOf(18, 19, 24), 24, 18, setOf(18, 19, 24), 6))
        // back at 18 but nothing changed on the way: not two steps back (it can't be: 18 isn't next to 24)
        assertEquals(0, PuzzleFinder.movesBack(listOf(18, 19, 24), 24, 18, setOf(18, 24), 6))
        // a tile off the way back changed too: not a step back
        assertEquals(0, PuzzleFinder.movesBack(listOf(18, 19, 24), 24, 19, setOf(19, 24, 7), 6))
        // a place the empty space hasn't been: not a step back
        assertEquals(0, PuzzleFinder.movesBack(listOf(18, 19, 24), 24, 23, setOf(23, 24), 6))
        // no moves made yet
        assertEquals(0, PuzzleFinder.movesBack(listOf(18), 18, 13, setOf(13, 18), 6))
        // without the tiles' looks, one step back can still be told, two can't
        assertEquals(1, PuzzleFinder.movesBack(listOf(18, 19, 24), 24, 19, null, 6))
        assertEquals(0, PuzzleFinder.movesBack(listOf(18, 19, 24), 24, 18, null, 6))
    }

    @Test
    fun anUndoIsNotFiveMovesAhead() {
        // the player tapped 11, putting back the tile they had just moved: the empty space is at 11, which is also
        // where 5 planned moves would leave it, but only 6 and 11 changed
        assertEquals(0, PuzzleFinder.movesMade(plan, 0, 6, 11, setOf(6, 11), 6))
        // the 5 planned moves really made: the tiles on the way changed too
        assertEquals(5, PuzzleFinder.movesMade(plan, 0, 6, 11, setOf(6, 1, 0, 5, 10, 11), 6))
    }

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

    @Test
    fun changedTilesComparesTheEightSpotsOfEachTile() {
        val before = IntArray(200) { 0x404040 }
        val after = before.copyOf()
        after[19 * 8 + 2] = 0x444444      // tile 19's third spot: +4 each, 12 in all: not quite enough
        after[3 * 8 + 7] = 0x454545       // tile 3's last spot: +5 each, 15 in all: changed
        after[8 * 8 + 1] = -1             // off the screen: not compared
        assertEquals(setOf(3), PuzzleFinder.changedTiles(before, after))
    }
}
