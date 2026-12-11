package com.parksmart.app.ui.account

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.parksmart.app.data.local.AuthTokenManager
import com.parksmart.app.data.remote.api.ParkSmartApiService
import com.parksmart.app.data.remote.dto.*
import com.parksmart.app.data.remote.ws.ParkingWebSocketClient
import com.parksmart.app.data.repository.ParkSmartRepository
import com.parksmart.app.notifications.NotificationScheduler
import com.parksmart.app.ui.screens.formatInrAmount
import com.parksmart.app.ui.screens.formatPaymentTimestamp
import com.parksmart.app.ui.viewmodel.PaymentHistoryViewModel
import com.parksmart.app.ui.viewmodel.PaymentLedgerFilter
import com.parksmart.app.ui.viewmodel.isFailedSettlement
import com.parksmart.app.ui.viewmodel.isPendingSettlement
import com.parksmart.app.ui.viewmodel.isSettledPaid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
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
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PaymentHistoryTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var tokenManager: AuthTokenManager
    private lateinit var webSocketClient: ParkingWebSocketClient

    private val userA = UserResponseDto(
        id = 21,
        email = "ledger.a@parksmart.com",
        fullName = "Ledger User A",
        phone = "+91 98111 22334",
        role = "customer",
        createdAt = "2026-11-10T09:00:00Z"
    )

    private val userB = UserResponseDto(
        id = 22,
        email = "ledger.b@parksmart.com",
        fullName = "Ledger User B",
        phone = "+91 98111 22335",
        role = "customer",
        createdAt = "2026-11-10T10:00:00Z"
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        NotificationScheduler.resetForTesting()
        AuthTokenManager.resetForTesting()
        tokenManager = AuthTokenManager.getInstance(context)
        tokenManager.saveSession("jwt_ledger_a", userA)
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
    fun testPaymentLedgerPreservesRealStatusesWithoutFabricatingPaid() = runTest(testDispatcher) {
        val fakeApi = FakePaymentApi().apply {
            historyResponse = {
                Response.success(
                    PaymentHistoryResponseDto(
                        total = 4,
                        items = listOf(
                            PaymentHistoryItemDto(
                                id = 1,
                                paymentReference = "PAY-SUCCESS-01",
                                paymentPurpose = "RESERVATION_HOLD",
                                amount = 80.0,
                                currency = "INR",
                                gateway = "RAZORPAY",
                                gatewayOrderId = "order_real_01",
                                gatewayPaymentId = "pay_real_01",
                                status = "SUCCESS",
                                paymentTime = "2026-11-26T09:30:00Z",
                                reservationId = 50,
                                reservationCode = "RES-050",
                                createdAt = "2026-11-26T09:29:00Z"
                            ),
                            PaymentHistoryItemDto(
                                id = 2,
                                paymentReference = "PAY-PEND-02",
                                paymentPurpose = "OVERSTAY_PENALTY",
                                amount = 45.5,
                                currency = "INR",
                                gateway = "RAZORPAY",
                                status = "PENDING",
                                createdAt = "2026-11-26T10:30:00Z"
                            ),
                            PaymentHistoryItemDto(
                                id = 3,
                                paymentReference = "",
                                paymentPurpose = "RESERVATION_HOLD",
                                amount = 120.0,
                                currency = "INR",
                                gateway = "RAZORPAY",
                                status = "SUCCESS",
                                createdAt = "2026-11-26T11:00:00Z"
                            ),
                            PaymentHistoryItemDto(
                                id = 4,
                                paymentReference = "PAY-FAIL-04",
                                paymentPurpose = "RESERVATION_HOLD",
                                amount = 60.0,
                                currency = "INR",
                                gateway = "RAZORPAY",
                                status = "FAILED",
                                createdAt = "2026-11-26T12:00:00Z"
                            )
                        )
                    )
                )
            }
        }
        val repo = ParkSmartRepository(context, fakeApi, tokenManager, webSocketClient)
        val vm = PaymentHistoryViewModel(repo)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.isLiveBackendData)
        assertNull(state.errorMessage)
        assertEquals(4, state.records.size)

        val paidRec = state.records[0]
        assertTrue(paidRec.isSettledPaid)
        assertEquals("order_real_01", paidRec.gatewayOrderId)
        assertEquals("pay_real_01", paidRec.gatewayPaymentId)

        val pendingRec = state.records[1]
        assertTrue(pendingRec.isPendingSettlement)
        assertFalse(pendingRec.isSettledPaid)

        val emptyRefRec = state.records[2]
        assertFalse(emptyRefRec.isSettledPaid)

        vm.selectFilter(PaymentLedgerFilter.PAID)
        assertEquals(listOf(paidRec.id), vm.uiState.value.filteredRecords.map { it.id })

        vm.selectFilter(PaymentLedgerFilter.PENDING)
        assertEquals(listOf(pendingRec.id), vm.uiState.value.filteredRecords.map { it.id })

        vm.selectFilter(PaymentLedgerFilter.FAILED)
        assertEquals(listOf(3, 4), vm.uiState.value.filteredRecords.map { it.id })
        assertTrue(state.records[3].isFailedSettlement)
    }

    @Test
    fun testEmptyAndErrorStatesAndFormattingHelpers() = runTest(testDispatcher) {
        val fakeApi = FakePaymentApi().apply {
            historyResponse = { Response.success(PaymentHistoryResponseDto(items = emptyList(), total = 0)) }
        }
        val repo = ParkSmartRepository(context, fakeApi, tokenManager, webSocketClient)
        val vm = PaymentHistoryViewModel(repo)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.records.isEmpty())
        assertTrue(vm.uiState.value.filteredRecords.isEmpty())
        assertNull(vm.uiState.value.errorMessage)

        fakeApi.historyResponse = { throw IOException("Connection refused") }
        vm.loadPaymentHistory()
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.errorMessage)
        assertFalse(vm.uiState.value.isLoading)

        assertTrue(formatInrAmount(120.0, "INR").contains("120.00"))
        assertTrue(formatInrAmount(45.5, "INR").contains("45.50"))
        assertFalse(formatPaymentTimestamp("2026-11-26T09:30:00Z").isBlank())
        assertTrue(formatPaymentTimestamp(null).contains("Pending"))
    }

    @Test
    fun testAccountSwitchClearsPreviousUserPaymentRecords() = runTest(testDispatcher) {
        val fakeApi = FakePaymentApi().apply {
            historyResponse = {
                Response.success(
                    PaymentHistoryResponseDto(
                        total = 1,
                        items = listOf(
                            PaymentHistoryItemDto(
                                id = 901,
                                paymentReference = "PAY-USER-A",
                                paymentPurpose = "RESERVATION_HOLD",
                                amount = 80.0,
                                status = "PAID"
                            )
                        )
                    )
                )
            }
        }
        val repo = ParkSmartRepository(context, fakeApi, tokenManager, webSocketClient)
        val vm = PaymentHistoryViewModel(repo)
        advanceUntilIdle()
        assertEquals(listOf(901), vm.uiState.value.records.map { it.id })

        fakeApi.historyResponse = { Response.success(PaymentHistoryResponseDto(items = emptyList(), total = 0)) }
        tokenManager.saveSession("jwt_ledger_b", userB)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.records.isEmpty())
        assertEquals(userB.id, vm.uiState.value.ownerUserId)
    }

    private class FakePaymentApi : ParkSmartApiService {
        var historyResponse: suspend () -> Response<PaymentHistoryResponseDto> = {
            Response.error(500, "{}".toResponseBody("application/json".toMediaTypeOrNull()))
        }

        override suspend fun getPaymentHistory(): Response<PaymentHistoryResponseDto> = historyResponse()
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
        override suspend fun getMyReservations() = throw UnsupportedOperationException()
        override suspend fun getReservationDetail(reservationId: Int) = throw UnsupportedOperationException()
        override suspend fun createReservation(request: ReservationCreateRequest) = throw UnsupportedOperationException()
        override suspend fun cancelReservation(reservationId: Int) = throw UnsupportedOperationException()
        override suspend fun validateEntranceQr(request: EntranceValidationRequestDto) = throw UnsupportedOperationException()
        override suspend fun checkIn(request: CheckInRequestDto) = throw UnsupportedOperationException()
        override suspend fun checkOut(request: CheckOutRequestDto) = throw UnsupportedOperationException()
        override suspend fun getActiveSession() = throw UnsupportedOperationException()
        override suspend fun getMySessions() = throw UnsupportedOperationException()
        override suspend fun getNotifications() = throw UnsupportedOperationException()
        override suspend fun markNotificationRead(notificationId: Int, request: NotificationReadUpdateRequest) = throw UnsupportedOperationException()
        override suspend fun markAllNotificationsRead() = throw UnsupportedOperationException()
    }
}
