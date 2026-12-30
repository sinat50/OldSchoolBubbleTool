package com.sinat.osrsbubbletool

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Path of Scabaras: works out where you stand on the path and which puzzle is in front of you, from pictures of the screen.
// Nothing here is Android, so it's tested on the PC with screenshots and recordings (ScabarasReaderTest).
//
// The four puzzles before the matching one stand in different rooms each raid, so a puzzle is told by what's on its floor. Where that
// floor is on screen follows from three things: the game's compass (which way the camera faces), the path's own plan (PLAN, from the
// game's files) and the game's camera, which always looks at you from the same distance. Every spot you could stand on is tried at every
// zoom, and the one whose floors, walls and dark places look most like the picture wins (as HetReader does for the Path of Het).
object ScabarasReader {

    enum class Puzzle { LIGHT, ADDITION, SEQUENCE, OBELISK, MATCHING }

    // The game's camera: the spot it looks at, which is you (`x` east, `y` north, in squares of the plan), how big a square is drawn there
    // (`zoom`: times BASE_SCALE), which way it faces (`turn`, an angle: 0 = east) and how steeply it looks down (`tilt`: the angle's sine)
    class Camera(val x: Float, val y: Float, val zoom: Float, val turn: Float, val tilt: Float = STEEPEST) {
        override fun toString() = "%.1f,%.1f zoom %.2f turn %.0f tilt %.2f".format(x, y, zoom, Math.toDegrees(turn.toDouble()), tilt)
    }

    // What one look made out. `fit`: how well the plan fits the picture there (1 = everywhere). `puzzle`: the one you're at, or null.
    class Look(val camera: Camera, val fit: Float, val puzzle: Puzzle?, val sure: Float = 0f, val note: String = "") {
        override fun toString() = "$camera fit %.2f $note".format(fit)
    }

    // What a look needs from the ones before it (Memory.lookFrom): where the compass was, the last look that found you, which way the camera
    // faced then (as the compass read), the symbols the matching tiles could show, and how many looks in a row have found no puzzle
    class From(val dial: HetReader.Dial?, val last: Look?, val facing: Float, val allowed: List<ToaPuzzles.Symbol>, val lost: Int = 0)

    // What one look saw, for Memory.add. `look`: null if you can't be found on the path. Then what shows of the puzzle you're at: its plates,
    // tiles, symbols or obelisks (`marks`: 1 lit or risen, 0 not, -1 can't be seen), or the matching boards.
    class Seen(val dial: HetReader.Dial?, val look: Look?, val facing: Float, val marks: IntArray? = null,
               val boards: ToaReader.MatchBoards? = null, val tiles: List<ToaReader.MatchTile>? = null, val screenWidth: Int = 0)

    // One look at a picture, on any thread. `skip`: the app's own windows, left out. `turn`: which way the camera faces, if it's known already (the
    // tests' videos, whose compass is too smeared to read), else it's read from the compass.
    fun look(px: LightBoxReader.PixelSource, skip: ToaReader.Skip, from: From, turn: Float? = null): Seen {
        val dial = if (turn == null) HetReader.findDial(px, from.dial) ?: from.dial else from.dial
        val facing = turn ?: dial?.turn ?: from.last?.camera?.turn ?: return Seen(null, null, 0f)
        val pic = Picture(px, skip)
        // Mostly nothing has moved since the last look, or you've only taken a few steps: both much quicker than looking everywhere
        val look = from.last?.let { l -> if (stillThere(pic, l, facing - from.facing)) l else find(pic, facing, l.camera.tilt, l.camera)?.takeIf { it.puzzle != null } }
            ?: if (worthALook(pic)) find(pic, facing, TILTS[from.lost % TILTS.size], null) else null
        fun seen(marks: IntArray? = null) = Seen(dial, look, facing, marks)
        return when (look?.puzzle) {
            Puzzle.LIGHT -> seen(plates(pic, look.camera, LIGHT_SQUARES))
            Puzzle.SEQUENCE -> seen(plates(pic, look.camera, SEQUENCE_SQUARES))
            Puzzle.ADDITION -> seen(plates(pic, look.camera, ADDITION_SQUARES, SYMBOL_PALE))
            Puzzle.OBELISK -> seen(obelisks(pic, look.camera))
            Puzzle.MATCHING -> {
                val boards = boards(look.camera, px)
                Seen(dial, look, facing, null, boards, ToaReader.readMatchTiles(pic.middle, boards, pic.skip, from.allowed), px.width)
            }
            null -> seen()
        }
    }

    // What the looks have made out so far, look by look: where you stand, the puzzle you're at, and what's known of it. Used on one thread (the
    // app's main one); only `look` runs beside it.
    class Memory {
        private var dial: HetReader.Dial? = null
        private var lastLook: Look? = null      // the last look that found you
        private var lastFacing = 0f             // ...and which way the camera faced then, as the compass read
        // the puzzle you're at, or were at last: what's remembered below is of this one
        var puzzle: Puzzle? = null
            private set
        // goes up when what was known has been forgotten, for another puzzle or another raid (so the page can clear what it copied)
        var fresh = 0
            private set
        private var lastFound = 0L              // when a look last found a puzzle
        private var lost = 0                    // looks in a row that found no puzzle
        private var next: Puzzle? = null        // another one the last look showed: it counts once a second look in a row does...
        private var starting = false            // ...or at once, when it's the first one since Watch started

        // The light puzzle's plates, numbered as in ToaPuzzles: 1 lit, 0 not, -1 not known
        val lights = IntArray(8) { -1 }

        // The sequence puzzle's tiles in the order they flashed, numbered as in ToaPuzzles.SEQUENCE_CELLS
        val sequence = ArrayList<Int>()
        private val nextSequence = ArrayList<Int>()     // the flashes seen since, if the button was pressed again
        private var flashing = -1                       // the tile that glowed on the last look
        private var lastFlash = 0L

        // The matching puzzle's boards: tiles 0-8 on the north board, 9-17 on the south, row by row with east at the top and north on the left
        val matching = ToaReader.MatchMemory()

        // The obelisks: 1 lit, 0 not, -1 can't be seen. 0 to 2 along the south side from the west, 3 to 5 along the north side.
        val obelisks = IntArray(6) { -1 }
        // ...and the order to hit them in, as far as it's known for certain
        val obeliskOrder = ArrayList<Int>()
        private val hits = ArrayList<Int>()
        private var hitsSure = true
        private var fromDark = false                    // these hits started from a look that saw none of them lit
        private val darkAt = LongArray(6) { NEVER }     // when each was last seen dark

        // The addition puzzle's symbols you've stepped on, numbered as in ToaPuzzles.ADDITION_GRID
        val stepped = HashSet<Int>()

        // Watch is starting: where you were last is no help any more. What's known of the puzzle stays (Watch can be stopped and started half way),
        // but the matching boards tell for themselves when it's a new raid. (`found`: the raid's look that has just found you at a puzzle, if that's how
        // it starts: then the first look goes on from there. Its marks don't count: they're read again.)
        fun startWatch(now: Long, found: Seen? = null) {
            lastLook = found?.look; lastFacing = found?.facing ?: 0f; dial = found?.dial ?: dial
            lost = 0; next = null; starting = true; flashing = -1; matching.startWatch(now)
        }

        fun lookFrom() = From(dial, lastLook, lastFacing, matching.allowed, lost)

        // One look, read and added (for the tests)
        fun look(px: LightBoxReader.PixelSource, skip: ToaReader.Skip, now: Long, turn: Float? = null): Look? =
            look(px, skip, lookFrom(), turn).let { add(it, now); it.look }

        // Adds what a look saw, at this time (milliseconds, any clock)
        fun add(seen: Seen, now: Long) {
            dial = seen.dial
            if (seen.look?.puzzle == null) lost++ else lost = 0
            val look = seen.look ?: return
            lastLook = look
            lastFacing = seen.facing
            if (look.puzzle == null) return
            // (this long without a puzzle in sight: it's another raid, and everything is different)
            if (puzzle != null && now - lastFound > NEW_RAID_MS) { forget(); fresh++ }
            lastFound = now
            // (what's known is kept by puzzle, not by room: the rooms look alike, and each puzzle is in only one of them)
            if (look.puzzle != puzzle) {
                val again = look.puzzle == next
                next = look.puzzle
                // (what's there before the first puzzle was tapped in by hand, so it stays)
                if (puzzle != null) { if (!again && !starting) return; forget(); fresh++ }
                puzzle = look.puzzle
            }
            next = null
            starting = false
            val marks = seen.marks
            when (look.puzzle) {
                Puzzle.LIGHT -> marks?.let { addLights(it) }
                Puzzle.SEQUENCE -> marks?.let { addFlash(it, now) }
                Puzzle.OBELISK -> marks?.let { addObelisks(it, now) }
                Puzzle.ADDITION -> marks?.let {
                    // (each symbol rises, pale, once you've stepped on it. One hidden behind you keeps what was known.)
                    for (i in it.indices) if (it[i] == 1) stepped.add(i) else if (it[i] == 0) stepped.remove(i)
                    // (once the sum is right they all rise)
                    if (it.count { v -> v == 1 } >= ALL_RISEN && it.none { v -> v == 0 }) stepped.addAll(it.indices)
                }
                Puzzle.MATCHING -> if (seen.tiles != null && seen.boards != null) matching.merge(seen.tiles, seen.boards, seen.screenWidth, now)
            }
        }

        // Forgets what's known of the puzzle
        fun forget() {
            lights.fill(-1)
            sequence.clear(); nextSequence.clear(); flashing = -1
            matching.clear()
            obelisks.fill(-1); obeliskOrder.clear(); hits.clear(); hitsSure = true; fromDark = false; darkAt.fill(NEVER)
            stepped.clear()
        }

        // Adds what a look saw of the obelisks. Each right hit lights one more, a wrong one puts them all out, and the order never changes. `hits` =
        // the ones lit since they were last out, in the order they lit. Only what's certain goes in the order: with one hidden (or two lit
        // between two looks) nobody can say which was hit first, so nothing is added until they've all gone out again. One that lights out of the
        // order known says it's another raid's: it starts again from the hits just seen.
        private fun addObelisks(seen: IntArray, now: Long) {
            if (hits.any { seen[it] == 0 }) { hits.clear(); hitsSure = true; fromDark = false; for (i in 0 until 6) { obelisks[i] = 0; darkAt[i] = now } }
            if (hits.isEmpty() && seen.none { it == 1 }) fromDark = true
            val new = (0 until 6).filter { seen[it] == 1 && it !in hits }
            if (new.isNotEmpty()) {
                // (one that's hidden now but was dark a moment ago can't have been lit meanwhile: a hit takes longer)
                if (new.size > 1 || (0 until 6).any { seen[it] < 0 && it !in hits && now - darkAt[it] > HIT_MS }) hitsSure = false
                hits.addAll(new)
                if (hitsSure) {
                    if (hits.size > obeliskOrder.size) obeliskOrder.add(new[0])
                    // (only if they were all seen dark first: else one was misread as dark for a moment, and the order still holds)
                    else if (obeliskOrder[hits.size - 1] != new[0]) { if (fromDark) { obeliskOrder.clear(); obeliskOrder.addAll(hits) } else hitsSure = false }
                }
            }
            for (i in 0 until 6) if (seen[i] >= 0) { obelisks[i] = seen[i]; if (seen[i] == 0) darkAt[i] = now }
        }

        // Adds the tile that's glowing, if just one is (they all do once the puzzle is solved). An order already seen in full only makes way for
        // a new one once two of its flashes have been seen, so one odd look can't wipe it.
        private fun addFlash(seen: IntArray, now: Long) {
            val lit = seen.indices.singleOrNull { seen[it] == 1 }?.takeIf { seen.count { t -> t == 0 } >= TILES_DOWN } ?: -1
            val before = flashing
            flashing = lit
            if (lit < 0 || lit == before) return
            if (now - lastFlash > NEW_SERIES_MS) nextSequence.clear()
            lastFlash = now
            nextSequence.add(lit)
            if (sequence.size < ToaPuzzles.SEQUENCE_LENGTH || nextSequence.size >= 2) { sequence.clear(); sequence.addAll(nextSequence) }
            if (nextSequence.size >= ToaPuzzles.SEQUENCE_LENGTH) nextSequence.clear()
        }

        // Adds what a look saw of the plates (-1: something's in front of it). When some have changed, you've stepped on a plate, which switches it
        // and the two beside it: that says what the ones that couldn't be seen did.
        private fun addLights(seen: IntArray) {
            val changed = (0 until 8).filter { seen[it] >= 0 && lights[it] >= 0 && seen[it] != lights[it] }.toSet()
            if (changed.isNotEmpty()) {
                val steps = (0 until 8).filter { p -> (0 until 8).all { seen[it] < 0 || lights[it] < 0 || (it in changed) == switches(p, it) } }
                for (i in 0 until 8) if (seen[i] < 0 && lights[i] >= 0) {
                    val did = steps.map { switches(it, i) }.distinct()
                    lights[i] = if (did.size != 1) -1 else if (did[0]) 1 - lights[i] else lights[i]
                }
            }
            for (i in 0 until 8) if (seen[i] >= 0) lights[i] = seen[i]
        }
        private fun switches(step: Int, plate: Int) = ToaPuzzles.lightEffect(1 shl step) shr plate and 1 == 1
    }

    // ---------------- The path's plan ----------------

    // From the game's own files (map region 55,82; .scratch/toa-helper/cache/square.py), north at the top, one letter a square:
    // . floor, t a puzzle's tiled floor, s stairs and doorways, # a wall (its blue top, WALL_UP squares up), % one further out (its top is blue or
    // nearly black), b the blue slabs beside the stairs, blank = dark (pits and gaps)
    private val PLAN = arrayOf(
        "%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%",
        "%%%%##################%#####%%%%%%#####%##################%%%%%%",
        "%%%##      #######    %    ########    %    ##################%%",
        "%%##  ....         ..   ..   ######      .. ##          ######%%",
        "%##  ........bb....ttttttt   bbb    ttttttt #bb.ttttttt.    ##%%",
        "##  .........bb....ttttttt....bb....ttttttt bbb.ttttttt..   ##%%",
        "#  .........sss....ttttttt...sss....ttttttt.sss.ttttttt...  ##%%",
        "# ..........sss....ttttttt...sss....ttttttt.sss.ttttttt.... ##%%",
        "# ..........sss....ttttttt...sss....ttttttt.sss.ttttttt.... %%%%",
        "# ...........bb....ttttttt....bb....ttttttt bbb.ttttttt.... %%%%",
        "# ...........bb....ttttttt   bbb    ttttttt #bb.ttttttt....    %",
        "% .........        ... ... %%%%%%%%         ##  ..     .....   %",
        "% .....   . %%%%%%    %    %%%%%%%%          #  ....   ........%",
        "% .....   . #%%%%%%%%%%%%%%%%%%%%%%          ## ....   ........%",
        "% .....   . %%%%%%    %    %%%%%%%%         ##  ....   ........%",
        "% .........        ... ... %%%%%%%%         ##  ..     .....   %",
        "# ...........bb....ttttttt   bbb    ttttttt #bb.ttttttt....    %",
        "# ...........bb....ttttttt....bb....ttttttt bbb.ttttttt.... %%%%",
        "# ..........sss....ttttttt...sss....ttttttt.sss.ttttttt.... %%%%",
        "# ..........sss....ttttttt...sss....ttttttt.sss.ttttttt.... ##%%",
        "#  .........sss....ttttttt...sss....ttttttt.sss.ttttttt...  ##%%",
        "##  .........bb....ttttttt....bb....ttttttt bbb.ttttttt..   ##%%",
        "%##  ........bb....ttttttt   bbb    ttttttt #bb.ttttttt.    ##%%",
        "%%##  ....              .. ########      .. ##          ######%%",
        "%%%##      #####      %    ########    %    #####  ###########%%",
        "%%%%##################%#####%%%%%%#####%##################%%%%%%",
        "%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%%")
    private const val NORTH = 45            // the top row's y
    private const val SIZE = 64
    private const val WALL_UP = 2f
    private const val FLOOR = 1             // what a square of the plan should look like
    private const val WALL = 2
    private const val DARK = 3
    private const val STAIRS = 4            // (could look like anything)
    private const val FAR_WALL = 5
    private const val SLAB = 6
    private const val TILES = 7
    private val plan = ByteArray(SIZE * SIZE) { s ->
        val row = NORTH - s % SIZE
        (if (row !in PLAN.indices) FAR_WALL else when (PLAN[row][s / SIZE]) { '#' -> WALL; '%' -> FAR_WALL; ' ' -> DARK; 's' -> STAIRS; 'b' -> SLAB; 't' -> TILES; else -> FLOOR }).toByte()
    }
    private fun planAt(x: Int, y: Int): Int = if (x in 0 until SIZE && y in 0 until SIZE) plan[x * SIZE + y].toInt() else FAR_WALL
    private fun isGround(k: Int) = k == FLOOR || k == TILES || k == STAIRS
    private fun isWall(k: Int) = k == WALL || k == FAR_WALL

    // Each set of rooms lies lower than the one before: the ground's height in squares, going down the stairs between them
    private fun ground(x: Float): Float =
        7.5f - 1.875f * ((x - 13) / 2).coerceIn(0f, 1f) - 1.875f * ((x - 30) / 2).coerceIn(0f, 1f) - 1.875f * ((x - 45) / 2).coerceIn(0f, 1f)

    // The puzzles' floors, 7x7 squares each: their south-west squares. The last two are the matching puzzle's boards.
    private val FLOORS = arrayOf(19 to 35, 19 to 23, 36 to 35, 36 to 23, 48 to 35, 48 to 23)
    private const val FLOOR_SIZE = 7

    // The floor of the room this spot is in, or -1 (the hall before them, or between two rooms)
    private fun roomAt(x: Float, y: Float): Int = when {
        x < 12.4f -> -1       // (the barrier at the top of the stairs)
        x < 30 -> if (y > 32) 0 else 1
        x < 45 -> if (y > 32) 2 else 3
        else -> 4
    }

    // ---------------- The picture, sorted ----------------

    private const val STEEPEST = 0.9226f        // the steepest the camera looks down: 67.3 degrees (its sine)
    private const val AWAY = 17.08f             // how far the camera is from you, in squares
    private const val BASE_SCALE = 35.5f        // a square at the spot you stand on, zoom 1, on a screen 1080 pixels tall
    private const val STEP = 4                  // the search looks at every 4th pixel each way

    // The puzzles' tiles are a touch redder than the sandy ground round them: their green is less than this many thousandths of their red
    // (0.88-0.91 on the tiles, 0.92-0.96 on the ground, in seven screenshots)
    private const val TILE_TINT = 912
    private const val TILE_BLUE = 92            // (and their blue is less than this many hundredths of their green)

    // One look's picture, and what kind of thing every 4th pixel shows: FLOOR (sandy), TILES (a puzzle's floor), WALL (blue), DARK, or 0 (anything else).
    // (The game's buttons down the right side and along the top are left out.)
    private class Picture(val px: LightBoxReader.PixelSource, windows: ToaReader.Skip) {
        // what's not the game's scene: the app's own windows, and the game's minimap and the round buttons beside it (which can pass for a
        // glowing tile or a symbol)
        val skip = ToaReader.Skip { x, y -> x > px.width * 0.75f && y < px.height * 0.38f || windows.at(x, y) }
        val w = px.width / STEP; val h = px.height / STEP
        val scale = BASE_SCALE * px.height / 1080f
        private val tone = tone(px, skip)
        private val memory = working.get()!!
        val marked = memory.marked
        val light = memory.light
        val worthDark = memory.worthDark
        private val top = px.height * 0.05f; private val right = px.width * 0.93f
        private val kinds by lazy(LazyThreadSafetyMode.NONE) { memory.kinds(w * h) }

        // what kind of thing this one is (row * w + column). Sorted when it's first asked about: near where you were last, only a small part is.
        fun kind(at: Int): Int {
            val known = kinds[at].toInt()
            if (known != UNSORTED) return known
            val x = at % w * STEP; val y = at / w * STEP
            val kind = if (y < top || x > right || skip.at(x, y)) 0 else kindOf(toned(px.rgb(x, y)))
            kinds[at] = kind.toByte()
            return kind
        }

        // What a point of the screen shows: AS_YELLOW, how light it is (AS_LIGHT and up), purple stone (AS_STONE and up), or AS_UNSEEN (off the screen, or
        // under the app's windows)
        fun show(x: Float, y: Float): Int {
            val ix = x.toInt(); val iy = y.toInt()
            if (x < 0 || y < 0 || ix >= width || iy >= height) return AS_UNSEEN
            val at = iy * width + ix
            val known = shown[at].toInt() and 0xFF
            return if (known != 0) known else sort(ix, iy).also { shown[at] = it.toByte() }
        }
        // What each pixel of the screen turned out to be, once it's been asked about (0: not yet). Lining the camera up asks about the same ones
        // dozens of times, and this is far quicker than sorting their colours again.
        private val width = px.width; private val height = px.height
        private val shown = memory.shown(width * height)
        private fun sort(x: Int, y: Int): Int {
            if (skip.at(x, y)) return AS_UNSEEN
            val c = toned(px.rgb(x, y))
            val r = c shr 16 and 0xFF; val g = c shr 8 and 0xFF; val b = c and 0xFF
            val light = (3 * r + 6 * g + b) / 10
            return if (r > 90 && g * 100 > r * 62 && g * 100 < r * 94 && b * 100 < r * 60) AS_YELLOW
                else if (r in 40..110 && g * 100 in r * 68..r * 86 && b * 100 >= g * 88) AS_STONE + (light - STONE_LEAST).coerceIn(0, 255 - AS_STONE)
                else AS_LIGHT + minOf(light, LIGHTEST)
        }

        // the whole picture as at the middle brightness setting
        val middle = object : LightBoxReader.PixelSource {
            override val width = px.width
            override val height = px.height
            override fun rgb(x: Int, y: Int) = toned(px.rgb(x, y))
        }

        // the colour at a point of the screen, as at the middle brightness setting, or -1 (not in sight)
        fun colour(x: Float, y: Float): Int {
            val ix = x.toInt(); val iy = y.toInt()
            return if (x < 0 || y < 0 || ix >= px.width || iy >= px.height || skip.at(ix, iy)) -1 else toned(px.rgb(ix, iy))
        }
        private fun toned(c: Int) = (tone[c shr 16 and 0xFF] shl 16) or (tone[c shr 8 and 0xFF] shl 8) or tone[c and 0xFF]

        fun kindOf(c: Int): Int {
            val r = c shr 16 and 0xFF; val g = c shr 8 and 0xFF; val b = c and 0xFF
            return when {
                r + g + b < 66 -> DARK
                b >= r + 4 && b * 100 >= r * 108 -> WALL
                r in 46..190 && r > b + 10 && g * 10 > r * 8 -> if (g * 1000 < r * TILE_TINT) TILES else FLOOR
                else -> 0
            }
        }
    }

    private const val UNSORTED = -1

    // What Picture.show says of a pixel, in one byte: it can't be seen, it's yellow, how light it is (nothing cares how much lighter than LIGHTEST: the
    // floors are about 90), or it's the purple stone behind plates and symbols, and how light that is
    private const val AS_UNSEEN = 1
    private const val AS_YELLOW = 2
    private const val AS_LIGHT = 3
    private const val LIGHTEST = 160
    private const val AS_STONE = AS_LIGHT + LIGHTEST + 1
    private const val STONE_LEAST = 24
    private fun lightOf(show: Int) = if (show >= AS_STONE) show - AS_STONE + STONE_LEAST else show - AS_LIGHT

    // How much each of those counts as a mark, 0 to 1: yellow does, and nothing else...
    private val WORTH_YELLOW = FloatArray(256) { if (it == AS_YELLOW) 1f else 0f }
    // ...or the purple stone too (it fills the marks' squares, so it lines the camera up sharply)...
    private val WORTH_PURPLE = FloatArray(256) { if (it == AS_YELLOW || it >= AS_STONE) 1f else 0f }
    // ...or, for the matching boards, whatever is darker than the floor usually is
    private fun worthDark(usual: Int, into: FloatArray) {
        for (show in into.indices) into[show] = if (show == AS_YELLOW) 1f else if (show < AS_LIGHT) 0f else ((usual - lightOf(show)) * 4f / usual).coerceIn(0f, 1f)
    }

    // The memory a look works in, used again for the next one (about 3 MB, so a new one for every look would be a lot to clear away). Each thread has
    // its own, and Watch's thread is gone once it stops.
    private class Working {
        val marked = FloatArray(SQUARES)
        val light = IntArray(256)
        val worthDark = Array(2) { FloatArray(256) }        // (one for each matching board)
        private var kinds = ByteArray(0)
        private var shown = ByteArray(0)
        fun kinds(size: Int): ByteArray { if (kinds.size != size) kinds = ByteArray(size); kinds.fill(UNSORTED.toByte()); return kinds }
        fun shown(size: Int): ByteArray { if (shown.size != size) shown = ByteArray(size) else shown.fill(0); return shown }
    }
    private val working = ThreadLocal.withInitial { Working() }

    // The game's brightness setting bends every colour along one curve (see HetReader.brightnessCurve). Here it's found from the ground: sandy or
    // tiled, in the light or in the shade, its blue is always 0.755 of its red at the middle setting (0.74-0.77 in the owner's screenshots). A
    // table: colour in -> colour as at the middle setting.
    private fun tone(px: LightBoxReader.PixelSource, skip: ToaReader.Skip): IntArray {
        val count = IntArray(1001); var n = 0
        for (y in px.height / 10 until px.height * 9 / 10 step 8) for (x in px.width / 4 until px.width * 72 / 100 step 8) {
            if (skip.at(x, y)) continue
            val c = px.rgb(x, y)
            val r = c shr 16 and 0xFF; val g = c shr 8 and 0xFF; val b = c and 0xFF
            if (r > 40 && r > b + 5 && g <= r && g * 100 > r * 78 && b * 100 > r * 50) { count[b * 1000 / r]++; n++ }
        }
        var middle = 0; var seen = 0
        while (middle < 1000 && seen + count[middle] <= n / 2) { seen += count[middle]; middle++ }
        val power = if (n < 300 || middle !in 500..950) 1.0 else ln(GROUND_BLUE) / ln(middle / 1000.0)
        return IntArray(256) { v -> if (abs(power - 1) < 0.08) v else (255 * (v / 255.0).pow(power)).roundToInt().coerceIn(0, 255) }
    }
    private const val GROUND_BLUE = 0.755

    // Where points of the path fall on the screen for one camera, x and y in pixels
    private class Projection(val g: Camera, scale: Float, w: Int, h: Int) {
        private val fx = cos(g.turn); private val fy = sin(g.turn)
        private val flat = sqrt(1 - g.tilt * g.tilt)
        private val size = scale * g.zoom
        private val cx = w / 2f; private val cy = h / 2f
        private val here = ground(g.x)
        var x = 0f
            private set
        var y = 0f
            private set

        // the point x, y (squares), `up` squares above the ground there
        fun at(px: Float, py: Float, up: Float = 0f): Projection {
            val dx = px - g.x; val dy = py - g.y
            val f = dx * fx + dy * fy; val r = dx * fy - dy * fx
            val z = ground(px) + up - here
            val d = maxOf(1 + (flat * f - g.tilt * z) / AWAY, 0.05f)
            x = cx + size * r / d
            y = cy - size * (g.tilt * f + flat * z) / d
            return this
        }
    }

    // ---------------- What's on a floor ----------------

    // A floor is looked at in FINE x FINE points a square, reaching MARGIN squares past it all round
    private const val FINE = 8
    private const val MARGIN = 1
    private const val ACROSS = (FLOOR_SIZE + 2 * MARGIN) * FINE
    private const val SQUARES = FLOOR_SIZE * FLOOR_SIZE

    // The squares (from the floor's south-west one, x * 7 + y) where each puzzle has something yellow
    private val MARKS = mapOf(
        Puzzle.LIGHT to marks { x, y -> x % 2 == 1 && y % 2 == 1 && (x != 3 || y != 3) },
        Puzzle.SEQUENCE to marks { x, y -> x in 1..5 && y in 1..5 && (x + y) % 2 == 0 && abs(x - 3) + abs(y - 3) <= 2 },
        Puzzle.ADDITION to marks { x, y -> x in 1..5 && y in 1..5 },
        // the obelisks' gold feet: three along the north side and three along the south
        Puzzle.OBELISK to marks { x, y -> x % 2 == 1 && (y == 0 || y == 6) })
    // (and where the matching boards have their tiles: yellow, or a darker grey than the floor)
    private val BOARD = marks { x, y -> x % 2 == 1 && y % 2 == 1 }
    private fun marks(at: (Int, Int) -> Boolean) = BooleanArray(SQUARES) { at(it / FLOOR_SIZE, it % FLOOR_SIZE) }

    // The puzzle on a floor, how surely (0 to 1), and how far off the camera's guess its squares are
    private class Contents(val puzzle: Puzzle, val sure: Float, val moveX: Float, val moveY: Float) {
        override fun toString() = "$puzzle %.2f moved %.2f,%.2f".format(sure, moveX, moveY)
    }
    private const val MOVE_COSTS = 0.3f         // (a floor a whole square off its place is this much less sure)
    private const val SURE = 0.62f              // a puzzle less sure than this isn't named...
    private const val SURE_BOARD = 0.5f         // ...or this for the matching boards, whose grey tiles stand out less

    private fun contents(pic: Picture, g: Camera): Contents? {
        val room = roomAt(g.x, g.y)
        if (room < 0) return null
        val floors = if (room < 4) listOf(FloorPoints(pic, g, room, WORTH_YELLOW)) else listOf(4, 5).map { FloorPoints(pic, g, it, darkOn(pic, g, it, FINE, MARGIN)) }
        var best: Contents? = null
        val marked = FloatArray(SQUARES)
        for (mx in -FINE..FINE step 2) for (my in -FINE..FINE step 2) {
            val cost = MOVE_COSTS * (mx * mx + my * my) / (FINE * FINE)
            fun offer(puzzle: Puzzle, sure: Float) {
                if (sure > (best?.sure ?: 0f)) best = Contents(puzzle, sure, mx / FINE.toFloat(), my / FINE.toFloat())
            }
            // (at the matching boards the clearer of the two: the game's side panel may be over the other)
            for (floor in floors) {
                floor.marked(mx, my, marked)
                if (room >= 4) alike(marked, BOARD, all = false)?.let { offer(Puzzle.MATCHING, it - cost) }
                else for ((puzzle, marks) in MARKS) alike(marked, marks, all = puzzle != Puzzle.OBELISK)?.let { offer(puzzle, it - cost) }
            }
        }
        if (room < 4 && (best?.sure ?: 0f) < BY_STONE && stones(pic, g) >= ENOUGH_STONES) return Contents(Puzzle.OBELISK, BY_STONE, 0f, 0f)
        return best
    }
    // The obelisks can also be told by their stone alone (their gold feet are easily hidden): this many of the six in plain sight, and how sure
    // that is
    private const val ENOUGH_STONES = 4
    private const val BY_STONE = 0.8f
    private fun stones(pic: Picture, g: Camera, least: Int = SOLID) = IntArray(6).also { obelisks(pic, g, it) }.count { it >= least }
    private const val SOME_STONE = 10
    private const val SOLID = 25                // (of 63 points: an obelisk in plain sight has 40 to 63)

    // How surely this puzzle is there, just where the camera says its floor is
    private fun sureOf(pic: Picture, g: Camera, puzzle: Puzzle): Float {
        val room = roomAt(g.x, g.y)
        if (room < 0 || (room >= 4) != (puzzle == Puzzle.MATCHING)) return 0f
        if (room >= 4) return (4..5).maxOf { alike(quickMarks(pic, g, it, darkOn(pic, g, it)), BOARD, all = false) ?: 0f }
        val sure = alike(quickMarks(pic, g, room, WORTH_YELLOW), MARKS.getValue(puzzle), all = puzzle != Puzzle.OBELISK) ?: 0f
        if (puzzle == Puzzle.OBELISK) return if (sure < BY_STONE && stones(pic, g) >= ENOUGH_STONES) BY_STONE else sure
        // (the purple stone behind the marks says it as well as the marks do, as long as they're there too)
        return if (sure < HALF_SURE) sure else maxOf(sure, linedUp(pic, g, puzzle))
    }
    private const val HALF_SURE = 0.45f

    // How much of each square of a floor is marked, 0 to 1, or -1 where too little of it is in sight (`worth`: what counts as marked). From
    // QUICK x QUICK points a square, or CLOSELY x CLOSELY. The answer is only good until the next time it's asked.
    private fun quickMarks(pic: Picture, g: Camera, floor: Int, worth: FloatArray, fine: Boolean = false): FloatArray {
        val (x0, y0) = FLOORS[floor]
        val each = if (fine) CLOSELY else QUICK         // so many points across a square
        val marked = pic.marked
        // (Projection's sums, written out: a floor is level, so along a row of points everything goes up by the same amount each time. This runs about
        // a hundred times while a look lines the camera up.)
        val fx = cos(g.turn); val fy = sin(g.turn)
        val flat = sqrt(1 - g.tilt * g.tilt)
        val z = ground(x0 + FLOOR_SIZE / 2f) - ground(g.x)
        val size = pic.scale * g.zoom
        val cx = pic.px.width / 2f; val cy = pic.px.height / 2f
        val step = 1f / each
        val f0 = (x0 + step / 2 - g.x) * fx + (y0 + step / 2 - g.y) * fy; val r0 = (x0 + step / 2 - g.x) * fy - (y0 + step / 2 - g.y) * fx
        val d0 = 1 - g.tilt * z / AWAY
        for (s in 0 until SQUARES) {
            var sum = 0f; var all = 0
            val a0 = s / FLOOR_SIZE * each; val b0 = s % FLOOR_SIZE * each
            for (a in a0 until a0 + each) {
                var f = f0 + (a * fx + b0 * fy) * step; var r = r0 + (a * fy - b0 * fx) * step
                for (b in 0 until each) {
                    val near = size / maxOf(d0 + flat * f / AWAY, 0.05f)
                    val show = pic.show(cx + r * near, cy - (g.tilt * f + flat * z) * near)
                    if (show != AS_UNSEEN) { all++; sum += worth[show] }
                    f += fy * step; r -= fx * step
                }
            }
            marked[s] = if (all < each * each / 2) -1f else sum / all
        }
        return marked
    }

    // What counts as marked on a matching board (its floor number, 4 or 5): what's darker than the floor usually is, as this camera shows it. Half of its
    // points are darker than that (`each` x `each` points a square, reaching `margin` squares past it). Kept, as it's as good as the same while the camera
    // is being lined up: lastDark.
    private fun darkOn(pic: Picture, g: Camera, floor: Int, each: Int = QUICK, margin: Int = 0): FloatArray {
        val (x0, y0) = FLOORS[floor]
        val on = Projection(g, pic.scale, pic.px.width, pic.px.height)
        val light = pic.light; light.fill(0); var n = 0
        val across = (FLOOR_SIZE + 2 * margin) * each
        for (a in 0 until across) for (b in 0 until across) {
            on.at(x0 - margin + (a + 0.5f) / each, y0 - margin + (b + 0.5f) / each)
            val show = pic.show(on.x, on.y)
            if (show >= AS_LIGHT) { val v = lightOf(show); if (v > 0) { light[v]++; n++ } }
        }
        var usual = 1; var below = if (n == 0) 1 else light[1]
        while (below <= n / 2) below += light[++usual]
        return pic.worthDark[floor - 4].also { worthDark(usual, it) }
    }
    private fun lastDark(pic: Picture, floor: Int) = pic.worthDark[floor - 4]
    private const val QUICK = 5
    private const val CLOSELY = 9

    // Is the puzzle still just where it was on the last look? (Nothing has moved, then.)
    // (`turned`: how far the compass has turned since)
    private fun stillThere(pic: Picture, last: Look, turned: Float): Boolean {
        val puzzle = last.puzzle ?: return false
        return cos(turned) > SAME_TURN && sureOf(pic, last.camera, puzzle) >= last.sure - SAME_SURE
    }
    private const val SAME_TURN = 0.9976f       // (the cosine of 4 degrees: the compass reads a little differently from look to look)
    private const val SAME_SURE = 0.03f

    // Where the matching boards' tiles are on the screen, as ToaReader reads them: board 0 is the north one, with east at the top
    private fun boards(g: Camera, px: LightBoxReader.PixelSource): ToaReader.MatchBoards {
        val on = Projection(g, BASE_SCALE * px.height / 1080f, px.width, px.height)
        val at = Array(2) { FloatArray(6) }     // each board's middle, and the step to the next tile right and down
        for (b in 0..1) {
            val (x0, y0) = FLOORS[4 + b]
            val x = x0 + 3.5f; val y = y0 + 3.5f
            on.at(x, y); at[b][0] = on.x; at[b][1] = on.y
            on.at(x, y - 2); at[b][2] = on.x; at[b][3] = on.y; on.at(x, y + 2); at[b][2] = (at[b][2] - on.x) / 2; at[b][3] = (at[b][3] - on.y) / 2
            on.at(x - 2, y); at[b][4] = on.x; at[b][5] = on.y; on.at(x + 2, y); at[b][4] = (at[b][4] - on.x) / 2; at[b][5] = (at[b][5] - on.y) / 2
        }
        fun both(i: Int) = floatArrayOf(at[0][i], at[1][i])
        return ToaReader.MatchBoards(both(0), both(1), both(2), both(3), both(4), both(5))
    }

    // Where the light puzzle's plates and the sequence puzzle's tiles are on their floor (x * 7 + y), in ToaPuzzles' order. Its maps have east at the
    // top and north on the left.
    private val LIGHT_SQUARES = IntArray(8) { i -> ToaPuzzles.lightCell(i).let { (row, col) -> (5 - 2 * row) * FLOOR_SIZE + 5 - 2 * col } }
    private val ADDITION_SQUARES = IntArray(25) { i -> (1 + i % 5) * FLOOR_SIZE + 5 - i / 5 }       // (numbered with north at the top)
    private val SEQUENCE_SQUARES = IntArray(9) { i -> ToaPuzzles.SEQUENCE_CELLS[i].let { (row, col) -> (5 - row) * FLOOR_SIZE + 5 - col } }

    // What shows of the plates (or tiles) on these squares: 1 lit (it's risen, and pale), 0 not (deep yellow), -1 can't be seen
    // (`least`: how many of 49 points must be pale for a lit one)
    private fun plates(pic: Picture, g: Camera, squares: IntArray, least: Int = PLATE_PALE): IntArray {
        val (x0, y0) = FLOORS[roomAt(g.x, g.y)]
        val on = Projection(g, pic.scale, pic.px.width, pic.px.height)
        var best = IntArray(0); var most = -1
        for (move in NUDGES) {
            var all = 0
            val shown = IntArray(squares.size) { i ->
                var deep = 0; var pale = 0
                for (a in 1..7) for (b in 1..7) {
                    on.at(x0 + squares[i] / FLOOR_SIZE + a / 8f + move.first, y0 + squares[i] % FLOOR_SIZE + b / 8f + move.second)
                    when (yellowness(pic.colour(on.x, on.y))) { DEEP -> deep++; PALE -> pale++ }
                }
                all += deep + pale
                // (of 49 points: a glowing one has 9 to 19 pale and no deep ones at all, in 107 pictures; half and half is something in front of it)
                if (pale >= least && deep * (if (least == PLATE_PALE) 6 else 3) <= pale) 1 else if (deep * 10 >= least * 6 && deep > pale) 0 else -1
            }
            if (all > most) { most = all; best = shown }
            // One that can't be told may only be missed: the camera can be a fifth of a square out, which is enough for a thin symbol. So then they're
            // all moved over a little each way, and where the most of their yellow shows is where they are.
            if (best.none { it < 0 }) break
        }
        return best
    }
    private val NUDGES = listOf(0f, -0.15f, 0.15f).let { all -> all.flatMap { x -> all.map { y -> x to y } } }     // (none at all first)
    private const val PLATE_PALE = 6
    private const val SYMBOL_PALE = 4           // (the addition puzzle's symbols are thinner than a plate)
    private const val ALL_RISEN = 12            // this many of the addition puzzle's symbols risen, and none flat: they all have
    private const val HIT_MS = 1000L            // two hits on the obelisks are at least about this far apart
    private const val NEW_RAID_MS = 10 * 60_000L
    private const val NEVER = Long.MIN_VALUE / 2
    private const val TILES_DOWN = 5            // a tile's glow only counts with this many of the others seen dark
    private const val NEW_SERIES_MS = 2500L     // flashes further apart than this are from another press of the button (one series: 0.6 s apart)

    // DEEP (a flat plate's yellow: about 170,137,15), PALE (a risen, glowing one's: about 205,173,72), or 0. The pillars' golden horns, which are
    // often in front of a plate, are brighter than a deep one. (A dimmer pale is just the edge of a symbol, blended with the stone: never brighter
    // than the flat yellow.)
    private fun yellowness(c: Int): Int {
        if (c < 0) return 0
        val r = c shr 16 and 0xFF; val g = c shr 8 and 0xFF; val b = c and 0xFF
        return if (r < 100 || g * 100 !in r * 70..r * 92) 0 else if (b * 100 < r * 28) { if (r > 195) 0 else DEEP } else if (b * 100 < r * 62 && r > 180) PALE else 0
    }
    private const val DEEP = 1
    private const val PALE = 2

    // Which obelisks are lit: 1 lit (light pink), 0 not (dark), -1 can't be seen. Three along the floor's south side from the west, then three
    // along the north side. Their stone has about as much blue as green, and clearly more red: nothing else here has. The big pillars hide some
    // of them from most angles, so points all through each one are tried, and any that show its stone count.
    // (`solid`: gets how many of the first 63 points show the stone, and that's all it does then. `wide`: how far from an obelisk's middle they are.)
    private fun obelisks(pic: Picture, g: Camera, solid: IntArray? = null, wide: Float = 0.3f): IntArray {
        val (x0, y0) = FLOORS[roomAt(g.x, g.y)]
        val on = Projection(g, pic.scale, pic.px.width, pic.px.height)
        val flat = sqrt(1 - g.tilt * g.tilt)
        val eyeX = g.x - cos(g.turn) * AWAY * flat; val eyeY = g.y - sin(g.turn) * AWAY * flat
        val eyeUp = ground(g.x) + AWAY * g.tilt - ground(x0.toFloat())
        fun middleX(i: Int) = x0 + 1.5f + 2 * (i % 3)
        fun middleY(i: Int) = y0 + if (i < 3) 0.5f else 6.5f
        // is another obelisk in front of this point of number i, or nearly? (does the line from it to the camera go within `wide` of one's middle)
        fun covered(i: Int, x: Float, y: Float, up: Float, wide: Float): Boolean = (0 until 6).any { o ->
            if (o == i) return@any false
            var from = 0f; var to = 1f
            fun between(at: Float, eye: Float, low: Float, high: Float) {
                val d = eye - at
                if (abs(d) < 1e-4f) { if (at < low || at > high) to = -1f; return }
                val a = (low - at) / d; val b = (high - at) / d
                from = maxOf(from, minOf(a, b)); to = minOf(to, maxOf(a, b))
            }
            between(x, eyeX, middleX(o) - wide, middleX(o) + wide); between(y, eyeY, middleY(o) - wide, middleY(o) + wide)
            between(up, eyeUp, 0f, OBELISK_UP + wide - 0.5f)
            from < to
        }
        return IntArray(6) { i ->
            var lit = 0; var dark = 0
            // (a few points first; only one that's nearly all hidden needs a finer look, for whatever sliver of it shows)
            for (fine in intArrayOf(1, 4)) {
                if (fine > 1) { solid?.set(i, lit + dark); if (solid != null || lit + dark >= 6) break }
                lit = 0; dark = 0
                for (h in 1..7 * fine) for (a in -fine..fine) for (b in -fine..fine) {
                    val x = middleX(i) + a * wide / fine; val y = middleY(i) + b * wide / fine; val up = h * 0.4f / fine
                    on.at(x, y, up)
                    val c = pic.colour(on.x, on.y)
                    val r = c shr 16 and 0xFF; val gr = c shr 8 and 0xFF; val bl = c and 0xFF
                    if (c < 0 || r < 25 || gr * 100 !in r * 68..r * 85 || bl * 100 !in gr * 94..gr * 112 || covered(i, x, y, up, if (fine == 1) 0.5f else 0.7f)) continue
                    if (r > OBELISK_LIT) lit++ else dark++
                }
            }
            if (lit + dark < 6 || minOf(lit, dark) * 3 > maxOf(lit, dark)) -1 else if (lit > dark) 1 else 0
        }
    }
    private const val OBELISK_UP = 3.2f         // how tall they are, in squares
    private const val OBELISK_LIT = 94          // (a lit one's red is 104-148 all over, an unlit one's 38-85, on two phones)

    // How much of the plain squares between a puzzle's marks is the puzzle floors' own stone (a touch redder than the ground, TILE_TINT), 0 to 1
    private fun tiled(pic: Picture, g: Camera, floor: Int, marks: BooleanArray): Float {
        val (x0, y0) = FLOORS[floor]
        val on = Projection(g, pic.scale, pic.px.width, pic.px.height)
        var tiles = 0; var all = 0
        for (s in marks.indices) if (!marks[s]) for (a in 1..3) for (b in 1..3) {
            val c = on.at(x0 + s / FLOOR_SIZE + a / 4f, y0 + s % FLOOR_SIZE + b / 4f).let { pic.colour(it.x, it.y) }
            if (c < 0) continue
            all++
            if (pic.kindOf(c) == TILES && isTiled(c)) tiles++
        }
        return if (all == 0) 0f else tiles.toFloat() / all
    }

    // (Kephri's pink floor has a tile's red and green, but more blue)
    private fun isTiled(c: Int) = (c and 0xFF) * 100 < (c shr 8 and 0xFF) * TILE_BLUE

    private const val TILED = 0.3f          // (real floors: 0.37 or more, 163 pictures)
    private const val TILED_BOARD = 0.6f    // (and the matching boards 0.7)

    // Do the marks look like a real puzzle's? Each covers a part of its square (the obelisks' feet 0.11-0.40 on average, plates and symbols
    // 0.11-0.27) and the squares between them are clean (0.02 at most), in the same 105 pictures. Other places that happened to look alike had
    // yellow all over, or only a few squares in sight.
    private fun looksReal(pic: Picture, g: Camera, puzzle: Puzzle): Boolean {
        if (puzzle == Puzzle.OBELISK) {
            if (stones(pic, g, SOME_STONE) < 2) return false
            // (Kephri's floor is the colour of the obelisks' stone, so they'd be anywhere on it: the floor between them has to be the puzzles' own)
            if (stones(pic, g) >= ENOUGH_STONES) return tiled(pic, g, roomAt(g.x, g.y), MARKS.getValue(puzzle)) >= TILED
        }
        val marks = if (puzzle == Puzzle.MATCHING) BOARD else MARKS.getValue(puzzle)
        return (if (puzzle == Puzzle.MATCHING) 4..5 else roomAt(g.x, g.y).let { it..it }).any { floor ->
            val marked = pic.marked.also { FloorPoints(pic, g, floor, WORTH_YELLOW).marked(0, 0, it) }
            var on = 0f; var ons = 0; var off = 0f; var offs = 0; var clear = 0
            for (s in marked.indices) if (marked[s] >= 0) {
                if (marks[s]) { on += marked[s]; ons++; if (marked[s] > 0.05f) clear++ } else { off += marked[s]; offs++ }
            }
            if (ons < 4 || offs < 6 || tiled(pic, g, floor, marks) < if (puzzle == Puzzle.MATCHING) TILED_BOARD else TILED) false
            // (every raid starts with four matching pairs already glowing; the rest of a board can be plain grey)
            else if (puzzle == Puzzle.MATCHING) clear >= 2 && off / offs < 0.06f
            else on / ons in 0.07f..0.5f && off / offs < minOf(0.06f, on / ons / 3)
        }
    }

    // How much of a floor is marked (`worth`: what counts), kept so that it can be asked for every way the floor could be off its place. (Every other
    // point is plenty for that. `sums` and `seen`: added up from the floor's corner to each point, so any square's sum takes four of them.)
    private class FloorPoints(pic: Picture, g: Camera, floor: Int, worth: FloatArray) {
        private val sums = FloatArray((HALF + 1) * (HALF + 1))
        private val seen = IntArray(sums.size)
        init {
            val (x0, y0) = FLOORS[floor]
            val on = Projection(g, pic.scale, pic.px.width, pic.px.height)
            for (a in 0 until HALF) {
                var sum = 0f; var n = 0
                for (b in 0 until HALF) {
                    on.at(x0 - MARGIN + (2 * a + 0.5f) / FINE, y0 - MARGIN + (2 * b + 0.5f) / FINE)
                    val show = pic.show(on.x, on.y)
                    if (show != AS_UNSEEN) { sum += worth[show]; n++ }
                    val i = (a + 1) * (HALF + 1) + b + 1
                    sums[i] = sums[i - HALF - 1] + sum; seen[i] = seen[i - HALF - 1] + n
                }
            }
        }

        // How much of each square is marked, 0 to 1, with the floor moved by so many points (even numbers); -1 where too little of it is in sight
        fun marked(mx: Int, my: Int, into: FloatArray) {
            for (s in 0 until SQUARES) {
                val from = ((s / FLOOR_SIZE + MARGIN) * FINE + mx) / 2 * (HALF + 1) + ((s % FLOOR_SIZE + MARGIN) * FINE + my) / 2
                val to = from + FINE / 2 * (HALF + 1)
                val all = seen[to + FINE / 2] - seen[to] - seen[from + FINE / 2] + seen[from]
                into[s] = if (all < FINE * FINE / 8) -1f else ((sums[to + FINE / 2] - sums[to] - sums[from + FINE / 2] + sums[from]) / all).coerceIn(0f, 1f)
            }
        }

        private companion object { const val HALF = ACROSS / 2 }
    }

    // How alike what's marked and what should be are (the correlation: 1 = just there and evenly so). `all`: every one of them in sight
    // must be marked, or it counts for that much less. Null with too few squares in sight.
    private fun alike(marked: FloatArray, marks: BooleanArray, all: Boolean): Float? {
        var n = 0; var sy = 0f; var sm = 0f; var syy = 0f; var sym = 0f; var there = 0
        for (s in marked.indices) {
            val v = marked[s]
            if (v < 0) continue
            n++; sy += v; syy += v * v
            if (marks[s]) { sm++; sym += v; if (v > 0.05f) there++ }
        }
        if (sm < 4 || n - sm < 4) return null
        val spread = (syy - sy * sy / n) * (sm - sm * sm / n)
        return if (spread <= 0.001f) 0f else (sym - sy * sm / n) / sqrt(spread) * if (all) there / sm else 1f
    }

    // ---------------- Finding where you stand ----------------

    private const val REACH = 13                // how far round you the plan is compared, in squares
    private const val STARTS = 16               // so many of the best guesses are looked at closer...
    private const val APART = 3f                // ...at least this many squares apart
    private const val FINALISTS = 5             // ...and so many of those closer still
    private const val MIN_SQUARES = 25f         // squares that must show floor, wall or dark for a guess to count
    private val FAR_ZOOMS = generateSequence(0.75f) { it * 1.12f }.takeWhile { it < 2.6f }.toList().toFloatArray()
    private val CLOSE_ZOOMS = generateSequence(2.6f) { it * 1.12f }.takeWhile { it < 7f }.toList().toFloatArray()   // (few squares show, so they're looked at in quarters)
    private const val MIN_FLOOR = 8f            // squares of floor that must show where the plan has floor
    private const val STRAY = 2.5f              // looking closer never moves further than this
    // (On another player's phone and the owner's, 105 real floors: fit 0.41 or more, sure 0.63 or more, together 1.13 or more)
    private const val MIN_FIT = 0.36f
    private const val MIN_BOTH = 1.08f
    private const val MIN_BOTH_CLOSE = 1.45f    // (zoomed in so far that only a few squares show: 1.6 or more on the real ones)
    private const val FEW_SQUARES = 5f

    // Is this point of the ground hidden behind a wall, seen from the camera at `g`? (Follows the line of sight up to the wall tops.)
    private fun hidden(px: Float, py: Float, g: Camera): Boolean {
        val flat = sqrt(1 - g.tilt * g.tilt)
        val dx = g.x - cos(g.turn) * AWAY * flat - px; val dy = g.y - sin(g.turn) * AWAY * flat - py
        val rise = ground(g.x) + AWAY * g.tilt - ground(px)
        val far = hypot(dx, dy)
        if (far < 0.1f) return false
        var t = 0.4f
        while (t * rise / far < WALL_UP) {
            val x = px + dx * t / far; val y = py + dy * t / far
            if (isWall(planAt(floor(x).toInt(), floor(y).toInt())) && ground(px) + t * rise / far < ground(x) + WALL_UP) return true
            t += 0.4f
        }
        return false
    }

    // The points of the plan round one spot that a camera there could see: compared with the picture for that camera and any a small move away.
    // (Which ones are behind a wall is worked out once, for the first camera: that's most of the work, and a small move hardly changes it.)
    private class Near(from: Camera, private val step: Float, reach: Int, pic: Picture) {
        private val east: FloatArray; private val north: FloatArray; private val up: FloatArray
        private val want: ByteArray
        private val n: Int

        init {
            val across = (2 * reach / step).toInt()
            val x = FloatArray(across * across); val y = FloatArray(x.size); val z = FloatArray(x.size); val k = ByteArray(x.size)
            val on = Projection(from, pic.scale, pic.px.width, pic.px.height)
            // (a margin round the screen, for the points a small move brings into view)
            val wide = pic.px.width * 0.12f; val high = pic.px.height * 0.2f
            val x0 = floor(from.x) - reach + step / 2; val y0 = floor(from.y) - reach + step / 2
            var i = 0
            for (a in 0 until across) for (b in 0 until across) {
                val px = x0 + a * step; val py = y0 + b * step
                val kind = planAt(floor(px).toInt(), floor(py).toInt())
                if (kind == STAIRS) continue
                val over = if (isWall(kind)) WALL_UP else 0f
                on.at(px, py, over)
                if (on.x < -wide || on.y < -high || on.x > pic.px.width + wide || on.y > pic.px.height + high || !isWall(kind) && hidden(px, py, from)) continue
                x[i] = px; y[i] = py; z[i] = ground(px) + over; k[i] = kind.toByte(); i++
            }
            east = x; north = y; up = z; want = k; n = i
        }

        // How well it fits for a camera at this spot, at each of these zooms (`into`), as `fit` does one by one: zooming only makes what's on screen bigger
        // from the middle, so where each point is is worked out once
        fun fits(pic: Picture, x: Float, y: Float, turn: Float, tilt: Float, zooms: FloatArray, into: FloatArray) {
            val fx = cos(turn); val fy = sin(turn)
            val flat = sqrt(1 - tilt * tilt)
            val here = ground(x)
            val cx = pic.px.width / 2f / STEP; val cy = pic.px.height / 2f / STEP
            val w = pic.w; val h = pic.h
            for (i in 0 until n) {
                val dx = east[i] - x; val dy = north[i] - y
                val f = dx * fx + dy * fy; val z = up[i] - here
                val d = maxOf(1 + (flat * f - tilt * z) / AWAY, 0.05f)
                atX[i] = (dx * fy - dy * fx) / d; atY[i] = (tilt * f + flat * z) / d
            }
            for (k in zooms.indices) {
                val size = pic.scale * zooms[k] / STEP
                var all = 0L
                for (i in 0 until n) {
                    val sx = cx + size * atX[i]; val sy = cy - size * atY[i]
                    if (sx < 0 || sy < 0 || sx >= w || sy >= h) continue
                    all += LIKE[want[i] * KINDS + pic.kind(sy.toInt() * w + sx.toInt())]
                }
                into[k] = fitOf(all, step)
            }
        }
        private val atX by lazy(LazyThreadSafetyMode.NONE) { FloatArray(n) }
        private val atY by lazy(LazyThreadSafetyMode.NONE) { FloatArray(n) }

        // How well the plan fits the picture for this camera, -1 to 1
        fun fit(pic: Picture, g: Camera): Float {
            val fx = cos(g.turn); val fy = sin(g.turn)
            val flat = sqrt(1 - g.tilt * g.tilt)
            val here = ground(g.x)
            val size = pic.scale * g.zoom / STEP
            val cx = pic.px.width / 2f / STEP; val cy = pic.px.height / 2f / STEP
            val w = pic.w; val h = pic.h
            var all = 0L
            for (i in 0 until n) {
                val dx = east[i] - g.x; val dy = north[i] - g.y
                val f = dx * fx + dy * fy; val z = up[i] - here
                val d = maxOf(1 + (flat * f - g.tilt * z) / AWAY, 0.05f)
                val sx = cx + size * (dx * fy - dy * fx) / d; val sy = cy - size * (g.tilt * f + flat * z) / d
                if (sx < 0 || sy < 0 || sx >= w || sy >= h) continue
                all += LIKE[want[i] * KINDS + pic.kind(sy.toInt() * w + sx.toInt())]
            }
            return fitOf(all, step)
        }
    }

    // For the first search, over the whole path: the plan round each spot, held against the picture at each of these zooms. Seen from any spot, a
    // point so far east and north of it is at the same place on the screen, as long as it's level with you or on top of a wall, which nearly all are:
    // so what the picture shows there is looked up once for all the spots. Every other point is looked at, like a chessboard (`step`: how far apart they
    // are, in squares), and it doesn't ask what's behind a wall.
    private class View(private val pic: Picture, private val turn: Float, private val tilt: Float, step: Float, private val zooms: FloatArray) {
        private val fx = cos(turn); private val fy = sin(turn)
        private val flat = sqrt(1 - tilt * tilt)
        private val far = step * 1.4142f
        private val mostX = pic.px.width / 2f / (pic.scale * zooms[0]); private val mostY = pic.px.height / 2f / (pic.scale * zooms[0])   // (the widest zoom)
        private val cx = pic.px.width / 2f / STEP; private val cy = pic.px.height / 2f / STEP
        // the points, from the middle of the square you stand on: in squares, whole squares, and quarters of one (for GROUND)
        private val east = FloatArray(MOST); private val north = FloatArray(MOST)
        private val squaresEast = IntArray(MOST); private val squaresNorth = IntArray(MOST); private val quarters = IntArray(MOST)
        private var points = 0
        // what shows there at each zoom: for each point, level with you and then on a wall (0: nothing to go by)
        private val shows: Array<ByteArray>
        // for the spot asked about: the points in sight and what they should look like...
        private val at = IntArray(MOST); private val want = ByteArray(MOST); private var n = 0
        // ...and the ones at another height than those two, on the floors before and after yours: where they are on the screen at zoom 1
        private val otherX = FloatArray(MOST); private val otherY = FloatArray(MOST); private val otherWant = ByteArray(MOST); private var others = 0
        private var x = 0f; private var y = 0f

        init {
            val across = (2 * REACH / step).toInt()
            for (a in 0 until across) for (b in a % 2 until across step 2) {
                val dx = step / 2 + a * step - REACH - 0.5f; val dy = step / 2 + b * step - REACH - 0.5f
                // (well off the screen: not worth looking up)
                if (abs(tilt * (dx * fx + dy * fy)) > mostY * 2.2f + 2) continue
                east[points] = dx; north[points] = dy
                squaresEast[points] = floor(dx + 0.5f).toInt(); squaresNorth[points] = floor(dy + 0.5f).toInt(); quarters[points] = ((dx + 0.5f) * 4).roundToInt()
                points++
            }
            shows = Array(zooms.size) { ByteArray(2 * points) }
            for (i in 0 until 2 * points) {
                place(east[i / 2], north[i / 2], if (i % 2 == 0) 0f else WALL_UP)
                if (abs(x) < mostX && abs(y) < mostY) for (k in zooms.indices) shows[k][i] = kindAt(x, y, zooms[k]).toByte()
            }
        }

        // Where a point is on the screen (x, y), from the middle, in squares at zoom 1
        private fun place(dx: Float, dy: Float, z: Float) {
            val f = dx * fx + dy * fy
            val d = maxOf(1 + (flat * f - tilt * z) / AWAY, 0.05f)
            x = (dx * fy - dy * fx) / d; y = -(tilt * f + flat * z) / d
        }
        private fun kindAt(x: Float, y: Float, zoom: Float): Int {
            val size = pic.scale * zoom / STEP
            val sx = cx + x * size; val sy = cy + y * size
            return if (sx < 0 || sy < 0 || sx >= pic.w || sy >= pic.h) 0 else pic.kind(sy.toInt() * pic.w + sx.toInt())
        }

        // Goes to the spot in the middle of this square
        fun from(square: Int): View {
            val sx = square / SIZE; val sy = square % SIZE
            val here = ground(sx + 0.5f)
            n = 0; others = 0
            for (i in 0 until points) {
                val k = planAt(sx + squaresEast[i], sy + squaresNorth[i])
                if (k == STAIRS) continue
                val wall = isWall(k)
                val up = GROUND[sx * 4 + quarters[i] + BEFORE] - here
                if (up == 0f) { at[n] = if (wall) 2 * i + 1 else 2 * i; want[n] = k.toByte(); n++; continue }
                place(east[i], north[i], if (wall) up + WALL_UP else up)
                if (abs(x) >= mostX || abs(y) >= mostY) continue
                otherX[others] = x; otherY[others] = y; otherWant[others] = k.toByte(); others++
            }
            return this
        }

        // How well the plan fits the picture there at one of the zooms, -1 to 1
        fun fit(zoom: Int): Float {
            val shows = shows[zoom]
            var all = 0L
            for (i in 0 until n) all += LIKE[want[i] * KINDS + shows[at[i]]]
            for (i in 0 until others) all += LIKE[otherWant[i] * KINDS + kindAt(otherX[i], otherY[i], zooms[zoom])]
            return fitOf(all, far)
        }

        private companion object {
            const val MOST = (4 * REACH) * (4 * REACH) / 2
            // the ground's height, for every quarter of a square from BEFORE quarters west of the plan
            const val BEFORE = 4 * REACH + 4
            val GROUND = FloatArray(4 * SIZE + 2 * BEFORE) { ground((it - BEFORE) / 4f) }
        }
    }
    // What a point showing one kind of thing is worth where the plan has another, in tenths, plus ten (so it's never below 0); and beside it in the same
    // number, a 1 for a point that shows anything, and a 1 if it's ground on both. That way one addition a point counts all three: fitOf takes them
    // apart again.
    private const val KINDS = 8
    private val LIKE = LongArray(KINDS * KINDS) { i ->
        val want = i / KINDS; val got = i % KINDS
        val ground = got == FLOOR || got == TILES; val wantGround = want == FLOOR || want == TILES
        val like = when {
            got == want || want == FAR_WALL && !ground || want == SLAB && got == WALL -> 10
            ground && wantGround -> -3                  // (tiles for sand)
            !ground && !wantGround -> 3                 // (a dark gap can show a wall's blue side, and a wall its dark joints)
            else -> -10
        }
        if (got == 0) 0L else (like + 10L) or (1L shl 20) or (if (ground && wantGround) 1L shl 40 else 0L)
    }

    // How well the plan fits, -1 to 1, from all the points' LIKE added up (`apart`: how far apart they are, in squares)
    private fun fitOf(all: Long, apart: Float): Float {
        val seen = (all shr 20 and 0xFFFFF).toInt(); val onFloor = (all shr 40).toInt()
        return if (seen * apart * apart < MIN_SQUARES || onFloor * apart * apart < MIN_FLOOR) -1f else ((all and 0xFFFFF).toInt() - 10 * seen) / 10f / seen
    }

    // How well the plan fits the picture for this camera, looking at points this far apart (squares)
    private fun fit(pic: Picture, g: Camera, step: Float): Float = Near(g, step, REACH, pic).fit(pic, g)

    // Could this picture be at a puzzle at all? A glance at its colours, before the long search: it takes the path's blue walls, sandy ground, and some of
    // the puzzles' own floor. (At 251 real puzzles: walls 0.11 or more of the picture, ground and floor 0.24, floor alone 0.07. In a whole raid it rules
    // out nearly half of the pictures from anywhere else.)
    fun worthALook(px: LightBoxReader.PixelSource, skip: ToaReader.Skip): Boolean = worthALook(Picture(px, skip))
    private fun worthALook(pic: Picture): Boolean {
        var all = 0; var walls = 0; var ground = 0; var tiles = 0
        for (y in 0 until pic.px.height step GLANCE) for (x in 0 until pic.px.width step GLANCE) {
            val c = pic.colour(x.toFloat(), y.toFloat())
            if (c < 0) continue
            all++
            when (pic.kindOf(c)) { WALL -> walls++; FLOOR -> ground++; TILES -> { ground++; if (isTiled(c)) tiles++ } }
        }
        return walls >= all * 0.07f && ground >= all * 0.12f && tiles >= all * 0.03f
    }
    private const val GLANCE = 24           // (every so many pixels each way)

    // Looking for you on the whole path takes a while, so each look tries one camera angle: as steep as it goes (as nearly everyone plays), and
    // lower ones on the next looks if that finds nothing (the angles' sines)
    private val TILTS = floatArrayOf(STEEPEST, 0.8f, 0.65f)

    private const val STEPS_AWAY = 4.5f         // you're at most this many squares from where you were last...
    private const val ZOOMED = 1.2f             // ...and zoomed in or out by at most this much

    // Finds you with the camera at this angle, on the whole path or `near` where you were last
    private fun find(pic: Picture, turn: Float, tilt: Float, near: Camera?): Look? {
        val guesses = ArrayList<Pair<Float, Camera>>()
        // (near where you were, the same points of the plan do for every spot, and a few zooms round the last one)
        val round = near?.let { Near(Camera(it.x, it.y, it.zoom, turn, tilt), 1f, REACH + 3, pic) }
        val zooms = FloatArray(5) { (near?.zoom ?: 1f) * ZOOMED.pow((it - 2) / 2f) }
        val fits = FloatArray(zooms.size)
        val wide = if (near == null) View(pic, turn, tilt, 1f, FAR_ZOOMS) else null
        val close = if (near == null) View(pic, turn, tilt, 0.5f, CLOSE_ZOOMS) else null
        for (s in plan.indices) {
            val x = s / SIZE + 0.5f; val y = s % SIZE + 0.5f
            if (!isGround(plan[s].toInt()) || near != null && hypot(x - near.x, y - near.y) > STEPS_AWAY) continue
            var best = -1f; var at = 0f
            if (round != null) {
                round.fits(pic, x, y, turn, tilt, zooms, fits)
                for (i in zooms.indices) if (fits[i] > best) { best = fits[i]; at = zooms[i] }
            }
            wide?.from(s)?.let { for (i in FAR_ZOOMS.indices) { val f = it.fit(i); if (f > best) { best = f; at = FAR_ZOOMS[i] } } }
            close?.from(s)?.let { for (i in CLOSE_ZOOMS.indices) { val f = it.fit(i); if (f > best) { best = f; at = CLOSE_ZOOMS[i] } } }
            if (at > 0) guesses.add(best to Camera(x, y, at, turn, tilt))
        }
        guesses.sortByDescending { it.first }
        // (the rooms look alike, so what's on the floor counts too: a puzzle found just where the plan says it should be)
        val starts = ArrayList<Camera>()
        // (when you're near where you were last, a couple of them will do, and the puzzle itself lines the camera up)
        val most = if (near == null) STARTS else 2; val apart = if (near == null) APART else 1.5f
        for ((_, g) in guesses) if (starts.size < most && starts.none { hypot(it.x - g.x, it.y - g.y) < apart }) starts.add(g)
        var best = starts.map { closer(pic, it, 1f) }
        if (near == null) best = best.sortedByDescending { it.first }.take(FINALISTS).map { closer(pic, it.second, 0.5f) }
        val (_, g, on) = best.filter { it.first >= MIN_FIT }.map { (f, g) -> Triple(f, g, contents(pic, g)) }.maxByOrNull { it.first + (it.third?.sure ?: 0f) } ?: return null
        if (on == null) return Look(g, fit(pic, g, 0.5f), null)
        val exact = settle(pic, g, on, if (near == null || on.puzzle == Puzzle.MATCHING) 0.5f else 1f)
        val sure = sureOf(pic, exact, on.puzzle)
        val fit = fit(pic, exact, 0.5f)
        val least = if (exact.zoom > FEW_SQUARES) MIN_BOTH_CLOSE else MIN_BOTH
        if (fit < MIN_FIT || fit + sure < least || !looksReal(pic, exact, on.puzzle)) return null
        return Look(exact, fit, on.puzzle.takeIf { sure >= if (it == Puzzle.MATCHING) SURE_BOARD else SURE }, sure, "${on.puzzle} %.2f (was $on)".format(sure))
    }

    // The camera lined up with the puzzle itself: small moves that make its marks stand just where they should
    // (`points`: how far apart the plan's points are looked at, see View)
    private fun settle(pic: Picture, from: Camera, on: Contents, points: Float): Camera {
        val start = Camera(from.x - on.moveX, from.y - on.moveY, from.zoom, from.turn, from.tilt)
        val floors = roomAt(start.x, start.y).let { if (it >= 4) 4..5 else maxOf(it, 0)..maxOf(it, 0) }
        val middleX = floors.map { FLOORS[it].first }.average().toFloat() + FLOOR_SIZE / 2f
        val middleY = floors.map { FLOORS[it].second }.average().toFloat() + FLOOR_SIZE / 2f
        val near = Near(start, points, REACH, pic)
        // (at the matching boards by the clearer one of the two, so one that's far behind needn't be looked at every time)
        fun boards(g: Camera): IntRange {
            if (on.puzzle != Puzzle.MATCHING) return floors
            val (north, south) = (4..5).map { alike(quickMarks(pic, g, it, darkOn(pic, g, it)), BOARD, all = false) ?: 0f }
            return if (north > south + BEHIND) 4..4 else if (south > north + BEHIND) 5..5 else 4..5
        }
        val first = boards(start)
        val close = climb(start, 0.25f, 0.06f, middleX, middleY) { near.fit(pic, it) + 4 * linedUp(pic, it, on.puzzle, first) }.second
        val last = boards(close)
        return climb(close, POLISH, POLISH / 5, middleX, middleY) { near.fit(pic, it) + POLISH_MARKS * linedUp(pic, it, on.puzzle, last, fine = true) }.second
    }

    private const val BEHIND = 0.15f            // how much less clear a matching board must be than the other not to be looked at
    private const val POLISH = 0.06f            // the last moves, in squares...
    private const val POLISH_MARKS = 12f        // ...go nearly by the puzzle's own marks alone

    // How well the puzzle's marks stand where they should (`fine`: looked at more closely; `boards`: which of the matching boards to go by)
    private fun linedUp(pic: Picture, g: Camera, puzzle: Puzzle, boards: IntRange = 4..5, fine: Boolean = false): Float {
        val room = roomAt(g.x, g.y)
        if (puzzle == Puzzle.MATCHING) return if (room < 4) 0f else boards.maxOf { alike(quickMarks(pic, g, it, lastDark(pic, it), fine), BOARD, all = false) ?: 0f }
        if (room < 0 || room >= 4) return 0f
        if (puzzle == Puzzle.OBELISK) {
            // The obelisks: how much of their stone is where it should be, right up to its edges (or it could be a fifth of a square off and nobody
            // would notice), and their gold feet (standing in a row behind each other, the stone alone could slide along it)
            val feet = alike(quickMarks(pic, g, room, WORTH_YELLOW, fine), MARKS.getValue(puzzle), all = false) ?: 0f
            return (IntArray(6).also { obelisks(pic, g, it, 0.46f) }.sum() / (6 * 63f) + feet) / 2
        }
        return alike(quickMarks(pic, g, room, WORTH_PURPLE, fine), MARKS.getValue(puzzle), all = false) ?: 0f
    }

    // The best camera close to this one, found by small moves that fit better
    // (`points`: how far apart the points it looks at are, see fit)
    private fun closer(pic: Picture, from: Camera, points: Float): Pair<Float, Camera> {
        val near = Near(from, points, REACH, pic)
        return climb(from, 0.5f, points / 10) { near.fit(pic, it) }
    }

    // Moves the camera a little at a time, each way, as long as it scores better: `first` squares at a time, then less, down to `last`
    // (Turning, zooming and tilting keep the point `holdX`, `holdY` of the ground where it is on the screen: turning alone would swing it away.)
    private inline fun climb(from: Camera, first: Float, last: Float, holdX: Float = from.x, holdY: Float = from.y, score: (Camera) -> Float): Pair<Float, Camera> {
        var g = from; var best = score(g)
        var step = first
        while (step > last) {
            // (the best of all ten: taking the first one that's better is quicker, but it lines up less sharply, and tiles were misread)
            var better: Camera? = null
            for (way in 0 until 5) for (back in 0..1) {
                val d = if (back == 0) -step else step
                val c = when (way) {
                    0 -> Camera(g.x + d, g.y, g.zoom, g.turn, g.tilt)
                    1 -> Camera(g.x, g.y + d, g.zoom, g.turn, g.tilt)
                    2 -> holding(g, holdX, holdY, g.zoom * (1 + d * 0.15f), g.turn, g.tilt)
                    3 -> holding(g, holdX, holdY, g.zoom, g.turn + d * 0.12f, g.tilt)
                    else -> holding(g, holdX, holdY, g.zoom, g.turn, minOf(STEEPEST, g.tilt + d * 0.1f))
                }
                if (hypot(c.x - from.x, c.y - from.y) > STRAY) continue
                val f = score(c)
                if (f > best) { best = f; better = c }
            }
            if (better == null) step /= 2 else g = better
        }
        return best to g
    }

    // The camera with this zoom, turn and tilt that shows the point px, py of the ground just where `g` does
    private fun holding(g: Camera, px: Float, py: Float, zoom: Float, turn: Float, tilt: Float): Camera {
        if (px == g.x && py == g.y) return Camera(g.x, g.y, zoom, turn, tilt)
        // where it is on the screen, from the middle, in squares at zoom 1
        val flat = sqrt(1 - g.tilt * g.tilt)
        val dx = px - g.x; val dy = py - g.y
        val f = dx * cos(g.turn) + dy * sin(g.turn); val r = dx * sin(g.turn) - dy * cos(g.turn)
        val z = ground(px) - ground(g.x)
        val d = maxOf(1 + (flat * f - g.tilt * z) / AWAY, 0.05f)
        val sx = r / d * g.zoom / zoom; val sy = (g.tilt * f + flat * z) / d * g.zoom / zoom
        // ...and how far ahead and to the right of you that is for the new camera (the other way round)
        val flat2 = sqrt(1 - tilt * tilt)
        val below = tilt - sy * flat2 / AWAY
        if (below < 0.1f) return Camera(g.x, g.y, zoom, turn, tilt)
        val f2 = (sy * (1 - tilt * z / AWAY) - flat2 * z) / below
        val r2 = sx * (1 + (flat2 * f2 - tilt * z) / AWAY)
        return Camera(px - (f2 * cos(turn) + r2 * sin(turn)), py - (f2 * sin(turn) - r2 * cos(turn)), zoom, turn, tilt)
    }
}
