# PARKSMART — MOBILE INTEGRATION & CORE ARCHITECTURE PLAN
### Version 2.1 — Corrected Architecture (Phase 1.6 Review)

---

## Document Control

| Field | Value |
|---|---|
| **Document Version** | 2.1.0 — Architecture Corrections Applied |
| **Status** | ⚠️ AWAITING IMPLEMENTATION APPROVAL — Do not begin coding |
| **Preceding Review** | Phase 1.6 Architecture Correction Request (November 2026) |
| **Workspace Root** | `C:\Users\prane\Downloads\Parksmart` |
| **Backend Stack** | Python 3.12, FastAPI, SQLAlchemy 2, SQLite (dev) / PostgreSQL (prod) |
| **Frontend Stack** | React 19, TypeScript, Vite 8, Tailwind CSS |
| **Android Target** | TBD — See Section 1 for technology decision |

---

## SECTION 1 — Android Technology Decision (Kotlin/Compose vs React Native/Expo)

The choice of Android technology has not been approved. This section presents an objective evaluation and delivers a final recommendation that the team must explicitly accept before implementation begins.

### 1.1 Evaluation Matrix

| Criterion | Kotlin + Jetpack Compose | React Native + Expo |
|---|---|---|
| **UPI Intent Switching** | Native Android Intent system; UPI apps (PhonePe, GPay, Paytm) are discovered and listed automatically at the OS level by the Razorpay Android SDK. | Requires React Native Bridge or Expo bare workflow; UPI Intent bridging requires a native module or a third-party package. Additional maintenance overhead. |
| **Razorpay Integration** | Official `razorpay-android-sdk` Jetpack Compose Activity — single dependency, well maintained. | Community wrapper `react-native-razorpay`. Maintained by community, not Razorpay. Breaking changes at major Razorpay SDK versions require community patch cycles. |
| **Monotonic Clock Access** | `SystemClock.elapsedRealtime()` is a direct JVM/Android API call — returns milliseconds since boot, unaffected by wall-clock changes, NTP adjustments, or timezone shifts. Ideal for resilient parking timer. | `Date.now()` in JavaScript is wall-clock based. Monotonic equivalents (`React Native Timer`) depend on native bridge; behaviour on reboot or clock change is inconsistent across Android OEMs. |
| **QR Scanner / Camera** | `androidx.camera` CameraX with `zxing-android-embedded` or ML Kit Barcode scanning — official, well-tested, low-latency. | `expo-barcode-scanner` or `react-native-camera`. Both have known issues with certain Android camera HAL versions. |
| **Background & Foreground Service** | First-class Android `ForegroundService` for persistent parking session notifications and timer updates even when app is in background. | Requires Expo bare workflow or `expo-task-manager`. Background task execution on Android is restricted by Doze mode; reliability varies by OEM. |
| **Team Skill Requirements** | Requires Kotlin familiarity. Jetpack Compose learning curve (~1–2 weeks for a new developer). | Requires JavaScript/TypeScript familiarity. Familiar if team already uses React for the web frontend. |
| **Code Sharing with Web** | None. Backend API contracts are shared; UI code is entirely separate. | Business logic can be partially shared with the React web frontend via shared TypeScript modules. |
| **Performance** | Native performance. No JS bridge. Rendering, animations, and UI thread run entirely in native Android. | JS Bridge introduces overhead. For a parking app the overhead is acceptable, but animations and camera preview may lag on mid-range devices. |
| **Physical Hardware Integration** | Direct JVM libraries for serial/USB/Bluetooth scanner integration if needed in future. | Requires native modules; more complexity. |
| **Ecosystem Maturity** | Android officially recommends Jetpack Compose for all new development as of 2023. Full Google support. | Expo SDK is maintained by Expo Inc. React Native is maintained by Meta. Both are mature but neither is from Google. |

### 1.2 Final Recommendation

> [!IMPORTANT]
> **Recommended: Kotlin + Jetpack Compose**

**Rationale:**

1. **UPI Intent is a first-class Android OS feature**. The Razorpay official Android SDK integrates with the OS Intent system directly, automatically presenting all installed UPI apps. This requires no bridging and no workarounds.
2. **Monotonic clock (`SystemClock.elapsedRealtime()`)** is non-negotiable for a reliable parking timer that must survive NTP adjustments, clock changes, and device reboots. This is a native Android API unavailable through React Native's JavaScript bridge without brittle workarounds.
3. **Foreground Services** for parking session persistence (ongoing notification with live elapsed time) are robustly supported on Android via Kotlin but require bare workflow workarounds on Expo.
4. **Camera and QR scanning** are more reliable with Android's native CameraX stack than through React Native camera bridges.

The only advantage of React Native + Expo is code sharing with the existing React frontend. However, the backend API serves as the shared layer. UI components are platform-specific in both cases.

**Team decision required**: The team must formally accept Kotlin + Jetpack Compose before implementation begins. If the team elects React Native + Expo despite the above, the payment timer and UPI intent sections of this plan must be adapted accordingly.

---

## SECTION 2 — Verified Existing API Endpoints

The following table is derived from direct inspection of the actual source code in `backend/app/api/routes/`. No endpoints are assumed.

### 2.1 Existing Routes (Verified in Source Code)

| Method | Route | File | Auth Required | Purpose |
|---|---|---|---|---|
| `POST` | `/api/auth/register` | `auth.py:16` | No | Customer & admin registration |
| `POST` | `/api/auth/login` | `auth.py:49` | No | JWT token issuance |
| `GET` | `/api/auth/me` | `auth.py:69` | Bearer | Current user profile |
| `GET` | `/api/auth/vehicles` | `auth.py:73` | Bearer | List user's vehicles |
| `POST` | `/api/auth/vehicles` | `auth.py:78` | Bearer | Register a vehicle |
| `GET` | `/api/malls` | `malls.py:10` | No | List active malls |
| `GET` | `/api/malls/{mall_id}` | `malls.py:51` | No | Mall detail with floors |
| `GET` | `/api/malls/{mall_id}/floors` | `malls.py:120` | No | Floor list for a mall |
| `GET` | `/api/floors/{floor_id}` | `floors.py:9` | No | Single floor summary |
| `GET` | `/api/floors/{floor_id}/slots` | `slots.py:11` | No | Floor slot map with occupancy |
| `GET` | `/api/slots/{slot_id}` | `slots.py:88` | No | Single slot detail |
| `GET` | `/api/recommendations` | `recommendations.py:9` | No | AI slot recommendation |
| `POST` | `/api/reservations` | `reservations.py:13` | Bearer | Create reservation |
| `GET` | `/api/reservations` | `reservations.py:43` | Bearer | List user's reservations |
| `GET` | `/api/reservations/{id}` | `reservations.py:78` | Bearer | Single reservation detail |
| `POST` | `/api/reservations/{id}/cancel` | `reservations.py:113` | Bearer | Cancel reservation |
| `GET` | `/api/reservations/{id}/qr` | `reservations.py:143` | Bearer | Retrieve QR token |
| `POST` | `/api/parking/check-in` | `parking.py:15` | No | QR scan → gate open → session start |
| `POST` | `/api/parking/check-out` | `parking.py:33` | Optional Bearer | Session end (currently simulated payment) |
| `GET` | `/api/parking/sessions` | `parking.py:52` | Bearer | All sessions for user |
| **`GET`** | **`/api/parking/sessions/active`** | **`parking.py:86`** | **Bearer** | **Active session for user** |
| `GET` | `/api/admin/dashboard` | `admin.py:16` | Bearer + ADMIN | Live dashboard statistics |
| `GET` | `/api/admin/analytics` | `admin.py:67` | Bearer + ADMIN | Occupancy analytics |
| `PUT` | `/api/admin/slots/{slot_id}/status` | `admin.py:139` | Bearer + ADMIN | Manual slot override |
| `GET` | `/api/admin/reservations` | `admin.py:182` | Bearer + ADMIN | All reservations |
| `GET` | `/api/admin/audit-logs` | `admin.py:203` | Bearer + ADMIN | Audit trail |
| `GET` | `/api/admin/users` | `admin.py:222` | Bearer + ADMIN | User list |
| `POST` | `/api/ai/occupancy-events` | `ai.py:20` | X-AI-API-Key | AI occupancy event from camera |
| `POST` | `/api/ai/batch-events` | `ai.py:99` | X-AI-API-Key | Batch occupancy events |
| `GET` | `/api/ai/detections` | `ai.py:111` | No | Latest YOLO detection |
| `GET` | `/api/ai/live-snapshot` | `ai.py:128` | No | Static snapshot from camera |
| `GET` | `/api/ai/live-feed` | `ai.py:153` | No | MJPEG stream redirect |
| `WS` | `ws://host/ws/parking` | `ws.py` | Optional Bearer | Real-time WebSocket bus |

### 2.2 Correction: Active Session Endpoint

> [!WARNING]
> **Previous plan error**: Version 2.0 of this document referenced `GET /api/parking/active-session`. That endpoint does **not exist** in the codebase.
>
> **Correct existing endpoint**: `GET /api/parking/sessions/active` (`parking.py` line 86)

The existing `GET /api/parking/sessions/active` returns a `ParkingSessionResponse` object. Its current response schema is:

```json
{
  "id": 42,
  "session_code": "SES-98A72B",
  "reservation_id": 7,
  "slot_id": 12,
  "slot_code": "B1-A03",
  "floor_code": "B1",
  "mall_name": "Forum Mall",
  "user_id": 2,
  "entry_time": "2026-11-09T07:00:00Z",
  "exit_time": null,
  "status": "ACTIVE",
  "total_duration_minutes": 0,
  "total_fee": 0.0,
  "payment_status": "PENDING"
}
```

**Gap Analysis**: The response does **not** currently include:
- `booked_end_time` (the reservation's `end_time`, needed for overstay calculation)
- `server_current_time` (UTC timestamp at moment of response, needed for client clock sync)
- `grace_period_minutes`, `overstay_penalty_rate`, `overstay_interval_minutes` (from `malls`)

**Required API Change** (Backend, not client): The `GET /api/parking/sessions/active` route must be enhanced to return an extended response schema (`ActiveSessionDetailResponse`) that includes the above fields. This is a **backward-compatible additive change** — existing fields are unchanged.

### 2.3 Proposed New API Endpoints (Phase 2 Additions)

The following routes do not yet exist and must be created as part of Phase 2:

| Method | Proposed Route | Purpose |
|---|---|---|
| `POST` | `/api/payments/initiate` | Backend creates Razorpay order, sets reservation to `PENDING_PAYMENT` |
| `POST` | `/api/payments/verify` | Backend verifies client-reported HMAC signature post-payment |
| `POST` | `/api/payments/webhook` | Razorpay webhook receiver (raw body, signature header) |
| `GET` | `/api/payments/history` | Customer payment history (booking + overstay payments) |
| `POST` | `/api/payments/{payment_id}/refund` | Admin-initiated refund via Razorpay |
| `GET` | `/api/admin/sessions/active` | Admin view of all active + overdue sessions |
| `PUT` | `/api/admin/sessions/{id}/release` | Admin manual gate release with audit log |
| `GET` | `/api/admin/payments` | Admin payment ledger (filterable) |
| `GET` | `/api/admin/malls/{mall_id}/pricing` | Retrieve pricing/penalty config for a mall |
| `PUT` | `/api/admin/malls/{mall_id}/pricing` | Update pricing/penalty config (admin only) |

---

## SECTION 3 — Authoritative Server-Side Time Tracking

### 3.1 NTP Clock Synchronisation at Deployment Level

> [!NOTE]
> The existing FastAPI backend uses `datetime.now(timezone.utc)` for all timestamps, which reads from the OS system clock. For this to be authoritative, the server's OS clock must be NTP-synchronized. This is a **deployment requirement**, not a code change.

**Development (Windows host)**: The Windows Time Service (`W32tm`) synchronizes automatically via `time.windows.com`. Verify with `w32tm /query /status`.

**Production (Linux/Docker)**:
- Install and enable `chrony` or `systemd-timesyncd`.
- Verify: `timedatectl show | grep NTPSynchronized` must return `yes`.
- Docker containers inherit the host clock; ensure the host is NTP-synchronized.
- Do not rely on container time services independently.

### 3.2 Enhanced Active Session Response

The existing `GET /api/parking/sessions/active` must be extended (not replaced) to return:

```json
{
  "id": 42,
  "session_code": "SES-98A72B",
  "reservation_id": 7,
  "slot_id": 12,
  "slot_code": "B1-A03",
  "floor_code": "B1",
  "mall_name": "Forum Mall",
  "user_id": 2,
  "entry_time": "2026-11-09T07:00:00.000Z",
  "exit_time": null,
  "status": "ACTIVE",
  "total_duration_minutes": 0,
  "total_fee": 0.0,
  "payment_status": "PENDING",

  "booked_end_time": "2026-11-09T09:00:00.000Z",
  "scheduled_start_time": "2026-11-09T07:00:00.000Z",
  "server_current_time": "2026-11-09T07:45:30.123Z",
  "grace_period_minutes": 15,
  "overstay_penalty_rate": 30.0,
  "overstay_interval_minutes": 15,
  "base_hourly_rate": 40.0
}
```

The `server_current_time` field is computed at the moment the response is serialized. The Android client uses it to calculate a one-time clock offset, then tracks time locally using the monotonic clock.

### 3.3 Android Monotonic Elapsed-Time Timer

The Android timer must use `SystemClock.elapsedRealtime()`, not `System.currentTimeMillis()`. The wall clock (`System.currentTimeMillis()`) is affected by NTP corrections, timezone changes, and manual adjustments. The monotonic clock is not.

**Offset Calculation (on each app resume or reconnect)**:

```
// Performed once per session fetch:
server_epoch_ms   = parse ISO-8601 server_current_time to epoch millis
device_epoch_ms   = System.currentTimeMillis()
clock_offset_ms   = server_epoch_ms - device_epoch_ms

entry_epoch_ms    = parse ISO-8601 entry_time to epoch millis
end_epoch_ms      = parse ISO-8601 booked_end_time to epoch millis

// In every UI tick (using monotonic clock to avoid drift):
monotonic_now_ms  = SystemClock.elapsedRealtime()
                    + (monotonic_snapshot_at_fetch - monotonic_offset_anchor)
server_now_epoch  = device_epoch_ms + clock_offset_ms + (monotonic_now_ms - monotonic_anchor_ms)

elapsed_ms        = max(0, server_now_epoch - entry_epoch_ms)
remaining_ms      = max(0, end_epoch_ms - server_now_epoch)
overstay_ms       = max(0, server_now_epoch - end_epoch_ms)
```

**Re-synchronization triggers**:
- App brought to foreground (`onResume`).
- Network reconnection after disconnect.
- WebSocket reconnection.
- Explicit pull-to-refresh by user.
- 5-minute background polling interval (via `WorkManager`, honours Doze mode).

**Device reboot handling**: After reboot, `elapsedRealtime()` resets to zero. The app detects this because the stored monotonic anchor is greater than the new `elapsedRealtime()`. On this condition, the app immediately re-fetches `GET /api/parking/sessions/active` to re-establish the offset.

> [!CAUTION]
> **Never calculate final billing on the client**. The timer shown to the customer is an estimate for display purposes only. The authoritative billing calculation always runs on the server at checkout time using `actual_exit_time - actual_entry_time` from the database.

### 3.4 Dynamic Timer UI States

| State | Condition | Colour | Label |
|---|---|---|---|
| **Normal** | `remaining_ms > 15 min` | Emerald `#10B981` | Remaining time countdown |
| **Warning** | `remaining_ms ≤ 15 min` | Amber `#F59E0B` | "Session expires soon — prepare to exit" |
| **Grace Period** | `0 < overstay_ms ≤ grace_period * 60000` | Yellow `#EAB308` | "Within facility grace window — exit now" |
| **Overstay / Penalty** | `overstay_ms > grace_period * 60000` | Red `#EF4444` (pulsing) | "OVERSTAY: ₹X penalty accruing" |

The penalty amount shown in the UI is an **estimate** based on client-side timer math. The authoritative amount is always calculated by the backend at checkout.

---

## SECTION 4 — Corrected Payment Architecture

### 4.1 Two Separate, Traceable Payment Transactions

> [!IMPORTANT]
> The booking fee and the overstay penalty are **always separate payment transactions**. The booking fee is collected upfront at reservation confirmation. The overstay penalty (if any) is collected at checkout. The customer is never charged the original booking fee a second time.

**Correct accounting example from the prompt:**

| Item | Amount | When Collected | Gateway Order |
|---|---|---|---|
| Base Parking Booking (2 hrs @ ₹40/hr) | ₹100.00 | At reservation confirmation | `order_booking_XXXX` |
| Overstay Penalty (25 chargeable min, 2 intervals @ ₹20) | ₹40.00 | At checkout | `order_overstay_YYYY` |
| **Total Customer Cost** | **₹140.00** | Across two distinct transactions | — |
| **Outstanding at Checkout** | **₹40.00** | Only the penalty | `order_overstay_YYYY` |

The backend enforces this by:
1. Storing `base_amount` on the `Reservation` record (amount of the original booking payment).
2. Computing `overstay_penalty_fee` independently on the `ParkingSession` record at checkout.
3. Creating a new, independent `Payment` row with `payment_purpose = "OVERSTAY_PENALTY"` and a new Razorpay order for the penalty amount only.
4. Never referencing or debiting the original booking payment when collecting overstay.

### 4.2 Razorpay Integration Specification

#### A. Credentials & Configuration

| Credential | Location | Exposure |
|---|---|---|
| `RAZORPAY_KEY_ID` | Backend `.env` → passed as response body to client | Public — safe to expose to Android app and frontend |
| `RAZORPAY_KEY_SECRET` | Backend `.env` only | **Secret — never transmitted to client, never in APK, never in VITE_ vars** |
| `RAZORPAY_WEBHOOK_SECRET` | Backend `.env` only | **Secret — used only on server to verify inbound webhooks** |

New `.env` fields to add (documented here, not yet in source):
```env
RAZORPAY_KEY_ID=rzp_test_XXXXXXXXXXXXXXXX
RAZORPAY_KEY_SECRET=XXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXX
RAZORPAY_WEBHOOK_SECRET=XXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXX
RAZORPAY_MODE=test
```

**Test vs. Live Credentials**: During development and all pre-launch testing, use `rzp_test_*` credentials only. Live credentials (`rzp_live_*`) are used exclusively when the application is deployed to production with real customer traffic. Test mode supports all payment methods including simulated UPI success/failure without real money movement.

#### B. Server-Side Order Creation

The backend creates all payment orders. The client never contacts Razorpay directly to create an order.

```
POST /api/payments/initiate
Request Body:
{
  "reservation_id": 7,
  "payment_purpose": "INITIAL_RESERVATION"
}

Backend Actions:
1. Verify authenticated customer owns reservation_id.
2. Verify reservation status is PENDING_PAYMENT.
3. Calculate amount in paise (₹100 → 10000 paise).
4. Call: razorpay_client.order.create({
     "amount": 10000,
     "currency": "INR",
     "receipt": "RES-XXXXXXXX",
     "notes": {"reservation_id": 7, "user_id": 2}
   })
5. Store gateway_order_id on Reservation record.
6. Create Payment row: status=CREATED, gateway_order_id, amount, payment_purpose.
7. Return to client: { "order_id": "order_N12345678", "amount": 10000, 
                       "currency": "INR", "razorpay_key_id": "rzp_test_..." }
```

#### C. Android Payment SDK Integration

```kotlin
// Initialize Razorpay Checkout Activity
val checkout = Checkout()
checkout.setKeyID(razorpayKeyId) // Public key only — from server response

val options = JSONObject().apply {
    put("name", "ParkSmart")
    put("description", "Parking Reservation — ${reservationCode}")
    put("order_id", serverOrderId) // From /api/payments/initiate response
    put("amount", amountInPaise)   // From /api/payments/initiate response
    put("currency", "INR")
    put("prefill", JSONObject().apply {
        put("email", userEmail)
        put("contact", userPhone)
    })
    put("theme", JSONObject().apply { put("color", "#4F46E5") })
}

// Launch — Razorpay SDK handles UPI app chooser, Cards, NetBanking
checkout.open(activity, options)
```

After the checkout sheet completes, Razorpay calls the Activity's `onPaymentSuccess` or `onPaymentError`:

```kotlin
override fun onPaymentSuccess(razorpayPaymentId: String, paymentData: PaymentData?) {
    // Send ALL three fields to backend for server-side verification
    // Do NOT mark reservation as confirmed here
    viewModel.verifyPayment(
        razorpayPaymentId = razorpayPaymentId,
        razorpayOrderId = serverOrderId,         // Stored from initiate step
        razorpaySignature = paymentData?.signature ?: ""
    )
}

override fun onPaymentError(code: Int, response: String?, paymentData: PaymentData?) {
    // Handle gracefully — show retry option
    // Do NOT modify reservation state
    viewModel.handlePaymentFailure(code, response)
}
```

#### D. Server-Side Payment Signature Verification

```
POST /api/payments/verify
Request Body:
{
  "razorpay_payment_id": "pay_XXXXXXXXXXXXXXXX",
  "razorpay_order_id": "order_XXXXXXXXXXXXXXXX",
  "razorpay_signature": "HMAC_SHA256_HEX_STRING"
}

Backend Actions:
1. Retrieve Payment record by gateway_order_id.
2. Compute expected_signature:
   message = f"{razorpay_order_id}|{razorpay_payment_id}"
   expected = hmac.new(RAZORPAY_KEY_SECRET.encode(), message.encode(), hashlib.sha256).hexdigest()
3. Compare using hmac.compare_digest(expected, razorpay_signature)
   — Constant-time comparison prevents timing attacks.
4. If MATCH:
   - Update Payment: status=SUCCESS, gateway_payment_id=pay_XXXX, gateway_signature=...
   - Update Reservation: status=CONFIRMED
   - Generate and store qr_token (only now, not before payment)
   - Send confirmation notification to customer
   - Return HTTP 200 { "status": "CONFIRMED", "qr_token": "..." }
5. If MISMATCH:
   - Update Payment: status=FAILED
   - Log security incident to AuditLog
   - Return HTTP 400 { "detail": "Cryptographic signature verification failed" }
```

#### E. Webhook Verification (Raw Body Required)

> [!CAUTION]
> Razorpay webhooks must be verified against the **raw, unmodified request body bytes**. If FastAPI parses the body to JSON before verification, the signature will not match. The webhook endpoint must read raw bytes.

```python
@router.post("/api/payments/webhook")
async def razorpay_webhook(request: Request, db: Session = Depends(get_db)):
    # 1. Read raw body — do not parse JSON yet
    raw_body = await request.body()
    
    # 2. Extract signature header
    signature = request.headers.get("X-Razorpay-Signature", "")
    
    # 3. Compute HMAC using WEBHOOK_SECRET (not KEY_SECRET)
    expected = hmac.new(
        settings.RAZORPAY_WEBHOOK_SECRET.encode(),
        raw_body,
        hashlib.sha256
    ).hexdigest()
    
    if not hmac.compare_digest(expected, signature):
        raise HTTPException(status_code=400, detail="Invalid webhook signature")
    
    # 4. Parse body after verification
    event = json.loads(raw_body)
    event_id = event.get("id")
    
    # 5. Idempotency check
    existing = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
    if existing:
        return {"status": "already_processed"}  # Return 200 OK; do not reprocess
    
    # 6. Process event
    event_type = event.get("event")
    if event_type == "payment.captured":
        # Authoritative confirmation — update payment to SUCCESS
        # Synchronizes state in case /api/payments/verify was not called
        ...
    elif event_type == "payment.failed":
        ...
    elif event_type == "refund.processed":
        ...
    
    # 7. Record webhook event for idempotency
    db.add(PaymentWebhook(event_id=event_id, gateway="RAZORPAY",
                          event_type=event_type, payload=raw_body.decode(),
                          status="PROCESSED"))
    db.commit()
    return {"status": "ok"}
```

#### F. Duplicate Event Handling

A `payment_webhooks` table stores every processed `event_id`. Before processing any webhook event, the backend queries for the event ID. If found, return `HTTP 200 OK` immediately without any state changes. This prevents double-crediting caused by Razorpay's at-least-once delivery guarantee.

#### G. Payment Retries

A payment retry occurs when a previous payment attempt for the same order failed or was abandoned.

**Case 1 — Same Razorpay Order is still valid (not expired)**:
- The Android client can re-open the Razorpay checkout sheet with the same `order_id`.
- No backend changes needed for retry initiation.

**Case 2 — Order expired (Razorpay orders expire after a configured period)**:
- Customer taps "Retry Payment" in the app.
- App calls `POST /api/payments/initiate` again for the same `reservation_id`.
- Backend creates a new Razorpay order and returns the new `order_id`.
- Backend records the failed payment attempt, then creates a new `Payment` row in `CREATED` state.
- Old payment row marked `FAILED`.

#### H. Partial and Full Refunds

Refund eligibility and amounts are determined by the **configurable refund policy** (see Section 6). The backend issues refunds via:

```python
razorpay_client.payment.refund(gateway_payment_id, {"amount": refund_amount_in_paise})
```

The response includes a `refund_id`. The backend records this on the `Payment` row (`refund_id`, `refund_amount`, status → `REFUNDED`). Full webhook confirmation of the refund is received via `refund.processed` event.

#### I. Payment Reconciliation

At the end of each day, the admin dashboard (Section 7) will display a reconciliation report comparing:
- Total orders created (from `payments` table, `status=CREATED`).
- Total payments captured (from `payments` table, `status=SUCCESS`).
- Total refunds issued (from `payments` table, `status=REFUNDED`).
- Gateway-side totals (manual verification against Razorpay dashboard).
- Discrepancies flagged for manual review.

---

## SECTION 5 — Corrected Parking Session Lifecycle

### 5.1 All Events in Order

The following are the distinct events in a customer's parking session. Each is a separate, logged action. They must not be conflated.

```
EVENT 1: BOOKING_INITIATED
  Trigger:    Customer submits reservation form
  Backend:    Reservation created (status: PENDING_PAYMENT), Razorpay order created
  DB change:  Reservation.status = PENDING_PAYMENT, Payment.status = CREATED
  Gate:       No action

EVENT 2: BOOKING_PAYMENT_SUCCESS
  Trigger:    Razorpay webhook (payment.captured) OR /api/payments/verify succeeds
  Backend:    Signature verified, QR token generated
  DB change:  Reservation.status = CONFIRMED, Payment.status = SUCCESS, qr_token assigned
  Gate:       No action — customer does not arrive yet

EVENT 3: QR_SCAN_AT_ENTRY
  Trigger:    Entry gate QR scanner reads customer's FastPass QR code
  Backend:    /api/parking/check-in validates token, checks timing window (30 min early allowed)
  DB change:  Reservation.status = CHECKED_IN, ParkingSession created (status: ACTIVE)
              ParkingSession.actual_entry_time = datetime.now(timezone.utc)
  Gate:       Entry boom barrier signal is sent

EVENT 4: ACTUAL_VEHICLE_ENTRY
  Trigger:    Physical vehicle crosses the entry barrier threshold
  Hardware:   Barrier sensor confirms gate opened and vehicle passed
  Backend:    If sensor integration available: AuditLog.action = "BARRIER_VEHICLE_PASSED_ENTRY"
  Note:       In the absence of physical sensors, actual_entry_time from EVENT 3 is used as proxy.
              The plan documentation must clearly label this as SIMULATED when hardware is not present.

EVENT 5: CHECKOUT_REQUESTED
  Trigger:    Customer taps "Check Out" in app, or admin initiates checkout
  Backend:    /api/parking/check-out calculates billing (base + overstay)
  DB change:  ParkingSession.checkout_payment_status = PENDING (if overstay), or NOT_REQUIRED
  Gate:       No action yet — gate remains locked

EVENT 6: OVERSTAY_PAYMENT_COMPLETED (conditional — only if overstay penalty > ₹0)
  Trigger:    Customer pays overstay via Razorpay (new order, new payment transaction)
  Backend:    /api/payments/verify verifies signature; Payment created with purpose=OVERSTAY_PENALTY
  DB change:  ParkingSession.checkout_payment_status = PAID, ParkingSession.overstay_penalty_fee set
              New Payment row (separate from booking payment) marked SUCCESS
  Gate:       No action yet — verification pending

EVENT 7: EXIT_BARRIER_AUTHORIZED
  Trigger:    Backend authorizes exit (payment verified, or no overstay due)
  Backend:    ParkingSession.exit_barrier_status = AUTHORIZED
              10-minute Exit Egress Window begins (session remains ACTIVE during this window)
  Gate:       Exit boom barrier signal is sent

EVENT 8: ACTUAL_VEHICLE_EXIT
  Trigger:    Physical vehicle crosses the exit barrier threshold
  Hardware:   Exit gate sensor confirms vehicle passed
  Backend:    POST /api/parking/sessions/{id}/exit-confirmed (new proposed endpoint)
              ParkingSession.actual_exit_time = datetime.now(timezone.utc)
              ParkingSession.status = COMPLETED
  Note:       actual_exit_time is set by this hardware event, NOT by EVENT 6 (payment success).
              In the absence of physical hardware, the app triggers a manual "Exit Confirmed" action,
              and the endpoint sets actual_exit_time. This must be labelled SIMULATED.

EVENT 9: SESSION_COMPLETED
  Trigger:    actual_exit_time is recorded
  Backend:    Receipt generated and stored; customer notification sent
  DB change:  ParkingSession.status = COMPLETED, ParkingSession.payment_status = PAID
              AuditLog.action = "SESSION_COMPLETED"
  Gate:       No further action
```

### 5.2 Hardware Availability Labelling

> [!WARNING]
> ParkSmart v1 does not include physical boom barrier hardware or gate sensors. All entry/exit barrier events are **simulated** in the current implementation.
>
> When hardware is absent, the following proxies are used and must be clearly disclosed to evaluators:
> - `actual_entry_time` = server timestamp at `/api/parking/check-in` (QR scan time).
> - `actual_exit_time` = server timestamp when customer confirms exit in the app.
> - Barrier "OPEN" signals = logged to `AuditLog` only; no physical relay is triggered.

---

## SECTION 6 — Corrected Overstay Penalty Engine

### 6.1 Per-Facility Configurable Policy

Every mall configures its own independent penalty policy. No default rate is hardcoded in business logic code. All policy values are read exclusively from the `malls` table at runtime.

**New mall configuration fields** (requires database migration):

| Column | Type | Default | Description |
|---|---|---|---|
| `grace_period_minutes` | `INTEGER NOT NULL DEFAULT 15` | 15 | Buffer after booked end time; no penalty within this window |
| `overstay_penalty_rate` | `FLOAT NOT NULL DEFAULT 30.0` | 30.0 | Penalty in ₹ per started billing interval |
| `overstay_interval_minutes` | `INTEGER NOT NULL DEFAULT 15` | 15 | Duration of each billing block |
| `currency` | `VARCHAR(10) NOT NULL DEFAULT 'INR'` | INR | ISO 4217 currency code |

> [!NOTE]
> The defaults shown above are starting values only. Each facility administrator must review and explicitly configure these values via the Pricing Configuration admin panel before the system goes live.

### 6.2 Mathematical Specification

Let all timestamps be in UTC seconds (Unix epoch).

| Symbol | Meaning |
|---|---|
| $T_{\text{exit}}$ | `ParkingSession.actual_exit_time` (authoritative server timestamp) |
| $T_{\text{end}}$ | `Reservation.end_time` stored at booking time |
| $G$ | `Mall.grace_period_minutes` × 60 (seconds) |
| $I$ | `Mall.overstay_interval_minutes` × 60 (seconds) |
| $R$ | `Mall.overstay_penalty_rate` (₹ per interval) |

$$\Delta_{\text{raw}} = T_{\text{exit}} - T_{\text{end}} \quad \text{(seconds)}$$

$$M_{\text{chargeable}} = \begin{cases} 0 & \text{if } \Delta_{\text{raw}} \le G \\ \Delta_{\text{raw}} - G & \text{if } \Delta_{\text{raw}} > G \end{cases}$$

$$N_{\text{intervals}} = \begin{cases} 0 & \text{if } M_{\text{chargeable}} = 0 \\ \left\lceil \frac{M_{\text{chargeable}}}{I} \right\rceil & \text{if } M_{\text{chargeable}} > 0 \end{cases}$$

$$P_{\text{penalty}} = N_{\text{intervals}} \times R$$

### 6.3 Rounding Rules

- All intermediate calculations use full-precision floating point.
- Final monetary amounts are rounded to 2 decimal places using **round half-up** (`decimal.ROUND_HALF_UP`) for consistency with standard Indian financial practice.
- Paise conversion for Razorpay: `amount_paise = int(round(amount_rupees * 100))`.

### 6.4 Boundary Conditions

| Condition | Handling |
|---|---|
| `actual_exit_time < booked_end_time` | No overstay. `overstay_penalty_fee = 0.0`. Barrier authorized immediately. |
| `actual_exit_time == booked_end_time` | No overstay. `Δ_raw = 0`. |
| `0 < Δ_raw ≤ G` | Within grace period. No penalty. |
| `Δ_raw = G + 1 second` | Grace period just exceeded. 1 chargeable second. `ceil(1/I) = 1 interval`. First interval penalty applies. |
| `overstay_interval_minutes = 0` | Invalid configuration. Backend must reject this value with a validation error. |

### 6.5 Timezone Handling

All timestamps stored in the database are **UTC (timezone-aware)**. The backend computes all penalties in UTC. The Android application and admin dashboard display times converted to the local mall timezone (or IST for all current facilities: `Asia/Kolkata`, UTC+5:30) for user-facing display only. Conversion is presentation-layer only; no billing calculation uses local time.

### 6.6 Pricing Policy Disclosure Before Booking

Before the customer confirms a reservation and initiates payment, the booking confirmation screen must display:

```
Pricing Summary
───────────────────────────────
Parking Rate:   ₹40.00 / hour
Booked Duration: 2 hours
Booking Fee:    ₹80.00

Overstay Policy (Forum Mall):
  Grace Period: 15 minutes (free)
  Penalty Rate: ₹30.00 per 15-min interval
  Example: 1hr overstay beyond grace = ₹120.00 penalty

By proceeding, you agree to these rates.
───────────────────────────────
[Cancel]        [Pay ₹80.00]
```

This disclosure is mandatory. Penalty rates are fetched live from the backend at booking time.

---

## SECTION 7 — Corrected Refund Policy

> [!WARNING]
> **The specific 100% / 50% / 0% refund tiers proposed in Version 2.0 of this plan are NOT approved business rules.** They are illustrative proposals only.

The refund policy is a **configurable per-facility business decision** that must be:
1. Defined and approved by the facility administrator.
2. Stored in a configuration table (or as mall-level fields).
3. Disclosed to the customer before payment on the booking confirmation screen.
4. Applied deterministically by the backend at cancellation time.

**Proposed configurable refund tiers** (requires admin approval before implementation):

| Config Field | Default | Description |
|---|---|---|
| `full_refund_cutoff_minutes` | 60 | Minutes before `start_time` for 100% refund |
| `partial_refund_cutoff_minutes` | 15 | Minutes before `start_time` for partial refund |
| `partial_refund_percentage` | 50.0 | Percentage of booking fee returned in partial case |

**Disclosure requirement**: The refund policy must be presented to the customer on the booking confirmation screen before payment, in plain language:

```
Cancellation Policy:
  > 60 min before start:  Full refund
  15–60 min before start: 50% refund
  < 15 min before start:  No refund
  After check-in:         No refund
```

Refund percentage values are configurable by the administrator. The customer must accept the disclosed policy before payment proceeds.

---

## SECTION 8 — Database Schema Enhancements

The following changes augment the existing `entities.py` without removing or renaming any current columns.

### 8.1 `malls` Table Additions
```python
grace_period_minutes = Column(Integer, default=15, nullable=False)
overstay_penalty_rate = Column(Float, default=30.0, nullable=False)
overstay_interval_minutes = Column(Integer, default=15, nullable=False)
currency = Column(String(10), default="INR", nullable=False)
full_refund_cutoff_minutes = Column(Integer, default=60, nullable=False)
partial_refund_cutoff_minutes = Column(Integer, default=15, nullable=False)
partial_refund_percentage = Column(Float, default=50.0, nullable=False)
```

### 8.2 `reservations` Table Additions & Status Change
```python
# Status enum gains PENDING_PAYMENT
# Existing status values: PENDING, CONFIRMED, CHECKED_IN, COMPLETED, CANCELLED, EXPIRED
# New value: PENDING_PAYMENT (reservation exists but payment not yet collected)

gateway_order_id = Column(String(100), unique=True, index=True, nullable=True)
payment_status = Column(String(50), default="PENDING", index=True, nullable=False)
# payment_status values: PENDING, SUCCESS, FAILED, REFUNDED
cancellation_reason = Column(String(255), nullable=True)
refund_amount = Column(Float, default=0.0, nullable=False)
```

> [!NOTE]
> `total_amount` already exists on `Reservation` and continues as the booking amount. It is not reused for overstay.

### 8.3 `parking_sessions` Table Additions
```python
scheduled_start_time = Column(DateTime(timezone=True), nullable=True)
scheduled_end_time = Column(DateTime(timezone=True), nullable=True)
# actual_entry_time: use existing entry_time (already UTC-stamped at check-in)
# actual_exit_time: use existing exit_time

overstay_raw_minutes = Column(Integer, default=0, nullable=False)
grace_period_applied_minutes = Column(Integer, default=0, nullable=False)
chargeable_overstay_minutes = Column(Integer, default=0, nullable=False)
overstay_penalty_fee = Column(Float, default=0.0, nullable=False)
# total_fee already exists — augmented to = base_parking_fee (already paid) + 0
# (overstay is a separate payment; total_fee reflects the session's base duration cost)

checkout_payment_status = Column(String(50), default="NOT_REQUIRED", nullable=False)
# NOT_REQUIRED (no overstay), PENDING, PAID, FAILED

exit_barrier_status = Column(String(50), default="LOCKED", nullable=False)
# LOCKED, AUTHORIZED, OPENED, SIMULATED_OPENED
```

### 8.4 `payments` Table (Complete Replacement Schema)
The existing `payments` table is minimal and tightly coupled to `session_id`. It must be generalized to handle both booking and overstay payments, and to carry full gateway audit fields.

```python
class Payment(Base):
    __tablename__ = "payments"

    id = Column(Integer, primary_key=True, index=True)

    # Internal traceability
    payment_reference = Column(String(100), unique=True, index=True, nullable=False)
    payment_purpose = Column(String(50), nullable=False)  # INITIAL_RESERVATION, OVERSTAY_PENALTY

    # Relations (reservation OR session — depends on purpose)
    user_id = Column(Integer, ForeignKey("users.id", ondelete="CASCADE"), nullable=False, index=True)
    reservation_id = Column(Integer, ForeignKey("reservations.id", ondelete="SET NULL"), nullable=True, index=True)
    session_id = Column(Integer, ForeignKey("parking_sessions.id", ondelete="SET NULL"), nullable=True, index=True)

    # Gateway fields
    gateway = Column(String(50), default="RAZORPAY", nullable=False)
    gateway_order_id = Column(String(100), index=True, nullable=False)
    gateway_payment_id = Column(String(100), unique=True, index=True, nullable=True)
    gateway_signature = Column(String(512), nullable=True)

    # Amount
    amount = Column(Float, nullable=False)
    currency = Column(String(10), default="INR", nullable=False)
    payment_method = Column(String(50), nullable=True)  # UPI, CARD, NETBANKING

    # State machine
    status = Column(String(50), default="CREATED", index=True, nullable=False)
    # CREATED → PENDING → SUCCESS → REFUNDED
    # CREATED → PENDING → FAILED

    # Refund tracking
    refund_id = Column(String(100), nullable=True, index=True)
    refund_amount = Column(Float, default=0.0)

    # Timestamps
    created_at = Column(DateTime(timezone=True), default=lambda: datetime.now(timezone.utc))
    updated_at = Column(DateTime(timezone=True), default=lambda: datetime.now(timezone.utc),
                        onupdate=lambda: datetime.now(timezone.utc))
```

### 8.5 New `payment_webhooks` Table
```python
class PaymentWebhook(Base):
    __tablename__ = "payment_webhooks"

    event_id = Column(String(100), primary_key=True)   # Razorpay event UUID
    gateway = Column(String(50), default="RAZORPAY", nullable=False)
    event_type = Column(String(100), nullable=False)   # payment.captured, refund.processed, etc.
    payload = Column(Text, nullable=False)             # Raw JSON string
    processed_at = Column(DateTime(timezone=True), default=lambda: datetime.now(timezone.utc))
    status = Column(String(50), default="PROCESSED")   # PROCESSED, IGNORED, ERROR
```

---

## SECTION 9 — Administrative Desktop Dashboard Requirements

### 9.1 New Admin Views (Phase 2 Additions)

#### `/admin/pricing` — Tariff Configuration
- Facility selector.
- Editable fields: Base Hourly Rate, Grace Period, Overstay Interval, Overstay Rate, Refund Tiers.
- Save action requires ADMIN role, logs change to `audit_logs`.

#### `/admin/sessions` — Active & Overdue Radar
- Real-time table (WebSocket-updated) showing all active sessions.
- Columns: Session Code, Customer Name, Vehicle Plate, Slot, Entry Time, Booked End, Overstay Duration (live), Accrued Penalty (live), Status.
- Colour coding: Normal (green), Grace (yellow), Overdue (pulsing red).
- Actions: "Send Alert Notification to Driver", "Manual Gate Release" (with mandatory justification field).

#### `/admin/payments` — Payment Ledger
- Filterable by: Date range, Payment Purpose, Status.
- Columns: Reference, Customer, Booking/Penalty, Gateway Order ID, Razorpay Payment ID, Method, Amount, Status.
- Refund action: Visible only for `SUCCESS` payments within refund policy window.

---

## SECTION 10 — Security & Testing Plan

### 10.1 Test Suite (15 Mandatory Scenarios)

| ID | Scenario | Pass Criteria |
|---|---|---|
| T-01 | Successful UPI Payment (Razorpay test mode) | Reservation confirmed, QR issued, `Payment.status = SUCCESS` |
| T-02 | Payment failure (insufficient funds simulation) | Reservation remains `PENDING_PAYMENT`, QR not issued, slot released after order expiry |
| T-03 | Duplicate webhook (same event_id sent 3×) | First processed; events 2 and 3 return 200 without DB changes |
| T-04 | Invalid webhook signature | HTTP 400 returned, security incident logged to `audit_logs` |
| T-05 | Payment retry after failure | New Razorpay order created; old payment record marked FAILED; new payment succeeds |
| T-06 | Zero client-trust: booking only after payment | `POST /api/reservations` with status `PENDING_PAYMENT` → QR endpoint returns 403 until payment verified |
| T-07 | Timer resilience after app kill and reboot | App restores exact elapsed and remaining time from `GET /api/parking/sessions/active`; uses elapsedRealtime monotonic offset |
| T-08 | Checkout within grace period | Grace = 15 min; checkout at +10 min overstay → Penalty = ₹0.00 → barrier authorized immediately |
| T-09 | Overstay calculation verification | Use prompt example values; backend returns exactly ₹40.00 penalty |
| T-10 | Checkout without overstay | Checkout 15 min early → no penalty → barrier authorized, session completed |
| T-11 | Checkout with overstay payment flow | Penalty calculated → new Razorpay order → payment verified → barrier authorized → `actual_exit_time` set at exit confirmation only |
| T-12 | Concurrent checkout attempts | Row-level lock prevents double payment order creation; one succeeds, one returns 409 |
| T-13 | Payment failure at barrier | Session remains ACTIVE, barrier remains LOCKED, customer shown retry option |
| T-14 | Client tariff tampering rejected | POST with `{"penalty_rate": 0}` ignored; server reads from `malls.overstay_penalty_rate` only |
| T-15 | Client self-confirmation rejected | POST `{"payment_status": "SUCCESS"}` to any checkout route → 400/403; payment state only changed by verified webhook or HMAC verify endpoint |

---

## SECTION 11 — Remaining Dependencies Before Implementation

### Security Dependencies
- [ ] Generate and store `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET` in `.env`.
- [ ] Configure Razorpay Webhook URL in dashboard: `POST /api/payments/webhook`.
- [ ] Rotate `SECRET_KEY` from development placeholder before any production deployment.
- [ ] Enable NTP synchronization on the deployment server.

### Hardware Dependencies
- [ ] Physical entry and exit boom barriers with relay interfaces (Phase 2+).
- [ ] Fixed optical QR scanner terminals at entry and exit lanes.
- [ ] Exit sensor for authoritative `ACTUAL_VEHICLE_EXIT` event.
- [ ] Until hardware is available: all barrier events are simulated and labelled as `SIMULATED` in audit logs.

---

## SECTION 12 — Architecture Classification Matrix

### Already Implemented (Verified in Source Code)
1. Customer and admin role separation (`AdminProtectedRoute`, `get_current_active_admin`).
2. Multi-user real-time WebSocket synchronisation.
3. QR token generation and check-in validation (`parking_service.py`).
4. Existing active session endpoint: `GET /api/parking/sessions/active`.
5. Base reservation creation, conflict detection, and cancellation.
6. YOLOv8 slot occupancy detection and synthetic CCTV stream.
7. Admin dashboard statistics, analytics, and audit logs.

### Requires Backend Changes
1. Database schema migration (Alembic): all fields in Section 8.
2. `GET /api/parking/sessions/active` extended response schema.
3. New routes in Section 2.3 (payments, admin sessions, pricing).
4. Razorpay order creation service.
5. HMAC payment signature verification.
6. Raw-body webhook handler with idempotency.
7. Overstay penalty calculation engine.
8. Two-phase checkout (bill calculation + payment + barrier authorization).
9. Actual exit confirmation endpoint.
10. Pricing and refund policy configuration endpoints.

### Requires Android Development
1. Kotlin + Jetpack Compose project (pending team approval of Section 1).
2. Razorpay Android SDK integration with UPI Intent.
3. Monotonic-clock resilient timer (`SystemClock.elapsedRealtime()`).
4. Active session hydration from `GET /api/parking/sessions/active`.
5. Pre-exit itemized bill screen.
6. Dynamic QR FastPass full-screen display.
7. Overstay warning and penalty display.
8. Payment retry flow.

### Requires Payment Gateway Configuration
1. Razorpay test account and sandbox credentials.
2. Webhook URL registration and secret configuration.
3. Test payment method simulation (UPI, Card failure scenarios).

### Requires Physical Gate Hardware
1. Entry and exit boom barriers with relay actuators.
2. Optical QR scanner terminals at gate lanes.
3. Exit sensor or pressure loop for authoritative vehicle-passed confirmation.

### Future Enhancements
1. ANPR — Automatic Number Plate Recognition for ticketless entry.
2. EV charging metered billing on unified receipt.
3. Indoor BLE beacon navigation to reserved bay.
4. FASTag RFID automated toll deductions at exit.

---

> [!IMPORTANT]
> **Implementation is NOT approved.** This document is the revised architectural specification for ParkSmart Phase 2.
>
> No source files have been modified. No packages have been installed. Implementation begins only upon explicit approval from the project lead.
