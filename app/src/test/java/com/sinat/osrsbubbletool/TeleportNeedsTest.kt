package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Test

// Which teleports the Teleport Finder fades for a synced account (TeleportNeeds and TeleportData.unmet), on made-up
// accounts. The requirement texts are the ones in teleports.tsv. Expected answers worked out by hand.
class TeleportNeedsTest {

    private fun account(levels: Map<String, Int> = emptyMap(), quests: Map<String, Int> = emptyMap(),
                        questTally: Account.Tally? = Account.Tally(0, 200)) =
        Account(quests, levels, emptyMap(), readAt = 0L, questTally = questTally, miniquestTally = Account.Tally(0, 30))

    private fun allSkillsAt(level: Int) = SyncCode.SKILLS.associateWith { level }

    @Test
    fun pestControlNeedsCombatLevel40() {
        // Attack, Strength, Defence, Hitpoints 35, Prayer 1: 0.25 × (35 + 35 + 0) = 17.5, plus 0.325 × (35 + 35) = 22.75,
        // 40.25: combat level 40
        val forty = mapOf("Attack" to 35, "Strength" to 35, "Defence" to 35, "Hitpoints" to 35, "Prayer" to 1,
            "Ranged" to 1, "Magic" to 1)
        assertEquals(emptyList<String>(), TeleportNeeds(account(forty)).of("40 Combat"))
        // Attack 34: 0.325 × 69 = 22.425, 39.925: combat level 39
        val thirtyNine = forty + ("Attack" to 34)
        assertEquals(listOf("40 Combat"), TeleportNeeds(account(thirtyNine)).of("40 Combat"))
    }

    @Test
    fun maxCapeNeedsEverySkillAt99() {
        assertEquals(emptyList<String>(), TeleportNeeds(account(allSkillsAt(99))).of("Max Total"))
        // one skill short (Sailing at 98) is enough to fade it
        assertEquals(listOf("Max Total"), TeleportNeeds(account(allSkillsAt(99) + ("Sailing" to 98))).of("Max Total"))
        // total level 1200, as in the review: faded
        assertEquals(listOf("Max Total"), TeleportNeeds(account(allSkillsAt(50))).of("Max Total"))
    }

    @Test
    fun maxCapeIsNotFadedWhenLevelsAreUnknown() {
        assertEquals(emptyList<String>(), TeleportNeeds(account(emptyMap())).of("Max Total"))
    }

    @Test
    fun questPointCapeNeedsEveryQuestDone() {
        assertEquals(emptyList<String>(), TeleportNeeds(account(questTally = Account.Tally(200, 200))).of("Max Quest"))
        assertEquals(listOf("Max Quest"), TeleportNeeds(account(questTally = Account.Tally(199, 200))).of("Max Quest"))
    }

    @Test
    fun musicCapeIsNeverFaded() {
        // the sync code has no music tracks, so it can't be told
        assertEquals(emptyList<String>(), TeleportNeeds(account(allSkillsAt(1))).of("Max Music"))
    }

    @Test
    fun skillsAndQuestsStillChecked() {
        val you = account(mapOf("Magic" to 24), mapOf("Priest in Peril" to Account.FINISHED, "Regicide" to Account.IN_PROGRESS))
        val needs = TeleportNeeds(you)
        assertEquals(listOf("25 Magic"), needs.of("25 Magic; Priest in Peril"))
        assertEquals(listOf("Regicide"), needs.of("70 Agility; Regicide"))   // no Agility level here: not known, not faded
        assertEquals(emptyList<String>(), needs.of(""))
    }

    @Test
    fun withoutMaxCheckTheCapesCountAsMet() {
        // TeleportData.unmet on its own (as the route check on the PC uses it): "Max ..." is never taken for a quest
        val none = TeleportData.unmet("Max Total", levels = { 1 }, questDone = { false })
        assertEquals(emptyList<String>(), none)
    }
}
