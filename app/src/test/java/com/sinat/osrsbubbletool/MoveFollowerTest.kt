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

    @Test
    fun theLastPlannedMoveFinishes() {
        val f = MoveFollower(settleMs = 160, lookahead = 6)
        f.start(listOf(19), board(), keepLooks = false)
        f.seeLooks(looks())
        f.look(18, 0)
        f.seeLooks(looks(18, 19))
        assertTrue(f.look(19, 40) is MoveFollower.Event.Moved)
        assertTrue(f.done)
    }
}
