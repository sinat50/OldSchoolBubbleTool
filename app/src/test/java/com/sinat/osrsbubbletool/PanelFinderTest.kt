package com.sinat.osrsbubbletool

import com.sinat.osrsbubbletool.FakeGearScreen.Companion.rgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

// Finding the side panel on made-up screens: whatever is behind it, and at other phones' sizes. (A player's report,
// December 2026: in the Inferno's dark, the black scene was taken for part of the panel's outline, the box came out
// too big, and Import my gear read every item slightly out of place.)
class PanelFinderTest {

    private val sizes = listOf(1.2f, 1.4f, 1.75f, 2.1f, 2.5f, 2.8f, 3.5f)

    private fun check(what: String, fake: FakeGearScreen, scale: Float) {
        val screen = fake.screen()
        val found = PanelFinder.findPanel(screen)
        assertNotNull("$what: no panel found", found)
        val off = 1 + scale / 2   // (half a game pixel, and one for rounding)
        val want = fake.panel
        assertTrue("$what: found $found instead of $want", abs(found!!.left - want.left) <= off && abs(found.top - want.top) <= off &&
            abs(found.right - want.right) <= off && abs(found.bottom - want.bottom) <= off)
        assertTrue("$what: the equipment tab isn't read as open", PanelFinder.tabOpen(screen, found, 0, PanelFinder.EQUIPMENT_TAB))
        assertNull("$what: a rune pouch that isn't there", PanelFinder.runePouchWindow(screen))
    }

    @Test
    fun findsThePanelWhateverIsBehindIt() {
        val scenes = mapOf("grass" to rgb(93, 108, 40), "white" to rgb(240, 240, 240), "stone like the frame's" to rgb(90, 82, 66),
            "the Inferno's dark" to rgb(24, 20, 17), "black" to rgb(0, 0, 0))
        for ((name, colour) in scenes) for (scale in sizes) check("$name at $scale", FakeGearScreen(colour, scale), scale)
    }

    @Test
    fun findsThePanelAmongLavaCracks() {
        for (seed in 0 until 20) check("cracks $seed", FakeGearScreen(rgb(24, 20, 17), 2.1f, Random(seed)), 2.1f)
    }

    // Gear Loadouts keeps a picture of the panel, so it waits until nothing covers it (whole = true). Here the game's
    // menu hangs over a third of its left edge.
    @Test
    fun aPartlyCoveredPanelIsNotWhole() {
        val clear = FakeGearScreen(rgb(93, 108, 40), 2.1f)
        assertNotNull(PanelFinder.findPanel(clear.screen(), whole = true))
        clear.cover(-40, 60, 110, 90, rgb(93, 84, 71))
        val covered = clear.screen()
        assertNull("saved with a menu over it", PanelFinder.findPanel(covered, whole = true))
        assertNotNull("the others can still use it", PanelFinder.findPanel(covered))
    }

    @Test
    fun findsNothingWhereThereIsNoPanel() {
        for (colour in listOf(rgb(0, 0, 0), rgb(24, 20, 17), rgb(90, 82, 66))) {
            val plain = object : LightBoxReader.PixelSource {
                override val width = 1200
                override val height = 800
                override fun rgb(x: Int, y: Int) = if ((x / 90 + y / 70) % 5 == 0) FakeGearScreen.rgb(185, 60, 42) else colour
            }
            assertNull(PanelFinder.findPanel(plain))
        }
        assertEquals(null, PanelFinder.runePouchWindow(object : LightBoxReader.PixelSource {
            override val width = 1200
            override val height = 800
            override fun rgb(x: Int, y: Int) = FakeGearScreen.rgb(24, 20, 17)
        }))
    }
}
