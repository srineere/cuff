package com.srineere.airbridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The timer's state and its figure, without a device. */
class BandTimerTest {
    @Test fun `figure rounds up so it never reads zero early`() {
        assertEquals("6:42", BandTimer.figure(401_001L))
        assertEquals("0:01", BandTimer.figure(1L))
        assertEquals("0:00", BandTimer.figure(0L))
        assertEquals("10:00", BandTimer.figure(600_000L))
        assertEquals("1:05:00", BandTimer.figure(3_900_000L))
    }

    @Test fun `idle shows the chosen length`() {
        val idle = TimerState(totalMillis = 300_000L)
        assertTrue(idle.idle)
        assertEquals(300_000L, idle.left(123L))
    }

    @Test fun `running counts from the wall clock and stops at zero`() {
        val running = TimerState(totalMillis = 600_000L, endsAt = 1_000_000L)
        assertTrue(running.running)
        assertFalse(running.idle)
        assertEquals(400_000L, running.left(600_000L))
        assertEquals(0L, running.left(2_000_000L))
    }

    @Test fun `paused keeps what was left`() {
        val paused = TimerState(totalMillis = 600_000L, leftWhenPaused = 90_000L)
        assertTrue(paused.paused)
        assertFalse(paused.running)
        assertEquals(90_000L, paused.left(9_999_999L))
    }

    @Test fun `ringing is not idle`() {
        assertFalse(TimerState(ringing = true).idle)
    }

    @Test fun `warm-up waits past the halfway pulse when they would meet`() {
        val oneMin = TimerState(totalMillis = 60_000L, endsAt = 1_060_000L, halfway = true)
        assertEquals(1_035_000L, BandTimer.warmAt(oneMin))
    }

    @Test fun `warm-up is halfway on a short timer without the pulse`() {
        val oneMin = TimerState(totalMillis = 60_000L, endsAt = 1_060_000L, halfway = false)
        assertEquals(1_030_000L, BandTimer.warmAt(oneMin))
    }

    @Test fun `warm-up is a minute ahead on a long timer`() {
        val tenMin = TimerState(totalMillis = 600_000L, endsAt = 2_000_000L, halfway = true)
        assertEquals(1_940_000L, BandTimer.warmAt(tenMin))
    }
}
