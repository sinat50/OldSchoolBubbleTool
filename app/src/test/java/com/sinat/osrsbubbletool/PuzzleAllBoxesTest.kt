package com.sinat.osrsbubbletool

import com.sinat.osrsbubbletool.PanelFinder.Box
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.random.Random

// Tests the Puzzle Box Solver on every puzzle box, not just the Troll one the owner has screenshots of.
//
// It makes fake phone screens: the owner's Troll screenshots (lowest, 50% and highest game brightness, from
// Documents\Androiddev\puzzle_shots) with the puzzle swapped for another one, shuffled, drawn the way the game draws
// it. The other puzzles come from the wiki's solved pictures, downloaded to the PC only by
// tools/puzzle-box/get_test_pictures.py (skipped without them, or without the screenshots).
//
// How the game draws the puzzle was measured on the owner's screenshots (November 2026), and the Troll picture drawn
// this way matches them to within 1 colour step in 255 on average:
// - The wiki picture is enlarged 2.1467 times (a tile and its line are 50 wiki pixels, 107.33 on the phone) with
//   smoothing between pixels (bilinear).
// - The brightness setting raises every colour to a power: 255 x (colour / 255) ^ power, the same for red, green and
//   blue (1.548 at the lowest, 1.158 at 50%, 0.736 at the highest). The frame and the lines between the tiles change
//   the same way. The empty space doesn't change: it's always 55,28,0, or 73,46,4 in the Theatre of Blood puzzle
//   (a plain rectangle the game's own script colours that way: .scratch/puzzle-box-cache/findings.md, part 2. Until
//   December 2026 this test drew 55,28,0 there too, and so never saw that the solver couldn't find that empty space).
// - In the wiki picture each tile is 46 x 46 pixels, the first one's top left corner at 19,18, one every 50 pixels.
class PuzzleAllBoxesTest {

    private val shotsDir = File(System.getenv("PUZZLE_SHOTS") ?: "C:\\Users\\Tanis\\Documents\\Androiddev\\puzzle_shots")
    private val pictureDir = File("../tools/puzzle-box/picture_cache")
    private val puzzles by lazy { TileMatcher.readPuzzles(File("src/main/assets/puzzle_tiles.bin").readBytes()) }

    // A background screenshot: its brightness power, and where a wiki line's middle (66.5, 65.5) lands on it
    private class Background(val file: String, val label: String, val power: Double, val lineX: Double, val lineY: Double)

    private val backgrounds = listOf(
        Background("Troll_3.png", "lowest", 1.548, 804.0, 501.25),
        Background("Troll_1.png", "50%", 1.158, 804.0, 501.5),
        Background("Troll_4.png", "highest", 0.736, 804.0, 501.5)
    )

    private companion object {
        const val SCALE = 107.333 / 50.0
        const val EMPTY_COLOUR = (55 shl 16) or (28 shl 8)
        const val EMPTY_COLOUR_TOB = (73 shl 16) or (46 shl 8) or 4   // Theatre of Blood's empty space

        // The empty space's colour in this puzzle
        fun emptyColour(puzzleName: String) = if (puzzleName == "Theatre of Blood") EMPTY_COLOUR_TOB else EMPTY_COLOUR
        // The part of the screen redrawn: the tiles, the lines between them and the frame's inner edge
        const val LEFT = 699; const val RIGHT = 1233; const val TOP = 399; const val BOTTOM = 929
    }

    // A screen as plain pixels, so it can be changed and read quickly
    private class Screen(override val width: Int, override val height: Int, val pixels: IntArray) : LightBoxReader.PixelSource {
        override fun rgb(x: Int, y: Int) = pixels[y * width + x] and 0xFFFFFF
        fun cut(area: Box) = IntArray(area.width * area.height) { i ->
            pixels[(area.top + i / area.width) * width + area.left + i % area.width]
        }
    }

    private fun load(file: File): Screen {
        val image = ImageIO.read(file)
        return Screen(image.width, image.height, image.getRGB(0, 0, image.width, image.height, null, 0, image.width))
    }

    // The wiki picture as red, green, blue numbers (0-255) per pixel
    private class Picture(val width: Int, val height: Int, val rgb: Array<DoubleArray>)

    private fun loadPicture(file: File): Picture {
        val image = ImageIO.read(file)
        return Picture(image.width, image.height, Array(3) { ch ->
            DoubleArray(image.width * image.height) { i ->
                ((image.getRGB(i % image.width, i / image.width) shr (16 - 8 * ch)) and 0xFF).toDouble()
            }
        })
    }

    // The puzzle with its tiles moved to `board` (board[place] = tile), at the background's brightness
    private fun arrange(picture: Picture, board: IntArray, power: Double, emptyColour: Int = EMPTY_COLOUR): Picture {
        val bright = Array(3) { ch -> DoubleArray(picture.rgb[ch].size) { i -> 255.0 * (picture.rgb[ch][i] / 255.0).pow(power) } }
        val out = Array(3) { bright[it].copyOf() }
        for (place in 0 until 25) {
            val tile = board[place]
            val px = 19 + 50 * (place % 5); val py = 18 + 50 * (place / 5)
            val tx = 19 + 50 * (tile % 5); val ty = 18 + 50 * (tile / 5)
            for (dy in 0 until 46) for (dx in 0 until 46) {
                val to = (py + dy) * picture.width + px + dx
                val from = (ty + dy) * picture.width + tx + dx
                for (ch in 0..2) {
                    out[ch][to] = if (tile == TileMatcher.EMPTY) ((emptyColour shr (16 - 8 * ch)) and 0xFF).toDouble()
                    else bright[ch][from]
                }
            }
        }
        return Picture(picture.width, picture.height, out)
    }

    // Draws the arranged puzzle over the background, enlarged with smoothing as the game does
    private fun paint(background: Screen, place: Background, puzzle: Picture): Screen {
        val pixels = background.pixels.copyOf()
        for (y in TOP..BOTTOM) {
            val v = 65.5 + (y + 0.5 - place.lineY) / SCALE - 0.5
            val y0 = floor(v).toInt(); val fy = v - y0
            for (x in LEFT..RIGHT) {
                val u = 66.5 + (x + 0.5 - place.lineX) / SCALE - 0.5
                val x0 = floor(u).toInt(); val fx = u - x0
                var colour = 0xFF shl 24
                for (ch in 0..2) {
                    val c = puzzle.rgb[ch]; val w = puzzle.width
                    val top = c[y0 * w + x0] * (1 - fx) + c[y0 * w + x0 + 1] * fx
                    val under = c[(y0 + 1) * w + x0] * (1 - fx) + c[(y0 + 1) * w + x0 + 1] * fx
                    val value = (top * (1 - fy) + under * fy + 0.5).toInt().coerceIn(0, 255)
                    colour = colour or (value shl (16 - 8 * ch))
                }
                pixels[y * background.width + x] = colour
            }
        }
        return Screen(background.width, background.height, pixels)
    }

    // Shuffles the way the game does (only real slides), then walks the empty space to `emptyAt`
    private fun shuffle(random: Random, slides: Int, emptyAt: Int): IntArray {
        val board = IntArray(25) { it }
        var empty = 24
        fun slide(to: Int) { board[empty] = board[to]; board[to] = TileMatcher.EMPTY; empty = to }
        repeat(slides) {
            val next = listOfNotNull(if (empty >= 5) empty - 5 else null, if (empty < 20) empty + 5 else null,
                if (empty % 5 > 0) empty - 1 else null, if (empty % 5 < 4) empty + 1 else null).random(random)
            slide(next)
        }
        while (empty % 5 != emptyAt % 5) slide(if (empty % 5 < emptyAt % 5) empty + 1 else empty - 1)
        while (empty / 5 != emptyAt / 5) slide(if (empty / 5 < emptyAt / 5) empty + 5 else empty - 5)
        return board
    }

    // Only tiles that are exactly the same in the wiki picture count as the same (none are, in these seven puzzles).
    // Until December 2026 this let tiles through that differed by under 1 colour step on average, which hid any
    // mix-up of the Tree's tiles 10 and 14: they differ in one small corner only, and each is its own piece in the game.
    private fun sameLook(picture: Picture, a: Int, b: Int): Boolean {
        if (a == b) return true
        if (a == TileMatcher.EMPTY || b == TileMatcher.EMPTY) return false
        var sum = 0.0
        for (dy in 0 until 46) for (dx in 0 until 46) for (ch in 0..2) {
            val c = picture.rgb[ch]
            sum += abs(c[(18 + 50 * (a / 5) + dy) * picture.width + 19 + 50 * (a % 5) + dx] -
                c[(18 + 50 * (b / 5) + dy) * picture.width + 19 + 50 * (b % 5) + dx])
        }
        return sum == 0.0
    }

    // The fakes are only worth something if they look like the game: the Troll puzzle, drawn this way with the
    // layout of each screenshot (worked out by eye in PuzzleScreenshotsTest), matches the screenshot itself
    @Test
    fun fakeTrollMatchesTheRealScreenshots() {
        val troll = File(pictureDir, "Troll_puzzle_solved.png")
        assumeTrue(troll.isFile && shotsDir.isDirectory)
        val picture = loadPicture(troll)
        val layout1 = intArrayOf(0, 2, 8, 6, 13, 5, 1, 7, 9, 4, 10, 11, 17, 18, 3, 15, 16, 12, 23, 14, 20, 21, 22, 24, 19)
        val layout2 = intArrayOf(0, 2, 17, 8, 13, 5, 24, 7, 6, 4, 10, 1, 18, 9, 3, 15, 11, 16, 12, 14, 20, 21, 22, 23, 19)
        for (place in backgrounds) {
            val file = File(shotsDir, place.file)
            assertTrue("$file is missing", file.isFile)
            val real = load(file)
            val fake = paint(real, place, arrange(picture, if (place.file == "Troll_1.png") layout1 else layout2, place.power))
            var sum = 0L; var n = 0
            for (y in TOP + 10..BOTTOM - 10) for (x in LEFT + 10..RIGHT - 10) for (shift in intArrayOf(0, 8, 16)) {
                sum += abs(((real.rgb(x, y) shr shift) and 0xFF) - ((fake.rgb(x, y) shr shift) and 0xFF)); n++
            }
            val average = sum.toDouble() / n
            println("${place.file}: the fake differs by ${"%.2f".format(average)} colour steps on average")
            assertEquals("${place.file}: fake looks like the real one", 0.0, average, 1.5)
        }
    }

    // Set PUZZLE_DUMP=<folder> to save the first few screens that went wrong, to look at
    private fun dump(screen: Screen, name: String) {
        val dir = System.getenv("PUZZLE_DUMP")?.let(::File) ?: return
        if (dir.listFiles().orEmpty().size >= 40) return
        val image = java.awt.image.BufferedImage(screen.width, screen.height, java.awt.image.BufferedImage.TYPE_INT_RGB)
        image.setRGB(0, 0, screen.width, screen.height, screen.pixels, 0, screen.width)
        dir.mkdirs()
        ImageIO.write(image, "png", File(dir, "${name.replace(' ', '_').replace("%", "pc")}.png"))
    }

    // Draws the bubble over these pixels: a charcoal disc 94 pixels across with a gold ring (36 dp on the owner's
    // phone), its middle at x, y
    private fun coverWithBubble(pixels: IntArray, width: Int, x: Double, y: Double) {
        val height = pixels.size / width
        val radius = 47.0
        for (py in 0 until height) for (px in 0 until width) {
            val d = kotlin.math.hypot(px + 0.5 - x, py + 0.5 - y)
            if (d > radius) continue
            pixels[py * width + px] = if (d > radius - 6) 0xFFD4A84B.toInt() else 0xFF2A2622.toInt()
        }
    }

    // A scan whose area came out a few pixels off (as it did for Cerberus on the owner's phone, December 2026) still
    // reads every puzzle surely and right, by nudging the area back (TileMatcher.identifyNudged)
    @Test
    fun readsEveryPuzzleWithTheAreaAFewPixelsOff() {
        assumeTrue("no screenshots", shotsDir.isDirectory)
        val shots = backgrounds
        for (s in shots) assertTrue("${s.file} is missing", File(shotsDir, s.file).isFile)
        val pictures = puzzles.associate { it.name to File(pictureDir, it.name.replace(' ', '_') + "_puzzle_solved.png") }
        assumeTrue("no wiki pictures (run tools/puzzle-box/get_test_pictures.py)", pictures.values.all { it.isFile })
        val place = shots.first()
        val background = load(File(shotsDir, place.file))
        val problems = mutableListOf<String>()
        for (puzzle in puzzles) {
            val picture = loadPicture(pictures.getValue(puzzle.name))
            val random = Random(puzzle.name.hashCode() + 1)
            for (n in 0 until 4) {
                val board = shuffle(random, 40, random.nextInt(25))
                val screen = paint(background, place, arrange(picture, board, place.power, emptyColour(puzzle.name)))
                val box = PuzzleFinder.findBox(screen)!!
                val margin = TileMatcher.nudgeMargin(box.width)
                for ((dx, dy) in listOf(4 to 0, 0 to 4, -4 to -4, 3 to -3)) {
                    val wide = Box(box.left + dx - margin, box.top + dy - margin, box.right + dx + margin, box.bottom + dy + margin)
                    val read = TileMatcher.identifyNudged(screen.cut(wide), wide.width, wide.height, margin, puzzles)
                    val match = read?.result
                    when {
                        match == null || match.puzzleName != puzzle.name -> problems += "${puzzle.name} off $dx,$dy: read ${match?.puzzleName}"
                        match.doubt() != null -> problems += "${puzzle.name} off $dx,$dy: refused (${match.doubt()}, ${match.numbers()})"
                        (0 until 25).any { !sameLook(picture, match.board[it], board[it]) } ->
                            problems += "${puzzle.name} off $dx,$dy: tiles read wrong"
                    }
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun readsEveryPuzzleAtEveryBrightness() {
        assumeTrue("no screenshots", shotsDir.isDirectory)
        val shots = backgrounds
        for (s in shots) assertTrue("${s.file} is missing", File(shotsDir, s.file).isFile)
        val pictures = puzzles.associate { it.name to File(pictureDir, it.name.replace(' ', '_') + "_puzzle_solved.png") }
        assumeTrue("no wiki pictures (run tools/puzzle-box/get_test_pictures.py)", pictures.values.all { it.isFile })

        val problems = mutableListOf<String>()
        var screens = 0
        var cleanWorst = 0f; var cleanAverage = 0f; var cleanRatio = Float.MAX_VALUE   // how sure clean readings are
        val coveredMisses = mutableListOf<String>()
        for (place in shots) {
            val background = load(File(shotsDir, place.file))
            // Where the solver finds the real Troll puzzle on this screenshot: the fakes sit in exactly the same place
            val realBox = PuzzleFinder.findBox(background)
            assertNotNull("${place.file}: the real puzzle is found", realBox)
            for (puzzle in puzzles) {
                val picture = loadPicture(pictures.getValue(puzzle.name))
                val random = Random(puzzle.name.hashCode())
                var wrongPuzzle = 0; var wrongTiles = 0; var notFound = 0; var wrongEmpty = 0; var fixed = 0
                var doubted = 0; var coveredWrong = 0; var coveredDoubted = 0; var rereadWrong = 0
                var cornerLowest = Float.MAX_VALUE   // how surely the look-alike tiles' corners tell them apart
                // One board with the empty space in each of the 25 places, plus 5 nearly solved ones (like a re-plan)
                val boards = List(25) { shuffle(random, 300, it) } + List(5) { shuffle(random, 6, random.nextInt(25)) }
                for ((n, board) in boards.withIndex()) {
                    screens++
                    val screen = paint(background, place, arrange(picture, board, place.power, emptyColour(puzzle.name)))
                    val box = PuzzleFinder.findBox(screen)
                    if (box == null || abs(box.left - realBox!!.left) > 3 || abs(box.top - realBox.top) > 3 ||
                        abs(box.right - realBox.right) > 3 || abs(box.bottom - realBox.bottom) > 3) {
                        notFound++; dump(screen, "${puzzle.name}_${place.label}_notfound_$notFound"); continue
                    }
                    val match = TileMatcher.identify(screen.cut(box), box.width, box.height, puzzles)
                    if (match == null || match.puzzleName != puzzle.name) { wrongPuzzle++; continue }
                    if (match.correctedPositions.isNotEmpty()) fixed++
                    // The look-alike tiles (the Castle's 5 and 9, the Tree's 0 and 4, and 10 and 14) are told apart by
                    // the corner where they differ: clearly the right way round (near 1), also with the puzzle found
                    // 3 pixels off, and just as clearly the wrong way round when asked the other way
                    for (pair in puzzle.lookAlikes) {
                        val atA = board.indexOf(pair.a); val atB = board.indexOf(pair.b)
                        for ((dx, dy) in listOf(0 to 0, 3 to -3, -3 to 3)) {
                            val moved = Box(box.left + dx, box.top + dy, box.right + dx, box.bottom + dy)
                            val score = TileMatcher.cornerScore(screen.cut(moved), moved.width, moved.height, atA, atB, pair)
                            cornerLowest = minOf(cornerLowest, score)
                            val least = if (dx == 0) 0.6f else 0.3f
                            if (score < least) problems += "${puzzle.name} at ${place.label}: tiles ${pair.a} and ${pair.b} " +
                                "at $atA and $atB, box moved $dx,$dy: corner score $score"
                            val swapped = TileMatcher.cornerScore(screen.cut(moved), moved.width, moved.height, atB, atA, pair)
                            if (swapped > -least) problems += "${puzzle.name} at ${place.label}: tiles ${pair.a} and ${pair.b} " +
                                "asked the wrong way round, box moved $dx,$dy: corner score $swapped"
                        }
                    }
                    if ((0 until 25).any { !sameLook(picture, match.board[it], board[it]) }) {
                        wrongTiles++
                        if (wrongTiles == 1) problems += "${puzzle.name} at ${place.label}: read ${match.board.toList()}, " +
                            "was ${board.toList()}"
                    }
                    if (PuzzleFinder.emptySpace(screen, box) != board.indexOf(TileMatcher.EMPTY)) {
                        wrongEmpty++; dump(screen, "${puzzle.name}_${place.label}_empty_${board.indexOf(TileMatcher.EMPTY)}")
                    }
                    // A clean screen is never refused
                    cleanWorst = maxOf(cleanWorst, match.worstRatio)
                    cleanAverage = maxOf(cleanAverage, match.difference)
                    cleanRatio = minOf(cleanRatio, match.puzzleRatio)
                    if (match.doubt() != null) {
                        doubted++
                        problems += "${puzzle.name} at ${place.label}: refused (${match.doubt()}, ${match.numbers()})"
                    }
                    if (n >= 6) continue
                    // The bubble over a tile (a dark disc with a gold ring, 94 pixels across as on the owner's phone):
                    // read right, or refused, and only rarely read wrong without saying so (the app hides the bubble
                    // for its pictures, so this stands for anything else over the puzzle)
                    val covered = screen.cut(box)
                    val spot = random.nextInt(25)
                    coverWithBubble(covered, box.width, ((spot % 5) + 0.5) * box.width / 5, ((spot / 5) + 0.5) * box.height / 5)
                    val coveredMatch = TileMatcher.identify(covered, box.width, box.height, puzzles)
                    val coveredRight = coveredMatch != null && coveredMatch.puzzleName == puzzle.name &&
                        (0 until 25).all { sameLook(picture, coveredMatch.board[it], board[it]) }
                    if (coveredMatch?.doubt() != null) coveredDoubted++
                    else if (!coveredRight) {
                        coveredWrong++
                        coveredMisses += "${puzzle.name} at ${place.label}: bubble over place $spot read wrong without " +
                            "doubt (${coveredMatch?.numbers()})"
                    }
                    // A re-read while guiding: two moves off the plan, and only the places that changed are read
                    // again, among the tiles that were there (the rest keep the tiles of the known board)
                    val after = board.copyOf()
                    repeat(2) {
                        val empty = after.indexOf(TileMatcher.EMPTY)
                        val next = listOfNotNull(if (empty >= 5) empty - 5 else null, if (empty < 20) empty + 5 else null,
                            if (empty % 5 > 0) empty - 1 else null, if (empty % 5 < 4) empty + 1 else null).random(random)
                        after[empty] = after[next]; after[next] = TileMatcher.EMPTY
                    }
                    val free = (0 until 25).filter { after[it] != board[it] }.toSet()
                    val again = paint(background, place, arrange(picture, after, place.power, emptyColour(puzzle.name)))
                    val reread = TileMatcher.identify(again.cut(box), box.width, box.height, puzzles.filter { it.name == puzzle.name },
                        known = board, free = free)
                    if (reread == null || reread.doubt() != null || (0 until 25).any { !sameLook(picture, reread.board[it], after[it]) }) {
                        rereadWrong++
                        problems += "${puzzle.name} at ${place.label}: re-read of $free gave ${reread?.board?.toList()} " +
                            "(${reread?.doubt()}), was ${after.toList()}"
                    }
                }
                val summary = "${puzzle.name} at ${place.label} brightness: ${boards.size} boards, not found $notFound, " +
                    "wrong puzzle $wrongPuzzle, wrong tiles $wrongTiles, empty space missed $wrongEmpty, refused $doubted " +
                    "(fixed by the solvable check: $fixed); bubble over a tile: refused $coveredDoubted of 6, " +
                    "wrong $coveredWrong; re-reads wrong $rereadWrong of 6" +
                    if (puzzle.lookAlikes.isEmpty()) "" else "; look-alike corners at least %.2f".format(cornerLowest)
                println(summary)
                if (notFound + wrongPuzzle + wrongTiles + wrongEmpty > 0) problems += summary
            }
        }
        println("$screens fake screens checked. On clean screens: average at most %.2f, next puzzle at least %.2fx, worst tile at most %.2fx"
            .format(cleanAverage, cleanRatio, cleanWorst))
        coveredMisses.forEach { println(it) }
        // (1 of 126 in November 2026: a worst tile of 5.5 times the middle, inside what clean screens reach)
        if (coveredMisses.size > 2) problems += "${coveredMisses.size} covered screens read wrong without doubt"
        assertEquals(problems.joinToString("\n"), 0, problems.size)
    }
}
