/*
 * Quest guides adapted from the Quest Helper RuneLite plugin (github.com/Zoinkwiz/quest-helper).
 *
 * Copyright (c) 2020, Zoinkwiz
 * Scrambled! guide: Copyright (c) 2025, pajlada <https://github.com/pajlada>
 * Other guides: see the copyright list at the top of QuestGuides.kt
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * 1. Redistributions of source code must retain the above copyright notice, this
 *    list of conditions and the following disclaimer.
 *
 * 2. Redistributions in binary form must reproduce the above copyright notice,
 *    this list of conditions and the following disclaimer in the documentation
 *    and/or other materials provided with the distribution.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
 * FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
 * DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
 * SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
 * CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
 * OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
 * OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package com.sinat.osrsbubbletool

import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.isEmpty
import com.sinat.osrsbubbletool.QuestBook.Met
import com.sinat.osrsbubbletool.QuestBook.Req
import com.sinat.osrsbubbletool.QuestBook.Status

// Quest Helper: every quest's requirements (checked against your account, scanned with Bubble Sync),
// step-by-step guides for some quests, and the achievement diaries.
class QuestHelperTool(
    private val context: Context,
    private val openWiki: (String) -> Unit,  // shows a wiki page in the Wiki window
    private val hideWindow: () -> Unit = {},  // gets the window out of the way (e.g. before opening the browser)
    private val openSync: () -> Unit = {} // the Bubble Sync tool, where you scan your account
) {
    companion object {
        private const val MAX_DEPTH = 8
    }

    // ---------------- Quest guides ----------------

    class Step(
        val text: String,
        val say: List<String> = emptyList(),    // dialogue options to choose, in order
        val items: List<String> = emptyList(),  // what to have with you
        val tip: String? = null,
        val optional: Boolean = false
    )

    class Section(
        val title: String,
        val steps: List<Step>,
        val items: List<String> = emptyList(),    // the quest's items you need during this part
        val combat: Boolean? = false,             // does this part have fighting in it? (null = not known)
        val enemies: List<String> = emptyList(),  // who you'll be fighting
        val travel: String? = null,               // how to get there
        val recommended: List<String> = emptyList()
    )

    // A full step-by-step guide. Its requirements come from QuestBook, by name.
    class Quest(
        val key: String,
        val name: String,
        val wikiPage: String,
        val items: List<String>,
        val recommended: List<String>,
        val enemies: List<String>,
        val rewards: List<String>,
        val sections: List<Section>
    ) {
        val steps: List<Step> = sections.flatMap { it.steps }
    }

    // Each guide is read from QuestGuides the first time it's opened
    private val loadedGuides = HashMap<String, Quest?>()

    private fun guideFor(name: String): Quest? {
        if (name !in QuestGuides.names) return null
        return loadedGuides.getOrPut(name) {
            try { parseGuide(name, org.json.JSONObject(QuestGuides.json(name) ?: return@getOrPut null)) }
            catch (e: Exception) { null }
        }
    }

    private fun parseGuide(name: String, o: org.json.JSONObject): Quest {
        fun strings(a: org.json.JSONArray?) = if (a == null) emptyList() else List(a.length()) { a.getString(it) }
        val secs = o.getJSONArray("sec")
        return Quest(
            key = "guide_$name",
            name = name,
            wikiPage = QuestBook.wikiUrl(if (QuestBook.quest(name)?.miniquest == true) name else "$name/Quick_guide"),
            items = strings(o.optJSONArray("items")),
            recommended = strings(o.optJSONArray("rec")),
            enemies = strings(o.optJSONArray("enemies")),
            rewards = strings(o.optJSONArray("rewards")),
            sections = List(secs.length()) { i ->
                val sec = secs.getJSONObject(i)
                val st = sec.getJSONArray("st")
                Section(
                    title = sec.getString("n"),
                    steps = List(st.length()) { j ->
                        val step = st.getJSONObject(j)
                        Step(step.getString("t"), strings(step.optJSONArray("s")), strings(step.optJSONArray("i")),
                            tip = step.optString("tip").takeIf { it.isNotEmpty() }, optional = step.optInt("o") == 1)
                    },
                    items = strings(sec.optJSONArray("i")),
                    combat = if (sec.has("c")) sec.getInt("c") == 1 else null,
                    enemies = strings(sec.optJSONArray("e")),
                    travel = strings(sec.optJSONArray("tr")).takeIf { it.isNotEmpty() }?.joinToString(", "),
                    recommended = strings(sec.optJSONArray("r"))
                )
            }
        )
    }

    // ---------------- State ----------------

    private val prefs = context.getSharedPreferences("quest_helper", Context.MODE_PRIVATE)
    init { moveOldPlaces() }

    // Your place in a guide: the step number, and that step's wording so an update that changes the guide can't lose it
    private fun wordingKey(q: Quest) = "wording_${q.key}"

    private fun position(q: Quest): Int {
        val saved = prefs.getInt(q.key, 0)
        val wording = prefs.getString(wordingKey(q), null)
        val at = QuestProgress.find(q.steps.map { it.text }, saved, wording)
        if (at != saved || wording == null) setPosition(q, at)
        return at
    }

    private fun setPosition(q: Quest, i: Int) {
        val at = i.coerceIn(0, q.steps.size)
        prefs.edit {
            putInt(q.key, at)
            putString(wordingKey(q), QuestProgress.wordingAt(q.steps.map { it.text }, at))
        }
    }

    // Once, after updating from v1.2.3 or older: those versions saved only a step number, so move each saved place
    // to where that step is now. The table is only read if there's a place to move.
    private fun moveOldPlaces() {
        // Scrambled! used to be saved under its own name. Its steps haven't moved, so only the name changes.
        if (prefs.contains("scrambled")) prefs.edit {
            putInt("guide_Scrambled!", prefs.getInt("scrambled", 0))
            putString("wording_guide_Scrambled!", prefs.getString("wording_scrambled", null))
            remove("scrambled")
            remove("wording_scrambled")
        }
        if (prefs.getBoolean("places_moved", false)) return
        val saved = prefs.all.filter { it.key.startsWith("guide_") && it.value is Int }
        try {
            val table = if (saved.isEmpty()) emptyMap() else context.assets.open("quest_step_moves.tsv")
                .bufferedReader().useLines { QuestProgress.readTable(it) }
            prefs.edit {
                for ((key, place) in saved) {
                    val moves = table[key.removePrefix("guide_")] ?: continue
                    putInt(key, QuestProgress.moved(place as Int, moves))
                }
                putBoolean("places_moved", true)
            }
        } catch (e: java.io.IOException) {
            // The table couldn't be read: places stay as they are, and it's tried again next time
        }
    }

    private val sync = AccountSync(context)
    private var shownSyncState: String? = null   // what the ✓/✗ tag showed last redraw

    private enum class Tab { QUESTS, DIARIES }
    private var tab = Tab.QUESTS
    private var search = ""
    private var hideFinished: Boolean
        get() = prefs.getBoolean("hide_finished", false)
        set(v) { prefs.edit { putBoolean("hide_finished", v) } }
    private var hideDoneTasks: Boolean
        get() = prefs.getBoolean("hide_done_tasks", false)
        set(v) { prefs.edit { putBoolean("hide_done_tasks", v) } }

    private var openQuest: String? = null      // a quest's page (guide or requirements)
    private var openDiary: String? = null      // a diary region's page
    private var openTier = 0
    private var showDetails = false
    private var showItems = false   // a diary tier's "Items you still need" list is open
    private var openPuzzle: QuestPuzzles.Puzzle? = null   // a puzzle solution, opened from a quest
    private val solverViews = QuestSolverViews(context) { show() }
    private var showPuzzles = false

    // The finished steps in a guide, folded away (false) or listed, struck through (true)
    private var showFinished = false
    private var showHelp = false                 // the "Help improve this quest guide" page
    private val expanded = HashSet<String>()   // requirement rows opened to show their own requirements

    private lateinit var holder: FrameLayout

    private val ui = Ui(context)
    private fun dp(value: Int) = ui.dp(value)

    // ---------------- Screens ----------------

    fun buildView(): View {
        holder = FrameLayout(context).apply { setBackgroundColor(Palette.SURFACE) }
        show()
        // back from the Bubble Sync tool with a newly scanned account: redraw with it
        holder.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (syncState() != shownSyncState) show()
            }
            override fun onViewDetachedFromWindow(v: View) {}
        })
        return holder
    }

    // The window's ◀ button: back to the list
    fun canGoBack() = showHelp || openPuzzle != null || openQuest != null || openDiary != null

    fun goBack() {
        if (showHelp) { showHelp = false; show(keepScroll = false); return }
        if (openPuzzle != null) { openPuzzle = null; show(keepScroll = false); return }
        if (openQuest != null || openDiary != null) {
            openQuest = null; openDiary = null; closeSections()
            show(keepScroll = false)
        }
    }

    private fun syncState() = sync.state

    // Rebuilds the window. keepScroll keeps your place when something on the same page changes.
    private fun show(keepScroll: Boolean = true) {
        val oldScroll = (holder.getChildAt(0) as? ScrollView)?.scrollY ?: 0
        holder.removeAllViews()
        shownSyncState = syncState()
        val quest = openQuest
        val diary = openDiary
        val puzzle = openPuzzle
        val view = when {
            showHelp && quest != null -> helpScreen(quest)
            puzzle != null -> puzzleScreen(puzzle)
            quest != null -> guideFor(quest)?.let { guideScreen(it) } ?: questInfoScreen(quest)
            diary != null -> diaryScreen(diary)
            else -> listScreen()
        }
        holder.addView(view)
        if (keepScroll && view is ScrollView) view.post { view.scrollTo(0, oldScroll) }
    }

    private fun openQuestPage(name: String) {
        openQuest = name; openDiary = null; openPuzzle = null; showHelp = false; closeSections()
        show(keepScroll = false)
    }

    // A new page (or diary tier) starts with every fold-out section closed
    private fun closeSections() {
        showDetails = false; showItems = false; showPuzzles = false; expanded.clear()
    }

    // A button that opens a section underneath it; the same button closes it again
    private fun LinearLayout.foldOut(open: Boolean, closedText: String, openText: String, flip: () -> Unit, section: () -> View) {
        addView(foldButton(if (open) openText else closedText, open) { flip(); show() }, full(6))
        if (open) addView(section(), full(4))
    }

    // ---------------- The main list: quests or diaries ----------------

    private fun listScreen(): View = page {
        addView(syncBadge(ui.choices(listOf(Tab.QUESTS to "Quests", Tab.DIARIES to "Diaries"), tab) {
            tab = it; show(keepScroll = false)
        }))
        if (tab == Tab.QUESTS) questList(this) else diaryList(this)
    }

    private fun questList(column: LinearLayout) {
        val data = sync.cached
        if (data != null) {
            val quests = QuestBook.tally(data, miniquests = false)
            val miniquests = QuestBook.tally(data, miniquests = true)
            column.addView(label("Quest points: ${QuestBook.questPoints(data)}   ·   Quests done: ${quests.done} of ${quests.total}" +
                "   ·   Miniquests: ${miniquests.done} of ${miniquests.total}", 12f, bold = true), full(8))
        }

        val field = ui.textBox("Search quests").apply {
            setText(search)
            textSize = 13f
            setSingleLine()
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        column.addView(field, full(4))
        if (data != null) {
            column.addView(toggle("Hide finished quests", hideFinished) {
                hideFinished = !hideFinished
                show()
            }, full(2))
        }

        // Only the list below is rebuilt while you type, so the search box keeps the keyboard
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        column.addView(list, full(4))
        fillQuestList(list)
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            // wait until typing pauses, so each keystroke doesn't rebuild ~200 rows
            private val refill = Runnable { fillQuestList(list) }
            override fun afterTextChanged(s: Editable?) {
                search = s?.toString() ?: ""
                list.removeCallbacks(refill)
                list.postDelayed(refill, 150)
            }
        })
    }

    private fun fillQuestList(list: LinearLayout) {
        list.removeAllViews()
        val data = sync.cached
        val term = search.trim()
        val matches = QuestBook.quests.filter { term.isEmpty() || it.name.contains(term, ignoreCase = true) }
        // where you stand with each quest, worked out once per list (it checks every requirement)
        val standing = matches.associateWith { QuestBook.standing(it, data) }   // (status, how many missing)
        val statusOf = standing.mapValues { it.value.first }

        fun group(title: String, quests: List<QuestBook.QuestInfo>) {
            if (quests.isEmpty()) return
            // (UI trial: each group is a ruled table under a navy bar)
            val table = ui.table("$title (${quests.size})")
            quests.forEach { q -> standing.getValue(q).let { (status, missing) -> table.addView(questRow(q, status, missing)) } }
            list.addView(table, full(10))
        }

        if (data == null) {
            group("Quests", matches.filter { !it.miniquest })
            group("Miniquests", matches.filter { it.miniquest })
            return
        }
        val by = matches.groupBy { statusOf.getValue(it) }
        group("Started", by[Status.STARTED].orEmpty())
        group("Ready to start", by[Status.READY].orEmpty())
        group("Missing requirements", by[Status.MISSING].orEmpty())
        group("Not known yet (new quests)", by[Status.UNKNOWN].orEmpty())
        if (!hideFinished) group("Finished", by[Status.DONE].orEmpty())
        if (list.isEmpty()) list.addView(label("No quests match \"$term\".", 12f), full(8))
    }

    private fun questRow(q: QuestBook.QuestInfo, status: Status, missing: Int): View {
        // a drawn mark: done (tick), started or ready (dot, orange or green), missing something (cross), not known
        val (mark, color) = when (status) {
            Status.DONE -> "check" to Palette.OK
            Status.STARTED -> "dot" to Palette.CAUTION
            Status.READY -> "dot" to Palette.OK
            Status.MISSING -> "close" to Palette.BAD
            Status.UNKNOWN -> "dot" to Palette.MUTED
        }
        val note = when {
            status == Status.MISSING -> "$missing missing"
            q.miniquest -> "Miniquest"
            else -> ""
        }
        return tapRow().apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(ui.mark(mark, color).apply { (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(8) })
            addView(label(q.name, 13f).apply { if (status == Status.DONE) setTextColor(Palette.MUTED) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (note.isNotEmpty()) addView(label(note, 12f).apply { setTextColor(if (status == Status.MISSING) Palette.BAD else Palette.MUTED) })
            // an arrow at the end, so the row reads as something to tap
            addView(ui.icon("next", Palette.MUTED, 16).apply {
                (layoutParams as LinearLayout.LayoutParams).leftMargin = dp(4)
            })
            setOnClickListener { openQuestPage(q.name) }
        }
    }

    // ---------------- A quest without a guide: what you need ----------------

    private fun questInfoScreen(name: String): View = page {
        val info = QuestBook.quest(name)
        val data = sync.cached
        // miniquests don't have quick guides, so open their main page
        addView(titleRow(name, "Wiki guide") {
            openWiki(QuestBook.wikiUrl(if (info?.miniquest == true) name else "$name/Quick_guide"))
        })
        if (info == null) return@page
        helpButton(name)?.let { addView(it, full(6)) }
        addView(syncBadge(questFacts(info)), full(2))
        addView(summary(name, info.requirements), full(6))
        addView(card() {
            addView(label("Requirements", 12f, bold = true))
            if (info.requirements.isEmpty()) addView(label("None", 12f), full(2))
            reqRows(this, info.requirements, data, 0, name)
            if (info.requirements.any { it is Req.QuestDone }) {
                addView(label("Tap a quest with ▸ to see what it needs.", 12f).apply { setTextColor(Palette.MUTED) }, full(6))
            }
            if (info.enemies.isNotEmpty()) {
                addView(label("Enemies", 12f, bold = true).apply { setTextColor(Palette.BAD) }, full(10))
                info.enemies.forEach { addView(label("• $it", 12f), full(1)) }
            } else {
                addView(label("No required fights listed", 12f).apply { setTextColor(Palette.OK) }, full(10))
            }
        }, full(8))
        QuestPuzzles.forQuest(name).takeIf { it.isNotEmpty() }?.let { puzzles ->
            addView(label("Puzzle solutions", 13f, bold = true), full(10))
            puzzles.forEach { addView(smallButton(it.title) { openPuzzleScreen(it) }, full(4)) }
        }
        addView(label("There's no step-by-step guide for this quest in the app. The Wiki guide button " +
            "opens the wiki's guide.", 11f).apply { setTextColor(Palette.MUTED) }, full(10))
    }

    // ---------------- Help improve this quest guide ----------------

    private fun helpButton(quest: String): View? {
        if (QuestPuzzles.HELP_WANTED[quest].isNullOrEmpty()) return null
        return button("Help improve this quest guide") { showHelp = true; show(keepScroll = false) }
            .apply { textSize = 12f }
    }

    private fun helpScreen(quest: String): View = page {
        val requests = QuestPuzzles.HELP_WANTED[quest].orEmpty()
        addView(titleRow("Help improve this guide", "Guide") { showHelp = false; show(keepScroll = false) })
        addView(label(quest, 12f).apply { setTextColor(Palette.MUTED) }, full(1))
        addView(label("With a few screenshots from a phone, the app could read this puzzle from your screen and show " +
            "you what to do, like the Puzzle Box and Light Box Solvers. If you're doing this quest, you can help!", 13f), full(8))

        requests.forEach { r ->
            addView(card() {
                addView(label(r.puzzle, 13f, bold = true))
                addView(label(r.better, 12f).apply { setTypeface(Typeface.create(typeface, Typeface.ITALIC)) }, full(3))
                addView(label("Screenshots needed:", 12f, bold = true), full(6))
                r.needed.forEach { addView(label("• $it", 12f), full(2)) }
            }, full(8))
        }

        addView(card(current = true) {
            addView(label("How to take them", 13f, bold = true))
            listOf(
                "Use your phone's normal screenshot (not a photo of the screen or a video).",
                "Keep the phone in landscape and the game full screen.",
                "Don't crop, zoom or draw on them.",
                "Two or three of each is better than one."
            ).forEach { addView(label("• $it", 12f), full(2)) }
        }, full(8))

        addView(card(current = true) {
            addView(label("How to send them", 13f, bold = true))
            listOf(
                "Tap the button below. It opens the app's GitHub page in your browser, with a form already filled in.",
                "Sign in to GitHub (a free account is needed to post).",
                "Tap the box under \"Your screenshots\", then \"Attach files\" or the picture icon, and pick your screenshots.",
                "Tick off what you've included, then tap \"Create\" (or \"Submit new issue\")."
            ).forEachIndexed { i, t -> addView(label("${i + 1}. $t", 12f), full(3)) }
        }, full(8))

        addView(button("Open GitHub to send screenshots", GOLD) {
            openInBrowser(QuestPuzzles.helpIssueUrl(quest, appVersion()))
        }, full(10))
        // for players without a GitHub account
        addView(label("No GitHub account? Post them in the app's Discord instead, and say which quest and puzzle they're for.", 12f), full(10))
        addView(button("Open Discord to send screenshots") { openInBrowser(MainActivity.DISCORD_INVITE) }, full(6))
        addView(label("Thank you! Screenshots are only used to build the solver: they're never put in the app.", 12f)
            .apply { setTextColor(Palette.MUTED) }, full(8))
    }

    private fun appVersion(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    } catch (e: Exception) { "?" }

    // Opens a page in the phone's browser, out of the way of the bubble's window
    private fun openInBrowser(url: String) {
        try {
            hideWindow()
            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url.toUri())
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            android.widget.Toast.makeText(context, "Couldn't open a browser", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------- A puzzle's solution ----------------

    private fun openPuzzleScreen(p: QuestPuzzles.Puzzle) {
        openPuzzle = p
        show(keepScroll = false)
    }

    private fun puzzleScreen(p: QuestPuzzles.Puzzle): View = page {
        val at = prefs.getInt(p.key, 0).coerceIn(0, p.steps.size)
        fun go(i: Int) { prefs.edit { putInt(p.key, i.coerceIn(0, p.steps.size)) }; show() }

        addView(titleRow(p.title, "Guide") { openPuzzle = null; show(keepScroll = false) })
        addView(label(p.quest, 12f).apply { setTextColor(Palette.MUTED) }, full(1))
        if (p.intro.isNotEmpty()) addView(label(p.intro, 13f), full(8))
        p.solver?.let { solverViews.build(it, this) }
        p.link?.let { (text, url) ->
            addView(button(text) { openWiki(url) }, full(8))
            addView(label("Opens in the Wiki window. Tap ◀ there to come back here.", 12f).apply { setTextColor(Palette.MUTED) }, full(2))
        }

        if (p.table.isNotEmpty()) {
            addView(card() {
                p.tableHeader?.let { (a, b) -> addView(tableRow(a, b, bold = true)) }
                p.table.forEach { (a, b) -> addView(tableRow(a, b, bold = false), full(3)) }
            }, full(8))
        }

        // A map for the current step (or the whole answer)
        p.diagram?.let { d ->
            val shownStep = at.coerceAtMost(p.steps.size - 1).coerceAtLeast(0)
            addView(PuzzleDiagramView(context, d, shownStep), full(8))
        }

        if (p.steps.isNotEmpty()) {
            if (at >= p.steps.size) {
                addView(card(current = true) {
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(ui.mark("check", Palette.OK, 18))
                        addView(label("Done!", 15f, bold = true).apply { setTextColor(Palette.OK); setPadding(dp(6), 0, 0, 0) })
                    })
                    p.outro?.let { addView(label(it, 13f), full(4)) }
                    addView(button("Start over") { go(0) }, full(6))
                }, full(8))
            } else {
                addView(card(current = true) {
                    addView(label("Step ${at + 1} of ${p.steps.size}", 12f, bold = true).apply { setTextColor(Palette.ACCENT) })
                    addView(label(p.steps[at], 14f, bold = true), full(2))
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        addView(button("Back") { go(at - 1) }.apply { alpha = if (at == 0) 0.4f else 1f },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
                        addView(button("Done", GOLD) { go(at + 1) },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f).apply { leftMargin = dp(4) })
                    }, full(8))
                }, full(8))
            }
            p.steps.forEachIndexed { i, text ->
                addView(tapRow(highlight = i == at).apply {
                    gravity = Gravity.TOP
                    minimumHeight = 0
                    setPadding(dp(4), dp(6), dp(4), dp(6))
                    addView(FrameLayout(context).apply {
                        if (i < at) addView(ui.mark("check", Palette.OK), FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER_VERTICAL))
                        else addView(label("${i + 1}.", 12f, bold = i == at))
                    }, LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT))
                    addView(label(text, 12f).apply { if (i < at) setTextColor(Palette.MUTED) },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    setOnClickListener { go(i) }
                }, full(2))
            }
        } else {
            p.outro?.let { addView(label(it, 13f), full(8)) }
        }
    }

    private fun tableRow(a: String, b: String, bold: Boolean): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(label(a, 12f, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f))
        addView(label(b, 12f, bold = bold).apply { if (!bold) setTextColor(Palette.ACCENT) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f))
    }

    // "Members  ·  Intermediate  ·  1 Quest point"
    private fun questFacts(info: QuestBook.QuestInfo): View =
        label(listOfNotNull(if (info.miniquest) "Miniquest" else if (info.members) "Members" else "Free to play",
            info.difficulty, if (info.questPoints > 0) "${info.questPoints} Quest point" + (if (info.questPoints > 1) "s" else "") else null)
            .filter { it.isNotEmpty() }.joinToString("  ·  "), 12f).apply { setTextColor(Palette.MUTED) }

    // ---------------- A quest with a step-by-step guide ----------------

    private fun guideScreen(q: Quest): View {
        val steps = q.steps
        val at = position(q)
        val requirements = QuestBook.quest(q.name)?.requirements.orEmpty()
        val scroll = ScrollView(context)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(12))
        }

        // One row on top: the quest's name, then two small buttons, "Details" (requirements and rewards, folded
        // away so the step you're on comes first) and "Wiki" (the wiki's guide). (UI trial: one row instead of
        // three, so the step after this one fits on a sideways screen)
        column.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(label(q.name, 15f, bold = true).apply { setTextColor(Palette.ACCENT) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(foldButton("Details", showDetails) { showDetails = !showDetails; show() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
            addView(smallButton("Wiki") { openWiki(q.wikiPage) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
        })
        if (showDetails) column.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // (the sync tag at the end of the quest's facts, or on its own if there are none)
            val facts = QuestBook.quest(q.name)?.let { questFacts(it) } ?: android.view.View(context)
            addView(syncBadge(facts), full(2))
            addView(summary(q.name, requirements), full(6))
            addView(detailsCard(q, requirements), full(6))
        }, full(4))
        helpButton(q.name)?.let { column.addView(it, full(6)) }
        val puzzles = QuestPuzzles.forQuest(q.name)
        if (puzzles.isNotEmpty()) {
            column.addView(foldButton("Puzzle solutions (${puzzles.size})", showPuzzles) {
                showPuzzles = !showPuzzles
                show()
            }, full(6))
            if (showPuzzles) puzzles.forEach { p ->
                column.addView(smallButton(p.title) { openPuzzleScreen(p) }, full(3))
            }
        }

        // The finished steps fold away behind a small "2 done" at the right of the box's header: tap it to list
        // them under the box (UI trial: in the header rather than a row of its own, so more of what's next fits)
        val finished = at.coerceAtMost(steps.size)
        val done = if (finished == 0) null else LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(36)
            setPadding(dp(10), 0, dp(8), 0)
            ui.press(this, null, Ui.CORNER)
            addView(ui.mark("check", Palette.OK, 12))
            addView(ui.text("$finished done", 12f, Palette.TEXT, 700).apply { setPadding(dp(4), 0, dp(2), 0) })
            addView(ui.icon("down", Palette.MUTED, 14).apply { rotation = if (showFinished) 180f else 0f })
            contentDescription = "$finished finished steps, " + if (showFinished) "shown" else "hidden"
            setOnClickListener { showFinished = !showFinished; show() }
            // It looks 36 dp tall, but a finger gets 44: once it's laid out, the box it sits in passes it taps from
            // a little further down too (into the top of the box's writing, which isn't tappable itself)
            post {
                val box = parent?.parent as? ViewGroup ?: return@post
                val area = android.graphics.Rect(0, 0, width, height)
                box.offsetDescendantRectToMyCoords(this, area)
                area.bottom = area.top + dp(Ui.TAP_SIZE)
                box.touchDelegate = android.view.TouchDelegate(area, this)
            }
        }

        // The current step, in the yellow "do this now" box: its section and number in the box's header row
        if (at >= steps.size) {
            column.addView(ui.tipBox("Quest complete", done) {
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(ui.mark("check", Palette.OK, 18))
                    addView(label("All ${steps.size} steps done.", 14f, bold = true).apply { setPadding(dp(6), 0, 0, 0) })
                })
                addView(button("Start over") { setPosition(q, 0); show() }, full(6))
            }, full(8))
        } else {
            val step = steps[at]
            val section = sectionOf(q, at)
            column.addView(ui.tipBox("${section.title} · Step ${at + 1} of ${steps.size}" + (if (step.optional) " (optional)" else ""), done) {
                addView(stepBody(step))
                QuestPuzzles.forStep(q.name, section.title, step.text).forEach { p ->
                    addView(button("Solution: ${p.title}") { openPuzzleScreen(p) }, full(6))
                }
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(button("Back") { setPosition(q, at - 1); show() }.apply { alpha = if (at == 0) 0.4f else 1f },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(4) })
                    addView(button("Done", GOLD) { setPosition(q, at + 1); show() },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f).apply { leftMargin = dp(4) })
                }, full(6))
            }, full(8))
        }

        // Each section as a ruled table: a navy header bar, what it needs, then its steps. Tap a step to jump there.
        // (The step you're on is in the box above, so it isn't listed again; nor is its section's name, which the
        // box's header already says: the section you're in goes straight under the box with no header bar, and only
        // if it has steps still to list, as what it needs is about the step in the box, which says what to bring.)
        var index = 0
        for (section in q.sections) {
            val first = index
            index += section.steps.size
            val shown = (first until index).filter { i -> i != at && (i > at || showFinished) }
            val isCurrent = at in first until index
            if (shown.isEmpty()) continue
            val table = ui.table(if (isCurrent) null else section.title)
            sectionInfo(section, table)
            for (i in shown) {
                val step = steps[i]
                table.addView(tapRow().apply {
                    gravity = Gravity.TOP
                    minimumHeight = 0
                    setPadding(dp(6), dp(5), dp(6), dp(5))
                    addView(FrameLayout(context).apply {
                        if (i < at) addView(ui.mark("check", Palette.OK), FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER_VERTICAL))
                        else addView(label("${i + 1}.", 12f).apply { setTextColor(Palette.MUTED) })
                    }, LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT))
                    addView(label(step.text, 12f).apply {
                        // a finished step is struck through, like a ticked-off line in a guide
                        if (i < at) { setTextColor(Palette.MUTED); paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG }
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    setOnClickListener { setPosition(q, i); show() }
                })
            }
            column.addView(table, full(8))
        }

        scroll.addView(column)
        return scroll
    }

    // The section a step belongs to
    private fun sectionOf(q: Quest, stepIndex: Int): Section {
        var start = 0
        for (section in q.sections) {
            if (stepIndex < start + section.steps.size) return section
            start += section.steps.size
        }
        return q.sections.last()
    }

    // What a section needs, as rows of a ruled table (a shaded name cell, then its value): its items, what's
    // recommended, how to get there, and whether there's fighting (and against what)
    private fun sectionInfo(section: Section, table: LinearLayout) {
        fun fact(name: String, value: String, colour: Int = Palette.TEXT, bold: Boolean = false) = table.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(ui.text(name, 11f, Palette.MUTED, 700).apply {
                setPadding(dp(6), dp(4), dp(6), dp(4))
                setBackgroundColor(Palette.RAISED)
            }, LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.MATCH_PARENT))
            addView(label(value, 12f, bold).apply { setTextColor(colour); setPadding(dp(6), dp(4), dp(6), dp(4)) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        })
        if (section.items.isNotEmpty()) fact("Items", section.items.joinToString(", "))
        if (section.recommended.isNotEmpty()) fact("Recommended", section.recommended.joinToString(", "), Palette.MUTED)
        section.travel?.let { fact("Travel", it) }
        if (section.combat == true) {
            fact("Combat", if (section.enemies.isNotEmpty()) section.enemies.joinToString(", ") else "Bring combat gear", Palette.BAD, bold = true)
        } else if (section.combat == false) fact("Combat", "None", Palette.OK)
    }

    // A step's instructions, what to say, what to bring, and any tip
    private fun stepBody(step: Step): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(label(step.text, 14f, bold = true))
        if (step.say.isNotEmpty()) {
            addView(label("Choose:", 12f, bold = true), full(6))
            step.say.forEachIndexed { n, option ->
                addView(label("${n + 1}. “$option”", 13f).apply { setTextColor(Palette.ACCENT) }, full(1))
            }
        }
        // leave out anything the step already mentions ("Take the hammer" doesn't need "Bring: Hammer")
        val bring = step.items.filter { item ->
            val name = item.substringBefore(" (").replace(Regex("^\\d+\\s+"), "").lowercase()
            !step.text.lowercase().contains(name)
        }
        if (bring.isNotEmpty()) {
            addView(label("Bring: " + bring.joinToString(", "), 12f), full(6))
        }
        step.tip?.let { addView(label("Tip: $it", 12f).apply { setTypeface(Typeface.create(typeface, Typeface.ITALIC)) }, full(6)) }
    }

    private fun detailsCard(q: Quest, requirements: List<Req>): View = card() {
        fun group(title: String, lines: List<String>) {
            if (lines.isEmpty()) return
            addView(label(title, 12f, bold = true), full(6))
            lines.forEach { addView(label("• $it", 12f), full(1)) }
        }
        addView(label("Requirements", 12f, bold = true), full(2))
        reqRows(this, requirements, sync.cached, 0, q.name)
        group("Items", q.items)
        group("Recommended", q.recommended)
        group("Enemies", q.enemies)
        group("Rewards", q.rewards)
    }

    // ---------------- Achievement diaries ----------------

    private val tierShort = mapOf("Easy" to "E", "Medium" to "M", "Hard" to "H", "Elite" to "El")

    private fun diaryList(column: LinearLayout) {
        val data = sync.cached
        if (data == null) {
            column.addView(label("Scan your account (Bubble Sync) to see which tasks you've done.", 12f, bold = true), full(8))
        }
        for (diary in QuestBook.diaries) {
            column.addView(tapRow().apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(dp(8), dp(6), dp(8), dp(6))
                addView(label(diary.region, 13f, bold = true))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    for (tier in diary.tiers) {
                        val done = data?.diaryTasks(diary.region, tier.tier)
                        val count = done?.count { it } ?: 0
                        val total = tier.tasks.size
                        val text = when {
                            done == null -> "${tierShort[tier.tier]} $total"
                            count >= total -> "${tierShort[tier.tier]} ✓"
                            else -> "${tierShort[tier.tier]} $count/$total"
                        }
                        addView(label(text, 12f, bold = done != null && count >= total).apply {
                            setTextColor(when {
                                done == null -> Palette.MUTED
                                count >= total -> Palette.OK
                                count > 0 -> Palette.CAUTION
                                else -> Palette.TEXT
                            })
                        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    }
                }, full(2))
                setOnClickListener {
                    openDiary = diary.region; openQuest = null; closeSections()
                    // open at the first tier you haven't finished
                    openTier = diary.tiers.indexOfFirst { t ->
                        val done = data?.diaryTasks(diary.region, t.tier)
                        done == null || done.count { it } < t.tasks.size
                    }.coerceAtLeast(0)
                    show(keepScroll = false)
                }
            }, full(4))
        }
        column.addView(label("E = Easy, M = Medium, H = Hard, El = Elite", 12f).apply { setTextColor(Palette.MUTED) }, full(8))
    }

    private fun diaryScreen(region: String): View = page {
        val diary = QuestBook.diaries.firstOrNull { it.region == region } ?: return@page
        val data = sync.cached
        addView(titleRow("$region Diary", "Wiki page") { openWiki(QuestBook.wikiUrl("${region}_Diary")) })

        // Tier buttons
        // (just the gold frame on the picked tier, no ticks: the list and each tier's "diary complete ✓" say what's done)
        addView(ui.choices(diary.tiers.mapIndexed { i, tier -> i to tier.tier }, openTier, tick = false) {
            openTier = it; closeSections(); show(keepScroll = false)
        }, full(8))

        val tier = diary.tiers[openTier.coerceIn(0, diary.tiers.size - 1)]
        val done = data?.diaryTasks(region, tier.tier)
        val count = done?.count { it } ?: 0
        addView(syncBadge(label(when {
            done == null -> "${tier.tasks.size} tasks"
            count >= tier.tasks.size -> "${tier.tier} diary complete ✓"
            else -> "$count of ${tier.tasks.size} tasks done"
        }, 13f, bold = true).apply {
            setTextColor(if (done != null && count >= tier.tasks.size) Palette.OK else Palette.TEXT)
        }), full(8))

        // Everything the tier needs, and its rewards
        foldOut(showDetails, "All requirements & rewards", "Hide requirements", { showDetails = !showDetails }) {
            card() {
                addView(label("To do every ${tier.tier} task you need", 12f, bold = true))
                if (tier.requirements.isEmpty()) addView(label("Nothing special", 12f), full(2))
                reqRows(this, tier.requirements, data, 0, "$region/${tier.tier}")
                if (tier.rewards.isNotEmpty()) {
                    addView(label("Rewards", 12f, bold = true), full(10))
                    tier.rewards.forEach { addView(label("• $it", 12f), full(1)) }
                }
            }
        }

        // The items for the tasks you haven't done yet (every task's, if your account isn't synced), each once.
        // Just the items: which task each is for is in the task's own card ("Bring:")
        val items = QuestBook.itemsStillNeeded(tier, done)
        if (items.isNotEmpty()) {
            val title = if (done == null) "Items for every task" else "Items you still need"
            foldOut(showItems, "$title (${items.size})", "Hide items", { showItems = !showItems }) {
                card() {
                    addView(label(title, 12f, bold = true))
                    items.forEach { addView(label("• $it", 12f), full(1)) }
                }
            }
        }

        if (done != null) {
            addView(toggle("Hide finished tasks", hideDoneTasks) {
                hideDoneTasks = !hideDoneTasks
                show()
            }, full(6))
        }

        tier.tasks.forEachIndexed { i, task ->
            val isDone = done?.getOrNull(i) == true
            if (isDone && hideDoneTasks) return@forEachIndexed
            addView(card(current = !isDone) {
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(label(if (isDone) "✓" else "${i + 1}.", 13f, bold = true).apply {
                        setTextColor(if (isDone) Palette.OK else Palette.TEXT)
                        minWidth = dp(24)
                    })
                    addView(label(task.name, 13f, bold = true).apply { if (isDone) setTextColor(Palette.MUTED) },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                })
                if (!isDone) {
                    task.steps.forEach { addView(label(it, 12f), full(3)) }
                    if (task.requirements.isNotEmpty()) {
                        addView(label("Needs:", 12f, bold = true), full(6))
                        reqRows(this, task.requirements, data, 0, "$region/${tier.tier}/$i")
                    }
                    if (task.items.isNotEmpty()) {
                        addView(label("Bring: " + task.items.joinToString(", "), 12f), full(6))
                    }
                }
            }, full(5))
        }
    }

    // ---------------- Requirements, with the quests they need in turn ----------------

    // Adds a ✓/✗ row for each requirement. Quests you haven't finished show ▸: tap to see
    // their own requirements underneath, and so on down the chain.
    private fun reqRows(parent: LinearLayout, reqs: List<Req>, data: Account?, depth: Int, path: String) {
        for (req in reqs) {
            val c = QuestBook.check(req, data)
            val (mark, color) = when (c.met) {
                Met.YES -> "check" to Palette.OK
                Met.NO -> "close" to Palette.BAD
                Met.PARTLY -> "close" to Palette.CAUTION
                Met.UNKNOWN -> "dot" to Palette.MUTED
            }
            val key = "$path>${(req as? Req.QuestDone)?.quest}"
            val sub = (req as? Req.QuestDone)?.let { QuestBook.quest(it.quest) }?.requirements.orEmpty()
            val canOpen = req is Req.QuestDone && c.met != Met.YES && sub.isNotEmpty() && depth < MAX_DEPTH &&
                !path.split(">").contains(req.quest)
            val isOpen = canOpen && key in expanded
            parent.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(12) * depth, dp(1), 0, dp(1))
                addView(label(if (canOpen) (if (isOpen) "▾" else "▸") else "", 12f, bold = true).apply { minWidth = dp(12) })
                addView(ui.mark(mark, color, 12).apply {
                    (layoutParams as LinearLayout.LayoutParams).apply { topMargin = dp(3); rightMargin = dp(4) }
                })
                addView(label(c.text, 12f, bold = c.met == Met.NO).apply { setTextColor(if (c.met == Met.UNKNOWN) Palette.TEXT else color) },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (canOpen) setOnClickListener {
                    if (isOpen) expanded.remove(key) else expanded.add(key)
                    show()
                }
            }, full(1))
            if (isOpen) reqRows(parent, sub, data, depth + 1, "$path>${(req as Req.QuestDone).quest}")
        }
    }

    // A one-line verdict: can you do this quest?
    private fun summary(name: String, requirements: List<Req>): View {
        val data = sync.cached
        val state = data?.questState(name)
        val (text, color) = when {
            data == null -> "Scan your account (Bubble Sync) to check your requirements." to Palette.TEXT
            state == Account.FINISHED -> "You've already finished this quest ✓" to Palette.OK
            // a quest the plugin's RuneLite doesn't know yet (a new one): you may have done it already
            state == null -> "Your last scan doesn't include this quest yet, so it can't tell if you've done it." to Palette.TEXT
            else -> {
                val missing = QuestBook.missing(requirements, data).map { QuestBook.check(it, data).text.substringBefore(" (") }
                if (missing.isEmpty()) "You meet every requirement ✓" +
                    (if (state == Account.IN_PROGRESS) " (quest started)" else "") to Palette.OK
                else "Missing ${missing.size}: ${missing.joinToString(", ")}" to Palette.BAD
            }
        }
        return label(text, 13f, bold = true).apply { setTextColor(color) }
    }

    // ---------------- Your account (Bubble Sync) ----------------

    // The little ✓/✗ tag; tapping it opens the Bubble Sync tool
    // The ✓/Not synced tag at the end of a row, after `first`
    private fun syncBadge(first: View): View = SyncBadge.beside(context, sync, first) { openSync() }

    // ---------------- Small building blocks ----------------

    private fun titleRow(title: String, buttonText: String, onClick: () -> Unit): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(label(title, 16f, bold = true).apply { setTextColor(Palette.ACCENT) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(smallButton(buttonText, onClick))
    }

    private fun page(fill: LinearLayout.() -> Unit): View = ScrollView(context).apply {
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(12))
            fill()
        })
    }

    // A block in a thin ruled outline; the step you're on (current = true) goes in the yellow "do this now" box
    private fun card(current: Boolean = false, fill: LinearLayout.() -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(8), dp(10), dp(10))
        background = if (current) ui.box(Palette.TIP, Palette.TIP_EDGE) else ui.box(Palette.BG, Palette.RULE)
        fill()
    }

    private fun full(top: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private val GOLD = Ui.ButtonStyle.GOLD

    // A button at least 44 tall; GOLD for the page's main action (Done, Open GitHub)
    private fun button(text: String, style: Ui.ButtonStyle = Ui.ButtonStyle.PLAIN, onClick: () -> Unit) =
        ui.button(text, style, onClick).apply { minWidth = 0; minimumWidth = 0 }

    private fun smallButton(text: String, onClick: () -> Unit) = button(text, onClick = onClick).apply { textSize = 12f }

    // A button that opens a section underneath it; its arrow points up once the section is open
    private fun foldButton(text: String, open: Boolean, onClick: () -> Unit): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        minimumHeight = dp(Ui.TAP_SIZE)
        setPadding(dp(10), 0, dp(10), 0)
        ui.press(this, Palette.RAISED, Ui.CORNER, Palette.RULE)
        addView(ui.oneLine(ui.text(text, 12f, Palette.TEXT, 600)))
        addView(ui.icon("down", Palette.MUTED, 16).apply { rotation = if (open) 180f else 0f },
            LinearLayout.LayoutParams(dp(16), dp(16)).apply { leftMargin = dp(6) })
        setOnClickListener { onClick() }
    }

    // A tick box with its words, for the "Hide finished" settings
    private fun toggle(text: String, on: Boolean, onClick: () -> Unit): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(Ui.TAP_SIZE)
        setPadding(dp(4), 0, dp(4), 0)
        ui.press(this, null, 8)
        addView(FrameLayout(context).apply {
            background = ui.box(if (on) Palette.HEAD else Palette.RAISED, if (on) Palette.BORDER else Palette.RULE)
            if (on) addView(ui.icon("check", Palette.ON_HEAD, 16), FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(22), dp(22)))
        addView(ui.text(text, 13f).apply { setPadding(dp(10), 0, 0, 0) })
        contentDescription = text + if (on) ", on" else ", off"
        setOnClickListener { onClick() }
    }

    // A row in a list you can tap, with a ripple; the step you're on (or the open item) in the yellow "this one" box
    private fun tapRow(highlight: Boolean = false) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(Ui.TAP_SIZE)
        ui.press(this, if (highlight) Palette.TIP else null, Ui.CORNER, if (highlight) Palette.TIP_EDGE else null)
    }

    private fun label(text: String, size: Float, bold: Boolean = false) = ui.text(text, size, Palette.TEXT, if (bold) 600 else 400)
}
