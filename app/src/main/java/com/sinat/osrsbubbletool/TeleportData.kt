package com.sinat.osrsbubbletool

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

// The Teleport Finder's logic: every teleport destination (from the Shortest Path RuneLite plugin's data,
// bundled as assets/teleports.tsv), finding a place's coordinates on its OSRS Wiki page, and ranking
// teleports by how close they land. No Android parts, so it can be tested on a computer.
// The teleport, entrance and walking data (assets/teleports.tsv, entrances.tsv, collision.bin, walks.txt, dungeons.txt) come from Shortest Path
// (Copyright (c) Skretzo and contributors) and RuneLite's world map (Copyright (c) 2020, Arman S),
// both BSD 2-Clause License; the full notices are on the app's Legal screen.
object TeleportData {

    class Teleport(val name: String, val category: String, val x: Int, val y: Int, val plane: Int,
                   val requirements: String, val how: String)

    // A place to go: one spot on the map
    // levels: the monster's combat level(s) there, when the wiki gives them ("Level 227", "Levels 90-100")
    // area: where the wiki says it is ("God Wars Dungeon"), used to find the way in to closed-off places
    class Spot(val label: String, val x: Int, val y: Int, val plane: Int, val levels: String = "", val area: String = "")

    // via: the way in or out the route goes through (a cave entrance, a boat…), if any.
    // guess: the route uses a way into a cave that isn't on the walking map, so the distance is an estimate.
    // also: other teleports that land in the same place (a tablet and its spell, a cape and its max cape)
    // place: in a search for the closest of many places (every fairy ring), which of them this teleport is near
    class Result(val teleport: Teleport, val tiles: Int, val viaEntrance: Boolean, val via: String? = null, val guess: Boolean = false,
                 val also: List<Teleport> = emptyList(), val place: String? = null)

    fun parse(tsv: String): List<Teleport> = tsv.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { line ->
            val f = line.split('\t')
            if (f.size < 5) return@mapNotNull null
            val x = f[2].toIntOrNull() ?: return@mapNotNull null
            val y = f[3].toIntOrNull() ?: return@mapNotNull null
            Teleport(f[0], f[1], x, y, f[4].toIntOrNull() ?: 0, f.getOrElse(5) { "" }, f.getOrElse(6) { "" })
        }.toList()

    // ---------------- Where things are on the map ----------------

    // The game world: the main surface (y below 4000), caves and dungeons (6400 tiles "above" the
    // place they're under), and separate areas like Zanaris, the Abyss and instances.
    enum class Layer { SURFACE, UNDERGROUND, SEPARATE }

    fun layerOf(x: Int, y: Int): Layer = when {
        x >= 4000 -> Layer.SEPARATE
        y < 4000 -> Layer.SURFACE
        y >= 6400 -> Layer.UNDERGROUND
        else -> Layer.SEPARATE
    }

    private const val ENTRANCE_PENALTY = 25   // guess for finding and going through the way in or out of a dungeon
    private const val SAME_DUNGEON = 60       // underground spots further apart than this are probably different caves
    private const val CAVE_WALK = 60          // how far you can walk inside a cave or other area before it's probably a different one
    private const val LINK_COST = 3           // climbing a ladder, going through a cave entrance…

    private fun cheb(ax: Int, ay: Int, bx: Int, by: Int) = max(abs(ax - bx), abs(ay - by))

    // A rough guess, for places with no known ways in: caves sit 6400 tiles "above" the land they're under.
    // Tiles from a teleport's landing spot to the target (the game moves diagonally as fast as straight,
    // so it's the bigger of the two distances), or null if a teleport can't sensibly get there
    fun distance(t: Teleport, s: Spot): Pair<Int, Boolean>? {
        val tl = layerOf(t.x, t.y)
        val sl = layerOf(s.x, s.y)
        return when {
            tl == sl && tl != Layer.SEPARATE -> {
                val direct = cheb(t.x, t.y, s.x, s.y)
                // underground: only the same dungeon if it's close; otherwise go up and walk between the entrances
                if (tl == Layer.UNDERGROUND && direct > SAME_DUNGEON) cheb(t.x, t.y - 6400, s.x, s.y - 6400) + 2 * ENTRANCE_PENALTY to true
                else direct to false
            }
            tl == Layer.SURFACE && sl == Layer.UNDERGROUND -> cheb(t.x, t.y, s.x, s.y - 6400) + ENTRANCE_PENALTY to true
            tl == Layer.UNDERGROUND && sl == Layer.SURFACE -> cheb(t.x, t.y - 6400, s.x, s.y) + ENTRANCE_PENALTY to true
            tl == Layer.SEPARATE && sl == Layer.SEPARATE -> cheb(t.x, t.y, s.x, s.y).takeIf { it < 400 }?.let { it to false }
            else -> null
        }
    }

    // ---------------- Ways in and out (ladders, cave entrances, stairs to other areas) ----------------

    class Link(val fromX: Int, val fromY: Int, val toX: Int, val toY: Int, val what: String)

    fun parseLinks(tsv: String): List<Link> = tsv.lineSequence()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .mapNotNull { line ->
            val f = line.split('\t')
            if (f.size < 4) return@mapNotNull null
            Link(f[0].toIntOrNull() ?: return@mapNotNull null, f[1].toIntOrNull() ?: return@mapNotNull null,
                f[2].toIntOrNull() ?: return@mapNotNull null, f[3].toIntOrNull() ?: return@mapNotNull null, f.getOrElse(4) { "" })
        }.toList()

    // Walking in a straight line between two points in the same part of the world.
    // Inside caves only short walks count, since two caves can sit side by side without joining.
    private fun walk(ax: Int, ay: Int, bx: Int, by: Int): Int? {
        val la = layerOf(ax, ay)
        if (la != layerOf(bx, by)) return null
        val d = cheb(ax, ay, bx, by)
        return if (la == Layer.SURFACE || d <= CAVE_WALK) d else null
    }

    // For one target: the fewest tiles to it after using each way in/out (null = can't reach it that way)
    private fun costsTo(links: List<Link>, s: Spot): IntArray {
        val n = links.size
        val cost = IntArray(n) { i -> walk(links[i].toX, links[i].toY, s.x, s.y)?.plus(LINK_COST) ?: Int.MAX_VALUE }
        val done = BooleanArray(n)
        while (true) {
            var best = -1
            for (i in 0 until n) if (!done[i] && cost[i] != Int.MAX_VALUE && (best < 0 || cost[i] < cost[best])) best = i
            if (best < 0) break
            done[best] = true
            val b = links[best]
            for (i in 0 until n) {
                if (done[i]) continue
                val w = walk(links[i].toX, links[i].toY, b.fromX, b.fromY) ?: continue
                val c = w + LINK_COST + cost[best]
                if (c < cost[i]) cost[i] = c
            }
        }
        return cost
    }

    // Tiles from a teleport to the target, going through ways in and out where needed
    private fun route(t: Teleport, s: Spot, links: List<Link>, costs: IntArray): Pair<Int, Boolean>? {
        var best = walk(t.x, t.y, s.x, s.y)
        var via = false
        for (i in links.indices) {
            if (costs[i] == Int.MAX_VALUE) continue
            val w = walk(t.x, t.y, links[i].fromX, links[i].fromY) ?: continue
            val c = w + costs[i]
            if (best == null || c < best) { best = c; via = true }
        }
        return best?.let { it to via }
    }

    // The closest teleports to a spot, closest first. locked: teleports you can't use yet (shown last)
    // links: the known ways in and out; places without any fall back to the rough guess
    fun closest(all: List<Teleport>, s: Spot, count: Int = 10, links: List<Link> = emptyList(),
                locked: (Teleport) -> Boolean = { false }): List<Result> {
        val costs = costsTo(links, s)
        return rank(all.mapNotNull { t -> (route(t, s, links, costs) ?: distance(t, s))?.let { (d, via) -> Result(t, d, via) } }, count, locked)
    }

    // Whether a search from here gives any teleports: the walking map covers it (a route can be
    // worked out), or a teleport is close enough for a straight-line guess
    fun hasResults(s: Spot, all: List<Teleport>, links: List<Link>, map: WalkMap?): Boolean =
        map?.covers(s.x, s.y) == true || closest(all, s, 1, links).isNotEmpty()

    // Each teleport's landing tile, for the walking search to stop once enough are reached
    fun landingTiles(all: List<Teleport>): Set<Int> = all.mapTo(HashSet()) { WalkMap.pack(it.x, it.y, it.plane) }

    // The closest teleports by real walking distance (walls, rivers, doors and ladders counted), from the
    // walking map spread out from the target. Empty when none are within reach of it.
    fun closestOnFoot(all: List<Teleport>, map: WalkMap, field: WalkMap.Field, count: Int = 10,
                      locked: (Teleport) -> Boolean = { false }): List<Result> {
        val found = all.mapNotNull { t ->
            field.near(t.x, t.y, t.plane)?.let { r ->
                val name = if (r.via == WalkMap.NO_WAY) null else map.name(r.via)
                Result(t, r.tiles, r.via != WalkMap.NO_WAY || r.guess, name, r.guess)
            }
        }
        // When there are real routes, leave out guessed ones that are much longer: those are the search
        // squeezing out of a closed-off place, and only clutter the list
        val bestReal = found.filter { !it.guess }.minOfOrNull { it.tiles }
        val kept = if (bestReal == null) found else found.filter { !it.guess || it.tiles <= bestReal * 2 + 100 }
        return rank(kept, count, locked)
    }

    // Closest first (ones you can't use yet last). Teleports landing in the same place are shown as one row,
    // with the others listed under it, so the list shows more different places.
    private fun rank(list: List<Result>, count: Int, locked: (Teleport) -> Boolean): List<Result> {
        val sorted = list.sortedWith(compareBy<Result> { locked(it.teleport) }.thenBy { it.tiles }.thenBy { it.teleport.name.length })
        // a teleport joins the first row whose teleport lands within 3 tiles of it, or within 6 with about the same
        // walk (the Clan Wars portal and the Ferox Enclave canoe, Pest Control's two teleports; not one each side of a
        // wall); same plane, and both usable or both not
        val groups = ArrayList<MutableList<Result>>()
        for (r in sorted) {
            val t = r.teleport
            val lock = locked(t)
            val g = groups.firstOrNull { g -> val h = g.first().teleport
                val apart = max(abs(h.x - t.x), abs(h.y - t.y))
                h.plane == t.plane && locked(h) == lock && (apart <= 3 || (apart <= 6 && abs(g.first().tiles - r.tiles) <= 6)) }
            if (g != null) g.add(r) else groups.add(arrayListOf(r))
        }
        // (a row named after a teleport a few steps further than its canoe is put back in order)
        return groups.take(count).map { row(it) }.sortedWith(compareBy<Result> { locked(it.teleport) }.thenBy { it.tiles })
    }

    // One row for teleports that lead to the same place (closest first): which of them is named on the row, and
    // which are listed under it as "Also".
    private fun row(group: List<Result>, place: String? = null): Result {
        // The row is named after a teleport you can use from anywhere, when one lands about as close (within 6
        // tiles' walk) as a canoe or fairy ring that happens to stop there; and after the skill cape, not the max cape
        val best = group.first().tiles
        val first = group.filter { it.tiles <= best + SAME_WALK }
            .minWith(compareBy<Result> { !fromAnywhere(it.teleport) }.thenBy { maxCape(it.teleport) })
        val rest = group.filter { it !== first }.map { it.teleport }
        // a max cape does everything a skill cape does, so beside one it isn't worth its own mention
        val capes = group.any { !maxCape(it.teleport) && it.teleport.name.contains(" cape", ignoreCase = true) }
        // versions of the same thing ("Explorer's ring" and "Explorer's ring 2", a scroll and its copy in the master
        // scroll book) aren't worth listing twice
        val others = rest.filter { !(capes && maxCape(it)) }
            .distinctBy { family(it.name) }
            .filter { family(it.name) != family(first.teleport.name) }
        return Result(first.teleport, first.tiles, first.viaEntrance, first.via, first.guess, others, place)
    }

    private const val SAME_WALK = 6     // tiles: walks this close in length are as good as each other
    private const val ALSO_WITHIN = 30  // tiles: how much longer a walk can be and still be listed under a place's closest teleport

    // Ways of getting about that only run between their own stops: you have to be at one to use it
    private val STATION_KINDS = setOf("Canoe", "Charter ship", "Fairy ring", "Spirit tree", "Gnome glider", "Minecart",
        "Quetzal", "Magic carpet", "Hot air balloon", "Magic mushtree")
    fun fromAnywhere(t: Teleport) = t.category !in STATION_KINDS
    private fun maxCape(t: Teleport) = t.name.startsWith("Max cape")

    // What a teleport is a version of: "Ring of dueling(8)" and "Explorer's ring 2" are their rings, "Enchanted lyre
    // (i)" the lyre, "Master scroll book: Digsite teleport" the Digsite teleport scroll it holds a copy of, and the
    // perfected quetzal whistle and eternal teleport crystal go where the plain ones do
    internal fun family(name: String): String = name.removePrefix("Master scroll book: ")
        .replace("Perfected quetzal whistle(i)", "Quetzal whistle").replace("Eternal teleport crystal", "Teleport crystal")
        .substringBefore(':').replace("(i)", "").trimEnd('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', ' ', '(', ')')

    // ---------------- The closest of many places ----------------

    // Wiki pages about a way of getting about that the app already knows every stop of (teleports.tsv), by the
    // kind its stops are listed under there. Searching for one means "the closest fairy ring", not one place.
    private val NETWORKS = mapOf("fairy ring" to "Fairy ring", "spirit tree" to "Spirit tree", "gnome glider" to "Gnome glider",
        "canoe" to "Canoe", "charter ship" to "Charter ship", "balloon transport system" to "Hot air balloon",
        "quetzal transport system" to "Quetzal", "magic carpet" to "Magic carpet",
        "mycelium transportation system" to "Magic mushtree", "lovakengj minecart network" to "Minecart")

    fun network(title: String): String? = NETWORKS[title.trim().lowercase()]

    // Every stop of the network a wiki page is about, as places to search from; null for any other page
    fun stations(all: List<Teleport>, title: String): Page? {
        val kind = network(title) ?: return null
        return Page(all.filter { it.category == kind }.map { Spot(it.name, it.x, it.y, it.plane) }, closestOfMany = true)
    }

    // The teleports that count in a search for the closest of a page's many places. For a network (the closest fairy
    // ring): only teleports you can use from anywhere. The network's own stops would each be "right there", and
    // another network's (a canoe, a glider) only help if you're already standing at one of its stops, which isn't
    // what "closest teleport" means. For anything else (the closest furnace): every teleport, as in a usual search.
    fun countsFor(title: String, t: Teleport): Boolean = network(title) == null || fromAnywhere(t)

    // The closest teleport to each of many places (from a WalkMap.fromAny search), closest first: one row per
    // place, saying which place it leads to, with that place's other teleports under it.
    // names: what each place is called, in the order the search was given them ("" for one with no name of its own)
    fun closestToAny(all: List<Teleport>, map: WalkMap, field: WalkMap.Field, names: List<String>, count: Int = 10,
                     locked: (Teleport) -> Boolean = { false }): List<Result> {
        val byPlace = HashMap<Int, MutableList<Result>>()
        for (t in all) {
            val r = field.near(t.x, t.y, t.plane) ?: continue
            byPlace.getOrPut(r.start) { ArrayList() }.add(Result(t, r.tiles, r.via != WalkMap.NO_WAY || r.guess,
                if (r.via == WalkMap.NO_WAY) null else map.name(r.via), r.guess))
        }
        val rows = byPlace.map { (place, found) ->
            val sorted = found.sortedWith(compareBy<Result> { locked(it.teleport) }.thenBy { it.tiles }.thenBy { it.teleport.name.length })
            val head = sorted.first()
            // under it: the same place's other teleports that are nearly as close, and usable if it is
            row(sorted.filter { locked(it.teleport) == locked(head.teleport) && it.tiles <= head.tiles + ALSO_WITHIN },
                names.getOrNull(place)?.takeIf { it.isNotEmpty() })
        }
        return rows.sortedWith(compareBy<Result> { locked(it.teleport) }.thenBy { it.tiles }).take(count)
    }

    // ---------------- Search suggestions ----------------

    // Wiki pages that are never a place to go: sub-pages ("Brutal black dragon/Strategies") and
    // versions of a page about something else ("Brutal black dragon (interface item)", "(music track)"),
    // or about somewhere you can't travel to with teleports (minigame copies, holiday events, other game modes)
    private val NOT_A_PLACE = listOf("item", "interface", "music", "track", "disambiguation", "historical",
        "emote", "animation", "sound", "beta", "deadman", "league", "last man standing", "update", "achievement",
        "skill", "spell", "prayer", "unobtainable", "cosmetic", "pet", "follower", "nightmare zone", "cutscene",
        "event", "holiday", "christmas", "halloween", "hallowe'en", "easter", "birthday", "april fools",
        "tutorial", "fight caves wave", "echo", "mirror", "clone", "illusion", "npc contact", "relic", "painting",
        "old school museum")
    private val NOT_A_PLACE_RE = NOT_A_PLACE.map { Regex("""\b""" + Regex.escape(it) + """s?\b""") }
    // (the patterns read from wiki pages, made once rather than on every call)
    private val BRACKET_RE = Regex("""\(([^)]*)\)\s*$""")
    private val COMBAT_RE = Regex("""\|\s*combat(\d*)\s*=\s*([^\n|}]+)""")
    private val VERSION_RE = Regex("""\|\s*version(\d+)\s*=\s*([^\n|}]+)""")
    private val LOCATION_RE = Regex("""\|\s*location(\d*)\s*=\s*([^\n]+)""")
    private val MAP_KEY_RE = Regex("""\|\s*map(\d*)\s*=\s*$""", RegexOption.IGNORE_CASE)
    private val XY_RE = Regex("""^\s*(\d+)\s*,\s*(\d+)""")
    // (also as the map's first setting, "{{Map|type=maplink|…", which has no bar before it in what's read here)
    private val MAPLINK_RE = Regex("""(?:^|\|)\s*type\s*=\s*maplink""", RegexOption.IGNORE_CASE)
    private val COORDS_RE = Regex("""x:(\d+),y:(\d+)""")
    private val NUMBER_RE = Regex("""\d+""")
    private val LINK_RE = Regex("""\[\[(?:[^\]|]*\|)?([^\]]*)\]\]""")
    private val TEMPLATE_RE = Regex("""\{\{[^}]*\}\}""")
    private val TAG_RE = Regex("<[^>]*>")
    private val SPACES_RE = Regex("\\s+")
    private val SKILL_REQ = Regex("""^(\d+)\s+([A-Za-z]+)$""")   // "70 Agility" (made once: checked very often)
    private val MAX_REQ = Regex("""^Max\s+([A-Za-z]+)$""")   // "Max Total", "Max Quest", "Max Music": a skill cape's teleports
    private val YEAR = Regex("""\b(19|20)\d\d\b""")   // "Santa (2019)": a holiday event from that year

    // The suggestions worth showing: pages that are places, one line per place. "Black dragon" already
    // lists every area black dragons live in, so "Black dragon (Wilderness)" and the like are left out
    // when the main page is there too.
    fun usefulSuggestions(titles: List<String>, count: Int): List<String> {
        val kept = titles.filter { t ->
            if ('/' in t) return@filter false
            val bracket = BRACKET_RE.find(t)?.groupValues?.get(1)?.lowercase() ?: return@filter true
            NOT_A_PLACE_RE.none { it.containsMatchIn(bracket) } && !YEAR.containsMatchIn(bracket)
        }.distinctBy { it.lowercase() }
        val bases = kept.filter { '(' !in it }.map { it.lowercase().trim() }.toSet()
        return kept.filter { t ->
            val base = t.substringBefore(" (", t).lowercase().trim()
            base == t.lowercase().trim() || base !in bases
        }.take(count)
    }

    // The "Altar (Ferox Enclave)" kind of pages that usefulSuggestions left out because the page "Altar" was there
    // too. They're wanted after all when that page turns out to have no map of its own (the Altar page has none, so
    // typing "altar" showed no real altar at all).
    fun versionsOf(titles: List<String>, base: String): List<String> = titles.filter { t ->
        val bracket = BRACKET_RE.find(t)?.groupValues?.get(1)?.lowercase() ?: return@filter false
        '/' !in t && t.substringBefore(" (").trim().equals(base.trim(), ignoreCase = true) &&
            NOT_A_PLACE_RE.none { it.containsMatchIn(bracket) } && !YEAR.containsMatchIn(bracket)
    }.distinctBy { it.lowercase() }

    // The suggestions to show, once their pages are read: ones with nowhere to go are left out, and so is a shop's
    // page when the list has its shopkeeper or building at the same spots ("Bob's Brilliant Axes." beside "Bob";
    // "Slayer Rewards" and "Slayer Equipment (shop)" beside "Slayer Master"), or another shop there. Two people who
    // happen to stand together both stay: you may be looking for either by name.
    // pageOf: what was read from a page (null: nothing)
    fun differentPlaces(titles: List<String>, count: Int, pageOf: (String) -> Page?): List<String> {
        val pages = titles.mapNotNull { t -> pageOf(t)?.takeIf { it.spots.isNotEmpty() }?.let { t to it } }
        return pages.filterIndexed { i, (_, page) ->
            page.kind != "Shop" || pages.withIndex().none { (j, other) ->
                j != i && (other.second.kind != "Shop" || j < i) && sameSpots(page.spots, other.second.spots)
            }
        }.map { it.first }.take(count)
    }

    // The same places, give or take one: every spot of the shorter list is within 3 tiles of one in the longer
    private fun sameSpots(a: List<Spot>, b: List<Spot>): Boolean {
        val (few, many) = if (a.size <= b.size) a to b else b to a
        return many.size - few.size <= 1 && few.all { sp -> many.any { it.plane == sp.plane && cheb(it.x, it.y, sp.x, sp.y) <= SAME_SPOT } }
    }
    private const val SAME_SPOT = 3   // tiles: two pages' spots this close are the same spot (a shopkeeper at the counter)

    // What a wiki page is about, from its first information box: "NPC", "Monster", "Scenery", "Location", "Quest",
    // "Item"… ("" if it has none)
    fun kind(wikitext: String): String = INFOBOX_RE.find(wikitext)?.groupValues?.get(1)?.trim().orEmpty()
    private val INFOBOX_RE = Regex("""\{\{\s*Infobox ([A-Za-z ]+?)\s*[\n|]""")

    // Pages that have a map but aren't somewhere to go: an item (its map shows where it teleports to or where it's
    // found: "Slayer ring", "Fairy mushroom"), a spell, a League relic, a music track (where it unlocks), a skill, an
    // achievement diary or a Slayer task. They aren't offered as suggestions.
    private val NOT_PLACE_KINDS = setOf("Item", "Relic", "Spell", "Music", "Skill", "Achievement Diary", "Slayer")
    fun notAPlace(wikitext: String): Boolean = kind(wikitext) in NOT_PLACE_KINDS

    // ---------------- Reading a wiki page ----------------

    // What a wiki page gives the finder. closestOfMany: the page is about one kind of thing found in many places (fairy rings,
    // furnaces, bank deposit boxes), so the search is for the closest of them all, not for one you pick first.
    // kind: what the page is about, from its information box ("NPC", "Shop", "Scenery"…)
    class Page(val spots: List<Spot>, val closestOfMany: Boolean = false, val kind: String = "")

    private const val MANY = 3          // this many places with no name of their own: one kind of thing in many places
    private const val MIN_COORD = 1000  // the game's map starts beyond this; anything lower is a placeholder ("x=0000")
    private val COMMENT_RE = Regex("""<!--.*?-->""", RegexOption.DOT_MATCHES_ALL)
    private val STARTMAP_RE = Regex("""\|\s*startmap\s*=\s*(\d+)\s*,\s*(\d+)(?:\s*,\s*plane\s*:\s*(\d))?""", RegexOption.IGNORE_CASE)

    // The spots on a wiki page: its map(s), or for monsters, where they spawn (the middle of each area).
    // Pages with several versions (an NPC who moves after a quest) give one spot per version.
    fun spotsFrom(title: String, wikitext: String): List<Spot> = page(title, wikitext).spots

    fun page(title: String, pageText: String): Page {
        // (text the wiki's editors have commented out isn't on the page: the Bank Deposit Box page keeps a blank
        // row there with a map at "x=0000")
        val wikitext = pageText.replace(COMMENT_RE, "")
        val kind = kind(wikitext)
        // A quest's page has a map for every stop along the way. The one place it stands for is where it starts.
        if (kind == "Quest") STARTMAP_RE.find(wikitext)?.let { m ->
            val x = m.groupValues[1].toInt(); val y = m.groupValues[2].toInt()
            if (x >= MIN_COORD && y >= MIN_COORD) return Page(listOf(Spot(title, x, y, m.groupValues[3].toIntOrNull() ?: 0)), kind = "Quest")
        }

        val spots = ArrayList<Spot>()
        val versions = HashMap<String, String>()
        // combat level for each version ("|combat2 = 227"), or one for the whole page ("|combat = 227")
        val combat = HashMap<String, String>()
        COMBAT_RE.findAll(wikitext).forEach {
            val v = clean(it.groupValues[2])
            if (v.isNotEmpty() && it.groupValues[1] !in combat) combat[it.groupValues[1]] = v
        }
        VERSION_RE.findAll(wikitext).forEach {
            val v = clean(it.groupValues[2])
            if (v.isNotEmpty() && it.groupValues[1] !in versions) versions[it.groupValues[1]] = v   // the first real name
        }

        // where it is, for each version ("|location2 = [[God Wars Dungeon]]") or for the whole page
        val where = HashMap<String, String>()
        LOCATION_RE.findAll(wikitext).forEach {
            val v = clean(it.groupValues[2].substringBefore("|}}").trimEnd('|', '}', ' '))
            if (v.isNotEmpty() && it.groupValues[1] !in where) where[it.groupValues[1]] = v
        }

        // {{Map|x=3210|y=3448|plane=1}}, {{Map|3203,3434}} or {{Map|x:3287,y:6055}}, often as "|map2 = {{Map…}}". Small
        // "maplink" pins ({{map|3208,3214|type=maplink|…|group=Bowl}}) mostly mark things found there, like a town's
        // item spawns (the Lumbridge page has one for every item, even eggs at the farms north of it): they're only
        // used when the page has no map of its own.
        val pins = ArrayList<Spot>()
        val loose = HashSet<Spot>()            // maps in the page's text, not its information box: no name from the page
        val overview = HashSet<Spot>()         // the information box's own map
        val placeOf = HashMap<Spot, String>()  // what the wiki calls a loose map's place, if it says
        for ((start, body) in templates(wikitext, MAP_OPENER)) {
            val mapKey = MAP_KEY_RE.find(wikitext.substring(maxOf(0, start - 20), start))
            var x: Int? = null; var y: Int? = null; var plane = 0
            for (part in topLevelParts(body)) {
                val eq = part.indexOf('=')
                if (eq > 0) {
                    val k = part.substring(0, eq).trim().lowercase()
                    val v = part.substring(eq + 1).trim()
                    when (k) { "x" -> x = v.toIntOrNull(); "y" -> y = v.toIntOrNull(); "plane" -> plane = v.toIntOrNull() ?: 0 }
                } else if (x == null) {
                    XY_RE.find(part)?.let { x = it.groupValues[1].toIntOrNull(); y = it.groupValues[2].toIntOrNull() }
                }
            }
            // The third way of writing it, as on the Anvil page: the first of its "x:3287,y:6055" tiles, when they
            // are all one place (a row of anvils). A map of pins far apart (the Catacombs of Kourend's six ways
            // in) shows several places, and which one is meant can't be told.
            if (x == null || y == null) {
                val tiles = COORDS_RE.findAll(body).map { (it.groupValues[1].toIntOrNull() ?: 0) to (it.groupValues[2].toIntOrNull() ?: 0) }.toList()
                val first = tiles.firstOrNull()
                if (first != null && tiles.all { cheb(it.first, it.second, first.first, first.second) <= SAME_PLACE }) { x = first.first; y = first.second }
            }
            val vx = x; val vy = y
            if (vx != null && vy != null && vx >= MIN_COORD && vy >= MIN_COORD) {
                val key = mapKey?.groupValues?.get(1).orEmpty()
                // a version called just "1" or "2", or the same as the page, isn't a name
                val version = (if (key.isNotEmpty()) versions[key] else null)
                    ?.takeIf { !NUMBER_RE.matches(it) && !it.equals(title, ignoreCase = true) }
                val label = when {
                    version == null -> title
                    title.endsWith(")") -> "$title, $version"   // "Portal (Castle Wars), Red", not two brackets in a row
                    else -> "$title ($version)"
                }
                val spot = Spot(label, vx, vy, plane, levelText(combat[key] ?: combat[""]), where[key] ?: where[""] ?: "")
                if (mapKey == null) {
                    loose.add(spot)
                    placeName(wikitext, start, body, title).let { if (it.isNotEmpty()) placeOf[spot] = it }
                } else if (version == null) overview.add(spot)
                if (MAPLINK_RE.containsMatchIn(body)) pins.add(spot) else spots.add(spot)
            }
        }

        // {{LocLine|location=[[Slayer Tower]]|…|x:3437,y:9964|x:…}}: monsters, one spot per area
        for ((_, body) in templates(wikitext, LOCLINE_OPENER)) {
            val coords = COORDS_RE.findAll(body).mapNotNull { m ->
                val cx = m.groupValues[1].toIntOrNull(); val cy = m.groupValues[2].toIntOrNull()
                if (cx != null && cy != null) cx to cy else null
            }.toList()
            if (coords.isEmpty()) continue
            val params = topLevelParts(body)
            fun param(k: String) = params.firstOrNull { it.trim().startsWith(k, ignoreCase = true) && it.substringBefore('=').trim().equals(k, true) }
                ?.substringAfter('=')?.trim()
            val location = param("location")?.let { clean(it) }
            val plane = param("plane")?.toIntOrNull() ?: 0
            // the spawn nearest the middle, so the spot is a real place the monster stands
            val cx = coords.sumOf { it.first } / coords.size
            val cy = coords.sumOf { it.second } / coords.size
            val (x, y) = coords.minByOrNull { max(abs(it.first - cx), abs(it.second - cy)) }!!
            spots.add(Spot(location?.takeIf { it.isNotEmpty() } ?: title, x, y, plane, levelText(param("levels")?.let { clean(it) }), location ?: ""))
        }

        if (spots.isEmpty()) spots.addAll(pins)
        // copies of a place you can only be in during a quest or a cutscene ("Tyras Camp during cutscene",
        // "Underground Pass (During Song of the Elves)"): nowhere to teleport to, so left out when there are others
        if (spots.any { !onlyDuring(it.label) }) spots.removeAll { onlyDuring(it.label) }

        // One kind of thing found in many places: the page's text has a map for each (the Fairy ring page has one
        // per code, the Furnace page one per town) and gives none of them a version or an area of its own. Three or
        // more of those, far enough apart to be different places, and there's nothing to pick between: the search
        // is for the closest of them all. Each keeps the name the wiki puts beside its map, if any. The information
        // box's own map is left out then: it shows them all at once (the Wilderness Obelisk page's is the middle of
        // the Wilderness, not an obelisk).
        if (mergeSameName(spots.filter { it in loose }).size >= MANY) {
            val places = spots.filter { it !in overview }
                .map { sp -> placeOf[sp]?.let { Spot(it, sp.x, sp.y, sp.plane, sp.levels, sp.area) } ?: sp }
            // (only the same name a few steps apart is one place here: with no list to keep short, merging wider
            // would lose real places)
            val all = mergeSameName(sameBuilding(oncePerTile(places)), FLOORS_APART)
            if (all.size >= MANY) return Page(all, closestOfMany = true, kind = kind)
        }

        val named = nameApart(mergeSameName(sameBuilding(oncePerTile(spots))))
        // the only place left needs no telling apart: "Banker (Varrock)", not "Banker (Varrock) (Male)"
        val only = named.singleOrNull()
        if (only != null && only.label != title && (only.label.startsWith("$title (") || only.label.startsWith("$title, ")))
            return Page(listOf(Spot(title, only.x, only.y, only.plane, only.levels, only.area)), kind = kind)
        return Page(named, kind = kind)
    }

    // the same place twice (e.g. an NPC's map and its spawn list): keep one, with the levels if either has them
    private fun oncePerTile(spots: List<Spot>): List<Spot> {
        val kept = LinkedHashMap<String, Spot>()
        for (sp in spots) {
            val k = "${sp.x / 8},${sp.y / 8},${sp.plane}"
            val old = kept[k]
            if (old == null) kept[k] = sp
            else if ((old.levels.isEmpty() && sp.levels.isNotEmpty()) || (old.area.isEmpty() && sp.area.isNotEmpty()))
                kept[k] = Spot(old.label, old.x, old.y, old.plane, old.levels.ifEmpty { sp.levels }, old.area.ifEmpty { sp.area })
        }
        return kept.values.toList()
    }

    // Floors of one building are one place to go: the Guard page lists Varrock Castle's ground, 1st and 2nd floors,
    // the Dark wizard page three floors of their tower, the Man page "Varrock" and "Varrock (1st floor)". The
    // teleports for them are the same, with a staircase at the end. Spots on different floors are joined when they're
    // within 16 tiles of each other, or share a name (but for the floor) and are close enough to be one place. The
    // lowest one is kept (where you walk in), named without its floor.
    private const val FLOORS_APART = 16
    private val FLOOR_WORDS_RE = Regex("""\s*(?:[,\-–]\s*|\()\s*(?:ground|first|second|third|top|\d+(?:st|nd|rd|th))[ -]floor(?: buildings)?\)?\s*$""",
        RegexOption.IGNORE_CASE)
    private fun floorless(label: String) = label.replace(FLOOR_WORDS_RE, "").ifEmpty { label }

    internal fun sameBuilding(spots: List<Spot>): List<Spot> {
        val joined = ArrayList<Spot>()
        for (sp in spots) {
            val i = joined.indexOfFirst { o ->
                val apart = cheb(o.x, o.y, sp.x, sp.y)
                o.plane != sp.plane && layerOf(o.x, o.y) == layerOf(sp.x, sp.y) &&
                    (apart <= FLOORS_APART || (apart <= SAME_PLACE && floorless(o.label).equals(floorless(sp.label), ignoreCase = true)))
            }
            if (i < 0) { joined.add(sp); continue }
            val old = joined[i]
            val low = if (sp.plane < old.plane) sp else old
            joined[i] = Spot(floorless(low.label), low.x, low.y, low.plane, bothLevels(old.levels, sp.levels), low.area.ifEmpty { old.area.ifEmpty { sp.area } })
        }
        return joined
    }

    private fun bothLevels(a: String, b: String) = if (a.isEmpty() || b.isEmpty()) a.ifEmpty { b } else levelText("$a $b")

    // What the wiki calls the place a map in a page's text shows: the map's own title or caption ("Fairy ring (AIQ)",
    // "The location of Spria.", "South-east of the Ferox Enclave"), or else the first thing written in its row of
    // the table it sits in (the Furnace page's rows start with the town: "Edgeville"). "" if neither says.
    private val PLACE_KEYS = listOf("title", "caption", "text", "desc", "name")
    private val LOCATION_OF_RE = Regex("""^(?:the )?location of (?:the )?""", RegexOption.IGNORE_CASE)
    private val CELL_RE = Regex("""\n[|!]""")
    private val NUMBERED_RE = Regex("""^\d+\. \p{L}.*""")   // "1. House on the Hill"

    private fun placeName(text: String, start: Int, body: String, title: String): String {
        val parts = topLevelParts(body, links = true)
        for (k in PLACE_KEYS) {
            val v = parts.firstOrNull { '=' in it && it.substringBefore('=').trim().equals(k, ignoreCase = true) }?.substringAfter('=') ?: continue
            val name = placeText(v)
            if (name.isNotEmpty() && !name.equals(title, ignoreCase = true) && !name.equals("name", ignoreCase = true)) return name
        }
        val row = text.lastIndexOf("\n|-", start)
        if (row < 0 || start - row > 1500) return ""
        val before = text.substring(row + 3, start)
        if ("\n|}" in before || "\n{|" in before) return ""   // that row was in an earlier table
        // (the first piece is the row's own settings; a place is named in the first or second box, if at all)
        for (cell in before.split(CELL_RE).drop(1).take(2)) {
            val name = placeText(cell.substringBefore("||").substringBefore("<br"))
            if (name.isNotEmpty() && (name.first().isLetter() || NUMBERED_RE.matches(name)) && name.none { it == '=' || it == '|' || it == '"' })
                return name
        }
        return ""
    }

    private fun placeText(raw: String): String {
        val s = clean(raw).replace(LOCATION_OF_RE, "").trim().trimEnd('.').trim()
        return if (s.length in 2..60 && !s.startsWith("Overview", ignoreCase = true)) s else ""
    }

    private fun onlyDuring(label: String) = DURING_RE.containsMatchIn(label)
    private val DURING_RE = Regex("""\bduring\b|\bcutscene\b""", RegexOption.IGNORE_CASE)

    // Spots with the same name close together are one place to the player: a town page has a pin for every item
    // that spawns there (Lumbridge had a dozen "Lumbridge" and "Lumbridge (underground)" choices), and a monster's
    // spawn list can split one area into several groups. The first is kept (a page's own map comes first), with the
    // levels of them all.
    private const val SAME_PLACE = 64   // tiles: closer than this, two spots with one name are the same place

    internal fun mergeSameName(spots: List<Spot>, within: Int = SAME_PLACE): List<Spot> {
        val merged = ArrayList<Spot>()
        for (sp in spots) {
            val i = merged.indexOfFirst {
                it.label.equals(sp.label, ignoreCase = true) && layerOf(it.x, it.y) == layerOf(sp.x, sp.y) &&
                    cheb(it.x, it.y, sp.x, sp.y) <= within
            }
            if (i < 0) { merged.add(sp); continue }
            val old = merged[i]
            merged[i] = Spot(old.label, old.x, old.y, old.plane, bothLevels(old.levels, sp.levels), old.area.ifEmpty { sp.area })
        }
        return merged
    }

    // Spots that still share a name are told apart: one underground gets "(underground)" (the Slayer Tower's
    // basement), and ones far apart on the same level get the direction they lie in from the middle of them
    // ("Varrock, north")
    internal fun nameApart(all: List<Spot>): List<Spot> {
        val underground = all.groupBy { it.label.lowercase() }.filterValues { g -> g.map { layerOf(it.x, it.y) }.distinct().size > 1 }
            .values.flatten().filter { layerOf(it.x, it.y) == Layer.UNDERGROUND && !it.label.contains("underground", ignoreCase = true) }.toSet()
        // ("Furnace (Keldagrim), underground": not two brackets in a row)
        val spots = all.map { sp ->
            if (sp !in underground) sp
            else Spot(if (sp.label.endsWith(")")) "${sp.label}, underground" else "${sp.label} (underground)", sp.x, sp.y, sp.plane, sp.levels, sp.area)
        }
        val groups = spots.groupBy { it.label.lowercase() }.filterValues { it.size > 1 }
        if (groups.isEmpty()) return spots
        val names = HashMap<Spot, String>()
        for (group in groups.values) {
            val cx = group.sumOf { it.x }.toDouble() / group.size
            val cy = group.sumOf { it.y }.toDouble() / group.size
            val words = group.map { compass(it.x - cx, it.y - cy) }
            group.forEachIndexed { i, sp ->
                // (two in the same direction from the middle: numbered as well)
                val word = if (words.count { it == words[i] } > 1) "${words[i]} ${words.take(i + 1).count { it == words[i] }}" else words[i]
                names[sp] = "${sp.label}, $word"
            }
        }
        return spots.map { sp -> names[sp]?.let { Spot(it, sp.x, sp.y, sp.plane, sp.levels, sp.area) } ?: sp }
    }

    // The direction of (dx, dy) in eight words (y grows to the north in the game)
    private fun compass(dx: Double, dy: Double): String {
        val words = listOf("east", "north-east", "north", "north-west", "west", "south-west", "south", "south-east")
        val angle = Math.toDegrees(kotlin.math.atan2(dy, dx))
        return words[(((angle + 360 + 22.5) % 360) / 45).toInt() % 8]
    }

    // "227" → "Level 227"; "90, 100" or "90-100" → "Levels 90–100"; anything that isn't a level → ""
    private fun levelText(raw: String?): String {
        val nums = NUMBER_RE.findAll(raw ?: return "").mapNotNull { it.value.toIntOrNull() }.filter { it in 1..2000 }.toList()
        if (nums.isEmpty()) return ""
        val lo = nums.min(); val hi = nums.max()
        return if (lo == hi) "Level $lo" else "Levels $lo–$hi"
    }

    // The start of a {{Name|…}} template, for templates() (made once rather than on every call)
    private fun opener(name: String) = Regex("""\{\{\s*""" + Regex.escape(name) + """\s*(\||\n|\}\})""", RegexOption.IGNORE_CASE)
    private val MAP_OPENER = opener("Map")
    private val LOCLINE_OPENER = opener("LocLine")

    // Every template the opener finds in the text (with any templates nested inside it), as (where it starts, what's
    // inside)
    private fun templates(text: String, opener: Regex): List<Pair<Int, String>> {
        val found = ArrayList<Pair<Int, String>>()
        var from = 0
        while (true) {
            val m = opener.find(text, from) ?: break
            val end = templateEnd(text, m.range.first)
            if (end < 0) break
            val inner = text.substring(m.range.first + 2, end - 2)
            found.add(m.range.first to inner.substringAfter('|', ""))
            from = end
        }
        return found
    }

    // Where the template starting at `start` ("{{") ends: just past its matching "}}", counting any templates inside
    // it. -1 if it never closes.
    private fun templateEnd(text: String, start: Int): Int {
        var depth = 0
        var i = start
        while (i < text.length - 1) {
            if (text[i] == '{' && text[i + 1] == '{') { depth++; i += 2; continue }
            if (text[i] == '}' && text[i + 1] == '}') { depth--; i += 2; if (depth == 0) return i; continue }
            i++
        }
        return -1
    }

    // Splits "a|b={{x|y}}|c" at the top-level bars only. links: also keep "[[Grand Tree|The Grand Tree]]" whole
    private fun topLevelParts(body: String, links: Boolean = false): List<String> {
        val parts = ArrayList<String>()
        var depth = 0
        val cur = StringBuilder()
        var i = 0
        while (i < body.length) {
            if (i < body.length - 1 && body[i] == '{' && body[i + 1] == '{') { depth++; cur.append("{{"); i += 2; continue }
            if (i < body.length - 1 && body[i] == '}' && body[i + 1] == '}') { depth--; cur.append("}}"); i += 2; continue }
            if (links && i < body.length - 1 && body[i] == '[' && body[i + 1] == '[') { depth++; cur.append("[["); i += 2; continue }
            if (links && i < body.length - 1 && body[i] == ']' && body[i + 1] == ']') { depth--; cur.append("]]"); i += 2; continue }
            if (body[i] == '|' && depth == 0) { parts.add(cur.toString()); cur.setLength(0) } else cur.append(body[i])
            i++
        }
        parts.add(cur.toString())
        return parts
    }

    // "[[Slayer Tower]]" → "Slayer Tower", "[[Kalphite Lair|the lair]]" → "the lair"
    private fun clean(s: String) = withoutNotes(s).replace(LINK_RE, "$1").replace(FLOOR_RE) { floorName(it.groupValues[1].toInt()) }
        .replace("[[", "").replace("]]", "").replace(TEMPLATE_RE, "").replace(TAG_RE, "").replace("()", "").replace(QUOTES_RE, "")
        .replace(SPACES_RE, " ").trim().trimEnd(',', ';', ':', '-').trim()
        // (the wiki's own way of telling two pages apart, not part of the place's name: "Tree Gnome Village (location)")
        .removeSuffix(" (location)")
    private val QUOTES_RE = Regex("""'{2,}""")   // the wiki's marks for bold and slanted writing

    // Footnotes the wiki writes after a place's name ("Mynydd<ref>Requires completion of Song of the Elves</ref>",
    // "{{Refn|Requires a Slayer task.}}"): left out, or they became part of the name
    private val REF_RE = Regex("""<ref[^>]*/>|<ref[^>]*>.*?</ref>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val NOTE_RE = Regex("""\{\{\s*(refn|efn)\b""", RegexOption.IGNORE_CASE)
    private fun withoutNotes(text: String): String {
        var s = text.replace(REF_RE, "")
        while (true) {
            val start = NOTE_RE.find(s)?.range?.first ?: return s
            // to the matching "}}", past any templates inside it (or to the end, if it never closes)
            val end = templateEnd(s, start).let { if (it < 0) s.length else it }
            s = s.removeRange(start, end)
        }
    }

    // {{FloorNumber|uk=1}}: the wiki's floor numbers, British style (0 is the ground floor). Without this, "Cabin
    // Fever Boats, {{FloorNumber|uk=1}}" became a second "Cabin Fever Boats".
    private val FLOOR_RE = Regex("""\{\{\s*FloorNumber\s*\|\s*(?:uk\s*=\s*)?(\d+)[^}]*\}\}""", RegexOption.IGNORE_CASE)
    private fun floorName(n: Int) = when (n) {
        0 -> "ground floor"; 1 -> "1st floor"; 2 -> "2nd floor"; 3 -> "3rd floor"; else -> "${n}th floor"
    }

    // "~40 tiles, 12 s run"
    fun describe(tiles: Int): String = when {
        tiles <= 6 -> "right there"
        else -> "~$tiles tiles · ${maxOf(1, (tiles * 0.3).roundToInt())} s run"
    }

    // ---------------- What you can use ----------------

    // Quests and skill levels the teleport needs, from its requirement text ("25 Magic; Priest in Peril")
    fun unmet(t: Teleport, levels: (String) -> Int?, questDone: (String) -> Boolean?,
              maxed: (String) -> Boolean? = { null }): List<String> =
        unmet(t.requirements, levels, questDone, maxed)

    // The same for any list of requirements ("70 Agility; Regicide"), such as a shortcut's.
    // levels: your level in a skill, or "Combat" for your combat level ("40 Combat", the Pest Control teleport).
    // maxed: for "Max Total" (the max cape), "Max Quest" (the quest point cape) and "Max Music" (the music cape), gets
    // "Total", "Quest" or "Music" and says whether you have all of it. Each of the three gives null when it isn't known,
    // and that counts as met (nothing is faded on a guess).
    fun unmet(requirements: String, levels: (String) -> Int?, questDone: (String) -> Boolean?,
              maxed: (String) -> Boolean? = { null }): List<String> {
        if (requirements.isBlank()) return emptyList()
        val missing = ArrayList<String>()
        for (part in requirements.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
            val skill = SKILL_REQ.find(part)
            val max = if (skill == null) MAX_REQ.find(part) else null
            if (skill != null) {
                val need = skill.groupValues[1].toIntOrNull() ?: continue
                val have = levels(skill.groupValues[2])
                if (have != null && have < need) missing.add(part)
            } else if (max != null) {
                if (maxed(max.groupValues[1]) == false) missing.add(part)
            } else if (questDone(part) == false) missing.add(part)
        }
        return missing
    }
}
