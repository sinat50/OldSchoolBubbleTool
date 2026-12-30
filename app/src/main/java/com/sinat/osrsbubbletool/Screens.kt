package com.sinat.osrsbubbletool

import android.app.ActivityOptions
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager

// The Android side of devices with two screens (the rules, tested on the PC, are in ScreenChoice): which screens there
// are, and what's needed to put a window on one of them.
object Screens {

    // The screens there are now (their numbers), without the app's own screen capture
    fun numbers(context: Context): List<Int> = ScreenChoice.realScreens(
        displays(context).displays.map { ScreenChoice.Listed(it.displayId, it.name ?: "") })

    // Whether there's a choice to make: only with a second screen, on Android 11 or newer (older ones can't tell a
    // floating window's app how big the other screen is). Settings shows its two choices only then.
    fun canChoose(context: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && numbers(context).size > 1

    // Whether the second screen (or the main one) is the top one of the two
    fun isTop(second: Boolean) = ScreenChoice.mainIsTop("${Build.MANUFACTURER} ${Build.BRAND}") != second

    // What the main screen is called in a sentence
    fun mainName() = if (isTop(second = false)) "top screen" else "bottom screen"

    // The screens the bubble and the game should be on now
    fun places(context: Context): ScreenChoice.Places =
        if (!canChoose(context)) ScreenChoice.Places(ScreenChoice.MAIN, ScreenChoice.MAIN)
        else ScreenChoice.places(AppSettings.bubbleOnSecond(context), AppSettings.gameOnSecond(context), numbers(context))

    // What windows on that screen are made with: its size, its dots per inch, and the way to add windows to it. (Without
    // this, Android gives the bubble the size of whichever screen the app's own page was last on.) With only one screen, or
    // before Android 11, it's `base` itself, as it always was.
    fun contextOn(screen: Int, base: Context): Context {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !canChoose(base)) return base
        val display = displays(base).getDisplay(screen) ?: return base
        return base.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    }

    // Opens one of the app's own pages (Android's capture question, the Sync camera) on that screen, not on whichever
    // Android picks. `open` does the opening, with what it's given: null with only one screen, or when that screen won't
    // have it (some, like a TV being cast to, take no pages).
    fun openOn(screen: Int, context: Context, open: (Bundle?) -> Unit) {
        if (!canChoose(context)) { open(null); return }
        try {
            open(ActivityOptions.makeBasic().setLaunchDisplayId(screen).toBundle())
        } catch (e: SecurityException) {
            open(null)
        }
    }

    // (from the app, not the bubble: asked for while the bubble is still being made)
    fun displays(context: Context): DisplayManager =
        (context.applicationContext ?: context).getSystemService(DisplayManager::class.java)
}

// The screen the game is on, for the tools that draw over it: usually the bubble's own (`withBubble`), or the other one
class GameScreen(val number: Int, val context: Context, val windowManager: WindowManager, val withBubble: Boolean)
