package com.sinat.osrsbubbletool

import kotlin.math.abs

// Reads two things on the Path of Scabaras: the addition puzzle's number from the chat, and what the matching puzzle's tiles show, with what
// Watch remembers of them. Where the tiles are, and everything about the other puzzles, is ScabarasReader's. Nothing here is Android, so it's
// checked on a computer with saved screenshots. Built from screenshots of the owner's phone (October 2026).
object ToaReader {

    // A colour's red, green and blue (0-255)
    private fun red(c: Int) = (c shr 16) and 0xFF
    private fun green(c: Int) = (c shr 8) and 0xFF
    private fun blue(c: Int) = c and 0xFF

    // The yellow of the symbols: a flat yellow (about 156,121,11 on the owner's phone), or a paler glow once matched (about
    // 195,165,80). Both pass this test; little else does.
    private fun yellowish(c: Int): Boolean {
        val r = red(c); val g = green(c); val b = blue(c)
        return r > 110 && g > 0.62f * r && g < 0.92f * r && b < 0.62f * r && r - b > 70
    }

    // Where the app's own windows are, so their pixels are left out: "is (x, y) covered?". A plain interface
    // rather than a Kotlin function type, so asking it for every pixel makes no objects on the phone.
    fun interface Skip { fun at(x: Int, y: Int): Boolean }
    private val NO_SKIP = Skip { _, _ -> false }   // nothing covered

    // ---------------- Addition puzzle: the tablet's number ----------------
    // Reading the tablet puts "The number 30 has been hastily chipped into the stone." in the chat box, with
    // the number in red. This finds two red digits side by side in the chat and reads them.

    // What each digit 0-9 looks like in the game's chat font, as an 8×12 grid of how much of each square
    // is filled (0-9). Cut from the owner's phone, typed into the chat box.
    private const val GRID_W = 8
    private const val GRID_H = 12
    private val DIGITS = arrayOf(
        "002992000287072047302374970092769700927497009274972900749729007496290074434203610387321000294100",
        "000690000079900037799000741490000002900000069000000990000009900000099000000990007779977769644444",
        "079994009870047073000377000000690000038600000970000292000048200005720000771000009877777778444444",
        "049999409875004973000169000002940057729204999940000000490000029700000292730002929877779204984420",
        "470000006700000097000000970000009700000097009400970092009700920088779776332296210000920000009200",
        "699999999920000099200000994370004999450000000940000000490000004900000049272000492977778402884420",
        "000994000397247048400330970000009302700094099400997004709600002992000029234003620397742000296200",
        "999999997720028900002243000079400002871000099000000960000497000004950000784000009610000094000000",
        "004994000787247077300387761004840787293000499400074004709200007992000078233007710247762000296200",
        "079999709770002992000069920000769200007407744274004999940000006400000064000000740000007400000044"
    )
    // Each digit's width for its height
    private val DIGIT_SHAPE = floatArrayOf(0.64f, 0.5f, 0.59f, 0.5f, 0.64f, 0.5f, 0.59f, 0.5f, 0.59f, 0.59f)
    private const val MAX_DIGIT_ERROR = 20f   // out of 96: how unlike the closest digit a shape may be

    // The chat's red: about 186,35,51, darker at the edges
    private fun chatRed(c: Int): Boolean {
        val r = red(c); val g = green(c); val b = blue(c)
        return r > 120 && r > g * 1.8f && r > b * 1.8f
    }

    private class Glyph(val left: Int, val top: Int, val right: Int, val bottom: Int, val label: Int) {
        val w get() = right - left + 1
        val h get() = bottom - top + 1
    }

    // The tablet's number (20 to 45) from the chat box, or null if it isn't there. `skip`: the app's own windows, left out.
    fun readAdditionNumber(p: LightBoxReader.PixelSource, skip: Skip = NO_SKIP): Int? = readChatNumber(p, skip)?.number

    fun readChatNumber(p: LightBoxReader.PixelSource, skip: Skip = NO_SKIP): ChatNumber? {
        // The chat box is on the left; the health orb (which can be red too) is on the right
        val w = p.width * 6 / 10
        val h = p.height
        val isRed = BooleanArray(w * h) { chatRed(p.rgb(it % w, it / w)) && !skip.at(it % w, it / w) }
        // which red shape each pixel is in (0: none), so each digit's shape can be read
        val labels = IntArray(w * h)
        val label = object : PatchSquare {
            var id = 1
            override fun at(i: Int) { labels[i] = id }
        }
        val glyphs = ArrayList<Glyph>()
        val minH = h * 0.012f
        val maxH = h * 0.03f
        // each red shape (corners count as touching), and where it reaches
        forEachPatch(isRed, w, h, corners = true, onSquare = label) { patch ->
            val g = Glyph(patch.minX, patch.minY, patch.maxX, patch.maxY, label.id++)
            if (g.h >= minH && g.h <= maxH && g.w >= g.h * 0.25f && g.w <= g.h) glyphs.add(g)
            true
        }

        var best: ChatNumber? = null
        var lines = 0
        for (a in glyphs) {
            // The digit to its right, on the same line and right next to it
            val b = glyphs.firstOrNull { o ->
                o !== a && abs(o.top - a.top) <= a.h * 0.15f && abs(o.h - a.h) <= a.h * 0.2f &&
                    o.left > a.right - 1 && o.left - a.right <= a.h * 0.5f
            } ?: continue
            // Exactly two digits: nothing else red right before or after
            if (glyphs.any { o -> o !== a && o !== b && abs(o.top - a.top) <= a.h * 0.3f &&
                    (a.left - o.right in -1..(a.h / 2) || o.left - b.right in -1..(a.h / 2)) }) continue
            val tens = readDigit(labels, w, a) ?: continue
            val ones = readDigit(labels, w, b) ?: continue
            val n = tens * 10 + ones
            // the newest chat line is the lowest one
            if (n !in ToaPuzzles.ADDITION_MIN..ToaPuzzles.ADDITION_MAX) continue
            lines++
            if (a.bottom > (best?.bottom ?: -1)) best = ChatNumber(n, 0, a.bottom, a.h)
        }
        return best?.let { ChatNumber(it.number, lines, it.bottom, it.tall) }
    }

    // A number line in the chat: the lowest one's number, how many show, how far down the lowest is, and how tall its digits are (pixels)
    class ChatNumber(val number: Int, val lines: Int, val bottom: Int, val tall: Int)

    // Which number in the chat is this raid's. The last raid's can still be there when you get to the puzzle, before you've read the tablet: a
    // number that shows on arriving doesn't count until another line has been added below it (reading the tablet always adds one).
    class NumberMemory {
        private var arrived = false             // just come to the puzzle (or it's in sight again), and the chat not looked at yet
        private var unseen = false              // ...and what was in the chat before isn't known
        private var lookedAt = Long.MIN_VALUE / 2   // when the chat was last looked at
        private var old: ChatNumber? = null     // the line that was there already, where it was last
        private var taken = 0                   // the last number that counted, and when it was last seen
        private var takenAt = 0L

        // The number that was there already, as long as there's no new one: perhaps you read the tablet before Watch saw where you are
        val already: Int? get() = old?.number

        // You've come to the puzzle while Watch was on. (Or it was only out of sight for a moment, as close up at the tablet: then what was in the chat is
        // still known, and a number that has come since is this raid's.)
        fun arrive(now: Long) {
            arrived = true
            if (now - lookedAt >= SAME_VISIT_MS) { unseen = true; old = null }
        }

        // Adds a look at the chat (`read`: null if no number shows). The number to use, or null if there's nothing new.
        fun add(read: ChatNumber?, now: Long): Int? {
            val first = arrived; val before = !unseen
            arrived = false; unseen = false; lookedAt = now
            if (read == null) return null
            // (a chat full of them: one more would look the same, and so many can't be the last raid's)
            val full = read.lines >= MANY_LINES
            // (away from the puzzle for a moment and back: it's still this raid's)
            val known = read.number == taken && now - takenAt < NEW_RAID_MS
            if (!before && !known && !full) { old = read; return null }
            old?.let { o ->
                val same = !full && read.number == o.number && read.lines <= o.lines && read.bottom <= o.bottom + o.tall / 2
                old = if (same) read else null
                if (same) return null
            }
            takenAt = now
            if (read.number == taken && !first) return null
            taken = read.number
            return taken
        }
    }

    private const val SAME_VISIT_MS = 60_000L
    private const val MANY_LINES = 5            // (the chat shows seven, and the last raid's end and this one's start take three)

    // Which digit a red shape is, or null if it isn't much like any of them
    private fun readDigit(labels: IntArray, w: Int, g: Glyph): Int? {
        // How much of each square of an 8×12 grid over the shape is filled (sampled 4×4 times per square)
        val filled = FloatArray(GRID_W * GRID_H)
        for (i in 0 until GRID_H) for (j in 0 until GRID_W) {
            var n = 0
            for (a in 0 until 4) for (b in 0 until 4) {
                val x = g.left + ((j + (b + 0.5f) / 4) / GRID_W * g.w).toInt()
                val y = g.top + ((i + (a + 0.5f) / 4) / GRID_H * g.h).toInt()
                if (labels[y * w + x] == g.label) n++
            }
            filled[i * GRID_W + j] = n / 16f
        }
        val shape = g.w.toFloat() / g.h
        var best = -1
        var bestErr = Float.MAX_VALUE
        for (d in 0..9) {
            var err = 20f * abs(shape - DIGIT_SHAPE[d])
            for (k in filled.indices) err += abs(filled[k] - (DIGITS[d][k] - '0') / 9f)
            if (err < bestErr) { bestErr = err; best = d }
        }
        return if (bestErr <= MAX_DIGIT_ERROR) best else null
    }

    // ---------------- Matching puzzle ----------------
    // Two 3×3 boards of tiles, two floor tiles apart, either side of a statue. A tile is plain grey until
    // you step on it, then shows a dull yellow symbol on purple until you step on the next tile; matched
    // tiles glow pale. The camera follows you, so where they are is worked out for every picture (ScabarasReader).

    // Where the boards are on screen: each board's middle tile, and the step from one tile to the next
    // going right (col) and down (row) on their map. Board 0 is the left one.
    class MatchBoards(
        val cx: FloatArray, val cy: FloatArray,
        val colX: FloatArray, val colY: FloatArray,
        val rowX: FloatArray, val rowY: FloatArray
    ) {
        // Tile t (0-8 left board, 9-17 right, left to right and top to bottom) on screen
        fun tileX(t: Int): Float { val b = t / 9; val c = t % 9; return cx[b] + (c % 3 - 1) * colX[b] + (c / 3 - 1) * rowX[b] }
        fun tileY(t: Int): Float { val b = t / 9; val c = t % 9; return cy[b] + (c % 3 - 1) * colY[b] + (c / 3 - 1) * rowY[b] }
    }

    // What one tile shows: still grey (HIDDEN), glowing (MATCHED), a symbol (with how sure, 0 to 1), or can't tell
    enum class TileState { HIDDEN, MATCHED, SYMBOL, UNKNOWN }
    class MatchTile(val state: TileState, val symbol: ToaPuzzles.Symbol? = null, val sure: Float = 0f)

    // The plain grey of a tile not stepped on yet
    private fun hiddenGrey(c: Int): Boolean {
        val r = red(c); val g = green(c); val b = blue(c)
        return abs(r - 93) <= 7 && abs(g - 86) <= 7 && abs(b - 74) <= 7 && r - b in 12..26
    }

    // ---- Reading one tile ----

    private const val TILE_GRID = 12   // a tile is looked at as a 12×12 grid of points, about one floor tile wide

    // The purple behind a revealed symbol
    private fun tilePurple(c: Int): Boolean {
        val r = red(c); val g = green(c); val b = blue(c)
        return r in 40..100 && b >= 0.6f * r && b <= r && r - g >= 8
    }

    // What one tile shows. `allowed` = the symbols it could be.
    fun readMatchTile(p: LightBoxReader.PixelSource, boards: MatchBoards, t: Int, skip: Skip,
                      allowed: Collection<ToaPuzzles.Symbol>): MatchTile {
        // Each point is symbol (dull yellow), tile (purple), or neither: something in front, like your character.
        // Only symbol and tile points are compared, so a symbol partly hidden can still be recognised.
        val yellow = BooleanArray(TILE_GRID * TILE_GRID)
        val seen = BooleanArray(TILE_GRID * TILE_GRID)
        // (zoomed out, a thin outline like the diamond's can fall between the points: then they're tried half a step over)
        for (shift in 0..3) {
            val tile = look(p, boards, t, skip, (shift % 2) * 0.5f, (shift / 2) * 0.5f, yellow, seen)
            if (tile != TileState.SYMBOL) return MatchTile(tile)
            recogniseSymbol(yellow, seen, allowed)?.let { (symbol, sure) -> return MatchTile(TileState.SYMBOL, symbol, sure) }
        }
        return MatchTile(TileState.UNKNOWN)
    }

    // What a tile looks like, and which of its points show its symbol (`yellow`) or either that or the tile (`seen`), with the points moved over by
    // part of a step
    private fun look(p: LightBoxReader.PixelSource, boards: MatchBoards, t: Int, skip: Skip, overX: Float, overY: Float,
                     yellow: BooleanArray, seen: BooleanArray): TileState {
        val b = t / 9
        val tx = boards.tileX(t); val ty = boards.tileY(t)
        yellow.fill(false); seen.fill(false)
        var hidden = 0; var dull = 0; var pale = 0; var purple = 0; var known = 0
        for (i in 0 until TILE_GRID) for (j in 0 until TILE_GRID) {
            // a symbol fills about one floor tile: half the step between puzzle tiles
            val fj = ((j + 0.5f + overX) / TILE_GRID - 0.5f) * 0.45f
            val fi = ((i + 0.5f + overY) / TILE_GRID - 0.5f) * 0.45f
            val x = (tx + fj * boards.colX[b] + fi * boards.rowX[b]).toInt()
            val y = (ty + fj * boards.colY[b] + fi * boards.rowY[b]).toInt()
            if (x < 0 || y < 0 || x >= p.width || y >= p.height || skip.at(x, y)) continue
            known++
            val c = p.rgb(x, y)
            val k = i * TILE_GRID + j
            when {
                hiddenGrey(c) -> hidden++
                yellowish(c) -> {
                    // (a glow is bright: about 205,173,72. A dimmer pale yellow is the edge of a symbol, blended with the purple round it.)
                    if (blue(c) >= 0.25f * red(c) && red(c) > 180) pale++ else { dull++; yellow[k] = true; seen[k] = true }
                }
                tilePurple(c) -> { seen[k] = true; purple++ }
            }
        }
        val all = TILE_GRID * TILE_GRID
        if (known < all / 2) return TileState.UNKNOWN
        // A real tile, glowing or showing a symbol, sits on its purple background. The minimap, orbs or
        // inventory can cover a tile with pale or yellow colours, but not with that purple.
        val onTile = purple >= all / 5
        return when {
            onTile && pale >= all * 6 / 100 -> TileState.MATCHED
            onTile && dull >= all * 5 / 100 -> TileState.SYMBOL
            hidden >= all * 3 / 10 -> TileState.HIDDEN
            else -> TileState.UNKNOWN
        }
    }

    // All 18 tiles, as Watch reads them from one picture
    fun readMatchTiles(p: LightBoxReader.PixelSource, boards: MatchBoards, skip: Skip,
                       allowed: Collection<ToaPuzzles.Symbol>): List<MatchTile> = (0 until 18).map { readMatchTile(p, boards, it, skip, allowed) }

    // ---- What Watch remembers from one picture to the next ----
    // Kept here (no Android parts) so the PC replay test follows exactly the same rules as the app.

    private const val VERY_CLEAR = 0.9f        // a symbol seen this surely needs no second look (another player's knives once passed for a foot at 0.84)
    private const val MATCH_GLOW_MS = 800L     // a tile must glow this long to count as matched
    private const val SOLO_LEFT = 10           // the tiles a solo raid has left to match
    private const val LONE_GLOW_MS = 4_000L    // …or this long if its partner can't be seen
    private const val NEW_RAID_MS = 10 * 60_000L   // Watch started this long after the last picture: a new raid
    // The symbols that can turn up in a solo raid (the other four pairs start matched)
    private val SOLO_SYMBOLS = listOf(ToaPuzzles.Symbol.DIAMOND, ToaPuzzles.Symbol.KNIVES, ToaPuzzles.Symbol.STAR,
        ToaPuzzles.Symbol.WIGGLE, ToaPuzzles.Symbol.FOOT)

    // The matching boards as far as they're known. `now` is in milliseconds: the phone's clock in the app, the
    // picture's time in a replay.
    class MatchMemory {
        val symbols = HashMap<Int, ToaPuzzles.Symbol>()   // what's been seen on each tile
        val done = HashSet<Int>()                          // matched tiles
        var active: Int? = null                            // the tile flipped last
            private set
        private val votes = HashMap<Int, IntArray>()       // per tile: how many pictures showed each symbol
        private val glowSince = HashMap<Int, Long>()       // per tile: when it started glowing (it must keep glowing to count)
        private val glowNearUi = HashSet<Int>()            // glowing tiles seen near the game's buttons (orbs, minimap, inventory)
        private var soloRaid: Boolean? = null              // four pairs already matched on each board when watching began
        private var lastShowing = emptyList<Int>()         // the tiles showing a symbol in the last picture
        private var lastLook = 0L                          // when the last picture was added (0 = never)
        // the last picture showed a symbol not settled yet: Watch looks again straight away, before you step off it
        var unsure = false
            private set

        // The symbols a tile could show: in a solo raid, only the five that start unmatched
        val allowed: List<ToaPuzzles.Symbol> get() = if (soloRaid == true) SOLO_SYMBOLS else ToaPuzzles.MATCHING_SYMBOLS

        // Watch is starting (`now`: the time, as for merge). Glows have to be seen afresh. Solo or not is decided again
        // only if nothing is known yet: Watch started again partway through a group raid would see four or more pairs
        // matched and think it solo. More than 10 minutes since the last picture is a new raid (Clear wasn't tapped):
        // a matching room never takes that long, so what's remembered is from the last one and is forgotten.
        fun startWatch(now: Long = 0L) {
            if (lastLook > 0L && now - lastLook > NEW_RAID_MS) { symbols.clear(); done.clear(); votes.clear(); active = null }
            glowSince.clear(); glowNearUi.clear(); lastShowing = emptyList()
            if (symbols.isEmpty() && done.isEmpty()) soloRaid = null
        }

        // Forget everything
        fun clear() { symbols.clear(); done.clear(); votes.clear(); active = null; lastLook = 0L; startWatch() }

        // Adds what one picture showed. `screenW` is the screen's width, to tell where the game's buttons are.
        // True if anything changed.
        fun merge(tiles: List<MatchTile>, boards: MatchBoards, screenW: Int, now: Long): Boolean {
            // decided from the first clear look: solo raids start with four pairs matched
            // (exactly four pairs, 8 tiles, start matched; 7 if one is hidden. More can only be a group raid well on.)
            // (a look that sees only part of the boards can't say it's not a solo raid)
            if (soloRaid == null) {
                val glowing = tiles.count { it.state == TileState.MATCHED }
                if (glowing in 7..8) soloRaid = true
                else if (glowing > 8 || tiles.count { it.state == TileState.HIDDEN || it.state == TileState.SYMBOL } > SOLO_LEFT) soloRaid = false
            }
            lastLook = now
            // The game's buttons down the right of the screen (orbs, minimap, inventory) and down the left can look
            // like a glowing tile; a glow seen there needs a partner to count
            fun nearUi(t: Int) = boards.tileX(t) !in (screenW * 0.1f)..(screenW * 0.72f)
            var changed = false
            unsure = false
            // the tile you've just flipped (it shows its symbol while you stand on it). If two show one (another
            // player's, or the last one not faded yet), one that has just appeared is the one flipped; otherwise the
            // one already marked stays marked, so it doesn't flicker.
            val showing = (0 until 18).filter { tiles[it].state == TileState.SYMBOL }
            val appeared = showing.filter { it !in lastShowing }
            val pick = if (appeared.isNotEmpty()) (if (active in appeared) active else appeared.first())
                       else if (active in showing) active else showing.firstOrNull()
            if (pick != null && pick != active) { active = pick; changed = true }
            lastShowing = showing
            for (t in 0 until 18) {
                val tile = tiles[t]
                when (tile.state) {
                    // A glowing tile is only counted as matched once it has glowed steadily for a while and has a
                    // partner on the other board (see settlePairs). A matched tile then stays matched: one seen through
                    // the see-through inventory can look grey.
                    TileState.MATCHED -> if (t !in done) {
                        glowSince.getOrPut(t) { now }
                        if (nearUi(t)) glowNearUi.add(t)
                    }
                    TileState.HIDDEN -> { glowSince.remove(t); glowNearUi.remove(t) }
                    // (a matched tile glows for good, so a symbol on one is something in front of it: the inventory or a button)
                    TileState.SYMBOL -> if (t !in done) {
                        glowSince.remove(t)
                        glowNearUi.remove(t)
                        val sym = tile.symbol ?: run { unsure = true; continue }
                        val k = ToaPuzzles.MATCHING_SYMBOLS.indexOf(sym)
                        val v = votes.getOrPut(t) { IntArray(9) }
                        v[k]++
                        // the symbol most pictures agreed on, once at least two did (or one was very clear)
                        val best = v.indices.maxBy { v[it] }
                        // (one very clear look is enough, but only for the symbol it actually saw: on a tie, the
                        // list's first symbol would otherwise be taken on another symbol's clear look)
                        if (v[best] < 2 && !(best == k && tile.sure >= VERY_CLEAR)) { unsure = true; continue }
                        val chosen = ToaPuzzles.MATCHING_SYMBOLS[best]
                        if (symbols[t] == chosen) continue
                        // each board has each symbol once: keep whichever tile it was seen on more
                        val rival = ToaPuzzles.matchBoardOf(t).firstOrNull { it != t && symbols[it] == chosen }
                        if (rival != null) {
                            if ((votes[rival]?.get(best) ?: 0) > v[best]) continue
                            symbols.remove(rival)
                        }
                        symbols[t] = chosen
                        changed = true
                    }
                    TileState.UNKNOWN -> {}
                }
            }
            if (settlePairs(now)) changed = true
            return changed
        }

        // Tiles become matched in pairs, one on each board, at the same moment. So a tile that has glowed steadily
        // is only marked matched together with a partner: the tile with the same symbol on the other board, if that's
        // known; otherwise another steadily glowing tile on the other board. A lone glow is something in front of the
        // tile (the orbs by the minimap can look like one), not a match. True if anything changed.
        private fun settlePairs(now: Long): Boolean {
            val steady = glowSince.filter { (t, since) -> t !in done && now - since >= MATCH_GLOW_MS }.keys.toMutableSet()
            var changed = false
            fun pair(a: Int, b: Int) {
                done.add(a); done.add(b)
                steady.remove(a); steady.remove(b)
                glowSince.remove(a); glowSince.remove(b)
                changed = true
            }
            // a tile whose symbol is known: with that symbol's tile on the other board, or else with a glowing tile
            // there whose symbol was never seen (matched as soon as you stepped on it)
            for (t in steady.sorted()) {
                if (t !in steady) continue
                val sym = symbols[t] ?: continue
                val partner = ToaPuzzles.otherMatchBoard(t).firstOrNull { symbols[it] == sym }
                if (partner != null) {
                    if (partner in steady || partner in done) pair(t, partner)
                } else {
                    ToaPuzzles.otherMatchBoard(t).firstOrNull { it in steady && symbols[it] == null }?.let {
                        symbols[it] = sym
                        pair(t, it)
                    }
                }
            }
            // tiles whose symbols were never seen (like the pairs a solo raid starts with): pair them up across boards
            val left = steady.filter { it < 9 && symbols[it] == null }.sorted()
            val right = steady.filter { it >= 9 && symbols[it] == null }.sorted()
            for (i in 0 until minOf(left.size, right.size)) pair(left[i], right[i])
            // Its partner may be out of sight (behind the inventory, or off the screen): a tile that has glowed
            // steadily for longer, never near the game's buttons, counts by itself. (The pairs a raid starts with.)
            for (t in steady.toList()) {
                if (t in glowNearUi || symbols[t] != null) continue
                if (now - (glowSince[t] ?: now) < LONE_GLOW_MS) continue
                done.add(t); glowSince.remove(t); changed = true
            }
            return changed
        }

        // Tapped in by hand (the page's Solve manually): `sym` on tile t. The same symbol again rubs it out; and as each
        // board has each symbol once, it comes off any other tile on t's board.
        fun tapSymbol(t: Int, sym: ToaPuzzles.Symbol) {
            if (symbols[t] == sym) { erase(t); return }
            ToaPuzzles.matchBoardOf(t).filter { symbols[it] == sym }.forEach { erase(it) }
            symbols[t] = sym
            active = t
        }

        // Tapped by hand: tile t's pair is matched, or (if it was) not any more
        fun tapMatched(t: Int) {
            val sym = symbols[t] ?: return
            val pair = (0 until 18).filter { symbols[it] == sym }
            if (t in done) done.removeAll(pair.toSet()) else done.addAll(pair)
        }

        // Tapped by hand: tile t rubbed out
        fun erase(t: Int) { symbols.remove(t); done.remove(t) }

        // The tile you've just flipped and its match on the other board, if that's known and not matched yet
        fun activePair(): Pair<Int, Int>? {
            val a = active ?: return null
            val sym = symbols[a] ?: return null
            val b = ToaPuzzles.otherMatchBoard(a).firstOrNull { symbols[it] == sym } ?: return null
            if (a in done && b in done) return null
            return a to b
        }
    }

    // How alike a seen symbol is to a sample (0 to 1), counting only the points that could be seen. The sample
    // is tried at each quarter turn (the camera may face any way) and nudged up to two points each way (the
    // board's tile middles are only roughly right).
    // (`yellow` and `seen`: a number for each row, a bit for each point, so a whole row is compared at once)
    private fun likeness(yellow: IntArray, seen: IntArray, sample: Sample): Float {
        val n = TILE_GRID
        val seenYellow = yellow.sumOf { it.countOneBits() }
        var best = 0f
        for (turn in 0..3) for (dy in -2..2) for (dx in -2..2) {
            var both = 0; var sampleSeen = 0
            for (i in maxOf(0, dy) until minOf(n, n + dy)) {
                // the sample's points that land on this row
                val row = sample.turned[turn * n + i - dy]
                val there = (if (dx >= 0) row shl dx else row shr -dx) and seen[i]
                sampleSeen += there.countOneBits(); both += (there and yellow[i]).countOneBits()
            }
            val score = 2f * both / (seenYellow + sampleSeen).coerceAtLeast(1)
            if (score > best) best = score
        }
        return best
    }

    // One of SYMBOL_SAMPLES: its rows at each quarter turn, a bit for each point (bit 0 = the leftmost)
    private class Sample(val symbol: ToaPuzzles.Symbol, bits: String) {
        val turned = IntArray(4 * TILE_GRID)
        init {
            val n = TILE_GRID
            for (turn in 0..3) for (i in 0 until n) for (j in 0 until n) {
                val from = when (turn) {
                    0 -> i * n + j
                    1 -> j * n + n - 1 - i
                    2 -> (n - 1 - i) * n + n - 1 - j
                    else -> (n - 1 - j) * n + i
                }
                if (bits[from] == '1') turned[turn * n + i] = turned[turn * n + i] or (1 shl j)
            }
        }
    }
    private fun rows(points: BooleanArray) = IntArray(TILE_GRID) { i ->
        var row = 0
        for (j in 0 until TILE_GRID) if (points[i * TILE_GRID + j]) row = row or (1 shl j)
        row
    }

    // Which symbol it is, and how sure (0 to 1); null if it isn't clearly one of `allowed`
    private fun recogniseSymbol(yellow: BooleanArray, seen: BooleanArray, allowed: Collection<ToaPuzzles.Symbol>): Pair<ToaPuzzles.Symbol, Float>? {
        if (yellow.count { it } < 8) return null   // too little of it showing
        val best = HashMap<ToaPuzzles.Symbol, Float>()
        val yellowRows = rows(yellow); val seenRows = rows(seen)
        for (sample in symbolSamples) {
            if (sample.symbol !in allowed) continue
            val l = likeness(yellowRows, seenRows, sample)
            if (l > (best[sample.symbol] ?: -1f)) best[sample.symbol] = l
        }
        val ranked = best.entries.sortedByDescending { it.value }
        val top = ranked.firstOrNull() ?: return null
        val runnerUp = ranked.getOrNull(1)?.value ?: 0f
        if (top.value < 0.6f || top.value - runnerUp < 0.05f) return null
        return top.key to top.value
    }

    // Each symbol as seen on the owner's phone (matching and addition rooms, several camera angles): which of
    // a tile's 12×12 points are symbol (1)
    private val symbolSamples: List<Sample> by lazy {
        SYMBOL_SAMPLES.map { line -> line.split(":").let { (name, bits) -> Sample(ToaPuzzles.Symbol.valueOf(name), bits) } }
    }

    private val SYMBOL_SAMPLES = arrayOf(
        "DIAMOND:000000000000000000000000000000000000000001100000000011011000000100001100000100001100000011011000000001110000000000000000000000000000000000000000",   // match2_sym1
        "FOOT:000000000000000000000000000111100000000111100000000111100000000111100000000111100000001111100000011111100000000000000000000000000000000000000000",   // match2_sym3
        "KNIVES:000000000000000000000000000000000000000000000000000000100010000000100110000001100110000001100110000000100010000000100010000000000010000000000000",   // match2_sym5
        "WIGGLE:000000000000000000000000000000000000000000000000000000000000001001100100001111111100000010010000000000000000000000000000000000000000000000000000",   // match2_sym6
        "KNIVES:000000000000000000000000000000000000000000100010000001100110000001100110000011100110000011101110000001100010000000100010000000100010000000000000",   // match_04
        "FOOT:000000000000000001110000000011110000000011110000000011110000000011110000000011110000001111110000000000000000000000000000000000000000000000000000",   // match_05
        "DIAMOND:000000000000000000000000000001100000000110110000001100001000001100011000000011110000000001000000000000000000000000000000000000000000000000000000",   // match_06
        "STAR:000000000000000000000000000011000000000011000000001111100000011111111000000111100000000111000000000010000000000010000000000000000000000000000000",   // match_09
        "FOOT:000000000000000000000000000000000000000000111000000000111000000000111000000000111000000001111000000000111000000000000000000000000000000000000000",   // add_6 00
        "LINE:000000000000000000000000000000000000000000110000000000110000000000110000000000110000000001100000000000110000000000110000000000000000000000000000",   // add_6 01
        "HAND:000000000000000000000000000000000000000000000000000011110000000011110000001011110000001011110000000111110000000111110000000001100000000001100000",   // add_6 02
        "DIAMOND:000000000000000000000000000000000000000000000000000000000000000011100000000110011000001100001100000110011000000001100000000000000000000000000000",   // add_6 03
        "KNIVES:000000000000000000000000000001000100000011001100000011011000000011011100000011001100000001001000000001001000000000000000000000000000000000000000",   // add_6 10
        "LINE:000000000000000000000000000001100000000001110000000001100000000001100000000001100000000001100000000001100000000000100000000000000000000000000000",   // add_6 11
        "WIGGLE:000000000000000000000000000000000000000000000000000000000000001101100110000110011000000000000000000000000000000000000000000000000000000000000000",   // add_6 12
        "KNIVES:000000000000000000000000000000000000000010001000000110001000000110011000000110011000000110011000000010001000000010001000000010001000000000000000",   // add_6 13
        "DIAMOND:000000000000000000000000000000000000000000000000000000100000000001110000000011011000001100000100000010001100000001110000000000100000000000000000",   // add_6 14
        "CROOK:000000000000000001111000000001001000000001001000000001001000000001000000000001000000000001000000000000000000000000000000000000000000000000000000",   // add_6 20
        "DIAMOND:000000000000000000000000000000100000000011110000000110001000000100001100000010011000000001100000000000000000000000000000000000000000000000000000",   // add_6 21
        "CROOK:000000000000000000000000000000000000000011111000000011001000000011001000000011001000000011000000000011000000000011000000000011000000000000000000",   // add_6 23
        "HAND:000000000000000000000000000000000000000000000000000001111000000001111000000101111000000101111000000111111000000011111000000001111000000000111000",   // add_6 24
        "BIRD:000000000000000010000000000111000000000111000000000111100000000111110000000011111000000001111100000000010000000000010000000000000000000000000000",   // add_6 31
        "BIRD:000000000000000000000000000010000000000111000000000011000000000111100000000011110000000011111000000000111100000000010000000000011000000000000000",   // add_6 32
        "KNIVES:000000000000000000000000000000000000000010000000000010001000000110001100000110011100000110011100000010001100000011000100000010000100000000000100",   // add_6 33
        "FOOT:000000000000000000000000000000000000000000000000000000111000000000111000000000111000000000111100000000111100000001111100000011111100000000000000",   // add_6 34
        "FOOT:000000000000000011110000000011110000000011110000000011110000000011110000000111110000000000010000000000000000000000000000000000000000000000000000",   // add_6 40
        "CROOK:000000000000000000000000000011110000000010010000000010010000000010010000000010000000000010000000000010000000000010000000000000000000000000000000",   // add_6 41
        "WIGGLE:000000000000000000000000000000000000000000000000000000000000011000100010000111110110000010011000000000000000000000000000000000000000000000000000",   // add_6 42
        "BIRD:000000000000000000000000000000000000000000000000000011000000000111100000000011100000000011110000000011111000000001111100000000111110000000001000",   // add_6 43
        "LINE:000000000000000000000000000000000000000000000000000000000000000000011000000000011000000000011000000000011000000000011000000000011000000000011000",   // add_6 44
        "STAR:000000000000000000000000000000100000000001110000000111110000000111111100000001111000000001100000000000000000000000000000000000000000000000000000",   // star2
    )
}
