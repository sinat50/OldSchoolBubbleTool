package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import java.nio.ByteBuffer

// The picture of the screen every tool reads (ScreenPicture): each pixel must come out exactly as it was on the screen.
// The screen capture hands over bytes: red, green, blue, alpha for each pixel, row by row. These are made here by hand.
class ScreenPictureTest {

    // Rows of colours (0xRRGGBB) as the capture gives them, with `padding` extra bytes at the end of each row
    private fun captured(rows: List<List<Int>>, padding: Int = 0): ByteBuffer {
        val rowBytes = rows[0].size * 4 + padding
        val b = ByteBuffer.allocateDirect(rowBytes * rows.size)
        for ((y, row) in rows.withIndex()) {
            b.position(y * rowBytes)
            for (c in row) b.put((c shr 16).toByte()).put((c shr 8).toByte()).put(c.toByte()).put(0xFF.toByte())
            repeat(padding) { b.put(0x77) }   // (whatever a phone leaves there: it must never be read)
        }
        b.position(0)
        return b
    }

    private fun rowsOf(p: ScreenPicture) = (0 until p.height).map { y -> (0 until p.width).map { x -> p.rgb(x, y) } }

    private val small = listOf(
        listOf(0xFF0000, 0x00FF00, 0x0000FF),
        listOf(0x123456, 0xFEDCBA, 0x010203))

    @Test
    fun everyPixelIsAsItWasOnTheScreen() {
        val p = ScreenPicture()
        p.load(captured(small), rowStride = 12, imageW = 3, imageH = 2)
        assertEquals(small, rowsOf(p))
    }

    @Test
    fun theExtraBytesSomePhonesPutAfterEachRowAreLeftOut() {
        val p = ScreenPicture()
        p.load(captured(small, padding = 8), rowStride = 20, imageW = 3, imageH = 2)
        assertEquals(small, rowsOf(p))
    }

    // Only the game shared, in a window smaller than the screen: it's placed where it sits, with black around it
    @Test
    fun aSmallerGameWindowIsPlacedOnABlackScreen() {
        val p = ScreenPicture()
        p.load(captured(small), rowStride = 12, imageW = 3, imageH = 2, screenW = 5, screenH = 4, left = 1, top = 2)
        assertEquals(listOf(
            listOf(0, 0, 0, 0, 0),
            listOf(0, 0, 0, 0, 0),
            listOf(0, 0xFF0000, 0x00FF00, 0x0000FF, 0),
            listOf(0, 0x123456, 0xFEDCBA, 0x010203, 0)), rowsOf(p))
    }

    // The same picture is used again for every look, so what an earlier look left where the game no longer is must go
    @Test
    fun nothingOldIsLeftWhenTheGameWindowMoves() {
        val p = ScreenPicture()
        p.load(captured(small), rowStride = 12, imageW = 3, imageH = 2, screenW = 4, screenH = 3, left = 0, top = 0)
        p.load(captured(small), rowStride = 12, imageW = 3, imageH = 2, screenW = 4, screenH = 3, left = 1, top = 1)
        assertEquals(listOf(
            listOf(0, 0, 0, 0),
            listOf(0, 0xFF0000, 0x00FF00, 0x0000FF),
            listOf(0, 0x123456, 0xFEDCBA, 0x010203)), rowsOf(p))
    }

    // Part of the screen painted black: the tool's own window over the game, so it isn't read as the game
    @Test
    fun aPartPaintedBlackReadsAsBlackAndIsBackOnTheNextLook() {
        val p = ScreenPicture()
        p.load(captured(small), rowStride = 12, imageW = 3, imageH = 2)
        p.blank(left = 1, top = -5, right = 9, bottom = 1)   // (partly off the screen, as a window can be)
        assertEquals(listOf(listOf(0xFF0000, 0, 0), small[1]), rowsOf(p))
        p.load(captured(small), rowStride = 12, imageW = 3, imageH = 2)
        assertEquals(small, rowsOf(p))
    }

    // Just a part of the screen, for a reader that only needs that (the puzzle's tiles)
    @Test
    fun aPartCutOutHasJustThosePixels() {
        val p = ScreenPicture()
        p.load(captured(small), rowStride = 12, imageW = 3, imageH = 2)
        assertEquals(listOf(0x00FF00, 0x0000FF, 0xFEDCBA, 0x010203), p.cut(left = 1, top = 0, w = 2, h = 2).toList())
    }

    // ---- lending pictures out (PicturePool): each is about 10 MB, so as few as possible are made ----

    @Test
    fun aPictureHandedBackIsUsedAgain() {
        val pool = PicturePool()
        val first = pool.take()
        pool.giveBack(first)
        assertSame(first, pool.take())
    }

    // Two tools reading at once, each on its own thread: they must never be given the same picture
    @Test
    fun twoToolsReadingAtOnceGetTheirOwn() {
        val pool = PicturePool()
        assertNotSame(pool.take(), pool.take())
    }

    // Handed back twice by mistake: it mustn't then be lent to two tools
    @Test
    fun aPictureHandedBackTwiceIsLentOnlyOnce() {
        val pool = PicturePool()
        val p = pool.take()
        pool.giveBack(p)
        pool.giveBack(p)
        assertNotSame(pool.take(), pool.take())
    }

    // Two were out at once, and both came back: only one is kept, as most of the time one tool reads at a time
    @Test
    fun onlyOneSpareIsKept() {
        val pool = PicturePool()
        val a = pool.take(); val b = pool.take()
        pool.giveBack(a); pool.giveBack(b)
        val out = listOf(pool.take(), pool.take())
        assertEquals(1, out.count { it === a || it === b })
    }

    // No tool has looked for a while: the spare one's memory goes too
    @Test
    fun theSpareOneGoesWhenNobodyNeedsIt() {
        val pool = PicturePool()
        val p = pool.take()
        pool.giveBack(p)
        pool.dropSpare()
        assertNotSame(p, pool.take())
    }

    // The phone turned: the screen has just as many pixels, but they're laid out differently
    @Test
    fun nothingOldIsLeftWhenOnlyTheScreenTurns() {
        val p = ScreenPicture()
        p.load(captured(small), rowStride = 12, imageW = 3, imageH = 2, screenW = 4, screenH = 3, left = 0, top = 0)
        p.load(captured(small), rowStride = 12, imageW = 3, imageH = 2, screenW = 3, screenH = 4, left = 0, top = 0)
        assertEquals(small + listOf(listOf(0, 0, 0), listOf(0, 0, 0)), rowsOf(p))
    }
}
