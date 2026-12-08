package com.sinat.osrsbubbletool

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

// The walking search from several places at once ("the closest fairy ring"), on the app's real walking map and
// teleport list (app/src/main/assets).
class WalkMapManyStartsTest {

    private val assets = File("src/main/assets")
    private val teleports by lazy { TeleportData.parse(File(assets, "teleports.tsv").readText()) }
    private val map by lazy {
        WalkMap(File(assets, "collision.bin").readBytes(), File(assets, "walks.txt").readText(), File(assets, "dungeons.txt").readText())
    }
    private fun pack(t: TeleportData.Teleport) = WalkMap.pack(t.x, t.y, t.plane)
    private fun named(name: String) = teleports.first { it.name == name }

    // The closest of several places is never anything but the smallest of the walks to each one alone. Three places
    // in different towns: where the Varrock, Falador and Camelot teleports land.
    @Test
    fun theClosestOfSeveralIsTheSmallestOfEach() {
        assumeTrue(assets.isDirectory)
        val towns = listOf(named("Varrock Teleport"), named("Falador Teleport"), named("Camelot Teleport"))
        val stops = TeleportData.landingTiles(teleports)
        val all = map.fromAny(IntArray(3) { pack(towns[it]) }, stops, 40)
        val alone = towns.map { map.from(it.x, it.y, it.plane, maxCost = 400, rescue = false) }
        // (the 30 teleports reached first: the search stops at 40, and the last few it touched may not have their
        // shortest walk worked out yet)
        val reached = teleports.mapNotNull { t -> all.near(t.x, t.y, t.plane)?.let { t to it } }.sortedBy { it.second.tiles }.take(30)
        assertEquals(30, reached.size)
        for ((t, r) in reached) {
            val each = alone.map { it.near(t.x, t.y, t.plane)?.tiles ?: Int.MAX_VALUE }
            assertEquals(t.name, each.min(), r.tiles)
            // and the place it says is one that's really that close
            assertEquals(t.name, r.tiles, each[r.start])
        }
        // each town's own teleport is at its own place
        for (i in towns.indices) {
            val r = all.near(towns[i].x, towns[i].y, towns[i].plane)!!
            assertEquals(0, r.tiles)
            assertEquals(i, r.start)
        }
    }

    // A search from one place is the search it always was: every tile is "place 0", and asking for "the closest of"
    // that one place alone gives the same walks
    @Test
    fun oneStartIsUnchanged() {
        assumeTrue(assets.isDirectory)
        val varrock = named("Varrock Teleport")
        val stops = TeleportData.landingTiles(teleports)
        val one = map.from(varrock.x, varrock.y, varrock.plane, stops, 30)
        val same = map.fromAny(intArrayOf(pack(varrock)), stops, 30)
        var reached = 0
        for (t in teleports) {
            val a = one.near(t.x, t.y, t.plane)
            val b = same.near(t.x, t.y, t.plane)
            assertEquals(t.name, a?.tiles, b?.tiles)
            if (a != null) { assertEquals(0, a.start); reached++ }
        }
        assertTrue(reached >= 30)
    }

    // "Fairy ring": the rows are fairy rings in order of their closest teleport, one row each. In the game the
    // Quest point cape lands beside the Legends' Guild ring (BLR) and the Salve Graveyard Teleport a few steps from
    // the Canifis ring (CKS); no row is a fairy ring, a canoe or a glider.
    @Test
    fun theClosestFairyRings() {
        assumeTrue(assets.isDirectory)
        val rings = TeleportData.stations(teleports, "Fairy ring")!!.spots
        assertEquals(54, rings.size)
        val counted = teleports.filter { TeleportData.countsFor("Fairy ring", it) }
        val field = map.fromAny(IntArray(rings.size) { WalkMap.pack(rings[it].x, rings[it].y, rings[it].plane) }, TeleportData.landingTiles(counted), 40)
        val rows = TeleportData.closestToAny(counted, map, field, rings.map { it.label }, 25)

        assertTrue(rows.size >= 15)
        assertEquals(rows.map { it.tiles }.sorted(), rows.map { it.tiles })                      // closest first
        assertEquals(rows.size, rows.map { it.place }.distinct().size)                           // one row per ring
        assertTrue(rows.all { it.place!!.startsWith("Fairy ring") })
        assertTrue(rows.all { TeleportData.fromAnywhere(it.teleport) && it.also.all { a -> TeleportData.fromAnywhere(a) } })
        assertEquals("Quest point cape: Legends' Guild", rows.first { it.place == "Fairy ring BLR" }.teleport.name)
        val salve = rows.first { it.place == "Fairy ring CKS" }
        assertTrue((listOf(salve.teleport) + salve.also).any { it.name == "Salve Graveyard Teleport" })
        assertTrue(rows.indexOfFirst { it.place == "Fairy ring BLR" } < 3)
        assertFalse(rows.any { it.guess })
    }
}
