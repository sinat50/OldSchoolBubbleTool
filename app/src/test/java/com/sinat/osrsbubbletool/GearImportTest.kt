package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.stream.IntStream
import javax.imageio.ImageIO
import kotlin.random.Random

// The DPS Calculator's Import my gear, from the gear summaries alone (no item pictures), on screenshots of the owner's
// equipment tab: Documents\Androiddev\loadout_shots (Gear Loadouts' screenshots) and
// Documents\Androiddev\gear_lookalike_shots (look-alike gear at the game's lowest, 50% and highest brightness, described
// in its notes.md), again with the scene behind the panel blacked out, and on made-up screens with random gear on
// (FakeGearScreen, from the icons kept in tools/items/icon_cache). Skipped without them. The gear expected is what the owner wore (their notes and Gear Loadouts' tests).
class GearImportTest {

    private val assets = File("src/main/assets")
    private val items by lazy { ItemData(File(assets, "items/items.tsv").readText(), File(assets, "items/noted.tsv").readText()) }
    private val summaries by lazy { GearSummaryReader.GearSummaries(File(assets, "dps/gear_summaries.bin").readBytes()) }
    private val alike by lazy {
        items.lookAlikes(File(assets, "items/canvas.tsv").readLines().filter { !it.startsWith("#") && it.isNotBlank() }
            .associate { it.split('\t').let { p -> p[0].toInt() to p[1].toInt() } })
    }

    private class Shot(file: File) : LightBoxReader.PixelSource {
        private val image = ImageIO.read(file)
        override val width: Int = image.width
        override val height: Int = image.height
        private val data = IntArray(width * height).also { image.getRGB(0, 0, width, height, it, 0, width) }
        override fun rgb(x: Int, y: Int) = data[y * width + x] and 0xFFFFFF
    }

    // Each slot's item name as imported ("" for an empty slot). An item read as a charged or numbered copy of the one
    // expected (Amulet of glory(1) for Amulet of glory) is right: the calculator gives them the same stats.
    private fun picks(p: LightBoxReader.PixelSource): Map<String, GearImport.Pick> {
        val worn = GearSummaryReader.readEquipmentBySummaries(p, PanelFinder.findPanel(p)!!, summaries, CalculatorItems.SLOT_ORDER)!!
        return GearImport.choose(worn.slots, items, alike) { id, _, _, _ -> id }
    }

    private fun check(file: File, expected: Map<String, String>, p: LightBoxReader.PixelSource = Shot(file)): List<String> {
        val picks = picks(p)
        // (none of these is a close call or hard to read, so nothing should be said about any of them)
        assertEquals(file.name, if (expected.isEmpty()) "Nothing is equipped, so the calculator's gear was cleared." else
            "Loaded your gear into the calculator.", GearImport.message(picks))
        val got = picks.mapValues { (_, pick) -> pick.id?.let { items[it]?.name } ?: "" }
        return CalculatorItems.SLOT_ORDER.mapNotNull { slot ->
            val want = expected[slot] ?: ""
            val name = got[slot] ?: ""
            val ok = if (want.isEmpty()) name.isEmpty() else name == want || (name.startsWith(want) && !name.contains("(broken)"))
            if (ok) null else "${file.name} $slot: expected '${want}', imported '$name'"
        }
    }

    private val rangeSet = mapOf("cape" to "Ava's assembler", "neck" to "Amulet of glory", "weapon" to "Blazing blowpipe",
        "legs" to "Black d'hide chaps", "hands" to "Black d'hide vambraces")
    private val meleeSet = mapOf("head" to "Neitiznot faceguard", "cape" to "Fire cape", "neck" to "Bonecrusher necklace",
        "ammo" to "Rada's blessing 4", "weapon" to "Osmumten's fang", "body" to "Sunfire fanatic cuirass",
        "shield" to "Avernic defender", "legs" to "Sunfire fanatic chausses", "hands" to "Ferocious gloves",
        "feet" to "Devout boots", "ring" to "Celestial ring")

    private val expected = mapOf(
        // (ruby dragon bolts, plain or enchanted, are imported enchanted)
        "gear_lookalike_shots/dhide_ruby_dragon_e_b50.png" to rangeSet + mapOf("body" to "Black d'hide body", "ammo" to "Ruby dragon bolts (e)"),
        "gear_lookalike_shots/chainbody_ruby_dragon_plain_b50.png" to rangeSet + mapOf("body" to "Black chainbody", "ammo" to "Ruby dragon bolts (e)"),
        "gear_lookalike_shots/chainbody_ruby_dragon_plain_blow.png" to rangeSet + mapOf("body" to "Black chainbody", "ammo" to "Ruby dragon bolts (e)"),
        "gear_lookalike_shots/chainbody_ruby_dragon_plain_bmax.png" to rangeSet + mapOf("body" to "Black chainbody", "ammo" to "Ruby dragon bolts (e)"),
        "loadout_shots/12_equipment_melee.png" to meleeSet,
        "loadout_shots/22_equipment_brightness_high.png" to meleeSet,
        "loadout_shots/19_equipment_brightness_low.png" to emptyMap(),   // nothing worn
        "loadout_shots/2_equipment.png" to mapOf("head" to "Crystal helm", "cape" to "Ava's assembler", "neck" to "Necklace of rupture",
            "ammo" to "Rada's blessing 4", "weapon" to "Bow of Faerdhinen", "body" to "Crystal body", "legs" to "Crystal legs",
            "hands" to "Barrows gloves", "feet" to "Pegasian boots", "ring" to "Ring of suffering"),
        // a player's own screenshot, in the Inferno's dark (December 2026: read as a graceful cape and jungle camo legs)
        "gear_lookalike_shots/player_dark_infernal_obsidian.jpg" to mapOf("cape" to "Infernal cape", "legs" to "Obsidian platelegs")
    )

    @Test
    fun importsTheOwnersGear() {
        val root = File(System.getenv("GEAR_SHOTS") ?: "C:/Users/Tanis/Documents/Androiddev")
        assumeTrue(root.isDirectory)
        for (name in expected.keys) assertTrue("$name is missing", File(root, name).isFile)
        val wrong = expected.entries.flatMap { (name, gear) -> check(File(root, name), gear) }
        assertEquals("", wrong.joinToString("\n"))
    }

    // The same screenshots with everything but the side panel and its tabs as dark as the Inferno, and quite black
    @Test
    fun importsTheSameGearInTheDark() {
        val root = File(System.getenv("GEAR_SHOTS") ?: "C:/Users/Tanis/Documents/Androiddev")
        assumeTrue(root.isDirectory)
        val found = expected.filterKeys { it.endsWith(".png") }
        for (name in found.keys) assertTrue("$name is missing", File(root, name).isFile)
        val wrong = found.flatMap { (name, gear) ->
            val shot = Shot(File(root, name))
            val panel = PanelFinder.findPanel(shot)!!
            listOf(0x181411, 0x000000).flatMap { dark ->
                check(File(root, name), gear, object : LightBoxReader.PixelSource {
                    override val width = shot.width
                    override val height = shot.height
                    override fun rgb(x: Int, y: Int) =
                        if (x >= panel.left - 1 && x < panel.right + panel.width * 0.42f && y >= panel.top - 1 && y <= panel.bottom) shot.rgb(x, y) else dark
                })
            }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    // Random gear from every icon there is, on made-up screens: full outfits and only one or two items, at the game's
    // brightest, middle and darkest settings. (Measured when this was written: about 99.5 in 100 right; the old way of
    // keeping the summaries got about 96. Ammo is left out, as its amount hides part of it.)
    @Test
    fun readsRandomGear() {
        val icons = File("../tools/items/icon_cache")
        assumeTrue(icons.isDirectory)
        val slots = CalculatorItems.SLOT_ORDER.filter { it != "ammo" }
        val bySlot = slots.associateWith { slot -> (0 until summaries.count).filter { CalculatorItems.SLOT_ORDER[summaries.slots[it]] == slot } }
        fun icon(id: Int): IntArray? = File(icons, "$id.png").takeIf { it.isFile }?.let { ImageIO.read(it) }
            ?.takeIf { it.width == 36 && it.height == 32 }?.let { it.getRGB(0, 0, 36, 32, null, 0, 36) }
        fun kind(id: Int) = items[alike[id] ?: id]!!.name.replace(Regex("\\([^)]*\\)"), "").trim()
        val wornCount = AtomicInteger()
        val results = IntStream.range(0, 180).parallel().mapToObj { n ->
            val random = Random(n)
            val worn = when (n % 3) { 0 -> slots; 1 -> slots.shuffled(random).take(2); else -> slots.shuffled(random).take(1) }
                .associateWith { summaries.ids[bySlot.getValue(it).random(random)] }.filterValues { icon(it) != null }
            wornCount.addAndGet(worn.size)
            val brightness = listOf(0.75f, 1.2f, 1.65f)[n / 3 % 3]
            val fake = FakeGearScreen(if (n % 2 == 0) 0x181411 else 0x5D6C28, listOf(2.1f, 1.5f, 2.8f)[n / 9 % 3])
            for ((slot, id) in worn) fake.wear(slot, icon(id)!!, brightness)
            val got = picks(fake.screen())
            slots.map { slot ->
                val want = worn[slot]?.let(::kind); val read = got.getValue(slot).read?.let { kind(it.id) }
                if (want == read) null else "$n $slot at $brightness: $want read as $read" + (got.getValue(slot).or?.let { " (or ${it.name})" } ?: "")
            }
        }.toList().flatten()
        val wrong = results.filterNotNull()
        println("Random gear: ${wrong.size} wrong, ${wornCount.get()} items worn\n" + wrong.joinToString("\n"))
        assertTrue("${wrong.size} wrong of ${wornCount.get()} items", wrong.size <= wornCount.get() / 100)
    }

    // Every ammo there is, with an amount of 1 or 2 digits on it, so only a corner is hidden (the plain and enchanted bolts
    // count as one: they're loaded enchanted). The ogre brutal arrows are left out: their metals are only a few pixels.
    // With 4 or 5 digits the tips are hidden, which is what the "Check your ammo slot" message is for; how those do is
    // measured on the practice app's drawing (tools/puzzle-sim/gear_batch.py ammo).
    // (5 of 888 wrong when this was written; 9 when half-hidden squares counted as much as the others.)
    @Test
    fun readsAmmoBehindAShortAmount() {
        val icons = File("../tools/items/icon_cache")
        assumeTrue(icons.isDirectory)
        fun kind(name: String) = name.replace(Regex("\\([^)]*\\)"), "").trim()
        val ammo = (0 until summaries.count).filter { CalculatorItems.SLOT_ORDER[summaries.slots[it]] == "ammo" }.map { summaries.ids[it] }
            .filter { File(icons, "$it.png").isFile && !items[it]!!.name.contains("brutal") }
        val wrong = IntStream.range(0, ammo.size * 6).parallel().mapToObj { n ->
            val id = ammo[n / 6]; val brightness = listOf(0.75f, 1.2f, 1.65f)[n % 3]; val amount = Random(n).nextInt(1, 100)
            val fake = FakeGearScreen(0x181411, 2.1066f)
            // (with a black d'hide body, chaps and Ava's assembler on: the brightness setting is judged by all of it)
            for ((slot, item) in listOf("ammo" to id, "body" to 2503, "legs" to 2497, "cape" to 22109))
                fake.wear(slot, ImageIO.read(File(icons, "$item.png")).getRGB(0, 0, 36, 32, null, 0, 36), brightness)
            fake.amount("ammo", amount)
            val want = kind(items[alike[id] ?: id]!!.name); val read = picks(fake.screen()).getValue("ammo").read?.let { kind(it.name) }
            if (read == want) null else "$want x$amount at $brightness read as $read"
        }.toList().filterNotNull()
        println("Ammo: ${wrong.size} wrong of ${ammo.size * 6}: " + wrong.joinToString("; "))
        assertTrue("${wrong.size} wrong of ${ammo.size * 6}", wrong.size <= ammo.size * 6 / 150)
    }

    // Made-up readings (no screenshots needed): a head read best as the Pink snelm (34801), with the Blood'n'tar
    // snelm (3329) as a worse second guess, and a weapon read best as the Eye of Ayak (uncharged) (31115), with the
    // charged Eye of Ayak (31113) fitting nearly as well. calculatorHas: the IDs the calculator knows.
    private fun choose(calculatorHas: Set<Int>) = GearImport.choose(
        mapOf("head" to listOf(34801 to 1.0f, 3329 to 4.0f), "weapon" to listOf(31115 to 1.0f, 31113 to 1.5f)),
        items, emptyMap()) { id, _, _, _ -> id.takeIf { it in calculatorHas } }

    @Test
    fun loadsTheItemReadWhenTheCalculatorHasIt() {
        val got = choose(setOf(34801, 3329, 31113, 31115))
        assertEquals(34801, got["head"]?.id)
        assertEquals(31113, got["weapon"]?.id)   // (the charged one, as people take it on a trip)
    }

    @Test
    fun leavesTheSlotEmptyRatherThanLoadADifferentItem() {
        // the calculator doesn't have the Pink snelm: the slot is left empty, never the other snelm (DpsTool then
        // says the calculator doesn't have it)
        val got = choose(setOf(3329, 31113, 31115))
        assertEquals(null, got["head"]?.id)
        assertEquals("Loaded your gear into the calculator. It doesn't have Pink snelm, so your head slot is left empty.", GearImport.message(got))
        assertTrue(GearImport.worthChecking(got))
    }

    @Test
    fun fallsBackFromTheChargedCopyToTheOneRead() {
        // the calculator doesn't have the charged copy put first: the uncharged one read is still the same item
        assertEquals(31115, choose(setOf(34801, 31115))["weapon"]?.id)
    }

    private fun chooseAll(vararg slots: Pair<String, List<Pair<Int, Float>>>) = GearImport.choose(mapOf(*slots), items, alike) { id, _, _, _ -> id }

    @Test
    fun saysWhenTwoItemsFitAboutAsWell() {
        // Infernal cape (21295) and Team-43 cape (4399), nearly level
        val close = chooseAll("cape" to listOf(21295 to 5.0f, 4399 to 5.2f))
        assertEquals(21295, close["cape"]?.id)
        assertEquals("Loaded your gear into the calculator. Check your cape slot: it looks like Infernal cape, but could be Team-43 cape.",
            GearImport.message(close))
        // well ahead: nothing to say
        val sure = chooseAll("cape" to listOf(21295 to 4.0f, 4399 to 6.8f))
        assertEquals("Loaded your gear into the calculator.", GearImport.message(sure))
        assertFalse(GearImport.worthChecking(sure))
        // versions of one item aren't different items (Black d'hide body, and its trimmed one)
        assertEquals(null, chooseAll("body" to listOf(2503 to 2.0f, 12385 to 2.1f))["body"]?.or)
    }

    // The letters in brackets can be a different weapon to the calculator: Thammaron's sceptre (22555) and its (a)
    // version (27788) look almost the same, but have different stats on the wiki
    @Test
    fun saysWhenItCouldBeAnotherVersionWithOtherStats() {
        val got = chooseAll("weapon" to listOf(22555 to 2.0f, 27788 to 2.1f))
        assertEquals("Loaded your gear into the calculator. Check your weapon slot: it looks like Thammaron's sceptre, but could be " +
            "Thammaron's sceptre (a).", GearImport.message(got))
    }

    @Test
    fun leavesASlotEmptyWhenNothingLooksLikeIt() {
        // (what the player's cape and legs scored with the panel found in the wrong place: nothing like a real match)
        val got = chooseAll("cape" to listOf(25072 to 19.5f), "legs" to listOf(10059 to 20.4f), "head" to listOf(24271 to 2.0f))
        assertEquals(null, got["cape"]?.id)
        assertTrue(got.getValue("cape").unclear)
        assertEquals("Loaded your gear into the calculator. Couldn't read your cape and legs clearly, so those slots are left empty.",
            GearImport.message(got))
    }

    @Test
    fun picksTheImbuedOneOfLookAlikes() {
        fun head(id: Int) = items[chooseAll("head" to listOf(id to 1.0f))["head"]!!.id!!]!!.name
        val black = items.all.first { it.name == "Black slayer helmet" }.id
        val hydra = items.all.first { it.name == "Hydra slayer helmet" }.id
        val mask = items.all.first { it.name == "Black mask (10)" }.id
        assertEquals("Black slayer helmet (i)", head(black))
        assertEquals("Hydra slayer helmet (i)", head(hydra))
        assertEquals("Black mask (10) (i)", head(mask))
        // the ordinary slayer helmet looks different imbued, so it's loaded as it's read
        val plain = items.all.first { it.name == "Slayer helmet" }.id
        assertEquals("Slayer helmet", head(plain))
    }

    // The Crystal bow and shield look just like the old ones that counted down their charges, which aren't in the game any
    // more. (The IDs are the wiki DPS calculator's "Active" ones.)
    @Test
    fun loadsTodaysCrystalBowAndShield() {
        val got = chooseAll("weapon" to listOf(4212 to 1.0f), "shield" to listOf(4224 to 1.0f))
        assertEquals(23983, got["weapon"]?.id)
        assertEquals(23991, got["shield"]?.id)
        assertEquals("the halberd", 23987, chooseAll("weapon" to listOf(13080 to 1.0f))["weapon"]?.id)
    }

    // Climbing boots look just like the Rock-climbing boots of a quest, and the Dwarven helmet like Rupert's: those can't
    // be worn, so they can't be what's in the slot
    @Test
    fun loadsTheOneYouCanWear() {
        val got = chooseAll("feet" to listOf(2203 to 1.0f), "head" to listOf(11199 to 1.0f))
        assertEquals("Climbing boots", items[got["feet"]!!.id!!]?.name)
        assertEquals("Dwarven helmet", items[got["head"]!!.id!!]?.name)
    }

    // The common kinds only come first in a tie: Topaz read a little ahead of Ruby is Topaz (as far ahead as the owner's
    // real Ruby dragon bolts were of Topaz, the other way round)
    @Test
    fun aRarerBoltReadClearlyIsLoaded() {
        val got = chooseAll("ammo" to listOf(21961 to 2.0f, 21967 to 2.33f))
        assertEquals("Topaz dragon bolts (e)", items[got["ammo"]!!.id!!]?.name)
        assertEquals("Loaded your gear into the calculator.", GearImport.message(got))
    }

    @Test
    fun saysWhenACommonBoltWasPickedOverARarerOne() {
        val tied = chooseAll("ammo" to listOf(21961 to 2.0f, 21967 to 2.05f))
        assertEquals("Loaded your gear into the calculator. Check your ammo slot: it looks like Ruby dragon bolts (e), but could be " +
            "Topaz dragon bolts (e).", GearImport.message(tied))
    }

    @Test
    fun boltsAreEnchantedAndTheCommonKindsComeFirst() {
        // Topaz dragon bolts (21961) a hair ahead of Ruby (21967) and Onyx (21973)
        val got = chooseAll("ammo" to listOf(21961 to 2.0f, 21967 to 2.05f, 21973 to 2.6f))
        assertEquals("Ruby dragon bolts (e)", items[got["ammo"]!!.id!!]?.name)
        // two of the common kinds nearly level: worth a look
        assertEquals("Onyx dragon bolts (e)", chooseAll("ammo" to listOf(21967 to 2.0f, 21973 to 2.1f))["ammo"]?.or?.name)
    }
}
