package com.sinat.osrsbubbletool

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.random.Random

// A made-up game screen with the equipment tab open, drawn the way the game looks on the owner's phone (the colours are
// measured from their screenshots; no game pictures): the side panel's black outline and stone frame, the 14 tab
// buttons, and the 11 slots. First in game pixels, then scaled up smoothly as the phone does.
// scene: the colour behind everything. cracks: draw lines of lava across it, as in the Inferno.
// showing: what's on the right of the screen (seen on the owner's screenshots): the equipment tab open; the panel closed,
// where the tab buttons stay and none is red; or a bank open, where the panel shows but no button is red either.
class FakeGearScreen(scene: Int, private val scale: Float, cracks: Random? = null, showing: Showing = Showing.EQUIPMENT) {

    enum class Showing { EQUIPMENT, CLOSED, BANK }

    companion object {
        const val WIDE = 480; const val HIGH = 400                  // the made-up screen, in game pixels
        const val LEFT = 170; const val TOP = 90                    // the inside of the panel's outline
        const val PANEL_W = 203; const val PANEL_H = 274
        // each slot's 36 x 32 canvas, from the panel's top-left
        val SLOTS = mapOf("head" to (85 to 12), "cape" to (44 to 51), "neck" to (85 to 51), "ammo" to (126 to 51),
            "weapon" to (29 to 90), "body" to (85 to 90), "shield" to (141 to 90), "legs" to (85 to 130),
            "hands" to (29 to 170), "feet" to (85 to 170), "ring" to (141 to 170))
        // where the game really draws each canvas (measured on the owner's screenshots, December 2026)
        private val EXACT = mapOf("head" to (85.4f to 12.3f), "cape" to (44.3f to 51.3f), "neck" to (85.4f to 51.35f),
            "ammo" to (126.4f to 51.35f), "weapon" to (29.25f to 90.4f), "body" to (85.35f to 90.3f), "shield" to (141.4f to 90.3f),
            "legs" to (85.3f to 130.35f), "hands" to (29.25f to 170.45f), "feet" to (85.35f to 170.5f), "ring" to (141.4f to 170.5f))
        // a bare slot's stone, in patches of 4 x 4 game pixels (measured on the owner's screenshots)
        private val STONE = """
            514c42 4b4a46 4e4d49 504f4a 53534e 504f4b 50504c 565248 4e4a3f
            4d4c48 50504b 4d4d49 51514d 555550 50504c 50504b 4e4e49 514d41
            4f4e49 50504b 545450 52524e 50504c 51514d 50504b 50504b 514c41
            50504b 51524d 4f4f4b 51514d 50504b 4f4f4b 4e4e4a 4f4e4a 4a4535
            555550 4f4f4b 4f4e4a 4d4d49 50514c 4f4f4b 4d4d49 4f4e4a 4c4735
            52524d 545450 53534f 4f4f4a 4e4e4a 4d4d48 50504c 50504b 514c41
            54544f 52524e 52524d 52524d 51514d 4e4e4a 51514d 4e4e4a 514d41
            575248 53534e 52514d 54534e 4e4d49 504f4b 53524d 544f46 4d4a3f
            """.trim().split(Regex("\\s+")).map { it.toInt(16) }
        private const val CANVAS_W = 38; private const val CANVAS_H = 34
        private val FRAME = intArrayOf(0x6E6554, 0x645C4A, 0x534C3A, 0x504937, 0x564F3E)   // from the outline inwards

        // Our own digits, 5 x 8 game pixels like the game's small ones (a row a number, its bits the pixels)
        private val DIGITS = listOf("0E1111111111110E", "040C14040404041F", "0E1101020408101F", "1F02040E0101110E", "02060A121F020202",
            "1F10101E0101110E", "0608101E1111110E", "1F01020204040808", "0E11110E1111110E", "0E1111110F01020C")

        fun rgb(r: Int, g: Int, b: Int) = (r shl 16) or (g shl 8) or b
    }

    private val game = IntArray(WIDE * HIGH) { scene }

    private fun fill(x0: Int, y0: Int, w: Int, h: Int, c: Int) {
        for (y in maxOf(0, y0) until minOf(HIGH, y0 + h)) for (x in maxOf(0, x0) until minOf(WIDE, x0 + w)) game[y * WIDE + x] = c
    }

    init {
        if (cracks != null) repeat(14) {
            var x = cracks.nextInt(WIDE).toFloat(); var y = cracks.nextInt(HIGH).toFloat()
            val dx = cracks.nextFloat() * 2 - 1; val dy = cracks.nextFloat() - 0.5f; val thick = cracks.nextInt(1, 5)
            repeat(cracks.nextInt(60, 260)) { fill(x.toInt(), y.toInt(), thick, thick, rgb(185, 60, 42)); x += dx; y += dy }
        }
        if (showing != Showing.CLOSED) {
            fill(LEFT - 1, TOP - 1, PANEL_W + 2, PANEL_H + 2, 0)
            for ((i, c) in FRAME.withIndex()) fill(LEFT + i, TOP + i, PANEL_W - 2 * i, PANEL_H - 2 * i, c)
            fill(LEFT + FRAME.size, TOP + FRAME.size, PANEL_W - 2 * FRAME.size, PANEL_H - 2 * FRAME.size, rgb(49, 44, 36))
        }
        fill(LEFT + PANEL_W, TOP - 1, 4, PANEL_H + 2, rgb(8, 8, 7))     // (dark between the panel and its tabs, as in the game)
        for (column in 0 until 2) for (row in 0 until 7) {
            val x = LEFT + PANEL_W + 2 + column * 40; val y = TOP + row * PANEL_H / 7
            fill(x, y, 40, PANEL_H / 7, rgb(20, 18, 15))
            fill(x + 1, y + 1, 38, PANEL_H / 7 - 2, if (showing == Showing.EQUIPMENT && column == 0 && row == 1) rgb(119, 51, 40) else rgb(87, 77, 63))
        }
        if (showing == Showing.EQUIPMENT) for ((x, y) in SLOTS.values) {
            fill(LEFT + x - 2, TOP + y - 2, 40, 37, rgb(98, 88, 73))
            fill(LEFT + x - 1, TOP + y - 1, 38, 35, rgb(80, 79, 75))
        }
    }

    // What's in the worn slots: each its own canvas with a game pixel of stone round it, as it doesn't fall on the
    // panel's whole game pixels (see EXACT)
    private val worn = LinkedHashMap<String, IntArray>()

    // Puts an item in a slot: its icon (36 x 32, alpha in the top byte) at a brightness setting (as GearSummaryReader.shading)
    fun wear(slot: String, icon: IntArray, brightness: Float) {
        val canvas = IntArray(CANVAS_W * CANVAS_H) { STONE[((it / CANVAS_W - 1).coerceIn(0, 31) / 4) * 9 + (it % CANVAS_W - 1).coerceIn(0, 35) / 4] }
        for (y in 0 until 32) for (x in 0 until 36) {
            val c = icon[y * 36 + x]
            if ((c ushr 24) <= 128) continue
            val rgb = c and 0xFFFFFF
            fun shade(v: Int) = (255 * (v / 255.0).pow(brightness.toDouble())).toInt()
            canvas[(y + 1) * CANVAS_W + x + 1] = if (rgb == 0x302020) rgb(48, 47, 47)   // (the shadow)
                else rgb(shade((rgb shr 16) and 0xFF), shade((rgb shr 8) and 0xFF), shade(rgb and 0xFF))
        }
        worn[slot] = canvas
    }

    // Writes an amount over a worn slot's top left corner, in yellow with its black shadow
    fun amount(slot: String, amount: Int) {
        val canvas = worn.getValue(slot)
        for ((off, colour) in listOf(1 to 0, 0 to rgb(255, 255, 0))) for ((n, digit) in amount.toString().withIndex())
            for (y in 0 until 8) for (x in 0 until 5) {
                val row = DIGITS[digit - '0'].substring(y * 2, y * 2 + 2).toInt(16)
                if (row shr (4 - x) and 1 == 1) canvas[(y + 1 + off) * CANVAS_W + 1 + n * 6 + x + off] = colour
            }
    }

    // Draws something over the screen, like the game's menu (in game pixels from the panel's top-left)
    fun cover(x: Int, y: Int, w: Int, h: Int, colour: Int) = fill(LEFT + x, TOP + y, w, h, colour)

    // The panel as the finder should give it (the inside of its outline), on the finished screen
    val panel get() = PanelFinder.Box((LEFT * scale).toInt(), (TOP * scale).toInt(), ((LEFT + PANEL_W) * scale).toInt(), ((TOP + PANEL_H) * scale).toInt())

    // The finished screen, scaled up
    fun screen(): LightBoxReader.PixelSource {
        val w = (WIDE * scale).toInt(); val h = (HIGH * scale).toInt()
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val gy = (y + 0.5f) / scale - 0.5f; val y0 = floor(gy).toInt(); val fy = gy - y0
            val a = y0.coerceIn(0, HIGH - 1) * WIDE; val b = (y0 + 1).coerceIn(0, HIGH - 1) * WIDE
            for (x in 0 until w) {
                val gx = (x + 0.5f) / scale - 0.5f; val x0 = floor(gx).toInt(); val fx = gx - x0
                val l = x0.coerceIn(0, WIDE - 1); val r = (x0 + 1).coerceIn(0, WIDE - 1)
                fun mix(shift: Int): Int {
                    fun v(i: Int) = (game[i] shr shift) and 0xFF
                    return ((1 - fy) * ((1 - fx) * v(a + l) + fx * v(a + r)) + fy * ((1 - fx) * v(b + l) + fx * v(b + r)) + 0.5f).toInt()
                }
                out[y * w + x] = rgb(mix(16), mix(8), mix(0))
            }
        }
        for ((slot, canvas) in worn) {
            val (cx, cy) = EXACT.getValue(slot)
            val left = (LEFT + cx - 1) * scale; val top = (TOP + cy - 1) * scale
            for (y in ceil(top + scale / 2).toInt()..(top + (CANVAS_H - 0.5f) * scale).toInt()) {
                val gy = (y + 0.5f - top) / scale - 0.5f; val y0 = floor(gy).toInt().coerceIn(0, CANVAS_H - 2); val fy = (gy - y0).coerceIn(0f, 1f)
                for (x in ceil(left + scale / 2).toInt()..(left + (CANVAS_W - 0.5f) * scale).toInt()) {
                    val gx = (x + 0.5f - left) / scale - 0.5f; val x0 = floor(gx).toInt().coerceIn(0, CANVAS_W - 2); val fx = (gx - x0).coerceIn(0f, 1f)
                    fun mix(shift: Int): Int {
                        fun v(dx: Int, dy: Int) = (canvas[(y0 + dy) * CANVAS_W + x0 + dx] shr shift) and 0xFF
                        return ((1 - fy) * ((1 - fx) * v(0, 0) + fx * v(1, 0)) + fy * ((1 - fx) * v(0, 1) + fx * v(1, 1)) + 0.5f).toInt()
                    }
                    out[y * w + x] = rgb(mix(16), mix(8), mix(0))
                }
            }
        }
        return object : LightBoxReader.PixelSource {
            override val width = w
            override val height = h
            override fun rgb(x: Int, y: Int) = out[y * w + x]
        }
    }
}
