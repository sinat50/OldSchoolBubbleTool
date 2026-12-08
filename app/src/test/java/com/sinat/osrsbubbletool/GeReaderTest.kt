package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

// Better GE's screen reader. The screenshots are the owner's (Documents\Androiddev\ge_shots, or set GE_SHOTS=<folder>;
// described in its notes.md), not part of the project: those tests are skipped without them. What's on each screen was
// read by eye. (Every name drawn the way a phone shows it is checked by tools/better-ge/build_items.py --check.)
class GeReaderTest {

    private class Shot(file: File) : LightBoxReader.PixelSource {
        private val image = ImageIO.read(file)
        override val width: Int = image.width
        override val height: Int = image.height
        override fun rgb(x: Int, y: Int) = image.getRGB(x, y) and 0xFFFFFF
    }

    private val dir = File(System.getenv("GE_SHOTS") ?: "C:\\Users\\Tanis\\Documents\\Androiddev\\ge_shots")
    private val letters by lazy { GeReader.readLetters(File("src/main/assets/ge/letters.tsv").readText()) }
    private val items by lazy { GeReader.readItems(File("src/main/assets/ge/items.tsv").readText()) }
    private val catalog by lazy { GeReader.Catalog(items, letters) }

    // file, the screen, the item's name (null: none), and where the title's middle is
    private val shots = listOf(
        Triple("01_buy_inventory_open", GeReader.Screen.SET_UP, "Scythe of Vitur (uncharged)"),
        Triple("02_buy_inventory_closed", GeReader.Screen.SET_UP, "Scythe of Vitur (uncharged)"),
        Triple("03_sell_shark", GeReader.Screen.SET_UP, "Shark"),
        Triple("04_empty_offer", GeReader.Screen.SET_UP, null),
        Triple("05_main_ge_slots", GeReader.Screen.SLOTS, null),
        Triple("06_offer_placed", GeReader.Screen.STATUS, "Armadyl chestplate"),
        Triple("07_brightness_lowest", GeReader.Screen.SET_UP, "Armadyl chestplate"),
        Triple("08_brightness_highest", GeReader.Screen.SET_UP, "Armadyl chestplate"),
        Triple("10_orange_scene", GeReader.Screen.SET_UP, "Armadyl chestplate"),   // orange in the scene beside the title
        Triple("11_sell_shark_live", GeReader.Screen.SET_UP, "Shark")   // with Better GE's own prices drawn on it
    )

    private fun read(file: String): Pair<GeReader.Window?, String?> {
        val shot = Shot(File(dir, "$file.png"))
        val window = GeReader.findWindow(shot, letters) ?: return null to null
        if (!window.screen.hasItem) return window to null
        val spot = GeReader.findName(shot, window) ?: return window to null
        return window to GeReader.readName(shot, window, spot, catalog).name
    }

    @Test
    fun theDataFilesLoad() {
        assertTrue(items.size > 4000)
        assertEquals("Shark", items.first { it.id == 385 }.name)
        assertEquals(10000, items.first { it.id == 385 }.limit)          // Shark's buy limit
        // the game's own names, not the wiki's ("Scythe of Vitur", with a capital V)
        assertEquals("Scythe of Vitur (uncharged)", items.first { it.id == 22486 }.name)
        // every name can be worked out from the letters
        assertTrue(items.all { GeReader.inkOf(it.name, letters) != null })
        // names shared by several items: all of them kept, lowest ID first
        assertEquals(listOf(7112, 7124, 7130, 7136), catalog.byName.getValue("Pirate bandana").map { it.id })
    }

    @Test
    fun readsEveryScreenshot() {
        assumeTrue(dir.isDirectory)
        for ((file, screen, name) in shots) {
            val (window, read) = read(file)
            assertNotNull("$file: no GE window found", window)
            assertEquals("$file: screen", screen, window!!.screen)
            assertEquals("$file: item", name, read)
            assertEquals("$file: scale", 2.16, window.scale, 0.05)
        }
    }

    @Test
    fun followsTheWindowWhenTheInventoryCloses() {
        assumeTrue(dir.isDirectory)
        val open = read("01_buy_inventory_open").first!!
        val closed = read("02_buy_inventory_closed").first!!
        assertEquals(236.0, closed.middle - open.middle, 3.0)
        assertEquals(open.top, closed.top, 1.0)
        // found again from where it was last time
        val again = GeReader.findWindow(Shot(File(dir, "02_buy_inventory_closed.png")), letters, open)
        assertEquals(closed.middle, again!!.middle, 1.0)
    }

    @Test
    fun noItemPickedIsToldApartFromAnUnreadableName() {
        // a name the list doesn't have (here: a list with only Shark in it) is "unsure", not "no item"
        val small = GeReader.Catalog(items.filter { it.name == "Shark" }, letters)
        val unknown = GeReader.match(GeReader.shapeOf("Scythe of Vitur (uncharged)", letters)!!, small)
        assertNull(unknown.name)
        assertTrue(unknown.unsure)
        assertEquals("Shark", GeReader.match(GeReader.shapeOf("Shark", letters)!!, small).name)
        // "Choose an item..." on the empty offer screen: read surely as no item
        assumeTrue(dir.isDirectory)
        val shot = Shot(File(dir, "04_empty_offer.png"))
        val window = GeReader.findWindow(shot, letters)!!
        val spot = GeReader.findName(shot, window) ?: return
        val m = GeReader.readName(shot, window, spot, catalog)
        assertNull(m.name)
        assertTrue("score ${m.score}", !m.unsure)
    }

    @Test
    fun noWindowOnTheRuneLiteShot() {
        // the PC at 1 screen pixel a game pixel: too small to be a phone's (the reader looks for 1 to 5)... it may be
        // found or not, but it must never give a wrong item
        val f = File(dir, "09_runelite_pc.png")
        assumeTrue(f.isFile)
        val shot = Shot(f)
        val window = GeReader.findWindow(shot, letters) ?: return
        val spot = GeReader.findName(shot, window) ?: return
        val name = GeReader.readName(shot, window, spot, catalog).name
        assertTrue("read $name", name == null || name == "Armadyl chestplate")
    }

    @Test
    fun pricesGoInTheEmptyPartOfTheNameBox() {
        assumeTrue(dir.isDirectory)
        // buy offer: the whole width under the description, with the graph beside the prices
        val buy = Shot(File(dir, "01_buy_inventory_open.png"))
        val w1 = GeReader.findWindow(buy, letters)!!
        val l1 = GeReader.layout(buy, w1)!!
        assertNull(l1.graph)
        assertTrue(l1.graphShown)
        assertEquals(800.0, l1.prices.left, 8.0)
        assertTrue("top ${l1.prices.top}", l1.prices.top in 500.0..515.0)   // under the description (ends at y 500)
        assertEquals(615.0, l1.prices.bottom, 6.0)                          // above the box's bottom edge (620)
        // sell offer: beside "Convenience fee: 2%" (its writing ends at x 1080, its blue (i) at 1100), the graph right of the Confirm button
        val sell = Shot(File(dir, "03_sell_shark.png"))
        val w3 = GeReader.findWindow(sell, letters)!!
        val l3 = GeReader.layout(sell, w3)!!
        assertTrue("left ${l3.prices.left}", l3.prices.left in 1085.0..1125.0)   // (right of its blue (i) too)
        assertNotNull(l3.graph)
        assertTrue("graph left ${l3.graph!!.left}", l3.graph!!.left > 1133)   // clear of the Confirm button
        assertTrue(l3.graph!!.bottom < 984)                                    // above the window's bottom edge
        // ...and below the description's last line (its tails end at y 505 on the owner's phone)
        val live = Shot(File(dir, "11_sell_shark_live.png"))
        if (File(dir, "11_sell_shark_live.png").isFile) {
            val l11 = GeReader.layout(live, GeReader.findWindow(live, letters)!!)!!
            assertTrue("top ${l11.prices.top}", l11.prices.top > 506)
        }
        // offer status: no Confirm button, and the collection boxes are right of where it would be
        val status = Shot(File(dir, "06_offer_placed.png"))
        val w6 = GeReader.findWindow(status, letters)!!
        assertNull(GeReader.layout(status, w6)!!.graph)
    }
}
