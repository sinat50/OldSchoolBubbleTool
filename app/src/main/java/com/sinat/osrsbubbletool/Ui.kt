package com.sinat.osrsbubbletool

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils

// The app's building blocks: writing, buttons, icons and the ripple when you tap. Every screen is made from these, so
// they all match and a change here reaches every one of them. (The Warm Charcoal look: PT Sans writing, nearly square
// corners, thin ruled outlines, charcoal header bars, and gold kept for the one "do this now" box.)
class Ui(val context: Context) {

    // GOLD: the screen's main action. PLAIN: everything else. DANGER: stop, delete and the like.
    enum class ButtonStyle { GOLD, PLAIN, DANGER }

    fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    // PT Sans. It comes in two weights only, so 400 and 500 are its regular, 600 and 700 its bold.
    fun font(weight: Int): Typeface = fonts.getOrPut(if (weight >= 600) 700 else 400) {
        Typeface.createFromAsset(context.assets, if (weight >= 600) "fonts/PTSans-Bold.ttf" else "fonts/PTSans-Regular.ttf")
    }

    // A square-cornered box in `fill`, with a thin outline in `line` if given
    fun box(fill: Int, line: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        if (line != null) setStroke(dp(1), line)
        cornerRadius = dp(CORNER).toFloat()
    }

    fun text(value: String, size: Float = 14f, colour: Int = Palette.TEXT, weight: Int = 400) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(colour)
        typeface = font(weight)
    }

    // Writing that stays on one line, ending in "..." if there isn't room
    fun oneLine(view: TextView) = view.apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    // A quick ripple where you tap, on top of the view's own colour (fill = null: no colour of its own), with a thin
    // outline in `outline` if given
    fun press(view: View, fill: Int?, radius: Int = 0, outline: Int? = null) {
        val corner = dp(minOf(radius, CORNER)).toFloat()   // (every corner is kept nearly square)
        val shape = if (fill == null && outline == null) null else GradientDrawable().apply {
            setColor(fill ?: Color.TRANSPARENT)
            if (outline != null) setStroke(dp(1), outline)
            cornerRadius = corner
        }
        val mask = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = corner }
        view.background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(Palette.TEXT, 0x40)), shape, mask)
        view.isClickable = true
        view.isFocusable = true
    }

    fun icon(name: String, colour: Int = Palette.TEXT, size: Int = 20) = ImageView(context).apply {
        setImageDrawable(StrokeIcon(Icons.path(name), colour))
        scaleType = ImageView.ScaleType.FIT_XY
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO   // (the writing or button beside it says what it is)
    }

    // An icon you can tap: a 44 x 44 area with the icon in the middle. `label` is what a screen reader says.
    fun iconButton(name: String, label: String, colour: Int = Palette.TEXT, fill: Int? = null, onClick: () -> Unit) = FrameLayout(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(TAP_SIZE), dp(TAP_SIZE))
        contentDescription = label
        press(this, fill, 8)
        addView(icon(name, colour), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        setOnClickListener { onClick() }
    }

    // A "?" button that shows or hides a tool's explanation (`text`, in a card added to `into` just after the button's
    // row), so the explanation doesn't take room every time the tool opens. Starts hidden.
    fun helpToggle(text: String, into: LinearLayout, at: () -> Int) = text("?", 15f, Palette.TEXT, 700).apply {
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(TAP_SIZE), dp(TAP_SIZE)).apply { leftMargin = dp(4) }
        contentDescription = "Show instructions"
        press(this, Palette.RAISED, 8, Palette.RULE)
        var shown: View? = null
        setOnClickListener {
            val open = shown
            if (open != null) {
                into.removeView(open); shown = null
                contentDescription = "Show instructions"
                press(this, Palette.RAISED, 8, Palette.RULE)
                setTextColor(Palette.TEXT)
            } else {
                val card = card { addView(text(text, 12f)) }
                into.addView(card, at(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
                shown = card
                contentDescription = "Hide instructions"
                // (open: filled in the header colour, like a picked option; gold is kept for "do this now")
                press(this, Palette.HEAD, 8, Palette.BORDER)
                setTextColor(Palette.ON_HEAD)
            }
        }
    }

    // A small heading over a group of things
    fun heading(value: String) = text(value, 12f, Palette.MUTED, 700)

    // A charcoal header bar across a block, with its name in white (the window's title bar, list sections, the menu's groups)
    fun headBar(value: String, size: Float = 12f) = text(value, size, Palette.ON_HEAD, 700).apply {
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(26)
        setPadding(dp(8), dp(3), dp(8), dp(3))
        background = box(Palette.HEAD)
    }

    // The gold "do this now" box: the step you're on, a tool that's watching, the one thing to look at. `header`:
    // a row across its top in a deeper shade of its gold (what it is, where you are), or none
    // (`side`: something small at the right end of the header row, like the Quest Helper's "2 done")
    fun tipBox(header: String? = null, side: View? = null, fill: LinearLayout.() -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = box(Palette.TIP, Palette.TIP_EDGE)
        setPadding(dp(1), dp(1), dp(1), dp(1))   // (inside the outline)
        if (header != null) addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Palette.TIP_HEAD)
            addView(oneLine(text(header, 12f, Palette.ACCENT, 700)).apply { setPadding(dp(8), dp(4), dp(8), dp(4)) },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (side != null) addView(side, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT))
        })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(8))
            fill()
        })
    }

    // A ruled table: a thin outline, a 1 dp line between rows, and a charcoal header bar on top if `header` is given.
    // Add the rows to what it returns.
    fun table(header: String? = null) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = box(Palette.SURFACE, Palette.RULE)
        setPadding(dp(1), dp(1), dp(1), dp(1))
        ruled(this)
        if (header != null) addView(headBar(header))
    }

    // A thin 1 dp line in the rule grey between every row of a column (a table, the menu, the main screen's list)
    fun ruled(column: LinearLayout) {
        column.dividerDrawable = GradientDrawable().apply { setColor(Palette.RULE); setSize(1, dp(1)) }
        column.showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
    }

    // A drawn mark for a state: "check" (done, met), "close" (missing), "dot" (to do, not known), in `colour`
    fun mark(kind: String, colour: Int, size: Int = 14) = icon(kind, colour, size)

    // Quieter writing that explains something
    fun note(value: String) = text(value, 12f, Palette.MUTED)

    // A block that stands apart from the window behind it: a darker shade inside a thin ruled outline
    fun card(fill: LinearLayout.() -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(8))
        background = box(Palette.BG, Palette.RULE)
        fill()
    }

    // A box to type in
    fun textBox(hintText: String = "") = EditText(context).apply {
        hint = hintText
        textSize = 14f
        typeface = font(400)
        setTextColor(Palette.TEXT)
        setHintTextColor(Palette.MUTED)
        minHeight = dp(TAP_SIZE)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = box(Palette.BG, Palette.RULE)
    }

    // How a picked option looks: charcoal with white bold writing and a drawn tick (gold is kept for "do this now").
    // fill: the option's own shade when it has one, null when it sits on a row of options that's shaded already.
    fun pickLook(cell: TextView, name: String, on: Boolean, fill: Int? = null, tick: Boolean = true) {
        // (the tick is drawn into the writing itself, so it stays right beside the word wherever the word sits)
        cell.text = if (on && tick) android.text.SpannableString("  $name").apply {
            val mark = StrokeIcon(Icons.path("check"), Palette.ON_HEAD).apply { setBounds(0, 0, dp(14), dp(14)) }
            setSpan(android.text.style.ImageSpan(mark, android.text.style.DynamicDrawableSpan.ALIGN_BASELINE), 0, 1,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else name
        cell.setTextColor(if (on) Palette.ON_HEAD else Palette.TEXT)
        cell.typeface = font(if (on) 700 else 500)
        press(cell, if (on) Palette.HEAD else fill, CORNER, if (on) Palette.BORDER else null)
    }

    // A button that turns something on or off: filled in the header colour with white writing and a drawn tick while it's on, plain while it's off
    fun toggle(name: String, on: Boolean, onClick: () -> Unit) = text(name, 13f).apply {
        gravity = Gravity.CENTER
        minHeight = dp(TAP_SIZE)
        setPadding(dp(8), 0, dp(8), 0)
        pickLook(this, name, on, Palette.RAISED)
        if (!on) setTextColor(Palette.MUTED)
        contentDescription = "$name: " + if (on) "on" else "off"
        setOnClickListener { onClick() }
    }

    // A row of options to pick one of; the picked one is charcoal with white writing and a drawn tick (tick = false: no
    // tick, where the words are already short and tight, like the diary tiers). wide: an option with longer words
    // ("Match phone"), given a little more of the row than the others.
    fun <T> choices(options: List<Pair<T, String>>, picked: T, tick: Boolean = true, wide: T? = null, onPick: (T) -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        background = box(Palette.RAISED, Palette.RULE)
        var now = picked
        val cells = options.map { (_, name) -> oneLine(text(name, 13f)).apply { gravity = Gravity.CENTER; minHeight = dp(TAP_SIZE) } }
        fun look() = options.forEachIndexed { i, (value, name) -> pickLook(cells[i], name, value == now, tick = tick) }
        options.forEachIndexed { i, (value, _) ->
            cells[i].setOnClickListener {
                now = value
                look()
                onPick(value)
            }
            addView(cells[i], LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, if (wide != null && value == wide) 1.6f else 1f))
        }
        look()
    }

    // A slider in the rule grey (gold is kept for "do this now")
    fun slider(bar: SeekBar) = bar.apply {
        progressTintList = ColorStateList.valueOf(Palette.BORDER)
        thumbTintList = ColorStateList.valueOf(Palette.TEXT)
        progressBackgroundTintList = ColorStateList.valueOf(Palette.MUTED)   // (the empty part of the line, so it shows)
        minimumHeight = dp(TAP_SIZE)
    }

    // A message that needs attention, with a warning sign; onClick = null if tapping it does nothing
    fun banner(value: String, onClick: (() -> Unit)? = null) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(TAP_SIZE)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        if (onClick != null) {
            press(this, Palette.BG, CORNER, Palette.CAUTION)
            setOnClickListener { onClick() }
        } else background = box(Palette.BG, Palette.CAUTION)
        addView(icon("warning", Palette.CAUTION))
        addView(text(value, 12f).apply { setPadding(dp(10), 0, 0, 0) },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    fun button(label: String, style: ButtonStyle = ButtonStyle.PLAIN, onClick: () -> Unit) = text(
        label, 13f, when (style) {
            ButtonStyle.GOLD -> Palette.ON_GOLD
            ButtonStyle.DANGER -> Palette.BAD
            ButtonStyle.PLAIN -> Palette.TEXT
        }, 600
    ).apply {
        gravity = Gravity.CENTER
        minHeight = dp(TAP_SIZE)
        minWidth = dp(92)
        setPadding(dp(10), 0, dp(10), 0)
        typeface = font(700)
        // the main button is solid gold; the others are shaded inside a thin rule, like the fan sites' buttons
        if (style == ButtonStyle.GOLD) press(this, Palette.GOLD, CORNER, Palette.TIP_EDGE)
        else press(this, Palette.RAISED, CORNER, Palette.RULE)
        setOnClickListener { onClick() }
    }

    companion object {
        const val TAP_SIZE = 44   // the smallest a button can be, in dp
        const val CORNER = 2      // how rounded corners are, in dp: nearly square (the tool windows and menu too)
        private val fonts = HashMap<Int, Typeface>()   // (each weight is only made once)
    }
}
