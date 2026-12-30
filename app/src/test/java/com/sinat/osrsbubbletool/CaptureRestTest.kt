package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Test

// Android's copying of the screen rests when no tool needs it, and never when one is about to look (agreed with the owner, 28 December 2026).
// Made-up looks, at times in milliseconds; what's right is worked out by hand.
class CaptureRestTest {

    private val rest = CaptureRest()
    private val idle = IdleNotifierTool::class.java
    private val raid = ToaPuzzleTool::class.java

    // A tool that looks once in a while: wakes the capture 200 ms before its look, gets its picture, and rests. True if the capture may pause then.
    private fun look(tool: Class<*>, at: Long): Boolean {
        rest.woken(tool, at - 200)
        rest.used(true, at)
        return rest.rested(tool, at)
    }

    // A puzzle guide: looks every 40 ms, and never rests
    private fun guide(from: Long, until: Long) { for (t in from until until step 40) rest.used(true, t) }

    @Test
    fun aToolAloneLetsItRest() {
        assertEquals(listOf(true, true, true), listOf(look(idle, 1000), look(idle, 2000), look(idle, 3000)))
    }

    // One tool's look falls just before another's, which has woken the capture for it already
    @Test
    fun itStaysOnForAToolAboutToLook() {
        look(idle, 1000)
        rest.woken(raid, 1900)                    // (it looks at 2100)
        assertEquals(false, look(idle, 2000))
        rest.used(true, 2100)
        assertEquals(true, rest.rested(raid, 2100))
        assertEquals(true, look(idle, 3000))
    }

    // Just woken, there's no new picture yet, so it asks three times: that's still only this tool
    @Test
    fun askingAgainIsntAnotherTool() {
        look(idle, 1000)
        rest.woken(idle, 1800)
        rest.used(false, 2000); rest.used(false, 2100); rest.used(true, 2200)
        assertEquals(true, rest.rested(idle, 2200))
    }

    // A puzzle guide looks many times a second and never rests: the capture stays on for it, and rests again once it has stopped
    @Test
    fun itStaysOnForAToolThatNeverRests() {
        look(idle, 1000)
        guide(1200, 2000)
        assertEquals(false, look(idle, 2000))
        guide(2010, 3000)
        assertEquals(false, look(idle, 3000))
        // two resting tools close together: the guide just hasn't had its next look yet
        assertEquals(false, look(raid, 3020))
        assertEquals(true, look(idle, 4100))
    }

    // ...also while nothing on the screen changes, so it gets no new pictures
    @Test
    fun itStaysOnForAToolWithNothingNewToSee() {
        look(idle, 1000)
        for (t in 1700L until 2700L step 40) rest.used(false, t)
        assertEquals(false, look(idle, 2700))
    }

    // A tool that was stopped after waking it, before its look
    @Test
    fun aStoppedToolDoesntKeepItOn() {
        rest.woken(raid, 800)
        assertEquals(true, look(idle, 2000))
    }
}
