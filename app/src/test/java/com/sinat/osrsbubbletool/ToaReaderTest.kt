package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import javax.imageio.ImageIO

// The addition puzzle's number, read from the chat on the owner's screenshots of every room of the Path of Scabaras (October 2026), which aren't
// part of the project: they're in Documents\Androiddev\toa_recordings\screenshots. Skipped without them. (Everything else on the path has
// ScabarasReaderTest and MatchingReplayTest.)
class ToaReaderTest {

    // The number in the chat box (read by eye). There's none in any other screenshot.
    private val additions = mapOf("add_4" to 30, "add_5" to 30, "add_6" to 30)

    @Test
    fun readsTheNumberInTheChat() {
        val folder = File(System.getenv("TOA_RECORDINGS") ?: "C:/Users/Tanis/Documents/Androiddev/toa_recordings", "screenshots")
        assumeTrue(folder.isDirectory)
        // (three are pictures put together from others)
        val files = folder.listFiles { f -> f.name.endsWith(".png") && !f.name.contains("sheet") && !f.name.contains("crop") }!!.sortedBy { it.name }
        assertEquals("screenshots missing", emptySet<String>(), additions.keys - files.map { it.nameWithoutExtension }.toSet())
        val threads = Executors.newFixedThreadPool(6)   // (more at once don't fit in the tests' memory)
        val wrong = try {
            files.map { f -> threads.submit(Callable {
                val number = ToaReader.readAdditionNumber(Shot(f))
                val right = additions[f.nameWithoutExtension]
                if (number == right) null else "${f.nameWithoutExtension}: ${number ?: "none"}, not ${right ?: "none"}"
            }) }.mapNotNull { it.get() }
        } finally { threads.shutdown() }
        assertEquals("", wrong.joinToString("\n"))
    }

    // The chat can still show the last raid's number when you get to the puzzle: that one doesn't count until the tablet adds a line of its own
    // (`lines`: how many number lines show; `bottom`: how far down the lowest is)
    private fun line(number: Int, lines: Int = 1, bottom: Int = 200) = ToaReader.ChatNumber(number, lines, bottom, 15)

    @Test
    fun ignoresTheLastRaidsNumber() {
        val numbers = ToaReader.NumberMemory()
        numbers.arrive(0)
        assertEquals(null, numbers.add(line(30), 0))
        assertEquals(null, numbers.add(line(30, bottom = 180), 2000))       // (another message has pushed it up)
        assertEquals(22, numbers.add(line(22, lines = 2), 4000))
    }

    @Test
    fun takesTheSameNumberOnceItsReadAgain() {
        val numbers = ToaReader.NumberMemory()
        numbers.arrive(0)
        assertEquals(null, numbers.add(line(30), 0))
        assertEquals(30, numbers.add(line(30, lines = 2), 2000))
        assertEquals(null, numbers.add(line(30, lines = 2), 4000))          // (nothing new)
        // away from the puzzle for a moment and back: it's still this raid's
        numbers.arrive(0)
        assertEquals(30, numbers.add(line(30, lines = 2), 20_000))
    }

    // You may have read the tablet before Watch saw where you are: the number that was there already is offered, until there's a new one
    @Test
    fun offersTheNumberThatWasAlreadyThere() {
        val numbers = ToaReader.NumberMemory()
        numbers.arrive(0)
        numbers.add(line(30), 0)
        assertEquals(30, numbers.already)
        numbers.add(line(30, bottom = 180), 2000)
        assertEquals(30, numbers.already)
        numbers.add(line(22, lines = 2), 4000)
        assertEquals(null, numbers.already)
    }

    // Watch started at the tablet, or the chat opened after reading it: what it shows counts
    @Test
    fun takesTheNumberWhenTheChatWasntOpenOnArrival() {
        assertEquals(30, ToaReader.NumberMemory().add(line(30), 0))
        val numbers = ToaReader.NumberMemory()
        numbers.arrive(0)
        assertEquals(null, numbers.add(null, 0))
        assertEquals(30, numbers.add(line(30), 2000))
    }

    // Close up at the tablet with the chat open the floor can't always be made out, and a moment later it can again (the owner, 28 December 2026: the
    // chat was closed at first, and reading the tablet with it open didn't help). That's not coming to the puzzle afresh: the number is this raid's.
    @Test
    fun losingSightOfTheFloorAtTheTabletDoesntMakeItsNumberOld() {
        val numbers = ToaReader.NumberMemory()
        numbers.arrive(0)
        assertEquals(null, numbers.add(null, 0))
        numbers.arrive(10_000)
        assertEquals(30, numbers.add(line(30), 10_000))
        // ...nor does it forget which one was there from the last raid
        val second = ToaReader.NumberMemory()
        second.arrive(0)
        assertEquals(null, second.add(line(30), 0))
        second.arrive(10_000)
        assertEquals(22, second.add(line(22, lines = 2), 10_000))
        // (but minutes later it can be another raid)
        val later = ToaReader.NumberMemory()
        later.arrive(0)
        assertEquals(null, later.add(null, 0))
        later.arrive(300_000)
        assertEquals(null, later.add(line(30), 300_000))
    }

    // Read over and over, the tablet's lines fill the chat (it shows seven), and one more looks the same. So many can't be the last raid's: leaving
    // that one and entering this one added lines of their own.
    @Test
    fun aChatFullOfTheNumberCounts() {
        val numbers = ToaReader.NumberMemory()
        numbers.arrive(0)
        assertEquals(30, numbers.add(line(30, lines = 7), 0))
    }

    private class Shot(file: File) : LightBoxReader.PixelSource {
        private val image = ImageIO.read(file)
        override val width: Int = image.width
        override val height: Int = image.height
        private val pixels = image.getRGB(0, 0, width, height, null, 0, width)
        override fun rgb(x: Int, y: Int) = pixels[y * width + x] and 0xFFFFFF
    }
}
