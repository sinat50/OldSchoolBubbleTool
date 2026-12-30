package com.sinat.osrsbubbletool

// Devices with two screens, like the AYN Thor: which one the bubble is on, and which one the game is on. Only the rules,
// with no Android parts, so they're tested on the PC (ScreenChoiceTest); Screens.kt is the Android side.
//
// Android numbers the screens. The main one is always 0; the others get whatever number comes (4 on the Thor), so what
// you pick is saved as "the second screen", never as a number.
object ScreenChoice {
    const val MAIN = 0

    // The numbers of the screens the bubble and the game are on
    data class Places(val bubble: Int, val game: Int)

    // From what's picked in Settings, and the screens there are now
    fun places(bubbleOnSecond: Boolean, gameOnSecond: Boolean, screens: List<Int>): Places {
        val second = screens.firstOrNull { it != MAIN } ?: return Places(MAIN, MAIN)
        return Places(if (bubbleOnSecond) second else MAIN, if (gameOnSecond) second else MAIN)
    }

    // A screen as Android lists it
    data class Listed(val id: Int, val name: String)

    // What the app's own screen capture is called (ScreenCapturer): Android lists that as a screen too
    const val CAPTURE_NAME = "Old School Bubble Tool capture"

    // The numbers of the real screens
    fun realScreens(listed: List<Listed>): List<Int> = listed.filter { it.name != CAPTURE_NAME }.map { it.id }

    // The name a window's size or place is saved under: each screen has its own
    fun savedName(name: String, bubbleScreen: Int) = if (bubbleScreen == MAIN) name else name + "_second"

    // Whether Android lets the app see the screen the game is on. The main one always; the second one only on Android 13
    // (33), where it was seen working. Android 14 and later capture the main one instead, without saying so.
    fun canRead(gameScreen: Int, android: Int) = gameScreen == MAIN || android == 33

    // How much longer (ms) to wait before starting the screen capture, once Android has allowed it. AYN's own Android
    // (the Thor, the Odin 2) can freeze and restart when a capture starts while windows are changing, as they are just
    // after Android's question closes (found by PlayTranslate's developers): there it waits until none has for a second.
    fun captureWait(maker: String, sinceWindowsChanged: Long): Long =
        if (maker.equals("AYN", ignoreCase = true)) (1000L - sinceWindowsChanged).coerceAtLeast(0L) else 0L

    // How wide a window starts: its size in inches, but sideways never more than half the screen (the Thor's bottom screen
    // is only 3 inches wide) nor less than 30% of it (a big tablet; a little less or more for Narrow and Wide). Phones are
    // in between, so there it's just the inches.
    fun windowWidth(inches: Float, perInch: Float, dpi: Int, screenW: Int, screenH: Int): Int {
        val wanted = inches * if (perInch in dpi * 0.5f..dpi * 2f) perInch else dpi.toFloat()   // (some screens give no real answer)
        if (screenW <= screenH) return wanted.toInt()   // (upright)
        val least = screenW * 0.3f * inches / 2f   // (2 inches is the normal width)
        return maxOf(wanted, least).toInt().coerceAtMost(screenW / 2)
    }

    // Whether the main screen is the top one of the two, as Settings calls them Top and Bottom. It is on the AYN Thor; on
    // AYANEO's Pocket DS and Retroid's add-on screen the bottom one is the main one (Retro Game Corps' guide). Android
    // doesn't say. `maker`: the device's maker and brand
    fun mainIsTop(maker: String) = listOf("AYANEO", "Retroid").none { maker.contains(it, ignoreCase = true) }
}
