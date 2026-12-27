package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.geom.Rectangle2D
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ForkJoinPool
import javax.imageio.ImageIO
import kotlin.math.abs

// The Overload Timer's reading of the screen (OverloadReader): where the overload's square is in the game's buff bar,
// and the time left written in it. The pictures are single moments of a recorded Chambers of Xeric raid
// (Documents\Androiddev\overload_recordings\frames, or set OVERLOAD_SHOTS=<folder>; described in its notes.md), kept
// on the owner's computer only: those tests are skipped without them. What each square says and where it is was read
// by eye on enlarged pictures, never taken from the reader.
class OverloadReaderTest {

    private class Shot(override val width: Int, override val height: Int, val data: IntArray) : LightBoxReader.PixelSource {
        constructor(i: BufferedImage) : this(i.width, i.height, i.getRGB(0, 0, i.width, i.height, null, 0, i.width))
        override fun rgb(x: Int, y: Int) = data[y * width + x] and 0xFFFFFF
    }

    private val dir = File(System.getenv("OVERLOAD_SHOTS") ?: "C:\\Users\\Tanis\\Documents\\Androiddev\\overload_recordings\\frames")
    private val looks = OverloadReader.readLooks(File("src/main/assets/overload/looks.tsv").readText())

    // The outline's left column with the side panel closed and with the inventory open
    private val closed = 2172
    private val open = 1699

    // (Not here: 941, where the video's own compression smears a red and purple scene into the outline. A screen
    // picture isn't compressed like that. The timer carries on through a look like it: see OverloadClockTest.)
    private class Moment(val name: String, val left: Int, val top: Int, val label: String)
    private val moments = listOf(
        listOf("285" to "4m", "400" to "3m", "745" to "2m", "805" to "1m", "905" to "4m", "1000.5" to "2m", "1230" to "3m", "1286.8" to "2m",
            "1600" to "3m", "2046.7" to "1m").map { Moment(it.first, closed, 768, it.second) },
        listOf("330" to "4m", "470" to "1m", "541.5" to "39s", "566" to "15s", "575" to "6s", "615" to "4m", "640.5" to "4m",
            "700" to "3m", "855" to "54s", "862" to "4m", "1100" to "1m", "1150" to "10s", "1165" to "4m",
            "1300" to "2m", "1415" to "47s", "1450" to "12s", "1459.5" to "2s", "1530" to "4m").map { Moment(it.first, open, 768, it.second) },
        listOf("1700" to "2m", "1815" to "7s", "1830" to "4m", "1900" to "3m", "2000" to "2m", "2100" to "25s", "2106.95" to "18s", "2108.5" to "17s",
            "2120" to "5s", "2130" to "4m", "2200" to "3m", "2350" to "1m").map { Moment(it.first, closed, 682, it.second) },
        listOf("1790" to "32s", "2304" to "2m").map { Moment(it.first, open, 682, it.second) }
    ).flatten()

    // Other buffs only (100, 200, 1480), a black screen between two rooms, and the game's menu over the buff bar
    private val without = listOf("100", "200", "1480", "1517.5", "1061.5")

    // (within a game pixel or so, which is 2.3 screen pixels here)
    private fun near(s: OverloadReader.Square, m: Moment) = abs(s.left - m.left - 0.5f) < 2.5 && abs(s.top - m.top - 0.5f) < 2.5
    private fun square(left: Int, top: Int) = OverloadReader.Square(left + 0.5f, top + 0.5f, 73f)
    private fun shot(name: String) = Shot(ImageIO.read(File(dir, "t_$name.png")))
    private fun needShots() = assumeTrue(File(dir, "t_285.png").isFile)

    // Runs `check` for the items a few at a time (each picture takes about 25 MB while it's read), and fails with
    // everything it said was wrong
    private fun <T> all(items: List<T>, check: (T) -> String?) {
        val wrong = ConcurrentHashMap<Int, String>()
        val pool = ForkJoinPool(6)
        try {
            pool.submit { items.indices.toList().parallelStream().forEach { i -> check(items[i])?.let { wrong[i] = it } } }.get()
        } finally {
            pool.shutdown()
        }
        assertEquals("", wrong.toSortedMap().values.joinToString("\n"))
    }

    @Test
    fun findsTheOverloadsSquare() {
        needShots()
        all(moments) { m ->
            val at = OverloadReader.find(shot(m.name), looks)
            if (at != null && near(at, m) && abs(at.size - 73) < 2.5) null
            else "${m.name}: ${at?.let { "${it.left}, ${it.top}, size ${it.size}" } ?: "not found"}, not ${m.left}, ${m.top}"
        }
    }

    @Test
    fun findsNothingWithoutAnOverload() {
        needShots()
        all(without) { name -> OverloadReader.find(shot(name), looks)?.let { "$name: found at ${it.left}, ${it.top}" } }
    }

    @Test
    fun readsTheTimeLeft() {
        needShots()
        all(moments) { m ->
            val p = shot(m.name)
            val read = OverloadReader.find(p, looks)?.let { OverloadReader.label(p, it, looks) }
            if (read == m.label) null else "${m.name}: $read, not ${m.label}"
        }
    }

    // ---------------- With the timer's own number on the screen ----------------

    private val bold by lazy { Font.createFont(Font.TRUETYPE_FONT, File("src/main/assets/fonts/PTSans-Bold.ttf")) }

    // The picture with the timer's number (and for the last 3 seconds its yellow frame) over a square, as the next look
    // sees it when the whole screen is shared: at the 80% Android shows such windows at
    private fun drawn(p: LightBoxReader.PixelSource, at: OverloadReader.Square, number: String, frame: Boolean): LightBoxReader.PixelSource {
        // (only the part round the square is copied and drawn on)
        val x0 = at.left.toInt() - 20; val y0 = at.top.toInt() - 20; val side = at.size.toInt() + 40
        val left = at.left - x0; val top = at.top - y0
        val image = BufferedImage(side, side, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until side) for (x in 0 until side) image.setRGB(x, y, p.rgb(x0 + x, y0 + y))
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.8f)
        val k = at.scale; val m = OverloadReader.Mark
        val font = bold.deriveFont(m.TEXT * k)
        val shape = font.createGlyphVector(g.fontRenderContext, number).outline
        g.translate(left + OverloadReader.SIDE * k / 2 - shape.bounds2D.centerX, top + m.FOOT.toDouble() * k)
        g.color = Color.BLACK; g.stroke = BasicStroke(m.EDGE * k, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND); g.draw(shape)
        g.color = if (frame) Color.YELLOW else Color.WHITE; g.fill(shape)
        g.transform = AffineTransform()
        if (frame) {
            val out = (m.FRAME_GAP + m.FRAME / 2) * k
            g.stroke = BasicStroke(m.FRAME * k)
            g.draw(Rectangle2D.Float(left - out, top - out, at.size + 2 * out, at.size + 2 * out))
        }
        g.dispose()
        return object : LightBoxReader.PixelSource {
            override val width = p.width
            override val height = p.height
            override fun rgb(x: Int, y: Int) = if (x in x0 until x0 + side && y in y0 until y0 + side)
                image.raster.dataBuffer.getElem((y - y0) * side + x - x0) and 0xFFFFFF else p.rgb(x, y)
        }
    }

    private val marks = listOf("25" to false, "17" to false, "8" to false, "5" to true, "3" to true, "1" to true)

    @Test
    fun itsOwnNumberDoesntHideTheSquare() {
        needShots()
        all(moments) { m ->
            val p = shot(m.name); val at = OverloadReader.find(p, looks)!!
            marks.mapNotNull { (number, frame) ->
                val seen = OverloadReader.look(drawn(p, at, number, frame), looks, listOf(at), at)
                if (seen != null && seen.square.left == at.left && seen.square.top == at.top && seen.label == m.label) null
                else "${m.name} with \"$number\": ${seen?.let { "${it.square.left}, ${it.square.top} ${it.label}" }}"
            }.joinToString("\n").ifEmpty { null }
        }
    }

    // The game's tooltip ("Overload (+).") over the square's left edge: known from the look before, it's still found
    // and read, with the timer's number on it too
    @Test
    fun aTooltipOverItsEdgeDoesntHideIt() {
        needShots()
        assumeTrue(File(dir, "t_563.png").isFile)
        all(listOf("563" to "18s", "1072" to "1m", "1418" to "44s", "1421" to "41s")) { (name, label) ->
            val p = shot(name); val at = square(open, 768)
            listOf(p, drawn(p, at, "17", false), drawn(p, at, "2", true)).mapNotNull {
                val seen = OverloadReader.look(it, looks, listOf(at), at)
                if (seen?.label == label) null else "$name: ${seen?.label}, not $label"
            }.joinToString("\n").ifEmpty { null }
        }
    }

    // The inventory opens or closes, or another buff comes or goes: the square is somewhere else on the next look, and
    // the timer's number is still where it was
    @Test
    fun followsTheSquareWhenItMoves() {
        needShots()
        val places = listOf(closed to 768, open to 768, closed to 682, open to 682).map { square(it.first, it.second) }
        all(moments) { m ->
            val p = shot(m.name)
            places.filter { abs(it.left - m.left) > 10 || abs(it.top - m.top) > 10 }.mapNotNull { old ->
                val seen = OverloadReader.look(drawn(p, old, "17", false), looks, listOf(old), old)
                if (seen != null && near(seen.square, m) && seen.label == m.label) null
                else "${m.name} from ${old.left}, ${old.top}: ${seen?.let { "${it.square.left}, ${it.square.top} ${it.label}" }}"
            }.joinToString("\n").ifEmpty { null }
        }
    }

    // The overload ran out: the number is still drawn, now over another buff, or over nothing. Every buff in every
    // picture, and the black screen between two rooms, where black could pass for the dark potion
    @Test
    fun itsNumberOverSomethingElseIsNoOverload() {
        needShots()
        var tried = 0
        all(moments.map { it.name } + without) { name ->
            val p = shot(name); val overload = OverloadReader.find(p, looks)
            val others = OverloadReader.squares(p).filter { minOf(abs(it.left - closed), abs(it.left - open)) < 4 } +
                listOf(closed, open).flatMap { x -> listOf(595, 682, 768, 855).map { square(x, it) } }
            others.filter { s -> overload == null || abs(s.left - overload.left) > 10 || abs(s.top - overload.top) > 10 }.flatMap { s ->
                marks.mapNotNull { (number, frame) ->
                    synchronized(this) { tried++ }
                    val seen = OverloadReader.look(drawn(p, s, number, frame), looks, listOf(s), s)
                    if (seen == null || overload != null && abs(seen.square.top - overload.top) <= 2) null
                    else "$name: \"$number\" at ${s.left}, ${s.top} taken for an overload at ${seen.square.left}, ${seen.square.top}"
                }
            }.joinToString("\n").ifEmpty { null }
        }
        assertTrue("only $tried tried", tried > 1000)
    }

    // ---------------- Drawn squares: what the recording doesn't show ----------------

    private val icons = File("../tools/items/icon_cache")   // on the owner's computer only
    private val font = File("src/main/assets/overload/looks.tsv").readLines().filter { it.startsWith("letter") }
        .associate { it.split('\t').let { f -> f[1].single() to f[3].split(' ') } }

    // A column of buffs' squares drawn the way the game draws them (measured from the recording), on a plain scene:
    // at the game's own size first, then stretched to the screen's. `brightness`: how the game's brightness setting
    // changes an icon's colours (0.75 brightest to 1.65 darkest, as measured for the gear); the outline and the
    // writing are always the same.
    private fun buffBar(height: Int, items: List<Pair<File, String>>, scene: Color, brightness: Float = 1f): Triple<Shot, Float, List<Pair<Float, Float>>> {
        val k = height * 73 / 32f / 1178; val width = height * 13 / 6
        val small = BufferedImage(60, 20 + 38 * items.size, BufferedImage.TYPE_INT_RGB)
        val g = small.createGraphics()
        g.color = scene; g.fillRect(0, 0, small.width, small.height)
        items.forEachIndexed { i, (icon, words) ->
            val x = 12; val y = 12 + 38 * i
            g.color = Color(40, 140, 50, 110); g.fillRect(x, y, 33, 33)
            g.color = Color(26, 100, 40); g.drawRect(x - 1, y - 1, 34, 34)
            g.color = Color(0, 47, 22); g.drawRect(x, y, 32, 32)
            val item = ImageIO.read(icon)
            for (py in 0 until item.height) for (px in 0 until item.width) {
                val c = Color(item.getRGB(px, py), true)
                fun lit(v: Int) = (255 * Math.pow(v / 255.0, brightness.toDouble())).toInt()
                if (c.alpha > 128 && px < 45) small.setRGB(x + px, y + py, Color(lit(c.red), lit(c.green), lit(c.blue)).rgb)
            }
            val red = words.endsWith("s") && words.dropLast(1).toInt() <= 18
            for ((colour, off) in listOf(Color.BLACK to 1, (if (red) Color.RED else Color.WHITE) to 0)) {
                var pen = x + (32 - words.sumOf { font.getValue(it)[0].length }) / 2 + off
                for (ch in words) {
                    font.getValue(ch).forEachIndexed { row, bits -> bits.forEachIndexed { b, on -> if (on == '1') small.setRGB(pen + b, y + 21 + row + off, colour.rgb) } }
                    pen += font.getValue(ch)[0].length
                }
            }
        }
        g.dispose()
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val b = image.createGraphics()
        b.color = scene; b.fillRect(0, 0, width, height)
        b.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        val left = width - (small.width + 60) * k; val top = height * 0.3f
        b.drawImage(small, AffineTransform(k, 0f, 0f, k, left, top), null)
        b.dispose()
        return Triple(Shot(image), k, items.indices.map { left + 12.5f * k to top + (12.5f + 38 * it) * k })
    }

    private fun icon(id: Int) = File(icons, "$id.png")
    private val chambers = 20988     // Overload (-)(4), the icon of all three Chambers overloads
    private val nightmare = 11730    // Overload (4), the Nightmare Zone's

    // Both overloads, from a small phone to a big one, in light, dark and black places, at three brightness settings
    @Test
    fun readsBothOverloadsOnAnyScreen() {
        assumeTrue(icon(chambers).isFile && icon(nightmare).isFile)
        val prayer = icon(20972)     // another buff above it (the Prayer enhance (4) of the recording)
        val cases = listOf(720, 828, 1080, 1178, 1290, 1440).flatMap { h ->
            listOf(Color(120, 140, 110), Color(40, 38, 42), Color(0, 0, 0)).flatMap { scene ->
                listOf(0.75f, 1f, 1.65f).flatMap { bright -> listOf(chambers, nightmare).map { arrayOf(h, scene, bright, it) } }
            }
        }
        val words = listOf("5m", "4m", "59s", "38s", "20s", "18s", "11s", "3s")
        all(cases.withIndex().toList()) { (n, case) ->
            val (h, scene, bright, id) = case
            val said = words[n % words.size]
            val (p, k, places) = buffBar(h as Int, listOf(prayer.takeIf { it.isFile } ?: icon(chambers + 40000), icon(id as Int)).filter { it.isFile }.map { it to said }, scene as Color, bright as Float)
            val (x, y) = places.last()
            val seen = OverloadReader.look(p, looks, emptyList(), null)
            val again = seen?.let { OverloadReader.look(drawn(p, it.square, "17", false), looks, listOf(it.square), it.square) }
            if (seen != null && abs(seen.square.left - x) < k && abs(seen.square.top - y) < k && seen.label == said &&
                again != null && again.square.top == seen.square.top && again.label == said) null
            else "$h tall, $scene, brightness $bright, item $id \"$said\": ${seen?.let { "${it.square.left}, ${it.square.top} size ${it.square.size} ${it.label}" }} not $x, $y; with its number ${again?.label}"
        }
    }

    // Every other potion in a buff's square (the game shows the full, 4-dose one), and the two hearts (Shayzien armour is
    // numbered the same way, but isn't one): none may pass for an overload, with nothing drawn over it or with the timer's number on it
    @Test
    fun noOtherPotionPassesForAnOverload() {
        val names = File("src/main/assets/items/items.tsv").readLines().filter { !it.startsWith("#") }
            .associate { it.split('\t').let { f -> f[0] to f[1] } }
        val buff = Regex("""\(4\)$|^(Imbued|Saturated) heart$""")
        val files = icons.listFiles { f -> names[f.name.removeSuffix(".png")]?.let { it.contains(buff) && !it.contains("overload", true) && !it.contains("Shayzien") } == true }
            ?.sorted().orEmpty()
        assumeTrue(files.isNotEmpty())
        assertTrue("only ${files.size} potions", files.size > 100)
        all(files.chunked(8)) { few ->
            val (p, _, places) = buffBar(1178, few.map { it to "4m" }, Color(90, 100, 80))
            few.withIndex().mapNotNull { (i, file) ->
                val s = OverloadReader.squares(p).firstOrNull { abs(it.top - places[i].second) < 3 }
                val name = names[file.name.removeSuffix(".png")] ?: file.name
                if (s == null) "$name: its square wasn't found"
                else {
                    val clean = OverloadReader.isOverload(p, s, looks)
                    val under = OverloadReader.look(drawn(p, s, "17", false), looks, listOf(s), s)?.let { abs(it.square.top - s.top) < 3 } == true
                    if (clean || under) "$name (${file.name})${if (clean) " passes" else ""}${if (under) " passes under the number" else ""}" else null
                }
            }.joinToString("\n").ifEmpty { null }
        }
    }
}
