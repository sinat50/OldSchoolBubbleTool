package com.sinat.osrsbubbletool

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// The Puzzle Box guide following your moves (MoveFollower), look by look, on made-up looks. Places are numbered 0-24
// left to right, top to bottom; tile 24 is the empty space. Worked out by hand.
class MoveFollowerTest {

    // The empty space at 18, the plan: round the square 18, 19, 24, 23 (tap 19, 24, 23, then 18 again), then 13 and 12
    private val plan = listOf(19, 24, 23, 18, 13, 12)

    // A board with the empty space at 18 (tile 18 is at 24 instead)
    private fun board() = IntArray(25) { it }.also { it[18] = 24; it[24] = 18 }

    // The tiles' looks (8 spots a tile, as PuzzleFinder.tileLooks gives them): these tiles look different from before
    private fun looks(vararg changed: Int) = IntArray(25 * 8) { i -> if (i / 8 in changed) 0x808080 else 0x404040 }

    // A follower that has started the plan and seen the board once as it was read
    private fun started() = MoveFollower(settleMs = 160, lookahead = 6).apply {
        start(plan, board(), keepLooks = false)
        seeLooks(looks())
        assertNull(look(18, 0))
    }

    @Test
    fun aPlannedMoveCountsOnTheFirstLook() {
        val f = started()
        f.seeLooks(looks(18, 19))
        assertTrue(f.look(19, 40) is MoveFollower.Event.Moved)
        assertEquals(1, f.step)
        assertEquals(19, f.empty)
        // the tile from 19 slid into 18
        assertEquals(19, f.board!![18])
        assertEquals(24, f.board!![19])
    }

    @Test
    fun oneStepOffThePlanWaitsForASecondLookThenKnowsTheBoard() {
        val f = started()
        // tile 17 tapped instead of 19: not the plan, so one look isn't enough
        f.seeLooks(looks(17, 18))
        assertNull(f.look(17, 40))
        // the screen unchanged a moment later: still not long enough
        assertNull(f.look(null, 80))
        // seen again: the new board is known without reading the tiles
        val e = f.look(17, 120)
        assertTrue(e is MoveFollower.Event.OffPlan)
        val b = (e as MoveFollower.Event.OffPlan).board
        assertEquals(24, b[17])
        assertEquals(17, b[18])
        assertEquals(17, f.empty)
        assertEquals(0, f.step)
    }

    @Test
    fun aJumpReadsOnlyTheChangedPlacesAgain() {
        val f = started()
        // the empty space now at 8, with 13 changed on the way (two moves at once, off the plan)
        f.seeLooks(looks(18, 13, 8))
        assertNull(f.look(8, 40))
        // seen once, but standing for 160 ms counts too
        val e = f.look(null, 200)
        assertTrue(e is MoveFollower.Event.Reread)
        assertEquals(setOf(8, 13, 18), (e as MoveFollower.Event.Reread).free)
        assertEquals(8, f.empty)
    }

    @Test
    fun roundASquareCountsOnceSeenTwice() {
        val f = started()
        // the empty space back at 18, but 19, 24 and 23 moved round
        f.seeLooks(looks(19, 24, 23))
        assertNull(f.look(18, 40))
        assertTrue(f.look(18, 80) is MoveFollower.Event.Moved)
        assertEquals(4, f.step)
        assertEquals(18, f.empty)
        // the tiles went round: 19's tile to 18 and on to 23, 24's to 19, 23's to 24; the empty space back at 18
        val expected = board().also { it[18] = 24; it[19] = 18; it[24] = 23; it[23] = 19 }
        assertArrayEquals(expected, f.board)
    }

    @Test
    fun aGlitchIsNotAMove() {
        val f = started()
        // one look sees the empty space somewhere else, the next where it was, with nothing changed
        assertNull(f.look(17, 40))
        assertNull(f.look(18, 80))
        assertNull(f.look(null, 400))
        assertEquals(0, f.step)
        assertEquals(18, f.empty)
    }

    // ---- The game's jump back (December 2026, from the game's own scripts: .scratch/puzzle-box-cache/findings.md) ----
    // A tile moves on the screen the moment it's tapped. One second after the last move, the game draws the board as
    // its server has it: a tile whose tap hasn't reached the server yet jumps back, with no tap, and moves forward
    // again up to a second later. The guide follows the screen both ways and keeps its plan.

    @Test
    fun aTileThatJumpsBackStepsThePlanBackAtOnce() {
        val f = started()
        f.seeLooks(looks(18, 19))
        assertTrue(f.look(19, 40) is MoveFollower.Event.Moved)
        // the tile jumps back to 19: the screen looks as it did at the start, the empty space at 18 again.
        // Counted on the first look, with no new plan and nothing to read
        f.seeLooks(looks())
        val e = f.look(18, 1000)
        assertTrue(e is MoveFollower.Event.Back)
        assertEquals(1, (e as MoveFollower.Event.Back).moves)
        assertEquals(0, f.step)
        assertEquals(18, f.empty)
        assertEquals(plan, f.solution)
        assertArrayEquals(board(), f.board)
        // and forward again by itself a little later: the same planned move
        f.seeLooks(looks(18, 19))
        assertTrue(f.look(19, 1900) is MoveFollower.Event.Moved)
        assertEquals(1, f.step)
        assertEquals(19, f.board!![18])
    }

    @Test
    fun twoMovesJumpingBackTogetherStepBackTwo() {
        val f = started()
        f.seeLooks(looks(18, 19))
        assertTrue(f.look(19, 40) is MoveFollower.Event.Moved)
        f.seeLooks(looks(18, 19, 24))
        assertTrue(f.look(24, 400) is MoveFollower.Event.Moved)
        assertEquals(2, f.step)
        // both taps were still on their way: the screen goes back to the start in one go
        f.seeLooks(looks())
        val e = f.look(18, 1040)
        assertTrue(e is MoveFollower.Event.Back)
        assertEquals(2, (e as MoveFollower.Event.Back).moves)
        assertEquals(0, f.step)
        assertEquals(18, f.empty)
        assertArrayEquals(board(), f.board)
    }

    @Test
    fun afterAJumpBackTheServersBoardCanComeSeveralMovesAhead() {
        val f = started()
        f.seeLooks(looks(18, 19))
        assertTrue(f.look(19, 40) is MoveFollower.Event.Moved)
        f.seeLooks(looks())
        assertTrue(f.look(18, 1000) is MoveFollower.Event.Back)
        // the player tapped on along the plan meanwhile (those taps moved nothing on the screen, but reached the
        // server), so the server's board arrives three planned moves on: 19, 24 and 23 tapped, the empty space at 23
        f.seeLooks(looks(18, 19, 24, 23))
        assertTrue(f.look(23, 2200) is MoveFollower.Event.Moved)
        assertEquals(3, f.step)
        assertEquals(23, f.empty)
        // 19's tile went to 18, 24's (tile 18) to 19, 23's to 24
        val expected = board().also { it[18] = 19; it[19] = 18; it[24] = 23; it[23] = 24 }
        assertArrayEquals(expected, f.board)
    }

    @Test
    fun aJumpBackIsNotTakenForGoingOnRoundASquare() {
        // The empty space at 9. The plan: 8, 13, then round the square 13, 12, 7, 8 and back through 8 to 9, then 14
        // (taps 8, 13, 12, 7, 8, 9, 14)
        val start = IntArray(25) { it }.also { it[9] = 24; it[24] = 9 }
        val f = MoveFollower(settleMs = 160, lookahead = 6)
        f.start(listOf(8, 13, 12, 7, 8, 9, 14), start.copyOf(), keepLooks = false)
        f.seeLooks(looks())
        assertNull(f.look(9, 0))
        f.seeLooks(looks(9, 8))
        assertTrue(f.look(8, 40) is MoveFollower.Event.Moved)
        f.seeLooks(looks(9, 8, 13))
        assertTrue(f.look(13, 400) is MoveFollower.Event.Moved)
        assertEquals(2, f.step)
        // Both moves jump back: the empty space at 9 again, and 9, 8 and 13 look different. Four planned moves on
        // (12, 7, 8, 9) would put the empty space at 9 too, but they would have changed 12 and 7 as well.
        f.seeLooks(looks())
        val e = f.look(9, 1040)
        assertTrue(e is MoveFollower.Event.Back)
        assertEquals(2, (e as MoveFollower.Event.Back).moves)
        assertEquals(0, f.step)
        assertArrayEquals(start, f.board)
    }

    @Test
    fun aJumpBackPastTheStartOfThePlanPutsTheMoveBackInFront() {
        val f = started()
        // a move off the plan (17 instead of 19), seen twice: the new board is known
        f.seeLooks(looks(17, 18))
        assertNull(f.look(17, 40))
        val off = f.look(17, 80)
        assertTrue(off is MoveFollower.Event.OffPlan)
        // the new plan from there (the empty space at 17): 16, then 11
        f.start(listOf(16, 11), (off as MoveFollower.Event.OffPlan).board, keepLooks = true)
        assertNull(f.look(17, 120))
        // that off-plan move jumps back: the board is as it was, and the way on is to make the move again (tap 17),
        // then the new plan. No new plan has to be worked out
        f.seeLooks(looks())
        val e = f.look(18, 1000)
        assertTrue(e is MoveFollower.Event.Back)
        assertEquals(listOf(17, 16, 11), f.solution)
        assertEquals(0, f.step)
        assertEquals(18, f.empty)
        assertArrayEquals(board(), f.board)
    }

    @Test
    fun aJumpBackAfterTheLastMoveIsNotSolvedAnyMore() {
        val f = MoveFollower(settleMs = 160, lookahead = 6)
        f.start(listOf(19), board(), keepLooks = false)
        f.seeLooks(looks())
        f.look(18, 0)
        f.seeLooks(looks(18, 19))
        assertTrue(f.look(19, 40) is MoveFollower.Event.Moved)
        assertTrue(f.done)
        f.seeLooks(looks())
        assertTrue(f.look(18, 1000) is MoveFollower.Event.Back)
        assertEquals(false, f.done)
        assertEquals(0, f.step)
    }

    @Test
    fun aJumpBackOnlyCountsIfNothingElseChanged() {
        val f = started()
        f.seeLooks(looks(18, 19))
        assertTrue(f.look(19, 40) is MoveFollower.Event.Moved)
        // the empty space is back at 18, but tile 7 looks different too: not just the last move undone, so it isn't
        // taken on the first look, and once it has stood for 160 ms the changed places are read again
        f.seeLooks(looks(7))
        assertNull(f.look(18, 1000))
        val e = f.look(null, 1200)
        assertTrue(e is MoveFollower.Event.Reread)
        assertEquals(setOf(7, 18, 19), (e as MoveFollower.Event.Reread).free)
    }

    // The tiles' looks when every tile is one plain colour of its own (tile 0 black, each next one 10 lighter)
    private fun looksOf(board: IntArray) = IntArray(25 * 8) { i -> board[i / 8] * 0x0A0A0A }

    @Test
    fun tilesThatChangePlacesRoundAStillEmptySpaceAreReadAgain() {
        // The game draws its server's board, on which the tiles at 3, 4 and 8 have gone round (3's is at 4, 4's at 8,
        // 8's at 3), with the empty space where it was, at 18. No planned moves do that.
        val f = MoveFollower(settleMs = 160, lookahead = 6)
        f.start(plan, board(), keepLooks = false)
        f.seeLooks(looksOf(board()))
        assertNull(f.look(18, 0))
        val jumped = board().also { it[4] = 3; it[8] = 4; it[3] = 8 }
        f.seeLooks(looksOf(jumped))
        assertNull(f.look(18, 40))        // first seen
        assertNull(f.look(18, 80))        // not for long enough yet
        val e = f.look(18, 200)           // 160 ms on: those three places are read again
        assertTrue(e is MoveFollower.Event.Reread)
        assertEquals(setOf(3, 4, 8), (e as MoveFollower.Event.Reread).free)
    }

    @Test
    fun somethingDrawnOverTheTilesIsNotReadAgain() {
        val f = MoveFollower(settleMs = 160, lookahead = 6)
        f.start(plan, board(), keepLooks = false)
        f.seeLooks(looksOf(board()))
        assertNull(f.look(18, 0))
        // the bubble (dark charcoal, 42,38,34) dragged over the tiles at 3, 4 and 8: they look different, but not
        // like each other before
        val covered = looksOf(board()).also { for (place in listOf(3, 4, 8)) for (i in 0 until 8) it[place * 8 + i] = 0x2A2622 }
        f.seeLooks(covered)
        assertNull(f.look(18, 40))
        assertNull(f.look(18, 200))
        assertNull(f.look(18, 2000))
        assertEquals(0, f.step)
    }

    @Test
    fun steppingBackGoesNoFurtherThanTheMovesSeen() {
        val f = started()
        // no move made yet: the empty space turning up at 13 (next to 18) with only those two changed is a move off
        // the plan, as before, not a step back
        f.seeLooks(looks(13, 18))
        assertNull(f.look(13, 40))
        assertTrue(f.look(13, 80) is MoveFollower.Event.OffPlan)
    }

    // ---- Several moves within one look (found with the practice puzzle on the emulator, November 2026) ----

    @Test
    fun roundASquareCountsWithOneTileThatLooksTheSame() {
        val f = started()
        // 19, 24 and 23 moved round, but the tile now at 24 looks just like the one before it
        f.seeLooks(looks(19, 23))
        assertNull(f.look(18, 40))
        assertTrue(f.look(18, 80) is MoveFollower.Event.Moved)
        assertEquals(4, f.step)
    }

    @Test
    fun roundASquareCountsOnlyIfNothingElseChanged() {
        val f = started()
        // tile 7 looks different too (the bubble dragged over the puzzle, say)
        f.seeLooks(looks(19, 24, 23, 7))
        for (now in 40L..400L step 40) assertNull(f.look(18, now))
        assertEquals(0, f.step)
    }

    @Test
    fun movesFurtherOnThanItLooksAheadAreNotCounted() {
        // looking only 3 moves ahead, the 4 moves round the square can't be told
        val f = MoveFollower(settleMs = 160, lookahead = 3)
        f.start(plan, board(), keepLooks = false)
        f.seeLooks(looks())
        assertNull(f.look(18, 0))
        f.seeLooks(looks(19, 24, 23))
        for (now in 40L..400L step 40) assertNull(f.look(18, now))
        assertEquals(0, f.step)
    }

    @Test
    fun fiveMovesRoundASquareAndOnCountAtOnce() {
        val f = started()
        // round 19, 24, 23 and back through 18 to 13, all in one look: the tiles on the way round changed too (a tap on
        // 13 straight away changes only 13 and 18: steppingBackGoesNoFurtherThanTheMovesSeen)
        f.seeLooks(looks(18, 13, 19, 24, 23))
        assertTrue(f.look(13, 40) is MoveFollower.Event.Moved)
        assertEquals(5, f.step)
        assertEquals(13, f.empty)
    }

    @Test
    fun aJumpBackWithNothingChangedOnTheWayIsReadAgain() {
        val f = started()
        f.seeLooks(looks(18, 19))
        assertTrue(f.look(19, 40) is MoveFollower.Event.Moved)
        f.seeLooks(looks(18, 19, 24))
        assertTrue(f.look(24, 400) is MoveFollower.Event.Moved)
        // the empty space back at 18, but 19, which both moves went through, looks the same as before: not two steps back
        f.seeLooks(looks(19))
        assertNull(f.look(18, 1040))
        val e = f.look(18, 1080)
        assertTrue(e is MoveFollower.Event.Reread)
        assertEquals(setOf(18, 24), (e as MoveFollower.Event.Reread).free)
    }

    // Theatre of Blood's dark tiles at the lowest brightness differ by as little as 13 to 16 (red, green and blue added up) at
    // the spots compared. A change of 12 is too little to be a tile, and a spot off the screen (-1) says nothing. (Two moves
    // at once, so the tile between them has to be seen to have changed.)
    @Test
    fun tilesThatDifferOnlyALittleStillCount() {
        val f = started()
        val now = looks()
        for (tile in listOf(18, 19, 24)) now[tile * 8 + 2] = 0x454545      // 15 more, at one of their eight spots
        now[7 * 8 + 1] = 0x444444           // 12 more
        now[3 * 8 + 4] = -1
        f.seeLooks(now)
        assertTrue(f.look(24, 40) is MoveFollower.Event.Moved)
        assertEquals(2, f.step)
    }

    // ---- The tiles' looks not known (none taken yet): only where the empty space is ----

    @Test
    fun withoutTheTilesLooksAPlannedPlaceCountsOnceSeenTwice() {
        val f = MoveFollower(settleMs = 160, lookahead = 6)
        f.start(plan, board(), keepLooks = false)
        assertNull(f.look(18, 0))
        assertNull(f.look(24, 40))          // two planned moves on, seen once
        assertTrue(f.look(24, 80) is MoveFollower.Event.Moved)
        assertEquals(2, f.step)
        // and one step back can be told
        assertNull(f.look(19, 1000))
        assertTrue(f.look(19, 1040) is MoveFollower.Event.Back)
        assertEquals(1, f.step)
    }

    @Test
    fun withoutTheTilesLooksTwoStepsBackAreReadAgain() {
        val f = MoveFollower(settleMs = 160, lookahead = 6)
        f.start(listOf(19, 24), board(), keepLooks = false)
        assertNull(f.look(18, 0))
        assertNull(f.look(24, 40))
        assertTrue(f.look(24, 80) is MoveFollower.Event.Moved)
        assertNull(f.look(18, 1000))
        val e = f.look(18, 1040)
        assertTrue(e is MoveFollower.Event.Reread)
        assertNull("the whole board", (e as MoveFollower.Event.Reread).free)
    }
}
