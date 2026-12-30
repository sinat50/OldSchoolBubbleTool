package com.sinat.osrsbubbletool

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

// The quest puzzles' answers: where the Song of the Elves light puzzle maps draw the pillars (the game's places, read from the
// plugin), and which guide steps each answer shows on.
class QuestPuzzlesTest {

    private fun place(floor: Int, col: Char, row: Int) = QuestPuzzles.pillarX(col) to QuestPuzzles.pillarY(floor, col, row)

    @Test
    fun pillarsOnTheEvenGrid() {
        assertEquals(2567 to 6088, place(1, 'A', 0))
        assertEquals(2595 to 6102, place(1, 'C', 1))
        assertEquals(2651 to 6102, place(2, 'G', 1))
        assertEquals(2679 to 6158, place(2, 'I', 5))
    }

    @Test
    fun theTopFloorsSouthEastRoomIsSmaller() {
        assertEquals(2651 to 6094, place(2, 'G', 0))
        assertEquals(2665 to 6094, place(2, 'H', 0))
        assertEquals(2665 to 6110, place(2, 'H', 2))
        assertEquals(2651 to 6110, place(2, 'G', 2))
    }

    // ---- Which guide steps a puzzle's answer shows on, with the app's real guides ----

    private class Step(val section: String, val text: String)
    private fun steps(quest: String): List<Step> {
        val sections = JSONObject(QuestGuides.json(quest) ?: error("$quest has no guide")).getJSONArray("sec")
        return (0 until sections.length()).map { sections.getJSONObject(it) }.flatMap { s ->
            s.getJSONArray("st").let { st -> (0 until st.length()).map { Step(s.getString("n"), st.getJSONObject(it).getString("t")) } }
        }
    }

    // The puzzle's titles shown on the guide's step that starts like this
    private fun shown(quest: String, section: String, start: String): List<String> {
        val step = steps(quest).firstOrNull { it.section == section && it.text.startsWith(start) } ?: error("$quest, $section: no step \"$start...\"")
        return QuestPuzzles.forStep(quest, step.section, step.text).map { it.title }
    }

    // A guide reworded without its puzzle would leave the player with no answer: every puzzle's words, and every section's
    // name, must be in its guide. (A quest with no guide lists its puzzles on its own page.)
    @Test
    fun everyPuzzleHasAStepToShowOn() {
        val lost = QuestPuzzles.ALL.flatMap { p ->
            assertNotNull("no quest called ${p.quest}", QuestBook.quest(p.quest))
            if (QuestGuides.json(p.quest) == null) return@flatMap emptyList()
            val steps = steps(p.quest)
            val section = listOfNotNull(p.section).filter { name -> steps.none { it.section.equals(name, ignoreCase = true) } }
            val words = p.stepText?.split("|").orEmpty().filter { part -> steps.none { it.text.contains(part, ignoreCase = true) } }
            (section + words).map { "${p.quest}, ${p.title}: \"$it\"" }
        }
        assertEquals("", lost.joinToString("\n"))
    }

    // Only these are never shown on a step, as their step already says the answer (they're still listed on the quest's page)
    @Test
    fun puzzlesWithNoStepOfTheirOwn() {
        assertEquals(setOf("Arrow chest", "North chest code", "Catalyst nerves"),
            QuestPuzzles.ALL.filter { it.section == null && it.stepText == null && QuestGuides.json(it.quest) != null }.map { it.title }.toSet())
    }

    // In a long section, the answer shows on the puzzle's own steps, not on every step
    @Test
    fun theCurseOfArravsPuzzles() {
        val arrav = "The Curse of Arrav"
        assertEquals(4, shown(arrav, "Fort Invasion", "Mine the rubble to clear a path").size)
        assertEquals(emptyList<String>(), shown(arrav, "Fort Invasion", "Talk to Arrav."))
        assertEquals(listOf("Metal door"), shown(arrav, "Hearty Heist", "Open the chest for the code key."))
        assertEquals(listOf("Metal door"), shown(arrav, "Hearty Heist", "On the decoder strips, set strip 1"))
        assertEquals(emptyList<String>(), shown(arrav, "Hearty Heist", "Step through the metal doors."))
        assertEquals(listOf("Coloured floor tiles"), shown(arrav, "Tomb Raiding", "Cross the coloured floor tiles"))
        assertEquals(emptyList<String>(), shown(arrav, "Tomb Raiding", "Climb the stairs down the tomb basement."))
    }

    @Test
    fun peersDoor() {
        assertEquals(listOf("Peer's door"), shown("The Fremennik Trials", "Peer's task", "Enter the solution to Peer's door."))
        assertEquals(emptyList<String>(), shown("The Fremennik Trials", "Peer's task", "Go up the ladder."))
    }

    @Test
    fun desertTreasureTwosGolem() {
        val dt2 = "Desert Treasure II - The Fallen Empire"
        assertEquals(listOf("Golem charges"), shown(dt2, "Learning of the Ancients", "Drag the charges"))
        assertEquals(emptyList<String>(), shown(dt2, "Learning of the Ancients", "Inspect the golem to the north"))
    }

    @Test
    fun theBloodMoonRisesClocks() {
        val clocks = "Escaping Castle Drakan - Fixing the clocks"
        assertEquals(listOf("Grandfather clocks"), shown("The Blood Moon Rises", clocks, "Set the big hand to 11"))
        assertEquals(emptyList<String>(), shown("The Blood Moon Rises", clocks, "Enter the dining room"))
    }

    @Test
    fun theHeartOfDarknessChest() {
        assertEquals(listOf("Chest code"), shown("The Heart of Darkness", "First Trial", "Open the chest using the code from the book"))
        assertEquals(emptyList<String>(), shown("The Heart of Darkness", "First Trial", "Read the poem."))
    }

    @Test
    fun baxtoriansPillars() {
        assertEquals(listOf("Baxtorian's pillars"), shown("Song of the Elves", "Freeing Baxtorian", "Place each item by the wording of its hint"))
        assertEquals(emptyList<String>(), shown("Song of the Elves", "Freeing Baxtorian", "Talk to Baxtorian."))
    }

    @Test
    fun ragAndBoneManThreesShadows() {
        assertEquals(listOf("Purple shadows"), shown("Rag and Bone Man III", "The gatestones", "Second gatestone"))
        assertEquals(emptyList<String>(), shown("Rag and Bone Man III", "The gatestones", "Third gatestone"))
    }

    // The same grid, walked in both quests (twice in Regicide)
    @Test
    fun theUndergroundPassGrid() {
        assertEquals(listOf("The grid"), shown("Underground Pass", "The Underground Pass", "Climb over the rockslides to reach the large grid."))
        assertEquals(emptyList<String>(), shown("Underground Pass", "The Underground Pass", "Pass the wall traps once more, then climb down the well."))
        assertEquals(listOf("The grid"), shown("Regicide", "To the Elven Lands", "Climb over the next two rockslides. Cross the grid"))
        assertEquals(listOf("The grid"), shown("Regicide", "Regicide", "Traverse the Underground Pass again by the same route"))
        assertEquals(emptyList<String>(), shown("Regicide", "To the Elven Lands", "Enter the Underground Pass at the far west of West Ardougne."))
    }
}
