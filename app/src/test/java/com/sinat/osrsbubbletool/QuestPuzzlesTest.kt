package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Test

// Where the Song of the Elves light puzzle maps draw the pillars. Expected places are the game's, read from the plugin.
class QuestPuzzlesTest {

    private fun place(floor: Int, col: Char, row: Int) = QuestPuzzles.pillarX(col) to QuestPuzzles.pillarY(floor, col, row)

    @Test
    fun pillarsOnTheEvenGrid() {
        assertEquals(2567 to 6088, place(1, 'A', 0))
        assertEquals(2595 to 6102, place(1, 'C', 1))
        assertEquals(2651 to 6102, place(2, 'G', 1))
        assertEquals(2679 to 6158, place(2, 'I', 5))
    }

    // The puzzle's titles shown on a guide step (the step texts are the guides' own, from QuestGuides.kt)
    private fun shown(quest: String, section: String, step: String) = QuestPuzzles.forStep(quest, section, step).map { it.title }

    @Test
    fun puzzlesShowOnlyOnTheStepsWhereTheyreDone() {
        // long sections: the answer shows on the puzzle's own steps, not on every step of the section
        val arrav = "The Curse of Arrav"
        assertEquals(4, shown(arrav, "Fort Invasion", "Mine the rubble to clear a path to the end of the cave.").size)
        assertEquals(emptyList<String>(), shown(arrav, "Fort Invasion", "Talk to Arrav."))
        assertEquals(listOf("Metal door"), shown(arrav, "Hearty Heist", "Open the chest for the code key."))
        assertEquals(listOf("Metal door"), shown(arrav, "Hearty Heist",
            "On the decoder strips, set strip 1 to the first letter, strip 2 to the second, strip 3 to the third and strip 4 to the fourth."))
        assertEquals(emptyList<String>(), shown(arrav, "Hearty Heist", "Step through the metal doors."))
        assertEquals(listOf("Coloured floor tiles"), shown(arrav, "Tomb Raiding", "Cross the coloured floor tiles by walking on either the blue and green tiles."))
        assertEquals(emptyList<String>(), shown(arrav, "Tomb Raiding", "Climb the stairs down the tomb basement."))

        assertEquals(listOf("Peer's door"), shown("The Fremennik Trials", "Peer's task", "Enter the solution to Peer's door."))
        assertEquals(emptyList<String>(), shown("The Fremennik Trials", "Peer's task", "Go up the ladder."))

        val dt2 = "Desert Treasure II - The Fallen Empire"
        assertEquals(listOf("Golem charges"), shown(dt2, "Learning of the Ancients", "Drag the charges to the right tiles."))
        assertEquals(emptyList<String>(), shown(dt2, "Learning of the Ancients", "Inspect the golem to the north."))

        val clocks = "Escaping Castle Drakan - Fixing the clocks"
        assertEquals(listOf("Grandfather clocks"), shown("The Blood Moon Rises", clocks, "Set the big hand to 11 and the small hand to 9."))
        assertEquals(emptyList<String>(), shown("The Blood Moon Rises", clocks, "Enter the dining room."))

        assertEquals(listOf("Chest code"), shown("The Heart of Darkness", "First Trial",
            "Open the chest using the code from the book: the first letter of each white word, in order."))
        assertEquals(emptyList<String>(), shown("The Heart of Darkness", "First Trial", "Read the poem."))

        assertEquals(listOf("Baxtorian's pillars"), shown("Song of the Elves", "Freeing Baxtorian",
            "Place each item by the wording of its hint: \"I am the\" goes on the south west pillar."))
        assertEquals(emptyList<String>(), shown("Song of the Elves", "Freeing Baxtorian", "Talk to Baxtorian."))
    }

    @Test
    fun theTopFloorsSouthEastRoomIsSmaller() {
        assertEquals(2651 to 6094, place(2, 'G', 0))
        assertEquals(2665 to 6094, place(2, 'H', 0))
        assertEquals(2665 to 6110, place(2, 'H', 2))
        assertEquals(2651 to 6110, place(2, 'G', 2))
    }
}
