package com.sinat.osrsbubbletool

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

// Better GE: while it's on, shows each item's live prices in the game's Grand Exchange window: the last instant buy
// and instant sell with how long ago, how many were traded in the last day, the buy limit, and a small graph of the
// day; tap them for a bigger graph (day, week, month, year). The item is read from its name on the screen
// (GeReader), the prices come from the OSRS Wiki (GePrices), and they're drawn over the window (BetterGeOverlay).
// It only draws: nothing is ever tapped in the game. Turned off by hand only (owner's decision, December 2026).
// The window also has a search box, to look any item up by hand. The plan: .scratch/better-ge/spec.md.
class BetterGeTool(
    private val context: Context,
    private val windowManager: WindowManager,
    private val capture: CaptureManager,
    private val hideWindow: () -> Unit
) {
    companion object {
        const val LOOK_MS = 500L           // the GE window is open: two looks a second, so the prices follow the item
        const val SEARCH_MS = 1_000L       // no GE window just now: one look a second
        const val AWAY_MS = 2_000L         // none for a while: one look every 2 seconds, the capture resting in between
        const val AWAY_AFTER_MS = 10_000L  // ...once there's been none for this long
        const val WAKE_AHEAD_MS = 200L     // the capture starts again this long before a look after resting
        const val RETRY_MS = 100L          // no fresh picture just after waking: try again this much later,
        const val RETRIES = 3              // at most this many times
        const val GONE_MS = 1_500L         // the window not seen for this long: the prices go (one odd look keeps them)
        const val FRESH_MS = 60_000L       // prices are asked for again after a minute (the wiki's own pages: the same)
        const val MOVED_PX = 3.0           // the window moved more than this: the prices are placed again
        // The big graph's place, in game pixels: over the chat (top left on the phone), from the mock-up
        // (250, 14, 930 x 316 screen pixels on the owner's phone), and never down over the GE window
        const val BIG_LEFT = 116.0
        const val BIG_TOP = 6.0
        const val BIG_WIDTH = 430.0
        const val BIG_HEIGHT = 146.0
        const val ABOVE_WINDOW = -14.0     // the GE window's top edge, from its title's top
    }

    private val handler = Handler(Looper.getMainLooper())
    private val ui = Ui(context)
    private val net = Executors.newSingleThreadExecutor()
    private val agent = GePrices.userAgent(
        try { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" })

    // The item list and the font's letters (read once, the first time they're needed; the Catalog is shared by the
    // worker threads and the search box: its lists never change, and the name shapes it keeps are locked). Making it
    // reads about 4,500 names and measures each one, too slow for the main thread: the worker thread makes it on its
    // first look, and the search box has it made on a thread of its own (catalogReady).
    private val catalogMaker = lazy {
        val letters = GeReader.readLetters(context.assets.open("ge/letters.tsv").bufferedReader().use { it.readText() })
        val items = GeReader.readItems(context.assets.open("ge/items.tsv").bufferedReader().use { it.readText() })
        GeReader.Catalog(items, letters)
    }
    private val catalog: GeReader.Catalog by catalogMaker
    private var catalogLoading = false   // main thread only
    private var catalogFailed = false

    // For the main thread: the item list if it's made already. If not, null, and it's made on a thread of its own;
    // the search results are shown again once it's there.
    private fun catalogReady(): GeReader.Catalog? {
        if (catalogMaker.isInitialized()) return catalog
        if (!catalogLoading && !catalogFailed) {
            catalogLoading = true
            Thread({
                val ok = runCatching { catalogMaker.value }.isSuccess
                handler.post {
                    catalogLoading = false
                    catalogFailed = !ok
                    if (!destroyed) showResults()
                }
            }, "Better GE item list").start()
        }
        return null
    }

    private val overlay: BetterGeOverlay = BetterGeOverlay(context, windowManager,
        onOpenGraph = { openBig() }, onSpan = { s -> bigSpan = s; openBig() }, onCloseGraph = { overlay.hideBig() })

    private var running = false
    private var destroyed = false
    private var holder: LinearLayout? = null
    private var note: String? = null
    private var resting = false
    private var retries = 0

    private val captureStopped: () -> Unit = {
        if (!destroyed && running) stop("Screen capture is off. Tap Start to turn it back on.")
    }

    init {
        capture.addStopListener(captureStopped)
    }

    // ---------------- Prices (asked for on the `net` thread, kept for a minute) ----------------

    private class Kept(val at: Long, val value: Any)
    private val kept = HashMap<String, Kept>()   // main thread only

    // Gets something from the wiki (or from what was kept, if it's under a minute old), then `done` on the main
    // thread with it, or with null and a message if it couldn't be had
    private fun <T : Any> ask(key: String, fetch: () -> T, done: (T?, String?) -> Unit) {
        val now = SystemClock.uptimeMillis()
        kept[key]?.let { k ->
            if (now - k.at < FRESH_MS) {
                @Suppress("UNCHECKED_CAST")
                done(k.value as T, null); return
            }
        }
        if (kept.size > 60) kept.clear()   // (only a few items are looked at a time)
        net.execute {
            val got = try { fetch() } catch (e: Exception) { null }
            handler.post {
                if (destroyed) return@post
                if (got != null) kept[key] = Kept(SystemClock.uptimeMillis(), got)
                done(got, if (got == null) "Couldn't reach the wiki's prices." else null)
            }
        }
    }

    private fun latestOf(id: Int, done: (GePrices.Latest?, String?) -> Unit) =
        ask("latest $id", { GePrices.latest(id, agent) }, done)

    private fun seriesOf(id: Int, span: GePrices.Span, done: (List<GePrices.Point>?, String?) -> Unit) =
        ask("series $id ${span.name}", { GePrices.series(id, span, agent) }, done)

    // ---------------- Window contents ----------------

    private var query = ""
    private var picked: GeReader.Item? = null        // the item looked up by hand
    private var pickedLatest: GePrices.Latest? = null
    private var pickedSeries: List<GePrices.Point>? = null
    private var pickedDay: List<GePrices.Point>? = null
    private var pickedSpan = GePrices.Span.DAY
    private var pickedMessage: String? = null
    private var results: LinearLayout? = null
    private var pickedBox: LinearLayout? = null

    fun buildView(): View {
        holder = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.SURFACE)
            setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8))
        }
        show()
        return ScrollView(context).apply {
            setBackgroundColor(Palette.SURFACE)
            addView(holder)
        }
    }

    private fun full() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { topMargin = ui.dp(6) }

    private fun show() {
        val h = holder ?: return
        h.removeAllViews()
        if (running) {
            h.addView(ui.tipBox("Better GE is on") {
                addView(ui.text(statusWords(), 13f).also { statusView = it })
            }, full())
        } else {
            h.addView(ui.note("Shows live prices in the Grand Exchange window. Tap them for a bigger graph."), full())
        }
        h.addView(if (running) ui.button("Stop", Ui.ButtonStyle.DANGER) { stop(null) }
                  else ui.button("Start", Ui.ButtonStyle.GOLD) { start() }, full())
        note?.let { h.addView(if (it.startsWith("Waiting")) ui.note(it) else ui.banner(it), full()) }

        // Looking an item up by hand
        h.addView(ui.textBox("Look up an item").apply {
            setText(query)
            setSingleLine()
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString().orEmpty()
                    showResults()
                }
            })
        }, full().apply { topMargin = ui.dp(12) })
        results = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        h.addView(results, full().apply { topMargin = 0 })
        pickedBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        h.addView(pickedBox, full())
        showResults()
        showPicked()
    }

    // The names that match what's typed: those starting with it first, then those with it anywhere (at most 6)
    private fun showResults() {
        val box = results ?: return
        box.removeAllViews()
        val q = query.trim().lowercase()
        if (q.length < 2 || picked?.name?.lowercase() == q) return
        val cat = catalogReady()
        if (cat == null) {
            // (shown again by itself once the list is ready; the box keeps taking typing meanwhile)
            box.addView(ui.note(if (catalogFailed) "Couldn't read the item list." else "Reading the item list…")
                .apply { setPadding(0, ui.dp(6), 0, 0) })
            return
        }
        val names = cat.byName.keys
        val found = (names.filter { it.lowercase().startsWith(q) }.sortedBy { it.length } +
                     names.filter { !it.lowercase().startsWith(q) && q in it.lowercase() }.sortedBy { it.length })
            .take(6)
        if (found.isEmpty()) { box.addView(ui.note("No tradeable item has that name.").apply { setPadding(0, ui.dp(6), 0, 0) }); return }
        val table = ui.table()
        for (name in found) {
            table.addView(ui.oneLine(ui.text(name, 13f)).apply {
                gravity = Gravity.CENTER_VERTICAL
                minHeight = ui.dp(Ui.TAP_SIZE)
                setPadding(ui.dp(10), 0, ui.dp(10), 0)
                ui.press(this, null)
                setOnClickListener { pick(cat.byName.getValue(name).first()) }
            })
        }
        box.addView(table, full())
    }

    private fun pick(item: GeReader.Item) {
        picked = item
        query = item.name
        pickedLatest = null; pickedSeries = null; pickedDay = null; pickedMessage = null
        show()
        latestOf(item.id) { l, msg -> if (picked === item) { pickedLatest = l; pickedMessage = msg; showPicked() } }
        seriesOf(item.id, GePrices.Span.DAY) { s, msg ->
            if (picked === item) { pickedDay = s; if (pickedSpan == GePrices.Span.DAY) pickedSeries = s; pickedMessage = pickedMessage ?: msg; showPicked() }
        }
        if (pickedSpan != GePrices.Span.DAY) pickSpan(pickedSpan)
    }

    private fun pickSpan(span: GePrices.Span) {
        val item = picked ?: return
        pickedSpan = span
        pickedSeries = null
        showPicked()
        seriesOf(item.id, span) { s, msg ->
            if (picked === item && pickedSpan == span) { pickedSeries = s; pickedMessage = pickedMessage ?: msg; showPicked() }
        }
    }

    // The item looked up: its numbers in a ruled table, then its graph
    private fun showPicked() {
        val box = pickedBox ?: return
        box.removeAllViews()
        val item = picked ?: return
        val shared = catalogReady()?.byName?.get(item.name)?.size ?: 1   // (always made by now: the item came from it)
        val table = ui.table(item.name + if (shared > 1) " (1 of $shared with this name)" else "")
        val now = System.currentTimeMillis() / 1000
        fun row(name: String, value: String, colour: Int = Palette.TEXT) = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6))
            addView(ui.text(name, 13f, colour, 700), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(ui.text(value, 13f))
        }
        val l = pickedLatest
        fun price(v: Long?, t: Long?) = if (v == null) (if (l == null) "…" else "none") else
            GePrices.full(v) + (t?.let { "  (${GePrices.ago(it, now).let { a -> if (a == "now") a else "$a ago" }})" } ?: "")
        // Green for buy and red for sell, here and in the graph: on purpose, to match the panels drawn over the game
        // (owner's decision, 8 December 2026), though the app's colours keep green and red for done and stop elsewhere
        table.addView(row("Instant buy", price(l?.buy, l?.buyTime), Palette.OK))
        table.addView(row("Instant sell", price(l?.sell, l?.sellTime), Palette.BAD))
        table.addView(row("Traded in the last day", pickedDay?.let { GePrices.full(GePrices.tradedInDay(it)) } ?: "…"))
        table.addView(row("Buy limit", item.limit?.let { GePrices.full(it.toLong()) } ?: "not known"))
        box.addView(table, full())
        pickedMessage?.let { box.addView(ui.banner(it), full()) }
        box.addView(ui.choices(GePrices.Span.entries.map { it to it.label }, pickedSpan, tick = false) { pickSpan(it) }, full())
        box.addView(GraphView(pickedSeries), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(150)).apply { topMargin = ui.dp(6) })
    }

    // The graph in the tool's window, in the app's own colours
    @SuppressLint("ViewConstructor")
    private inner class GraphView(val points: List<GePrices.Point>?) : View(context) {
        private val labels = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Palette.MUTED
            textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
            typeface = ui.font(400)
        }
        private val area = RectF()
        init {
            background = ui.box(Palette.BG, Palette.RULE)
            contentDescription = "Price graph"
        }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val pad = ui.dp(8).toFloat()
            area.set(pad, pad, width - pad, height - pad)
            val p = points
            if (p == null) { canvas.drawText("Loading…", pad, pad + labels.textSize, labels); return }
            if (p.none { it.buy != null || it.sell != null }) { canvas.drawText("No trades in this time.", pad, pad + labels.textSize, labels); return }
            // (green buy, red sell on purpose, as in the table above)
            PriceGraph.draw(canvas, p, area, Palette.OK, Palette.BAD, ui.dp(2).toFloat(), labels, 72)
        }
    }

    // ---------------- Watching ----------------

    private var status = ""
    private var statusView: android.widget.TextView? = null

    private fun statusWords() = status.ifEmpty { "Open the Grand Exchange and pick an item." }

    // (only the words change: the search box keeps what's being typed)
    private fun setStatus(words: String) {
        if (words == status) return
        status = words
        statusView?.text = statusWords()
    }

    private fun start() {
        note = null
        if (!capture.isActive) {
            note = "Waiting for screen-capture permission..."
            show()
            capture.request { ok ->
                if (destroyed) return@request
                if (ok) start() else { note = "Couldn't turn on screen capture: ${capture.lastError}."; show() }
            }
            return
        }
        running = true
        status = ""
        worker?.quit()
        worker = Worker()
        forget()
        windowSeenAt = SystemClock.uptimeMillis()   // look quickly at first
        capture.matchScreenSize()
        show()
        hideWindow()   // out of the way; tap the bubble to look an item up or to stop
        handler.removeCallbacks(lookRunnable)
        handler.removeCallbacks(wakeRunnable)
        retries = 0
        handler.postDelayed(lookRunnable, LOOK_MS)
    }

    private fun stop(message: String?) {
        running = false
        worker?.quit()
        worker = null
        handler.removeCallbacks(lookRunnable)
        handler.removeCallbacks(wakeRunnable)
        if (resting) { capture.wake(); resting = false }   // (leave it as other tools expect it)
        overlay.hideAll()
        forget()
        note = message
        show()
    }

    // What's shown over the game, on the main thread
    private var window: GeReader.Window? = null         // the GE window last seen
    private var windowSeenAt = 0L
    private var item: GeReader.Item? = null             // the item in it
    private var itemShared = 1                          // how many items have its name
    private var layout: GeReader.Layout? = null         // where its prices are drawn (null: not placed yet)
    private var latest: GePrices.Latest? = null
    private var day: List<GePrices.Point>? = null
    private var message: String? = null
    private var askedAt = 0L                            // when its prices were last asked for
    private var asking = false
    private var bigSpan = GePrices.Span.DAY
    private var generation = 0                          // goes up when the item changes: older answers are dropped

    private fun forget() {
        window = null
        clearItem()
    }

    private fun clearItem() {
        item = null
        layout = null
        latest = null; day = null; message = null
        asking = false
        generation++
        overlay.hideAll()
    }

    // The worker thread: reads each copy of the screen (finding the window, reading the name, measuring the free
    // space), so the main thread never waits on it. Only one look is under way at a time.
    private inner class Worker {
        val thread = HandlerThread("Better GE looks", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
        val handler = Handler(thread.looper)
        val store = ScreenCapturer.FrameStore()
        var last: GeReader.Window? = null     // worker thread only: where the window was
        var fingerprint = 0L                  // ...and what was written where the name is, and what it read as
        var lastName: String? = null
        var lastUnsure = false                // ...and whether a name was written there but couldn't be read surely
        var busy = false                      // main thread only

        fun quit() { thread.quitSafely() }

        // One look at a copied screen. `wantLayout`: also measure where the prices can go.
        fun look(frame: ScreenCapturer.Frame, wantLayout: Boolean): Seen {
            val cat = catalog
            val w = GeReader.findWindow(frame, cat.letters, last)
            last = w
            if (w == null || !w.screen.hasItem) { fingerprint = 0; lastName = null; lastUnsure = false; return Seen(w, null, null) }
            val spot = GeReader.findName(frame, w)
            if (spot == null) { fingerprint = 0; lastName = null; lastUnsure = false; return Seen(w, null, null) }
            val f = GeReader.nameFingerprint(frame, spot, w.scale)
            var changed = false
            if (f != fingerprint) {
                val match = GeReader.readName(frame, w, spot, cat)
                changed = match.name != lastName
                lastName = match.name
                lastUnsure = match.unsure
                fingerprint = f
            }
            // where the prices go: measured when asked, and as soon as the item changes (so they show on this look)
            return Seen(w, lastName, if ((wantLayout || changed) && lastName != null) GeReader.layout(frame, w) else null,
                lastName == null && lastUnsure)
        }
    }

    // `unsure`: an item seems picked, but its name couldn't be read surely
    private class Seen(val window: GeReader.Window?, val name: String?, val layout: GeReader.Layout?, val unsure: Boolean = false)

    private var worker: Worker? = null

    private val lookRunnable = Runnable {
        if (running && !destroyed) lookOnce()
    }

    private fun lookOnce() {
        val w = worker ?: return
        if (capture.gameHidden || !screenOn()) {
            if (window != null) forget()
            afterLook(true)
            return
        }
        if (w.busy) return   // (the look under way times the next one)
        val frame = capture.copy(w.store)
        if (frame == null) { afterLook(false); return }
        val wantLayout = layout == null
        val gen = generation
        w.busy = true
        w.handler.post {
            // (an odd picture that trips the reader: skip this look rather than crash)
            val seen = try { w.look(frame, wantLayout) } catch (e: RuntimeException) { null }
            handler.post {
                if (worker !== w) return@post
                w.busy = false
                if (!running || destroyed) return@post
                if (seen != null) use(seen, gen)
                afterLook(true)
            }
        }
    }

    private fun use(seen: Seen, gen: Int) {
        val now = SystemClock.uptimeMillis()
        val w = seen.window
        if (w == null) {
            if (window != null && now - windowSeenAt > GONE_MS) { forget(); setStatus("") }
            return
        }
        windowSeenAt = now
        val old = window
        window = w
        if (seen.name == null) {
            if (item != null) clearItem()
            setStatus(when {
                !w.screen.hasItem -> ""
                seen.unsure -> "Couldn't read the item name."
                else -> "Pick an item in the Grand Exchange."
            })
            return
        }
        // The window moved (the inventory opened or closed) or changed screen: the prices are placed again
        if (old != null && (old.screen != w.screen || abs(old.middle - w.middle) > MOVED_PX || abs(old.top - w.top) > MOVED_PX)) {
            layout = null
            overlay.hidePanels()
            return
        }
        if (seen.name != item?.name) {
            clearItem()
            val list = catalog.byName[seen.name] ?: return
            item = list.first()
            itemShared = list.size
            setStatus("Showing prices for ${seen.name}.")
            layout = seen.layout
            refresh()
            redraw()
            return
        }
        if (seen.layout != null && gen == generation) layout = seen.layout
        if (now - askedAt > FRESH_MS) refresh()
        redraw()
    }

    // Asks for the item's prices (again, after a minute)
    private fun refresh() {
        val it = item ?: return
        if (asking) return
        asking = true
        askedAt = SystemClock.uptimeMillis()
        val gen = generation
        var left = 2
        fun one() { if (gen != generation) return; if (--left == 0) asking = false; redraw() }
        latestOf(it.id) { l, msg -> if (gen == generation) { latest = l ?: latest; message = msg.takeIf { latest == null } }; one() }
        seriesOf(it.id, GePrices.Span.DAY) { s, _ -> if (gen == generation) day = s ?: day; one() }
    }

    private fun redraw() {
        val it = item
        if (it == null || layout == null) { overlay.hidePanels(); return }
        val shared = if (itemShared > 1) "1 of $itemShared · " else ""
        overlay.show(layout, BetterGeOverlay.Prices(latest, day, day?.let(GePrices::tradedInDay), it.limit,
            message ?: if (latest == null) "Getting prices…" else null, shared))
    }

    // The big graph, over the chat (top left), above the GE window
    private fun openBig() {
        val it = item ?: return
        val w = window ?: return
        val (screenW, _) = fullScreenSize(windowManager)
        val s = w.scale
        val left = BIG_LEFT * s
        val top = BIG_TOP * s
        val bottom = minOf(top + BIG_HEIGHT * s, w.y(ABOVE_WINDOW))
        val right = minOf(left + BIG_WIDTH * s, screenW.toDouble())
        val area = Rect(left.roundToInt(), top.roundToInt(), right.roundToInt(), bottom.roundToInt())
        if (area.height() < ui.dp(90)) return   // (no room above the window)
        val span = bigSpan
        val gen = generation
        overlay.showBig(area, it.name, span, null, null)
        seriesOf(it.id, span) { s2, msg ->
            if (gen == generation && bigSpan == span && overlay.bigShowing) overlay.showBig(area, it.name, span, s2, msg)
        }
    }

    // Times the next look, after one (`looked` = false when there was no new picture)
    private fun afterLook(looked: Boolean) {
        if (!running || destroyed) return
        val now = SystemClock.uptimeMillis()
        val away = now - windowSeenAt > AWAY_AFTER_MS
        if (!looked && resting && retries < RETRIES) {
            retries++
            handler.postDelayed(lookRunnable, RETRY_MS)
            return
        }
        retries = 0
        if (away) {
            capture.rest()
            resting = true
            handler.postDelayed(wakeRunnable, AWAY_MS - WAKE_AHEAD_MS)
            handler.postDelayed(lookRunnable, AWAY_MS)
        } else {
            if (resting) { capture.wake(); resting = false }
            handler.postDelayed(lookRunnable, if (window != null) LOOK_MS else SEARCH_MS)
        }
    }

    private val wakeRunnable = Runnable {
        if (running && !destroyed && !capture.gameHidden && screenOn()) capture.wake()
    }

    private fun screenOn() = context.getSystemService(PowerManager::class.java)?.isInteractive ?: true

    // ---------------- Called by BubbleService ----------------

    // The phone turned: the screen's size changed, so everything is found again
    fun onRotated() {
        if (!running) return
        capture.matchScreenSize()
        forget()
    }

    // Still working with its window closed (the "Better GE Is Running" tag)
    fun isWatching() = running

    fun destroy() {
        destroyed = true
        capture.removeStopListener(captureStopped)
        running = false
        worker?.quit()
        worker = null
        handler.removeCallbacksAndMessages(null)
        overlay.hideAll()
        net.shutdownNow()
    }
}
