package com.parksmart.app.data.remote

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.parksmart.app.BuildConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReleaseEndpointConfigTest {

    @After
    fun tearDown() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        NetworkClient.resetForTesting(ctx)
    }

    @Test
    fun debugBuildRetainsLocalDevelopmentEndpoints() {
        assertTrue(BuildConfig.DEBUG)
        assertEquals("http://10.0.2.2:8000/", BuildConfig.BASE_URL)
        assertEquals("ws://10.0.2.2:8000/ws/parking", BuildConfig.WS_URL)
    }

    @Test
    fun releaseValidatorRejectsMissingBlankPlaceholderAndInsecureEndpoints() {
        val validBase = "https://parking.example-prod-host.net/"
        val validWs = "wss://parking.example-prod-host.net/ws/parking"

        // Missing / blank
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints(null, validWs))
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints("", validWs))
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints(validBase, ""))

        // Insecure HTTP / WS
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints("http://parking.prod-host.net/", validWs))
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints(validBase, "ws://parking.prod-host.net/ws/parking"))

        // Placeholder / local / emulator hosts
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints("https://api.parksmart.mobility/", "wss://api.parksmart.mobility/ws/parking"))
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints("https://example.com/", validWs))
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints("https://localhost:8000/", validWs))
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints("https://10.0.2.2:8000/", validWs))
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints("https://placeholder.company.net/", validWs))

        // Embedded credentials
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints("https://user:secret@parking.prod-host.net/", validWs))
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints(validBase, "wss://token@parking.prod-host.net/ws/parking"))

        // Missing trailing slash on BASE_URL or missing path on WS_URL
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints("https://parking.prod-host.net", validWs))
        assertNotNull(EndpointConfigValidator.validateReleaseEndpoints(validBase, "wss://parking.prod-host.net"))
    }

    @Test
    fun releaseValidatorAcceptsValidHttpsAndWssEndpointsAndRuntimeGuardFailsClosed() {
        val validBase = "https://baypilot-api.prod-mobility.org/"
        val validWs = "wss://baypilot-api.prod-mobility.org/ws/parking"

        assertNull(EndpointConfigValidator.validateReleaseEndpoints(validBase, validWs))

        // Debug passes regardless; release fails closed when unconfigured/placeholder
        EndpointConfigValidator.requireValidReleaseConfigIfRelease(isDebug = true, baseUrl = BuildConfig.BASE_URL, wsUrl = BuildConfig.WS_URL)
        EndpointConfigValidator.requireValidReleaseConfigIfRelease(isDebug = false, baseUrl = validBase, wsUrl = validWs)

        var threw = false
        try {
            EndpointConfigValidator.requireValidReleaseConfigIfRelease(
                isDebug = false,
                baseUrl = "https://api.parksmart.mobility/",
                wsUrl = "wss://api.parksmart.mobility/ws/parking"
            )
        } catch (e: IllegalStateException) {
            threw = true
        }
        assertTrue("Release runtime guard must throw for placeholder domains", threw)
    }

    @Test
    fun debugEndpointResolutionSupportsEmulatorDefaultAndUsbReverseProfile() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        NetworkClient.resetForTesting(ctx)

        // 1. Pure resolver preserves emulator defaults when unset
        val defaultResolved = EndpointConfigValidator.resolveDebugEndpoints(
            profile = null,
            customBaseUrl = null,
            customWsUrl = null
        )
        assertEquals("http://10.0.2.2:8000/", defaultResolved.baseUrl)
        assertEquals("ws://10.0.2.2:8000/ws/parking", defaultResolved.wsUrl)
        assertFalse(defaultResolved.isDebugOverride)

        // 2. USB reverse profile resolves to 127.0.0.1:8000
        val usbResolved = EndpointConfigValidator.resolveDebugEndpoints(
            profile = DebugEndpointProfile.USB_REVERSE.key,
            customBaseUrl = null,
            customWsUrl = null
        )
        assertEquals("http://127.0.0.1:8000/", usbResolved.baseUrl)
        assertEquals("ws://127.0.0.1:8000/ws/parking", usbResolved.wsUrl)
        assertTrue(usbResolved.isDebugOverride)
        assertEquals("127.0.0.1:8000", EndpointConfigValidator.formatEndpointDisplay(usbResolved.baseUrl))

        // 3. Custom debug base URL derives trailing slash + WS endpoint cleanly
        val customResolved = EndpointConfigValidator.resolveDebugEndpoints(
            profile = null,
            customBaseUrl = "http://127.0.0.1:8123",
            customWsUrl = null
        )
        assertEquals("http://127.0.0.1:8123/", customResolved.baseUrl)
        assertEquals("ws://127.0.0.1:8123/ws/parking", customResolved.wsUrl)

        // 4. Runtime NetworkClient switching updates effective base, WS, and error host label
        NetworkClient.setDebugEndpointProfile(ctx, DebugEndpointProfile.USB_REVERSE)
        assertEquals("http://127.0.0.1:8000/", NetworkClient.getEffectiveBaseUrl(ctx))
        assertEquals("ws://127.0.0.1:8000/ws/parking", NetworkClient.getEffectiveWsUrl(ctx))
        assertEquals("127.0.0.1:8000", NetworkClient.getEffectiveEndpointDisplay(ctx))
    }
}
