package com.srineere.airbridge.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Warmer or colder, from Bluetooth signal readings. */
class FindBandTest {
    @Test fun `too few readings say so`() {
        assertEquals("Getting a reading", trend(listOf(-70, -68, -66)))
    }

    @Test fun `stronger lately is warmer`() {
        assertEquals("Getting warmer", trend(listOf(-80, -78, -70, -68)))
    }

    @Test fun `weaker lately is colder`() {
        assertEquals("Getting colder", trend(listOf(-60, -62, -70, -72)))
    }

    @Test fun `a few dBm of jitter is steady`() {
        assertEquals("Holding steady", trend(listOf(-70, -72, -71, -70)))
    }

    @Test fun `words follow the Device tab's breakpoints`() {
        assertEquals("Close", nearness(-55))
        assertEquals("Near", nearness(-75))
        assertEquals("Far", nearness(-90))
    }

    @Test fun `closeness is clamped`() {
        assertEquals(0f, closeness(-120), 0f)
        assertEquals(1f, closeness(-30), 0f)
        assertEquals(0.5f, closeness(-70), 0.001f)
    }
}
