package com.parksmart.app.ui.bookings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.model.Booking
import com.parksmart.app.data.model.EntranceValidationResult
import com.parksmart.app.data.remote.api.ParkSmartApiService
import com.parksmart.app.data.remote.dto.*
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.components.computeRemainingSeconds
import com.parksmart.app.ui.viewmodel.BookingsViewModel
import com.parksmart.app.ui.viewmodel.EntranceSimulationViewModel
import com.parksmart.app.ui.viewmodel.ParkingSessionViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import retrofit2.Response
import java.net.SocketTimeoutException
import java.time.Instant
import java.time.temporal.ChronoUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class BookingsAndFastPassTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var webSocketClient: ParkingWebSocketClient

    private val testUser = UserResponseDto(
        id = 17,
        email = "bookings.test@parksmart.com",
        fullName = "Bookings Verification Driver",
        phone = "+91 98888 77777",
        role = "customer",
        createdAt = "2026-11-20T10:00:00Z"
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        tokenManager = AuthTokenManager.getInstance(context)
        tokenManager.saveSession("jwt_bookings_test", testUser)
        webSocketClient = ParkingWebSocketClient(context)
        ShadowLooper.idleMainLooper()
    }

    @After
    fun tearDown() {
        webSocketClient.disconnect()
        Dispatchers.resetMain()
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun testPendingHoldDisplayWithRealBackendDataAndNoFabricatedFallbacks() = runTest(testDispatcher) {
        val startIso = Instant.now().toString()
        val endIso = Instant.now().plus(2, ChronoUnit.HOURS).toString()
        val expiryIso = Instant.now().plus(14, ChronoUnit.MINUTES).toString()

        val api = LocalBookingsFakeApi().apply {
            reservations = listOf(
                ReservationResponseDto(
                    id = 501,
                    reservationCode = "RES-HOLD501",
                    userId = 17,
                    slotId = 21,
                    slotCode = "B1-A04",
                    floorCode = "B1",
                    mallName = "Orion Central Mall",
                    vehicleId = null,
                    vehiclePlate = null,
                    startTime = startIso,
                    endTime = endIso,
                    status = "PENDING_PAYMENT",
                    paymentStatus = "PENDING",
                    qrToken = "UNPAID_HOLD_501",
                    totalAmount = 160.0,
                    expiresAt = expiryIso,
                    holdDurationMinutes = 15
                )
            )
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = BookingsViewModel(repo)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(0, state.activeBookings.size)
        assertEquals(1, state.pendingHolds.size)
        val hold = state.pendingHolds.first()
        assertEquals("RES-HOLD501", hold.reservationCode)
        assertEquals("PENDING", hold.paymentStatus)
        assertFalse(hold.isPaid)
        assertFalse(hold.hasAuthorizedQrPass)
        assertEquals("", hold.qrToken)
        assertEquals("Not assigned", hold.vehiclePlate)
        assertFalse(hold.vehiclePlate.contains("KA-01-MJ-5020"))
    }

    @Test
    fun testConfirmedPaidBookingAndLedgerVerification() = runTest(testDispatcher) {
        val startIso = Instant.now().toString()
        val endIso = Instant.now().plus(2, ChronoUnit.HOURS).toString()

        val api = LocalBookingsFakeApi().apply {
            reservations = listOf(
                ReservationResponseDto(
                    id = 601,
                    reservationCode = "RES-PAID601",
                    userId = 17,
                    slotId = 22,
                    slotCode = "B1-A08",
                    floorCode = "B1",
                    mallName = "Nexus Grand Mall",
                    vehicleId = 5,
                    vehiclePlate = "KA-05-EV-9001",
                    startTime = startIso,
                    endTime = endIso,
                    status = "CONFIRMED",
                    paymentStatus = "PAID",
                    qrToken = "FP_AUTH_601_TOKEN",
                    totalAmount = 120.0
                ),
                ReservationResponseDto(
                    id = 602,
                    reservationCode = "RES-UNPAIDCONF602",
                    userId = 17,
                    slotId = 23,
                    slotCode = "B1-A09",
                    floorCode = "B1",
                    mallName = "Nexus Grand Mall",
                    vehicleId = 5,
                    vehiclePlate = "KA-05-EV-9001",
                    startTime = startIso,
                    endTime = endIso,
                    status = "CONFIRMED",
                    paymentStatus = "PENDING",
                    qrToken = "SHOULD_BE_STRIPPED",
                    totalAmount = 120.0
                )
            )
            paymentHistory = PaymentHistoryResponseDto(
                items = listOf(
                    PaymentHistoryItemDto(
                        id = 91,
                        paymentReference = "PAY-REF-601",
                        paymentPurpose = "RESERVATION",
                        amount = 120.0,
                        currency = "INR",
                        gateway = "RAZORPAY",
                        status = "SUCCESS",
                        paymentTime = startIso,
                        reservationId = 601,
                        reservationCode = "RES-PAID601",
                        createdAt = startIso
                    )
                ),
                total = 1
            )
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = BookingsViewModel(repo)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(2, state.activeBookings.size)

        val authorized = state.activeBookings.first { it.id == 601 }
        assertTrue(authorized.isPaid)
        assertTrue(authorized.hasAuthorizedQrPass)
        assertEquals("FP_AUTH_601_TOKEN", authorized.qrToken)
        assertEquals("PAY-REF-601", state.verifiedPaymentsByReservationId[601]?.paymentReference)

        val unverified = state.activeBookings.first { it.id == 602 }
        assertFalse(unverified.isPaid)
        assertFalse(unverified.hasAuthorizedQrPass)
        assertEquals("", unverified.qrToken)
        assertNull(state.verifiedPaymentsByReservationId[602])
    }

    @Test
    fun testCancelledAndExpiredHistoryIncludingElapsedPendingHold() = runTest(testDispatcher) {
        val now = Instant.now()
        val api = LocalBookingsFakeApi().apply {
            reservations = listOf(
                ReservationResponseDto(
                    id = 701,
                    reservationCode = "RES-CAN701",
                    userId = 17,
                    slotId = 31,
                    slotCode = "B1-B01",
                    floorCode = "B1",
                    mallName = "Orion",
                    startTime = now.minus(3, ChronoUnit.HOURS).toString(),
                    endTime = now.minus(1, ChronoUnit.HOURS).toString(),
                    status = "CANCELLED",
                    paymentStatus = "PENDING",
                    totalAmount = 80.0
                ),
                ReservationResponseDto(
                    id = 702,
                    reservationCode = "RES-EXP702",
                    userId = 17,
                    slotId = 32,
                    slotCode = "B1-B02",
                    floorCode = "B1",
                    mallName = "Orion",
                    startTime = now.minus(2, ChronoUnit.HOURS).toString(),
                    endTime = now.toString(),
                    status = "EXPIRED",
                    paymentStatus = "PENDING",
                    totalAmount = 80.0
                ),
                // Server row still says PENDING_PAYMENT, but expiresAt is 3 minutes ago
                ReservationResponseDto(
                    id = 703,
                    reservationCode = "RES-ELAPSED703",
                    userId = 17,
                    slotId = 33,
                    slotCode = "B1-B03",
                    floorCode = "B1",
                    mallName = "Orion",
                    startTime = now.minus(20, ChronoUnit.MINUTES).toString(),
                    endTime = now.plus(100, ChronoUnit.MINUTES).toString(),
                    status = "PENDING_PAYMENT",
                    paymentStatus = "PENDING",
                    expiresAt = now.minus(3, ChronoUnit.MINUTES).toString(),
                    totalAmount = 80.0
                )
            )
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = BookingsViewModel(repo)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(0, state.activeBookings.size)
        assertEquals(0, state.pendingHolds.size)
        assertEquals(3, state.pastBookings.size)

        val elapsedHold = state.pastBookings.first { it.id == 703 }
        assertEquals("EXPIRED", elapsedHold.effectiveStatus)
        assertFalse(elapsedHold.hasAuthorizedQrPass)
    }

    @Test
    fun testBookingsRestorationAcrossRestartPreservesTabsAndData() = runTest(testDispatcher) {
        val now = Instant.now()
        val api = LocalBookingsFakeApi().apply {
            reservations = listOf(
                ReservationResponseDto(
                    id = 801, reservationCode = "RES-HOLD801", userId = 17, slotId = 1, slotCode = "A1",
                    floorCode = "B1", mallName = "Hub 1", startTime = now.toString(), endTime = now.plus(2, ChronoUnit.HOURS).toString(),
                    status = "PENDING_PAYMENT", paymentStatus = "PENDING", expiresAt = now.plus(10, ChronoUnit.MINUTES).toString(), totalAmount = 100.0
                ),
                ReservationResponseDto(
                    id = 802, reservationCode = "RES-ACT802", userId = 17, slotId = 2, slotCode = "A2",
                    floorCode = "B1", mallName = "Hub 1", startTime = now.toString(), endTime = now.plus(2, ChronoUnit.HOURS).toString(),
                    status = "CONFIRMED", paymentStatus = "PAID", qrToken = "QR_RESTORED_802", totalAmount = 100.0
                ),
                ReservationResponseDto(
                    id = 803, reservationCode = "RES-HIST803", userId = 17, slotId = 3, slotCode = "A3",
                    floorCode = "B1", mallName = "Hub 1", startTime = now.minus(5, ChronoUnit.HOURS).toString(), endTime = now.minus(3, ChronoUnit.HOURS).toString(),
                    status = "COMPLETED", paymentStatus = "PAID", totalAmount = 100.0
                )
            )
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = BookingsViewModel(repo)
        advanceUntilIdle()

        assertEquals(1, vm.uiState.value.activeBookings.size)
        assertEquals(1, vm.uiState.value.pendingHolds.size)
        assertEquals(1, vm.uiState.value.pastBookings.size)
        assertTrue(vm.uiState.value.isLiveBackendData)
    }

    @Test
    fun testHoldExpiryCountdownCalculationNeverFabricatesOnMalformedInput() {
        val futureIso = Instant.now().plus(11, ChronoUnit.MINUTES).toString()
        val pastIso = Instant.now().minus(1, ChronoUnit.MINUTES).toString()

        assertTrue(computeRemainingSeconds(futureIso) in 600L..665L)
        assertEquals(0L, computeRemainingSeconds(pastIso))
        assertEquals(0L, computeRemainingSeconds(null))
        assertEquals(0L, computeRemainingSeconds("not-a-timestamp"))
    }

    @Test
    fun testSuccessfulHoldCancellationReleasesHoldAndRefreshesTabs() = runTest(testDispatcher) {
        val now = Instant.now()
        val holdDto = ReservationResponseDto(
            id = 901,
            reservationCode = "RES-HOLD901",
            userId = 17,
            slotId = 41,
            slotCode = "B2-C04",
            floorCode = "B2",
            mallName = "Orion Central",
            startTime = now.toString(),
            endTime = now.plus(2, ChronoUnit.HOURS).toString(),
            status = "PENDING_PAYMENT",
            paymentStatus = "PENDING",
            expiresAt = now.plus(12, ChronoUnit.MINUTES).toString(),
            totalAmount = 90.0
        )
        val cancelledDto = holdDto.copy(status = "CANCELLED", expiresAt = null)

        val api = LocalBookingsFakeApi().apply {
            reservations = listOf(holdDto)
            onCancel = { id ->
                reservations = listOf(cancelledDto)
                Response.success(cancelledDto)
            }
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = BookingsViewModel(repo)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.pendingHolds.size)

        var callbackResult: Boolean? = null
        vm.cancelHold(901) { callbackResult = it }
        advanceUntilIdle()

        assertEquals(true, callbackResult)
        assertEquals(0, vm.uiState.value.pendingHolds.size)
        assertEquals(1, vm.uiState.value.pastBookings.size)
        assertEquals("CANCELLED", vm.uiState.value.pastBookings.first().effectiveStatus)
        assertTrue(vm.uiState.value.actionSuccessMessage?.contains("RES-HOLD901") == true)
        assertNull(vm.uiState.value.cancellingReservationId)
    }

    @Test
    fun testCancellation409ConflictHandlingSurfacesBackendReason() = runTest(testDispatcher) {
        val now = Instant.now()
        val holdDto = ReservationResponseDto(
            id = 902,
            reservationCode = "RES-HOLD902",
            userId = 17,
            slotId = 42,
            slotCode = "B2-C05",
            floorCode = "B2",
            mallName = "Orion Central",
            startTime = now.toString(),
            endTime = now.plus(2, ChronoUnit.HOURS).toString(),
            status = "PENDING_PAYMENT",
            paymentStatus = "PENDING",
            expiresAt = now.plus(12, ChronoUnit.MINUTES).toString(),
            totalAmount = 90.0
        )

        val api = LocalBookingsFakeApi().apply {
            reservations = listOf(holdDto)
            onCancel = {
                Response.error(
                    409,
                    "{\"detail\":\"Reservation has an active payment authorization in progress.\"}".toResponseBody("application/json".toMediaTypeOrNull())
                )
            }
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = BookingsViewModel(repo)
        advanceUntilIdle()

        var callbackResult: Boolean? = null
        vm.cancelHold(902) { callbackResult = it }
        advanceUntilIdle()

        assertEquals(false, callbackResult)
        assertTrue(vm.uiState.value.errorMessage!!.contains("active payment authorization", ignoreCase = true))
        assertEquals(1, vm.uiState.value.pendingHolds.size)
        assertNull(vm.uiState.value.cancellingReservationId)
    }

    @Test
    fun testCancellationTimeoutReconcilesWithoutBlindRetry() = runTest(testDispatcher) {
        val now = Instant.now()
        val holdDto = ReservationResponseDto(
            id = 903,
            reservationCode = "RES-HOLD903",
            userId = 17,
            slotId = 43,
            slotCode = "B2-C06",
            floorCode = "B2",
            mallName = "Orion Central",
            startTime = now.toString(),
            endTime = now.plus(2, ChronoUnit.HOURS).toString(),
            status = "PENDING_PAYMENT",
            paymentStatus = "PENDING",
            expiresAt = now.plus(12, ChronoUnit.MINUTES).toString(),
            totalAmount = 90.0
        )
        val cancelledDto = holdDto.copy(status = "CANCELLED", expiresAt = null)

        var cancelCalls = 0
        val api = LocalBookingsFakeApi().apply {
            reservations = listOf(holdDto)
            onCancel = {
                cancelCalls++
                // Server processed the cancellation just before client timed out
                reservations = listOf(cancelledDto)
                throw SocketTimeoutException("Simulated timeout after server commit")
            }
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val vm = BookingsViewModel(repo)
        advanceUntilIdle()

        var reconciledOutcome: Boolean? = null
        vm.cancelHold(903) { reconciledOutcome = it }
        advanceUntilIdle()

        // Must NEVER blindly retry cancelReservation
        assertEquals(1, cancelCalls)
        assertEquals(true, reconciledOutcome)
        assertEquals(0, vm.uiState.value.pendingHolds.size)
        assertEquals(1, vm.uiState.value.pastBookings.size)
        assertTrue(vm.uiState.value.actionSuccessMessage?.contains("confirmed on reconnect") == true)
    }

    @Test
    fun testQrVisibilityAuthorizationRulesAndUnpaidHoldStripping() = runTest(testDispatcher) {
        val unpaidWithBogusToken = ReservationResponseDto(
            id = 1001, reservationCode = "RES-U1", slotId = 1, slotCode = "A1", floorCode = "B1",
            mallName = "Mall", status = "PENDING_PAYMENT", paymentStatus = "PENDING",
            qrToken = "SHOULD_NOT_LEAK_TO_DOMAIN"
        )
        val unpaidPrefixToken = ReservationResponseDto(
            id = 1002, reservationCode = "RES-U2", slotId = 2, slotCode = "A2", floorCode = "B1",
            mallName = "Mall", status = "CONFIRMED", paymentStatus = "PAID",
            qrToken = "UNPAID_SENTINEL_1002"
        )
        val validConfirmedPaid = ReservationResponseDto(
            id = 1003, reservationCode = "RES-V3", slotId = 3, slotCode = "A3", floorCode = "B1",
            mallName = "Mall", status = "CONFIRMED", paymentStatus = "PAID",
            qrToken = "FP_LIVE_QR_1003"
        )
        val checkedInBooking = validConfirmedPaid.copy(id = 1004, reservationCode = "RES-CI4", status = "CHECKED_IN")

        val api = LocalBookingsFakeApi().apply {
            reservations = listOf(unpaidWithBogusToken, unpaidPrefixToken, validConfirmedPaid, checkedInBooking)
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val mapped = repo.getMyReservations().getOrThrow()

        val u1 = mapped.first { it.id == 1001 }
        val u2 = mapped.first { it.id == 1002 }
        val v3 = mapped.first { it.id == 1003 }
        val ci4 = mapped.first { it.id == 1004 }

        assertEquals("", u1.qrToken)
        assertFalse(u1.hasAuthorizedQrPass)
        assertEquals("", u2.qrToken)
        assertFalse(u2.hasAuthorizedQrPass)
        assertEquals("FP_LIVE_QR_1003", v3.qrToken)
        assertTrue(v3.hasAuthorizedQrPass)
        assertFalse(ci4.hasAuthorizedQrPass) // Already checked in
    }

    @Test
    fun testCheckInAuthorizationAndDeniedStates() = runTest(testDispatcher) {
        val api = LocalBookingsFakeApi().apply {
            onCheckIn = { req ->
                if (req.qrToken == "FP_VALID_OK") {
                    Response.success(
                        CheckInResponseDto(
                            success = true,
                            message = "Welcome! Barrier opened.",
                            barrierOpen = true,
                            sessionId = 55,
                            sessionCode = "SES-NEW55",
                            slotCode = "B1-A01",
                            floorCode = "B1",
                            mallName = "Orion Central",
                            entryTime = Instant.now().toString()
                        )
                    )
                } else {
                    Response.error(
                        403,
                        "{\"detail\":\"Entry denied: Payment status is PENDING.\"}".toResponseBody("application/json".toMediaTypeOrNull())
                    )
                }
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val sessionVm = ParkingSessionViewModel(repo, enablePeriodicResync = false)
        advanceUntilIdle()

        // 1. UNPAID_ or blank token rejected immediately before API call
        var deniedCallback: Boolean? = null
        sessionVm.checkIn("UNPAID_1234") { deniedCallback = it }
        assertEquals(false, deniedCallback)
        assertTrue(sessionVm.uiState.value.errorMessage!!.contains("Entry denied"))
        assertEquals(0, api.checkInCalls)

        // 2. Backend 403 rejection surfaces reason cleanly
        sessionVm.checkIn("EXPIRED_OR_UNPAID_TOKEN") { deniedCallback = it }
        advanceUntilIdle()
        assertEquals(false, deniedCallback)
        assertTrue(sessionVm.uiState.value.errorMessage!!.contains("Payment status is PENDING"))
        assertEquals(1, api.checkInCalls)

        // 3. Valid authorized QR succeeds
        var okCallback: Boolean? = null
        sessionVm.checkIn("FP_VALID_OK") { okCallback = it }
        advanceUntilIdle()
        assertEquals(true, okCallback)
        assertEquals("SES-NEW55", sessionVm.uiState.value.checkInResult?.sessionCode)
    }

    @Test
    fun testDuplicateCheckInSubmissionPrevention() = runTest(testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        val api = LocalBookingsFakeApi().apply {
            onCheckIn = {
                gate.await()
                Response.success(
                    CheckInResponseDto(
                        success = true,
                        message = "Checked in once",
                        barrierOpen = true,
                        sessionId = 77,
                        sessionCode = "SES-77",
                        slotCode = "B1-A01",
                        floorCode = "B1",
                        mallName = "Orion",
                        entryTime = Instant.now().toString()
                    )
                )
            }
        }
        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val sessionVm = ParkingSessionViewModel(repo, enablePeriodicResync = false)
        advanceUntilIdle()

        sessionVm.checkIn("FP_TOKEN_ONCE")
        runCurrent()
        assertTrue(sessionVm.uiState.value.isCheckingIn)

        // Rapid second tap while in-flight must be ignored
        sessionVm.checkIn("FP_TOKEN_ONCE")
        runCurrent()
        assertEquals(1, api.checkInCalls)

        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(sessionVm.uiState.value.isCheckingIn)
        assertEquals(1, api.checkInCalls)
    }

    @Test
    fun testSoftwareSimulationDisclaimerAndEntranceValidationErrorPropagation() = runTest(testDispatcher) {
        val result = EntranceValidationResult(
            decision = "AUTHORIZED",
            authorized = true,
            barrierAction = "OPEN",
            reason = "Authorized",
            reservationCode = "RES-999",
            slotCode = "B1-A01",
            floorCode = "B1",
            mallName = "Orion",
            vehiclePlate = "KA-01-AB-1234",
            customerName = "Driver",
            serverTimestamp = Instant.now().toString()
        )
        assertEquals(
            "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated.",
            result.disclaimer
        )

        val api = LocalBookingsFakeApi().apply {
            onValidateEntrance = {
                Response.success(
                    EntranceValidationResponseDto(
                        decision = "AUTHORIZED",
                        authorized = true,
                        barrierAction = "OPEN",
                        reason = "FastPass verified",
                        reservationCode = "RES-999",
                        slotCode = "B1-A01",
                        floorCode = "B1",
                        mallName = "Orion",
                        vehiclePlate = "KA-01-AB-1234",
                        customerName = "Driver",
                        serverTimestamp = Instant.now().toString()
                    )
                )
            }
            onCheckIn = {
                Response.error(
                    409,
                    "{\"detail\":\"Parking bay is currently under administrative maintenance.\"}".toResponseBody("application/json".toMediaTypeOrNull())
                )
            }
        }

        val repo = ParkSmartRepository(context, api, tokenManager, webSocketClient)
        val simVm = EntranceSimulationViewModel(repo)
        simVm.validateEntrance("FP_SIM_999")
        advanceUntilIdle()

        assertEquals(true, simVm.uiState.value.result?.authorized)
        assertTrue(simVm.uiState.value.errorMessage?.contains("maintenance") == true)
    }

    private class LocalBookingsFakeApi : ParkSmartApiService {
        var reservations: List<ReservationResponseDto> = emptyList()
        var paymentHistory: PaymentHistoryResponseDto = PaymentHistoryResponseDto(items = emptyList(), total = 0)
        var checkInCalls = 0
        var onCancel: (suspend (Int) -> Response<ReservationResponseDto>)? = null
        var onCheckIn: (suspend (CheckInRequestDto) -> Response<CheckInResponseDto>)? = null
        var onValidateEntrance: (suspend (EntranceValidationRequestDto) -> Response<EntranceValidationResponseDto>)? = null

        override suspend fun getMyReservations(): Response<List<ReservationResponseDto>> =
            Response.success(reservations)

        override suspend fun getReservationDetail(reservationId: Int): Response<ReservationResponseDto> {
            val found = reservations.find { it.id == reservationId }
            return found?.let { Response.success(it) }
                ?: Response.error(404, "{\"detail\":\"Not found\"}".toResponseBody("application/json".toMediaTypeOrNull()))
        }

        override suspend fun cancelReservation(reservationId: Int): Response<ReservationResponseDto> {
            return onCancel?.invoke(reservationId)
                ?: Response.error(400, "{\"detail\":\"No cancel handler\"}".toResponseBody("application/json".toMediaTypeOrNull()))
        }

        override suspend fun getPaymentHistory(): Response<PaymentHistoryResponseDto> =
            Response.success(paymentHistory)

        override suspend fun checkIn(request: CheckInRequestDto): Response<CheckInResponseDto> {
            checkInCalls++
            return onCheckIn?.invoke(request)
                ?: Response.error(400, "{\"detail\":\"No check-in handler\"}".toResponseBody("application/json".toMediaTypeOrNull()))
        }

        override suspend fun validateEntranceQr(request: EntranceValidationRequestDto): Response<EntranceValidationResponseDto> {
            return onValidateEntrance?.invoke(request)
                ?: Response.error(400, "{\"detail\":\"No entrance handler\"}".toResponseBody("application/json".toMediaTypeOrNull()))
        }

        override suspend fun getActiveSession(): Response<ActiveSessionDetailDto?> = Response.success(null)
        override suspend fun getMySessions(): Response<List<ParkingSessionDto>> = Response.success(emptyList())

        // Unused stubs
        override suspend fun login(request: UserLoginRequest) = throw UnsupportedOperationException()
        override suspend fun register(request: UserRegisterRequest) = throw UnsupportedOperationException()
        override suspend fun getMe() = throw UnsupportedOperationException()
        override suspend fun updateProfile(request: UserUpdateRequest) = throw UnsupportedOperationException()
        override suspend fun getMyVehicles() = throw UnsupportedOperationException()
        override suspend fun addVehicle(request: VehicleCreateRequest) = throw UnsupportedOperationException()
        override suspend fun updateVehicle(vehicleId: Int, request: VehicleUpdateRequest) = throw UnsupportedOperationException()
        override suspend fun deleteVehicle(vehicleId: Int) = throw UnsupportedOperationException()
        override suspend fun getAllMalls() = throw UnsupportedOperationException()
        override suspend fun getMallDetail(mallId: Int) = throw UnsupportedOperationException()
        override suspend fun getMallFloors(mallId: Int) = throw UnsupportedOperationException()
        override suspend fun getMallBookingPolicy(mallId: Int) = throw UnsupportedOperationException()
        override suspend fun getFloorSummary(floorId: Int) = throw UnsupportedOperationException()
        override suspend fun getSlotsByFloor(floorId: Int) = throw UnsupportedOperationException()
        override suspend fun getSlotsByFloorForInterval(floorId: Int, startTime: String?, endTime: String?) = throw UnsupportedOperationException()
        override suspend fun getSlotAvailability(slotId: Int, startTime: String, endTime: String) = throw UnsupportedOperationException()
        override suspend fun getSlotById(slotId: Int) = throw UnsupportedOperationException()
        override suspend fun getParkingRecommendations(floorId: Int, vehicleType: String, needEv: Boolean, needAccessible: Boolean) = throw UnsupportedOperationException()
        override suspend fun createReservation(request: ReservationCreateRequest) = throw UnsupportedOperationException()
        override suspend fun checkOut(request: CheckOutRequestDto) = throw UnsupportedOperationException()
        override suspend fun getNotifications() = throw UnsupportedOperationException()
        override suspend fun markNotificationRead(notificationId: Int, request: NotificationReadUpdateRequest) = throw UnsupportedOperationException()
        override suspend fun markAllNotificationsRead() = throw UnsupportedOperationException()
    }
}
