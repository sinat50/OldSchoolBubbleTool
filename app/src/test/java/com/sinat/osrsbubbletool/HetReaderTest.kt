package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

// Runs the Path of Het room reader on the owner's screenshots, which aren't part of the project: they're in
// Documents\Androiddev\OSRSBubbleTool\pathofhet (or set HET_SHOTS=<folder>). Skipped without them.
// The room in each was worked out by eye (docs/toa-helper.md).
class HetReaderTest {

    private class Shot(file: File) : LightBoxReader.PixelSource {
        private val image = ImageIO.read(file)
        override val width: Int = image.width
        override val height: Int = image.height
        override fun rgb(x: Int, y: Int) = image.getRGB(x, y) and 0xFFFFFF
    }

    // Each screenshot's room (0-2, as in ToaPuzzles.HET_ROOMS), by a piece of its name
    private val rooms = mapOf(
        "214234" to 0, "214457" to 1, "214802" to 2, "214927" to 1,
        "221443" to 2, "221708" to 2, "221854" to 0, "221944" to 0, "230434" to 1, "231721" to 1, "231843" to 1, "232159" to 0, "234410" to 2, "_b50" to 0, "_bmin" to 0, "_bmax" to 0, "224055_north" to 2, "231021_north" to 1, "232323_north" to 0, "024339_fixed" to 2, "133635_known" to 0
    )

    // In these raids a usually smooth wall was cracked: the screenshot's name and the wall (HetRoom.blocks index)
    private val crackedThatRaid: Map<String, List<Int>> get() = mapOf(
        "adb_20261023_231721.png" to listOf(1),   // room 2, 5,13..17
        "adb_20261023_231843.png" to listOf(4),   // room 2, 12,5..8
        "adb_20261023_234410_east.png" to listOf(0)   // room 3, 8,4..8
    )

    // One of Watch's looks that read the room, and whether the map has something new to show
    private fun HetReader.Memory.see(r: HetReader.Reading) = use(HetReader.Look(r, false)) == HetReader.Memory.Outcome.CHANGED

    // What Watch reads on its first look at a picture (null if it isn't sure of the room)
    private fun firstLook(shot: LightBoxReader.PixelSource) = HetReader.watchLook(shot, HetReader.Memory().lookFrom()).reading

    @Test
    fun readsEachRoom() {
        val dir = (System.getenv("HET_SHOTS") ?: "C:\\Users\\Tanis\\Documents\\Androiddev\\OSRSBubbleTool\\pathofhet").let(::File)
        assumeTrue(dir.isDirectory)
        var checked = 0
        dir.listFiles()!!.sortedBy { it.name }.forEach { f ->
            val want = rooms.entries.firstOrNull { f.name.contains(it.key) }?.value ?: return@forEach
            val start = System.nanoTime()
            val r = firstLook(Shot(f))
            val ms = (System.nanoTime() - start) / 1_000_000
            println("${f.name}: room ${want + 1}, read ${r?.let { it.room + 1 }} score ${r?.score} " +
                "cracked ${r?.cracked?.joinToString("")} brightness power ${r?.brightness?.let { "%.3f".format(it) }} fixed mirrors ${r?.fixedMirrors?.map { "${it / ToaPuzzles.HET_SIZE},${it % ToaPuzzles.HET_SIZE}" + (r.facing[it]?.let { f -> " " + listOf("NE", "SE", "SW", "NW")[f.ordinal] } ?: "") }} way ${r?.let { x -> ToaPuzzles.hetBestWay(ToaPuzzles.HET_ROOMS[x.room].wallsWith(BooleanArray(x.cracked.size) { x.cracked[it] == 1 }), seen = x.fixedMirrors) + 1 }} unseen on it ${r?.let { x -> val way = ToaPuzzles.hetBestWay(ToaPuzzles.HET_ROOMS[x.room].wallsWith(BooleanArray(x.cracked.size) { x.cracked[it] == 1 }), seen = x.fixedMirrors); if (way < 0) "-" else ToaPuzzles.hetBeam(ToaPuzzles.HET_ANSWERS[way]).filter { it in x.unseen }.map { "${it / ToaPuzzles.HET_SIZE},${it % ToaPuzzles.HET_SIZE}" } }} camera ${r?.camera} ($ms ms)")
            // walls seen cracked in these raids, though usually smooth (noted from the screenshots by eye)
            crackedThatRaid[f.name.take(f.name.length)]?.let { (block) -> if (r != null && r.room == want) assertEquals(f.name, 1, r.cracked[block]) }
            // never sure of the wrong room; sure of the right one for a camera like the owner's usual one
            if (r != null) assertEquals(f.name, want, r.room)
            if (!f.name.contains("angled") || f.name.contains("221708")) assertTrue(f.name, r != null)
            checked++
        }
        assertEquals(rooms.size, checked)
    }

    // Where the compass can't be read (here it's left out), a room mustn't be taken for itself turned half round, which looks much the
    // same: then every mirror and the way through would be in the wrong place. It's read as with the compass, or not at all.
    @Test
    fun aRoomIsNeverTurnedRoundWithoutTheCompass() {
        val dir = (System.getenv("HET_SHOTS") ?: "C:\\Users\\Tanis\\Documents\\Androiddev\\OSRSBubbleTool\\pathofhet").let(::File)
        assumeTrue(dir.isDirectory)
        var read = 0
        for (f in dir.listFiles()!!.sortedBy { it.name }) {
            val want = rooms.entries.firstOrNull { f.name.contains(it.key) }?.value ?: continue
            val shot = Shot(f)
            val r = HetReader.read(shot) ?: continue
            val turn = Math.toDegrees((r.camera!!.turn - firstLook(shot)!!.camera!!.turn).toDouble())
            assertEquals(f.name, want, r.room)
            assertEquals(f.name, 0.0, (turn + 540).mod(360.0) - 180, 5.0)
            read++
        }
        assertTrue("$read read", read >= 15)
    }

    // Which way the fixed mirrors face, in the raid whose answer the RuneLite plugin showed (October 2026, the same
    // raid on the PC a few minutes before): looking down from straight above in RuneLite, the mirrors at 5,6 and 19,7
    // face north-west and the one at 5,13 south-east, which is why the plugin chose way 7 (it turns there). RuneLite
    // also showed one at 2,10, behind the caster from the doorway: found from its disc (which way it faces wasn't
    // checked, so only that it's found)
    @Test
    fun readsWhichWayFixedMirrorsFace() {
        val dir = (System.getenv("HET_SHOTS") ?: "C:\\Users\\Tanis\\Documents\\Androiddev\\OSRSBubbleTool\\pathofhet").let(::File)
        val f =File(dir, "adb_20261024_133635_known.png")
        assumeTrue(f.isFile)
        val shot = Shot(f)
        val m = HetReader.Memory()
        repeat(4) { m.use(HetReader.watchLook(shot, m.lookFrom())) }    // (a few looks, standing still in the doorway)
        val nw = ToaPuzzles.Facing.NORTH_WEST; val se = ToaPuzzles.Facing.SOUTH_EAST
        assertEquals(listOf(2 * 21 + 10, 5 * 21 + 6, 5 * 21 + 13, 19 * 21 + 7), m.fixed)
        assertEquals(mapOf(5 * 21 + 6 to nw, 5 * 21 + 13 to se, 19 * 21 + 7 to nw), m.facing.filterKeys { it != 2 * 21 + 10 })
        val room = ToaPuzzles.HET_ROOMS[m.room]
        assertEquals(6, ToaPuzzles.hetBestWay(room.walls, m.fixed, m.facing))
    }

    // The fixed mirrors come in sets of four, four sets to a room (a public list made from 96 recorded rounds,
    // .scratch/toa-helper/het-rules-research.md). One look at each of the owner's screenshots, none of which the reader was made with, finds
    // two or more of one set's mirrors, facing the right way, and nothing else.
    @Test
    fun readsTheMirrorsOnEveryScreenshot() {
        val dir = (System.getenv("HET_SHOTS") ?: "C:\\Users\\Tanis\\Documents\\Androiddev\\OSRSBubbleTool\\pathofhet").let(::File)
        assumeTrue(dir.isDirectory)
        val sets = listOf(
            listOf("3,7 NE; 16,9 NW; 18,12 SE; 19,14 SW", "4,7 NE; 5,18 SE; 7,6 NE", "3,10 SE; 6,5 NW; 12,13 SE; 12,19 SW", "2,10 SE; 5,6 NW; 5,13 SE; 19,7 NW"),
            listOf("4,10 SE; 7,19 SE; 10,7 SW; 14,19 SW", "5,3 NE; 14,6 SE; 18,6 NW; 18,16 SW", "3,7 NE; 7,12 SE; 13,2 NW; 19,10 NW", "7,19 SE; 10,2 SE; 10,7 SW; 17,15 SW"),
            listOf("3,10 SE; 5,3 SE; 14,7 SW; 17,11 SW", "3,16 SE; 4,3 NE; 14,3 NW; 15,15 SW", "3,10 NE; 9,2 NW; 14,17 SW; 18,6 NW", "4,6 NE; 15,16 SW; 17,11 SW; 17,13 NE")
        ).map { room -> room.map { set -> set.split("; ").associate { it.substringBefore(' ') to it.substringAfter(' ') } } }
        val ways = listOf("NE", "SE", "SW", "NW")      // (ToaPuzzles.Facing's order)
        dir.listFiles()!!.sortedBy { it.name }.forEach { f ->
            val room = rooms.entries.firstOrNull { f.name.contains(it.key) }?.value ?: return@forEach
            val r = firstLook(Shot(f)) ?: return@forEach       // (readsEachRoom says which must be read)
            val read = r.fixedMirrors.associate { "${it / 21},${it % 21}" to r.facing[it]?.let { way -> ways[way.ordinal] } }
            assertTrue("${f.name}: $read", read.size >= 2 && sets[room].any { set -> read.all { (square, way) -> square in set && (way == null || way == set[square]) } })
        }
    }

    // In a group some fixed mirrors start dirty: the same, but with brown glass. They stand in the beam's way all the same, so they must be
    // found. Here all the glass on the screenshots is made brown, as the game's own colours for it are: the dull side's (119,132,128)
    // becomes (65,53,38) and the lit side's (197,205,202) becomes (104,84,62) (.scratch/toa-helper/het-mirror-models.md).
    @Test
    fun dirtyMirrorsAreFoundToo() {
        val dir = (System.getenv("HET_SHOTS") ?: "C:\\Users\\Tanis\\Documents\\Androiddev\\OSRSBubbleTool\\pathofhet").let(::File)
        assumeTrue(dir.isDirectory)
        var all = 0; var found = 0
        for (f in dir.listFiles()!!.sortedBy { it.name }) {
            if (rooms.keys.none { f.name.contains(it) } || f.name.contains("_bm")) continue      // (the colours are the middle brightness setting's)
            val clean = Shot(f)
            val dirty = object : LightBoxReader.PixelSource {
                override val width = clean.width
                override val height = clean.height
                override fun rgb(x: Int, y: Int): Int {
                    val c = clean.rgb(x, y); val r = c shr 16 and 0xFF; val g = c shr 8 and 0xFF; val b = c and 0xFF
                    val glass = x < width * 7 / 10 && g >= r + 5 && g <= r + 40 && b >= r - 4 && g >= b - 6 && g >= 70
                    return if (glass) ((r / 2 + 6) shl 16) or ((g * 42 / 100 - 2) shl 8) or (b * 32 / 100 - 2) else c
                }
            }
            val was = firstLook(clean) ?: continue; val now = firstLook(dirty)!!
            assertTrue("${f.name}: ${now.fixedMirrors}", was.fixedMirrors.containsAll(now.fixedMirrors))
            all += was.fixedMirrors.size; found += now.fixedMirrors.size
            for ((square, way) in now.facing) was.facing[square]?.let { assertEquals("${f.name}, $square", it, way) }
        }
        assertTrue("$found of $all", found >= all * 95 / 100)     // (in one look each: Watch takes many)
        println("dirty: $found of $all")
    }

    // A look whose room fits badly can have the camera beside the right spot, and standing still the next one makes the same mistake: its
    // mirrors don't count, neither for what's there nor for what isn't (worked out by hand)
    @Test
    fun poorLooksSayNothingAboutTheMirrors() {
        val m = HetReader.Memory()
        val there = 5 * 21 + 13; val wrong = 12 * 21 + 13
        repeat(6) { m.see(HetReader.Reading(0, 0.78f, IntArray(9), listOf(wrong))) }
        assertTrue(m.fixed.isEmpty())
        repeat(2) { m.see(HetReader.Reading(0, 0.95f, IntArray(9), listOf(there))) }
        assertEquals(listOf(there), m.fixed)
    }

    // Watch's quick look (HetReader.followLook) starting from a camera a little off, as after a second of walking: it
    // must land on the same room and the same fixed mirrors as a full read
    @Test
    fun followsTheCamera() {
        val dir = (System.getenv("HET_SHOTS") ?: "C:\\Users\\Tanis\\Documents\\Androiddev\\OSRSBubbleTool\\pathofhet").let(::File)
        assumeTrue(dir.isDirectory)
        dir.listFiles()!!.sortedBy { it.name }.forEach { f ->
            if (rooms.keys.none { f.name.contains(it) }) return@forEach
            val shot = Shot(f)
            val r = firstLook(shot) ?: return@forEach
            val k = shot.height / 1080f
            val c = r.camera!!
            val moved = HetReader.Camera(c.x + 24 * k, c.y - 16 * k, c.zoom * 1.04f, c.tilt, c.turn + 0.06f)
            val start = System.nanoTime()
            val look = HetReader.followLook(shot, r.room, moved, 0f, c.turn + 0.02f).reading   // (the compass, a degree out)
            val ms = (System.nanoTime() - start) / 1_000_000
            println("${f.name}: read ${r.fixedMirrors}, followed ${look?.fixedMirrors} ($ms ms)")
            assertTrue(f.name, look != null && look.room == r.room)
            // (one look can see a square beside a mirror as gold too: Watch weighs several, readsWhichWayFixedMirrorsFace)
            if (f.name.contains("133635_known")) assertTrue("${look!!.fixedMirrors}",
                look.fixedMirrors.containsAll(listOf(5 * 21 + 6, 5 * 21 + 13, 19 * 21 + 7)))
        }
    }

    // How Watch settles squares (worked out by hand): a mirror needs two looks, and so does a clear square (three behind the
    // caster); one seen surely stays, and one put down on a square seen bare four times isn't a fixed one
    @Test
    fun watchSettlesSquares() {
        val m = HetReader.Memory()
        val mirror = 5 * 21 + 13; val placed = 12 * 21 + 13; val hidden = 5 * 21 + 10
        fun look(fixed: List<Int>, unseen: List<Int>) = HetReader.Reading(0, 1f, IntArray(9), fixed, unseen)
        m.see(look(listOf(mirror), listOf(hidden)))
        assertTrue(mirror !in m.fixed && mirror in m.unseen)     // seen once: not sure yet
        assertTrue(placed in m.unseen && hidden in m.unseen)     // clear once: not sure yet either
        m.see(look(listOf(mirror), emptyList()))
        assertEquals(listOf(mirror), m.fixed)                    // the second look: a fixed mirror
        assertTrue(placed !in m.unseen)                          // clear twice: clear
        assertTrue(hidden in m.unseen)                           // behind the caster, seen clear once: not yet
        m.see(look(listOf(mirror), emptyList()))
        m.see(look(listOf(mirror), emptyList()))
        assertTrue(hidden !in m.unseen)                          // behind the caster, three clear looks: clear
        repeat(20) { m.see(look(listOf(mirror, placed), emptyList())) }
        assertEquals(listOf(mirror), m.fixed)                    // a mirror put down on a square seen bare: not a fixed one
        repeat(20) { m.see(look(emptyList(), emptyList())) }
        assertEquals(listOf(mirror), m.fixed)                    // seen surely: it stays
    }

    // One look with its camera a square out, among good ones, changes nothing; and there are never more than four
    // (worked out by hand)
    @Test
    fun watchWeighsItsLooksTogether() {
        val m = HetReader.Memory()
        val mirrors = listOf(5 * 21 + 13, 7 * 21 + 19, 14 * 21 + 19, 19 * 21 + 7)
        fun look(fixed: List<Int>) = HetReader.Reading(0, 1f, IntArray(9), fixed)
        m.see(look(mirrors.map { it - 1 }))                      // every mirror a square to the side
        repeat(4) { m.see(look(mirrors)) }
        assertEquals(mirrors, m.fixed)
        repeat(6) { m.see(look(mirrors + (10 * 21 + 17))) }      // gold somewhere else too
        assertEquals(mirrors, m.fixed)
    }

    // Watch forgets the layout once the walls have been seen down 4 times with no look at the room between (a lost look,
    // the camera turning, doesn't start the count again; seeing the room does) (worked out by hand)
    @Test
    fun watchForgetsTheLayoutWhenTheWallsGoDown() {
        val m = HetReader.Memory()
        val mirror = 5 * 21 + 13
        val look = HetReader.Look(HetReader.Reading(0, 1f, IntArray(9), listOf(mirror)), false)
        val down = HetReader.Look(null, true)
        val lost = HetReader.Look(null, false)
        repeat(4) { m.use(look) }
        assertEquals(listOf(mirror), m.fixed)
        repeat(3) { assertEquals(HetReader.Memory.Outcome.WALLS_DOWN, m.use(down)) }
        m.use(look)                                              // the room seen: the walls weren't down after all
        repeat(3) { m.use(down) }
        m.use(lost)                                              // a lost look between doesn't matter
        assertEquals(0, m.room)
        assertEquals(HetReader.Memory.Outcome.CLEARED, m.use(down))
        assertEquals(-1, m.room)
        assertTrue(m.fixed.isEmpty())
    }

    // A new layout of the same room, risen while the camera was turned away (so the walls weren't seen down): after a
    // few lost looks, three looks in a row with a wall cracked that had settled smooth start afresh; looks that agree
    // keep it, and neither settled mirrors not seen nor cracked walls mined away (read smooth) prove anything (worked
    // out by hand)
    @Test
    fun watchNoticesANewLayoutOfTheSameRoom() {
        val old = listOf(5 * 21 + 6, 19 * 21 + 7)
        val new = listOf(9 * 21 + 2, 14 * 21 + 17)
        val oldCracks = intArrayOf(0, 1, 0, 0, 0, 0, 0, 1, 0)
        val newCracks = intArrayOf(0, 0, 0, 1, 0, 0, 0, 1, 0)
        fun look(fixed: List<Int>, cracked: IntArray) =
            HetReader.Look(HetReader.Reading(0, 1f, cracked, fixed), false)
        val lost = HetReader.Look(null, false)
        val m = HetReader.Memory()
        repeat(4) { m.use(look(old, oldCracks)) }
        assertEquals(old, m.fixed)
        // zoomed in a while, then the same layout again: kept
        repeat(4) { m.use(lost) }
        m.use(look(old, oldCracks))
        assertEquals(old, m.fixed)
        // the same cracks with the mirrors missed, or a cracked wall mined away: kept
        repeat(4) { m.use(lost) }
        m.use(look(emptyList(), oldCracks))
        repeat(4) { m.use(lost) }
        repeat(3) { m.use(look(old, intArrayOf(0, 0, 0, 0, 0, 0, 0, 1, 0))) }
        assertEquals(old, m.fixed)
        // turned away a while, and a new layout of the same room: the first disagreeing looks aren't believed yet...
        repeat(4) { m.use(lost) }
        repeat(2) { assertEquals(HetReader.Memory.Outcome.SAME, m.use(look(new, newCracks))) }
        assertEquals(old, m.fixed)
        // ...the third starts afresh with it
        assertEquals(HetReader.Memory.Outcome.CHANGED, m.use(look(new, newCracks)))
        repeat(3) { m.use(look(new, newCracks)) }
        assertEquals(new, m.fixed)
        assertEquals(newCracks.toList(), m.cracked!!.toList())
    }

    // Watch doesn't jump to another room on one odd look, nor turn a mirror once two looks agreed on its facing
    // (worked out by hand)
    @Test
    fun watchKeepsWhatLooksAgreed() {
        val m = HetReader.Memory()
        val mirror = 5 * 21 + 10
        val se = ToaPuzzles.Facing.SOUTH_EAST; val ne = ToaPuzzles.Facing.NORTH_EAST
        fun look(room: Int, facing: ToaPuzzles.Facing) = HetReader.Reading(room, 1f, IntArray(9), listOf(mirror), facing = mapOf(mirror to facing))
        repeat(4) { m.see(look(0, se)) }
        assertEquals(mapOf(mirror to se), m.facing)
        repeat(4) { m.see(look(0, ne)) }
        assertEquals(mapOf(mirror to se), m.facing)              // two agreeing looks settled it
        repeat(2) { m.see(look(1, ne)) }
        assertEquals(0, m.room)                                  // two odd looks: the room is kept
        // in the first looks, three in a row at another room move it there (the first look was the odd one)
        val m2 = HetReader.Memory()
        m2.see(look(0, se))
        m2.see(look(1, ne)); m2.see(look(1, ne))
        assertEquals(0, m2.room)
        m2.see(look(1, ne))
        assertEquals(1, m2.room)
    }

    // Het's seal: a room read before its bar shows (the bare floor, before the walls rise) is forgotten when it shows;
    // the bar lower on two looks in a row (you're mining it) clears the layout; at nothing on two looks it's broken
    // (worked out by hand)
    @Test
    fun watchFollowsHetsSeal() {
        fun look(room: Int, seal: Float?) = HetReader.Look(HetReader.Reading(room, 1f, IntArray(9), emptyList(), focusZoom = 30f), false, seal = seal)
        fun bar(seal: Float) = HetReader.Look(null, false, seal = seal)
        val m = HetReader.Memory()
        repeat(3) { m.use(look(0, null)) }
        assertEquals(0, m.room)
        m.use(look(1, 1f))                                       // the walls rose: room 1's reading starts afresh
        assertEquals(1, m.room)
        repeat(2) { m.use(look(1, 1f)) }
        assertEquals(HetReader.Memory.Outcome.LOST, m.use(bar(0.97f)))   // one low look isn't believed...
        m.use(look(1, 1f))
        assertEquals(1, m.room)
        m.use(bar(0.8f))
        assertEquals(HetReader.Memory.Outcome.CLEARED, m.use(bar(0.7f)))   // ...two in a row are
        assertEquals(-1, m.room)
        assertFalse(m.broken)
        m.use(bar(0f)); m.use(bar(0f))
        assertTrue(m.broken)
        // a new Watch (the next raid) starts afresh: the broken seal is forgotten, and so a room read before the bar
        // shows is again forgotten when it does
        m.start()
        assertFalse(m.broken)
        assertEquals(-1f, m.seal)
        repeat(3) { m.use(look(0, null)) }
        assertFalse(m.broken)
        m.use(look(1, 1f))
        assertEquals(1, m.room)
    }

    // The last blow counts however little was left (a big group's seal has so much health that a hit is only a sliver of it)
    @Test
    fun theLastBlowBreaksTheSeal() {
        val m = HetReader.Memory()
        for (left in listOf(1f, 1f, 0.5f, 0.5f, 0.03f, 0.03f)) m.use(HetReader.Look(null, false, seal = left))
        assertFalse(m.broken)
        repeat(2) { m.use(HetReader.Look(null, false, seal = 0f)) }
        assertTrue(m.broken)
    }

    // A cracked wall that later looks outvote tells the map, even when no square settles that look (worked out by
    // hand: 4 looks smooth, then cracked ones: the 4th makes it a tie (not known), the 5th cracked)
    @Test
    fun watchReportsACrackChangingItsMind() {
        fun look(crack: Int) = HetReader.Reading(0, 1f, IntArray(9).also { it[0] = crack }, emptyList(), focusZoom = 30f)
        val m = HetReader.Memory()
        repeat(4) { m.see(look(0)) }                              // every square settled by now
        repeat(3) { assertFalse(m.see(look(1))) }
        assertTrue(m.see(look(1)))
        assertEquals(-1, m.cracked!![0])
        assertTrue(m.see(look(1)))
        assertEquals(1, m.cracked!![0])
    }

    // Once the room is settled, another room read at a different zoom (zoomed in close while solving) doesn't move
    // Watch to it, however many times; at about the first read's zoom, three looks in a row do (worked out by hand)
    @Test
    fun watchChangesRoomOnlyAtTheSameZoom() {
        fun look(room: Int, zoom: Float) = HetReader.Look(HetReader.Reading(room, 1f, IntArray(9), emptyList(), focusZoom = zoom), false)
        val m = HetReader.Memory()
        repeat(3) { m.use(look(1, 35f)) }
        repeat(5) { m.use(look(0, 44f)) }                         // 26% closer
        assertEquals(1, m.room)
        repeat(2) { m.use(look(0, 37f)) }
        assertEquals(1, m.room)
        assertEquals(HetReader.Memory.Outcome.CHANGED, m.use(look(0, 37f)))
        assertEquals(0, m.room)
    }

    // Not seeing the room for minutes (zoomed in close, or turned away) mustn't make a look any slower: the longer it's
    // lost, the further you may have walked, but never further than across the room. The owner's recording: room 3 solved up to
    // 57 s, then its walls are down at 60 s, so the room can't be found in that picture.
    @Test(timeout = 20_000)
    fun aLongTimeLostDoesNotSlowWatchDown() {
        val folder = File(System.getenv("TOA_RECORDINGS") ?: "C:/Users/Tanis/Documents/Androiddev/toa_recordings", "het/room3_then_2")
        assumeTrue(folder.isDirectory)
        val m = HetReader.Memory()
        for (second in 50..57) m.use(HetReader.watchLook(Shot(File(folder, "f%03d.png".format(second))), m.lookFrom()))
        assertEquals(2, m.room)
        val from = m.lookFrom()
        // (Het's seal not seen: with its bar lower the look would end there)
        val lost = HetReader.LookFrom(from.room, from.camera, from.locked, lost = 600, zoom = from.zoom, seal = -1f, dial = from.dial)
        assertEquals(null, HetReader.watchLook(Shot(File(folder, "f060.png")), lost).reading)
    }

    // A square with some gold over it (a statue's trim) isn't a mirror, and isn't in doubt for ever either: Watch looks more
    // often while a square on the way is (worked out by hand)
    @Test
    fun aPartlyGoldenSquareIsSettledInTheEnd() {
        val m = HetReader.Memory()
        val trim = 18 * 21 + 10     // open floor in room 1
        val plates = HetReader.Plates(FloatArray(21 * 21) { if (it == trim) 0.3f else 0f }, FloatArray(21 * 21) { 1f })
        repeat(4) { m.see(HetReader.Reading(0, 1f, IntArray(9), emptyList(), plates = plates)) }
        assertTrue(trim in m.unseen)
        repeat(6) { m.see(HetReader.Reading(0, 1f, IntArray(9), emptyList(), plates = plates)) }
        assertTrue(trim !in m.unseen)
        assertTrue(m.fixed.isEmpty())
    }
}
