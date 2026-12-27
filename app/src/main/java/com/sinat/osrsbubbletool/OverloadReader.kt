package com.sinat.osrsbubbletool

import com.sinat.osrsbubbletool.LightBoxReader.PixelSource
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt

// The Overload Timer's reading of the screen: finds the overload's square in the game's buff bar (the column of small
// squares beside the side panel).
//
// Each square is see-through, so the scene tints it, but its dark green outline is drawn solid, the same whatever is
// behind it. So the squares are found by their outline, on any size of screen, and its size gives the scale: it's 32
// game pixels from line to line. The item's icon starts at its top-left corner. Which one is the overload is told
// from its icon in brief (assets/overload/looks.tsv, made by tools/overload/build_overload_looks.py: 9 x 8 squares of
// colour, no pictures).
//
// No Android parts, so it's tested on a computer with moments of a recorded raid (OverloadReaderTest).
object OverloadReader {

    const val SIDE = 32f                    // the outline, from line to line, in game pixels
    private const val CELLS_X = 9           // the icon in brief: 9 x 8 squares of 4 x 4 game pixels
    private const val CELLS_Y = 8
    private const val CELL = 4f
    private const val ICON_ROWS = 5         // the rows compared: the time left is written over the ones below
    private const val WHOLE = 0.99f         // a cell the item covers this much of counts as covered whole

    // The time left: 8 game pixels tall, its first row this far down from the square's top line (measured)
    private const val LETTER_ROWS = 8
    private const val LETTER_TOP = 21.5f
    private const val RED_SECONDS = 18      // it's red from here down
    private const val MIN_CONTRAST = 40f    // the letters must be this much brighter than what's between them,
    private const val CLEAR_LEAD = 5f       // and the next best reading this much worse, or the two told apart

    private const val FOOT_SPOTS = 4        // places looked at across and down each cell of the potion's foot
    private const val FOOT_DARK = 130       // red + green + blue under this: the overload's black
    private const val FOOT_BLACK = 0.42f    // more of the foot than this must be black (0.52 or more in the recording;
                                            // another buff's, 0.3 at most),
    private const val FOOT_COLOURED = 0.05f // and no more than this any colour but the writing's

    private const val LEAST_SIZE = 34       // screen pixels, line to line
    private const val MOST_SIZE = 8         // and at most the screen's height / this
    private const val ROWS_LOOKED = 70      // the outlines are looked for on this many rows (a square is about 4 of them tall),
    private const val FROM_ACROSS = 0.4f    // from this far across the screen: the buff bar is beside the side panel
    private const val GAP = 2               // pixels an outline may be broken for
    private const val SPOTS = 24            // places looked at along each side
    private const val SIDE_SHOWS = 0.7f     // how much of each side must show
    private const val LINE_REACH = 4        // pixels outside the line that something lighter must start within,
    private const val LIGHTER = 14          // and how much lighter (its green)
    private const val STEP_TO_MIDDLE = 0.68f   // game pixels from halfway down that step to the line's middle (measured)

    // A buff's square, in screen pixels: the middles of its outline's left and top lines, and its size from line to line
    class Square(val left: Float, val top: Float, val size: Float) {
        val scale get() = size / SIDE
        // The screen pixel `g` game pixels into the square (its corner, where the icon starts, is the outer corner of
        // its line: half a game pixel before the line's middle)
        internal fun x(g: Float) = (left + (g - 0.5f) * scale).toInt()
        internal fun y(g: Float) = (top + (g - 0.5f) * scale).toInt()
    }

    // One overload's icon in brief: each cell's colour, and how much of it the item covers; and how far off a square's
    // icon may be and still be this one, on average and in the cell that's furthest off
    class Potion(val name: String, val mostApart: Float, val mostWorst: Float, val rgb: IntArray, val cover: FloatArray)

    // A digit, "m" or "s" of the game's small font: how far it moves the pen, and its ink, row by row (LETTER_ROWS of
    // them), a flag for each game pixel from the pen
    class Letter(val advance: Int, val ink: BooleanArray)

    class Looks(val potions: List<Potion>, letters: Map<Char, Letter>) {
        // Everything the square can say while an overload runs, each with its shape and colour: white, or red near the
        // end ("18s" starts white and then turns red)
        internal val labels: List<Label> = (1..5).map { Label("${it}m", false, letters) } +
            (RED_SECONDS..59).map { Label("${it}s", false, letters) } + (1..RED_SECONDS).map { Label("${it}s", true, letters) }
    }

    // One thing the square can say ("25s"): its ink, and how wide it is, in game pixels
    internal class Label(val text: String, val red: Boolean, letters: Map<Char, Letter>) {
        val width = text.sumOf { letters.getValue(it).advance }
        val ink = BooleanArray(width * LETTER_ROWS)
        init {
            var pen = 0
            for (c in text) {
                val l = letters.getValue(c)
                for (y in 0 until LETTER_ROWS) for (x in 0 until l.advance) if (l.ink[y * l.advance + x]) ink[y * width + pen + x] = true
                pen += l.advance
            }
        }
        // the pen's start, in game pixels from the square's corner: the game centres the writing in the square
        val left = (SIDE.toInt() - width) / 2
        fun inkAt(x: Int, y: Int) = x - left in 0 until width && ink[y * width + x - left]
    }

    // Reads assets/overload/looks.tsv
    fun readLooks(text: String): Looks {
        val potions = ArrayList<Potion>()
        val letters = HashMap<Char, Letter>()
        for (line in text.lineSequence()) {
            val f = line.trimEnd().split('\t')
            if (f[0] == "letter") {
                letters[f[1].single()] = Letter(f[2].toInt(), f[3].filter { it != ' ' }.map { it == '1' }.toBooleanArray())
            } else if (f[0] == "potion") {
                fun byte(i: Int) = f[4].substring(i * 2, i * 2 + 2).toInt(16)
                val n = CELLS_X * CELLS_Y
                potions.add(Potion(f[1], f[2].toFloat(), f[3].toFloat(), IntArray(n) { (byte(it * 4) shl 16) or (byte(it * 4 + 1) shl 8) or byte(it * 4 + 2) },
                    FloatArray(n) { byte(it * 4 + 3) / 255f }))
            }
        }
        return Looks(potions, letters)
    }

    // The timer's own number, drawn on the square, in game pixels. It keeps to the part above the time left, which is
    // read from under it, and the frame of the last 3 seconds goes just outside the outline: so the next look, which
    // sees them too when the whole screen is shared, still finds the square and reads it.
    object Mark {
        const val TEXT = 24f           // the number's text size (two digits and their edge just clear the outline)
        const val EDGE = 2.6f          // its black edge (half of it is behind the number)
        const val FOOT = 19.1f         // where it stands, down from the square's top line
        const val FRAME = 2.4f         // the frame's thickness,
        const val FRAME_GAP = 0.9f     // and how far out from the middle of the square's line it starts
    }

    // What a look found: the overload's square, and what's written in it (null: it couldn't be read)
    class Seen(val square: Square, val label: String?)

    // One look. `places`: where the square was on looks before (it's in one of two places, with the side panel open or
    // closed, unless another buff comes or goes). They're looked at first, which takes few pixels. `drawn`: where the
    // timer's number is drawn now, if it is: usually one of those places. Anywhere else, the overload's whole icon must
    // show. (A square partly under the number, when the squares moved up or down a little, isn't judged at all: the
    // number goes, and then it is.)
    fun look(p: PixelSource, looks: Looks, places: List<Square>, drawn: Square?): Seen? {
        val at = places.firstOrNull { isThere(p, it, looks) }
            ?: find(p, looks) { drawn == null || abs(it.left - drawn.left) > drawn.size || abs(it.top - drawn.top) > drawn.size } ?: return null
        return Seen(at, label(p, at, looks))
    }

    // Whether the overload is in a place it was in before, whatever the timer has drawn over it: the square's outline
    // shows, and the potion's dark foot does, around the time left
    private fun isThere(p: PixelSource, s: Square, looks: Looks): Boolean {
        if (!outlineShows(p, s)) return false
        return looks.potions.any { footShows(p, s, it) }
    }

    // Whether the potion's foot (the rows of cells the time left is written over) is an overload's: mostly black, and
    // the rest is the writing, white or red. Any other buff's has far less black there, or its own colours (a purple or
    // green potion).
    private fun footShows(p: PixelSource, s: Square, potion: Potion): Boolean {
        var dark = 0; var coloured = 0; var all = 0
        for (i in CELLS_X * ICON_ROWS until CELLS_X * CELLS_Y) {
            if (potion.cover[i] < WHOLE) continue
            for (k in 0 until FOOT_SPOTS * FOOT_SPOTS) {
                val x = s.x((i % CELLS_X + (k % FOOT_SPOTS + 0.5f) / FOOT_SPOTS) * CELL)
                val y = s.y((i / CELLS_X + (k / FOOT_SPOTS + 0.5f) / FOOT_SPOTS) * CELL)
                if (x >= p.width || y >= p.height) return false
                val c = p.rgb(x, y)
                val r = red(c); val g = green(c); val b = blue(c)
                all++
                if (r + g + b < FOOT_DARK) dark++
                else {
                    val writing = r > g + 30 && abs(g - b) < 25 && g < 70 || maxOf(r, g, b) - minOf(r, g, b) < 30   // red, or white to grey
                    if (!writing) coloured++
                }
            }
        }
        return dark > all * FOOT_BLACK && coloured <= all * FOOT_COLOURED
    }

    // The overload's square, or null if there's none on the screen
    fun find(p: PixelSource, looks: Looks, clear: (Square) -> Boolean = { true }): Square? =
        squares(p).firstOrNull { clear(it) && isOverload(p, it, looks) }

    // ---------------- The squares ----------------
    //
    // A square's outline is a dark green line (0, 47, 22) with a lighter green one round it, each a game pixel thick:
    // 1.4 screen pixels on a small phone, 3 on a big one. On a small one the line is never quite its own colour, so
    // it's known by being dark green with something lighter just outside it (the lighter line, or the timer's yellow
    // frame), not by an exact colour.

    private fun red(c: Int) = (c shr 16) and 0xFF
    private fun green(c: Int) = (c shr 8) and 0xFF
    private fun blue(c: Int) = c and 0xFF

    // Whether the outline goes through (x, y), with the outside in the direction (dx, dy)
    private fun lineAt(p: PixelSource, x: Int, y: Int, dx: Int, dy: Int): Boolean {
        val farX = x + LINE_REACH * dx; val farY = y + LINE_REACH * dy
        if (x < 0 || y < 0 || x >= p.width || y >= p.height || farX < 0 || farY < 0 || farX >= p.width || farY >= p.height) return false
        val c = p.rgb(x, y); val g = green(c)
        if (red(c) > 50 || g < 26 || g > 95 || g - red(c) < 14 || g < blue(c)) return false
        for (d in 1..LINE_REACH) if (green(p.rgb(x + d * dx, y + d * dy)) - g >= LIGHTER) return true
        return false
    }

    // Every buff's square on the screen
    fun squares(p: PixelSource): List<Square> {
        val found = ArrayList<Square>()
        val step = maxOf(8, p.height / ROWS_LOOKED)
        var y = step
        while (y < p.height - step) {
            for (x in (p.width * FROM_ACROSS).toInt() until p.width) {
                if (lineAt(p, x, y, -1, 0) && lineAt(p, x, y - 4, -1, 0) && lineAt(p, x, y + 4, -1, 0) &&
                    found.none { x >= it.left - 4 && x <= it.left + it.size + 4 && y >= it.top - 4 && y <= it.top + it.size + 4 }) {
                    squareAt(p, x, y)?.let { found.add(it) }
                }
            }
            y += step
        }
        return found
    }

    // The square whose left side goes through (x, y), or null
    private fun squareAt(p: PixelSource, x: Int, y: Int): Square? {
        val most = p.height / MOST_SIZE
        val top = lineEnd(p, x, y, -1, most); val bottom = lineEnd(p, x, y, 1, most)
        // the side's ends are the outline's outer edges, a line's thickness (a 33rd of it) further apart than the
        // middles of the lines
        val rough = (bottom - top + 1) * SIDE / (SIDE + 1)
        if (rough < LEAST_SIZE || rough > most) return null
        val t = top + rough / SIDE / 2
        val near = 2 + (rough * 0.04f).toInt()       // how far off the other sides may be from there, in pixels
        val left = side(p, x, near, t, rough, -1, 0) ?: return null
        val right = side(p, (left + rough).roundToInt(), near, t, rough, 1, 0) ?: return null
        val upper = side(p, t.roundToInt(), near, left, right - left, 0, -1) ?: return null
        val lower = side(p, (upper + rough).roundToInt(), near, left, right - left, 0, 1) ?: return null
        if (abs((right - left) - (lower - upper)) > near) return null
        return Square(left, upper, (right - left + lower - upper) / 2)
    }

    // How far the left side goes from (x, y) up (step -1) or down (1), looking at most `most` pixels
    private fun lineEnd(p: PixelSource, x: Int, y: Int, step: Int, most: Int): Int {
        var end = y; var at = y; var broken = 0
        while (abs(at - y) <= most) {
            at += step
            if (lineAt(p, x, at, -1, 0) || lineAt(p, x - 1, at, -1, 0) || lineAt(p, x + 1, at, -1, 0)) { end = at; broken = 0 }
            else if (++broken > GAP) break
        }
        return end
    }

    // One side of a square, near column (or, for the top and bottom, row) `at`: the middle of its line, to a part of a
    // pixel, or null if there's none. `from`, `length`: the side's start and how long it is, along it; (dx, dy): which
    // way is outside.
    // It's measured from the step between the lighter line outside and the dark one, which is there whatever the
    // scene. (Not from the darkest pixels: in a black place the inside of the square is darker still.)
    private fun side(p: PixelSource, at: Int, near: Int, from: Float, length: Float, dx: Int, dy: Int): Float? {
        val out = dx + dy; val thick = length / SIDE
        fun green(k: Int) = lightness(p, k, from, length, dx != 0)
        val dark = (at - near..at + near).filter { shows(p, it, from, length, dx, dy) >= SIDE_SHOWS }
        // the line, where the step is biggest, and from there its outermost column
        var line = dark.maxByOrNull { green(it + out * ceil(thick).toInt()) - green(it) } ?: return null
        while (line + out in dark) line += out
        val outer = line + out * (thick / 2 + 0.5f).roundToInt()
        val halfway = (green(outer) + (0..thick.toInt()).minOf { green(line - out * it) }) / 2
        var k = outer; var here = green(k)
        while (k != line - out * thick.toInt()) {
            val next = green(k - out)
            if (next < halfway) return k + 0.5f - out * ((here - halfway) / maxOf(here - next, 1f) + STEP_TO_MIDDLE * thick)
            k -= out; here = next
        }
        return line + 0.5f
    }

    // How much of a side shows at column (or row) `at`
    private fun shows(p: PixelSource, at: Int, from: Float, length: Float, dx: Int, dy: Int): Float {
        return (1..SPOTS).count {
            val along = (from + length * it / (SPOTS + 1)).toInt()
            if (dx != 0) lineAt(p, at, along, dx, dy) else lineAt(p, along, at, dx, dy)
        } / SPOTS.toFloat()
    }

    // How light a column (or a row) is along a side: its green, on average
    private fun lightness(p: PixelSource, at: Int, from: Float, length: Float, column: Boolean): Float {
        var sum = 0
        for (i in 1..SPOTS) {
            val along = (from + length * i / (SPOTS + 1)).toInt()
            val x = if (column) at else along; val y = if (column) along else at
            if (x < 0 || y < 0 || x >= p.width || y >= p.height) return 0f
            sum += green(p.rgb(x, y))
        }
        return sum / SPOTS.toFloat()
    }

    // Whether a square's outline shows where one was: at least three of its sides (the game's tooltip often lies over
    // the left one, for seconds on end)
    private fun outlineShows(p: PixelSource, s: Square): Boolean {
        fun near(at: Float, from: Float, dx: Int, dy: Int) = (-1..1).any { shows(p, at.toInt() + it, from, s.size, dx, dy) >= SIDE_SHOWS }
        var missing = 0
        if (!near(s.left, s.top, -1, 0)) missing++
        if (!near(s.left + s.size, s.top, 1, 0)) missing++
        if (missing > 1) return false
        if (!near(s.top, s.left, 0, -1)) missing++
        if (missing > 1) return false
        if (!near(s.top + s.size, s.left, 0, 1)) missing++
        return missing <= 1
    }

    // ---------------- The icon ----------------

    // Whether a square's icon is an overload's: its colours, over the cells the overload covers whole, at the brightness
    // setting that suits it best. Both the average and the worst cell count: a super combat potion is as dark as the
    // Nightmare Zone's overload, but not everywhere.
    fun isOverload(p: PixelSource, s: Square, looks: Looks): Boolean = looks.potions.any { potion ->
        val (mean, worst) = apart(p, s, potion)
        mean <= potion.mostApart && worst <= potion.mostWorst
    }

    // How far the icon's colours are from a potion's: on average, and in the cell that's furthest off
    private fun apart(p: PixelSource, s: Square, potion: Potion): Pair<Float, Float> {
        val cells = (0 until CELLS_X * ICON_ROWS).filter { potion.cover[it] >= WHOLE }
        val seen = cells.map { colourOf(p, s, it % CELLS_X * CELL, it / CELLS_X * CELL) }
        var best = 255f to 255f
        for (shade in SHADES) {
            var total = 0f; var worst = 0f
            for ((n, i) in cells.withIndex()) {
                val c = seen[n]; val want = potion.rgb[i]
                val off = (abs(c[0] - shade[red(want)]) + abs(c[1] - shade[green(want)]) + abs(c[2] - shade[blue(want)])) / 3f
                total += off; worst = maxOf(worst, off)
            }
            if (total / cells.size < best.first) best = total / cells.size to worst
        }
        return best
    }

    // How bright the game draws a colour at each brightness setting (the icons in the file are RuneLite's, drawn at one)
    private val SHADES = floatArrayOf(0.75f, 0.9f, 1.05f, 1.2f, 1.4f, 1.65f).map { b ->
        IntArray(256) { v -> (255f * (v / 255f).pow(b)).roundToInt() }
    }

    // The average colour of a cell, its corner (gx, gy) game pixels into the square
    private fun colourOf(p: PixelSource, s: Square, gx: Float, gy: Float): FloatArray {
        val x0 = s.x(gx); val x1 = s.x(gx + CELL); val y0 = s.y(gy); val y1 = s.y(gy + CELL)
        var r = 0; var g = 0; var b = 0; var n = 0
        for (y in y0 until y1) for (x in x0 until x1) {
            if (x < 0 || y < 0 || x >= p.width || y >= p.height) continue
            val c = p.rgb(x, y)
            r += red(c); g += green(c); b += blue(c); n++
        }
        return if (n == 0) floatArrayOf(255f, 0f, 255f) else floatArrayOf(r / n.toFloat(), g / n.toFloat(), b / n.toFloat())
    }

    // ---------------- The time left ----------------

    // What's written in an overload's square ("4m", "25s"), or null if it can't be read surely. Everything it could say
    // is tried where the game would write it, in the colour it would (white, or red for the last 18 seconds): the ink of
    // the right one is bright, and what's between its letters isn't. Two that fit nearly as well ("38s" and "30s") are
    // told apart by the few spots where only one of them has ink.
    fun label(p: PixelSource, s: Square, looks: Looks): String? {
        val light = Writing(p, s)
        var best: Label? = null; var next: Label? = null
        var most = 0f; var second = 0f; var atX = 0; var atY = 0
        for (label in looks.labels) {
            var contrast = 0f; var x = 0; var y = 0
            for (dy in -1..1) for (dx in -1..1) {
                val c = contrast(light, label, dx, dy)
                if (c > contrast) { contrast = c; x = dx; y = dy }
            }
            if (contrast > most) { next = best; second = most; best = label; most = contrast; atX = x; atY = y }
            else if (contrast > second) { next = label; second = contrast }
        }
        if (best == null || most < MIN_CONTRAST) return null
        return best.text.takeIf { next == null || most - second >= CLEAR_LEAD || onlyBest(light, best, next, atX, atY) }
    }

    // How much each spot of the square's bottom part looks like the writing, twice in every game pixel each way, so
    // the writing can be tried half a game pixel off. (Each spot is read once, between the screen's pixels: on a small
    // phone a letter's line is hardly more than a pixel thick.)
    private class Writing(p: PixelSource, s: Square) {
        private val white = FloatArray(ACROSS * DOWN)
        private val red = FloatArray(ACROSS * DOWN)
        init {
            for (j in 0 until DOWN) for (i in 0 until ACROSS) {
                val x = s.left + ((i - 1) / 2f) * s.scale - 0.5f; val y = s.top + (LETTER_TOP + (j - 1) / 2f) * s.scale - 0.5f
                val x0 = x.toInt(); val y0 = y.toInt()
                if (x0 < 0 || y0 < 0 || x0 + 1 >= p.width || y0 + 1 >= p.height) continue
                val fx = x - x0; val fy = y - y0
                for (k in 0 until 4) {
                    val c = p.rgb(x0 + k % 2, y0 + k / 2)
                    val part = (if (k % 2 == 0) 1 - fx else fx) * (if (k / 2 == 0) 1 - fy else fy)
                    white[j * ACROSS + i] += minOf(red(c), green(c), blue(c)) * part
                    red[j * ACROSS + i] += (red(c) - maxOf(green(c), blue(c))) * part
                }
            }
        }
        // at the middle of a game pixel of the writing (its row from the writing's top), `dx`, `dy` half pixels off
        fun at(label: Label, gx: Int, gy: Int, dx: Int, dy: Int) = (if (label.red) red else white)[(2 * gy + dy + 1) * ACROSS + 2 * gx + dx + 1]
        private companion object {
            const val ACROSS = 2 * 32 + 1
            const val DOWN = 2 * LETTER_ROWS + 1
        }
    }

    private fun contrast(light: Writing, label: Label, dx: Int, dy: Int): Float {
        var ink = 0f; var inked = 0; var gaps = 0f; var empty = 0
        for (gy in 0 until LETTER_ROWS) for (gx in label.left until label.left + label.width) {
            val here = light.at(label, gx, gy, dx, dy)
            if (label.inkAt(gx, gy)) { ink += here; inked++ } else { gaps += here; empty++ }
        }
        return ink / inked - gaps / empty
    }

    // Whether the spots where only `best` has ink are bright and those where only `next` has are dark: either side of
    // halfway between this writing's own ink and what's between its letters
    private fun onlyBest(light: Writing, best: Label, next: Label, dx: Int, dy: Int): Boolean {
        val sum = FloatArray(4); val n = IntArray(4)   // 0: neither has ink, 1: best only, 2: next only, 3: both
        for (gy in 0 until LETTER_ROWS) for (gx in minOf(best.left, next.left) until maxOf(best.left + best.width, next.left + next.width)) {
            val kind = (if (best.inkAt(gx, gy)) 1 else 0) + (if (next.inkAt(gx, gy)) 2 else 0)
            sum[kind] += light.at(best, gx, gy, dx, dy); n[kind]++
        }
        fun mean(kind: Int) = sum[kind] / n[kind]
        val halfway = (mean(0) + mean(3)) / 2
        return (n[1] == 0 || mean(1) > halfway) && (n[2] == 0 || mean(2) < halfway)
    }
}
