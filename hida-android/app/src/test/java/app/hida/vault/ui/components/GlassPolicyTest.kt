package app.hida.vault.ui.components

import android.os.Build
import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassPolicyTest {
    private val gb = 1024L * 1024 * 1024

    /** A flagship in ordinary use: Android 12 or later, 12 GB, the system blurs its own windows. */
    private fun allowed(
        sdk: Int = Build.VERSION_CODES.S,
        lowRam: Boolean = false,
        ramBytes: Long = 11 * gb,
        performanceClass: Int = 0,
        systemBlurs: Boolean = true,
        powerSave: Boolean = false,
        thermal: Int = PowerManager.THERMAL_STATUS_NONE,
    ) = glassTrouble(sdk, lowRam, ramBytes, performanceClass, systemBlurs, powerSave, thermal) == null

    private fun trouble(powerSave: Boolean = false, thermal: Int = 0, ramBytes: Long = 11 * gb, unwanted: GlassTrouble? = null) =
        glassTrouble(Build.VERSION_CODES.S, false, ramBytes, 0, false, powerSave, thermal, unwanted)

    @Test fun theReasonItGivesIsTheOneThatHolds() {
        assertEquals(null, trouble())
        assertEquals(GlassTrouble.PowerSaving, trouble(powerSave = true))
        assertEquals(GlassTrouble.PowerSaving, trouble(powerSave = true, thermal = 3, ramBytes = 4 * gb, unwanted = GlassTrouble.BlursOff))
        assertEquals(GlassTrouble.Hot, trouble(thermal = PowerManager.THERMAL_STATUS_SEVERE))
        assertEquals(GlassTrouble.Contrast, trouble(unwanted = GlassTrouble.Contrast))
        assertEquals(GlassTrouble.Phone, trouble(ramBytes = 4 * gb))
    }

    @Test fun aCapablePhoneInOrdinaryUseGetsTheBlur() = assertTrue(allowed())

    @Test fun beforeAndroid12ThereIsNoBlur() = assertFalse(allowed(sdk = Build.VERSION_CODES.R))

    @Test fun aLowMemoryPhoneNeverGetsIt() = assertFalse(allowed(lowRam = true))

    @Test fun powerSavingSwitchesItOffOnAnyPhone() = assertFalse(allowed(powerSave = true))

    @Test fun aHotPhoneLosesItFromSevereOn() {
        assertTrue(allowed(thermal = PowerManager.THERMAL_STATUS_MODERATE))
        assertFalse(allowed(thermal = PowerManager.THERMAL_STATUS_SEVERE))
        assertFalse(allowed(thermal = PowerManager.THERMAL_STATUS_CRITICAL))
    }

    @Test fun aSmallPhoneWhoseMakerLeftBlurOffGoesWithout() {
        assertFalse(allowed(systemBlurs = false, ramBytes = 4 * gb))
        // Sold as 6 GB, reported as about 5.5.
        assertFalse(allowed(systemBlurs = false, ramBytes = 5_500L * 1024 * 1024))
    }

    @Test fun strongHardwareGetsItEvenWhereTheSystemDoesNotBlurWindows() {
        // Sold as 8 GB, reported as about 7.4.
        assertTrue(allowed(systemBlurs = false, ramBytes = 7_400L * 1024 * 1024))
        assertTrue(allowed(systemBlurs = false, ramBytes = 4 * gb, performanceClass = Build.VERSION_CODES.S))
    }

    @Test fun aMakerWhoBlursWindowsIsTakenAtTheirWordOnASmallPhone() =
        assertTrue(allowed(systemBlurs = true, ramBytes = 4 * gb))
}
