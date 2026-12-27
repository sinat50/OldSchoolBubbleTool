package com.sinat.osrsbubbletool

// The DPS Calculator's Import my gear: from what the equipment tab was read as (GearSummaryReader.readEquipmentBySummaries)
// to the calculator's item for each slot. No Android parts, so it's tested on the PC (GearImportTest).
object GearImport {

    // Bolts that fit this much (or less) worse than the best guess count as just as likely: the kinds of gem bolts differ
    // only in their tips, which a long amount covers. (It was wider while the summaries were blurrier, and then Topaz,
    // Opal and Pearl bolts that were read right were loaded as Ruby or Diamond.)
    private const val AMMO_MARGIN = 0.1f

    // How well a reading has to fit to be believed, and how far ahead of a different item it has to be to be sure.
    // (On the owner's screenshots the right item fits within 4.6 and is usually 2 or more ahead. On every item drawn
    // over a slot, December 2026: nearly all wrong readings were less than 0.3 ahead, and about 1 in 50 right ones.)
    private const val TOO_FAR = 8f
    private const val CLOSE = 0.3f
    // For ammo, closer still: its kinds look so alike that 0.3 would also question more than 1 in 4 right readings (on every
    // ammo item drawn with an amount, this questions 1 in 7, and 133 of the 136 wrong ones)
    private const val AMMO_CLOSE = 0.12f

    // The gem bolts people use in fights, preferred over the others when several fit about as well
    private val COMMON_BOLTS = listOf("ruby", "diamond", "dragonstone", "onyx")

    // What to do with one slot. id: the calculator's item to load, or null to leave the slot empty. read: the item it was
    // read as (null for an empty slot). unclear: something is worn, but no item looks enough like it. or: a different
    // item that fits just about as well as the one read.
    class Pick(val id: Int?, val read: ItemData.Item? = null, val unclear: Boolean = false, val or: ItemData.Item? = null)

    // slots: each slot's guesses as read (an icon's item ID and its fit, best first; none when the slot is empty).
    // alike: items that share an icon (ItemData.lookAlikes). calculatorId: the calculator's item ID for an item read
    // (its ID, slot, name and wiki picture), or null if the calculator doesn't have it.
    fun choose(slots: Map<String, List<Pair<Int, Float>>>, data: ItemData, alike: Map<Int, Int>,
               calculatorId: (id: Int, slot: String, name: String, picture: String?) -> Int?): Map<String, Pick> {
        val out = LinkedHashMap<String, Pick>()
        for (slot in CalculatorItems.SLOT_ORDER) {
            val fits = slots[slot].orEmpty()
            if (fits.isEmpty()) { out[slot] = Pick(null); continue }
            if (fits.first().second > TOO_FAR) { out[slot] = Pick(null, unclear = true); continue }
            // each guess as the item to pick for its icon (charged before uncharged), with its best fit
            val fitOf = HashMap<Int, Float>()
            for ((id, fit) in fits) { val shown = alike[id] ?: id; fitOf[shown] = minOf(fitOf[shown] ?: fit, fit) }
            var all = data.fromIcons(fits.map { it.first }, fits.map { it.second }, alike).map { it to (fitOf[it] ?: Float.MAX_VALUE) }
            if (slot == "ammo") all = ammo(all, data)
            // Only the item read and the ones that count as the same reading may be loaded: never a worse guess that
            // looks different, just because the calculator has it (it leaves the slot empty and says so instead,
            // docs/gear-items.md). The same reading: the best icon's own item and a charged version put before it
            // (chargedFirst); for bolts, every kind that fits about as well (their tips are hidden by the amount).
            val best = all.minOfOrNull { it.second } ?: Float.MAX_VALUE
            val same = if (slot == "ammo") all.filter { it.second <= best + AMMO_MARGIN } else {
                val read = fits.first().first.let { alike[it] ?: it }
                val k = all.indexOfFirst { it.first == read }
                all.take(if (k >= 0) k + 1 else 1)
            }
            var picked: ItemData.Item? = null
            val id = same.firstNotNullOfOrNull { (id, _) ->
                data[id]?.let { item -> calculatorId(id, slot, item.name, item.pictures.firstOrNull())?.also { picked = item } }
            }
            val read = picked ?: data[same.first().first]
            val or = all.firstOrNull { (other, fit) ->
                fit < best + (if (slot == "ammo") AMMO_CLOSE else CLOSE) && data[other]?.let { kind(it) != read?.let(::kind) } == true
            }?.let { data[it.first] }
            out[slot] = Pick(id, read, or = or)
        }
        return out
    }

    // An item's name without what's in brackets, so versions that fight alike (trimmed, poisoned, locked) count as the same
    // item. The versions that don't keep their brackets.
    private fun kind(item: ItemData.Item) =
        item.name.lowercase().replace(Regex("\\(([^)]*)\\)")) { if (it.groupValues[1] in OTHER_STATS) it.value else "" }.trim()

    // Versions with other attack stats or bonuses than the plain item (every version compared in the wiki DPS calculator's
    // list, December 2026). Uncharged, empty, inactive and broken ones aren't here: the charged or whole one is loaded on
    // purpose (ItemData.chargedFirst).
    private val OTHER_STATS = setOf("i", "ri", "a", "au", "bh", "f", "d", "pr", "pe", "et", "max", "basic", "attuned", "perfected")

    // What to tell the player after an import (the calculator's gear is already chosen)
    fun message(picks: Map<String, Pick>): String {
        if (picks.values.all { it.read == null && !it.unclear }) return "Nothing is equipped, so the calculator's gear was cleared."
        val text = StringBuilder("Loaded your gear into the calculator.")
        val missing = picks.filter { it.value.read != null && it.value.id == null }
        if (missing.isNotEmpty()) text.append(" It doesn't have ${listed(missing.values.mapNotNull { it.read?.name }, "or")}, so your " +
            "${slots(missing.keys)} left empty.")
        val unclear = picks.filter { it.value.unclear }.keys
        if (unclear.isNotEmpty()) text.append(" Couldn't read your ${listed(unclear.map(::label))} clearly, so " +
            (if (unclear.size == 1) "that slot is" else "those slots are") + " left empty.")
        for ((slot, pick) in picks) if (pick.or != null)
            text.append(if (pick.id != null) " Check your ${label(slot)} slot: it looks like ${pick.read?.name}, but could be ${pick.or.name}."
                else " Your ${label(slot)} slot could also be ${pick.or.name}.")
        return text.toString()
    }

    // Whether an import has something for the player to check, so its message should stay up longer
    fun worthChecking(picks: Map<String, Pick>) = picks.values.any { it.unclear || it.or != null || (it.read != null && it.id == null) }

    private fun label(slot: String) = (CalculatorItems.SLOT_LABELS[slot] ?: slot).lowercase()
    private fun slots(keys: Collection<String>) = listed(keys.map(::label)) + if (keys.size == 1) " slot is" else " slots are"
    private fun listed(words: List<String>, last: String = "and") =
        if (words.size < 2) words.joinToString() else words.dropLast(1).joinToString(", ") + " $last " + words.last()

    private fun isCommonBolt(item: ItemData.Item) =
        item.name.lowercase().let { n -> n.endsWith("bolts (e)") && COMMON_BOLTS.any { n.startsWith(it) } }

    // Bolts as their enchanted version (nobody fights with plain gem bolts), and the common kinds first when several
    // fit about as well
    private fun ammo(guesses: List<Pair<Int, Float>>, data: ItemData): List<Pair<Int, Float>> {
        val enchanted = guesses.map { (id, fit) -> (enchantedOf(id, data) ?: id) to fit }
            .groupBy { it.first }.map { (id, list) -> id to list.minOf { it.second } }.sortedBy { it.second }
        if (enchanted.isEmpty()) return enchanted
        val best = enchanted[0].second
        val common = enchanted.firstOrNull { (id, fit) ->
            fit <= best + AMMO_MARGIN && data[id]?.let(::isCommonBolt) == true
        } ?: return enchanted
        return listOf(common) + enchanted.filter { it != common }
    }

    // A plain gem bolt's enchanted version ("Ruby dragon bolts" to "Ruby dragon bolts (e)"), or null if it has none
    private fun enchantedOf(id: Int, data: ItemData): Int? {
        val name = data[id]?.name ?: return null
        if (!name.endsWith(" bolts")) return null
        return data.all.firstOrNull { it.name == "$name (e)" && it.slot == "ammo" }?.id
    }
}
