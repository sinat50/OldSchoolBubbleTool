package com.sinat.osrsbubbletool

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

// Better GE's screen reader: finds the Grand Exchange window, tells which of its screens is open from its title
// ("Grand Exchange: Set up offer", "...: Offer status", or plain "Grand Exchange" for the 8 slots), and reads the item's
// name in it, by the name's shape. No Android parts, so it's tested on a computer (GeReaderTest, on the owner's
// screenshots in Documents\Androiddev\ge_shots).
//
// How a name is read. The game writes it in its bold font, in orange, with a black shadow, and then the whole game is
// scaled up to the screen (about 2.16 screen pixels a game pixel on the owner's phone). The screen's ink (how orange
// each pixel is) is averaged back over each game pixel, and each column is summed in six bands from top to bottom
// (above the small letters, the small letters' height in four, the tails of g, p and y). Every tradeable item's name
// is worked out the same way from the font's letters (assets/ge/letters.tsv, numbers only, no font file), and the
// name whose columns are closest wins. When two are nearly as close (names that differ by one letter or digit, like
// "Prayer potion(2)" and "(3)"), only the columns where they differ decide. The build script
// (tools/better-ge/build_items.py --check) draws every name the way a phone shows it and checks each reads back as
// itself.
//
// Sizes are in game pixels: the title's width tells how many screen pixels one game pixel is (`Window.scale`), so it
// works on any phone, and wherever the window is (it slides sideways when the inventory opens or closes).
object GeReader {

    // Must match tools/better-ge/build_items.py
    const val CAP_TOP = 7      // a capital letter's top row in the font's rows
    const val ROWS = 24        // rows looked at, from 7 above a capital's top
    private val BANDS = arrayOf(intArrayOf(0, 9), intArrayOf(9, 11), intArrayOf(11, 13), intArrayOf(13, 15),
        intArrayOf(15, 17), intArrayOf(17, 24))
    const val BLUR = 0.2       // the screen's softening, roughly: this much of each column spills into its neighbours
    const val WIDTH_COST = 0.02
    const val TIE = 0.03       // names this close to the best are compared again, only where they differ

    // How sure it must be: on the owner's screenshots the right name scores -0.10 to -0.26, and anything that isn't an
    // item's name (like "Choose an item...") -0.5 or worse
    private const val MIN_SCORE = -0.3

    // The window's layout, in game pixels from the title's middle (across) and the top of its capital G (down),
    // measured on the owner's screenshots (2.16 screen pixels a game pixel; the title "Grand Exchange: Set up offer"
    // from x 762 to 1175, its top at y 367)
    private const val TITLE_HEIGHT = 14.0     // the title's ink, from G's top to g's tail
    private const val NAME_DOWN = 34.72       // the item name's capitals' top
    private const val NAME_LEFT = -72.2       // the name's left edge (it's written from there, left-aligned)
    private const val NAME_SLACK = 2.5        // ...give or take this
    private const val NAME_RIGHT = 228.0      // the name box's right edge
    private const val WORD_GAP = 8.0          // a wider gap than this ends the name (between words it's 4)
    // The name box: the empty part under the item's description is where the prices go
    private const val BOX_LEFT = -77.0
    private const val BOX_RIGHT = 227.0
    private const val BOX_BOTTOM = 114.0
    private const val FREE_FROM = 64.0        // below a one-line description (its tails end at 61.6)
    private const val PANEL_MIN = 40.0        // the prices with their small graph need this much height...
    private const val BESIDE_MIN = 140.0      // ...or, beside a line of writing (a sell offer's "Convenience fee: 2%"),
                                              // this much width for the prices alone
    // Right of the Confirm button (the "Set up offer" screen only: the "Offer status" screen has its collection boxes there)
    private const val CONFIRM_RIGHT_LEFT = 81.0
    private const val CONFIRM_RIGHT_TOP = 230.0
    private const val CONFIRM_RIGHT_BOTTOM = 280.0

    // ---------------- The font and the items ----------------

    // One letter of the bold font: how far it moves the pen on, where its ink starts from the pen, and its ink per
    // column (each column's six bands, top to bottom)
    class Letter(val advance: Int, val left: Int, val columns: Array<IntArray>)

    fun readLetters(text: String): Map<Char, Letter> = text.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { line ->
            val parts = line.split('\t')
            val columns = if (parts.size < 4 || parts[3].isBlank()) emptyArray()
                          else parts[3].split(' ').map { c -> c.split(',').map(String::toInt).toIntArray() }.toTypedArray()
            parts[0].toInt().toChar() to Letter(parts[1].toInt(), parts[2].toInt(), columns)
        }

    class Item(val id: Int, val name: String, val limit: Int?)

    fun readItems(text: String): List<Item> = text.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { line ->
            val parts = line.split('\t')
            Item(parts[0].toInt(), parts[1], parts.getOrNull(2)?.toIntOrNull())
        }
        .toList()

    // The words that aren't an item but sit where an item's name goes: read as "no item"
    const val NO_ITEM = "Choose an item..."

    // A name's ink per band and column (bands x columns), added up from its letters, from its first inked column to
    // its last; null if it has a letter the font table doesn't (same as the build script's compose)
    fun inkOf(text: String, letters: Map<Char, Letter>): Array<IntArray>? {
        var pen = 0
        var start = Int.MAX_VALUE
        var end = Int.MIN_VALUE
        for (ch in text) {
            val l = letters[ch] ?: return null
            if (l.columns.isNotEmpty()) {
                start = minOf(start, pen + l.left)
                end = maxOf(end, pen + l.left + l.columns.size)
            }
            pen += l.advance
        }
        if (start > end) return null
        val out = Array(BANDS.size) { IntArray(end - start) }
        pen = 0
        for (ch in text) {
            val l = letters.getValue(ch)
            for ((c, col) in l.columns.withIndex()) for (b in col.indices) out[b][pen + l.left - start + c] += col[b]
            pen += l.advance
        }
        // (trimmed to its inked columns, as the screen's reading is)
        val first = (0 until end - start).first { c -> out.any { it[c] > 0 } }
        val last = (0 until end - start).last { c -> out.any { it[c] > 0 } }
        return Array(BANDS.size) { b -> out[b].copyOfRange(first, last + 1) }
    }

    // The same, softened a little the way the screen softens it: what a name is expected to look like when read
    fun shapeOf(text: String, letters: Map<Char, Letter>): Array<DoubleArray>? {
        val ink = inkOf(text, letters) ?: return null
        return Array(ink.size) { b ->
            val row = ink[b]
            DoubleArray(row.size) { c ->
                (1 - 2 * BLUR) * row[c] + BLUR * (row.getOrElse(c - 1) { 0 } + row.getOrElse(c + 1) { 0 })
            }
        }
    }

    // Every name the reader can give, with the items that have it (a few names belong to several items, like the
    // four colours of "Pirate bandana") and each name's width; shapes are worked out when first needed and kept.
    // Everything but the kept shapes is fixed once made; the shapes are locked, as two threads can read at once (just
    // after Stop then Start, the old look can still be finishing on its own thread while the new one starts).
    class Catalog(items: List<Item>, val letters: Map<Char, Letter>) {
        val byName: Map<String, List<Item>> = items.groupBy { it.name }.mapValues { (_, list) -> list.sortedBy { it.id } }
        private val names: List<String> = byName.keys.filter { inkOf(it, letters) != null } + NO_ITEM
        private val byWidth: Map<Int, List<String>> = names.groupBy { inkOf(it, letters)!![0].size }
        private val shapes = HashMap<String, Array<DoubleArray>>()

        fun namesOfWidth(width: Int): List<String> = byWidth[width] ?: emptyList()

        fun shape(name: String): Array<DoubleArray> = synchronized(shapes) {
            if (shapes.size > 1500) shapes.clear()   // (enough for many reads; don't keep every name forever)
            shapes.getOrPut(name) { shapeOf(name, letters)!! }
        }
    }

    // ---------------- The screen ----------------

    // How orange a pixel is: 1 = the game's orange writing, 0 = the brown background or the black shadow
    // (pure arithmetic on red minus blue: orange 255,152,31 gives 224, the background 73,64,52 gives 21)
    fun ink(rgb: Int): Double {
        val r = rgb shr 16 and 0xFF
        val b = rgb and 0xFF
        return ((r - b - 40) / 180.0).coerceIn(0.0, 1.0)
    }

    // The screen's ink averaged over each game pixel of a line of writing: ROWS rows, `columns` columns, starting at
    // screen x `left`, with a capital's top at screen y `capTop`; then cut to its inked columns and summed in the bands
    // (bands x columns). Null if nothing is written there.
    fun readInk(p: LightBoxReader.PixelSource, left: Double, capTop: Double, scale: Double, columns: Int): Array<DoubleArray>? {
        val top = capTop - CAP_TOP * scale
        val grid = Array(ROWS) { DoubleArray(columns) }
        // each screen pixel's ink, shared out over the game pixels it overlaps
        val y0 = floor(top).toInt().coerceAtLeast(0)
        val y1 = ceil(top + ROWS * scale).toInt().coerceAtMost(p.height)
        val x0 = floor(left).toInt().coerceAtLeast(0)
        val x1 = ceil(left + columns * scale).toInt().coerceAtMost(p.width)
        for (y in y0 until y1) {
            val ra = floor((y - top) / scale).toInt()
            for (x in x0 until x1) {
                val v = ink(p.rgb(x, y))
                if (v == 0.0) continue
                val ca = floor((x - left) / scale).toInt()
                for (r in ra..ra + 1) {
                    if (r < 0 || r >= ROWS) continue
                    val wy = minOf(top + (r + 1) * scale, y + 1.0) - maxOf(top + r * scale, y.toDouble())
                    if (wy <= 0) continue
                    for (c in ca..ca + 1) {
                        if (c < 0 || c >= columns) continue
                        val wx = minOf(left + (c + 1) * scale, x + 1.0) - maxOf(left + c * scale, x.toDouble())
                        if (wx > 0) grid[r][c] += v * wx * wy
                    }
                }
            }
        }
        val area = scale * scale
        val inked = (0 until columns).filter { c -> (0 until ROWS).any { grid[it][c] / area > 0.25 } }
        if (inked.isEmpty()) return null
        val first = inked.first()
        val last = inked.last()
        return Array(BANDS.size) { b ->
            DoubleArray(last - first + 1) { c -> (BANDS[b][0] until BANDS[b][1]).sumOf { grid[it][first + c] } / area }
        }
    }

    // `seen` lined up under a shape `width` columns wide, moved `shift` columns along (their middles together)
    private fun aligned(seen: Array<DoubleArray>, width: Int, shift: Double): Array<DoubleArray> {
        val w = seen[0].size
        return Array(seen.size) { b ->
            val row = seen[b]
            DoubleArray(width) { c ->
                val x = c + shift + (w - width) / 2.0
                val i = floor(x).toInt()
                val f = x - i
                (if (i in 0 until w) row[i] * (1 - f) else 0.0) + (if (i + 1 in 0 until w) row[i + 1] * f else 0.0)
            }
        }
    }

    // How far apart two inks are (0 = the same, 1 = nothing alike), of the same width
    private fun distance(a: Array<DoubleArray>, b: Array<DoubleArray>): Double {
        var diff = 0.0
        var total = 0.0
        for (k in a.indices) for (c in a[k].indices) {
            diff += abs(a[k][c] - b[k][c])
            total += a[k][c] + b[k][c]
        }
        return if (total > 0) diff / total else 1.0
    }

    // How well `seen` fits a shape: the best over small shifts, less a little for a different width
    private class Fit(val name: String, val score: Double, val width: Int, val shift: Double)

    private fun fit(seen: Array<DoubleArray>, name: String, shape: Array<DoubleArray>): Fit {
        val width = shape[0].size
        var best = Double.MAX_VALUE
        var bestShift = 0.0
        var shift = -1.0
        while (shift <= 1.0) {
            val d = distance(shape, aligned(seen, width, shift))
            if (d < best) { best = d; bestShift = shift }
            shift += 0.25
        }
        return Fit(name, -best - WIDTH_COST * abs(seen[0].size - width), width, bestShift)
    }

    // The name `seen` is, and how well it fits (null name: not sure, or not an item). `unsure`: something is written
    // there but it matches no name surely (an item missing from the list, or a blurred look), as opposed to
    // "Choose an item...", which is read surely and means no item is picked.
    class Match(val name: String?, val score: Double, val unsure: Boolean = false)

    fun match(seen: Array<DoubleArray>, catalog: Catalog): Match {
        val w = seen[0].size
        val fits = ArrayList<Fit>()
        for (width in w - 2..w + 2) for (name in catalog.namesOfWidth(width)) fits.add(fit(seen, name, catalog.shape(name)))
        if (fits.isEmpty()) return Match(null, -9.0, unsure = true)
        fits.sortByDescending { it.score }
        val best = fits[0]
        if (best.score < MIN_SCORE) return Match(null, best.score, unsure = true)
        // Nearly as good: compare only the columns where those names differ from each other, each lined up on its own
        val close = fits.filter { it.score > best.score - TIE }
        var winner = best
        if (close.size > 1) {
            val shapes = close.map { catalog.shape(it.name) }
            val seens = close.map { aligned(seen, it.width, it.shift) }
            val wide = shapes.maxOf { it[0].size }
            fun at(a: Array<DoubleArray>, k: Int, c: Int) = if (c < a[k].size) a[k][c] else 0.0
            var bestD = Double.MAX_VALUE
            for (i in close.indices) {
                var d = 0.0
                var n = 0
                for (k in BANDS.indices) for (c in 0 until wide) {
                    val values = shapes.map { at(it, k, c) }
                    if (values.max() - values.min() <= 0.3) continue
                    d += abs(at(shapes[i], k, c) - at(seens[i], k, c))
                    n++
                }
                val mean = if (n > 0) d / n else 0.0
                if (mean < bestD) { bestD = mean; winner = close[i] }
            }
        }
        return Match(if (winner.name == NO_ITEM) null else winner.name, best.score)
    }

    // ---------------- The window ----------------

    enum class Screen(val title: String, val hasItem: Boolean) {
        SLOTS("Grand Exchange", false),
        SET_UP("Grand Exchange: Set up offer", true),
        STATUS("Grand Exchange: Offer status", true)
    }

    // The window, found by its title: which screen, screen pixels per game pixel, the title's middle (across) and the
    // top of its capital G (down)
    class Window(val screen: Screen, val scale: Double, val middle: Double, val top: Double) {
        fun x(gameX: Double) = middle + gameX * scale
        fun y(gameY: Double) = top + gameY * scale
        var print = 0L   // what the title looked like when it was found (titlePrint)
    }

    // A quick fingerprint of the title's place (its rows, 100 game pixels either side of its middle): the same as
    // last time = the window is still there, unmoved, with the same title, and needs no searching for
    private fun titlePrint(p: LightBoxReader.PixelSource, w: Window): Long {
        val x0 = w.x(-100.0).toInt().coerceAtLeast(0)
        val x1 = w.x(100.0).toInt().coerceAtMost(p.width)
        val y0 = w.y(-2.0).toInt().coerceAtLeast(0)
        val y1 = w.y(TITLE_HEIGHT + 2).toInt().coerceAtMost(p.height)
        var h = 1125899906842597L
        for (x in x0 until x1) {
            var n = 0
            for (y in y0 until y1) if (ink(p.rgb(x, y)) > 0.5) n++
            h = 31 * h + n
        }
        return h
    }

    // Finds the window: the highest band of orange writing that reads as one of the titles. `last` = where it was
    // last time: looked at first (it only slides sideways), so a window that's still there costs a narrow search.
    fun findWindow(p: LightBoxReader.PixelSource, letters: Map<Char, Letter>, last: Window? = null): Window? {
        if (last != null) {
            if (last.print != 0L && titlePrint(p, last) == last.print) return last
            val pad = 4 * last.scale
            findTitle(p, letters, (last.top - pad).toInt(), (last.top + (TITLE_HEIGHT + 4) * last.scale).toInt())
                ?.let { it.print = titlePrint(p, it); return it }
        }
        return findTitle(p, letters, 0, (p.height * 0.75).toInt())?.also { it.print = titlePrint(p, it) }
    }

    private val titleShapes = HashMap<Screen, Array<DoubleArray>>()

    // Rows from y0 to y1 (not included) with at least `least` orange pixels between x0 and x1, joined into bands of
    // rows next to each other (top to bottom)
    private fun bands(p: LightBoxReader.PixelSource, x0: Int, x1: Int, y0: Int, y1: Int, least: Int): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = -1
        for (y in y0..y1) {
            var n = 0
            if (y < y1) for (x in x0 until x1) if (ink(p.rgb(x, y)) > 0.5 && ++n >= least) break
            if (y < y1 && n >= least) { if (start < 0) start = y }
            else if (start >= 0) { out.add(start until y); start = -1 }
        }
        return out
    }

    // Columns from x0 to x1 with orange in `rows`, joined into runs where the gaps are no wider than `gap`
    private fun runs(p: LightBoxReader.PixelSource, x0: Int, x1: Int, rows: IntRange, gap: Double): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = -1
        var end = -1
        for (x in x0 until x1) {
            var inked = false
            for (y in rows) if (ink(p.rgb(x, y)) > 0.5) { inked = true; break }
            if (!inked) continue
            if (start >= 0 && x - end > gap) { out.add(start..end); start = -1 }
            if (start < 0) start = x
            end = x
        }
        if (start >= 0) out.add(start..end)
        return out
    }

    // The title, between rows fromY and toY. Orange in the game's scene can share the title's rows (a fire, a pet,
    // orange armour beside the window: on the owner's phone that hid the window), so it's found in steps: bands of
    // rows with orange across the screen; in each, runs of orange columns (words close together); then, within each
    // run's own columns, the bands of rows again (the scene's orange above or below now falls apart from the
    // title, as the window's dark frame is between them) and the run of the title's words in those rows alone.
    // Each one about the right height for its width is checked by its shape; the highest title found wins.
    private fun findTitle(p: LightBoxReader.PixelSource, letters: Map<Char, Letter>, fromY: Int, toY: Int): Window? {
        val y0 = fromY.coerceAtLeast(0)
        val y1 = toY.coerceAtMost(p.height)
        if (y1 - y0 < 8) return null
        val shapes = synchronized(titleShapes) {
            Screen.entries.associateWith { s -> titleShapes.getOrPut(s) { shapeOf(s.title, letters)!! } }
        }
        for (band in bands(p, 0, p.width, y0, y1, 3)) {
            if (band.last - band.first + 1 < 12) continue
            var best: Window? = null
            var bestScore = MIN_SCORE
            for (wide in runs(p, 0, p.width, band, 30.0)) {
                if (wide.last - wide.first + 1 < 40) continue
                for (rows in bands(p, wide.first, wide.last + 1, band.first, band.last + 1, 2)) {
                    val h = rows.last - rows.first + 1
                    if (h < 12 || h > 80) continue
                    for (run in runs(p, wide.first, wide.last + 1, rows, 1.2 * h)) {
                        val w = run.last - run.first + 1
                        fun score(screen: Screen, s: Double): Double {
                            val seen = readInk(p, run.first - 1.0, rows.first.toDouble(), s, (w / s).roundToInt() + 2) ?: return -9.0
                            return fit(seen, screen.title, shapes.getValue(screen)).score
                        }
                        // each title at the scale its width gives; then, for the one that fits best, a little either
                        // side (the title's width is only known to a pixel or two)
                        var near: Screen? = null
                        var nearScore = MIN_SCORE - 0.15
                        for ((screen, shape) in shapes) {
                            val s0 = w.toDouble() / shape[0].size
                            if (s0 !in 1.0..5.0 || abs(h / s0 - TITLE_HEIGHT) > 1.6) continue
                            val f = score(screen, s0)
                            if (f > nearScore) { nearScore = f; near = screen }
                        }
                        val screen = near ?: continue
                        val s0 = w.toDouble() / shapes.getValue(screen)[0].size
                        for (k in -3..3) {
                            val s = s0 * (1 + k * 0.005)
                            val f = if (k == 0) nearScore else score(screen, s)
                            if (f > bestScore) {
                                bestScore = f
                                best = Window(screen, s, (run.first + run.last + 1) / 2.0, rows.first.toDouble())
                            }
                        }
                    }
                }
            }
            if (best != null) return best
        }
        return null
    }

    // ---------------- The item's name ----------------

    // Where the item's name is written (screen pixels), found from where its ink is; null = nothing written there,
    // or not where a name starts
    class NameSpot(val left: Int, val right: Int, val capTop: Double)

    fun findName(p: LightBoxReader.PixelSource, window: Window): NameSpot? {
        val s = window.scale
        val capTop = window.y(NAME_DOWN)
        val x0 = window.x(NAME_LEFT - 6).toInt().coerceAtLeast(0)
        val x1 = window.x(NAME_RIGHT).toInt().coerceAtMost(p.width)
        val y0 = (capTop - s).toInt().coerceAtLeast(0)
        val y1 = (capTop + 16 * s).toInt().coerceAtMost(p.height)
        if (x1 - x0 < 10 || y1 - y0 < 4) return null
        var start = -1
        var end = -1
        var gap = 0
        for (x in x0 until x1) {
            var inked = false
            for (y in y0 until y1) if (ink(p.rgb(x, y)) > 0.5) { inked = true; break }
            if (inked) { if (start < 0) start = x; end = x; gap = 0 }
            else if (start >= 0 && ++gap > WORD_GAP * s) break
        }
        if (start < 0) return null
        if (abs((start - window.middle) / s - NAME_LEFT) > NAME_SLACK) return null
        return NameSpot(start, end + 1, capTop)
    }

    // A quick fingerprint of what's written where the name is, so a name that hasn't changed isn't read again
    fun nameFingerprint(p: LightBoxReader.PixelSource, spot: NameSpot, scale: Double): Long {
        var h = 1125899906842597L
        val y0 = (spot.capTop - scale).toInt().coerceAtLeast(0)
        val y1 = (spot.capTop + 16 * scale).toInt().coerceAtMost(p.height)
        for (x in spot.left until spot.right) {
            var n = 0
            for (y in y0 until y1) if (ink(p.rgb(x, y)) > 0.5) n++
            h = 31 * h + n
        }
        return h
    }

    fun readName(p: LightBoxReader.PixelSource, window: Window, spot: NameSpot, catalog: Catalog): Match {
        val s = window.scale
        val columns = ((spot.right - spot.left) / s).roundToInt() + 2
        val seen = readInk(p, spot.left - 1.0, spot.capTop, s, columns) ?: return Match(null, -9.0)
        return match(seen, catalog)
    }

    // ---------------- Where the prices go ----------------

    // A rectangle on the screen, in screen pixels (right and bottom just outside it)
    class Area(val left: Double, val top: Double, val right: Double, val bottom: Double)

    // Where the prices and their small graph go. `graph` null: the graph shares `prices` (prices on the left, graph on
    // the right), or there's no room for it (`graphShown` false).
    class Layout(val prices: Area, val graph: Area?, val graphShown: Boolean)

    // Finds the empty part of the name box: under the item's description (one line, or two when it's long), or beside
    // a line of writing under it (a sell offer's "Convenience fee: 2%"). The graph goes in with the prices when they
    // have the whole width, else right of the Confirm button (the "Set up offer" screen only). Null: no room.
    fun layout(p: LightBoxReader.PixelSource, window: Window): Layout? {
        val s = window.scale
        val left = window.x(BOX_LEFT)
        val right = window.x(BOX_RIGHT)
        val bottom = window.y(BOX_BOTTOM)
        // the lowest row with writing on it under the description's first line, and the rightmost column of it
        var textBottom = -1
        var textRight = -1
        val y0 = window.y(FREE_FROM).toInt()
        val y1 = bottom.toInt().coerceAtMost(p.height)
        for (y in y0 until y1) {
            var n = 0
            var r = -1
            for (x in left.toInt() until right.toInt().coerceAtMost(p.width)) if (ink(p.rgb(x, y)) > 0.5) { n++; r = x }
            if (n >= 3) { textBottom = y; textRight = maxOf(textRight, r) }
        }
        val freeTop = if (textBottom < 0) window.y(FREE_FROM) else textBottom + 3 * s
        val confirmRight = if (window.screen == Screen.SET_UP)
            Area(window.x(CONFIRM_RIGHT_LEFT), window.y(CONFIRM_RIGHT_TOP), right, window.y(CONFIRM_RIGHT_BOTTOM))
        else null
        if ((bottom - freeTop) / s >= PANEL_MIN) {
            return Layout(Area(left, freeTop, right, bottom), null, true)
        }
        val besideLeft = textRight + 6 * s
        if (textRight >= 0 && (right - besideLeft) / s >= BESIDE_MIN) {
            return Layout(Area(besideLeft, window.y(FREE_FROM + 1), right, bottom), confirmRight, confirmRight != null)   // (clear of the description's tails: 61.6)
        }
        return confirmRight?.let { Layout(it, null, false) }
    }
}
