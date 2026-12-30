package com.sinat.osrsbubbletool

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

// Finding the light box on the screen and reading its bulbs (LightBoxReader), on frames of the owner's recording of one being
// solved. They aren't part of the project: they're in Documents\Androiddev\lightbox_shots (or set LIGHTBOX_SHOTS=<folder>),
// described in its notes.md. Skipped without them. The bulbs were read by eye and the box's place measured with a ruler.
class LightBoxReaderTest {

    private class Shot(private val image: BufferedImage) : LightBoxReader.PixelSource {
        override val width: Int = image.width
        override val height: Int = image.height
        override fun rgb(x: Int, y: Int) = image.getRGB(x, y) and 0xFFFFFF
    }

    private val dir = File(System.getenv("LIGHTBOX_SHOTS") ?: "C:\\Users\\Tanis\\Documents\\Androiddev\\lightbox_shots")
    private fun picture(name: String): BufferedImage = ImageIO.read(File(dir, "$name.png").also { assertTrue("$it is missing", it.isFile) })
    private fun shot(name: String) = Shot(picture(name))

    // The bulbs after each press, top row first (O = lit)
    private val opened = ".O..O ..O.. ..OO. OO... .OO.."
    private val presses = listOf(
        "12.0s_after_a" to "..... ..O.. OOOOO O...O ..O.O",
        "13.5s_after_b" to "OO.O. ..O.. .OO.. OOOOO O.O.O",
        "14.5s_after_c" to "OO.OO ..O.. .O... O.OOO ...OO",
        "16.0s_after_d" to "OOOOO .O... O...O O.O.. .OO.O",
        "17.0s_after_e" to "..O.O .O.O. O..OO .OOO. .....",
        "18.0s_after_f" to "O..OO OO.O. O..O. .OOO. O..O.",
        "19.5s_after_g" to "OO.OO O..OO ..OO. OOO.. O...O"
    )
    private val solved = "OOOOO OOOOO OOOOO OOOOO OOOOO"

    // What was read, written the same way
    private fun bulbs(state: Int?) = state?.let { s ->
        (0 until 5).joinToString(" ") { row -> (0 until 5).joinToString("") { col -> if (s shr (row * 5 + col) and 1 == 1) "O" else "." } }
    }

    @Test
    fun findsTheBoxWhereItIs() {
        assumeTrue(dir.isDirectory)
        val found = LightBoxReader.locate(shot("06.0s_open"))
        assertNotNull("not found", found)
        assertEquals("between columns", 91.9f, found!!.spacing, 1f)
        assertEquals("between rows", 57.2f, found.rowSpacing, 1f)
        // on the bulbs' caps, in opposite corners of the box
        assertTrue("top left: $found", found.x0 in 592f..632f && found.y0 in 441f..468f)
        val right = found.x0 + 4 * found.spacing; val bottom = found.y0 + 4 * found.rowSpacing
        assertTrue("bottom right: $right, $bottom", right in 959f..999f && bottom in 670f..697f)
    }

    // The box is found once, then read in the same place after every press, as the tool does: with the tool's own words over
    // the title and its outline round a button
    @Test
    fun readsTheBulbsAfterEveryPress() {
        assumeTrue(dir.isDirectory)
        val box = LightBoxReader.locate(shot("06.0s_open"))!!
        for ((name, want) in listOf("06.0s_open" to opened, "10.5s_press_a" to opened) + presses + ("20.5s_solved" to solved)) {
            assertEquals(name, want, bulbs(LightBoxReader.read(shot(name), box)))
        }
    }

    // Solve light box can be tapped at any moment, with any bulbs lit (all of them, too)
    @Test
    fun findsTheBoxWhicheverBulbsAreLit() {
        assumeTrue(dir.isDirectory)
        for ((name, want) in presses + ("20.5s_solved" to solved)) {
            val shot = shot(name)
            val found = LightBoxReader.locate(shot)
            assertNotNull("$name: not found", found)
            assertEquals(name, want, bulbs(LightBoxReader.read(shot, found!!)))
        }
    }

    // Phones with smaller and bigger screens (or the game's interface at another size): the same frames drawn smaller and
    // bigger, with a few bulbs lit and with all of them (December 2026: at many sizes it wasn't found)
    @Test
    fun findsTheBoxAtOtherSizes() {
        assumeTrue(dir.isDirectory)
        for ((name, want) in listOf("06.0s_open" to opened, "20.5s_solved" to solved)) for (size in listOf(0.7, 0.8, 0.9, 1.05, 1.1, 1.35, 1.5, 2.0)) {
            val whole = picture(name)
            val image = BufferedImage((whole.width * size).toInt(), (whole.height * size).toInt(), BufferedImage.TYPE_INT_RGB)
            image.createGraphics().apply {
                setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                drawImage(whole, 0, 0, image.width, image.height, null); dispose()
            }
            val found = LightBoxReader.locate(Shot(image))
            assertNotNull("$name not found at $size", found)
            assertEquals("$name, between columns at $size", 91.9 * size, found!!.spacing.toDouble(), 1.0 + size)
            assertEquals("$name, bulbs at $size", want, bulbs(LightBoxReader.read(Shot(image), found)))
        }
    }

    // Closed: that's how the tool knows to take its outlines off the screen
    @Test
    fun aClosedBoxIsNotRead() {
        assumeTrue(dir.isDirectory)
        val box = LightBoxReader.locate(shot("06.0s_open"))!!
        for (name in listOf("05.0s_before", "22.5s_closed")) assertNull(name, LightBoxReader.read(shot(name), box))
    }

    // No light box on the screen: Puro-Puro's yellow crops, and the owner's screenshots of other tools (gear, the Grand
    // Exchange, puzzle boxes)
    @Test
    fun findsNothingWithoutALightBox() {
        assumeTrue(dir.isDirectory)
        for (name in listOf("05.0s_before", "22.5s_closed")) assertNull(name, LightBoxReader.locate(shot(name)))
        for (folder in listOf("loadout_shots", "ge_shots", "puzzle_shots")) {
            val files = File(dir.parentFile, folder).listFiles { f -> f.name.endsWith(".png") }.orEmpty()
            assertTrue("no pictures in $folder", files.isNotEmpty())
            for (file in files) assertNull("$folder ${file.name}", LightBoxReader.locate(Shot(ImageIO.read(file))))
        }
    }

    // The whole solve, from the pictures alone: the app asks for A to G in turn, learns what each does, and then knows
    // that D alone finishes it. In the recording it did.
    @Test
    fun solvesTheRecordedBox() {
        assumeTrue(dir.isDirectory)
        val box = LightBoxReader.locate(shot("06.0s_open"))!!
        var state = LightBoxReader.read(shot("06.0s_open"), box)!!
        val learner = LightBoxLearner()
        for ((button, press) in presses.withIndex()) {
            assertNull("a plan before ${press.first}", LightBoxReader.solve(state, learner.effects))
            assertEquals("asks for", button, learner.askNext())
            val now = LightBoxReader.read(shot(press.first), box)!!
            learner.pressed(state xor now, learning = true)
            state = now
        }
        assertEquals("D", LightBoxReader.solve(state, learner.effects)!!.joinToString { "${LightBoxLearner.LETTERS[it]}" })
    }
}
