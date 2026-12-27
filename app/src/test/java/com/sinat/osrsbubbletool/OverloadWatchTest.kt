package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

// The Overload Timer from look to look (OverloadWatch): where its number goes, when it looks again and when it buzzes.
// The pictures are moments of the recorded raid (see OverloadReaderTest; skipped without them): the overload's square is
// at x 2172 with the side panel closed and 1699 with the inventory open.
class OverloadWatchTest {

    private val dir = File(System.getenv("OVERLOAD_SHOTS") ?: "C:\\Users\\Tanis\\Documents\\Androiddev\\overload_recordings\\frames")
    private val looks = OverloadReader.readLooks(File("src/main/assets/overload/looks.tsv").readText())

    private fun shot(name: String): LightBoxReader.PixelSource {
        val i = ImageIO.read(File(dir, "t_$name.png"))
        val data = i.getRGB(0, 0, i.width, i.height, null, 0, i.width)
        return object : LightBoxReader.PixelSource {
            override val width = i.width
            override val height = i.height
            override fun rgb(x: Int, y: Int) = data[y * i.width + x] and 0xFFFFFF
        }
    }

    @Test
    fun theNumberFollowsTheSquareAndGoesWhenItsGone() {
        assumeTrue(File(dir, "t_285.png").isFile)
        val closed = shot("285"); val open = shot("330"); val gone = shot("200")
        val watch = OverloadWatch(looks)
        watch.look(closed, 0)
        assertEquals(2172f, watch.square!!.left, 2f)
        val first = watch.square
        watch.look(open, 100)                       // the inventory opened
        assertEquals(1699f, watch.square!!.left, 2f)
        watch.look(closed, 200)                     // and closed: exactly where it was before
        assertEquals(first, watch.square)
        watch.look(gone, 300)                       // one look without it can be a glitch
        assertNotNull(watch.square)
        watch.look(gone, 400)
        assertNull(watch.square)
    }

    // 10 looks a second while there's a square to follow, twice a second while an overload runs out of sight, and
    // about one a second with none (the sip's "5m" only shows for 1.2 s)
    @Test
    fun itLooksOftenOnlyWhileAnOverloadShows() {
        assumeTrue(File(dir, "t_285.png").isFile)
        val watch = OverloadWatch(looks)
        assertTrue(watch.nextLookMs(0) in 800..1000)
        val overload = shot("285"); val gone = shot("200")
        watch.look(overload, 1_000)
        assertEquals(100, watch.nextLookMs(1_000))
        watch.look(gone, 1_100)
        assertEquals(100, watch.nextLookMs(1_100))
        watch.look(gone, 6_000)
        assertEquals(500, watch.nextLookMs(6_000))
    }

    // One buzz each time "drink now" starts, however many looks see it
    @Test
    fun itBuzzesOnceForEachRefresh() {
        assumeTrue(File(dir, "t_2108.5.png").isFile)
        val watch = OverloadWatch(looks)
        val now17 = shot("2108.5")                  // "17s": 16.2 to 16.8 s left, so 1.2 to 1.8 s to the refresh at 15
        watch.look(now17, 0)
        watch.look(now17, 100)
        val due = (100L..1_500L step 100).filter { watch.buzzDue(it) }
        assertEquals("buzzes at $due", 1, due.size)
        assertFalse(watch.buzzDue(1_600))
    }

    // The whole buff bar moved a little (the game's interface size changed): the number goes for a moment, then it's on
    // the square again
    @Test
    fun aSquareThatMovedALittleIsFoundAgain() {
        assumeTrue(File(dir, "t_285.png").isFile)
        val here = shot("285")
        for (by in listOf(3, 6, 20, 60)) {
            val moved = object : LightBoxReader.PixelSource {
                override val width = here.width
                override val height = here.height
                override fun rgb(x: Int, y: Int) = if (y >= by) here.rgb(x, y - by) else 0
            }
            val watch = OverloadWatch(looks)
            watch.look(here, 0)
            val top = watch.square!!.top
            for (t in 100L..600L step 100) watch.look(moved, t)
            assertNotNull("lost after moving $by pixels", watch.square)
            assertEquals("moved $by pixels", top + by, watch.square!!.top, 1.6f)
        }
    }

    // Back from another app with an overload already running ("4m", 5 s after its sip): the timer couldn't see the game
    // before, so it can't know when that was, and waits for the number to change
    @Test
    fun itDoesntGuessAfterNotSeeingTheGame() {
        assumeTrue(File(dir, "t_285.png").isFile)
        val overload = shot("285"); val none = shot("200")
        val watch = OverloadWatch(looks)
        for (t in 0L..4_500L step 900) watch.unseen(t)
        watch.look(overload, 5_000); watch.look(overload, 5_100)
        assertEquals(OverloadClock.Look.WAITING, watch.shown(5_100).look)
        // but having seen the game without one, it's a fresh sip
        val other = OverloadWatch(looks)
        for (t in 0L..4_500L step 900) other.look(none, t)
        other.look(overload, 5_800); other.look(overload, 5_900)
        assertEquals(OverloadClock.Look.COUNTING, other.shown(5_900).look)
    }

    // The buzz goes with the yellow, whenever the player wants that ("17s": 1.2 to 1.8 s to the refresh)
    @Test
    fun theBuzzComesWhenThePlayersYellowStarts() {
        assumeTrue(File(dir, "t_2108.5.png").isFile)
        val picture = shot("2108.5")
        fun buzzAfter(set: OverloadWatch.() -> Unit): Long? {
            val watch = OverloadWatch(looks).apply(set)
            watch.look(picture, 0)
            watch.look(picture, 100)
            return (100L..1_500L step 100).firstOrNull { watch.buzzDue(it) }
        }
        assertEquals("yellow at 3 seconds: already", 100L, buzzAfter { drinkAt(3, inSeconds = true) })
        val late = buzzAfter { drinkAt(1, inSeconds = false) }     // the last 0.6 s: 0.6 to 1.2 s from now
        assertTrue("yellow at 1 tick: $late", late != null && late in 600L..1_200L)
    }
}
