package com.sinat.osrsbubbletool

import android.graphics.Rect
import com.sinat.osrsbubbletool.PanelFinder.Box
import kotlin.math.abs
import kotlin.math.roundToInt

// Finds an open puzzle box on the screen by the lines between its tiles, and spots the empty space quickly.
// The game's brightness setting changes the colour of the lines and the frame (checked on the owner's phone,
// November 2026), but not the empty space, which is always the same dark brown.
object PuzzleFinder {

    private const val GRID = TileMatcher.GRID
    private const val MIN_LINE = 40          // a line between tiles is at least this long (in half-size pixels)
    private const val MAX_LINE_WIDTH = 8     // and at most this thick
    private const val FRAME_SPOTS_NEEDED = 8 // of the 12 spots around the tiles, for the frame to count as there
    private const val FRAME_CHANGE = 40      // how much a frame spot's colour may change (red + green + blue)

    // The empty space's dark brown, which the game's brightness setting doesn't change: exactly 55,28,0 on the
    // owner's screenshots at every brightness. Kept close to that, as a picture can have a plain brown just like
    // it (the Tree puzzle's trunk is 79,37,3 at the lowest brightness, and was taken for a second empty space).
    //
    // The Theatre of Blood puzzle has its own, lighter brown: exactly 73,46,4, set by the game's own script for the
    // puzzle window (read from the game's files, December 2026; until then the empty space of that puzzle was never
    // found). It's kept just as close: the Tree's trunk has less green than it at the lowest brightness (37), and
    // more red than it at any brightness where its green gets that high (90 or more).
    //
    // Which of the two browns a colour is: 1 = the usual one, 2 = Theatre of Blood's, 0 = neither.
    private fun woodKind(c: Int): Int {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return when {
            b <= 8 && r in 45..65 && g in 20..36 -> 1
            b <= 10 && r in 67..79 && g in 41..51 -> 2
            else -> 0
        }
    }

    // The lines between the tiles: dark brown with no blue in it. The brightness setting makes them darker or
    // lighter (about 30,16,0 at its lowest, 53,33,0 at 50%, 94,70,0 at its highest), but never adds blue.
    private fun isLine(c: Int): Boolean {
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        return b <= 6 && r in 22..115 && g * 100 >= r * 40 && g * 100 <= r * 85
    }

    // Where the 5 x 5 tiles are, or null if there's no puzzle box. Found by the lines between the tiles, which
    // works at any brightness. (It used to be found by the frame's colour, which only worked near 50% brightness
    // and once mistook a frame-coloured corner of a wall in the Tombs of Amascut for a tiny puzzle.)
    fun findTiles(p: LightBoxReader.PixelSource): Rect? = findBox(p)?.toRect()

    // The same as a plain box (so it can be tested on the PC)
    // The 4 lines each way between the tiles are evenly spaced, with the same spacing across and down, each about
    // 5 tiles long (a bit more when the frame is the same colour), and crossing each other.
    fun findBox(p: LightBoxReader.PixelSource): Box? {
        // 1. Line-coloured pixels, on a half-size grid to keep it quick
        val w = p.width / 2
        val h = p.height / 2
        if (w < 20 || h < 20) return null
        val mask = BooleanArray(w * h)
        for (y in 0 until h) for (x in 0 until w) mask[y * w + x] = isLine(p.rgb(x * 2, y * 2))

        // 2. The longest straight run of them down each column and along each row
        val downLength = IntArray(w); val downStart = IntArray(w)
        val run = IntArray(w)
        for (y in 0 until h) for (x in 0 until w) {
            run[x] = if (mask[y * w + x]) run[x] + 1 else 0
            if (run[x] > downLength[x]) { downLength[x] = run[x]; downStart[x] = y - run[x] + 1 }
        }
        val acrossLength = IntArray(h); val acrossStart = IntArray(h)
        for (y in 0 until h) {
            var n = 0
            for (x in 0 until w) {
                n = if (mask[y * w + x]) n + 1 else 0
                if (n > acrossLength[y]) { acrossLength[y] = n; acrossStart[y] = x - n + 1 }
            }
        }

        // 3. Sets of 4 evenly spaced lines each way, matched up: same spacing, and crossing each other
        val downs = evenlySpaced(lines(downLength, downStart))
        val acrosses = evenlySpaced(lines(acrossLength, acrossStart))
        var best: Box? = null
        var bestSpacing = 0f
        for ((sx, vertical) in downs) for ((sy, horizontal) in acrosses) {
            if (abs(sx - sy) > 0.06f * sx) continue
            val left = vertical[0].middle - sx
            val right = vertical[3].middle + sx
            val top = horizontal[0].middle - sy
            val bottom = horizontal[3].middle + sy
            if (vertical.any { it.start > top + sy * 0.6f || it.end < bottom - sy * 0.6f }) continue
            if (horizontal.any { it.start > left + sx * 0.6f || it.end < right - sx * 0.6f }) continue
            if (sx > bestSpacing) {   // the biggest, if there's ever more than one
                bestSpacing = sx
                best = Box((left * 2 + 1).roundToInt(), (top * 2 + 1).roundToInt(),
                    (right * 2 + 1).roundToInt(), (bottom * 2 + 1).roundToInt())
            }
        }
        return best
    }

    // A line between tiles: where its middle is, and where it starts and ends (half-size pixels)
    private class Line(val middle: Float, val start: Int, val end: Int) {
        val length get() = end - start
    }

    // Lines from the longest run in each column (or row): the strongest first, each with the columns beside it
    // that are nearly as long. Too thick to be a line (the empty space beside a line, say) is left out.
    private fun lines(length: IntArray, start: IntArray): List<Line> {
        val used = BooleanArray(length.size)
        val found = ArrayList<Line>()
        for (x in length.indices.sortedByDescending { length[it] }) {
            if (length[x] < MIN_LINE) break
            if (used[x]) continue
            val peak = length[x]
            var a = x
            var b = x
            while (a - 1 >= 0 && !used[a - 1] && length[a - 1] * 10 >= peak * 7) a--
            while (b + 1 < length.size && !used[b + 1] && length[b + 1] * 10 >= peak * 7) b++
            for (i in maxOf(0, a - 2)..minOf(length.size - 1, b + 2)) used[i] = true
            if (b - a + 1 > MAX_LINE_WIDTH) continue
            // Where it starts and ends, from the columns about as long as the longest: a dark picture beside the
            // line can be line-coloured in places too (Theatre of Blood at the lowest brightness), and those shorter
            // columns would make the line look cut short
            val own = (a..b).filter { length[it] * 10 >= peak * 9 }
            val starts = own.map { start[it] }.sorted()
            val ends = own.map { start[it] + length[it] }.sorted()
            found.add(Line((a + b) / 2f, starts[starts.size / 2], ends[ends.size / 2]))
        }
        return found.sortedBy { it.middle }
    }

    // Every set of 4 lines with even spacing that are each about 5 spacings long, with the spacing
    private fun evenlySpaced(lines: List<Line>): List<Pair<Float, List<Line>>> {
        val sets = ArrayList<Pair<Float, List<Line>>>()
        for (i in lines.indices) for (j in i + 1 until lines.size) {
            val spacing = (lines[j].middle - lines[i].middle) / 3f
            if (spacing < 10f) continue
            val tolerance = maxOf(1.5f, spacing * 0.04f)
            val set = ArrayList<Line>(4)
            for (n in 0 until 4) {
                val want = lines[i].middle + n * spacing
                val nearest = lines.minByOrNull { abs(it.middle - want) } ?: break
                if (abs(nearest.middle - want) > tolerance) break
                set.add(nearest)
            }
            if (set.size < 4) continue
            if (set.any { it.length < 4.3f * spacing || it.length > 6.6f * spacing }) continue
            sets.add(spacing to set)
        }
        return sets
    }

    // Which space (0-24) is empty, checked from 9 pixels in each tile: the empty space is plain
    // dark wood. Returns -1 if there isn't exactly one (a tile is mid-slide, or something covers it).
    // Tiles in `covered` have a guide dot in the middle, so they're read from a ring of 8 pixels
    // around the dot instead.
    fun emptySpace(p: LightBoxReader.PixelSource, tiles: Rect, covered: Set<Int> = emptySet()) =
        emptySpace(p, tiles.box(), covered)

    fun emptySpace(p: LightBoxReader.PixelSource, tiles: Box, covered: Set<Int> = emptySet()): Int {
        val tileW = tiles.width / GRID.toFloat()
        val tileH = tiles.height / GRID.toFloat()
        var found = -1
        for (pos in 0 until GRID * GRID) {
            val col = pos % GRID
            val row = pos / GRID
            var empty = true
            var kind = 0   // which brown this tile's spots are (all of them the same one)
            var minR = 255; var maxR = 0
            val spots = if (pos in covered) RING else GRID_SPOTS
            loop@ for ((fx, fy) in spots) {
                val x = (tiles.left + (col + fx) * tileW).toInt()
                val y = (tiles.top + (row + fy) * tileH).toInt()
                if (x < 0 || y < 0 || x >= p.width || y >= p.height) return -1
                val c = p.rgb(x, y)
                val wood = woodKind(c)
                if (wood == 0 || (kind != 0 && wood != kind)) { empty = false; break@loop }
                kind = wood
                val r = (c shr 16) and 0xFF
                if (r < minR) minR = r
                if (r > maxR) maxR = r
            }
            if (empty && abs(maxR - minR) <= 30) {
                if (found != -1) return -1
                found = pos
            }
        }
        return found
    }

    // Each tile's colour at 8 spots, clear of the guide's outlines along the tiles' edges and its dots in their
    // middles: 8 colours per tile, tile 0 first. Compared look to look, they
    // show tiles that moved even when the empty space ended up where it was (a fast player going round a square of
    // 4 tiles within one game tick).
    fun tileLooks(p: LightBoxReader.PixelSource, tiles: Rect) = tileLooks(p, tiles.box())

    fun tileLooks(p: LightBoxReader.PixelSource, tiles: Box): IntArray {
        val tileW = tiles.width / GRID.toFloat()
        val tileH = tiles.height / GRID.toFloat()
        val out = IntArray(GRID * GRID * LOOK_SPOTS.size)
        for (pos in 0 until GRID * GRID) for ((i, spot) in LOOK_SPOTS.withIndex()) {
            val x = (tiles.left + (pos % GRID + spot.first) * tileW).toInt()
            val y = (tiles.top + (pos / GRID + spot.second) * tileH).toInt()
            out[pos * LOOK_SPOTS.size + i] = if (x in 0 until p.width && y in 0 until p.height) p.rgb(x, y) and 0xFFFFFF else -1
        }
        return out
    }

    // The tiles whose look changed between two tileLooks: a spot's red + green + blue moved by more than 12. The
    // screen picture is exact, so small changes are real, and Theatre of Blood's dark tiles at the lowest brightness
    // differ by as little as 11 to 16 at these spots (measured on the PC test's screens, November 2026).
    fun changedTiles(before: IntArray, after: IntArray): Set<Int> {
        val changed = HashSet<Int>()
        for (i in before.indices) {
            val a = before[i]; val b = after[i]
            if (a < 0 || b < 0) continue
            if (colourChange(a, b) > 12) changed += i / LOOK_SPOTS.size
        }
        return changed
    }

    // Did these tiles (changedTiles between two tileLooks) change places among themselves? True if each of them now
    // looks like another of them looked before (at least 6 of its 8 spots within 40 in red + green + blue: a tile is
    // read a pixel or so off in another place). Something drawn over the tiles (the bubble, a menu) looks like none of
    // them, so it isn't taken for tiles that moved.
    fun movedAmongThemselves(before: IntArray, after: IntArray, changed: Set<Int>): Boolean {
        if (changed.size < 2) return false
        val spots = LOOK_SPOTS.size
        return changed.all { place ->
            changed.any { other ->
                other != place && (0 until spots).count { i ->
                    val a = after[place * spots + i]; val b = before[other * spots + i]
                    a < 0 || b < 0 || colourChange(a, b) <= 40
                } >= 6
            }
        }
    }

    // How many planned moves were made, now that the empty space has gone from `from` to `to` and these tiles look
    // different (changedTiles since the last move; null if not known). 0 = it wasn't the plan (read the tiles again).
    //
    // Several moves can happen between two looks (a fast player, several moves in one game tick), so the empty space
    // can be up to `lookahead` moves along the plan. But the same place can come up more than once in a plan, and the
    // tiles tell the cases apart (both found with the emulator's practice puzzle, November 2026):
    // - a player who taps the last tile back (an undo) leaves the empty space where the plan would have it some moves
    //   later; then nothing changed on the plan's way there, only the two tiles of the undo;
    // - the plan going round a square of 4 tiles brings the empty space back where it was; then only the tiles show
    //   that anything happened.
    // So the empty space being at a planned place counts only if nothing changed off the plan's way there, and, for a
    // place more than one move along, the places on the way did change: all of them, or all but one when there are
    // three or more (a tile that looks like the one before it may not show a change). The two ends don't count as
    // "on the way": they change with any move, and a plan that comes back through its starting place would otherwise
    // take one step off the plan for several along it. (Until December 2026 one changed place on the way was enough,
    // and the game's jump to its server's board was sometimes taken for four planned moves round a square.)
    fun movesMade(solution: List<Int>, step: Int, from: Int, to: Int, changed: Set<Int>?, lookahead: Int): Int {
        if (from == to && changed.isNullOrEmpty()) return 0
        for (k in 0 until minOf(lookahead, solution.size - step)) {
            if (solution[step + k] != to) continue
            if (changed == null) { if (from != to) return k + 1 else continue }
            val onTheWay = solution.subList(step, step + k).toSet()
            if (!(onTheWay + from + to).containsAll(changed)) continue
            if (k > 0 && !wayChanged(onTheWay, from, to, changed)) continue
            return k + 1
        }
        return 0
    }

    // Did the places on the way between `from` and `to` change, as they must when tiles moved through them? All of
    // them, or all but one when there are three or more (see movesMade).
    private fun wayChanged(onTheWay: Set<Int>, from: Int, to: Int, changed: Set<Int>): Boolean {
        val between = onTheWay - from - to
        if (between.isEmpty()) return false
        val unchanged = between.count { it !in changed }
        return unchanged == 0 || (unchanged == 1 && between.size >= 3)
    }

    // How many of the last moves were undone, now that the empty space has gone from `from` back to `to` and these
    // tiles look different (changedTiles since the last move; null if not known). 0 = it isn't a step back.
    //
    // `trail` = where the empty space has been, move by move, ending where it is now (`from`). The game draws its
    // server's board one second after your last move, and a tile whose tap hasn't reached the server yet jumps back
    // with no tap (several tiles, for a fast tapper), then forward again a little later (read from the game's own
    // scripts, December 2026: .scratch/puzzle-box-cache/findings.md). It's the mirror of movesMade: the empty space
    // is where it was `k` moves ago, nothing changed off the way back there, and, for more than one move, the places
    // on the way did. Without the tiles' looks only a single step back can be told.
    fun movesBack(trail: List<Int>, from: Int, to: Int, changed: Set<Int>?, lookahead: Int): Int {
        if (trail.isEmpty() || trail.last() != from || from == to) return 0
        for (k in 1..minOf(lookahead, trail.size - 1)) {
            if (trail[trail.size - 1 - k] != to) continue
            if (changed == null) { if (k == 1) return 1 else continue }
            val way = trail.subList(trail.size - 1 - k, trail.size)
            if (!way.containsAll(changed)) continue
            if (k > 1 && !wayChanged(way.subList(1, k).toSet(), from, to, changed)) continue
            return k
        }
        return 0
    }

    // The frame's colour at 12 spots around the tiles, read when the puzzle is found, so frameVisible can tell
    // whether it's still there (the brightness setting changes the frame's colour, so it can't be fixed in the
    // code). A spot off the screen is -1.
    fun frameColours(p: LightBoxReader.PixelSource, tiles: Rect) = frameColours(p, tiles.box())

    fun frameColours(p: LightBoxReader.PixelSource, tiles: Box): IntArray {
        val spots = frameSpots(tiles)
        return IntArray(spots.size / 2) { i ->
            val x = spots[i * 2]
            val y = spots[i * 2 + 1]
            if (x in 0 until p.width && y in 0 until p.height) p.rgb(x, y) and 0xFFFFFF else -1
        }
    }

    // Is the wooden frame still there around these tiles, looking as it did when the puzzle was found?
    // (It disappears when the puzzle closes.)
    fun frameVisible(p: LightBoxReader.PixelSource, tiles: Rect, colours: IntArray) = frameVisible(p, tiles.box(), colours)

    fun frameVisible(p: LightBoxReader.PixelSource, tiles: Box, colours: IntArray): Boolean {
        val spots = frameSpots(tiles)
        var same = 0
        for (i in colours.indices) {
            val x = spots[i * 2]
            val y = spots[i * 2 + 1]
            if (colours[i] < 0 || x !in 0 until p.width || y !in 0 until p.height) continue
            if (colourChange(p.rgb(x, y), colours[i]) <= FRAME_CHANGE) same++
        }
        return same >= FRAME_SPOTS_NEEDED
    }

    // How far apart two colours are: the red, green and blue differences added up
    private fun colourChange(a: Int, b: Int) = abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) +
        abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) + abs((a and 0xFF) - (b and 0xFF))

    // 12 spots in the middle of the frame, just outside the tiles (3 on each side), as x, y, x, y...
    private fun frameSpots(tiles: Box): IntArray {
        val out = tiles.width * 0.035f
        val spots = IntArray(24)
        var i = 0
        for (t in FRACTIONS) {
            val x = tiles.left + tiles.width * t
            val y = tiles.top + tiles.height * t
            for ((sx, sy) in listOf(tiles.left - out to y, tiles.right + out to y, x to tiles.top - out, x to tiles.bottom + out)) {
                spots[i++] = sx.toInt()
                spots[i++] = sy.toInt()
            }
        }
        return spots
    }

    private fun Rect.box() = Box(left, top, right, bottom)

    private val FRACTIONS = floatArrayOf(0.25f, 0.5f, 0.75f)
    private val GRID_SPOTS = FRACTIONS.flatMap { fy -> FRACTIONS.map { fx -> fx to fy } }
    // A quarter of the way in from each corner, and 0.16 in from the middle of each side: outside the biggest guide
    // dot (0.28 of a tile from the middle; these are 0.34 or more) and inside the thickest outline (0.10)
    private val LOOK_SPOTS = listOf(0.25f to 0.25f, 0.75f to 0.25f, 0.25f to 0.75f, 0.75f to 0.75f,
        0.5f to 0.16f, 0.16f to 0.5f, 0.84f to 0.5f, 0.5f to 0.84f)
    // Just inside the tile's edge, clear of the biggest guide dot (radius 0.28 of a tile)
    private val RING = listOf(0.15f to 0.15f, 0.5f to 0.13f, 0.85f to 0.15f, 0.13f to 0.5f,
        0.87f to 0.5f, 0.15f to 0.85f, 0.5f to 0.87f, 0.85f to 0.85f)
}

// Follows your moves while the Puzzle Box guide shows: PuzzleBoxTool hands it every look at the puzzle and does what
// it says. It keeps the plan, how far along it you are, where the empty space is and the board as it is now. No Android
// parts, so it's tested on the PC (MoveFollowerTest). `settleMs`: a move off the plan counts once seen twice, or after
// this long; `lookahead`: how many planned moves ahead a fast tapper can get.
//
// In the game a tile moves on the screen the moment it's tapped, and one second after your last move the game draws
// the board as its server has it. A tile whose tap hasn't reached the server yet then jumps back with no tap, and
// forward again up to a second later (.scratch/puzzle-box-cache/findings.md, part 1). So the screen can go back along
// the moves just made as well as forward along the plan, and the follower goes with it either way, keeping its plan:
// no new plan is worked out and nothing is read again (`trail`, Event.Back).
class MoveFollower(private val settleMs: Long, private val lookahead: Int) {
    var solution: List<Int> = emptyList()
        private set
    var step = 0
        private set
    var empty = -1          // where the empty space is, as the guide last counted it
        private set
    // The board as it is now: the one read, with every move seen since then made on it. A move off the plan then needs
    // no reading at all when it's one step (the new board is known), and a jump only re-reads the tiles whose look
    // changed (research: .scratch/puzzle-box-fingerprints/research.md, recommendation 4). Null when not guiding.
    var board: IntArray? = null
        private set
    private var looksAtMove: IntArray? = null   // the tiles' looks since the last move (PuzzleFinder.tileLooks)
    private var latestLooks: IntArray? = null   // the tiles' looks on the newest screen (a look is skipped while the
                                                // screen hasn't changed, so this is kept)
    private val candidate = Settle(settleMs)    // where a look last saw the empty space
    private var roundTrip = 0                   // moves that look made round and back to the same empty space...
    private var roundTripSeen = 0               // ...and on how many looks in a row
    // Where the empty space has been over the last moves, ending where it is now, so a tile that jumps back can be
    // followed (PuzzleFinder.movesBack). Kept from plan to plan while the board is known, started again when the
    // tiles are read from a picture.
    private val trail = ArrayList<Int>()
    private var shuffled: Set<Int>? = null      // tiles that changed places with the empty space staying put...
    private var shuffledSince = 0L              // ...and since when they've looked that way

    // Every planned move is made
    val done get() = step >= solution.size

    // What a look showed (null from look: nothing to do yet)
    sealed class Event {
        object Moved : Event()                          // planned moves were made: step moved on (see done)
        class Back(val moves: Int) : Event()            // this many of the last moves were undone (the game's jump
                                                        // back, or you put a tile back): step moved back, same plan
        class OffPlan(val board: IntArray) : Event()    // one step off the plan: the new board, known exactly
        class Reread(val free: Set<Int>?) : Event()     // something else: read the tiles at these places again (null:
                                                        // the whole board) and work out a new plan from there
    }

    // A new plan, from the board `start`. keepLooks: the tiles' looks at the last move still match this board (a
    // re-plan straight from a known move), so moves made while the new plan was worked out can still be told.
    fun start(moves: List<Int>, start: IntArray, keepLooks: Boolean) {
        solution = moves
        step = 0
        board = start
        empty = start.indexOf(TileMatcher.EMPTY)
        candidate.clear()
        if (!keepLooks) looksAtMove = null
        // (a plan from a board read afresh starts a new trail; one from the board already known carries on)
        if (!keepLooks || trail.lastOrNull() != empty) { trail.clear(); trail += empty }
        shuffled = null
        latestLooks = null
        roundTrip = 0
    }

    fun stop() {
        board = null
        solution = emptyList()
        step = 0
        trail.clear()
    }

    // The tiles' looks on a new screen (PuzzleFinder.tileLooks)
    fun seeLooks(looks: IntArray) { latestLooks = looks }

    // One look, with the empty space seen at `seen` (null: the screen hasn't changed since the last look). `now`: the
    // time in milliseconds. Null: nothing to do.
    fun look(seen: Int?, now: Long): Event? {
        if (seen != null) candidate.see(seen, now)
        val newEmpty = candidate.value
        // the empty space still where it was (or the screen unchanged since it was seen there)
        if (seen == empty || (seen == null && newEmpty == empty)) return checkRoundTrip(latestLooks, now)
        shuffled = null
        if (newEmpty == -1 || newEmpty == empty) return null
        // A planned move, with the tiles changed just as the plan says, counts on the first look that shows it, so
        // the guide moves on as soon as the game does. So does a step back along the moves just made (the game's
        // jump back), with the tiles changed just so. Anything else (a move off the plan, or the tiles' looks
        // not known) waits to be seen twice, in case it was a passing glitch.
        if (!candidate.settled(now) && !alongThePlan(newEmpty, latestLooks)) return null
        return onEmptyMoved(newEmpty, latestLooks)
    }

    // Is the empty space at `newEmpty` planned moves made, or the last moves undone, by the tiles that changed?
    // (False too when the tiles' looks aren't known.)
    private fun alongThePlan(newEmpty: Int, looks: IntArray?): Boolean {
        val before = looksAtMove ?: return false
        if (looks == null) return false
        return whichWay(newEmpty, PuzzleFinder.changedTiles(before, looks)) != 0
    }

    // Which way the empty space went to get to `newEmpty`: +n = n planned moves made, -n = the last n moves undone,
    // 0 = neither. A plan can go round a square of tiles and back through places it has just been, so the same place
    // can be both some moves on and some moves back (2 back and 4 on, round a square: found by MoveFollowerGameTest,
    // December 2026). Then it's the way that leaves fewer tiles unchanged that should have changed.
    private fun whichWay(newEmpty: Int, changed: Set<Int>?): Int {
        val on = PuzzleFinder.movesMade(solution, step, empty, newEmpty, changed, lookahead)
        val back = if (board != null) PuzzleFinder.movesBack(trail, empty, newEmpty, changed, lookahead) else 0
        if (on == 0 || back == 0 || changed == null) return if (on > 0) on else -back
        val unchangedOn = (solution.subList(step, step + on) + empty).toSet().count { it !in changed }
        val unchangedBack = trail.subList(trail.size - 1 - back, trail.size).toSet().count { it !in changed }
        return if (unchangedBack < unchangedOn || (unchangedBack == unchangedOn && back < on)) -back else on
    }

    // The empty space is where it was, but did tiles move? A fast player can go round a square of 4 tiles within one
    // game tick, and the empty space ends where it started (found on the emulator's practice puzzle, November 2026).
    // Counts once the same change is seen on two looks in a row (an unchanged screen counts as another look).
    private fun checkRoundTrip(looks: IntArray?, now: Long): Event? {
        if (looks == null) return null
        val before = looksAtMove
        if (before == null) { looksAtMove = looks; return null }
        val changed = PuzzleFinder.changedTiles(before, looks)
        val made = PuzzleFinder.movesMade(solution, step, empty, empty, changed, lookahead)
        if (made == 0) { roundTrip = 0; return checkShuffled(before, looks, changed, now) }
        shuffled = null
        if (made != roundTrip) { roundTrip = made; roundTripSeen = 1; return null }
        if (++roundTripSeen < 2) return null
        roundTrip = 0
        looksAtMove = looks
        makeMoves(made)
        return Event.Moved
    }

    // The empty space is where it was and it wasn't a trip round the plan, but tiles changed places among themselves.
    // That's the game drawing its server's board when the server made other moves than the screen showed: after a
    // jump back, a tap can be a move on the screen's board and a different move on the server's, and the two can
    // end with the same empty space (found by MoveFollowerGameTest, December 2026; before, the guide carried on, or
    // said "Solved!", on a board that wasn't the screen's). Once it has stood for a moment, those tiles are read
    // again. Something drawn over the tiles isn't tiles changing places, and is left alone as before.
    private fun checkShuffled(before: IntArray, looks: IntArray, changed: Set<Int>, now: Long): Event? {
        if (board == null || !PuzzleFinder.movedAmongThemselves(before, looks, changed)) { shuffled = null; return null }
        if (changed != shuffled) { shuffled = changed; shuffledSince = now; return null }
        if (now - shuffledSince < settleMs) return null
        shuffled = null
        looksAtMove = looks
        return Event.Reread(changed)
    }

    // After a move, the empty space sits where the tapped tile was. `looks` = the tiles' looks now, to tell how
    // many planned moves were made (PuzzleFinder.movesMade)
    private fun onEmptyMoved(newEmpty: Int, looks: IntArray?): Event {
        val before = looksAtMove
        val changed = if (before != null && looks != null) PuzzleFinder.changedTiles(before, looks) else null
        val way = whichWay(newEmpty, changed)
        looksAtMove = looks
        if (way > 0) {
            makeMoves(way)
            empty = newEmpty
            return Event.Moved
        }
        val known = board
        // The last move or moves undone (the game's jump back to its server's board, or you put a tile back): the
        // guide steps back with it and keeps its plan
        if (known != null && way < 0) {
            stepBack(known, -way)
            return Event.Back(-way)
        }
        // One step off the plan, with only those two tiles changed: the tile next to the empty space was tapped
        // instead of the planned one. The new board is known exactly, so the new plan is worked out straight away,
        // with no picture to take and nothing to read.
        if (known != null && changed != null && nextTo(empty, newEmpty) && (changed - setOf(empty, newEmpty)).isEmpty()) {
            slide(known, newEmpty)
            empty = newEmpty
            remember(newEmpty)
            return Event.OffPlan(known)
        }
        // Anything else (several moves at once, an undo): the tiles are read again. Only the tiles whose look changed
        // are read again, among the tiles that were there (null: the whole board).
        val free = if (known != null && changed != null) changed + empty + newEmpty else null
        empty = newEmpty
        return Event.Reread(free)
    }

    // Undoes the last `count` moves on the kept board and in the plan. A move from before this plan was made (a move
    // off the plan that the new plan started from) goes back in front of the plan: the way on is to make it again.
    private fun stepBack(b: IntArray, count: Int) {
        repeat(count) {
            val undone = trail.removeAt(trail.size - 1)   // where the empty space is: the tile came from here
            slide(b, trail.last())
            if (step > 0) step-- else solution = listOf(undone) + solution
        }
        empty = trail.last()
        roundTrip = 0
    }

    // Adds the empty space's new place to the trail (only the last few moves are kept)
    private fun remember(place: Int) {
        trail += place
        while (trail.size > lookahead + 2) trail.removeAt(0)
    }

    // Makes `count` planned moves on the kept board, and moves the guide on
    private fun makeMoves(count: Int) {
        val b = board
        if (b != null) for (k in 0 until count) {
            val tap = solution.getOrNull(step + k) ?: break
            slide(b, tap)
            remember(tap)
        }
        step += count
    }

    // The tile at `tap` slides into the empty space next to it
    private fun slide(b: IntArray, tap: Int) {
        val at = b.indexOf(TileMatcher.EMPTY)
        b[at] = b[tap]
        b[tap] = TileMatcher.EMPTY
    }

    private fun nextTo(a: Int, b: Int) =
        (a / TileMatcher.GRID == b / TileMatcher.GRID && abs(a - b) == 1) || abs(a - b) == TileMatcher.GRID
}
