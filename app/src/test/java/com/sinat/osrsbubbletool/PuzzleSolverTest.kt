package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

// Checks the Puzzle Box solver on the PC: scrambles boards, solves them, and plays the moves to make
// sure they really end on the finished picture.
class PuzzleSolverTest {

    // Makes a scramble the way the game does: many random slides from the finished board
    private fun scramble(random: Random, slides: Int): IntArray {
        val b = IntArray(25) { it }
        var blank = 24
        repeat(slides) {
            val r = blank / 5
            val c = blank % 5
            val options = buildList {
                if (r > 0) add(blank - 5); if (r < 4) add(blank + 5)
                if (c > 0) add(blank - 1); if (c < 4) add(blank + 1)
            }
            val next = options[random.nextInt(options.size)]
            b[blank] = b[next]; b[next] = 24; blank = next
        }
        return b
    }

    // Plays the moves (each the position of the tile to tap) and returns the board at the end
    private fun play(start: IntArray, moves: List<Int>): IntArray {
        val b = start.copyOf()
        for (m in moves) {
            val blank = b.indexOf(24)
            assertEquals("each move must be next to the empty space", 1,
                kotlin.math.abs(m / 5 - blank / 5) + kotlin.math.abs(m % 5 - blank % 5))
            b[blank] = b[m]; b[m] = 24
        }
        return b
    }

    @Test
    fun solvesScrambles() {
        val random = Random(7)
        val started = System.currentTimeMillis()
        var total = 0
        for (i in 0 until 20) {
            val board = scramble(random, if (i < 5) 30 else 2000)   // a few nearly solved (re-plans), the rest fresh
            val moves = PuzzleSolver.solve(board)
            assertNotNull("no solution for scramble $i", moves)
            assertTrue("scramble $i not solved", play(board, moves!!).contentEquals(IntArray(25) { it }))
            total += moves.size
            println("MOVES $i: ${moves.joinToString(",")}")
        }
        println("20 puzzles solved, ${total / 20} moves on average, ${System.currentTimeMillis() - started} ms")
    }

    // Stop tapped while a hard scramble is being worked out: the search gives up straight away (no answer),
    // instead of running on in the background next to the next scan's search
    @Test
    fun givesUpWhenStopped() {
        val random = Random(11)
        repeat(20) {
            val board = scramble(random, 2000)
            // Never stopped: the same answer as without the check, and how often it asked whether to stop
            var asks = 0
            val unstopped = PuzzleSolver.solve(board) { asks++; false }
            assertEquals("the check mustn't change the answer", PuzzleSolver.solve(board), unstopped)
            if (asks < 3) return@repeat   // solved too quickly to stop part way: try a harder scramble

            // Stopped from the second ask on: no answer, and no more work after a couple of asks
            var asked = 0
            val moves = PuzzleSolver.solve(board) { asked++ >= 1 }
            assertEquals("a stopped search gives no answer", null, moves)
            assertTrue("it gave up at once, not at the end ($asked of $asks asks)", asked <= 4)
            return
        }
        throw AssertionError("no scramble was hard enough to stop part way")
    }
}
