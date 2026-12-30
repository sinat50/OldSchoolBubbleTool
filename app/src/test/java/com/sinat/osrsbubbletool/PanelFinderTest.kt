package com.sinat.osrsbubbletool

import com.sinat.osrsbubbletool.FakeGearScreen.Companion.rgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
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
        checkPlace(what, fake, found, scale)
        assertTrue("$what: the equipment tab isn't read as open", PanelFinder.tabOpen(screen, found!!, 0, PanelFinder.EQUIPMENT_TAB))
        assertNull("$what: a rune pouch that isn't there", PanelFinder.runePouchWindow(screen))
    }

    // Found where it was drawn
    private fun checkPlace(what: String, fake: FakeGearScreen, found: PanelFinder.Box?, scale: Float) {
        assertNotNull("$what: no panel found", found)
        val off = 1 + scale / 2   // (half a game pixel, and one for rounding)
        val want = fake.panel
        assertTrue("$what: found $found instead of $want", abs(found!!.left - want.left) <= off && abs(found.top - want.top) <= off &&
            abs(found.right - want.right) <= off && abs(found.bottom - want.bottom) <= off)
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

    // Gear Loadouts keeps only the runes of an open rune pouch, not the inventory under them. On the owner's screenshots
    // (loadout_shots): the runes with their amounts, measured by eye on each, and what must be left out.
    @Test
    fun keepsJustThePouchsRunes() {
        val root = File(System.getenv("GEAR_SHOTS") ?: "C:/Users/Tanis/Documents/Androiddev", "loadout_shots")
        // the left of the first rune or amount, the top of the amounts, the right and bottom of the last rune
        val runes = mapOf("3_rune_pouch.png" to PanelFinder.Box(777, 452, 1155, 520),          // divine: 4 runes
            "13_rune_pouch_two.png" to PanelFinder.Box(784, 456, 1150, 525),                   // divine: 2, and 2 empty
            "15_rune_pouch_regular.png" to PanelFinder.Box(827, 456, 1116, 520))               // regular: 3
        assumeTrue(runes.keys.all { File(root, it).isFile })
        for ((name, want) in runes) {
            val image = ImageIO.read(File(root, name))
            val window = PanelFinder.runePouchWindow(object : LightBoxReader.PixelSource {
                override val width = image.width
                override val height = image.height
                override fun rgb(x: Int, y: Int) = image.getRGB(x, y) and 0xFFFFFF
            })!!
            val kept = PanelFinder.runePouchRunes(window)
            assertTrue("$name: a rune is cut off: $kept", kept.left <= want.left && kept.top <= want.top && kept.right >= want.right && kept.bottom >= want.bottom)
            assertTrue("$name: the word Pouch shows: $kept", kept.top >= 440)
            assertTrue("$name: the inventory shows: $kept", kept.bottom <= 540)
            assertTrue("$name: the pouch pictures show: $kept", kept.left >= 740 && kept.right <= 1195)
        }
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

    // ---- how much of the screen it looks at (a slower phone feels it) ----

    // A screen that counts how many of its pixels are looked at
    private class Counted(private val screen: LightBoxReader.PixelSource) : LightBoxReader.PixelSource {
        var looked = 0
        override val width = screen.width
        override val height = screen.height
        override fun rgb(x: Int, y: Int): Int { looked++; return screen.rgb(x, y) }
    }

    // A search goes over the whole screen, but only once, however dark it is
    @Test
    fun aSearchLooksAtEachPixelOnce() {
        for (colour in listOf(rgb(93, 108, 40), rgb(24, 20, 17), rgb(0, 0, 0))) for (showing in FakeGearScreen.Showing.entries) {
            val screen = Counted(FakeGearScreen(colour, 2.1f, showing = showing).screen())
            PanelFinder.findPanel(screen)
            val pixels = screen.width * screen.height
            assertTrue("$showing on ${Integer.toHexString(colour)}: ${screen.looked} looks at $pixels pixels", screen.looked < pixels * 1.2)
        }
    }

    // A tool that found the panel before says where it was: if it's still there, a glance at its edges and tab buttons
    // is enough. (With a bank open too, when no tab button is red.)
    @Test
    fun aPanelStillInItsPlaceNeedsOnlyAGlance() {
        for (showing in listOf(FakeGearScreen.Showing.EQUIPMENT, FakeGearScreen.Showing.BANK)) for (scale in sizes) {
            val fake = FakeGearScreen(rgb(24, 20, 17), scale, showing = showing)
            val where = PanelFinder.findPanel(fake.screen())
            val screen = Counted(fake.screen())
            assertNotNull("$showing at $scale: no panel found", where)
            assertEquals("$showing at $scale", where, PanelFinder.findPanel(screen, whole = true, known = where))
            assertTrue("$showing at $scale: ${screen.looked} pixels looked at", screen.looked < screen.width * screen.height / 100)
        }
    }

    // The panel closed: its 14 tab buttons stay where they are and none is red, so there's nothing to look for
    @Test
    fun aClosedPanelNeedsOnlyAGlance() {
        for (scale in sizes) {
            val where = PanelFinder.findPanel(FakeGearScreen(rgb(24, 20, 17), scale).screen())
            val screen = Counted(FakeGearScreen(rgb(24, 20, 17), scale, showing = FakeGearScreen.Showing.CLOSED).screen())
            assertNull("at $scale: a closed panel found", PanelFinder.findPanel(screen, known = where))
            assertTrue("at $scale: ${screen.looked} pixels looked at", screen.looked < screen.width * screen.height / 100)
        }
    }

    // With a bank open no tab button is red either, but the panel shows. It mustn't be taken for closed, even with the
    // game's menu over its edge.
    @Test
    fun aPanelBesideABankIsNotTakenForClosed() {
        val fake = FakeGearScreen(rgb(93, 108, 40), 2.1f, showing = FakeGearScreen.Showing.BANK)
        val where = PanelFinder.findPanel(fake.screen())
        assertNotNull(where)
        fake.cover(-40, 60, 110, 90, rgb(93, 84, 71))
        assertEquals(where, PanelFinder.findPanel(fake.screen(), known = where))
    }

    // It's looked for afresh when it isn't where it was: the game's interface made bigger, or the phone turned (where it
    // was can then be off the screen)
    @Test
    fun aPanelThatMovedIsFoundAgain() {
        for (before in listOf(1.2f, 2.1f, 3.5f)) for (after in listOf(1.2f, 1.4f, 2.5f)) {
            if (before == after) continue
            val old = PanelFinder.findPanel(FakeGearScreen(rgb(24, 20, 17), before).screen())
            assertNotNull("not found at $before", old)
            val fake = FakeGearScreen(rgb(24, 20, 17), after)
            checkPlace("from $before to $after", fake, PanelFinder.findPanel(fake.screen(), known = old), after)
        }
    }

    // The same on the owner's own screen: the inventory open, then closed (ge_shots), and a bank open (loadout_shots)
    @Test
    fun aGlanceIsRightOnTheOwnersScreens() {
        val root = File(System.getenv("GEAR_SHOTS") ?: "C:/Users/Tanis/Documents/Androiddev")
        val files = listOf("ge_shots/01_buy_inventory_open.png", "ge_shots/02_buy_inventory_closed.png", "loadout_shots/21_bank_k_m.png").map { File(root, it) }
        assumeTrue(files.all { it.isFile })
        val (open, closed, bank) = files.map { file ->
            val image = ImageIO.read(file)
            Counted(object : LightBoxReader.PixelSource {
                override val width = image.width
                override val height = image.height
                override fun rgb(x: Int, y: Int) = image.getRGB(x, y) and 0xFFFFFF
            })
        }
        val where = PanelFinder.findPanel(open)
        assertNotNull(where)
        assertNull("the closed inventory", PanelFinder.findPanel(closed, known = where))
        assertTrue("${closed.looked} pixels looked at", closed.looked < 20_000)
        // (another day, with the game's interface a little smaller)
        val beside = PanelFinder.findPanel(bank)
        assertNotNull("beside the bank", beside)
        assertEquals("beside the bank", beside, PanelFinder.findPanel(bank, whole = true, known = beside))
    }

    // Where it was can hang just over the edge of a screen that has turned or shrunk: nothing off the screen is looked at
    @Test
    fun aPlacePartlyOffTheScreenIsNoTrouble() {
        val fake = FakeGearScreen(rgb(24, 20, 17), 2.1f)
        val inside = fake.screen()
        val strict = object : LightBoxReader.PixelSource {
            override val width = inside.width
            override val height = inside.height
            override fun rgb(x: Int, y: Int): Int {
                assertTrue("($x, $y) is off the screen", x in 0 until width && y in 0 until height)
                return inside.rgb(x, y)
            }
        }
        val where = PanelFinder.findPanel(inside)!!
        for (over in 0..4) {
            assertEquals("$over over the right edge", where, PanelFinder.findPanel(strict, known = where.copy(right = strict.width + over)))
            assertEquals("$over over the bottom", where, PanelFinder.findPanel(strict, known = where.copy(bottom = strict.height + over)))
        }
    }
}
