package com.parksmart.app.ui.release

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.BuildConfig
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.remote.dto.EntranceValidationResponseDto
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.auth.FakeBaseApiService
import com.parksmart.app.ui.viewmodel.AuthViewModel
import com.parksmart.app.ui.viewmodel.BarrierVisualState
import com.parksmart.app.ui.viewmodel.EntranceSimulationViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import retrofit2.Response

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DebugOnlyControlsRemediationTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        try {
            WorkManagerTestInitHelper.initializeTestWorkManager(context)
        } catch (_: IllegalStateException) {
            // WorkManager already initialized
        }
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        tokenManager = AuthTokenManager.getInstance(context)
        tokenManager.clearSession()
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        ShadowLooper.idleMainLooper()
        tokenManager.clearSession()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        Dispatchers.resetMain()
    }

    @Test
    fun debugBuildRetainsDemoAutofillWhileReleaseModeRejectsDemoAutofill() {
        assertTrue("Unit tests run under debug variant", BuildConfig.DEBUG)
        val repo = ParkSmartRepository(context, api = object : FakeBaseApiService() {}, tokenManager = tokenManager)

        // Debug mode retains quick-fill helpers for testing
        val debugAuthVm = AuthViewModel(repo, allowDemoAutofill = BuildConfig.DEBUG)
        debugAuthVm.setQuickFillDemoCredentials()
        assertEquals("demo@parksmart.com", debugAuthVm.uiState.value.emailInput)
        assertTrue(debugAuthVm.uiState.value.passwordInput.isNotBlank())

        debugAuthVm.setQuickFillCustomer2Credentials()
        assertEquals("customer2@parksmart.com", debugAuthVm.uiState.value.emailInput)

        // Release-gated mode leaves credentials completely clean even if called directly
        val releaseAuthVm = AuthViewModel(repo, allowDemoAutofill = false)
        releaseAuthVm.setQuickFillDemoCredentials()
        assertEquals("", releaseAuthVm.uiState.value.emailInput)
        assertEquals("", releaseAuthVm.uiState.value.passwordInput)

        releaseAuthVm.setQuickFillCustomer2Credentials()
        assertEquals("", releaseAuthVm.uiState.value.emailInput)
        assertEquals("", releaseAuthVm.uiState.value.passwordInput)

        // Legitimate manual credential entry remains functional in release mode
        releaseAuthVm.onEmailChanged("customer@real.io")
        releaseAuthVm.onPasswordChanged("strong-pass-123")
        assertEquals("customer@real.io", releaseAuthVm.uiState.value.emailInput)
        assertEquals("strong-pass-123", releaseAuthVm.uiState.value.passwordInput)
    }

    @Test
    fun debugBuildRetainsEntrancePresetsWhileReleaseModeSuppressesPresetsButKeepsSimulation() = runTest(testDispatcher) {
        val fakeApi = object : FakeBaseApiService() {
            override suspend fun validateEntranceQr(
                request: com.parksmart.app.data.remote.dto.EntranceValidationRequestDto
            ): Response<EntranceValidationResponseDto> {
                return Response.success(
                    EntranceValidationResponseDto(
                        decision = "DENIED",
                        authorized = false,
                        barrierAction = "KEEP_CLOSED",
                        reason = "Verified backend check executed",
                        serverTimestamp = "2026-11-26T10:00:00Z"
                    )
                )
            }
        }
        val repo = ParkSmartRepository(context, api = fakeApi, tokenManager = tokenManager)

        // Debug mode retains quick preset chips
        val debugSimVm = EntranceSimulationViewModel(repo, allowDebugPresets = BuildConfig.DEBUG)
        debugSimVm.selectPreset("QR-TEST-DUPLICATE")
        assertEquals("QR-TEST-DUPLICATE", debugSimVm.uiState.value.qrTokenInput)

        // Release-gated mode ignores test presets
        val releaseSimVm = EntranceSimulationViewModel(repo, allowDebugPresets = false)
        releaseSimVm.selectPreset("QR-TEST-DUPLICATE")
        assertEquals("", releaseSimVm.uiState.value.qrTokenInput)

        // Legitimate customer token initialization & backend simulation still work cleanly
        releaseSimVm.initializeToken("REAL-CONFIRMED-QR-123")
        assertEquals("REAL-CONFIRMED-QR-123", releaseSimVm.uiState.value.qrTokenInput)
        releaseSimVm.validateEntrance()
        advanceUntilIdle()
        assertEquals(BarrierVisualState.REJECTED, releaseSimVm.uiState.value.barrierState)
        assertFalse(releaseSimVm.uiState.value.isLoading)
        assertTrue(
            releaseSimVm.uiState.value.result?.disclaimer?.contains("SOFTWARE SIMULATION ONLY") == true
        )
    }
}
