package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Test

// How a wiki page's map markers become the Teleport Finder's "Where?" choices
class TeleportSpotsTest {

    // The Lumbridge page (December 2026): its own map, then a pin for each item that spawns in the town, in the
    // castle's cellar and (eggs) at the farms north of it. The town is one place, not a dozen called "Lumbridge".
    @Test
    fun aTownsItemPinsAreOnePlace() {
        val page = """
            {{Infobox Location
            |map = {{Map|name=Lumbridge|width=300|height=400|zoom=1|x=3188|y=3220}}
            }}
            |{{map|3208,3214|type=maplink|mtype=pin|group=Bowl}}
            |{{map|3205,3227|type=maplink|mtype=pin|group=Bronze arrow}}
            |{{map|3213,3216|plane=1|type=maplink|mtype=pin|group=Bronze dagger}}
            |{{map|3229,3223|3229,3215|plane=2|type=maplink|mtype=pin|group=Bronze pickaxe}}
            |{{map|mapID=-1|3216,9625|type=maplink|mtype=pin|group=Bucket}}
            |{{map|mapID=-1|3217,9622|type=maplink|mtype=pin|group=Cabbage}}
            |{{map|3211,3212|type=maplink|mtype=pin|group=Jug}}<br>{{map|mapID=-1|3211,9625|type=maplink|mtype=pin|group=Jug}}
            |{{map|mapID=-1|3208,9620|3210,9615|type=maplink|mtype=pin|group=Leather boots}}
            |{{map|3175,3305|3172,3301|3185,3297|3169,3291|3226,3301|3229,3299|type=maplink|mtype=pin|group=Egg}}
        """.trimIndent()
        val spots = TeleportData.spotsFrom("Lumbridge", page)
        assertEquals(listOf("Lumbridge"), spots.map { it.label })
        // the page's own map is the one kept
        assertEquals(3188, spots[0].x)
        assertEquals(3220, spots[0].y)
    }

    // A page with only pins still finds its places from them
    @Test
    fun pinsAloneStillCount() {
        val page = "{{map|3208,3214|type=maplink|mtype=pin|group=Bowl}} {{map|mapID=-1|3216,9625|type=maplink|mtype=pin}}"
        assertEquals(listOf("Pot", "Pot (underground)"), TeleportData.spotsFrom("Pot", page).map { it.label })
    }

    // Two spawn groups of one monster in the same town, at different levels: one place, with both levels
    @Test
    fun nearbyGroupsShareTheirLevels() {
        val merged = TeleportData.mergeSameName(listOf(
            TeleportData.Spot("Varrock", 3210, 3420, 0, "Level 2"),
            TeleportData.Spot("Varrock", 3240, 3400, 0, "Level 7")))
        assertEquals(1, merged.size)
        assertEquals("Levels 2–7", merged[0].levels)
    }

    // The same name far apart stays two places, told apart by their direction from each other
    @Test
    fun farApartPlacesGetADirection() {
        val named = TeleportData.nameApart(TeleportData.mergeSameName(listOf(
            TeleportData.Spot("Wilderness", 3100, 3900, 0),
            TeleportData.Spot("Wilderness", 3100, 3600, 0),
            TeleportData.Spot("Lumbridge", 3222, 3218, 0))))
        assertEquals(listOf("Wilderness, north", "Wilderness, south", "Lumbridge"), named.map { it.label })
    }

    // Abyssal demons: the Slayer Tower's top floor and its basement share the name. The basement is underground
    // (6400 tiles north on the game's map), not "north".
    @Test
    fun anUndergroundTwinSaysSo() {
        val named = TeleportData.nameApart(TeleportData.mergeSameName(listOf(
            TeleportData.Spot("Slayer Tower", 3415, 3535, 2, "Level 124"),
            TeleportData.Spot("Slayer Tower", 3420, 9950, 0, "Level 124"))))
        assertEquals(listOf("Slayer Tower", "Slayer Tower (underground)"), named.map { it.label })
    }
    // A floor number is a wiki template ({{FloorNumber|uk=1}}), which used to vanish from the name. The Guard page's
    // Falador Walls are up on the 1st floor, a long way from its other Falador guards.
    @Test
    fun floorNumbersAreNamed() {
        val page = """
            {{LocLine|location = [[Falador]]|levels = 19, 22|x:2968,y:3379}}
            {{LocLine|location = [[Falador]] Walls, {{FloorNumber|uk=1}}|levels = 22|plane = 1|x:3064,y:3384}}
        """.trimIndent()
        assertEquals(listOf("Falador", "Falador Walls, 1st floor"), TeleportData.spotsFrom("Guard", page).map { it.label })
    }

    // A place as it is only during a quest or a cutscene is nowhere to teleport to (the Chicken page's Tyras Camp)
    @Test
    fun questTimeCopiesAreLeftOut() {
        val page = """
            {{LocLine|location = [[Tyras Camp]]|levels = 1|x:2187,y:3146}}
            {{LocLine|location = [[Tyras Camp]] during cutscene|levels = 1|x:1920,y:5000}}
        """.trimIndent()
        assertEquals(listOf("Tyras Camp"), TeleportData.spotsFrom("Chicken", page).map { it.label })
        // but a page with nothing else keeps it
        val only = "{{LocLine|location = [[Tyras Camp]] during cutscene|levels = 1|x:1920,y:5000}}"
        assertEquals(1, TeleportData.spotsFrom("Chicken", only).size)
    }

    // Teleports landing a few steps apart are one row: Pest Control's two teleports land 4 tiles apart
    @Test
    fun teleportsAFewStepsApartShareARow() {
        val pest = TeleportData.Teleport("Pest control teleport", "Item", 2658, 2659, 0, "", "")
        val minigame = TeleportData.Teleport("Pest Control Minigame Teleport", "Minigame teleport", 2658, 2663, 0, "", "")
        val far = TeleportData.Teleport("Ardougne Teleport", "Spell", 2661, 3300, 0, "", "")
        val rows = TeleportData.closest(listOf(pest, minigame, far), TeleportData.Spot("Void Knights' Outpost", 2660, 2650, 0))
        assertEquals("Pest control teleport", rows[0].teleport.name)
        assertEquals(listOf("Pest Control Minigame Teleport"), rows[0].also.map { it.name })
    }
    // Footnotes after a place's name aren't part of it (the Black dragon and Blue dragon pages)
    @Test
    fun footnotesAreLeftOut() {
        val page = """
            {{LocLine|location = [[Mynydd]]<ref group="l">Requires completion of [[Song of the Elves]]</ref>|levels = 227|x:2129,y:3940}}
            {{LocLine|location = [[Taverley Dungeon]] (Upper Level){{Refn|Requires a [[Slayer task]].|group=l}}{{Refn|Requires a [[dusty key]] or {{SCP|Agility|70|link=yes}}.|name=Taverley|group=l}}|levels = 227|x:2905,y:9800}}
        """.trimIndent()
        assertEquals(listOf("Mynydd", "Taverley Dungeon (Upper Level)"), TeleportData.spotsFrom("Black dragon", page).map { it.label })
    }
}
