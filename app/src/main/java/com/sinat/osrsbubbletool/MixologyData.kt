package com.sinat.osrsbubbletool

// The Mastering Mixology minigame's potions, from the Mastering Mixology RuneLite plugin by Hexagon (BSD 2-Clause)
// and the OSRS Wiki. No Android parts, so it can be tested on a computer.
object MixologyData {

    // The three pastes, with the colours the plugin uses for them (also the levers' dot colours)
    enum class Paste(val letter: Char, val colour: Int) {
        MOX('M', 0x03A9F4),   // blue
        AGA('A', 0x00E676),   // green
        LYE('L', 0xE91E63)    // pink
    }

    // A potion: its name exactly as the Potion Orders box writes it, and its recipe (the three pastes' letters, in
    // the plugin's order)
    class Potion(val name: String, val recipe: String)

    // The names must match tools/mixology/build_name_shapes.py (it makes the shapes the tool reads them by)
    val POTIONS = listOf(
        Potion("Mammoth-might mix", "MMM"),
        Potion("Mystic mana amalgam", "MMA"),
        Potion("Marley's moonlight", "MML"),
        Potion("Alco-augmentator", "AAA"),
        Potion("Azure aura mix", "AAM"),
        Potion("Aqualux amalgam", "ALA"),
        Potion("Liplack liquor", "LLL"),
        Potion("Megalite liquid", "MLL"),
        Potion("Anti-leech lotion", "ALL"),
        Potion("Mixalot", "MAL")
    )

    fun potion(name: String): Potion? = POTIONS.firstOrNull { it.name == name }
}
