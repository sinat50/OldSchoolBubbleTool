package com.sinat.osrsbubbletool

import com.sinat.osrsbubbletool.ScabarasReader.Puzzle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import kotlin.math.pow
import kotlin.math.roundToInt

// The Path of Scabaras read from the screen: which puzzle you're at, wherever it is this raid (agreed with the owner, 28 December 2026).
// The pictures aren't part of the project: they're in Documents\Androiddev\toa_recordings. Skipped without them. What's right was read off
// the pictures by eye.
class ScabarasReaderTest {

    // The owner's screenshots (October 2026), by how their names start: the puzzle you're at in them. (light_1 to light_6 show the sequence
    // puzzle, whatever they're called; "test" is a black screen with only
    // the game's buttons, and obelLit_4 has no obelisk in sight.)
    private val screenshots = listOf("add" to Puzzle.ADDITION, "fail_" to Puzzle.LIGHT, "lightB_" to Puzzle.LIGHT, "light_" to Puzzle.SEQUENCE,
        "seq_" to Puzzle.SEQUENCE, "obelLit_4" to null, "obel" to Puzzle.OBELISK, "match" to Puzzle.MATCHING, "lit_wrong" to Puzzle.MATCHING,
        "inv_behind" to Puzzle.MATCHING, "wrong2" to Puzzle.MATCHING, "test" to null)

    // The app's own windows in them, which it leaves out of every look
    private fun windows(name: String, w: Int, h: Int): ToaReader.Skip = when {
        name.startsWith("fail_") -> ToaReader.Skip { x, _ -> x < w * 0.39f }
        name.startsWith("lightB_") || name.startsWith("match_") -> ToaReader.Skip { x, y -> x < w * 0.27f && y < h * 0.9f }
        name == "lit_wrong" -> ToaReader.Skip { x, y -> x < w * 0.27f && y > h * 0.4f }
        name == "inv_behind" || name == "wrong2" ->
            ToaReader.Skip { x, y -> (x < w * 0.1f && y < h * 0.13f) || (y > h * 0.76f && x > w * 0.38f && x < w * 0.66f) }
        else -> ToaReader.Skip { _, _ -> false }
    }

    @Test
    fun knowsWhichPuzzleYoureAtFromOnePicture() {
        val folder = File(recordings, "screenshots")
        assumeTrue(folder.isDirectory)
        val files = folder.listFiles { f -> f.name.endsWith(".png") && !f.name.contains("sheet") && !f.name.contains("crop") && f.name != "digits.png" }!!
        assertEquals("", all(files.sortedBy { it.name }) { check(it, Shot(it)) }.joinToString("\n"))
    }

    // The game's brightness setting at its lowest and highest (HetReader.brightnessCurve: measured on the owner's screenshots)
    @Test
    fun knowsItAtOtherBrightnessSettings() {
        val folder = File(recordings, "screenshots")
        assumeTrue(folder.isDirectory)
        val files = screenshots.mapNotNull { (name, _) -> folder.listFiles { f -> f.name.startsWith(name) && f.name.endsWith("1.png") }!!.minOrNull() }.distinct()
        val wrong = all(files.flatMap { f -> listOf(1.55, 0.74).map { f to it } }) { (file, power) -> check(file, Shot(file, power))?.let { "at $power, $it" } }
        assertEquals("", wrong.joinToString("\n"))
    }

    private fun check(file: File, shot: Shot): String? {
        val name = file.nameWithoutExtension
        val right = screenshots.first { name.startsWith(it.first) }.second
        val look = find(shot, windows(name, shot.width, shot.height))
        return if (look?.puzzle == right) null else "$name: ${look?.puzzle}, not $right ($look)"
    }

    // Another player's phone, a picture a second (scabaras_1, its notes.md): from and to which second, and the puzzle the player is at. Left out:
    // running between two rooms, 358 to 360 (only a corner of the obelisks' floor shows), and where the video's maker drew over the game. Three raids, with the puzzles in other rooms each time.
    private val video = listOf(Triple(157, 167, null), Triple(172, 261, Puzzle.SEQUENCE), Triple(263, 286, Puzzle.SEQUENCE), Triple(298, 300, Puzzle.ADDITION),
        Triple(307, 312, Puzzle.ADDITION), Triple(316, 317, Puzzle.LIGHT), Triple(329, 349, Puzzle.LIGHT), Triple(353, 355, null),
        Triple(356, 357, Puzzle.OBELISK), Triple(361, 389, Puzzle.OBELISK), Triple(396, 456, Puzzle.MATCHING))

    @Test
    fun knowsItOnAnotherPlayersPhoneToo() {
        val folder = File(recordings, "scabaras_1")
        assumeTrue(folder.isDirectory)
        // (The video smears the compass, so its direction, read off with softer rules, comes from a file: seconds without one are left out)
        val seconds = video.flatMap { (from, to, puzzle) -> (from..to).filter { it in compass }.map { it to puzzle } }
        val wrong = all(seconds) { (second, right) ->
            val look = find(videoShot(second), { _, _ -> false }, videoTurn(second))
            if (look?.puzzle == right) null else "$second: ${look?.puzzle}, not $right ($look)"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // The same as Watch does it: one look after the other, from puzzle to puzzle (and, as the video is cut, from raid to raid). Two seconds to
    // notice a new one; and in the hall before the puzzles it has nothing to say. (Seconds whose compass the video smears away are left out.)
    @Test
    fun followsYouFromPuzzleToPuzzle() {
        assumeTrue(File(recordings, "scabaras_1").isDirectory)
        val memory = ScabarasReader.Memory()
        val wrong = ArrayList<String>()
        for (second in 157..456) {
            val look = memory.look(videoShot(second), { _, _ -> false }, second * 1000L, videoTurn(second))
            val (from, _, right) = video.firstOrNull { second in it.first..it.second } ?: continue
            if (second >= from + 2 && second in compass && look?.puzzle != right) wrong.add("$second: ${look?.puzzle}, not $right ($look)")
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun saysNothingAnywhereElse() {
        // the Path of Het, and the owner's screenshots of Mastering Mixology, the Grand Exchange, gear and puzzle boxes
        val folders = (File(recordings, "het").listFiles { f -> f.isDirectory } ?: emptyArray()).toList() +
            listOf("mixology_shots", "ge_shots", "loadout_shots", "puzzle_shots").map { File(recordings.parentFile, it) }
        assumeTrue(recordings.isDirectory)
        for (f in folders) assertTrue("$f is missing", f.isDirectory)
        val files = folders.flatMap { f ->
            val pictures = f.listFiles { p -> p.extension == "png" }!!.sortedBy { it.name }
            pictures.filterIndexed { i, _ -> i % (pictures.size / 8 + 1) == 0 }
        }
        val wrong = all(files) { file ->
            find(Shot(file), { _, _ -> false })?.takeIf { it.puzzle != null }?.let { "${file.parentFile.name}/${file.name}: $it" }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // The rest of a raid, which Watch sits through too: the lobby, the raid's main hall and Kephri's room (the other player's video, before and
    // after the puzzles)
    @Test
    fun saysNothingBetweenThePuzzles() {
        val folder = File(recordings, "scabaras_1/between")
        assumeTrue(folder.isDirectory)
        val turns = readCompass(File(folder, "compass.txt"))
        val wrong = all(folder.listFiles { f -> f.extension == "jpg" }!!.sortedBy { it.name }) { file ->
            find(Shot(file), { _, _ -> false }, turns[file.nameWithoutExtension.drop(1).toInt()]?.let { turnOf(it) })?.takeIf { it.puzzle != null }?.let { "${file.name}: $it" }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // Before looking for you everywhere, a glance at the colours: at a puzzle it must always go on to look...
    @Test
    fun aGlanceNeverMissesAPuzzle() {
        assumeTrue(File(recordings, "screenshots").isDirectory && File(recordings, "scabaras_1").isDirectory)
        val shots = File(recordings, "screenshots").listFiles { f -> f.name.endsWith(".png") && !f.name.contains("sheet") && !f.name.contains("crop") && f.name != "digits.png" }!!
            .filter { f -> screenshots.first { f.name.startsWith(it.first) }.second != null }
        val seconds = video.filter { it.third != null }.flatMap { (from, to, _) -> (from..to).toList() }
        val missed = all(shots.map { it to it.nameWithoutExtension } + seconds.map { File(recordings, "scabaras_1/all/f$it.jpg") to "" }) { (file, name) ->
            val shot = Shot(file)
            if (ScabarasReader.worthALook(shot, windows(name, shot.width, shot.height))) null else file.name
        }
        assertEquals("", missed.joinToString("\n"))
    }

    // ...and it saves the looking in much of the rest of the raid: in the lobby, the halls, the other paths and between the bosses
    @Test
    fun aGlanceIsEnoughInMuchOfTheRaid() {
        val folder = File(recordings, "scabaras_1/between")
        assumeTrue(folder.isDirectory && File(recordings, "raid_1/all").isDirectory)
        val files = folder.listFiles { f -> f.extension == "jpg" }!!.toList() + (465..2805 step 20).map { File(recordings, "raid_1/all/f%04d.jpg".format(it)) }
        val looked = all(files) { f -> f.name.takeIf { ScabarasReader.worthALook(Shot(f), { _, _ -> false }) } }
        assertTrue("looked at ${looked.size} of ${files.size}", looked.size < files.size * 6 / 10)
    }

    // ---------------- The light puzzle ----------------

    // The lit plates in the owner's screenshots (numbered as in ToaPuzzles)
    private val lights = (listOf("fail_1", "fail_2").map { it to setOf(5) } + (1..8).map { "lightB_$it" to setOf(4, 7) }).toMap()

    @Test
    fun readsTheLitPlates() {
        val folder = File(recordings, "screenshots")
        assumeTrue(folder.isDirectory)
        val wrong = all(lights.toList()) { (name, right) ->
            val shot = Shot(File(folder, "$name.png"))
            val memory = ScabarasReader.Memory()
            memory.look(shot, windows(name, shot.width, shot.height), 0L)
            val got = memory.lights.toList()
            val want = (0 until 8).map { if (it in right) 1 else 0 }
            if (got == want) null else "$name: $got, not $want"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // The other player's whole solve: from which second these plates are lit. A pillar's horn and the player are in front of some of them.
    @Test
    fun followsTheLightPuzzleWhileItsSolved() {
        val lit = listOf(328 to setOf(0), 337 to setOf(0, 4, 6, 7), 343 to setOf(3, 4, 5, 6, 7), 345 to (0..7).toSet())
        val wrong = ArrayList<String>()
        val memory = ScabarasReader.Memory()
        for (second in 328..349) {
            memory.look(videoShot(second), { _, _ -> false }, second * 1000L, videoTurn(second))
            val right = lit.last { it.first <= second }.second
            val want = (0 until 8).map { if (it in right) 1 else 0 }
            // (a second to see them all)
            if (memory.lights.toList() != want && second > 329) wrong.add("$second: ${memory.lights.toList()}, not $want")
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // ---------------- The sequence puzzle ----------------

    // The other player's six series of flashes, six pictures a second: which second each starts at, and the tiles in the order they flash
    // (numbered as in ToaPuzzles.SEQUENCE_CELLS, east at the top)
    private val flashes = listOf(169 to listOf(0, 7, 8, 6, 5), 200 to listOf(7, 0, 6, 5, 8), 206 to listOf(8, 5, 7, 4, 2),
        225 to listOf(6, 8, 3, 5, 2), 236 to listOf(7, 0, 5, 2, 3), 263 to listOf(5, 4, 7, 2, 0))

    @Test
    fun seesTheFlashesInOrder() {
        assumeTrue(File(recordings, "scabaras_1/sequence").isDirectory)
        val wrong = all(flashes.withIndex().toList()) { (i, series) ->
            val (from, right) = series
            val memory = ScabarasReader.Memory()
            for (n in 0 until 36) {
                val turn = (0..2).firstNotNullOfOrNull { videoTurn(from + n / 6 - it) ?: videoTurn(from + n / 6 + it) }
                memory.look(Shot(File(recordings, "scabaras_1/sequence/s${i + 1}_%02d.jpg".format(n))), { _, _ -> false }, n * 167L, turn)
            }
            if (memory.sequence == right) null else "series ${i + 1}: ${memory.sequence}, not $right"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // ---------------- The obelisks ----------------

    // The lit ones in the owner's screenshots. Numbered 0 to 2 along the south side from the west, 3 to 5 along the north side.
    private val litObelisks = mapOf("obelLit_1" to setOf(2), "obelLit_2" to setOf(2), "obelLit_3" to setOf(2), "obel_01" to setOf(0, 2), "obel_02" to setOf(0, 2),
        "obel_03" to setOf(2), "obel_04" to setOf(2), "obel_05" to setOf(2), "obel_06" to setOf(2), "obel_07" to setOf(2), "obel_08" to setOf(0, 2),
        "obel_09" to setOf(0, 2), "obel_10" to setOf(0, 2), "obel_11" to setOf(0, 2))

    @Test
    fun readsTheLitObelisks() {
        val folder = File(recordings, "screenshots")
        assumeTrue(folder.isDirectory)
        val wrong = all(litObelisks.toList()) { (name, right) ->
            val memory = ScabarasReader.Memory()
            memory.look(Shot(File(folder, "$name.png")), { _, _ -> false }, 0L)
            val got = memory.obelisks.toList()
            // (a pillar hides one from most angles: -1)
            if (got.count { it >= 0 } >= 4 && got.withIndex().all { (i, v) -> v < 0 || (v == 1) == (i in right) }) null else "$name: $got, not $right"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // The other player finds the order: three right, a wrong one, the three again and the rest. Three pictures a second. It may never say a wrong
    // one; the last two it can't be sure of, as a pillar hides the fifth while it's hit.
    @Test
    fun worksOutTheObelisksOrder() {
        val folder = File(recordings, "scabaras_1/obelisk")
        assumeTrue(folder.isDirectory)
        val right = listOf(2, 0, 1, 4, 5, 3)
        // the first picture each can be known in
        val from = listOf(0, 13, 18, 34, 38, 45)
        val memory = ScabarasReader.Memory()
        val wrong = ArrayList<String>()
        for (n in 0 until 54) {
            memory.look(Shot(File(folder, "f%03d.jpg".format(n))), { _, _ -> false }, n * 333L, videoTurn(364 + n / 3))
            val order = memory.obeliskOrder
            if (order != right.take(order.size) || order.size > from.count { it <= n }) wrong.add("$n: $order")
        }
        if (memory.obeliskOrder.size < 4) wrong.add("only found ${memory.obeliskOrder}")
        assertEquals("", wrong.joinToString("\n"))
    }

    // Made-up looks at the obelisks: which ones are lit, at which second
    private fun ScabarasReader.Memory.hit(second: Int, vararg lit: Int) = add(ScabarasReader.Seen(null, ScabarasReader.Look(
        ScabarasReader.Camera(14f, 26f, 1.5f, 0f), 0.8f, Puzzle.OBELISK, 0.9f), 0f, IntArray(6) { if (it in lit) 1 else 0 }), second * 1000L)

    // The order is another one each raid. Ten minutes later it's another raid, even if the obelisks are the next puzzle you come to again.
    @Test
    fun forgetsTheLastRaidsOrder() {
        val memory = ScabarasReader.Memory()
        memory.hit(0); memory.hit(2, 2); memory.hit(4, 2, 0)
        assertEquals(listOf(2, 0), memory.obeliskOrder.toList())
        memory.startWatch(900_000L)
        memory.hit(900)
        assertEquals(emptyList<Int>(), memory.obeliskOrder.toList())
        memory.hit(902, 5)
        assertEquals(listOf(5), memory.obeliskOrder.toList())
    }

    // Sooner than that (a raid given up and started again): the first obelisk that lights out of order says the order known is no longer right
    @Test
    fun startsTheOrderAfreshWhenItsContradicted() {
        val memory = ScabarasReader.Memory()
        memory.hit(0); memory.hit(2, 2); memory.hit(4, 2, 0); memory.hit(6, 2, 0, 1)
        memory.hit(60); memory.hit(62, 2); memory.hit(64, 2, 4)
        assertEquals(listOf(2, 4), memory.obeliskOrder.toList())
    }

    // One lit obelisk misread as dark for a look (a rock falls past it) changes nothing
    @Test
    fun oneMisreadObeliskKeepsTheOrder() {
        val memory = ScabarasReader.Memory()
        memory.hit(0); memory.hit(2, 2); memory.hit(4, 2, 0)
        memory.hit(5, 0); memory.hit(6, 2, 0)
        assertEquals(listOf(2, 0), memory.obeliskOrder.toList())
    }

    private fun seen(puzzle: Puzzle, marks: IntArray? = null) = ScabarasReader.Seen(null,
        ScabarasReader.Look(ScabarasReader.Camera(20f, 26f, 1.5f, 0f), 0.8f, puzzle, 0.9f), 0f, marks)

    // What you tapped in by hand before the first Watch stays
    @Test
    fun keepsWhatWasTappedInBeforeTheFirstWatch() {
        val memory = ScabarasReader.Memory()
        memory.matching.tapSymbol(0, ToaPuzzles.Symbol.STAR)
        memory.startWatch(1000L)
        memory.add(seen(Puzzle.MATCHING), 1500L)
        assertEquals(mapOf(0 to ToaPuzzles.Symbol.STAR), memory.matching.symbols.toMap())
    }

    // Watch started at another puzzle than the last one: the first look is enough
    @Test
    fun theFirstLookOfAWatchCountsAtOnce() {
        val memory = ScabarasReader.Memory()
        memory.add(seen(Puzzle.MATCHING), 0L)
        memory.startWatch(60_000L)
        memory.add(seen(Puzzle.LIGHT, IntArray(8) { 0 }), 60_500L)
        assertEquals(Puzzle.LIGHT to List(8) { 0 }, memory.puzzle to memory.lights.toList())
    }

    // ---------------- The addition puzzle ----------------

    // The other player walks 1, 9, 5, 4, 3 along the south side to make 22 (tiles 20 to 24 of ToaPuzzles.ADDITION_GRID), three pictures a second.
    // The tile you're on may be hidden behind you, so each picture says which must be seen as stepped on, and which may be.
    @Test
    fun seesWhichSymbolsYouveSteppedOn() {
        val folder = File(recordings, "scabaras_1/addition")
        assumeTrue(folder.isDirectory)
        val must = mapOf(14 to setOf(20), 15 to setOf(20, 21), 16 to setOf(20, 21))
        val may = mapOf(12 to setOf(20), 13 to setOf(20), 14 to setOf(20, 21), 15 to setOf(20, 21, 22), 16 to setOf(20, 21, 22, 23))
        val memory = ScabarasReader.Memory()
        val wrong = ArrayList<String>()
        for (n in 0 until 21) {
            memory.look(Shot(File(folder, "f%03d.jpg".format(n))), { _, _ -> false }, n * 333L, videoTurn(306 + n / 3))
            val got = memory.stepped.toSet()
            // (once the sum is right every symbol rises)
            if (n < 17 && ((must[n] ?: emptySet()) - got + (got - (may[n] ?: emptySet()))).isNotEmpty() || n > 18 && got.size < 25) wrong.add("$n: $got")
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // The glowing tile in the owner's screenshots, and none in the others of the puzzle
    @Test
    fun seesTheFlashInAPicture() {
        val folder = File(recordings, "screenshots")
        assumeTrue(folder.isDirectory)
        val lit = mapOf("light_1" to 1, "light_2" to 7, "seq_13" to 0, "seq_14" to 5, "seq_15" to 1)
        val files = folder.listFiles { f -> (f.name.startsWith("light_") || f.name.startsWith("seq_")) && f.name.endsWith(".png") && !f.name.contains("sheet") }!!
        val wrong = all(files.sortedBy { it.name }) { file ->
            val memory = ScabarasReader.Memory()
            memory.look(Shot(file), { _, _ -> false }, 0L)
            val right = listOfNotNull(lit[file.nameWithoutExtension])
            if (memory.sequence == right) null else "${file.name}: ${memory.sequence}, not $right"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // One odd look (a menu over the floor, a wrong guess) mustn't wipe what's known, like the flashes, which can't be seen again: a new puzzle
    // counts once two looks in a row show it.
    @Test
    fun oneOddLookForgetsNothing() {
        assumeTrue(File(recordings, "scabaras_1/sequence").isDirectory)
        val memory = ScabarasReader.Memory()
        for (n in 6 until 30) memory.look(Shot(File(recordings, "scabaras_1/sequence/s6_%02d.jpg".format(n))), { _, _ -> false }, n * 167L, videoTurn(265))
        val order = listOf(5, 4, 7, 2, 0)
        assertEquals(Puzzle.SEQUENCE to order, memory.puzzle to memory.sequence.toList())
        fun look(second: Int) = memory.look(videoShot(second), { _, _ -> false }, second * 1000L, videoTurn(second))
        look(400)                                           // the matching room
        look(275)
        assertEquals(Puzzle.SEQUENCE to order, memory.puzzle to memory.sequence.toList())
        look(400)
        look(402)
        assertEquals(Puzzle.MATCHING to emptyList<Int>(), memory.puzzle to memory.sequence.toList())
    }

    // One second of the other player's video, and which way the camera faces (null: not known)
    private fun videoShot(second: Int): Shot { val f = File(recordings, "scabaras_1/all/f$second.jpg"); assumeTrue(f.isFile); return Shot(f) }
    private val compass by lazy { readCompass(File(recordings, "scabaras_1/compass.txt")) }
    private fun readCompass(file: File) = file.readLines().associate { l -> l.split(" ").let { it[0].toInt() to it[1].toDouble() } }
    private fun videoTurn(second: Int) = compass[second]?.let { turnOf(it) }
    private fun turnOf(compass: Double) = Math.toRadians(180 + compass).toFloat()

    // One picture, looked at as Watch does until it finds a puzzle: three looks at most, each trying another camera angle
    private fun find(shot: Shot, skip: ToaReader.Skip, turn: Float? = null): ScabarasReader.Look? {
        val memory = ScabarasReader.Memory()
        var look: ScabarasReader.Look? = null
        for (n in 0 until 3) { look = memory.look(shot, skip, n * 500L, turn); if (look?.puzzle != null) break }
        return look
    }

    private val recordings = File(System.getenv("TOA_RECORDINGS") ?: "C:/Users/Tanis/Documents/Androiddev/toa_recordings")

    private fun <T> all(items: List<T>, check: (T) -> String?): List<String> {
        val threads = Executors.newFixedThreadPool(6)   // (more at once don't fit in the tests' memory)
        return try { items.map { i -> threads.submit(Callable { check(i) }) }.mapNotNull { it.get() } } finally { threads.shutdown() }
    }

    // (`power`: the brightness curve's, 1 at the middle setting. The interface, which the setting doesn't touch, gets bent too: only the
    // compass is read from it, so that's kept as it is.)
    private class Shot(file: File, power: Double = 1.0) : LightBoxReader.PixelSource {
        private val image = ImageIO.read(file)
        override val width: Int = image.width
        override val height: Int = image.height
        private val pixels = image.getRGB(0, 0, width, height, null, 0, width)
        init {
            if (power != 1.0) {
                val bend = IntArray(256) { v -> (255 * (v / 255.0).pow(power)).roundToInt() }
                for (i in pixels.indices) if (i % width < width * 0.78 || i / width > height * 0.37) {
                    val c = pixels[i]
                    pixels[i] = (bend[c shr 16 and 0xFF] shl 16) or (bend[c shr 8 and 0xFF] shl 8) or bend[c and 0xFF]
                }
            }
        }
        override fun rgb(x: Int, y: Int) = pixels[y * width + x] and 0xFFFFFF
    }
}
