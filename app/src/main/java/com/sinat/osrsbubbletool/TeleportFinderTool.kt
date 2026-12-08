package com.sinat.osrsbubbletool

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.core.content.edit
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import org.json.JSONObject

// Teleport Finder: type an NPC, monster or place, and see the teleports that land closest to it.
// Where things are comes from the OSRS Wiki (looked up when you search); the teleports are built in.
class TeleportFinderTool(private val context: Context, private val openSync: () -> Unit = {}) {

    companion object {
        // where the places, teleports and walking routes come from (shown with the ? button)
        private const val ABOUT = "Places from the OSRS Wiki. Teleports, the walking map and dungeon entrances from the Shortest Path plugin and RuneLite, and obstacles from the Golems Don't Die plugin. " +
            "Distances are walking routes, counting walls, doors, ladders and cave entrances. With Bubble Sync, " +
            "shortcuts you can't use yet are left out."
        private const val API = "https://oldschool.runescape.wiki/api.php"
        private const val RESULTS = 25   // results in the list (it scrolls)
        private const val ANY_WANT = 40  // teleports to reach in a search for the closest of many places (enough for a full list)
        private const val VERSIONS = 10  // "Altar (…)" pages to read when the page "Altar" itself has no map
    }

    private val ui = Ui(context)
    // Who's asking, sent with every wiki request (the wiki asks for it): the app, its version and its GitHub page,
    // nothing about the player. The same form as Better GE's.
    private val userAgent = "OldSchoolBubbleTool/" +
        (try { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }) +
        " Teleport Finder (github.com/sinat50/OldSchoolBubbleTool)"
    private val handler = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor()
    private var destroyed = false   // set when the tool is closed down (bubble closed, or dark mode/text size changed)
    private val prefs = context.getSharedPreferences("teleport_finder", Context.MODE_PRIVATE)
    private val sync = AccountSync(context)   // your quests and levels, if you've scanned your account (Bubble Sync)
    private val teleports: List<TeleportData.Teleport> by lazy {
        try { TeleportData.parse(context.assets.open("teleports.tsv").bufferedReader().use { it.readText() }) } catch (e: Exception) { emptyList() }
    }

    private val links: List<TeleportData.Link> by lazy {   // ladders, cave entrances and so on
        try { TeleportData.parseLinks(context.assets.open("entrances.tsv").bufferedReader().use { it.readText() }) } catch (e: Exception) { emptyList() }
    }
    // Real walking routes (walls, doors, ladders), loaded the first time they're needed
    private var walkMap: WalkMap? = null
    // Pages already read this session, with only the spots that have teleport results (only used on
    // the background thread). Picking a suggestion reuses it, so the page isn't downloaded twice.
    private val checked = HashMap<String, TeleportData.Page>()
    private var working: String? = null                      // the results being worked out right now
    private var lastKey: String? = null                      // the last results worked out, so redraws don't redo it
    private var lastList: List<TeleportData.Result> = emptyList()
    private var lastNeeds: List<String> = emptyList()           // what the ways in need, if you can't get there yet

    private lateinit var holder: FrameLayout
    private lateinit var results: LinearLayout
    private lateinit var resultsScroll: ScrollView   // the results scroll on their own, under the search box
    private lateinit var field: EditText
    private lateinit var badgeSlot: FrameLayout   // the "Synced" / "Not synced" Bubble Sync tag, redrawn when the window opens

    // What's on screen
    private var query = ""
    private var suggestions: List<String> = emptyList()
    private var suggestionsFor = ""                         // the text the suggestions were found for
    private var page: String? = null                       // the wiki page picked
    private var spots: List<TeleportData.Spot> = emptyList()
    private var spot = 0                                    // which of its spots (-1: several, none picked yet)
    private var closestOfMany = false                       // the page is one thing in many places (fairy rings): the closest of them all
    private var message: String? = null
    private var searchId = 0

    private fun dp(v: Int) = ui.dp(v)

    fun buildView(): View {
        holder = FrameLayout(context).apply { setBackgroundColor(Palette.SURFACE) }
        // The title and search box stay put at the top; the suggestions and results scroll underneath
        holder.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(4))
                val top = this
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(ui.note("Type an NPC, monster or place."), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    badgeSlot = FrameLayout(context)
                    addView(badgeSlot)
                    // where the places, teleports and routes come from, behind the ? (the full credits are on the
                    // Legal screen)
                    addView(ui.helpToggle(ABOUT, top) { 1 })
                }, full())
                field = ui.textBox("e.g. Zaff, Barrows, abyssal demon").apply {
                    setSingleLine()
                    imeOptions = EditorInfo.IME_ACTION_SEARCH
                    setText(query)
                    setOnEditorActionListener { _, _, _ ->
                        // the first suggestion, if it's for what's typed now (not still for an earlier, shorter search)
                        val first = if (suggestionsFor == text.toString().trim()) suggestions.firstOrNull() else null
                        first?.let { pick(it) } ?: searchNow(text.toString())
                        true
                    }
                    addTextChangedListener(object : TextWatcher {
                        private val lookUp = Runnable { suggest(text.toString()) }
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                        override fun afterTextChanged(s: Editable?) {
                            val q = s?.toString() ?: ""
                            if (q == query) return
                            query = q
                            // typing again: back to suggestions. The search count goes up too, so a picked page's
                            // wiki reply still on its way is dropped instead of bringing its results back.
                            if (page != null) { page = null; searchId++; spots = emptyList(); message = null; refresh() }
                            removeCallbacks(lookUp)
                            postDelayed(lookUp, 300)   // wait for a pause in typing
                        }
                    })
                }
                addView(field, full(6))
            }, full())
            resultsScroll = ScrollView(context).apply {
                isVerticalScrollBarEnabled = true
                isScrollbarFadingEnabled = false   // always show the scrollbar, so it's clear there's more
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(8), 0, dp(8), dp(12))
                    results = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                    addView(results, full(2))
                })
            }
            addView(resultsScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        })
        refresh()
        // back from the Bubble Sync tool: update the tag, and which teleports are faded
        holder.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { showBadge(); refresh() }
            override fun onViewDetachedFromWindow(v: View) {}
        })
        showBadge()
        return holder
    }

    private fun showBadge() {
        badgeSlot.removeAllViews()
        badgeSlot.addView(SyncBadge.view(context, sync) { openSync() })
    }

    // The window's ◀ button: from results back to the search
    fun canGoBack() = page != null

    fun goBack() {
        when {
            // a place picked from several: back to the list of them
            spots.size > 1 && spot >= 0 && !closestOfMany -> { spot = -1; refresh(); toTop() }
            // (the search count goes up so a wiki reply still on its way doesn't bring the results back)
            page != null -> { page = null; searchId++; spots = emptyList(); message = null; refresh(); toTop() }
        }
    }

    private fun toTop() {
        if (::resultsScroll.isInitialized) resultsScroll.post { resultsScroll.scrollTo(0, 0) }
    }

    // ---------------- Searching the wiki ----------------

    private fun suggest(q: String) {
        // a search was started (Search pressed, or a row tapped) before this waiting lookup came round: leave it be,
        // or it would cancel that search and leave "Finding…" on the screen for good
        if (page != null) return
        val text = q.trim()
        val id = ++searchId
        if (text.length < 2) { suggestions = emptyList(); refresh(); return }
        background {
            val list = try {
                // Only pages with a map or a spawn list on them, since those are the ones the finder can
                // place (this leaves out guides, money making pages, items and so on). One request: the
                // wiki's own search suggestions, each with whether it uses the Map or LocLine template.
                val json = JSONObject(get("$API?action=query&format=json&formatversion=2&redirects=1" +
                    "&generator=prefixsearch&gpsnamespace=0&gpslimit=30&gpssearch=" + URLEncoder.encode(text, "UTF-8") +
                    "&prop=templates&tltemplates=" + URLEncoder.encode("Template:Map|Template:LocLine", "UTF-8") + "&tllimit=max"))
                val pages = json.optJSONObject("query")?.optJSONArray("pages")
                val found = ArrayList<Pair<Int, String>>()
                if (pages != null) for (i in 0 until pages.length()) {
                    val pg = pages.getJSONObject(i)
                    val onMap = (pg.optJSONArray("templates")?.length() ?: 0) > 0
                    if (onMap) found.add(pg.optInt("index", 999) to pg.getString("title"))
                }
                // Then read those pages (all in one request, only ones not read before) and keep the ones
                // with somewhere the finder has teleports for, so every suggestion gives results
                val titles = found.sortedBy { it.first }.map { it.second }
                val candidates = TeleportData.usefulSuggestions(titles, 14)
                read(candidates)
                // A page with no map of its own ("Altar") had its "Altar (Ferox Enclave)" kind of pages left out
                // for nothing: read those too, and list them where it would have been
                val order = ArrayList<String>()
                for (t in candidates) {
                    val versions = if ('(' in t || checked[t]?.spots?.isNotEmpty() == true) emptyList()
                        else TeleportData.versionsOf(titles, t).take(VERSIONS)
                    if (versions.isEmpty()) order.add(t) else { read(versions); order.addAll(versions) }
                }
                TeleportData.differentPlaces(order, 8) { checked[it] }
            } catch (e: Exception) { null }
            handler.post {
                if (id != searchId) return@post
                if (list == null) { message = "Couldn't reach the OSRS Wiki. Check your internet connection."; suggestions = emptyList() }
                else { message = null; suggestions = list; suggestionsFor = text }
                if (page == null) refresh()
            }
        }
    }

    // Reads wiki pages (all in one request, only ones not read before) and remembers where each one's places are.
    // Background thread only.
    private fun read(titles: List<String>) {
        val need = titles.filter { it !in checked }
        if (need.isEmpty()) return
        val cj = JSONObject(get("$API?action=query&format=json&formatversion=2&prop=revisions&rvprop=content" +
            "&rvslots=main&titles=" + URLEncoder.encode(need.joinToString("|"), "UTF-8")))
        val got = cj.optJSONObject("query")?.optJSONArray("pages") ?: return
        for (i in 0 until got.length()) {
            val pg = got.getJSONObject(i)
            val content = pg.optJSONArray("revisions")?.optJSONObject(0)?.optJSONObject("slots")
                ?.optJSONObject("main")?.optString("content") ?: continue
            val t = pg.getString("title")
            // an item, a spell, a music track…: it has a map, but it isn't somewhere to go, so it's not suggested
            keep(t, if (TeleportData.notAPlace(content)) TeleportData.Page(emptyList()) else TeleportData.page(t, content))
        }
    }

    private fun searchNow(q: String) {
        if (q.isBlank()) return
        pick(q.trim())
    }

    // Looks up a wiki page and reads where it is on the map
    private fun pick(title: String) {
        hideKeyboard()
        page = title
        spots = emptyList()
        spot = 0
        closestOfMany = false
        message = "Finding $title on the wiki map…"
        refresh()
        toTop()
        val id = ++searchId
        background {
            // already read for the suggestions (if none of its spots had teleports, it's read again below to tell
            // apart a page with no map at all from one with no teleport nearby)
            var found: TeleportData.Page? = checked[title]?.takeIf { it.spots.isNotEmpty() }
            var onPage = found != null
            var realTitle = title
            if (found == null) try {
                val json = JSONObject(get("$API?action=parse&format=json&prop=wikitext&redirects=1&page=" + URLEncoder.encode(title, "UTF-8")))
                val parse = json.optJSONObject("parse")
                if (parse != null) {
                    realTitle = parse.optString("title", title)
                    val all = TeleportData.page(realTitle, parse.getJSONObject("wikitext").getString("*"))
                    onPage = all.spots.isNotEmpty()
                    found = keep(realTitle, all)
                } else found = TeleportData.Page(emptyList())
            } catch (e: Exception) { }
            handler.post {
                if (id != searchId) return@post
                page = realTitle
                when {
                    found == null -> message = "Couldn't reach the OSRS Wiki. Check your internet connection."
                    found.spots.isEmpty() && onPage -> message = "No teleport lands near $realTitle. " +
                        "Search for the way in instead (for example its entrance or the nearest town)."
                    found.spots.isEmpty() -> message = "The wiki page for $realTitle doesn't show where it is on the map. " +
                        "Try the NPC, monster or place itself (not an item or quest)."
                    else -> {
                        message = null
                        spots = found.spots
                        closestOfMany = found.closestOfMany
                        // several: you pick one first, unless they're all the same kind of thing (the closest of them is found)
                        spot = if (found.spots.size > 1 && !closestOfMany) -1 else 0
                        remember(realTitle)
                    }
                }
                refresh()
            }
        }
    }

    // The walking map, loaded the first time it's needed (background thread only)
    private fun map(): WalkMap = walkMap ?: WalkMap(
        context.assets.open("collision.bin").use { it.readBytes() },
        context.assets.open("walks.txt").bufferedReader().use { it.readText() },
        context.assets.open("dungeons.txt").bufferedReader().use { it.readText() }).also { walkMap = it }

    // Keeps only the spots the finder can give teleports for, and remembers them for this session
    // A page about a way of getting about the app knows every stop of (fairy rings, spirit trees, canoes) gets those
    // stops as its places, whatever its maps show.
    private fun keep(title: String, read: TeleportData.Page): TeleportData.Page {
        val map = try { map() } catch (e: Throwable) { null }
        val all = TeleportData.stations(teleports, title)?.takeIf { it.spots.isNotEmpty() } ?: read
        val good = all.spots.filter { TeleportData.hasResults(it, teleports, links, map) }
        val kept = TeleportData.Page(good, all.closestOfMany && good.size > 1, all.kind)
        if (checked.size > 300) checked.clear()   // plenty for a session; don't grow forever
        checked[title] = kept
        return kept
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", userAgent)
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    // Recent searches, newest first
    private fun recent(): List<String> = (prefs.getString("recent", "") ?: "").split('\n').filter { it.isNotBlank() }
    private fun remember(title: String) {
        val list = (listOf(title) + recent().filter { it != title }).take(6)
        prefs.edit { putString("recent", list.joinToString("\n")) }
    }

    // ---------------- Showing results ----------------

    private fun refresh() {
        if (!::results.isInitialized) return
        results.removeAllViews()
        message?.let { results.addView(ui.note(it), full(4)) }

        val p = page
        if (p == null) {
            // still typing: suggestions, or recent searches, as a ruled table
            val list = if (query.trim().length >= 2) suggestions else recent()
            if (list.isEmpty()) return
            val table = ui.table(if (query.trim().length < 2) "Recent" else "Places on the wiki map")
            for (t in list) table.addView(row(t) { pick(t) })
            results.addView(table, full(4))
            return
        }
        if (spots.isEmpty()) return

        // More than one spot (versions of an NPC, or areas a monster lives): pick one first. The list goes away once
        // one is picked; "Change place" (or ◀) brings it back.
        if (spots.size > 1 && spot < 0 && !closestOfMany) {
            val wrap = ui.table("Where? (${spots.size})")
            for ((i, s) in spots.withIndex()) {
                wrap.addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(Ui.TAP_SIZE)
                    setPadding(dp(8), dp(5), dp(8), dp(5))
                    ui.press(this, null)
                    addView(ui.text(if (s.levels.isEmpty()) s.label else "${s.label}  ·  ${s.levels}", 13f, Palette.TEXT, 500),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(ui.icon("next", Palette.MUTED, 16))
                    setOnClickListener { spot = i; refresh(); toTop() }
                })
            }
            results.addView(wrap, full(4))
            return
        }

        // One place, or (s == null) the closest of all the page's places: every fairy ring, every furnace
        val s = if (closestOfMany) null else spots[spot.coerceIn(0, spots.size - 1)]
        if (s == null) {
            results.addView(label(p, 14f, bold = true), full(10))
            results.addView(ui.note("Found in ${spots.size} places. The closest to a teleport first."), full(2))
        } else {
            results.addView(placeTitle(s), full(10))
            if (s.levels.isNotEmpty()) results.addView(ui.note(s.levels), full(1))
            val layer = TeleportData.layerOf(s.x, s.y)
            results.addView(ui.note(when (layer) {
                TeleportData.Layer.UNDERGROUND -> "Underground: distances include the walk to the way down."
                TeleportData.Layer.SEPARATE -> "In a separate area (like Zanaris): distances include the walk to the way in."
                else -> "Closest teleports first."
            }), full(2))
        }

        val data = sync.cached
        val checks = data?.let { TeleportNeeds(it) }
        fun missing(t: TeleportData.Teleport) = checks?.of(t) ?: emptyList()
        val key = (if (s == null) "any|$p|${spots.size}" else "${s.x},${s.y},${s.plane}") + "|${sync.state.hashCode()}"
        if (key != lastKey) {
            // Working out the walking routes takes a moment, so it's done in the background
            results.addView(ui.note("Working out the walking routes…"), full(8))
            if (working != key) {
                working = key
                val title = page.orEmpty()   // read here: the page can change while this works in the background
                val places = spots           // (and so can its places)
                background {
                    var needs = emptyList<String>()
                    val list = try {
                        val map = map()
                        // shortcuts, doors and boats your levels and quests don't allow yet are left out
                        val locked = if (checks == null) null else BooleanArray(map.requirements.size) { i ->
                            checks.of(map.requirements[i]).isNotEmpty()
                        }
                        if (s == null) {
                            // The closest of many places: one search from them all at once. For the closest fairy
                            // ring, only teleports you can use from anywhere count (see TeleportData.countsFor).
                            val counted = teleports.filter { TeleportData.countsFor(title, it) }
                            val usable = TeleportData.landingTiles(counted.filter { missing(it).isEmpty() })
                            val field = map.fromAny(IntArray(places.size) { WalkMap.pack(places[it].x, places[it].y, places[it].plane) },
                                usable, ANY_WANT, locked)
                            // (a place the wiki gave no name of its own is just one more of the page's: no "To:" line)
                            TeleportData.closestToAny(counted, map, field, places.map { if (it.label == title) "" else it.label }, RESULTS) {
                                missing(it).isNotEmpty()
                            }
                        } else {
                            // what the area is called, to find the way in if the walking map has none (the page's own
                            // name is left out: a monster's name says little about where its cave starts)
                            val hint = s.area.ifBlank { if (title.isEmpty() || !s.label.startsWith(title)) s.label else "" }
                            // stop once enough teleports you can use are reached (ones you can't use yet don't count)
                            val usable = TeleportData.landingTiles(teleports.filter { missing(it).isEmpty() })
                            val field = map.from(s.x, s.y, s.plane, usable, 70, hint = hint, locked = locked)
                            needs = field.needs
                            TeleportData.closestOnFoot(teleports, map, field, RESULTS) { missing(it).isNotEmpty() }
                                // somewhere the walking map doesn't cover at all: straight-line guesses
                                .ifEmpty { TeleportData.closest(teleports, s, RESULTS, links) { missing(it).isNotEmpty() } }
                        }
                    } catch (e: Throwable) {   // including running out of memory: fall back to straight-line guesses
                        try {
                            if (s == null) emptyList() else TeleportData.closest(teleports, s, RESULTS, links) { missing(it).isNotEmpty() }
                        } catch (e2: Throwable) { emptyList() }
                    }
                    handler.post {
                        if (working != key) return@post
                        working = null; lastKey = key; lastList = list; lastNeeds = needs
                        refresh()
                    }
                }
            }
            return
        }
        val list = lastList
        if (lastNeeds.isNotEmpty()) {
            // closed off for you: the ways in need levels or quests you don't have yet (from Bubble Sync)
            results.addView(ui.banner("You can't walk here yet. The way in needs " +
                (if (lastNeeds.size <= 4) lastNeeds.joinToString(", ") else lastNeeds.take(4).joinToString(", ") + " or more") + "."), full(8))
        }
        if (list.isEmpty()) {
            if (lastNeeds.isNotEmpty()) return
            results.addView(label("No teleport lands near here. Search for the way in instead (for example its entrance or the nearest town).", 12f),
                full(8))
            return
        }
        // The teleports, closest first, as one ruled table
        val table = ui.table("Closest teleports")
        for (r in list) {
            val miss = missing(r.teleport)
            table.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                if (miss.isNotEmpty()) alpha = 0.55f
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(label(r.teleport.name, 13f, bold = true))
                    // which of the page's many places this one is near ("To: Fairy ring DKR")
                    r.place?.let { addView(label("To: $it", 12f)) }
                    val how = listOfNotNull(r.teleport.category, r.teleport.how.takeIf { it.isNotEmpty() }).joinToString(" · ")
                    addView(ui.note(how))
                    // other teleports landing in the same place
                    if (r.also.isNotEmpty()) {
                        val names = r.also.take(3).joinToString(", ") { it.name } + if (r.also.size > 3) " and ${r.also.size - 3} more" else ""
                        addView(ui.note("Also: $names"))
                    }
                    // the way in or out the route goes through, e.g. "Then: Climb-down Trapdoor"
                    r.via?.let { addView(label("Then: $it", 12f)) }
                    if (r.guess) addView(ui.text("The way in isn't on the walking map, so this distance is a guess.", 12f, Palette.CAUTION))
                    when {
                        miss.isNotEmpty() -> addView(ui.text("You still need: " + plainNeeds(miss.joinToString(", ")), 12f, Palette.CAUTION, 600))
                        r.teleport.requirements.isNotBlank() -> addView(ui.note("Needs: " + plainNeeds(r.teleport.requirements)))
                    }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END
                    addView(label(TeleportData.describe(r.tiles).substringBefore(" · "), 12f, bold = true).apply { gravity = Gravity.END })
                    if (r.tiles > 6) addView(ui.note(TeleportData.describe(r.tiles).substringAfter(" · ")).apply { gravity = Gravity.END })
                    if (r.viaEntrance && r.via == null && !r.guess) addView(ui.note("via entrance").apply { gravity = Gravity.END })
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
            })
        }
        results.addView(table, full(8))
        if (data != null) results.addView(ui.note("Faded: teleports your quests or levels don't allow yet. Items you own aren't checked."), full(6))
    }

    // The place's name, with a "Change place" button beside it when the page has several places
    private fun placeTitle(s: TeleportData.Spot): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(label(s.label, 14f, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (spots.size > 1) addView(ui.button("Change place") { spot = -1; refresh(); toTop() }.apply {
            minWidth = 0
            textSize = 12f
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) })
    }

    private fun row(text: String, onClick: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(Ui.TAP_SIZE)
        setPadding(dp(8), dp(6), dp(8), dp(6))
        ui.press(this, null)
        addView(label(text, 13f, bold = true))
        setOnClickListener { onClick() }
    }

    private fun hideKeyboard() {
        if (!::field.isInitialized) return
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(field.windowToken, 0)
    }

    // Runs a job on the background thread, unless the tool has been closed down. A wiki request that was
    // already running can still finish after that and ask for more work, which would crash the app.
    private fun background(job: () -> Unit) {
        if (!destroyed) work.execute(job)
    }

    fun destroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        work.shutdownNow()
    }

    private fun full(top: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun label(text: String, size: Float, bold: Boolean = false) =
        ui.text(text, size, Palette.TEXT, if (bold) 600 else 400)

    // A cape's requirement as players would say it ("Max Total" is how the teleport list writes the max cape's)
    private fun plainNeeds(text: String) = text
        .replace("Max Total", "every skill at 99")
        .replace("Max Quest", "every quest done")
        .replace("Max Music", "every music track unlocked")
}

// What a teleport's or a shortcut's requirements still need on your synced account: skill levels and quests, plus
// "40 Combat" (your combat level), "Max Total" (every skill at 99, for the max cape) and "Max Quest" (every quest done,
// for the quest point cape). "Max Music" (the music cape) can't be checked, as the sync code has no music tracks, so it
// never fades. Worked out once per account, as it's asked for every teleport. No Android parts (TeleportNeedsTest).
class TeleportNeeds(private val data: Account) {

    private val combat = QuestBook.combatLevel(data)

    // every skill at 99 (null if the code is missing a skill: not known)
    private val maxTotal: Boolean? = run {
        val levels = SyncCode.SKILLS.map { data.level(it) ?: return@run null }
        levels.all { it >= 99 }
    }

    // every quest finished (miniquests aren't needed for the quest point cape)
    private val maxQuest: Boolean? = QuestBook.tally(data, miniquests = false).let { if (it.total > 0) it.done >= it.total else null }

    fun of(t: TeleportData.Teleport): List<String> = of(t.requirements)

    fun of(requirements: String): List<String> = TeleportData.unmet(requirements,
        levels = { skill -> if (skill.equals("Combat", ignoreCase = true)) combat else data.level(skill) },
        questDone = { q -> data.questState(q)?.let { it == Account.FINISHED } },
        maxed = { what -> when (what) { "Total" -> maxTotal; "Quest" -> maxQuest; else -> null } })
}
