package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

// The "… Is Running" tag at the top of the screen (RunningTag): the screen readers must never take it for the game,
// and it must sit where the preview put it.
class RunningTagTest {

    // What the screen shows for a pixel of the tag's window: `colour` drawn `cover` solid in the window (0 to 1),
    // and the window shown at 80% (guideWindowParams) over `under`, the game
    private fun seen(colour: Int, cover: Double, under: Int): Int {
        val solid = 0.8 * cover
        fun mix(shift: Int) = ((colour shr shift and 0xFF) * solid + (under shr shift and 0xFF) * (1 - solid) + 0.5).toInt()
        return (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    // The writing's edges: green partly covering the box, drawn together in the window, then shown at 80%
    private fun seenEdge(t: Double, under: Int): Int {
        val box = RunningTag.BOX_ALPHA / 255.0
        val cover = t + (1 - t) * box
        fun mix(shift: Int): Int {
            val inWindow = ((RunningTag.GREEN shr shift and 0xFF) * t + (RunningTag.BOX shr shift and 0xFF) * box * (1 - t))
            return (0.8 * inWindow + (under shr shift and 0xFF) * (1 - 0.8 * cover) + 0.5).toInt()
        }
        return (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    // Over every colour the game could have behind it (each of red, green and blue in steps of 5), the box, the green
    // and the edges between them are never a colour Mastering Mixology's bar finder follows, nor its pure green
    @Test
    fun theTagIsNeverAProgressBarOrTheStationsGreen() {
        for (r in 0..255 step 5) for (g in 0..255 step 5) for (b in 0..255 step 5) {
            val under = (r shl 16) or (g shl 8) or b
            val box = seen(RunningTag.BOX, RunningTag.BOX_ALPHA / 255.0, under)
            assertFalse("box over %06X: %06X".format(under, box), MixologyStations.barColoured(box))
            assertFalse("box over %06X: %06X".format(under, box), MixologyStations.pureGreen(box))
            for (step in 0..10) {
                val edge = seenEdge(step / 10.0, under)
                assertFalse("edge $step over %06X: %06X".format(under, edge), MixologyStations.barColoured(edge))
                assertFalse("edge $step over %06X: %06X".format(under, edge), MixologyStations.pureGreen(edge))
            }
        }
    }

    // On the owner's phone, sideways (2340 x 1080), the tag's middle is where the preview had it: halfway between the
    // end of the chat's Trade tab (x 1191) and the start of the XP tracker (x 1547), level with the tabs' middle (y 64)
    @Test
    fun sidewaysItSitsBetweenTheChatTabsAndTheXpTracker() {
        val (x, y, k) = RunningTag.spot(2340, 1080)
        assertEquals((1191 + 1547) / 2f, x, 2f)
        assertEquals(64f, y, 1f)
        assertEquals(1f, k, 0.001f)
    }

    // Upright, it's in the middle at the top
    @Test
    fun uprightItSitsInTheMiddle() {
        val (x, _, _) = RunningTag.spot(1080, 2340)
        assertEquals(540f, x, 0.5f)
    }
}
