package com.sinat.osrsbubbletool

// Every item in the game: its ID, name, equipment slot and the name of its wiki picture (text only: the app keeps no
// item pictures), for the DPS Calculator's Import my gear and the item lists of older Gear Loadouts. Read from
// assets/items/items.tsv, made by tools/items/build_items.py from the OSRS Wiki's item tables (text under
// CC BY-NC-SA 3.0; the full notice is on the app's Legal screen). No Android parts, so it can be tested on a computer.
//
// Each line of the file: ID, name, slot (empty if it isn't worn), picture name(s). Items drawn differently
// by stack size (coins, arrows...) list several pictures, separated by "|" (only the first is used, to match the
// calculator's item by its picture name). Last, the item's wiki page if it isn't its name: copies of an item from a
// minigame or quest have their own page ("Rune pouch (Last Man Standing)").
//
// Noted items (an item drawn on a bank note) have their own IDs in the game: notedTsv (assets/items/noted.tsv, from
// RuneLite's item list) gives each notable item's noted ID, one "item ID, noted ID" pair a line.
class ItemData(tsv: String, notedTsv: String = "") {

    class Item(val id: Int, val name: String, val slot: String?, val pictures: List<String>, page: String = "") {
        // Which copy this is ("Last Man Standing"), or null for the item itself
        val variant: String? = page.takeIf { it.length > name.length && it.startsWith(name) }
            ?.substring(name.length)?.trim()?.removePrefix("(")?.removeSuffix(")")?.takeIf { it.isNotEmpty() }

        // One of the old crystal weapons and shields that counted down their charges: not in the game any more, but they
        // look just like today's
        val discontinued: Boolean = page in DISCONTINUED_PAGES
    }

    companion object {
        // Words for an item's less useful look-alike: the whole, charged one is the one people take on a trip
        // ("(broken)": the Wilderness-death copies of defenders, fire capes and void, a crack apart in the picture)
        private val UNCHARGED = listOf("(uncharged)", "(empty)", "(inactive)", "(broken)")
        private val SLOTS = Loadout.SLOTS.toSet()
        private val DISCONTINUED_PAGES = listOf("Crystal bow", "Crystal shield", "Crystal halberd")
            .flatMap { listOf("$it (historical)", "$it (i)") }.toSet()
    }

    private val byId = HashMap<Int, Item>()
    val all: List<Item>

    init {
        val list = ArrayList<Item>()
        for (line in tsv.lineSequence()) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split('\t')
            if (parts.size < 4) continue
            val id = parts[0].toIntOrNull() ?: continue
            val slot = parts[2].takeIf { it in SLOTS }
            val item = Item(id, parts[1], slot, parts[3].split('|').filter { it.isNotEmpty() }, parts.getOrElse(4) { "" })
            if (byId.putIfAbsent(id, item) == null) list.add(item)
        }
        all = list
    }

    operator fun get(id: Int): Item? = byId[id]

    private val plainId = HashMap<Int, Int>()     // noted ID to the item's own ID

    init {
        for (line in notedTsv.lineSequence()) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split('\t')
            val plain = parts.getOrNull(0)?.toIntOrNull() ?: continue
            val noted = parts.getOrNull(1)?.toIntOrNull() ?: continue
            if (plain !in byId) continue
            plainId[noted] = plain
        }
    }

    // For a noted ID, the item's own ID (null if id isn't a noted item)
    fun plainOf(id: Int): Int? = plainId[id]

    // Of items that look exactly alike, the one to pick: one that can be worn, still in the game, the item itself before
    // its minigame and quest copies, a charged (or whole) item before its uncharged (or broken) look-alike, then the
    // lowest ID
    fun preferred(ids: Collection<Int>): Int = ids.minWith(compareBy<Int>({ byId[it]?.slot == null },
        { shown(it)?.first?.discontinued == true },
        { shown(it)?.first?.variant != null },
        { id -> shown(id)?.first?.name?.let { n -> UNCHARGED.any { n.contains(it) } } == true }, { it }))

    // A reading's guesses (item IDs, best first, and how well each fits: lower is better), with an uncharged item's
    // charged version put first when it fits about as well ("Eye of Ayak" before "Eye of Ayak (uncharged)", "Avernic
    // defender" before "Avernic defender (broken)": the one people take on a trip)
    fun chargedFirst(ids: List<Int>, costs: List<Float>): List<Int> {
        val best = ids.firstOrNull() ?: return ids
        val name = shown(best)?.first?.name ?: return ids
        val word = UNCHARGED.firstOrNull { name.contains(it) } ?: return ids
        val charged = name.replace(word, "").trim()
        val k = ids.indexOfFirst { shown(it)?.first?.name == charged }
        if (k <= 0 || k >= costs.size || costs[k] - costs[0] >= 2f) return ids
        return listOf(ids[k]) + ids.filterIndexed { i, _ -> i != k }
    }

    // Items that share one icon (sharedIcon: an item's ID to the ID whose icon it uses, from canvas.tsv): for each
    // icon's ID, the item to pick when that icon is read (preferred(), or its imbued version)
    fun lookAlikes(sharedIcon: Map<Int, Int>): Map<Int, Int> = HashMap<Int, MutableList<Int>>().also { groups ->
        for ((a, b) in sharedIcon) groups.getOrPut(b) { mutableListOf(b) }.add(a)
    }.mapValues { (_, group) -> imbued(preferred(group), group) }

    // The imbued version of an item, if it's one of these look-alikes: the coloured slayer helmets, the black mask and
    // the salve amulet look just the same imbued, and that's the one people fight with (the plain one would leave its
    // bonus for ranged and magic out of the calculator)
    private fun imbued(id: Int, group: Collection<Int>): Int {
        val name = byId[id]?.name ?: return id
        return group.filter { other -> byId[other]?.let { it.variant == null && (it.name == "$name (i)" || it.name == "$name(i)") } == true }
            .minOrNull() ?: id
    }

    // The items to offer for an icon reading (each icon's ID and how well it fits, best first): each icon as its
    // preferred look-alike, the charged one first (chargedFirst), each item once
    fun fromIcons(ids: List<Int>, costs: List<Float>, alike: Map<Int, Int>): List<Int> =
        chargedFirst(ids.map { alike[it] ?: it }, costs).distinct()

    // The item to show for an ID, and whether it's noted (null if the ID is unknown)
    fun shown(id: Int): Pair<Item, Boolean>? =
        byId[id]?.let { it to false } ?: plainId[id]?.let { plain -> byId[plain]?.let { it to true } }
}
