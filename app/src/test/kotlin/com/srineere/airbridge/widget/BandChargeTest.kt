package com.srineere.airbridge.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The battery as a word, from Google Health's low-battery warning. */
class BandChargeTest {
    private val hour = 60L * 60 * 1000

    @Test fun `google health's low battery channel is the warning`() {
        assertTrue(isBandLowBattery("com.fitbit.FitbitMobile", "2300_lowBattery"))
    }

    @Test fun `other google health channels are not`() {
        assertFalse(isBandLowBattery("com.fitbit.FitbitMobile", "2301_goals"))
        assertFalse(isBandLowBattery("com.fitbit.FitbitMobile", null))
    }

    @Test fun `the same channel id from another app is not`() {
        assertFalse(isBandLowBattery("com.example.other", "2300_lowBattery"))
    }

    @Test fun `no warning reads good, full`() {
        val band = BandFacts()
        assertEquals("Good", band.chargeWord())
        assertEquals(1f, band.chargeMeter())
        assertEquals("No low-battery warning", band.chargeLine(0))
    }

    @Test fun `a standing warning reads low, with its age`() {
        val band = BandFacts(lowAt = 10 * hour)
        assertEquals("Low", band.chargeWord())
        assertTrue(band.chargeMeter() < 0.5f)
        assertEquals("Google Health warned 2 hr ago", band.chargeLine(12 * hour))
    }
}
