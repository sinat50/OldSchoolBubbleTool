package com.sinat.osrsbubbletool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Learning what the light box's buttons do (LightBoxLearner). The app only sees the bulbs change, so a press of the
// wrong button looks like a press of the right one. Bulbs are one bit each; the effects are made up. Worked out by hand.
class LightBoxLearnerTest {

    private val x = 0b0110   // what one button flips
    private val y = 0b1001   // what another flips

    @Test
    fun learnsTheButtonsInTurn() {
        val l = LightBoxLearner()
        assertEquals(0, l.askNext())           // A first
        assertEquals("", l.pressed(x, learning = true))
        assertEquals(x, l.effects[0])
        assertEquals(1, l.askNext())           // then B
        l.pressed(y, learning = true)
        assertEquals(y, l.effects[1])
        assertEquals(2, l.askNext())
    }

    @Test
    fun theSamePressThreeTimesIsAMixUp() {
        val l = LightBoxLearner()
        l.askNext()
        // B was pressed when A was asked for: what B does was learned as A
        l.pressed(x, learning = true)
        assertEquals(1, l.askNext())
        // now B is pressed, as asked: it looks like A again
        assertEquals("That was A. ", l.pressed(x, learning = true))
        assertTrue(l.pressed(x, learning = true).startsWith("That was A again."))
        // the third time it's taken as the mix-up: it's B's, and A is asked for again
        assertEquals("", l.pressed(x, learning = true))
        assertEquals(x, l.effects[1])
        assertNull(l.effects[0])
        assertEquals(0, l.askNext())
    }

    @Test
    fun pressingALearnedButtonAndUndoingItChangesNothing() {
        val l = LightBoxLearner()
        l.askNext()
        l.pressed(x, learning = true)
        l.askNext()
        // A pressed by mistake, and again to put the bulbs back
        l.pressed(x, learning = true)
        l.pressed(x, learning = true)
        // then B, as asked: learned, and the count of mistakes starts again
        l.pressed(y, learning = true)
        assertEquals(x, l.effects[0])
        assertEquals(y, l.effects[1])
        l.askNext()
        assertEquals("That was A. ", l.pressed(x, learning = true))
    }

    @Test
    fun nothingIsLearnedOnceThereIsAPlan() {
        val l = LightBoxLearner()
        l.askNext()
        l.pressed(x, learning = false)
        assertNull(l.effects[0])
    }

    @Test
    fun resetForgetsEverything() {
        val l = LightBoxLearner()
        l.askNext()
        l.pressed(x, learning = true)
        l.askNext()
        l.pressed(y, learning = true)
        l.askNext()                            // waiting for C
        l.reset()
        assertNull(l.effects[0])
        assertNull(l.effects[1])
        l.pressed(x, learning = true)          // the new box's first press is A's again
        assertEquals(x, l.effects[0])
    }
}
