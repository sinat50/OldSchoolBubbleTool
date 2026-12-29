package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// The Teleport Finder's "one kind of thing found in many places" pages (fairy rings, furnaces), and the tidying of
// its place choices, suggestions and result rows. The page pieces are cut from the real OSRS Wiki pages (December
// 2026), and the expected answers are what those pages and the game say.
class TeleportManyPlacesTest {

    private fun labels(title: String, page: String) = TeleportData.page(title, page).spots.map { it.label }

    // ---------------- Many places: one search ----------------

    // The Fairy ring page: no map of its own, then a table with a map for every code. Nothing to pick between.
    @Test
    fun aMapPerFairyRingIsOneSearch() {
        val page = """
            {{Infobox Scenery
            |name = Fairy ring
            |location = [[Gielinor]], [[Realms]]
            |map = no
            }}
            {| class="wikitable"
            !Code
            !Map
            !Location
            |- id="AIQ"
            |{{Fairycode|AIQ}}
            |{{Map|mapID=-1|title=Fairy ring (AIQ)|2996,3114|mtype=pin|height=200|width=200}}
            |[[Asgarnia]]: [[Mudskipper Point]]
            |- id="AIR"
            |{{Fairycode|AIR}}
            |{{Map|mapID=-1|title=Fairy ring (AIR)|2700,3247|mtype=pin|height=200|width=200}}
            |[[Unnamed island (south-east of Ardougne)|Islands]]: South-east of [[Ardougne]]
            |- id="AIS"
            |{{Fairycode|AIS}}
            |{{Map|mapID=-1|title=Fairy ring (AIS)|1430,3323|mtype=pin|height=200|width=200}}
            |[[Varlamore]]: [[Auburn Valley]]
            |}
        """.trimIndent()
        val found = TeleportData.page("Fairy ring", page)
        assertTrue(found.closestOfMany)
        assertEquals(listOf("Fairy ring (AIQ)", "Fairy ring (AIR)", "Fairy ring (AIS)"), found.spots.map { it.label })
        assertEquals(listOf(2996, 2700, 1430), found.spots.map { it.x })
    }

    // The Furnace page: small pins, each in a table row that starts with the town it's in
    @Test
    fun aFurnaceIsNamedByItsRowsTown() {
        val page = """
            {{Infobox Scenery
            |name = Furnace
            |map = No
            }}
            {| class="wikitable"
            !Location
            !Distance to bank
            !Map
            |-
            |[[Wyrmscraig]]
            |10 (3 seconds)
            |{{Members|yes}}
            |{{Map|type=maplink|mtype=pin|x=2590|y=2250|zoom=3}}
            |-
            |[[Shilo Village (location)|Shilo Village]]
            |10 (3 seconds)
            |{{Members|yes}}
            |{{Map|type=maplink|mtype=pin|x=2857|y=2967|zoom=3}}
            |-
            |[[Prifddinas]]
            |11 (3 seconds)
            |{{Members|yes}}
            |{{Map|type=maplink|mtype=pin|x=3287|y=6052|mapID=-1|zoom=3}}
            |}
        """.trimIndent()
        val found = TeleportData.page("Furnace", page)
        assertTrue(found.closestOfMany)
        assertEquals(listOf("Wyrmscraig", "Shilo Village", "Prifddinas"), found.spots.map { it.label })
    }

    // The Slayer Master page: a map beside each master's section, named in its caption
    @Test
    fun aSlayerMasterIsNamedByTheMapsCaption() {
        val page = """
            ===Turael/Aya===
            {{Map|name=Slayer Master|x=2932|y=3537|plane=0|r=3|width=250|height=250|align=right|caption=The location of Turael/Aya.|mtype=square}}
            ===Spria===
            {{Map|name=Slayer Master|x=3092|y=3268|plane=0|r=3|width=250|height=250|align=right|caption=The location of Spria.|mtype=square}}
            ===Krystilia===
            {{Map|name=Slayer Master|x=3110|y=3516|plane=0|r=3|width=250|height=250|align=right|caption=The location of Krystilia.|mtype=square}}
        """.trimIndent()
        val found = TeleportData.page("Slayer Master", page)
        assertTrue(found.closestOfMany)
        assertEquals(listOf("Turael/Aya", "Spria", "Krystilia"), found.spots.map { it.label })
    }

    // The Wilderness Obelisk page: its information box has one map of the whole Wilderness (not an obelisk), then a
    // map of each obelisk with where it is. Only the obelisks are places to go.
    @Test
    fun theMapOfThemAllIsNotOneOfThem() {
        val page = """
            {{Infobox Scenery
            |name = Wilderness Obelisk
            |location = [[Wilderness]]
            |map = {{Map|group=1|3156,3748|zoom=-1|plane=0|mapID=0}}
            }}
            |{{Map|name=Wilderness Obelisk|x=3156|y=3620|r=4|caption=South-east of the [[Ferox Enclave]]|mtype=square|group=1}}
            |{{Map|name=Wilderness Obelisk|x=3227|y=3667|r=4|caption=East of the [[Graveyard of Shadows]]|mtype=square|group=1}}
            |{{Map|name=Wilderness Obelisk|x=3035|y=3732|r=4|caption=South of the [[Wilderness God Wars Dungeon]] entrance|mtype=square|group=1}}
            |{{Map|name=Wilderness Obelisk|x=3106|y=3794|r=4|caption=South of the [[Lava Maze]]|mtype=square|group=1}}
        """.trimIndent()
        val found = TeleportData.page("Wilderness Obelisk", page)
        assertTrue(found.closestOfMany)
        assertEquals(listOf("South-east of the Ferox Enclave", "East of the Graveyard of Shadows",
            "South of the Wilderness God Wars Dungeon entrance", "South of the Lava Maze"), found.spots.map { it.label })
        assertEquals(listOf(3620, 3667, 3732, 3794), found.spots.map { it.y })
    }

    // Two maps of one thing are still a choice (the Wintertodt page: the boss, and the way there)
    @Test
    fun twoMapsAreStillAChoice() {
        val page = """
            {{Infobox Scenery
            |name = Wintertodt
            |map = {{Map|name=Wintertodt|zoom=1|x=1630|y=3981}}
            }}
            ==Transportation==
            {{Map|align=right|width=250|height=400|zoom=1|x=1640|y=3911}}
        """.trimIndent()
        val found = TeleportData.page("Wintertodt", page)
        assertFalse(found.closestOfMany)
        assertEquals(listOf("Wintertodt, north", "Wintertodt, south"), found.spots.map { it.label })
    }

    // A monster's areas each have a name, so its page stays a list to pick from (the Guard page)
    @Test
    fun aMonstersAreasStayAList() {
        val page = """
            {{LocLine|name = Guard|location = [[Ardougne]]|levels = 20|plane = 0|x:2659,y:3309}}
            {{LocLine|name = Guard|location = [[Falador]]|levels = 19, 21, 22|plane = 0|x:2968,y:3379}}
            {{LocLine|name = Guard|location = [[Edgeville]]|levels = 21|plane = 0|x:3109,y:3513}}
        """.trimIndent()
        val found = TeleportData.page("Guard", page)
        assertFalse(found.closestOfMany)
        assertEquals(listOf("Ardougne", "Falador", "Edgeville"), found.spots.map { it.label })
    }

    // The Anvil page writes its tiles as "x:3246,y:3404": a row of anvils in one building is one place
    @Test
    fun tilesWrittenWithColonsAreRead() {
        val page = """
            |-
            |[[Varrock anvil building]]
            |{{Map|name=Anvil|mapID=0|plane=0|x:3246,y:3404|x:3248,y:3404|mtype=pin|type=maplink}}
        """.trimIndent()
        val spots = TeleportData.spotsFrom("Anvil", page)
        assertEquals(1, spots.size)
        assertEquals(3246, spots[0].x)
        assertEquals(3404, spots[0].y)
    }

    // The Catacombs of Kourend's map has a pin for each of its six ways in, all over Great Kourend: which one is meant
    // can't be told, so none is guessed
    @Test
    fun aMapOfPinsFarApartIsNotOnePlace() {
        val page = """
            {{Map|mtype=pin|width=250|height=250|align=left|caption=Catacombs of Kourend entrances
            |x:1696,y:3865,title:[[Greater demon]]s
            |x:1563,y:3791,title:[[Brutal black dragon]]s
            |x:1639,y:3674,title:Main Entrance - Statue
            }}
        """.trimIndent()
        assertEquals(emptyList<String>(), labels("Catacombs of Kourend", page))
    }

    // ---------------- Networks the app knows every stop of ----------------

    private val ringDkr = TeleportData.Teleport("Fairy ring DKR", "Fairy ring", 3129, 3496, 0, "", "From any fairy ring")
    private val ringBlr = TeleportData.Teleport("Fairy ring BLR", "Fairy ring", 2740, 3351, 0, "", "From any fairy ring")
    private val canoe = TeleportData.Teleport("Canoe: Edgeville", "Canoe", 3128, 3503, 0, "12 Woodcutting", "From a canoe station")
    private val glory = TeleportData.Teleport("Amulet of glory: Edgeville", "Item", 3087, 3496, 0, "", "")
    private val varrock = TeleportData.Teleport("Varrock Teleport", "Spell", 3213, 3424, 0, "25 Magic", "")

    // The Fairy ring page's places are the fairy rings in the app's own list, whatever the wiki's maps show
    @Test
    fun aNetworksPlacesAreItsOwnStops() {
        val page = TeleportData.stations(listOf(ringDkr, canoe, glory, ringBlr, varrock), "Fairy ring")!!
        assertTrue(page.closestOfMany)
        assertEquals(listOf("Fairy ring DKR", "Fairy ring BLR"), page.spots.map { it.label })
        assertEquals("Canoe", TeleportData.network("canoe"))
        assertEquals("Hot air balloon", TeleportData.network("Balloon transport system"))
        assertNull(TeleportData.stations(listOf(ringDkr, glory), "Furnace"))
    }

    // To reach a fairy ring, only teleports you can use from anywhere count: not the rings themselves, and not a
    // canoe, which you'd have to be at a canoe station to use. To reach a furnace, everything counts as usual.
    @Test
    fun onlyTeleportsFromAnywhereLeadToANetwork() {
        assertFalse(TeleportData.countsFor("Fairy ring", ringDkr))
        assertFalse(TeleportData.countsFor("Fairy ring", canoe))
        assertTrue(TeleportData.countsFor("Fairy ring", glory))
        assertTrue(TeleportData.countsFor("Fairy ring", varrock))
        assertTrue(TeleportData.countsFor("Furnace", ringDkr))
        assertTrue(TeleportData.countsFor("Furnace", canoe))
    }

    // ---------------- Reading pages ----------------

    // The Bank Deposit Box page keeps a blank row, commented out (here with a real place in it, far from the
    // others: Castle Wars)
    @Test
    fun aCommentedOutMapIsNotAPlace() {
        val page = """
            |-
            |[[Shantay Pass]]
            |{{Members|no}}
            |
            |{{Map|name=name|x=3309|y=3124|plane=0|mapID=0|mtype=pin|type=maplink}}
            <!-- 10529 -->
            |-
            <!--  !! NOTE MISSING MAPS !!
            |[[Castle Wars]]
            |{{members|no}}
            |
            |{{Map|name=name|x=2443|y=3083|plane=0|mapID=0|mtype=pin|type=maplink}}-->
            |-
            |[[Draynor Village]]
            |{{Members|no}}
            |
            |{{Map|name=Bank Deposit Box|x=3094|y=3240|plane=0|mapID=0|mtype=pin|type=maplink}}
        """.trimIndent()
        assertEquals(listOf(3309, 3094), TeleportData.spotsFrom("Bank Deposit Box", page).map { it.x })
    }

    // ...and some rows have a map not filled in yet, at "x=0000"
    @Test
    fun aBlankMapIsNotAPlace() {
        val page = """
            |[[Shantay Pass]]
            |{{Map|name=name|x=3309|y=3124|plane=0|mapID=0|mtype=pin|type=maplink}}
            |-
            |[[Clan Wars]]
            |{{Map|name=name|x=0000|y=0000|plane=0|mapID=0|mtype=pin|type=maplink}}
        """.trimIndent()
        assertEquals(listOf(3309), TeleportData.spotsFrom("Bank Deposit Box", page).map { it.x })
    }

    // A quest's page has a map for every stop. It stands for where the quest starts (Fairytale II: Martin the Master
    // Gardener in Draynor; Tears of Guthix: Juna, two floors down in the Lumbridge Swamp Caves)
    @Test
    fun aQuestIsWhereItStarts() {
        val fairytale = """
            {{Infobox Quest
            |name = Fairytale II - Cure a Queen
            |start = Talk to [[Martin the Master Gardener]] by the pig pen in [[Draynor Village]].
            |startmap = 3077,3258
            }}
            {{Map|name=Fairytale II - Cure a Queen|x:3078,y:3258|plane=0|mapID=0|mtype=square|r=4|caption=Martin's location}}
            {{Map|mapID=-1|group=1|x:2388,y:4470|mtype=square|r=4|height=250|width=250|align=right|caption=Fairy Nuff's grotto location.}}
        """.trimIndent()
        val start = TeleportData.spotsFrom("Fairytale II - Cure a Queen", fairytale)
        assertEquals(listOf("Fairytale II - Cure a Queen"), start.map { it.label })
        assertEquals(listOf(3077, 3258, 0), listOf(start[0].x, start[0].y, start[0].plane))

        val tears = "{{Infobox Quest\n|name = Tears of Guthix\n|startmap = 3252,9516,plane:2\n}}"
        val juna = TeleportData.spotsFrom("Tears of Guthix", tears).single()
        assertEquals(listOf(3252, 9516, 2), listOf(juna.x, juna.y, juna.plane))
    }

    // A pin written "{{Map|type=maplink|…" is still a pin: the Mysterious Old Man's own map is his place, not the three
    // pins of where his random event used to take you
    @Test
    fun aPinWrittenFirstIsStillAPin() {
        val page = """
            {{Infobox NPC
            |name = Mysterious Old Man
            |map = {{Map|name=Mysterious Old Man|x=3049|y=3356|plane=1|r=3|mtype=square}}
            }}
            |{{Map|type=maplink|mtype=pin|group=1|text=White Wolf Mountain|desc=White Wolf Mountain|x=2856|y=3492|plane=0|mapID=-1}}
            |-
            |{{Map|type=maplink|mtype=pin|group=1|text=Lumbridge Castle basement|desc=Lumbridge Castle basement|x=3218|y=9618|plane=0|mapID=-1}}
            |-
            |{{Map|type=maplink|mtype=pin|group=1|text=Wizard's Tower, top floor|desc=Wizard's Tower, top floor|x=3104|y=3163|plane=2|mapID=-1}}
        """.trimIndent()
        assertEquals(listOf("Mysterious Old Man"), labels("Mysterious Old Man", page))
    }

    // ---------------- Floors of one building ----------------

    // The Guard page: Varrock Castle's three floors are one place to go, and so are Varrock and its walls above;
    // Falador's walls, a hundred tiles from its other guards, stay their own
    @Test
    fun floorsOfOneBuildingAreOnePlace() {
        val page = """
            {{LocLine|location = [[Falador]]|levels = 19, 21, 22|plane = 0|x:2968,y:3379}}
            {{LocLine|location = [[Falador]] Walls|levels = 22|plane = 1|x:3064,y:3384}}
            {{LocLine|location = [[Varrock]]|levels = 21|plane = 0|x:3180,y:3401}}
            {{LocLine|location = [[Varrock]] Walls|levels = 21|plane = 1|x:3175,y:3403|x:3175,y:3414}}
            {{LocLine|location = [[Varrock Castle]], {{FloorNumber|uk=0}}|levels = 21|plane = 0|x:3213,y:3465}}
            {{LocLine|location = [[Varrock Castle]], {{FloorNumber|uk=1}}|levels = 21|plane = 1|x:3201,y:3495|x:3204,y:3491|x:3205,y:3494|x:3205,y:3498}}
            {{LocLine|location = [[Varrock Castle]], {{FloorNumber|uk=2}}|levels = 21|plane = 2|x:3210,y:3474}}
        """.trimIndent()
        val spots = TeleportData.spotsFrom("Guard", page)
        assertEquals(listOf("Falador", "Falador Walls", "Varrock", "Varrock Castle"), spots.map { it.label })
        // the castle's spot is on the ground floor, where you walk in
        assertEquals(0, spots[3].plane)
        assertEquals("Level 21", spots[3].levels)
    }

    // The Dark wizard page's tower: three floors, three tiles apart
    @Test
    fun aTowersFloorsLoseTheirFloorNames() {
        val page = """
            {{LocLine|location = [[Dark Wizards' Tower]] (ground floor)|levels = 7, 20|plane = 0|x:2906,y:3334}}
            {{LocLine|location = [[Dark Wizards' Tower]] (1st floor)|levels = 11, 23|plane = 1|x:2906,y:3333}}
            {{LocLine|location = [[Dark Wizards' Tower]] (2nd floor)|levels = 22|plane = 2|x:2909,y:3334}}
        """.trimIndent()
        val spots = TeleportData.spotsFrom("Dark wizard", page)
        assertEquals(listOf("Dark Wizards' Tower"), spots.map { it.label })
        assertEquals("Levels 7–23", spots[0].levels)
    }

    // ---------------- Names ----------------

    // Banker (Varrock): a male and a female version at the same counters. One place, and no need to say which.
    @Test
    fun theOnlyPlaceNeedsNoVersion() {
        val page = """
            {{Infobox NPC
            |version1 = Male
            |version2 = Female
            |map1 = {{Map|3147,3448|3187,3444|3187,3440|plane=0|mtype=pin|group=1}}
            |map2 = {{Map|3148,3448|3187,3442|3187,3438|plane=0|mtype=pin|group=2}}
            }}
        """.trimIndent()
        assertEquals(listOf("Banker (Varrock)"), labels("Banker (Varrock)", page))
    }

    // King Arthur's first version is called "King Arthur"; Banker (Prifddinas)'s are called "1" to "6" and stand in
    // the city's two banks, 50 tiles apart
    @Test
    fun aVersionThatSaysNothingIsLeftOut() {
        val arthur = """
            {{Infobox NPC
            |version1 = King Arthur
            |version2 = Disguised
            |map1 = {{Map|name=King Arthur|x=2764|y=3515|plane=0|r=2|mtype=square}}
            |map2 = No
            }}
        """.trimIndent()
        assertEquals(listOf("King Arthur"), labels("King Arthur", arthur))
        val bankers = """
            {{Infobox NPC
            |version1 = 1
            |version2 = 2
            |map1 = {{Map|mtype=polygon|3294,6062|3295,6063|3298,6063|mapID=29}}
            |map2 = {{Map|mtype=polygon|3255,6112|3256,6113|3259,6113|mapID=29}}
            }}
        """.trimIndent()
        assertEquals(listOf("Banker (Prifddinas)"), labels("Banker (Prifddinas)", bankers))
    }

    // A page whose name already ends in a bracket doesn't get a second one (the Castle Wars portals, under the castles)
    @Test
    fun noTwoBracketsInARow() {
        val page = """
            {{Infobox Scenery
            |version1 = Red
            |version2 = Blue
            |map1 = {{Map|x=2376|y=9486|mtype=square|r=1|mapID=-1}}
            |map2 = {{Map|x=2425|y=9529|mtype=square|r=1|mapID=-1}}
            }}
        """.trimIndent()
        assertEquals(listOf("Portal (Castle Wars), Red", "Portal (Castle Wars), Blue"), labels("Portal (Castle Wars)", page))
    }

    // "(location)" is how the wiki tells the village's page from the quest's, not part of its name (the Goblin page)
    @Test
    fun theWikisOwnPageMarkIsNotPartOfAName() {
        val page = "{{LocLine|location = [[Tree Gnome Village (location)]]|levels = 2, 5|x:2550,y:3166}}"
        assertEquals(listOf("Tree Gnome Village"), labels("Goblin", page))
    }

    // ---------------- Suggestions ----------------

    // Typing "bank" (the wiki's own list): League pages and museum displays aren't places to go
    @Test
    fun leaguePagesAreNotSuggested() {
        val titles = listOf("Banker (Varrock)", "Bank Deposit Box", "Bank Heist (Demonic Pacts League)",
            "Bank Heist (Raging Echoes League)", "Zulrah display (Old School Museum)", "Bank Camel")
        assertEquals(listOf("Banker (Varrock)", "Bank Deposit Box", "Bank Camel"), TeleportData.usefulSuggestions(titles, 14))
    }

    // Typing "altar": the page "Altar" has no map, so the altars' own pages are wanted after all
    @Test
    fun aPageWithNoMapGivesWayToItsVersions() {
        val titles = listOf("Altar", "Altar (Ferox Enclave)", "Altar (Shade Catacombs)", "Altar of Zamorak",
            "Altar (2024 Easter event)", "Altar (Edgeville Monastery)")
        assertEquals(listOf("Altar", "Altar of Zamorak"), TeleportData.usefulSuggestions(titles, 14))
        assertEquals(listOf("Altar (Ferox Enclave)", "Altar (Shade Catacombs)", "Altar (Edgeville Monastery)"),
            TeleportData.versionsOf(titles, "Altar"))
    }

    // An item's map shows where it teleports to, a music track's where it unlocks: not somewhere to go
    @Test
    fun itemsSpellsAndTunesAreNotPlaces() {
        assertTrue(TeleportData.notAPlace("{{Infobox Item\n|name = Slayer ring\n}}"))
        assertTrue(TeleportData.notAPlace("{{External|rs}}\n{{Infobox Spell\n|name = Lumbridge Teleport\n}}"))
        assertTrue(TeleportData.notAPlace("{{Infobox Music\n|name = Altar Ego\n}}"))
        assertFalse(TeleportData.notAPlace("{{Infobox NPC\n|name = Bob\n}}"))
        assertFalse(TeleportData.notAPlace("{{Infobox Scenery\n|name = Furnace\n}}"))
        assertFalse(TeleportData.notAPlace("The '''Slayer Masters''' are…"))
    }

    // Bob and his shop are one visit (Lumbridge, both pages' maps at 3228,3206); Bob Barter at the Grand Exchange is
    // another. Two people standing together (King Lathas and King Thoros share a throne room) both stay.
    @Test
    fun aShopBesideItsKeeperIsOneSuggestion() {
        val pages = mapOf(
            "Bob" to TeleportData.Page(listOf(TeleportData.Spot("Bob", 3228, 3206, 0)), kind = "NPC"),
            "Bob's Brilliant Axes." to TeleportData.Page(listOf(TeleportData.Spot("Bob's Brilliant Axes.", 3228, 3206, 0)), kind = "Shop"),
            "Bob Barter (herbs)" to TeleportData.Page(listOf(TeleportData.Spot("Bob Barter (herbs)", 3155, 3480, 0)), kind = "NPC"),
            "Bobbing fossil" to TeleportData.Page(emptyList(), kind = "Scenery"),
            "King Lathas" to TeleportData.Page(listOf(TeleportData.Spot("King Lathas", 2579, 3294, 1)), kind = "NPC"),
            "King Thoros" to TeleportData.Page(listOf(TeleportData.Spot("King Thoros", 2578, 3294, 1)), kind = "NPC"))
        assertEquals(listOf("Bob", "Bob Barter (herbs)"),
            TeleportData.differentPlaces(listOf("Bob's Brilliant Axes.", "Bob", "Bob Barter (herbs)", "Bobbing fossil"), 8) { pages[it] })
        assertEquals(listOf("King Lathas", "King Thoros"), TeleportData.differentPlaces(listOf("King Lathas", "King Thoros"), 8) { pages[it] })
    }

    // ---------------- Result rows ----------------

    private fun tp(name: String, kind: String, x: Int, y: Int) = TeleportData.Teleport(name, kind, x, y, 0, "", "")

    // The Digsite teleport scroll and its copy in the master scroll book land on the same tile: one mention
    @Test
    fun aScrollAndItsBookCopyAreOneTeleport() {
        val rows = TeleportData.closest(listOf(tp("Digsite teleport", "Item", 3325, 3412), tp("Master scroll book: Digsite teleport", "Item", 3325, 3412)),
            TeleportData.Spot("Digsite", 3360, 3420, 0))
        assertEquals(1, rows.size)
        assertEquals("Digsite teleport", rows[0].teleport.name)
        assertEquals(emptyList<String>(), rows[0].also.map { it.name })
    }

    // Three ways to the Hunter Guild's quetzal landing site: the whistle, its perfected version, and the quetzal
    // itself from another site. The whistle names the row (you can blow it anywhere); its two versions are one.
    @Test
    fun whistlesAreOneAndNameTheRow() {
        val rows = TeleportData.closest(listOf(tp("Quetzal: Hunter Guild", "Quetzal", 1585, 3053),
            tp("Quetzal whistle: Hunter Guild", "Item", 1585, 3053), tp("Perfected quetzal whistle(i): Hunter Guild", "Item", 1585, 3053)),
            TeleportData.Spot("Hunter Guild", 1556, 3046, 0))
        assertEquals(1, rows.size)
        assertEquals("Quetzal whistle: Hunter Guild", rows[0].teleport.name)
        assertEquals(listOf("Quetzal: Hunter Guild"), rows[0].also.map { it.name })
    }

    // A max cape does what the Crafting cape does: beside it, it isn't mentioned. Alone, it is the row.
    @Test
    fun aMaxCapeBesideItsSkillCapeIsLeftOut() {
        val guild = TeleportData.Spot("Crafting Guild", 2933, 3290, 0)
        val max = tp("Max cape: Crafting Guild", "Item", 2931, 3286)
        val rows = TeleportData.closest(listOf(max, tp("Crafting cape: Teleport", "Item", 2931, 3286)), guild)
        assertEquals("Crafting cape: Teleport", rows.single().teleport.name)
        assertEquals(emptyList<String>(), rows[0].also.map { it.name })
        assertEquals("Max cape: Crafting Guild", TeleportData.closest(listOf(max), guild).single().teleport.name)
    }

    // The Ferox Enclave canoe stops four tiles from where the Clan Wars teleport lands: the row is the teleport's,
    // even when the canoe is the few steps nearer (here, from the north-east)
    @Test
    fun aTeleportNamesTheRowNotTheCanoeBesideIt() {
        val rows = TeleportData.closest(listOf(tp("Canoe: Ferox Enclave", "Canoe", 3154, 3638), tp("Clan Wars Minigame Teleport", "Minigame teleport", 3150, 3635)),
            TeleportData.Spot("North-east of the Enclave", 3180, 3660, 0))
        assertEquals(1, rows.size)
        assertEquals("Clan Wars Minigame Teleport", rows[0].teleport.name)
        assertEquals(listOf("Canoe: Ferox Enclave"), rows[0].also.map { it.name })
    }
}
