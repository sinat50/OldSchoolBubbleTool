package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

// The Puzzle Box guide (MoveFollower) played against a made-up game that moves tiles the way the real one does, with
// a made-up player who follows the guide at different speeds. Nothing here is a picture: the "screen" is just which
// tile is where.
//
// How the game moves tiles, from its own scripts for the puzzle window (.scratch/puzzle-box-cache/findings.md, part 1;
// the practice app in tools/puzzle-sim works the same way):
// - A tap moves its tile on the screen at once if it's next to the empty space, and goes to the server either way
//   (taking 50 ms). The empty space itself can't be tapped.
// - The server uses the taps that have reached it on its tick, every 600 ms, by its own copy of the board. Its board
//   comes back 50 ms after a tick that changed it.
// - The screen shows the server's board 1 second after the last tile the phone moved (as that stood when the board
//   arrived), or at once if that's already past. If it differs from the screen, tiles jump with no tap.
//
// What must hold, whatever the player's speed: the puzzle ends solved on the screen and on the server with the guide
// saying so, and the guide's own board is the screen's whenever the screen has stood still for a moment. When the
// server uses every tap in order, a player who taps no faster than they can see is never re-planned or read again:
// every jump is a step back or forward along the plan. A faster player's taps can land after a jump back they haven't
// seen yet, and now and then such a tap is one move on the screen's board and another on the server's: then the
// screen jumps to a board off the plan, and the tiles are read again (a few times in 40 puzzles).
class MoveFollowerGameTest {

    private companion object {
        const val STEP_MS = 20L         // the made-up clock's step
        const val LOOK_MS = 40L         // the guide looks this often (PuzzleBoxTool.TRACK_INTERVAL_MS)
        const val TICK_MS = 600L
        const val HALF_PING_MS = 50L
        const val SERVER_WAIT_MS = 1000L
        const val REACTION_MS = 260L    // the player taps by the guide as it was this long ago
        const val EMPTY = TileMatcher.EMPTY
    }

    private fun neighbours(place: Int) = listOfNotNull(
        if (place >= 5) place - 5 else null, if (place < 20) place + 5 else null,
        if (place % 5 > 0) place - 1 else null, if (place % 5 < 4) place + 1 else null)

    private fun slide(b: IntArray, place: Int): Boolean {
        val empty = b.indexOf(EMPTY)
        if (place !in neighbours(empty)) return false
        b[empty] = b[place]; b[place] = EMPTY
        return true
    }

    private fun shuffled(random: Random, slides: Int): IntArray {
        val board = IntArray(25) { it }
        var last = -1
        repeat(slides) {
            val empty = board.indexOf(EMPTY)
            val next = neighbours(empty).filter { it != last }.random(random)
            slide(board, next); last = empty
        }
        return board
    }

    // The tiles' looks as PuzzleFinder.tileLooks gives them (8 spots a tile): here each tile is one plain colour of its
    // own, 10 apart in red, green and blue from the next tile's
    private fun looks(board: IntArray) = IntArray(25 * 8) { i -> board[i / 8] * 0x0A0A0A }

    private class Outcome(val solved: Boolean, val taps: Int, val jumps: Int, val stepsBack: Int, val newPlans: Int,
                          val rereads: Int, val wrongBoard: Int, val ms: Long)

    // One whole puzzle. gap: the time between the player's taps, in ms (a range, picked at random each time);
    // rule: how the server uses several taps that reached it in one tick ("queue": all in order, "one": one per tick,
    // "last": only the last)
    private fun play(seed: Int, gap: IntRange, rule: String = "queue", mistakeEvery: Int = 0): Outcome {
        val random = Random(seed)
        val screen = shuffled(random, 40)
        val server = screen.copyOf()
        val follower = MoveFollower(settleMs = 160, lookahead = 6)
        follower.start(PuzzleSolver.solve(screen)!!, screen.copyOf(), keepLooks = false)

        val sent = ArrayList<LongArray>()            // taps on their way: (arrives at, place)
        val arriving = ArrayList<Pair<Long, IntArray>>()   // the server's board on its way back: (arrives at, board)
        var received: IntArray? = null
        var drawAt = 0L
        var lastMoveAt = -10_000L
        var screenChangedAt = 0L
        val shown = ArrayDeque<Pair<Long, List<Int>>>()   // what the guide showed and when (for the player's reaction)
        var tapsSinceShown = ArrayList<Long>()       // when the player's own taps were made
        var nextTap = 1000L
        var taps = 0; var jumps = 0; var stepsBack = 0; var newPlans = 0; var rereads = 0; var wrongBoard = 0
        var solvedSince = -1L
        var now = 0L
        while (now < 10 * 60_000L) {
            now += STEP_MS
            // the server's tick
            if (now % TICK_MS == 0L) {
                val arrived = sent.filter { it[0] <= now }
                val use = when (rule) { "one" -> arrived.take(1); "last" -> arrived.takeLast(1); else -> arrived }
                sent.removeAll((if (rule == "last") arrived else use).toSet())
                var took = false
                for (tap in use) if (slide(server, tap[1].toInt())) took = true
                if (took) arriving += (now + HALF_PING_MS) to server.copyOf()
            }
            // the server's board reaches the phone
            for (a in arriving.filter { it.first <= now }) {
                arriving.remove(a)
                received = a.second
                drawAt = if (now > lastMoveAt + SERVER_WAIT_MS) now else lastMoveAt + SERVER_WAIT_MS
            }
            // and is drawn
            val draw = received
            if (draw != null && now >= drawAt) {
                received = null
                if (!draw.contentEquals(screen)) { draw.copyInto(screen); jumps++; screenChangedAt = now }
            }
            // the player's tap, by the guide as it was a moment ago (what the player has had time to see): the taps
            // made since then have used up that many of its outlined tiles, so the next tap is the one after those
            // (green, yellow, orange, red in turn)
            if (now >= nextTap) {
                nextTap = now + gap.random(random)
                while (shown.size > 1 && shown[1].first <= now - REACTION_MS) shown.removeFirst()
                val seen = shown.firstOrNull()
                if (seen != null && seen.first <= now - REACTION_MS) {
                    val since = tapsSinceShown.count { it > now - REACTION_MS }
                    var place = seen.second.getOrNull(since) ?: -1
                    if (place >= 0 && mistakeEvery > 0 && taps % mistakeEvery == mistakeEvery - 1) {
                        // a different tile next to the empty space, on purpose
                        place = neighbours(screen.indexOf(EMPTY)).firstOrNull { it != place } ?: place
                    }
                    if (place >= 0) {
                        taps++
                        tapsSinceShown.add(now)
                        if (screen[place] != EMPTY) {      // (the empty space has nothing to tap)
                            if (slide(screen, place)) { lastMoveAt = now; screenChangedAt = now }
                            sent += longArrayOf(now + HALF_PING_MS, place.toLong())
                        }
                    }
                }
                if (tapsSinceShown.size > 50) tapsSinceShown = ArrayList(tapsSinceShown.takeLast(10))
            }
            // the guide's look
            if (now % LOOK_MS == 0L) {
                follower.seeLooks(looks(screen))
                when (val event = follower.look(screen.indexOf(EMPTY), now)) {
                    is MoveFollower.Event.Back -> stepsBack++
                    is MoveFollower.Event.OffPlan -> {
                        newPlans++
                        follower.start(PuzzleSolver.solve(event.board)!!, event.board, keepLooks = true)
                    }
                    is MoveFollower.Event.Reread -> {
                        // the app takes a picture and reads the tiles again: here, the screen as it is
                        rereads++
                        follower.start(PuzzleSolver.solve(screen)!!, screen.copyOf(), keepLooks = false)
                    }
                    else -> {}
                }
                val guide = follower.solution.drop(follower.step).take(4)
                if (shown.lastOrNull()?.second != guide) shown.addLast(now to guide)
                // once the screen has stood still for half a second, the guide's own board is the screen's
                if (now - screenChangedAt == 500L && !follower.board!!.contentEquals(screen)) wrongBoard++
            }
            // over: solved on the screen and the server, the guide done, and nothing has changed for 2.5 seconds
            val solved = follower.done && (0 until 25).all { screen[it] == it && server[it] == it }
            if (!solved) solvedSince = -1L else if (solvedSince < 0) solvedSince = now
            if (solved && now - solvedSince >= 2500) return Outcome(true, taps, jumps, stepsBack, newPlans, rereads, wrongBoard, now)
        }
        return Outcome(false, taps, jumps, stepsBack, newPlans, rereads, wrongBoard, now)
    }

    private fun playMany(name: String, gap: IntRange, rule: String = "queue", mistakeEvery: Int = 0): List<Outcome> {
        val all = (1..40).map { play(it, gap, rule, mistakeEvery) }
        println("$name: ${all.count { it.solved }} of ${all.size} solved, ${all.sumOf { it.taps }} taps, " +
            "${all.sumOf { it.jumps }} jumps to the server's board, ${all.sumOf { it.stepsBack }} steps back, " +
            "${all.sumOf { it.newPlans }} new plans from the known board, ${all.sumOf { it.rereads }} re-reads, " +
            "${all.sumOf { it.wrongBoard }} times the guide's board wasn't the screen's")
        return all
    }

    // atMost: how many new plans and re-reads there may be in the 40 puzzles together
    private fun checkSmooth(name: String, gap: IntRange, atMost: Int): List<Outcome> {
        val all = playMany(name, gap)
        assertTrue("$name: every puzzle solved", all.all { it.solved })
        assertEquals("$name: the guide's board is always the screen's", 0, all.sumOf { it.wrongBoard })
        val again = all.sumOf { it.rereads + it.newPlans }
        assertTrue("$name: $again new plans and re-reads, at most $atMost", again <= atMost)
        return all
    }

    @Test fun aSlowPlayerNeverSeesAJump() {
        val all = playMany("one tap every 1.5 s", 1500..1500)
        assertTrue(all.all { it.solved })
        assertEquals(0, all.sumOf { it.jumps + it.stepsBack + it.newPlans + it.rereads + it.wrongBoard })
    }

    // The pace most likely to make tiles jump back: the server's board is drawn 1 second after the last move
    @Test fun oneTapASecondIsFollowedThroughEveryJumpBack() {
        val all = checkSmooth("one tap every 0.9 to 1.0 s", 900..1000, atMost = 0)
        assertTrue("jumps did happen", all.sumOf { it.jumps } > 40)
        assertTrue("and were followed back", all.sumOf { it.stepsBack } > 40)
    }

    @Test fun aQuickPlayerIsFollowedThroughEveryJump() {
        checkSmooth("a tap every 0.5 to 0.8 s", 500..800, atMost = 0)
        checkSmooth("2 to 3 taps a second", 330..500, atMost = 6)
        checkSmooth("4 to 8 taps a second", 120..250, atMost = 12)
    }

    // A player who taps a different tile now and then: the guide makes a new plan from the board it knows, and still
    // never needs a picture
    @Test fun mistakesGetANewPlanFromTheKnownBoard() {
        val all = playMany("mistakes, a tap every 0.7 to 1.0 s", 700..1000, mistakeEvery = 7)
        assertTrue(all.all { it.solved })
        assertEquals(0, all.sumOf { it.wrongBoard })
        assertTrue("new plans were made", all.sumOf { it.newPlans } > 0)
    }

    // The server's other possible rules (which one the game uses isn't known), at a pace the server keeps up with.
    // (Tapping faster than the 0.6 s tick, taps would pile up with "one" or be thrown away with "last", and this
    // made-up server never sends its board again once it refuses every tap: nobody could finish that way, with or
    // without a guide, so that isn't played here.)
    @Test fun theOtherServerRulesStillEndSolved() {
        for (rule in listOf("one", "last")) for (gap in listOf(900..1000)) {
            val all = playMany("server rule $rule, a tap every $gap ms", gap, rule)
            assertTrue("$rule $gap: every puzzle solved", all.all { it.solved })
        }
    }
}
