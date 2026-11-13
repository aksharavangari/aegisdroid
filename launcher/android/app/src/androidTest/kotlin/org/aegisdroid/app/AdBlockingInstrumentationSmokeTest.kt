package org.aegisdroid.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumentation smoke/scaffolding tests (Phase H).
 *
 * NOTE: These tests require a connected Android device or emulator to execute.
 * They are provided as scaffolding and were NOT run in this environment.
 * Physical-device validation must be performed only with explicit approval.
 */
@RunWith(AndroidJUnit4::class)
class AdBlockingInstrumentationSmokeTest {

    @Test
    fun appContext_hasExpectedPackage() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("org.aegisdroid.app", appContext.packageName)
    }

    @Test
    fun vpnServiceClass_isResolvable() {
        val clazz = Class.forName("org.aegisdroid.app.adblock.AegisDroidVpnService")
        assertNotNull(clazz)
    }
}
