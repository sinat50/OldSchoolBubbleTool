package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Test

// The Underground Pass grid: which squares to try next, and when a way across is known. The rules are the OSRS Wiki's
// (Underground Pass, "The grid"): you start in the east, and never need to go back east, diagonally, or north or south on
// the middle column. Squares are written as in the page: 5 rows, north first, west on the left; s = safe, x = trap.
class PassGridTest {

    private fun marks(vararg rows: String) = rows.joinToString("").map { when (it) { 's' -> '1'; 'x' -> '2'; else -> '0' } }.joinToString("")
    // "north row, east column" as row 1 to 5 from the north and column 1 to 5 from the west
    private fun squares(vararg at: Pair<Int, Int>) = at.map { (row, col) -> (row - 1) * 5 + col - 1 }.toSet()

    @Test
    fun youStartOnAnySquareOfTheEastColumn() {
        val grid = QuestSolvers.passGrid(marks(".....", ".....", ".....", ".....", "....."))
        assertEquals(squares(1 to 5, 2 to 5, 3 to 5, 4 to 5, 5 to 5), grid.tryNext)
    }

    @Test
    fun fromASafeSquareYouGoWestNorthOrSouth() {
        val grid = QuestSolvers.passGrid(marks(".....", ".....", "....s", ".....", "....."))
        assertEquals(squares(3 to 4, 2 to 5, 4 to 5), grid.tryNext)
    }

    @Test
    fun onTheMiddleColumnYouOnlyGoWest() {
        val grid = QuestSolvers.passGrid(marks(".....", ".....", "..sss", ".....", "....."))
        assertEquals(squares(3 to 2, 2 to 4, 4 to 4, 2 to 5, 4 to 5), grid.tryNext)
    }

    @Test
    fun withEveryWayOnTrappedYouStartFromAnotherEastSquare() {
        val grid = QuestSolvers.passGrid(marks(".....", "....x", "...xs", "....x", "....."))
        assertEquals(squares(1 to 5, 5 to 5), grid.tryNext)
    }

    // Only the second row's middle square isn't trapped, so every way across goes through it
    @Test
    fun squaresThatCantLeadAcrossArentSuggested() {
        val grid = QuestSolvers.passGrid(marks("..x..", "....s", "..xx.", "..x..", "..x.."))
        assertEquals(squares(2 to 4, 1 to 5), grid.tryNext)
        val walled = QuestSolvers.passGrid(marks("..x..", "..x..", "..x..", "..x..", "..x.."))
        assertEquals(emptySet<Int>(), walled.tryNext)
    }

    @Test
    fun aSafeSquareCountsOnlyOnceItsJoinedToTheEastSide() {
        val grid = QuestSolvers.passGrid(marks(".....", ".....", "s....", ".....", "....."))
        assertEquals(squares(1 to 5, 2 to 5, 3 to 5, 4 to 5, 5 to 5), grid.tryNext)
    }

    @Test
    fun aSafeWayAllTheWayWestIsYourPath() {
        val grid = QuestSolvers.passGrid(marks(".....", "ss...", ".ssss", "....s", "....x"))
        assertEquals(squares(3 to 5, 3 to 4, 3 to 3, 3 to 2, 2 to 2, 2 to 1).toList(), grid.path)
        assertEquals(emptySet<Int>(), grid.tryNext)   // nothing left to find out
        // two safe squares that only touch at a corner aren't a way across
        assertEquals(null, QuestSolvers.passGrid(marks(".....", "ss...", "..sss", ".....", ".....")).path)
    }
}
