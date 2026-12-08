package com.sinat.osrsbubbletool

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.graphics.toColorInt
import kotlin.math.roundToInt

// Better GE's drawing over the game (layout C, the owner's choice, December 2026): the prices in the empty part of
// the Grand Exchange window's name box, with a small graph of the day beside them (or, on a sell offer, where the
// "Convenience fee" line takes the room, right of the Confirm button). Tapping either opens the big graph above the
// GE window, with 1D / 1W / 1M / 1Y and a ✕. Positions are in screen pixels, the same as the screen pictures.
//
// The panels can be tapped, so unlike the solvers' guides these windows take touches: they only ever sit on empty
// parts of the GE window (or above it, for the big graph), where a tap does nothing in the game.
//
// With the whole screen shared, the next look sees these too, so they're drawn in colours the reader ignores: no
// orange, gold or yellow (GeReader.ink counts red well above blue), only white, greys, the app's green and red (with
// plenty of blue in them) and a blue. And they never cover the title or the item's name.
class BetterGeOverlay(private val context: Context, private val windowManager: WindowManager,
                      private val onOpenGraph: () -> Unit, private val onSpan: (GePrices.Span) -> Unit,
                      private val onCloseGraph: () -> Unit) {

    companion object {
        // Fixed colours (the panels sit on the game, so they're the dark look in light mode too)
        private val PANEL = "#1D1B18".toColorInt()
        private val EDGE = "#8A7F72".toColorInt()
        private val TEXT = "#F3EEE7".toColorInt()
        private val MUTED = "#BFB7AC".toColorInt()
        val BUY = "#86CF8A".toColorInt()
        val SELL = "#F4938A".toColorInt()
        private val RULE = "#3E3A34".toColorInt()
        private val PICKED = "#46413A".toColorInt()
        private const val PANEL_ALPHA = 235
    }

    // What the panels show: the prices (null = not here yet) and the day's graph, or a message instead
    // (`shared`: put before the amounts when other items have the same name, like "1 of 4 · ")
    class Prices(val latest: GePrices.Latest?, val day: List<GePrices.Point>?, val traded: Long?, val limit: Int?,
                 val message: String?, val shared: String = "")

    private val ui = Ui(context)
    private val bold = ui.font(700)
    private val regular = ui.font(400)

    private var pricesView: PanelView? = null
    private var graphView: PanelView? = null
    private var bigView: BigGraphView? = null
    private var shown: Prices? = null

    // ---------------- The small panels in the GE window ----------------

    // Shows the panels where `layout` says (null hides them)
    fun show(layout: GeReader.Layout?, prices: Prices?) {
        shown = prices
        if (layout == null || prices == null) { hidePanels(); return }
        val p = layout.prices
        pricesView = place(pricesView, rect(p)) { PanelView(withGraph = layout.graph == null && layout.graphShown, numbers = true) }
        val g = layout.graph
        if (g != null && layout.graphShown) graphView = place(graphView, rect(g)) { PanelView(withGraph = true, numbers = false) }
        else { remove(graphView); graphView = null }
        pricesView?.invalidate()
        graphView?.invalidate()
    }

    private fun rect(a: GeReader.Area) = Rect(a.left.roundToInt(), a.top.roundToInt(), a.right.roundToInt(), a.bottom.roundToInt())

    fun hidePanels() {
        remove(pricesView); pricesView = null
        remove(graphView); graphView = null
    }

    fun hideAll() {
        hidePanels()
        hideBig()
    }

    // A tappable window over `area`, made or moved there
    private fun <V : View> place(view: V?, area: Rect, make: () -> V): V? {
        if (area.width() < 20 || area.height() < 20) { remove(view); return null }
        if (view != null) {
            val params = view.layoutParams as WindowManager.LayoutParams
            // (compared with the place it was last asked for, not its own: lining it up may have nudged it, and that
            // nudge mustn't count as a move, or it would jump back and forth on every redraw)
            if (view.tag != area) {
                params.x = area.left; params.y = area.top; params.width = area.width(); params.height = area.height()
                try { windowManager.updateViewLayout(view, params) } catch (e: Exception) { }
                view.tag = area
                view.post { if (view.isAttachedToWindow) lineUpGuide(view, params, area, windowManager) }
            }
            return view
        }
        val v = make()
        val params = guideWindowParams(area).apply {
            // (these can be tapped; like every guide window, they go under the game's keyboard: UNDER_KEYBOARD)
            flags = flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            alpha = 1f
        }
        return try {
            windowManager.addView(v, params)
            v.tag = area
            v.post { if (v.isAttachedToWindow) lineUpGuide(v, params, area, windowManager) }
            v
        } catch (e: Exception) {
            null   // couldn't draw over the screen: the tool's window still shows the prices
        }
    }

    private fun remove(view: View?) {
        if (view == null) return
        try { windowManager.removeView(view) } catch (e: Exception) { }
    }

    private val back = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val writing = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun drawPanel(canvas: Canvas, w: Float, h: Float) {
        val r = h * 0.08f
        back.color = PANEL; back.alpha = PANEL_ALPHA
        edge.color = EDGE; edge.strokeWidth = (h / 60f).coerceAtLeast(2f)
        canvas.drawRoundRect(1f, 1f, w - 1, h - 1, r, r, back)
        canvas.drawRoundRect(1f, 1f, w - 1, h - 1, r, r, edge)
    }

    // Writes words at the pen (on the line y), in a colour, bold or not, and moves the pen on past them and a space
    private var pen = 0f

    private fun word(canvas: Canvas, words: String, colour: Int, isBold: Boolean, y: Float, size: Float) {
        writing.textSize = size
        writing.typeface = if (isBold) bold else regular
        writing.color = colour
        canvas.drawText(words, pen, y, writing)
        pen += writing.measureText(words) + size * 0.3f
    }

    @SuppressLint("ViewConstructor")
    private inner class PanelView(val withGraph: Boolean, val numbers: Boolean) : View(context) {
        private val graphArea = RectF()

        init {
            setOnClickListener { onOpenGraph() }
            contentDescription = "Open the price graph"
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            drawPanel(canvas, w, h)
            val p = shown ?: return
            val pad = h * 0.1f
            val size = (h - 2 * pad) / 3.3f
            var graphLeft = pad
            if (numbers) {
                val now = System.currentTimeMillis() / 1000
                val x = pad * 1.4f
                val msg = p.message
                if (msg != null) {
                    pen = x
                    word(canvas, msg, MUTED, false, pad + size * 1.1f, size)
                } else {
                    val l = p.latest
                    // a price and how long ago it was traded, after its name ("Buy 832 3m")
                    fun line(name: String, colour: Int, price: Long?, time: Long?, y: Float): Float {
                        pen = x
                        word(canvas, name, colour, true, y, size)
                        if (price == null) word(canvas, "none", MUTED, false, y, size)
                        else word(canvas, GePrices.short(price.toDouble()), TEXT, true, y, size)
                        if (time != null) word(canvas, GePrices.ago(time, now), MUTED, false, y, size)
                        return pen
                    }
                    val e1 = line("Buy", BUY, l?.buy, l?.buyTime, pad + size * 1.05f)
                    val e2 = line("Sell", SELL, l?.sell, l?.sellTime, pad + size * 2.15f)
                    val traded = p.traded?.let { "${GePrices.amount(it)} traded / 24h" } ?: "…"   // (the last 24 hours, not since midnight)
                    val limit = p.limit?.let { " · limit ${GePrices.full(it.toLong())}" } ?: ""
                    pen = x
                    word(canvas, p.shared + traded + limit, MUTED, false, pad + size * 3.2f, size * 0.92f)
                    graphLeft = maxOf(e1, e2, pen) + pad
                }
            }
            if (withGraph) {
                val day = p.day
                val gl = if (numbers) maxOf(graphLeft, w * 0.45f) else pad
                if (day != null && w - pad - gl > h * 0.8f) {
                    graphArea.set(gl, pad * 1.3f, w - pad * 1.3f, h - pad * 1.3f)
                    PriceGraph.draw(canvas, day, graphArea, BUY, SELL,
                        (h / 45f).coerceAtLeast(2f), null, 48)   // (half-hour steps)
                }
            }
        }
    }

    // ---------------- The big graph ----------------

    // Shows the big graph over `area` (screen pixels), for `name`, over `span`; `points` null = still coming
    fun showBig(area: Rect, name: String, span: GePrices.Span, points: List<GePrices.Point>?, message: String?) {
        val v = place(bigView, area) { BigGraphView() } ?: return
        bigView = v
        v.name = name
        v.span = span
        v.points = points
        v.message = message
        v.invalidate()
    }

    val bigShowing get() = bigView != null

    fun hideBig() {
        remove(bigView)
        bigView = null
    }

    @SuppressLint("ViewConstructor")
    private inner class BigGraphView : View(context) {
        var name = ""
        var span = GePrices.Span.DAY
        var points: List<GePrices.Point>? = null
        var message: String? = null
        private val tabs = Array(GePrices.Span.entries.size) { RectF() }   // where each span's button is
        private val graph = RectF()
        private val close = RectF()
        private val chip = Paint(Paint.ANTI_ALIAS_FLAG)

        init { contentDescription = "Price graph" }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            drawPanel(canvas, w, h)
            val d = resources.displayMetrics.density
            val pad = 8 * d
            val tabH = 26 * d
            val tabW = 40 * d
            val size = 13 * d
            // the spans, picked one charcoal with white writing (like the app's picked options; no gold over the game)
            for ((i, s) in GePrices.Span.entries.withIndex()) {
                val r = tabs[i]
                r.set(pad + i * (tabW + 4 * d), pad, pad + i * (tabW + 4 * d) + tabW, pad + tabH)
                chip.color = if (s == span) PICKED else RULE
                canvas.drawRoundRect(r, 2 * d, 2 * d, chip)
                if (s == span) { edge.color = EDGE; edge.strokeWidth = d; canvas.drawRoundRect(r, 2 * d, 2 * d, edge) }
                writing.textSize = size; writing.typeface = bold; writing.color = TEXT
                writing.textAlign = Paint.Align.CENTER
                canvas.drawText(s.label, r.centerX(), r.centerY() + size * 0.35f, writing)
                writing.textAlign = Paint.Align.LEFT
            }
            // ✕, top right (a 36 dp square to tap)
            close.set(w - pad - 32 * d, pad - 3 * d, w - pad + 2 * d, pad + tabH + 3 * d)
            edge.color = TEXT; edge.strokeWidth = 2 * d
            val cx = close.centerX(); val cy = close.centerY(); val k = 6 * d
            canvas.drawLine(cx - k, cy - k, cx + k, cy + k, edge)
            canvas.drawLine(cx - k, cy + k, cx + k, cy - k, edge)
            // the item's name, and the latest buy and sell, between the spans and the ✕
            writing.textSize = 12 * d; writing.typeface = regular; writing.color = MUTED
            writing.textAlign = Paint.Align.RIGHT
            val nameRight = close.left - 6 * d
            val nameLeft = pad + 4 * (tabW + 4 * d) + 6 * d
            if (nameRight - nameLeft > 40 * d) {
                // a little smaller writing for a long name, before cutting it short
                var shownName = name
                while (writing.textSize > 9 * d && writing.measureText(shownName) > nameRight - nameLeft) writing.textSize -= 0.5f * d
                while (shownName.length > 3 && writing.measureText(shownName) > nameRight - nameLeft) shownName = shownName.dropLast(2) + "…"
                canvas.drawText(shownName, nameRight, pad + tabH * 0.65f, writing)
            }
            writing.textAlign = Paint.Align.LEFT
            graph.set(pad, pad + tabH + 8 * d, w - pad, h - pad)
            val msg = message
            val pts = points
            if (msg != null || pts == null) {
                writing.textSize = 13 * d; writing.color = MUTED
                canvas.drawText(msg ?: "Loading…", graph.left, graph.top + 16 * d, writing)
                return
            }
            writing.textSize = 11 * d; writing.typeface = regular; writing.color = MUTED
            PriceGraph.draw(canvas, pts, graph, BUY, SELL, 2 * d, writing, 120)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_UP) {
                if (close.contains(event.x, event.y)) { onCloseGraph(); return true }
                val i = tabs.indexOfFirst { it.contains(event.x, event.y) }
                if (i >= 0) { onSpan(GePrices.Span.entries[i]); return true }
            }
            return true   // (a tap anywhere on it stays on it)
        }
    }
}

// A price graph: the buy price in one colour and the sell price in another, over time, with the prices at its right
// edge when `labels` is given (its size and colour are used). Gaps where nothing traded are left out of the lines.
object PriceGraph {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val grid = Paint().apply { strokeWidth = 1f }

    // `steps`: the most points drawn across (GePrices.steps joins the rest)
    fun draw(canvas: Canvas, all: List<GePrices.Point>, area: RectF, buy: Int, sell: Int, width: Float, labels: Paint?, steps: Int) {
        val points = GePrices.steps(all, steps)
        val values = points.flatMap { listOfNotNull(it.buy, it.sell) }
        if (points.size < 2 || values.isEmpty()) return
        var lo = values.min()
        var hi = values.max()
        if (hi - lo < hi * 0.002) { lo -= hi * 0.01; hi += hi * 0.01 }   // (a flat price: a little room round it)
        val pad = (hi - lo) * 0.08
        lo -= pad; hi += pad
        val right = if (labels != null) area.right - labels.measureText("000.0M") - 6 else area.right
        val t0 = points.first().time.toDouble()
        val t1 = points.last().time.toDouble()
        fun x(t: Long) = (area.left + (t - t0) / (t1 - t0) * (right - area.left)).toFloat()
        fun y(v: Double) = (area.bottom - (v - lo) / (hi - lo) * area.height()).toFloat()
        if (labels != null) {
            grid.color = labels.color; grid.alpha = 40
            for (k in 0..2) {
                val v = lo + (hi - lo) * (0.15 + k * 0.35)
                canvas.drawLine(area.left, y(v), right, y(v), grid)
                canvas.drawText(GePrices.short(v), right + 6, y(v) + labels.textSize * 0.35f, labels)
            }
        }
        line.strokeWidth = width
        for ((colour, pick) in listOf(sell to { p: GePrices.Point -> p.sell }, buy to { p: GePrices.Point -> p.buy })) {
            val path = Path()
            var drawing = false
            for (p in points) {
                val v = pick(p)
                if (v == null) continue   // (no trades that way in this step: the line goes straight on to the next)
                if (drawing) path.lineTo(x(p.time), y(v)) else path.moveTo(x(p.time), y(v))
                drawing = true
            }
            line.color = colour
            canvas.drawPath(path, line)
        }
    }
}
