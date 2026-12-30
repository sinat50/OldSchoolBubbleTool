package com.sinat.osrsbubbletool

import com.sinat.osrsbubbletool.RaidWatch.Bar
import com.sinat.osrsbubbletool.RaidWatch.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import javax.imageio.ImageIO

// One Watch for the whole raid: where it says you are, from the lobby on. The pictures are the ones ScabarasReaderTest and HetReplayTest use
// (Documents\Androiddev\toa_recordings, not part of the project; skipped without them): another player's raid video and the owner's recordings.
// Which place each shows was read off them by eye.
class RaidWatchTest {

    // Pictures one after another, as Watch looks at them: the first one (its place in the row) after which it says where you are, and where
    private fun play(memory: RaidWatch.Memory, pictures: List<Pair<File, Float?>>): Pair<Int, Place>? {
        for ((i, picture) in pictures.withIndex()) {
            val place = memory.add(RaidWatch.look(Shot(picture.first), { _, _ -> false }, memory.lookFrom(), picture.second))
            if (place != null) return i to place
        }
        return null
    }

    // The other player's video, these seconds of it (the compass, which the video smears, comes from a file)
    private fun video(folder: String, seconds: Iterable<Int>): List<Pair<File, Float?>> {
        val at = File(recordings, "scabaras_1/$folder")
        assumeTrue(at.isDirectory)
        val compass = (if (folder == "all") File(recordings, "scabaras_1/compass.txt") else File(at, "compass.txt")).readLines()
            .associate { l -> l.split(" ").let { it[0].toInt() to Math.toRadians(180 + it[1].toDouble()).toFloat() } }
        return seconds.filter { it in compass }.map { File(at, "f%03d.jpg".format(it)) to compass[it] }.filter { it.first.isFile }
    }
    private fun het(folder: String, seconds: Iterable<Int>): List<Pair<File, Float?>> {
        val at = File(recordings, "het/$folder")
        assumeTrue(at.isDirectory)
        return seconds.map { File(at, "f%03d.png".format(it)) to null }.filter { it.first.isFile }
    }

    // The whole raid of that video (raid_1, its notes.md), a picture a second from 465 s on
    private fun raid(seconds: Iterable<Int>): List<Pair<File, Float?>> {
        val at = File(recordings, "raid_1")
        assumeTrue(File(at, "all").isDirectory)
        val compass = File(at, "compass.txt").readLines().associate { l -> l.split(" ").let { it[0].toInt() to Math.toRadians(180 + it[1].toDouble()).toFloat() } }
        return seconds.filter { it in compass }.map { File(at, "all/f%04d.jpg".format(it)) to compass[it] }
    }

    private fun <T> all(items: List<T>, check: (T) -> String?): List<String> {
        val threads = Executors.newFixedThreadPool(6)   // (more at once don't fit in the tests' memory)
        return try { items.map { i -> threads.submit(Callable { check(i) }) }.mapNotNull { it.get() } } finally { threads.shutdown() }
    }

    // The game's health bar at the top left: teal for Het's seal, Kephri with her shield up and the palm tree on the Path of Crondis; green, yellow
    // or red for everything else you fight, the scarabs at the Path of Scabaras' puzzles too; none when you aren't fighting
    @Test
    fun tellsTheGamesHealthBarsApart() {
        val right = listOf(560, 640, 780, 890, 1200, 1320, 1375).map { it to Bar.TEAL } +
            listOf(1000, 1080, 1540, 1640, 2080, 2160, 2280, 2320, 2420, 2500, 2530, 2620, 2700, 2730).map { it to Bar.OTHER } +
            listOf(720, 1140, 1165, 1440, 1700, 1780, 1880, 2000, 2180, 2210, 2760, 2800).map { it to Bar.NONE }
        assumeTrue(File(recordings, "raid_1/all").isDirectory)
        val wrong = all(right.map { (n, bar) -> File(recordings, "raid_1/all/f%04d.jpg".format(n)) to bar } +
            listOf(172, 190, 220, 260, 300, 340, 360, 400, 430).map { File(recordings, "scabaras_1/all/f$it.jpg") to Bar.NONE } +
            listOf(203, 230, 382).map { File(recordings, "scabaras_1/all/f$it.jpg") to Bar.OTHER }) { (file, bar) ->
            RaidWatch.bar(Shot(file)).let { if (it == bar) null else "${file.name}: $it, not $bar" }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // From the lobby and the raid's main hall to the first puzzle, which the player reaches at 172 s
    @Test
    fun waitsUntilYoureAtAPuzzle() {
        val memory = RaidWatch.Memory()
        assertEquals(null, play(memory, video("between", (6..135 step 3) + (464..479 step 3))))
        assertEquals(Place.SCABARAS, play(memory, video("all", 172..184 step 3))?.second)
    }

    // Everything after the puzzles of the other player's raid: Kephri, the Path of Crondis, Zebak, Akkha, the Path of Apmeken, Ba-Ba, the Wardens and
    // the rewards (a look every 3 seconds; each part starts afresh)
    @Test
    fun saysNothingInTheRestOfTheRaid() {
        val wrong = all(listOf(465..709, 710..904, 905..1155, 1421..1689, 1690..1991, 1992..2195, 2196..2510, 2511..2809)) { part ->
            val pictures = raid(part step 3)
            play(RaidWatch.Memory(), pictures)?.let { (i, place) -> "${pictures[i].first.name}: $place" }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // Another player's Path of Het: Het's seal's bar shows from 1194 s
    @Test
    fun seesAnotherPlayersPathOfHet() {
        assertEquals(Place.HET, play(RaidWatch.Memory(), raid(1194..1230))?.second)
    }

    // The Path of Het as you come in: in the owner's recordings, within four looks of the walls rising (a look every 3 seconds)
    @Test
    fun seesThePathOfHet() {
        val rounds = listOf("room3_doorway" to 14, "room3_then_2" to 14, "room3_then_2_b" to 17, "room2_then_1_zoomed" to 21)
        val found = rounds.map { (folder, up) -> play(RaidWatch.Memory(), het(folder, up..up + 9 step 3))?.second }
        assertEquals(rounds.map { Place.HET }, found)
    }

    // ...and within half a minute with the game's health bar out of sight (in these the app's own window was over it)
    @Test
    fun seesThePathOfHetWithoutItsBar() {
        val rounds = listOf("room3" to 9, "room2_then_1" to 12)
        val found = rounds.map { (folder, up) -> play(RaidWatch.Memory(), het(folder, up..up + 30 step 3))?.second }
        assertEquals(rounds.map { Place.HET }, found)
    }

    // Before the Path of Het's room is searched for, a glance at the colours. In the room (from the walls rising on, in the owner's recordings and the
    // other player's raid) it must always go on to search...
    @Test
    fun aGlanceNeverMissesThePathOfHet() {
        val rounds = listOf("room3_doorway" to 14, "room3_then_2" to 14, "room3_then_2_b" to 17, "room2_then_1_zoomed" to 21, "room3" to 9, "room2_then_1" to 12)
        val pictures = rounds.flatMap { (folder, up) -> het(folder, up..up + 30 step 3) } + raid(1200..1290 step 5) + raid(1320..1360 step 5)
        val missed = all(pictures) { (file, _) -> if (HetReader.worthALook(Shot(file))) null else "${file.parentFile.name}/${file.name}" }
        assertEquals("", missed.joinToString("\n"))
    }

    // ...also with the app's own window open over much of the screen, which Watch paints black: here the middle 60% of it
    @Test
    fun theAppsOwnWindowDoesntHideThePathOfHet() {
        val rounds = listOf("room3_doorway" to 14, "room3_then_2" to 14, "room3_then_2_b" to 17, "room2_then_1_zoomed" to 21, "room3" to 9, "room2_then_1" to 12)
        val missed = all(rounds.flatMap { (folder, up) -> het(folder, up..up + 12 step 3) }) { (file, _) ->
            val shot = Shot(file)
            val covered = object : LightBoxReader.PixelSource by shot {
                override fun rgb(x: Int, y: Int) = if (x > shot.width * 0.2f && x < shot.width * 0.8f) 0 else shot.rgb(x, y)
            }
            if (HetReader.worthALook(covered)) null else "${file.parentFile.name}/${file.name}"
        }
        assertEquals("", missed.joinToString("\n"))
    }

    // ...and it saves the searching in much of the rest of the raid
    @Test
    fun aGlanceSavesSearchingForThePathOfHet() {
        val pictures = video("between", 6..479) + raid(465..1150 step 20) + raid(1425..2805 step 20)
        val searched = all(pictures) { (file, _) -> file.name.takeIf { HetReader.worthALook(Shot(file)) } }
        assertTrue("searched ${searched.size} of ${pictures.size}", searched.size < pictures.size * 8 / 10)
    }

    // Kephri has a teal bar too: almost nothing is looked at then, but it never stops looking for the Path of Het
    @Test
    fun restsWithATealBar() {
        val memory = RaidWatch.Memory()
        repeat(30) { memory.sees(null, Bar.TEAL) }
        val looked = (0 until 20).count { memory.lookFrom().looksForHet(Bar.TEAL).also { memory.sees(null, Bar.TEAL) } }
        assertEquals(4, looked)
        // the bar goes, and comes back (another boss, or the Path of Het at last)
        memory.sees(null)
        assertEquals(true, memory.lookFrom().looksForHet(Bar.TEAL))
    }

    // The other bosses' bar shows for the scarabs you fight at the puzzles as well (up to 18 seconds on end in the video): so it goes on looking for the
    // Path of Scabaras at first, and rests once it must be a boss
    @Test
    fun restsDuringABossFight() {
        val memory = RaidWatch.Memory()
        val looked = (0 until 30).map { memory.lookFrom().looksForPath(Bar.OTHER).also { memory.sees(null, Bar.OTHER) } }
        assertEquals(List(6) { true }, looked.take(6))
        assertEquals(4, looked.takeLast(20).count { it })
        assertEquals(false, memory.lookFrom().looksForHet(Bar.OTHER))
        // no bar: nothing's being fought
        memory.sees(null)
        assertEquals(true, memory.lookFrom().looksForPath(Bar.NONE))
    }

    private fun RaidWatch.Memory.sees(place: Place?, bar: Bar = Bar.NONE) = add(RaidWatch.Spot(place, bar, null))

    // One look can be mistaken: it takes two in a row
    @Test
    fun oneOddLookIsNotEnough() {
        val memory = RaidWatch.Memory()
        assertEquals(listOf(null, null, null, Place.HET), listOf(memory.sees(Place.SCABARAS), memory.sees(null), memory.sees(Place.HET), memory.sees(Place.HET)))
    }

    // A path that's done isn't looked for again this raid, and with both done so is Watch
    @Test
    fun aPathThatsDoneIsLeftAlone() {
        val memory = RaidWatch.Memory()
        memory.done(Place.HET)
        assertEquals(false to false, memory.finished to memory.lookFrom().looksForHet(Bar.TEAL))
        memory.done(Place.SCABARAS)
        assertEquals(true, memory.finished)
        // another raid
        memory.start()
        assertEquals(false to true, memory.finished to memory.lookFrom().looksForHet(Bar.TEAL))
    }

    // The raid failed after the Path of Het, and a new one was started with Watch still on: some minutes later that path is looked for again, and
    // finding it means it's another raid, with everything still to do
    @Test
    fun aNewRaidStartsOver() {
        val memory = RaidWatch.Memory()
        val minute = 60_000L
        memory.done(Place.HET, now = 0L)
        assertEquals(false, memory.lookFrom(2 * minute).looksForHet(Bar.TEAL))
        assertEquals(true, memory.lookFrom(6 * minute).looksForHet(Bar.TEAL))
        memory.sees(Place.HET, bar = Bar.TEAL)
        assertEquals(Place.HET, memory.sees(Place.HET, bar = Bar.TEAL))
        memory.done(Place.SCABARAS, now = 9 * minute)
        assertEquals(false, memory.finished)
        memory.done(Place.HET, now = 12 * minute)
        assertEquals(true, memory.finished)
    }

    // Leaving the Path of Scabaras: its puzzles are out of sight for a while, not just for a moment (you turned the camera away)
    @Test
    fun knowsWhenYouveLeftThePuzzles() {
        val memory = RaidWatch.Memory()
        repeat(3) { assertEquals(true, memory.stillAtPuzzle(found = false)) }
        assertEquals(true, memory.stillAtPuzzle(found = true))
        assertEquals(false, (1..10).map { memory.stillAtPuzzle(found = false) }.last())
    }

    // The app's window opened over the puzzle, to correct the tablet's number: that it can't be seen then doesn't mean you've left. Closed again, there's
    // the usual while to find it. But a window left open doesn't keep you at a puzzle for good.
    @Test
    fun theAppsWindowOverAPuzzleIsntLeavingIt() {
        val memory = RaidWatch.Memory()
        repeat(40) { assertEquals(true, memory.stillAtPuzzle(found = false, covered = true)) }
        repeat(3) { assertEquals(true, memory.stillAtPuzzle(found = false)) }
        assertEquals(true, memory.stillAtPuzzle(found = true))
        assertEquals(false, (1..120).map { memory.stillAtPuzzle(found = false, covered = true) }.last())

        val het = RaidWatch.Memory()
        repeat(40) { assertEquals(true, het.stillAtHet(found = false, seal = null, covered = true)) }
        repeat(3) { assertEquals(true, het.stillAtHet(found = false, seal = null)) }
    }

    // Leaving the Path of Het unseen: the room is gone, and the bar too, or a boss's bar is there instead
    @Test
    fun knowsWhenYouveLeftThePathOfHet() {
        val memory = RaidWatch.Memory()
        // (while you mine the seal, about 15 seconds, the room can't be read either)
        repeat(20) { assertEquals(true, memory.stillAtHet(found = false, seal = 0.5f)) }
        // (the seal breaks: its bar is still there, but empty)
        assertEquals(true, memory.stillAtHet(found = false, seal = 0f))
        assertEquals(true, memory.stillAtHet(found = true, seal = 0.5f))
        assertEquals(false, (1..20).map { memory.stillAtHet(found = false, seal = null) }.last())
        assertEquals(true, memory.stillAtHet(found = true, seal = 0.5f))
        assertEquals(false, (1..60).map { memory.stillAtHet(found = false, seal = 0.5f) }.last())
    }

    // Close up at the addition puzzle's tablet with the chat open, hardly any of the floor shows (the owner's screenshots): once the raid's looks have found you
    // there, the path's own Watch must go on from that place. Looking everywhere afresh, with the app's own map over the floor too, it lost you again.
    @Test
    fun goesOnFromWhereTheRaidsLooksFoundYou() {
        for (name in listOf("add_1", "add_4", "add_5", "add_6")) {
            val file = File(recordings, "screenshots/$name.png")
            assumeTrue(file.isFile)
            val shot = Shot(file)
            val found = (0..2).map { tries -> RaidWatch.look(shot, { _, _ -> false }, RaidWatch.From(null, tries, 0, null)) }.first { it.place != null }
            assertEquals(name, ScabarasReader.Puzzle.ADDITION, found.puzzle)
            val path = ScabarasReader.Memory()
            path.startWatch(1000, found.seen)
            // (the app's map and the line above it, and the bubble)
            fun own(line: Boolean) = ToaReader.Skip { x, y -> x in 1105..1370 && y in 800..1070 || x in 36..130 && y in 307..401 || line && x in 943..1532 && y in 742..793 }
            // (the line goes once the tablet's number has been read: a little more of the floor shows, and you're still there)
            repeat(6) { i -> assertEquals("$name, look $i", ScabarasReader.Puzzle.ADDITION, path.look(shot, own(line = i < 3), 1000L + 500 * i)?.puzzle) }
        }
    }

    private val recordings = File(System.getenv("TOA_RECORDINGS") ?: "C:/Users/Tanis/Documents/Androiddev/toa_recordings")

    private class Shot(file: File) : LightBoxReader.PixelSource {
        private val image = ImageIO.read(file)
        override val width: Int = image.width
        override val height: Int = image.height
        private val pixels = image.getRGB(0, 0, width, height, null, 0, width)
        override fun rgb(x: Int, y: Int) = pixels[y * width + x] and 0xFFFFFF
    }
}
