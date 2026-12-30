package com.sinat.osrsbubbletool

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.content.edit

// The app's settings, saved on the phone. The bubble watches them (BubbleService.settingsChanged), so a change
// made on the app's screen reaches the bubble and its tools straight away.
object AppSettings {
    private const val PREFS = "settings"
    const val DARK_MODE = "dark_mode"          // OFF, ON or MATCH_PHONE
    const val TEXT_SIZE = "web_text_size"      // web page text size, in percent of normal
    const val TOOL_TEXT_SIZE = "tool_text_size" // the tools' own text size, in percent of normal
    const val BUBBLE_SIZE = "bubble_size"      // the bubble's size in dp
    const val BUBBLE_FADE = "bubble_fade"      // the bubble fades while you're not using it
    const val LONG_PRESS = "long_press_ms"     // how long to hold the bubble for the menu
    const val VIBRATE = "vibrate"              // a little buzz when the menu opens
    const val WINDOW_WIDTH = "window_width"    // tool windows' width in landscape, in hundredths of an inch
    const val HIDDEN_TOOLS = "hidden_tools"    // tools left out of the menu (their names)
    const val FAVOURITE_TOOLS = "favourite_tools"  // the menu's favourites, in order (see Favourites)
    const val CHECK_UPDATES = "check_updates"  // look for a newer version when the app opens
    const val WINDOWS_RESET = "windows_reset"  // changed when "Reset windows" is tapped, so the bubble hears of it
    const val BUBBLE_SCREEN = "bubble_on_second"  // two-screen devices: the bubble and its windows are on the second screen
    const val GAME_SCREEN = "game_on_second"      // ...and so is the game
    const val OFF = 0
    const val ON = 1
    const val MATCH_PHONE = 2
    const val TEXT_NORMAL = 100
    const val TEXT_MIN = 70
    const val TEXT_MAX = 200
    const val TEXT_STEP = 10
    const val TOOL_TEXT_MIN = 80
    const val TOOL_TEXT_MAX = 150

    fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun darkMode(context: Context) = prefs(context).getInt(DARK_MODE, MATCH_PHONE)

    // Whether the app should be dark right now (with "Match phone", that's whatever the phone is set to)
    fun isDark(context: Context) = when (darkMode(context)) {
        ON -> true
        MATCH_PHONE -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        else -> false
    }

    fun textSize(context: Context) = prefs(context).getInt(TEXT_SIZE, TEXT_NORMAL).coerceIn(TEXT_MIN, TEXT_MAX)
    fun toolTextSize(context: Context) = prefs(context).getInt(TOOL_TEXT_SIZE, TEXT_NORMAL).coerceIn(TOOL_TEXT_MIN, TOOL_TEXT_MAX)
    fun bubbleSizeDp(context: Context) = prefs(context).getInt(BUBBLE_SIZE, 36)
    fun bubbleFades(context: Context) = prefs(context).getBoolean(BUBBLE_FADE, false)
    fun longPressMs(context: Context) = prefs(context).getInt(LONG_PRESS, 600).toLong()
    fun vibrates(context: Context) = prefs(context).getBoolean(VIBRATE, true)
    fun windowWidthInches(context: Context) = prefs(context).getInt(WINDOW_WIDTH, 200) / 100f
    fun bubbleOnSecond(context: Context) = prefs(context).getBoolean(BUBBLE_SCREEN, false)
    fun gameOnSecond(context: Context) = prefs(context).getBoolean(GAME_SCREEN, false)
    fun hiddenTools(context: Context): Set<String> = prefs(context).getStringSet(HIDDEN_TOOLS, emptySet()) ?: emptySet()
    fun favourites(context: Context) = Favourites.read(prefs(context).getString(FAVOURITE_TOOLS, null))
    fun setFavourites(context: Context, names: List<String>) = prefs(context).edit { putString(FAVOURITE_TOOLS, Favourites.write(names)) }
    // (never in the Google Play build, which Google Play keeps up to date: UpdateChecker.IN_THIS_BUILD)
    fun checksUpdates(context: Context) = UpdateChecker.IN_THIS_BUILD && prefs(context).getBoolean(CHECK_UPDATES, true)

    // "Reset all window sizes and places": forgets every size and place you've dragged a window to, whether the bubble
    // is running or not: the tool windows' sizes, the two solvers' spots, and the Zulrah strip's side and height. The
    // bubble hears of it (WINDOWS_RESET) and puts the open window back too.
    fun resetWindows(context: Context) {
        context.getSharedPreferences("window_sizes", Context.MODE_PRIVATE).edit { clear() }
        context.getSharedPreferences("solver_place", Context.MODE_PRIVATE).edit { clear() }
        context.getSharedPreferences("zulrah", Context.MODE_PRIVATE).edit {   // (on both screens)
            for (screen in 0..1) for (name in listOf("dock_right", "dock_y")) remove(ScreenChoice.savedName(name, screen))
        }   // (its other settings stay)
        prefs(context).edit { putLong(WINDOWS_RESET, System.currentTimeMillis()) }
    }
}

// The Settings page: the bubble's Settings window, and the Settings screen in the app. Both show the same
// settings. onRedraw: the page needs building again (dark mode or the tools' text size changed; in the bubble,
// the bubble rebuilds its windows on its own).
// wide: there's room for the tool list in two columns.
class SettingsTool(private val context: Context, private val wide: Boolean = false, private val onRedraw: () -> Unit = {}) {

    companion object {
        private var savedScroll = 0   // where the bubble's Settings window was scrolled to (kept when it's rebuilt)

        // The line under Tool text size while running tools hold the new size back ("" with none)
        fun textSizeWaitNote(running: List<String>): String = when (running.size) {
            0 -> ""
            1 -> "${running[0]} is running: the new size shows once it's stopped."
            else -> "${running.dropLast(1).joinToString(", ")} and ${running.last()} are running: " +
                "the new size shows once they've stopped."
        }
    }

    private val ui = Ui(context)
    private fun dp(v: Int) = ui.dp(v)
    private val prefs = AppSettings.prefs(context)

    // For the bubble's window: the settings on a scrolling page
    fun buildView(): View = ScrollView(context).apply {
        setBackgroundColor(Palette.SURFACE)
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(12), dp(24))
            addSettings(this)
        })
        val saved = savedScroll   // (not scrollY: in here that would be the page's own)
        post { scrollTo(0, saved) }
        setOnScrollChangeListener { _, _, y, _, _ -> savedScroll = y }
    }

    // The settings themselves, added to a column (the app's screen adds its own title and Back button). Each
    // group is a ruled table under a charcoal header bar, one row per setting: its name, its buttons, and a note.
    fun addSettings(column: LinearLayout) = column.apply {
        // ---- Look ----
        section("Look")
        setting("Dark mode", ui.choices(listOf(AppSettings.OFF to "Off", AppSettings.ON to "On", AppSettings.MATCH_PHONE to "Match phone"),
            AppSettings.darkMode(context), wide = AppSettings.MATCH_PHONE) {
            prefs.edit { putInt(AppSettings.DARK_MODE, it) }
            onRedraw()
        }, "Websites in the tools (the Wiki, GE Prices...) turn dark too, if they have a dark look of their own.")
        // (a tool still running in the bubble holds the new size back, as building the tools again would stop it: a
        // line under the buttons says so, naming it)
        val textSizeWait = ui.text("", 12f, Palette.TEXT)
        fun showTextSizeWait() {
            val running = BubbleService.textSizeHeldBy()
            textSizeWait.text = textSizeWaitNote(running)
            textSizeWait.visibility = if (running.isEmpty()) View.GONE else View.VISIBLE
        }
        showTextSizeWait()
        setting("Tool text size", LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(stepper({ AppSettings.toolTextSize(context) }, AppSettings.TOOL_TEXT_MIN, AppSettings.TOOL_TEXT_MAX) {
                prefs.edit { putInt(AppSettings.TOOL_TEXT_SIZE, it) }
                showTextSizeWait()
                onRedraw()
            })
            addView(textSizeWait, full(4))
        }, "The writing in the app's own tools, like the Quest Helper and Notepad.")
        setting("Web page text size", stepper({ AppSettings.textSize(context) }, AppSettings.TEXT_MIN, AppSettings.TEXT_MAX) {
            prefs.edit { putInt(AppSettings.TEXT_SIZE, it) }
        }, "For the Wiki, DPS Calculator, XP Calculator, GE Prices, Shooting Star Tracker and Tears of Guthix Worlds. You can also pinch a page to zoom it.")

        // ---- Bubble ----
        section("Bubble")
        setting("Size", ui.choices(listOf(30 to "Small", 36 to "Normal", 46 to "Large"), AppSettings.bubbleSizeDp(context)) {
            prefs.edit { putInt(AppSettings.BUBBLE_SIZE, it) }
        })
        setting("Fade when not in use", onOff(AppSettings.bubbleFades(context)) { prefs.edit { putBoolean(AppSettings.BUBBLE_FADE, it) } },
            "The bubble turns see-through a few seconds after you last touched it, so it hides less of the game.")
        setting("Hold time for the menu", ui.choices(listOf(400 to "Short", 600 to "Normal", 900 to "Long"), AppSettings.longPressMs(context).toInt()) {
            prefs.edit { putInt(AppSettings.LONG_PRESS, it) }
        })
        setting("Vibrate when the menu opens", onOff(AppSettings.vibrates(context)) { prefs.edit { putBoolean(AppSettings.VIBRATE, it) } })

        // ---- Two screens ---- (only on a device that has them, like the AYN Thor)
        if (Screens.canChoose(context)) {
            section("Two screens")
            // (true = the second one, as it's saved; the top one always comes first)
            val screens = listOf(true, false).sortedBy { if (Screens.isTop(second = it)) 0 else 1 }
                .map { it to if (Screens.isTop(second = it)) "Top screen" else "Bottom screen" }
            val gameChoice = LinearLayout(context)
            fun showGameChoice() {
                gameChoice.removeAllViews()
                gameChoice.addView(ui.choices(screens, AppSettings.gameOnSecond(context)) {
                    prefs.edit { putBoolean(AppSettings.GAME_SCREEN, it) }
                }, full())
            }
            showGameChoice()
            setting("Bubble and windows on", ui.choices(screens, AppSettings.bubbleOnSecond(context)) {
                prefs.edit {
                    putBoolean(AppSettings.BUBBLE_SCREEN, it)
                    // (the first time, the game goes along, as it's most likely where you want the bubble; after that each stays where it's put)
                    if (!prefs.contains(AppSettings.GAME_SCREEN)) putBoolean(AppSettings.GAME_SCREEN, it)
                }
                showGameChoice()
            })
            setting("The game is on", gameChoice, "Where the tools look for the game, and draw over it. " +
                (if (ScreenChoice.canRead(1, android.os.Build.VERSION.SDK_INT)) ""
                 else "On this device they can only see the ${Screens.mainName()}, so play there to use the ones that read the game. ") +
                "Changing either of these stops any tool that's running.")
        }

        // ---- Windows ----
        section("Windows")
        setting("Width in landscape", ui.choices(listOf(160 to "Narrow", 200 to "Normal", 250 to "Wide"), (AppSettings.windowWidthInches(context) * 100).toInt()) {
            prefs.edit { putInt(AppSettings.WINDOW_WIDTH, it) }
        }, "For windows you haven't resized yourself. They start no wider than half the screen.")
        val reset = ui.button("Reset all window sizes and places") {}
        reset.setOnClickListener {
            AppSettings.resetWindows(context)
            reset.text = "Windows reset"
        }
        setting(null, reset)

        // ---- Menu ----
        section("Tools in the menu")
        setting(null, null, "Untick the tools you don't use to keep the bubble's menu short.")
        addToolTicks()

        // ---- Updates ---- (not in the Google Play build: Google Play updates the app itself)
        if (UpdateChecker.IN_THIS_BUILD) {
            section("Updates")
            setting("Check for a new version when the app opens",
                onOff(AppSettings.checksUpdates(context)) { prefs.edit { putBoolean(AppSettings.CHECK_UPDATES, it) } },
                "Asks GitHub for the latest version number. Nothing about you is sent.")
        }
    }

    // The tools, ticked when they're in the menu, as rows of the section's table (two columns when there's room)
    private fun addToolTicks() {
        val tools = BubbleService.Tool.entries.filter { it.inMenu }
        for (row in tools.chunked(if (wide) 2 else 1)) {
            table.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                for (tool in row) addView(toolTick(tool), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (row.size < (if (wide) 2 else 1)) addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            })
        }
    }

    private fun toolTick(tool: BubbleService.Tool) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(Ui.TAP_SIZE)
        setPadding(dp(12), 0, dp(12), 0)
        ui.press(this, null)
        addView(ui.icon(tool.icon))
        addView(ui.oneLine(ui.text(tool.label, 13f, Palette.TEXT, 500)).apply { setPadding(dp(10), 0, dp(6), 0) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val tick = ui.mark("check", Palette.OK, 18)   // (green: gold is kept for "do this now")
        fun look() {
            val shown = tool.name !in AppSettings.hiddenTools(context)
            tick.alpha = if (shown) 1f else 0f
            contentDescription = tool.label + if (shown) ", in the menu" else ", left out of the menu"
        }
        addView(tick)
        look()
        setOnClickListener {
            val hidden = AppSettings.hiddenTools(context).toMutableSet()
            if (!hidden.remove(tool.name)) hidden.add(tool.name)
            prefs.edit { putStringSet(AppSettings.HIDDEN_TOOLS, hidden) }
            look()
        }
    }

    // Off and On, as a row of two options (Ui.choices)
    private fun onOff(on: Boolean, onChange: (Boolean) -> Unit) =
        ui.choices(listOf(0 to "Off", 1 to "On"), if (on) 1 else 0) { onChange(it == 1) }

    // − 100% +, side by side
    private fun stepper(get: () -> Int, min: Int, max: Int, onChange: (Int) -> Unit): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val sizeText = ui.text("", 14f, Palette.TEXT, 600).apply { gravity = Gravity.CENTER }
        fun showSize() {
            val size = get()
            sizeText.text = if (size == AppSettings.TEXT_NORMAL) "$size% (normal)" else "$size%"
        }
        fun change(by: Int) {
            val size = (get() + by).coerceIn(min, max)
            if (size == get()) return
            onChange(size)
            showSize()
        }
        showSize()
        addView(ui.iconButton("minus", "Smaller", fill = Palette.RAISED) { change(-AppSettings.TEXT_STEP) })
        addView(sizeText, LinearLayout.LayoutParams(dp(128), ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(ui.iconButton("plus", "Bigger", fill = Palette.RAISED) { change(AppSettings.TEXT_STEP) })
    }

    // The table the next settings go in: each group of settings is one, under a header bar with its name
    private lateinit var table: LinearLayout

    private fun LinearLayout.section(title: String) {
        table = ui.table(title)
        addView(table, full(12))
    }

    // One setting, as a row of the table: its name, its buttons, then a note in quieter writing (each one optional)
    private fun setting(name: String?, control: View?, note: String? = null) = table.addView(LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(6), dp(8), dp(8))
        if (name != null) addView(ui.text(name, 13f, Palette.TEXT, 600))
        if (control != null) addView(control, full(if (name != null) 4 else 0))
        if (note != null) addView(ui.note(note), full(if (name != null || control != null) 4 else 0))
    })

    private fun full(top: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }
}
