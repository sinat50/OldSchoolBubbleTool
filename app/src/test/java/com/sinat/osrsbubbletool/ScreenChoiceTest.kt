package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Test

// Which screen the bubble and the tools use on a device with two (an AYN Thor: its top screen is Android's main one,
// number 0, 1920 x 1080; its bottom one is number 4, 1240 x 1080), on the PC.
class ScreenChoiceTest {

    private val thor = listOf(0, 4)

    // ---- which screen ----

    @Test
    fun theBubbleAndTheGameAreBothOnTheScreenYouPick() {
        assertEquals(ScreenChoice.Places(bubble = 0, game = 0), ScreenChoice.places(bubbleOnSecond = false, gameOnSecond = false, screens = thor))
        assertEquals(ScreenChoice.Places(bubble = 4, game = 4), ScreenChoice.places(bubbleOnSecond = true, gameOnSecond = true, screens = thor))
    }

    @Test
    fun theyCanBeOnDifferentScreensEitherWayRound() {
        // the Wiki on top while you play on the bottom, and the reverse
        assertEquals(ScreenChoice.Places(bubble = 0, game = 4), ScreenChoice.places(bubbleOnSecond = false, gameOnSecond = true, screens = thor))
        assertEquals(ScreenChoice.Places(bubble = 4, game = 0), ScreenChoice.places(bubbleOnSecond = true, gameOnSecond = false, screens = thor))
    }

    @Test
    fun withTheSecondScreenGoneEverythingIsOnTheMainOne() {
        // unplugged, or a phone that never had one, whatever was picked before
        for (bubble in listOf(false, true)) for (game in listOf(false, true))
            assertEquals(ScreenChoice.Places(bubble = 0, game = 0), ScreenChoice.places(bubble, game, screens = listOf(0)))
    }

    @Test
    fun whatTheAppCapturesIntoIsNotAScreen() {
        // while a tool reads the screen, Android lists the app's own capture as one more screen, sometimes before the real one
        val listed = listOf(ScreenChoice.Listed(0, "Built-in Screen"), ScreenChoice.Listed(3, "Old School Bubble Tool capture"),
            ScreenChoice.Listed(4, "Built-in Screen"))
        assertEquals(listOf(0, 4), ScreenChoice.realScreens(listed))
    }

    // ---- each screen remembers its own places ----

    @Test
    fun theSecondScreenKeepsItsOwnSizesAndPlaces() {
        // the main screen's are saved under the names they always had, so nobody's windows move with this update
        assertEquals("WIKI_land", ScreenChoice.savedName("WIKI_land", bubbleScreen = 0))
        // the second one's under another name, the same whatever number Android gives that screen this time
        assertEquals("WIKI_land_second", ScreenChoice.savedName("WIKI_land", bubbleScreen = 4))
        assertEquals("WIKI_land_second", ScreenChoice.savedName("WIKI_land", bubbleScreen = 7))
    }

    // ---- reading the game's screen ----

    @Test
    fun onlyAndroid13LetsTheAppSeeTheSecondScreen() {
        // seen working on Android 13 (number 33), which the Thor has; Android 14's own code only ever captures the main screen
        assertEquals(true, ScreenChoice.canRead(gameScreen = 4, android = 33))
        assertEquals(false, ScreenChoice.canRead(gameScreen = 4, android = 34))
        assertEquals(false, ScreenChoice.canRead(gameScreen = 4, android = 36))
        assertEquals(false, ScreenChoice.canRead(gameScreen = 4, android = 32))
        // the main screen, always
        for (android in 26..37) assertEquals(true, ScreenChoice.canRead(gameScreen = 0, android = android))
    }

    @Test
    fun onAynDevicesTheCaptureWaitsUntilNoWindowHasChangedForASecond() {
        // AYN's Android can freeze and restart if a capture starts while windows are changing
        assertEquals(1000L, ScreenChoice.captureWait(maker = "AYN", sinceWindowsChanged = 0))
        assertEquals(400L, ScreenChoice.captureWait(maker = "ayn", sinceWindowsChanged = 600))
        assertEquals(0L, ScreenChoice.captureWait(maker = "AYN", sinceWindowsChanged = 1000))
        assertEquals(0L, ScreenChoice.captureWait(maker = "AYN", sinceWindowsChanged = 60_000))
        // every other phone starts at once, as before
        assertEquals(0L, ScreenChoice.captureWait(maker = "samsung", sinceWindowsChanged = 0))
    }

    // ---- how wide windows start ----

    @Test
    fun windowsAreTwoInchesWideOnAPhone() {
        // the owner's phone sideways: 2340 pixels at 409 to the inch, with each choice in Settings (1.6, 2 and 2.5 inches)
        assertEquals(654, ScreenChoice.windowWidth(1.6f, perInch = 409f, dpi = 450, screenW = 2340, screenH = 1080))
        assertEquals(818, ScreenChoice.windowWidth(2f, perInch = 409f, dpi = 450, screenW = 2340, screenH = 1080))
        assertEquals(1022, ScreenChoice.windowWidth(2.5f, perInch = 409f, dpi = 450, screenW = 2340, screenH = 1080))
    }

    @Test
    fun aWindowNeverStartsWiderThanHalfASmallScreen() {
        // the Thor's bottom screen: 2 inches would be 738 of its 1240 pixels
        assertEquals(620, ScreenChoice.windowWidth(2f, perInch = 369f, dpi = 369, screenW = 1240, screenH = 1080))
    }

    @Test
    fun aWindowNeverStartsNarrowerThanAThirdOrSoOfABigScreen() {
        // an 11-inch tablet, 2560 pixels at 274 to the inch: 2 inches would be 548, so it starts at 30%
        assertEquals(768, ScreenChoice.windowWidth(2f, perInch = 274f, dpi = 280, screenW = 2560, screenH = 1600))
        // Narrow and Wide in Settings stay narrower and wider than that (24% and 37.5%)
        assertEquals(614, ScreenChoice.windowWidth(1.6f, perInch = 274f, dpi = 280, screenW = 2560, screenH = 1600))
        assertEquals(960, ScreenChoice.windowWidth(2.5f, perInch = 274f, dpi = 280, screenW = 2560, screenH = 1600))
    }

    @Test
    fun uprightASmallWindowKeepsItsSizeInInches() {
        // the Puzzle Box Solver's 1.5 inches on the owner's phone held upright: over half its 1080 pixels, as it always was
        assertEquals(613, ScreenChoice.windowWidth(1.5f, perInch = 409f, dpi = 450, screenW = 1080, screenH = 2340))
    }

    @Test
    fun aScreenThatSaysNonsenseAboutItsSizeIsTakenAtItsDpi() {
        // some second screens don't say how many pixels they have to the inch (0), or say something impossible
        for (nonsense in listOf(0f, 25.4f, 2000f))
            assertEquals(600, ScreenChoice.windowWidth(2f, perInch = nonsense, dpi = 300, screenW = 1600, screenH = 1200))
    }

    // ---- which one is on top ----

    @Test
    fun theMainScreenIsTheTopOneExceptOnTheDevicesMadeTheOtherWayRound() {
        // (Retro Game Corps' guide to dual-screen handhelds, 2026)
        assertEquals(true, ScreenChoice.mainIsTop(maker = "AYN"))
        assertEquals(false, ScreenChoice.mainIsTop(maker = "AYANEO"))
        assertEquals(false, ScreenChoice.mainIsTop(maker = "Retroid Pocket"))
        // the same whatever the capitals
        assertEquals(false, ScreenChoice.mainIsTop(maker = "ayaneo"))
        // anything else: a phone with a second screen
        assertEquals(true, ScreenChoice.mainIsTop(maker = "samsung"))
    }
}
