package com.sinat.osrsbubbletool

import com.sinat.osrsbubbletool.LightBoxReader.PixelSource
import com.sinat.osrsbubbletool.PanelFinder.Box
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

// The DPS Calculator's Import my gear: what's worn, read from the equipment tab with each wearable item's icon in
// brief (assets/dps/gear_summaries.bin, made by tools/dps/build_gear_summaries.py): 9 x 8 squares of 4 x 4 game pixels,
// each with the item's average colour there and how much of the square is item, black outline and shadow. No item
// pictures are kept. Each slot on screen is shrunk to the same squares at the item's exact place, and compared with
// every item for that slot: what a square should look like is worked out from the item's colour at the game's
// brightness setting, its outline and shadow (which that setting doesn't change) and the slot's stone behind it.
// (How well each part of this works, measured on every item: .scratch/gear-fingerprints/research.md.)
// No Android parts, so it's tested on a computer with the owner's screenshots (GearImportTest).
object GearSummaryReader {

    // The game draws every item on a 36 x 32 canvas, at a fixed place in its equipment slot. Places measured on the
    // owner's screenshots, in game pixels from the side panel's top-left (the panel is about 202.7 game pixels wide).
    private const val CANVAS_PANEL_WIDTH = 202.7f
    private const val CANVAS_W = 36
    private const val CANVAS_H = 32
    private const val NUDGE = 1                 // the canvas is looked for up to this far from where it should be
    private const val GRID_W = CANVAS_W + 2 * NUDGE
    private const val GRID_H = CANVAS_H + 2 * NUDGE
    private const val TEXT_ROWS = 12            // an amount is written in the top rows of a slot
    private const val ONE_COLUMNS = 8           // where a "1" is written: the only amount in a slot other than these:
    private val AMOUNT_SLOTS = setOf("ammo", "weapon")   // (thrown weapons have an amount too)

    private val EQUIPMENT_PLACES = mapOf(
        "head" to (85.4f to 12.3f), "cape" to (44.3f to 51.3f), "neck" to (85.4f to 51.35f), "ammo" to (126.4f to 51.35f),
        "weapon" to (29.25f to 90.4f), "body" to (85.35f to 90.3f), "shield" to (141.4f to 90.3f), "legs" to (85.3f to 130.35f),
        "hands" to (29.25f to 170.45f), "feet" to (85.35f to 170.5f), "ring" to (141.4f to 170.5f))

    // What's worn: each slot's guesses (item ID to fit, best first; none for an empty slot)
    class Equipment(val slots: Map<String, List<Pair<Int, Float>>>)

    // A space at the canvas's place, shrunk to game pixels (the middle half of each, as the edges are blurred), with a
    // pixel round it to look a little either side; and where an amount's text is (left out when comparing).
    // Two of them for each space, half a game pixel apart each way, as the canvas may not fall on whole game pixels.
    // dark: each game pixel's darkest screen pixel (r + g + b), so a thin outline split between two still shows
    private class CanvasGrid(val rgb: IntArray, val text: BooleanArray, val dark: IntArray)

    // The same for a canvas whose top-left is (gx, gy) game pixels from the side panel's top-left
    // textColumns: how far across an amount can be written
    private fun canvasGridsAt(p: PixelSource, panel: Box, gx: Float, gy: Float, textColumns: Int): List<CanvasGrid>? {
        val s = panel.width / CANVAS_PANEL_WIDTH
        val grids = ArrayList<CanvasGrid>()
        for (phase in floatArrayOf(0f, 0.5f)) {
            val x0 = panel.left + (gx - NUDGE + phase) * s
            val y0 = panel.top + (gy - NUDGE + phase) * s
            val rgb = IntArray(GRID_W * GRID_H)
            val yellow = BooleanArray(GRID_W * GRID_H)
            val darkest = IntArray(GRID_W * GRID_H)
            for (j in 0 until GRID_H) for (i in 0 until GRID_W) {
                val xa = (x0 + i * s).roundToInt(); val xb = maxOf(xa + 1, (x0 + (i + 1) * s).roundToInt())
                val ya = (y0 + j * s).roundToInt(); val yb = maxOf(ya + 1, (y0 + (j + 1) * s).roundToInt())
                if (xa < 0 || ya < 0 || xb > p.width || yb > p.height) return null
                val qx = (xb - xa) / 4; val qy = (yb - ya) / 4
                var r = 0; var g = 0; var b = 0; var count = 0; var text = false; var least = Int.MAX_VALUE
                for (y in ya until yb) for (x in xa until xb) {
                    val c = p.rgb(x, y)
                    val cr = (c shr 16) and 0xFF; val cg = (c shr 8) and 0xFF; val cb = c and 0xFF
                    if (cr + cg + cb < least) least = cr + cg + cb
                    if (minOf(cr, cg) - cb > 150 || (minOf(cr, cg, cb) > 200 && maxOf(cr, cg, cb) - minOf(cr, cg, cb) < 40) ||
                        (cg > 160 && cr * 100 <= cg * 45 && cb * 100 >= cg * 30 && cb * 100 <= cg * 75)) text = true
                    if (x >= xa + qx && x < xb - qx && y >= ya + qy && y < yb - qy) { r += cr; g += cg; b += cb; count++ }
                }
                if (count == 0) { val c = p.rgb(xa, ya); r = (c shr 16) and 0xFF; g = (c shr 8) and 0xFF; b = c and 0xFF; count = 1 }
                val a = j * GRID_W + i
                rgb[a] = ((r / count) shl 16) or ((g / count) shl 8) or (b / count)
                darkest[a] = least
                yellow[a] = text && j < TEXT_ROWS + NUDGE && i < textColumns + NUDGE
            }
            // the text, and its black shadow one game pixel below and to the right
            val text = BooleanArray(GRID_W * GRID_H) { a ->
                val i = a % GRID_W; val j = a / GRID_W
                yellow[a] || (j > 0 && yellow[a - GRID_W]) || (i > 0 && yellow[a - 1]) || (j > 0 && i > 0 && yellow[a - GRID_W - 1])
            }
            grids.add(CanvasGrid(rgb, text, darkest))
        }
        return grids
    }

    // How the game draws a colour value at a brightness setting: 0.75 at its brightest, about 1.2 in the middle, 1.65 at
    // its darkest (measured on the owner's screenshots, December 2026)
    internal fun shading(brightness: Float) = FloatArray(256) { v -> 255f * (v / 255f).pow(brightness) }

    // ---------------- The gear summaries ----------------

    class GearSummaries(bytes: ByteArray) {
        val count: Int
        val ids: IntArray
        val slots: IntArray          // index into the slot list the file was made with (CalculatorItems.SLOT_ORDER)
        val lava: BooleanArray       // a lava cape: see LAVA_FOLLOWS
        val colours: ByteArray       // for each icon's squares: red, green, blue
        val shares: ByteArray        // for each icon's squares: how many of its 16 pixels are item, outline and shadow

        init {
            val b = ByteBuffer.wrap(bytes)
            require(b.remaining() >= 8 && b.get() == 'G'.code.toByte() && b.get() == 'S'.code.toByte() &&
                b.get() == 'M'.code.toByte() && b.get() == '2'.code.toByte()) { "not a gear summaries file" }
            count = b.int
            ids = IntArray(count); slots = IntArray(count); lava = BooleanArray(count)
            colours = ByteArray(count * SQUARES * 3); shares = ByteArray(count * SQUARES * 3)
            for (i in 0 until count) {
                ids[i] = b.int
                slots[i] = b.get().toInt() and 0xFF
                lava[i] = b.get().toInt() == 1
                for (sq in 0 until SQUARES) {
                    val k = (i * SQUARES + sq) * 3
                    b.get(colours, k, 3)
                    val counts = b.short.toInt() and 0xFFFF
                    shares[k] = (counts shr 10).toByte(); shares[k + 1] = ((counts shr 5) and 31).toByte(); shares[k + 2] = (counts and 31).toByte()
                }
            }
        }
    }

    private const val SQUARES_X = 9
    private const val SQUARES_Y = 8
    private const val SQUARE = 4                 // game pixels a side
    private const val SQUARES = SQUARES_X * SQUARES_Y
    private const val SUMMARY_SHORTLIST = 12     // per slot, used to find the brightness setting
    private const val SUMMARY_GUESSES = 5        // kept per slot
    private const val OUTLINE_BLACK = 40         // r + g + b below this on screen: an item's black outline
    private const val MIN_OUTLINE = 5            // game pixels of it in a slot with an item in it
    private const val SHADOW = 47.5f             // an item's shadow on screen, at any brightness setting
    private const val LAVA_FOLLOWS = 0.5f        // how much of the brightness setting's change shows in a lava cape

    // The bare stone of an equipment slot, as the same squares (red, green, blue): the brightness setting doesn't change
    // it, and it's the same in every slot. (The colour round a slot's edge can't be used for it: that's its gold rim.)
    private val STONE = """
        514c42 4b4a46 4e4d49 504f4a 53534e 504f4b 50504c 565248 4e4a3f
        4d4c48 50504b 4d4d49 51514d 555550 50504c 50504b 4e4e49 514d41
        4f4e49 50504b 545450 52524e 50504c 51514d 50504b 50504b 514c41
        50504b 51524d 4f4f4b 51514d 50504b 4f4f4b 4e4e4a 4f4e4a 4a4535
        555550 4f4f4b 4f4e4a 4d4d49 50514c 4f4f4b 4d4d49 4f4e4a 4c4735
        52524d 545450 53534f 4f4f4a 4e4e4a 4d4d48 50504c 50504b 514c41
        54544f 52524e 52524d 52524d 51514d 4e4e4a 51514d 4e4e4a 514d41
        575248 53534e 52514d 54534e 4e4d49 504f4b 53524d 544f46 4d4a3f
        """.trim().split(Regex("\\s+")).flatMap { c -> listOf(0, 2, 4).map { c.substring(it, it + 2).toInt(16).toFloat() } }.toFloatArray()

    // One way of laying the squares on a slot (a half-pixel grid and a nudge): each square's colour on screen (red, green,
    // blue), and how much it counts: 1, or less with some of it behind an amount's digits, as what still shows of it can
    // be lighter or darker than the whole square (0 with most of it hidden)
    private class Squares(val colour: FloatArray, val weight: FloatArray) {
        val all = weight.sum()      // what they count for together
    }

    // By how many of a square's 16 pixels show: a quarter hidden counts for a quarter, half hidden hardly at all. (Tried on
    // every ammo item, December 2026: leaving those squares out was better with short amounts and far worse with long ones.)
    private val WEIGHTS = FloatArray(SQUARE * SQUARE + 1) { showing ->
        if (showing * 2 < SQUARE * SQUARE) 0f else (showing / (SQUARE * SQUARE).toFloat()).pow(5)
    }

    private fun squaresOf(grid: CanvasGrid, dx: Int, dy: Int): Squares {
        val colour = FloatArray(SQUARES * 3); val weight = FloatArray(SQUARES)
        for (sq in 0 until SQUARES) {
            val x0 = dx + (sq % SQUARES_X) * SQUARE; val y0 = dy + (sq / SQUARES_X) * SQUARE
            var sr = 0; var sg = 0; var sb = 0; var n = 0
            for (y in y0 until y0 + SQUARE) for (x in x0 until x0 + SQUARE) {
                val a = y * GRID_W + x
                if (grid.text[a]) continue
                val c = grid.rgb[a]
                sr += (c shr 16) and 0xFF; sg += (c shr 8) and 0xFF; sb += c and 0xFF; n++
            }
            weight[sq] = WEIGHTS[n]
            if (weight[sq] == 0f) continue
            colour[sq * 3] = sr.toFloat() / n; colour[sq * 3 + 1] = sg.toFloat() / n; colour[sq * 3 + 2] = sb.toFloat() / n
        }
        return Squares(colour, weight)
    }

    // A brightness setting's shading, for ordinary items and for lava capes
    private class Shade(brightness: Float) {
        val item = shading(brightness)
        val lava = shading(1f + (brightness - 1f) * LAVA_FOLLOWS)
    }

    // How far an item's summary is from the slot: the average colour difference per square, for the best of the ways of
    // laying the squares. `limit`: only a fit better than this is wanted, so it stops as soon as there can't be one (and gives back `limit`
    // or more then): the difference only grows from row to row. Most items are dropped after a row or two.
    // scratch: room for SQUARES * 3 numbers.
    private fun summaryFit(ways: List<Squares>, g: GearSummaries, i: Int, shade: Shade, scratch: FloatArray, limit: Float = Float.MAX_VALUE): Float {
        val lut = if (g.lava[i]) shade.lava else shade.item
        var ready = 0       // the rows (of ROWS) whose look is worked out so far, in `scratch`
        var best = limit
        for (w in ways) {
            if (w.all <= 0f) continue
            // (a hair above it, so that a difference in rounding can't drop one that fits just as well)
            val most = best * 3f * w.all * 1.0001f
            var sum = 0f
            var row = 0
            while (row < SQUARES_Y && sum <= most) {
                if (row == ready) { look(g, i, lut, ROWS[row], scratch); ready++ }
                sum += rowDifference(w, ROWS[row], scratch)
                row++
            }
            if (sum > most) continue
            // (added up from the top, so the number doesn't depend on which rows came first)
            sum = 0f
            for (y in 0 until SQUARES_Y) sum = rowDifference(w, y, scratch, sum)
            if (sum / (3f * w.all) < best) best = sum / (3f * w.all)
        }
        return best
    }
    private val ROWS = intArrayOf(3, 4, 2, 5, 1, 6, 0, 7)      // the middle first: that's where items differ most

    // What one row of an item's squares should look like on screen
    private fun look(g: GearSummaries, i: Int, lut: FloatArray, row: Int, into: FloatArray) {
        for (sq in row * SQUARES_X until (row + 1) * SQUARES_X) {
            val k = (i * SQUARES + sq) * 3
            val item = g.shares[k] / 16f; val shadow = g.shares[k + 2] / 16f
            val bare = 1f - item - shadow - g.shares[k + 1] / 16f   // (the outline is black: it adds nothing)
            for (c in 0 until 3) into[sq * 3 + c] = item * lut[g.colours[k + c].toInt() and 0xFF] + shadow * SHADOW + bare * STONE[sq * 3 + c]
        }
    }

    // How different one row of squares is from the slot's, added to `from`
    private fun rowDifference(w: Squares, row: Int, looks: FloatArray, from: Float = 0f): Float {
        val colour = w.colour; val weight = w.weight
        var sum = from
        var k = row * SQUARES_X * 3
        for (sq in row * SQUARES_X until (row + 1) * SQUARES_X) {
            sum += weight[sq] * (abs(looks[k] - colour[k]) + abs(looks[k + 1] - colour[k + 1]) + abs(looks[k + 2] - colour[k + 2]))
            k += 3
        }
        return sum
    }

    // An empty equipment slot: no black outline in it, as every item has one (the owner's screenshots: empty slots
    // 0-1 pixels of it, worn items 37 or more; the thinnest bracelet on a small screen, about 9). No picture of an empty
    // slot is needed.
    private fun looksEmpty(grid: CanvasGrid) = grid.dark.indices.count { !grid.text[it] && grid.dark[it] < OUTLINE_BLACK } < MIN_OUTLINE

    // What's worn, read from the gear summaries: each slot's best guesses (icon's item ID to fit, best first), compared
    // at the brightness setting that fits best. slotOrder: the slot list the file was made with. Null if the panel
    // can't be looked at.
    // An empty slot has no guesses.
    fun readEquipmentBySummaries(p: PixelSource, panel: Box, g: GearSummaries, slotOrder: List<String>): Equipment? {
        val ways = LinkedHashMap<String, List<Squares>>()
        for ((slot, at) in EQUIPMENT_PLACES) {
            val grids = canvasGridsAt(p, panel, at.first, at.second, if (slot in AMOUNT_SLOTS) CANVAS_W else ONE_COLUMNS) ?: return null
            if (looksEmpty(grids[0])) continue
            ways[slot] = grids.flatMap { grid -> (0..2 * NUDGE).flatMap { dy -> (0..2 * NUDGE).map { dx -> squaresOf(grid, dx, dy) } } }
        }
        val scratch = FloatArray(SQUARES * 3)
        // the `most` that fit best, best first (of two that fit the same, the first in the file)
        fun rank(slot: String, shade: Shade, among: List<Int>, most: Int): List<Pair<Int, Float>> {
            val best = ArrayList<Pair<Int, Float>>(most + 1)
            for (i in among) {
                val limit = if (best.size < most) Float.MAX_VALUE else best.last().second
                val fit = summaryFit(ways.getValue(slot), g, i, shade, scratch, limit)
                if (best.size == most && fit >= limit) continue
                var at = best.size
                while (at > 0 && best[at - 1].second > fit) at--
                best.add(at, i to fit)
                if (best.size > most) best.removeAt(most)
            }
            return best
        }
        val bySlot = ways.keys.associateWith { slot -> (0 until g.count).filter { slotOrder.getOrNull(g.slots[it]) == slot } }

        // the brightness setting: the one the likeliest items fit best, over all slots
        // (the likeliest at a bright, middle and dark setting), first in steps of 0.1 and then in between
        val likely = LinkedHashMap<String, List<Int>>()
        val guides = floatArrayOf(0.8f, 1.2f, 1.6f).map { Shade(it) }
        for ((slot, all) in bySlot) likely[slot] = guides.flatMap { shade -> rank(slot, shade, all, SUMMARY_SHORTLIST).map { it.first } }.distinct()
        fun misfit(brightness: Float): Float {
            val shade = Shade(brightness)
            return likely.entries.sumOf { (slot, few) ->
                var best = Float.MAX_VALUE
                for (i in few) best = minOf(best, summaryFit(ways.getValue(slot), g, i, shade, scratch, best))
                best.toDouble()
            }.toFloat()
        }
        val step = (6..19).map { it / 10f }.minByOrNull { misfit(it) } ?: 1.2f
        val shade = Shade(listOf(step, step - 0.05f, step + 0.05f).minByOrNull { misfit(it) } ?: step)
        val slots = EQUIPMENT_PLACES.keys.associateWith { slot ->
            bySlot[slot]?.let { all -> rank(slot, shade, all, SUMMARY_GUESSES).map { (i, fit) -> g.ids[i] to fit } } ?: emptyList()
        }
        return Equipment(slots)
    }
}
