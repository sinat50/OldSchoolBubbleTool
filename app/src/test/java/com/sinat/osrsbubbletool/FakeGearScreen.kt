package com.sinat.osrsbubbletool

import kotlin.math.floor
import kotlin.math.pow
import kotlin.random.Random

// A made-up game screen with the equipment tab open, drawn the way the game looks on the owner's phone (the colours are
// measured from their screenshots; no game pictures): the side panel's black outline and stone frame, the 14 tab
// buttons, and the 11 slots. First in game pixels, then scaled up smoothly as the phone does.
// scene: the colour behind everything. cracks: draw lines of lava across it, as in the Inferno.
class FakeGearScreen(scene: Int, private val scale: Float, cracks: Random? = null) {

    companion object {
        const val WIDE = 480; const val HIGH = 400                  // the made-up screen, in game pixels
        const val LEFT = 170; const val TOP = 90                    // the inside of the panel's outline
        const val PANEL_W = 203; const val PANEL_H = 274
        // each slot's 36 x 32 canvas, from the panel's top-left
        val SLOTS = mapOf("head" to (85 to 12), "cape" to (44 to 51), "neck" to (85 to 51), "ammo" to (126 to 51),
            "weapon" to (29 to 90), "body" to (85 to 90), "shield" to (141 to 90), "legs" to (85 to 130),
            "hands" to (29 to 170), "feet" to (85 to 170), "ring" to (141 to 170))
        private val FRAME = intArrayOf(0x6E6554, 0x645C4A, 0x534C3A, 0x504937, 0x564F3E)   // from the outline inwards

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
        fill(LEFT - 1, TOP - 1, PANEL_W + 2, PANEL_H + 2, 0)
        for ((i, c) in FRAME.withIndex()) fill(LEFT + i, TOP + i, PANEL_W - 2 * i, PANEL_H - 2 * i, c)
        fill(LEFT + FRAME.size, TOP + FRAME.size, PANEL_W - 2 * FRAME.size, PANEL_H - 2 * FRAME.size, rgb(49, 44, 36))
        fill(LEFT + PANEL_W, TOP - 1, 4, PANEL_H + 2, rgb(8, 8, 7))     // (dark between the panel and its tabs, as in the game)
        for (column in 0 until 2) for (row in 0 until 7) {
            val x = LEFT + PANEL_W + 2 + column * 40; val y = TOP + row * PANEL_H / 7
            fill(x, y, 40, PANEL_H / 7, rgb(20, 18, 15))
            fill(x + 1, y + 1, 38, PANEL_H / 7 - 2, if (column == 0 && row == 1) rgb(119, 51, 40) else rgb(87, 77, 63))
        }
        for ((x, y) in SLOTS.values) {
            fill(LEFT + x - 2, TOP + y - 2, 40, 37, rgb(98, 88, 73))
            fill(LEFT + x - 1, TOP + y - 1, 38, 35, rgb(80, 79, 75))
        }
    }

    // Puts an item in a slot: its icon (36 x 32, alpha in the top byte) at a brightness setting (as GearSummaryReader.shading)
    fun wear(slot: String, icon: IntArray, brightness: Float) {
        val (sx, sy) = SLOTS.getValue(slot)
        for (y in 0 until 32) for (x in 0 until 36) {
            val c = icon[y * 36 + x]
            if ((c ushr 24) <= 128) continue
            val rgb = c and 0xFFFFFF
            fun shade(v: Int) = (255 * (v / 255.0).pow(brightness.toDouble())).toInt()
            game[(TOP + sy + y) * WIDE + LEFT + sx + x] = if (rgb == 0x302020) rgb(48, 47, 47)   // (the shadow)
                else rgb(shade((rgb shr 16) and 0xFF), shade((rgb shr 8) and 0xFF), shade(rgb and 0xFF))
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
        return object : LightBoxReader.PixelSource {
            override val width = w
            override val height = h
            override fun rgb(x: Int, y: Int) = out[y * w + x]
        }
    }
}
