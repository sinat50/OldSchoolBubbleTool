package com.sinat.osrsbubbletool

import java.nio.ByteBuffer
import java.nio.ByteOrder

// A picture of the whole screen, as every tool that reads it gets it (CaptureManager.take): one plain row of numbers, a
// number for each pixel. That's by far the quickest way to look pixels up: on the owner's test phone the readers were at
// least 4 times slower reading the screen capture's own memory (December 2026). It's about 10 MB, so the same one is
// used again for look after look (PicturePool), and a tool hands it back as soon as it has read it (CaptureManager.done).
// No Android parts, so it's tested on the PC (ScreenPictureTest).
class ScreenPicture : LightBoxReader.PixelSource {
    // Each pixel just as the capture has it: red, green, blue, alpha, a byte each, which read as one number is 0xAABBGGRR.
    // It's turned round to 0xRRGGBB only when a pixel is looked up (rgb). Turning them all round while copying is far
    // slower: 15 to 45 ms a look instead of 5 to 15 on a Galaxy S24 (December 2026), as Android then goes pixel by pixel
    // instead of copying whole rows. The emulator doesn't show it: there both take the same.
    private var data = IntArray(0)
    override var width = 0
        private set
    override var height = 0
        private set

    // Where the shared game's picture was on the screen at the last look, and its size
    private var lastLeft = 0
    private var lastTop = 0
    private var lastW = 0
    private var lastH = 0

    // (kept this short on purpose: Android's compiler then puts it right inside the readers' loops)
    override fun rgb(x: Int, y: Int) = Integer.reverseBytes(data[y * width + x]) ushr 8

    // Takes a picture from the screen capture's memory: imageW x imageH pixels of 4 bytes, each row starting `rowStride`
    // bytes after the one before (some phones leave a gap after each row). With only the game shared, in a window smaller
    // than the screen (screenW x screenH), it's placed where the window is (left, top), with black around it.
    fun load(buffer: ByteBuffer, rowStride: Int, imageW: Int, imageH: Int,
             screenW: Int = imageW, screenH: Int = imageH, left: Int = 0, top: Int = 0) {
        val turned = screenW != width || screenH != height
        width = screenW
        height = screenH
        if (data.size != width * height) data = IntArray(width * height)
        // the phone has turned or the window has moved: nothing of the last look may be left where it was
        else if (turned || left != lastLeft || top != lastTop || imageW != lastW || imageH != lastH) data.fill(0)
        lastLeft = left; lastTop = top; lastW = imageW; lastH = imageH
        val pixels = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()   // (every Android phone's own order: a plain copy)
        for (y in 0 until imageH) {
            pixels.position(y * rowStride / 4)
            pixels.get(data, (top + y) * width + left, imageW)
        }
    }

    // Paints a part of it black (the app's own windows over the game), so it isn't read as the game
    fun blank(left: Int, top: Int, right: Int, bottom: Int) {
        val l = left.coerceIn(0, width)
        val r = right.coerceIn(l, width)
        for (y in maxOf(0, top) until minOf(height, bottom)) data.fill(0, y * width + l, y * width + r)
    }

    // The pixels (0xRRGGBB) of a part of it, which must be on the screen
    fun cut(left: Int, top: Int, w: Int, h: Int): IntArray {
        val part = IntArray(w * h)
        for (y in 0 until h) {
            val from = (top + y) * width + left
            for (x in 0 until w) part[y * w + x] = Integer.reverseBytes(data[from + x]) ushr 8
        }
        return part
    }
}

// Lends the pictures out, so that as few as possible are ever made: one that's handed back is used for the next look,
// whichever tool's it is. Two tools reading at the same time, each on its own thread, get one each; only one spare is
// kept. (Any thread may take or hand back.)
class PicturePool {
    private var spare: ScreenPicture? = null

    @Synchronized
    fun take(): ScreenPicture = (spare ?: ScreenPicture()).also { spare = null }

    @Synchronized
    fun giveBack(picture: ScreenPicture) { spare = picture }

    // No tool has looked for a while: the spare one's memory goes too
    @Synchronized
    fun dropSpare() { spare = null }
}
