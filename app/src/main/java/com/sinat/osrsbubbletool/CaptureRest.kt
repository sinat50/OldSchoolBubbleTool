package com.sinat.osrsbubbletool

// When may the screen capture rest between looks? A tool that looks only now and then wakes the capture a moment before its look (`woken`) and
// says so when it's done (`rested`), so Android isn't copying every frame of the screen in between. Several can run at once: it must stay on
// while any of them is about to look, or while a tool that never rests (a puzzle guide) is looking many times a second.
// No Android parts, so it's tested on the PC (CaptureRestTest). Times are in milliseconds.
class CaptureRest {
    // The tools that have woken it and not looked yet, and when they did. By their class, never the tool itself: a tool that's gone would be kept
    // in the memory by this.
    private val due = HashMap<Class<*>, Long>()
    private var wokenAt = NEVER
    private var uses = 0                        // the looks since a tool last rested
    private var busyAt = NEVER                  // when a tool that never rests was last seen at work

    // A tool asked for the newest picture (`got`: there was one)
    fun used(got: Boolean, now: Long) {
        // (just woken, the first picture takes a moment, and the tool that woke it asks again: not another look)
        if (got || now - wokenAt >= WAKING_MS) uses++
    }

    // `tool` is about to look
    fun woken(tool: Class<*>, now: Long) { due[tool] = now; wokenAt = now }

    // `tool` has looked, and does without the capture until it wakes it again. May the capture pause meanwhile?
    fun rested(tool: Class<*>, now: Long): Boolean {
        due.remove(tool)
        due.values.removeAll { now - it >= WAKING_MS }      // (woken, but it never looked: that tool was stopped)
        if (uses > 1) busyAt = now
        uses = 0
        return due.isEmpty() && now - busyAt >= BUSY_MS
    }

    private companion object {
        const val WAKING_MS = 600L      // a tool looks within this of waking it, trying again and all
        const val BUSY_MS = 900L        // a tool that never rests may not have looked since another one rested a moment ago
        const val NEVER = Long.MIN_VALUE / 2
    }
}
