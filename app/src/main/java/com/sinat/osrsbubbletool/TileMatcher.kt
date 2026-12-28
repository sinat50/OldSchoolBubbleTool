package com.sinat.osrsbubbletool

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max

// Works out which puzzle is on screen and where each of its tiles belongs.
object TileMatcher {

    const val GRID = 5
    const val TILES = GRID * GRID
    const val EMPTY = TILES - 1        // the empty space belongs in the bottom-right corner

    private const val SAMPLE = 8       // each tile is shrunk to 8 x 8 colours for comparing
    // Only the middle 80% of each tile is compared, leaving out the lines between the tiles. (It was 70% until
    // November 2026, which left out the parts that tell look-alike tiles apart: 1 board in 20 had two tiles mixed
    // up, put right only by the "can it be solved?" swap; with 80% none did, on 630 test screens. 90% reaches the
    // guide's outlines. The same in tools/puzzle-box/build_tile_fingerprints.py; research in
    // .scratch/puzzle-box-fingerprints/research.md.)
    private const val INNER = 0.8f
    private const val TILE_BYTES = SAMPLE * SAMPLE * 3
    private const val NEVER = 1e6      // the cost of a pairing that can't be (a picture tile in the empty space)

    // When a reading isn't sure enough to guide from (research: .scratch/puzzle-box-fingerprints/research.md,
    // section 2.6). On clean screens (PuzzleAllBoxesTest's 630, November 2026) the readings stay inside these: the
    // next puzzle at least 2.2 times worse, an average of at most 5.0, a worst tile at most 5.6 times the middle one
    // (5.3 on the owner's screenshots). Something over the puzzle (a finger, a menu) usually pushes one tile further
    // out: with the bubble drawn over a tile, 123 of 126 test screens were refused or still read right.
    const val MIN_PUZZLE_RATIO = 1.5f  // the next-best puzzle must fit at least this many times worse
    const val MAX_AVERAGE = 8f         // the tiles' average colour difference
    const val MAX_WORST_RATIO = 7f     // the worst tile's difference, in times the middle tile's (at least 1)
    private const val LOOK_ALIKE = 1.5f  // two tiles whose summaries differ this little look the same

    // Look-alike tiles are told apart by the one corner where they differ (cornerScore): near 1 when the two are
    // the right way round and near -1 when they're swapped. On the PC test's screens the right way round never scored
    // under 0.64 at any brightness, or 0.36 with the puzzle found 3 pixels off (PuzzleAllBoxesTest, December 2026),
    // so a score this far from 0 settles it; nearer 0 (something over the corner), the summaries' answer stands.
    const val CORNER_SURE = 0.25f
    const val CORNER_SQUARES = 4       // the corner is compared as 4 x 4 squares

    // board[position] = the tile sitting at that position (positions and tiles are numbered
    // left to right, top to bottom, 0-24). Tile 24 is the empty space.
    class Result(
        val puzzleName: String,
        val board: IntArray,
        val difference: Float,         // average colour difference of the best puzzle (lower = better)
        val solvable: Boolean,
        val correctedPositions: List<Int>, // tiles that were swapped to make the layout solvable
        val puzzleRatio: Float,        // how many times worse the next-best puzzle fits (MAX_VALUE: only one compared)
        val worstRatio: Float          // the worst tile's difference, in times the middle tile's
    ) {
        // Why the reading can't be trusted, in a few words, or null if it can
        fun doubt(): String? = when {
            puzzleRatio < MIN_PUZZLE_RATIO -> "it looks too much like two puzzles"
            difference > MAX_AVERAGE -> "the tiles don't match the puzzle well"
            worstRatio > MAX_WORST_RATIO -> "a tile looks very different from the rest"
            !solvable -> "a tile was misread (this layout can't be solved)"
            else -> null
        }

        // The three numbers, for testing on the phone (shown in the tool's window)
        fun numbers(): String = String.format(java.util.Locale.US, "%.1f, %s, %.1fx", difference,
            if (puzzleRatio == Float.MAX_VALUE) "-" else String.format(java.util.Locale.US, "%.1fx", puzzleRatio), worstRatio)
    }

    // Runs in the background. Compares the tiles on screen with each puzzle's colour summaries.
    // known + free: a re-read while guiding, where the board was known before and only the tiles at the `free`
    // positions may have moved (their look changed): every other position keeps its tile from `known`, and the free
    // ones are matched among the tiles that were at them. Null = read the whole board.
    // `pixels` = just the tiles, cut the way PuzzleFinder.findBox finds them (plain numbers, so it can be tested on the PC).
    // `lineUps`: the puzzles' colours in order (lineUp), if they've been worked out already.
    fun identify(pixels: IntArray, width: Int, height: Int, puzzles: List<PuzzleReferences.Puzzle>,
                 known: IntArray? = null, free: Set<Int>? = null, lineUps: List<Array<FloatArray>> = puzzles.map { lineUp(it.tiles) }): Result? {
        if (puzzles.isEmpty()) return null
        val pinned = known != null && free != null && known.size == TILES
        val movable = if (pinned) free!!.map { known!![it] }.toSet() else emptySet()   // the tiles that may have moved
        val scanned = features(pixels, width, height)
        // The empty space is found by its plain dark wood, which no brightness setting changes (as the guide finds it),
        // not by comparing it with the puzzle's tiles: with it left out of the colour line-up (see `ranks`), tiles are
        // told apart about twice as clearly. If it isn't found surely (-1), everything is compared as before.
        val empty = PuzzleFinder.emptySpace(object : LightBoxReader.PixelSource {
            override val width = width
            override val height = height
            override fun rgb(x: Int, y: Int) = pixels[y * width + x] and 0xFFFFFF
        }, PanelFinder.Box(0, 0, width, height))
        val ranks = ranks(scanned, empty)

        // The positions actually read: not the empty space (when it was found by its wood) and, in a re-read, only
        // the free ones. The averages and the "couldn't read" rules are worked out over these.
        val read = (0 until TILES).filter { it != empty && (!pinned || it in free!!) }

        var bestName = ""
        var bestPuzzle: PuzzleReferences.Puzzle? = null
        var bestBoard = IntArray(TILES)
        var bestCost: Array<DoubleArray>? = null
        var bestReference: Array<FloatArray>? = null
        var bestDiff = Float.MAX_VALUE
        var nextDiff = Float.MAX_VALUE

        for ((n, puzzle) in puzzles.withIndex()) {
            val reference = puzzle.tiles
            val evened = inOrder(ranks, lineUps[n], scanned, empty)
            val cost = Array(TILES) { pos ->
                DoubleArray(TILES) { tile ->
                    when {
                        // a re-read: a position whose look didn't change keeps its tile, and the ones that did
                        // change get one of the tiles that were at them
                        pinned && pos !in free!! -> if (tile == known!![pos]) 0.0 else NEVER
                        pinned && tile !in movable -> NEVER
                        empty < 0 -> difference(evened[pos], reference[tile]).toDouble()
                        pos == empty -> if (tile == EMPTY) 0.0 else NEVER   // the empty space is where it was seen
                        tile == EMPTY -> NEVER
                        else -> difference(evened[pos], reference[tile]).toDouble()
                    }
                }
            }
            val board = assign(cost)
            // (a board that had to use an impossible pairing doesn't fit at all: a re-read that disagrees with
            // what was known)
            val average = if ((0 until TILES).any { cost[it][board[it]] >= NEVER }) Float.MAX_VALUE
                          else if (read.isEmpty()) 0f
                          else (read.sumOf { cost[it][board[it]] } / read.size).toFloat()

            if (average < bestDiff) {
                nextDiff = bestDiff
                bestName = puzzle.name
                bestPuzzle = puzzle
                bestBoard = board
                bestCost = cost
                bestReference = reference
                bestDiff = average
            } else if (average < nextDiff) nextDiff = average
        }

        // Look-alike tiles (two of the Castle's, four of the Tree's) have nearly the same summary, so the summaries
        // can put them the wrong way round. The one corner where each pair differs settles it (since December 2026):
        // swapped if the corner clearly says so. In a re-read, only when both of them are among the tiles read again.
        val settled = HashSet<Int>()   // tiles whose place the corner check is sure of
        for (pair in bestPuzzle?.lookAlikes.orEmpty()) {
            val atA = bestBoard.indexOf(pair.a)
            val atB = bestBoard.indexOf(pair.b)
            if (atA < 0 || atB < 0 || (pinned && (atA !in free!! || atB !in free))) continue
            val score = cornerScore(pixels, width, height, atA, atB, pair)
            if (score <= -CORNER_SURE) { bestBoard[atA] = pair.b; bestBoard[atB] = pair.a }
            if (score <= -CORNER_SURE || score >= CORNER_SURE) { settled += pair.a; settled += pair.b }
        }

        // An unsolvable reading means two tiles were mixed up. If two tiles that look the same (plain sky, say)
        // can be swapped, that's the answer: swap the pair whose swap costs the least. Any other pair would be a
        // guess (since November 2026; it used to swap any pair, even when a tile was misread because something
        // covered it), so the reading stays unsolvable and is refused. So would swapping a pair the corner check
        // has just settled.
        var corrected = emptyList<Int>()
        if (!isSolvable(bestBoard) && bestCost != null && bestReference != null) {
            val fix = cheapestSwap(bestBoard, bestCost, bestReference, settled)
            if (fix != null) {
                val (a, b) = fix
                val t = bestBoard[a]
                bestBoard[a] = bestBoard[b]
                bestBoard[b] = t
                corrected = listOf(a, b)
            }
        }

        // How sure the reading is (see Result.doubt)
        val costs = read.map { bestCost?.get(it)?.get(bestBoard[it]) ?: 0.0 }.sorted()
        val median = if (costs.isEmpty()) 0.0 else costs[costs.size / 2]
        val worstRatio = if (costs.isEmpty()) 0f else (costs.last() / maxOf(median, 1.0)).toFloat()
        val puzzleRatio = when {
            nextDiff == Float.MAX_VALUE -> Float.MAX_VALUE   // only one puzzle compared (a re-read)
            bestDiff <= 0f -> Float.MAX_VALUE
            else -> nextDiff / bestDiff
        }

        return Result(bestName, bestBoard, bestDiff, isSolvable(bestBoard), corrected, puzzleRatio, worstRatio)
    }

    // A first scan, allowed to nudge the tiles' area a few pixels. Some puzzles (Cerberus, with its thin chains and
    // flames) read much less surely with the area 3 pixels off: on the owner's phone a Cerberus board that the PC read
    // surely from a screenshot was refused as "too much like two puzzles" (December 2026). So the area moved by up to
    // 2 steps each way (a step = 1/250 of the puzzle's width, 2 pixels on the owner's phone) is tried too, even when
    // the area as found reads surely (it may only just pass), and the surest reading kept: a sure one over an unsure
    // one, then the one that fits best (25 readings, about 26 ms on the PC). `pixels` = the tiles plus `margin`
    // extra pixels on every side.
    class Nudged(val result: Result, val dx: Int, val dy: Int)

    fun identifyNudged(pixels: IntArray, width: Int, height: Int, margin: Int,
                       puzzles: List<PuzzleReferences.Puzzle>): Nudged? {
        val w = width - 2 * margin
        val h = height - 2 * margin
        if (w < GRID || h < GRID) return null
        val step = nudgeStep(w)
        val offsets = mutableListOf(0 to 0)
        for (dy in -2..2) for (dx in -2..2) {
            if ((dx != 0 || dy != 0) && maxOf(abs(dx), abs(dy)) * step <= margin) offsets += dx * step to dy * step
        }
        val lineUps = puzzles.map { lineUp(it.tiles) }     // (the same for every nudge)
        var best: Nudged? = null
        for ((dx, dy) in offsets) {
            val cut = IntArray(w * h) { i -> pixels[(margin + dy + i / w) * width + margin + dx + i % w] }
            val result = identify(cut, w, h, puzzles, lineUps = lineUps) ?: continue
            val b = best?.result
            val better = b == null ||
                (result.doubt() == null && b.doubt() != null) ||
                ((result.doubt() == null) == (b.doubt() == null) && result.difference < b.difference)
            if (better) best = Nudged(result, dx, dy)
        }
        return best
    }

    // The nudge step for tiles this wide, and the margin a scan cuts around them for identifyNudged
    fun nudgeStep(width: Int) = maxOf(1, width / 250)
    fun nudgeMargin(width: Int) = 2 * nudgeStep(width)

    // Finds the two positions (neither holding the empty space) whose tiles look the same and can be swapped
    // with the smallest increase in difference. Swapping two tiles always flips solvability. Null if no two do.
    // (`settled`: tiles the corner check has placed for sure, which are left where they are.)
    private fun cheapestSwap(board: IntArray, cost: Array<DoubleArray>, reference: Array<FloatArray>,
                             settled: Set<Int> = emptySet()): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        var bestIncrease = NEVER / 2   // (never a swap onto an impossible pairing)
        for (a in 0 until TILES) {
            if (board[a] == EMPTY || board[a] in settled) continue
            for (b in a + 1 until TILES) {
                if (board[b] == EMPTY || board[b] in settled) continue
                if (difference(reference[board[a]], reference[board[b]]) >= LOOK_ALIKE) continue
                val increase = cost[a][board[b]] + cost[b][board[a]] - cost[a][board[a]] - cost[b][board[b]]
                if (increase < bestIncrease) {
                    bestIncrease = increase
                    best = a to b
                }
            }
        }
        return best
    }

    // Which way round two look-alike tiles are, from the corner where they differ: the screen's colours there at
    // place `atA` minus those at place `atB`, compared with how tile a differs from tile b (pair.difference). About 1
    // if tile a is at atA and tile b at atB, about -1 if they're the other way round, near 0 if it can't be told
    // (how alike the two patterns are, whatever their strength: the brightness setting makes every difference
    // bigger or smaller, but never turns a darker colour into the lighter of two). `pixels` = just the tiles, as for identify.
    fun cornerScore(pixels: IntArray, width: Int, height: Int, atA: Int, atB: Int, pair: PuzzleReferences.LookAlike): Float {
        val a = cornerColours(pixels, width, height, atA, pair)
        val b = cornerColours(pixels, width, height, atB, pair)
        var alike = 0f
        var size = 0f
        var seen = 0f
        for (i in pair.difference.indices) {
            val d = a[i] - b[i]
            alike += d * pair.difference[i]
            size += pair.difference[i] * pair.difference[i]
            seen += d * d
        }
        return if (size <= 0f || seen <= 0f) 0f else alike / kotlin.math.sqrt(size * seen)
    }

    // The average colours of the 4 x 4 squares of a look-alike pair's corner, in the tile at this place
    private fun cornerColours(pixels: IntArray, w: Int, h: Int, place: Int, pair: PuzzleReferences.LookAlike): FloatArray {
        val tileW = w / GRID.toFloat()
        val tileH = h / GRID.toFloat()
        val x0 = (place % GRID + pair.left) * tileW
        val y0 = (place / GRID + pair.top) * tileH
        val boxW = (pair.right - pair.left) * tileW
        val boxH = (pair.bottom - pair.top) * tileH
        val result = FloatArray(CORNER_SQUARES * CORNER_SQUARES * 3)
        for (cy in 0 until CORNER_SQUARES) {
            val sy0 = (y0 + boxH * cy / CORNER_SQUARES).toInt().coerceIn(0, h - 1)
            val sy1 = max(sy0 + 1, (y0 + boxH * (cy + 1) / CORNER_SQUARES).toInt()).coerceAtMost(h)
            for (cx in 0 until CORNER_SQUARES) {
                val sx0 = (x0 + boxW * cx / CORNER_SQUARES).toInt().coerceIn(0, w - 1)
                val sx1 = max(sx0 + 1, (x0 + boxW * (cx + 1) / CORNER_SQUARES).toInt()).coerceAtMost(w)
                var r = 0L; var g = 0L; var b = 0L; var count = 0
                for (y in sy0 until sy1) for (x in sx0 until sx1) {
                    val c = pixels[y * w + x]
                    r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF
                    count++
                }
                val i = (cy * CORNER_SQUARES + cx) * 3
                val n = max(1, count).toFloat()
                result[i] = r / n; result[i + 1] = g / n; result[i + 2] = b / n
            }
        }
        return result
    }

    // The game's brightness setting (and a phone's night mode or colour settings) changes the tiles' colours, and
    // not evenly: at the lowest brightness, dark colours lose about a third and light ones a tenth (measured on the
    // owner's phone, November 2026). What it doesn't change is which colours are darker than which. So the colours
    // on screen are lined up from darkest to lightest (red, green and blue separately), and each one takes the
    // puzzle's colour in the same place in its line-up: the darkest red on screen becomes the puzzle's darkest
    // red, and so on. ranks[colour][i] = where value i of the scanned tiles comes in that line-up. The empty space
    // (`empty`, -1 if not known) is left out: it's the same brown at every brightness, so it would only pull the
    // line-up out of shape. Value i is then tile `kept(i)`'s.
    private fun ranks(scanned: Array<FloatArray>, empty: Int): Array<IntArray> {
        val tiles = if (empty >= 0) TILES - 1 else TILES
        val values = tiles * SAMPLE * SAMPLE
        return Array(3) { colour ->
            // (each value with its own number behind it, as one whole number: quick to sort, and equal ones stay in order. A colour is never
            // below 0, so its bits sort just as it does.)
            val order = LongArray(values) { i -> scanned[kept(i, empty)][(i % (SAMPLE * SAMPLE)) * 3 + colour].toRawBits().toLong() shl 32 or i.toLong() }
            order.sort()
            IntArray(values).also { rank -> for (place in order.indices) rank[order[place].toInt()] = place }
        }
    }

    // The tile that value i of the line-up belongs to, with the tile `empty` left out (-1: none left out)
    private fun kept(i: Int, empty: Int): Int {
        val tile = i / (SAMPLE * SAMPLE)
        return if (empty in 0..tile) tile + 1 else tile
    }

    // A puzzle's colours from darkest to lightest: red, green and blue separately (see inOrder)
    private fun lineUp(reference: Array<FloatArray>) = Array(3) { colour ->
        val perTile = SAMPLE * SAMPLE
        FloatArray((TILES - 1) * perTile) { i -> reference[kept(i, EMPTY)][(i % perTile) * 3 + colour] }.also { it.sort() }
    }

    // The scanned tiles in the reference puzzle's colours, by line-up (see ranks). The puzzle's own corner tile 24
    // is left out: in the wiki pictures it's the empty space's brown already, and on the screen the empty space is
    // left out too when it was found, so 24 tiles are lined up against 24. (When it wasn't, the screen's 25 are lined
    // up against the puzzle's 24, stretched to fit.) The empty space itself keeps its own colours (it isn't compared).
    private fun inOrder(ranks: Array<IntArray>, lineUp: Array<FloatArray>, scanned: Array<FloatArray>,
                        empty: Int): Array<FloatArray> {
        val perTile = SAMPLE * SAMPLE
        val result = Array(TILES) { FloatArray(TILE_BYTES) }
        if (empty >= 0) scanned[empty].copyInto(result[empty])
        for (colour in 0 until 3) {
            val sorted = lineUp[colour]
            val rank = ranks[colour]
            val last = rank.size - 1
            for (i in rank.indices) {
                // the same place in the puzzle's line-up, between two values if need be
                val at = rank[i].toFloat() / last * (sorted.size - 1)
                val low = at.toInt()
                val high = minOf(low + 1, sorted.size - 1)
                val value = sorted[low] + (sorted[high] - sorted[low]) * (at - low)
                result[kept(i, empty)][(i % perTile) * 3 + colour] = value
            }
        }
        return result
    }

    // Shrinks each of the 25 tiles to an 8 x 8 grid of average colours
    private fun features(pixels: IntArray, w: Int, h: Int): Array<FloatArray> {
        val tileW = w / GRID.toFloat()
        val tileH = h / GRID.toFloat()

        return Array(TILES) { tile ->
            val x0 = (tile % GRID) * tileW + tileW * (1 - INNER) / 2
            val y0 = (tile / GRID) * tileH + tileH * (1 - INNER) / 2
            val innerW = tileW * INNER
            val innerH = tileH * INNER
            val result = FloatArray(SAMPLE * SAMPLE * 3)

            for (cy in 0 until SAMPLE) {
                val sy0 = (y0 + innerH * cy / SAMPLE).toInt().coerceIn(0, h - 1)
                val sy1 = max(sy0 + 1, (y0 + innerH * (cy + 1) / SAMPLE).toInt()).coerceAtMost(h)
                for (cx in 0 until SAMPLE) {
                    val sx0 = (x0 + innerW * cx / SAMPLE).toInt().coerceIn(0, w - 1)
                    val sx1 = max(sx0 + 1, (x0 + innerW * (cx + 1) / SAMPLE).toInt()).coerceAtMost(w)
                    var r = 0L
                    var g = 0L
                    var b = 0L
                    var count = 0
                    for (y in sy0 until sy1) {
                        for (x in sx0 until sx1) {
                            val c = pixels[y * w + x]
                            r += (c shr 16) and 0xFF
                            g += (c shr 8) and 0xFF
                            b += c and 0xFF
                            count++
                        }
                    }
                    val i = (cy * SAMPLE + cx) * 3
                    val n = max(1, count).toFloat()
                    result[i] = r / n
                    result[i + 1] = g / n
                    result[i + 2] = b / n
                }
            }
            result
        }
    }

    // Reads assets/puzzle_tiles.bin (made by tools/puzzle-box/build_tile_fingerprints.py; the layout is written there).
    fun readPuzzles(bytes: ByteArray): List<PuzzleReferences.Puzzle> {
        val b = ByteBuffer.wrap(bytes)
        require(b.remaining() >= 5 && b.get() == 'P'.code.toByte() && b.get() == 'Z'.code.toByte() &&
            b.get() == 'L'.code.toByte() && b.get() == '1'.code.toByte()) { "not a puzzle tiles file" }
        val read = List(b.get().toInt() and 0xFF) {
            val name = ByteArray(b.get().toInt() and 0xFF).also { b.get(it) }.toString(Charsets.UTF_8)
            name to Array(TILES) {
                val colours = ByteArray(TILE_BYTES).also { b.get(it) }
                FloatArray(TILE_BYTES) { i -> (colours[i].toInt() and 0xFF).toFloat() }
            }
        }
        // Then the look-alike tiles, if the file has them: "LOOK", how many, and for each pair its puzzle, the two
        // tiles, the box they differ in (in 200ths of a cell) and the difference there (halved, signed bytes)
        val lookAlikes = HashMap<Int, MutableList<PuzzleReferences.LookAlike>>()
        if (b.remaining() >= 5 && b.get() == 'L'.code.toByte() && b.get() == 'O'.code.toByte() &&
            b.get() == 'O'.code.toByte() && b.get() == 'K'.code.toByte()) {
            repeat(b.get().toInt() and 0xFF) {
                val puzzle = b.get().toInt() and 0xFF
                val tileA = b.get().toInt() and 0xFF
                val tileB = b.get().toInt() and 0xFF
                val box = FloatArray(4) { (b.get().toInt() and 0xFF) / 200f }
                val difference = FloatArray(CORNER_SQUARES * CORNER_SQUARES * 3) { b.get().toInt() * 2f }
                lookAlikes.getOrPut(puzzle) { mutableListOf() } +=
                    PuzzleReferences.LookAlike(tileA, tileB, box[0], box[1], box[2], box[3], difference)
            }
        }
        return read.mapIndexed { i, (name, tiles) -> PuzzleReferences.Puzzle(name, tiles, lookAlikes[i].orEmpty()) }
    }

    private fun difference(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in a.indices) sum += abs(a[i] - b[i])
        return sum / a.size
    }

    // Pairs every screen position with a different tile so the total difference is as small
    // as possible (the "Hungarian algorithm"). Returns the tile for each position.
    private fun assign(cost: Array<DoubleArray>): IntArray {
        val n = cost.size
        val u = DoubleArray(n + 1)
        val v = DoubleArray(n + 1)
        val p = IntArray(n + 1)
        val way = IntArray(n + 1)
        for (i in 1..n) {
            p[0] = i
            var j0 = 0
            val minV = DoubleArray(n + 1) { Double.MAX_VALUE }
            val used = BooleanArray(n + 1)
            do {
                used[j0] = true
                val i0 = p[j0]
                var delta = Double.MAX_VALUE
                var j1 = 0
                for (j in 1..n) {
                    if (!used[j]) {
                        val current = cost[i0 - 1][j - 1] - u[i0] - v[j]
                        if (current < minV[j]) { minV[j] = current; way[j] = j0 }
                        if (minV[j] < delta) { delta = minV[j]; j1 = j }
                    }
                }
                for (j in 0..n) {
                    if (used[j]) { u[p[j]] += delta; v[j] -= delta } else minV[j] -= delta
                }
                j0 = j1
            } while (p[j0] != 0)
            do {
                val j1 = way[j0]
                p[j0] = p[j1]
                j0 = j1
            } while (j0 != 0)
        }
        val result = IntArray(n)
        for (j in 1..n) result[p[j] - 1] = j - 1
        return result
    }

    // On a 5 x 5 puzzle, a layout can be solved only if the tiles (ignoring the empty space)
    // are out of order an even number of times.
    fun isSolvable(board: IntArray): Boolean {
        var inversions = 0
        for (i in board.indices) {
            if (board[i] == EMPTY) continue
            for (j in i + 1 until board.size) {
                if (board[j] != EMPTY && board[j] < board[i]) inversions++
            }
        }
        return inversions % 2 == 0
    }
}
