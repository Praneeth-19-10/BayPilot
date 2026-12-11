"""
ParkSmart Payment Gateway & Webhook Infrastructure (Phase 2 - Step 6A).

Secure receiver for Razorpay payment gateway webhooks.
Enforces HMAC-SHA256 raw-body signature verification, event idempotency via unique event_id,
and comprehensive audit logging without requiring JWT user authentication.
"""

import hmac
import hashlib
import json
import logging
import uuid
from datetime import datetime, timezone, timedelta
from decimal import Decimal
from typing import Dict, Any, List, Optional

from fastapi import APIRouter, Depends, HTTPException, Request, status
from sqlalchemy.orm import Session
from sqlalchemy.exc import IntegrityError

from backend.app.database.session import get_db, immediate_transaction
from backend.app.core.config import settings
from backend.app.core.dependencies import get_current_user
from backend.app.models.entities import (
    User, Reservation, Payment, PaymentWebhook, AuditLog,
    ReservationStatus, Notification
)
from backend.app.schemas.schemas import (
    PaymentInitiateRequest, PaymentInitiateResponse,
    PaymentVerifyRequest, PaymentVerifyResponse,
    PaymentHistoryItem, PaymentHistoryResponse
)
from backend.app.services.payment_service import (
    razorpay_service, rupees_to_paise, paise_to_rupees,
    process_webhook_event, recover_pending_webhooks, recover_stuck_payment_attempts
)
from backend.app.services.qr_service import generate_secure_qr_token

logger = logging.getLogger("parksmart.payments")

router = APIRouter(prefix="/api/payments", tags=["Payments"])

class WebhookStatus:
    """Accurate status semantics for webhook lifecycle (Step 6A & future Step 7)."""
    RECEIVED = "RECEIVED"      # Supported event authenticated and stored, awaiting business processing
    IGNORED = "IGNORED"        # Authenticated but unsupported event safely stored
    PROCESSED = "PROCESSED"    # Reserved for future Step 7 when business processing is complete
    ERROR = "ERROR"            # Used only when an actual processing failure occurs

# Set of event types recognized by ParkSmart Phase 2 lifecycle
RECOGNIZED_EVENTS = {
    "payment.captured",
    "payment.failed",
    "refund.processed",
}


@router.post("/webhook")
async def razorpay_webhook(
    request: Request,
    db: Session = Depends(get_db)
) -> Dict[str, Any]:
    """
    Authoritative webhook receiver for Razorpay asynchronous events.

    Security & Invariant Rules:
    1. Public endpoint (no JWT dependency) authenticated via HMAC-SHA256 signature header.
    2. Raw request body bytes are consumed before any JSON parsing.
    3. Fail-closed secret verification: rejects missing server secret.
    4. HMAC verification compares against RAZORPAY_WEBHOOK_SECRET using constant-time comparison.
    5. Supported events stored as RECEIVED (not PROCESSED); unrecognized stored as IGNORED.
    6. Duplicate event_id deliveries are safely deduplicated without reprocessing.
    7. Never logs or exposes webhook secrets.
    """
    # 1. Read raw body bytes before any parsing
    raw_body = await request.body()
    if not raw_body:
        audit = AuditLog(
            action="WEBHOOK_PAYLOAD_EMPTY",
            entity_type="PaymentWebhook",
            details="Rejected webhook: empty request body"
        )
        db.add(audit)
        db.commit()
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Empty webhook request body"
        )

    # 2. Extract X-Razorpay-Signature header
    signature = request.headers.get("X-Razorpay-Signature", "").strip()
    if not signature:
        audit = AuditLog(
            action="WEBHOOK_SIGNATURE_MISSING",
            entity_type="PaymentWebhook",
            details="Rejected webhook: X-Razorpay-Signature header is missing"
        )
        db.add(audit)
        db.commit()
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Missing X-Razorpay-Signature header"
        )

    # 3. Retrieve server secret fail-closed (never logs the secret)
    secret_str = (settings.RAZORPAY_WEBHOOK_SECRET or "").strip()
    if not secret_str:
        logger.error("Razorpay webhook endpoint invoked, but RAZORPAY_WEBHOOK_SECRET is unconfigured.")
        raise HTTPException(
            status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
            detail="Server payment webhook secret is not configured"
        )

    # 4. Compute expected HMAC-SHA256 signature using RAZORPAY_WEBHOOK_SECRET
    secret = secret_str.encode("utf-8")
    expected_signature = hmac.new(secret, raw_body, hashlib.sha256).hexdigest()

    # 5. Constant-time signature comparison to prevent timing attacks
    if not hmac.compare_digest(expected_signature, signature):
        audit = AuditLog(
            action="WEBHOOK_SIGNATURE_MISMATCH",
            entity_type="PaymentWebhook",
            details="Rejected webhook: cryptographic HMAC signature verification failed"
        )
        db.add(audit)
        db.commit()
        logger.warning("Razorpay webhook signature verification failed.")
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Invalid webhook signature"
        )

    # 6. Parse JSON payload only after successful cryptographic verification
    try:
        event = json.loads(raw_body.decode("utf-8"))
    except (json.JSONDecodeError, UnicodeDecodeError) as e:
        audit = AuditLog(
            action="WEBHOOK_PAYLOAD_INVALID_JSON",
            entity_type="PaymentWebhook",
            details=f"Rejected webhook: malformed JSON payload ({str(e)})"
        )
        db.add(audit)
        db.commit()
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Malformed JSON payload"
        )

    # 7. Validate essential event envelope fields
    event_id = event.get("id")
    event_type = event.get("event")
    if not event_id or not event_type:
        audit = AuditLog(
            action="WEBHOOK_PAYLOAD_MISSING_FIELDS",
            entity_type="PaymentWebhook",
            details="Rejected webhook: missing event id or event type in payload"
        )
        db.add(audit)
        db.commit()
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Missing event id or event type"
        )

    # 8. Idempotency Check (Application Layer)
    existing = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
    if existing:
        audit = AuditLog(
            action="WEBHOOK_DUPLICATE_IGNORED",
            entity_type="PaymentWebhook",
            entity_id=event_id,
            details=f"Duplicate event {event_id} ({event_type}) ignored; existing status={existing.status}"
        )
        db.add(audit)
        db.commit()
        logger.info(f"Duplicate webhook event {event_id} ignored (already {existing.status}).")
        return {
            "status": "already_processed",
            "event_id": event_id,
            "event_type": event_type,
            "processing_status": existing.status
        }

    # 9. Event Classification & Ingestion (Step 6A semantics: RECEIVED or IGNORED)
    now = datetime.now(timezone.utc)
    if event_type in RECOGNIZED_EVENTS:
        processing_status = WebhookStatus.RECEIVED
        audit_action = "WEBHOOK_RECEIVED"
    else:
        processing_status = WebhookStatus.IGNORED
        audit_action = "WEBHOOK_IGNORED"

    webhook_record = PaymentWebhook(
        event_id=event_id,
        gateway="RAZORPAY",
        event_type=event_type,
        payload=raw_body.decode("utf-8", errors="replace"),
        status=processing_status,
        received_at=now,
        processed_at=None,  # Reserved for Step 7 when business processing actually executes
        error_message=None
    )
    db.add(webhook_record)

    # Audit log recording successful ingestion
    audit = AuditLog(
        action=audit_action,
        entity_type="PaymentWebhook",
        entity_id=event_id,
        details=f"Webhook event {event_type} stored with status {processing_status}"
    )
    db.add(audit)

    # 10. Atomic Persistence with Database Uniqueness Constraint Guard (Concurrency Safe)
    try:
        db.commit()
    except IntegrityError:
        # Race condition: a concurrent delivery of the same event_id was committed first
        db.rollback()
        logger.info(f"Concurrent duplicate webhook {event_id} caught by uniqueness constraint.")
        return {
            "status": "already_processed",
            "event_id": event_id,
            "event_type": event_type
        }
    except Exception as e:
        db.rollback()
        logger.error(f"Failed to persist webhook event {event_id}: {e}", exc_info=True)
        # Attempt to record failure in audit log
        try:
            fail_audit = AuditLog(
                action="WEBHOOK_PROCESSING_FAILED",
                entity_type="PaymentWebhook",
                entity_id=event_id,
                details=f"Database transaction failure: {str(e)[:200]}"
            )
            db.add(fail_audit)
            db.commit()
        except Exception:
            db.rollback()
        raise HTTPException(
            status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
            detail="Failed to record webhook event"
        )

    # Trigger business processing only after durable receipt has committed
    if processing_status == WebhookStatus.RECEIVED:
        if event.get("payload", {}).get("payment", {}).get("entity"):
            try:
                process_webhook_event(event_id, db)
            except Exception as proc_exc:
                logger.error(f"Error executing business processing for webhook {event_id}: {proc_exc}", exc_info=True)

    return {
        "status": "ok",
        "event_id": event_id,
        "event_type": event_type,
        "processing_status": processing_status
    }


@router.post("/recovery/webhooks")
def trigger_webhook_recovery(
    max_retries: int = 5,
    db: Session = Depends(get_db)
):
    """Trigger background/restart recovery of eligible unfinalized webhooks (Checkpoint 3)."""
    return recover_pending_webhooks(db, max_retries=max_retries)


@router.post("/recovery/stuck-payments")
def trigger_stuck_payment_recovery(
    stale_minutes: int = 5,
    db: Session = Depends(get_db)
):
    """Trigger recovery of abandoned INITIATING or UNRESOLVED_TIMEOUT payments (Checkpoint 3)."""
    return recover_stuck_payment_attempts(db, stale_minutes=stale_minutes)


# =====================================================================
# Customer Payment Initiation & Verification Endpoints (Checkpoint 2)
# =====================================================================

@router.post("/initiate", response_model=PaymentInitiateResponse)
def initiate_payment(
    data: PaymentInitiateRequest,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    """
    Creates a server-side Razorpay order and initializes an INITIAL_RESERVATION Payment record.
    Never trusts client-supplied payment amount (calculated authoritatively on backend).
    Enforces ownership, expiry window, and prevents multiple active payment orders using
    durable local claim serialization.
    """
    reservation = db.query(Reservation).filter(Reservation.id == data.reservation_id).first()
    if not reservation:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Reservation not found")

    if reservation.user_id != current_user.id:
        audit = AuditLog(
            user_id=current_user.id,
            action="PAYMENT_INITIATE_FORBIDDEN",
            entity_type="Reservation",
            entity_id=reservation.reservation_code,
            details=f"User {current_user.id} attempted to initiate payment for reservation {reservation.id} owned by {reservation.user_id}"
        )
        db.add(audit)
        db.commit()
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Access denied: reservation does not belong to you")

    if reservation.status == ReservationStatus.CONFIRMED.value and (reservation.payment_status or "").upper() == "PAID":
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Reservation is already confirmed and paid")

    if reservation.status in [ReservationStatus.CANCELLED.value, ReservationStatus.EXPIRED.value]:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=f"Cannot initiate payment for {reservation.status.lower()} reservation")

    now = datetime.now(timezone.utc)
    res_created = reservation.created_at.replace(tzinfo=timezone.utc) if reservation.created_at.tzinfo is None else reservation.created_at
    expires_at = res_created + timedelta(minutes=settings.RESERVATION_PAYMENT_WINDOW_MINUTES)
    if now > expires_at:
        with immediate_transaction(db):
            reservation.status = ReservationStatus.EXPIRED.value
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Reservation has expired. Please create a new booking.")

    # Calculate authoritative amount in paise and rupees
    amount_dec = Decimal(str(reservation.total_amount))
    if amount_dec <= 0:
        rate = Decimal(str(reservation.slot.floor.mall.base_hourly_rate if reservation.slot and reservation.slot.floor and reservation.slot.floor.mall else 40.0))
        hours = Decimal(str(max(1, (reservation.end_time - reservation.start_time).total_seconds() / 3600.0)))
        amount_dec = round(rate * hours, 2)
        reservation.total_amount = float(amount_dec)

    amount_paise = rupees_to_paise(amount_dec)
    amount_rupees = paise_to_rupees(amount_paise)

    # 1. Serialized Payment Claim in SQLite
    # Lock acquisition to evaluate existing payment records and claim initiating slot
    early_response = None
    early_error = None
    pay_ref = None

    with immediate_transaction(db):
        existing_payment = db.query(Payment).filter(
            Payment.reservation_id == reservation.id,
            Payment.payment_purpose == data.payment_purpose,
            Payment.status.in_(["INITIATING", "PENDING", "CREATED", "UNRESOLVED_TIMEOUT"])
        ).first()

        if existing_payment:
            if existing_payment.status in ["PENDING", "CREATED"] and existing_payment.gateway_order_id:
                # Active order already exists on Razorpay - reuse it idempotently!
                early_response = PaymentInitiateResponse(
                    order_id=existing_payment.gateway_order_id,
                    amount_paise=amount_paise,
                    amount_rupees=amount_rupees,
                    currency=existing_payment.currency or "INR",
                    razorpay_key_id=settings.RAZORPAY_KEY_ID,
                    reservation_id=reservation.id,
                    reservation_code=reservation.reservation_code,
                    expires_at=expires_at,
                    payment_reference=existing_payment.payment_reference
                )
            elif existing_payment.status == "UNRESOLVED_TIMEOUT":
                early_error = (
                    status.HTTP_409_CONFLICT,
                    "Previous payment initiation timed out with uncertain gateway outcome. Requires reconciliation before new orders can be created."
                )
            elif existing_payment.status == "INITIATING":
                # Another concurrent request is currently in flight creating the order
                early_error = (
                    status.HTTP_409_CONFLICT,
                    "Payment initiation is already in progress for this reservation. Please retry shortly."
                )
        else:
            # Create a durable local attempt claim before calling Razorpay
            pay_ref = f"PAY-{reservation.reservation_code}-{uuid.uuid4().hex[:6].upper()}"
            txn_ref = f"TXN-{uuid.uuid4().hex[:12].upper()}"
            payment_claim = Payment(
                reservation_id=reservation.id,
                user_id=current_user.id,
                amount=float(amount_rupees),
                currency="INR",
                payment_method="RAZORPAY",
                transaction_reference=txn_ref,
                status="INITIATING",
                payment_time=None,
                payment_reference=pay_ref,
                payment_purpose=data.payment_purpose,
                gateway="RAZORPAY",
                gateway_order_id=None,
                metadata_json=json.dumps({"receipt": reservation.reservation_code, "amount_paise": amount_paise})
            )
            db.add(payment_claim)
            reservation.status = "PENDING_PAYMENT"
            reservation.payment_status = "PENDING"
            if not reservation.qr_token or not reservation.qr_token.startswith("UNPAID_"):
                reservation.qr_token = f"UNPAID_{uuid.uuid4()}"

    if early_response:
        return early_response
    if early_error:
        code, msg = early_error
        raise HTTPException(status_code=code, detail=msg)

    # 2. External HTTP call to Razorpay (LOCK-FREE, outside SQLite write lock)
    order_data = None
    call_error = None
    try:
        order_data = razorpay_service.create_order(
            amount_paise=amount_paise,
            currency="INR",
            receipt=reservation.reservation_code,
            notes={"reservation_id": reservation.id, "user_id": current_user.id, "payment_reference": pay_ref}
        )
    except HTTPException as exc:
        call_error = exc

    # 3. Update payment attempt claim state in SQLite under short transaction
    with immediate_transaction(db):
        p = db.query(Payment).filter(Payment.payment_reference == pay_ref).first()
        res = db.query(Reservation).filter(Reservation.id == reservation.id).first()

        if call_error:
            if call_error.status_code == status.HTTP_504_GATEWAY_TIMEOUT:
                # Uncertain gateway outcome: record as UNRESOLVED_TIMEOUT
                if p:
                    p.status = "UNRESOLVED_TIMEOUT"
                    p.failure_reason = "Order creation timed out; outcome uncertain; requires reconciliation"
                audit = AuditLog(
                    user_id=current_user.id,
                    action="PAYMENT_INITIATE_TIMEOUT",
                    entity_type="Payment",
                    entity_id=pay_ref,
                    details="Payment gateway timed out during order creation; marked UNRESOLVED_TIMEOUT"
                )
                db.add(audit)
            else:
                # Definite failure / rejection: record as FAILED
                if p:
                    p.status = "FAILED"
                    p.failure_reason = str(call_error.detail)
                audit = AuditLog(
                    user_id=current_user.id,
                    action="PAYMENT_INITIATE_FAILED",
                    entity_type="Payment",
                    entity_id=pay_ref,
                    details=f"Payment order creation failed: {call_error.detail}"
                )
                db.add(audit)
        else:
            # Successful order creation
            order_id = order_data["id"]
            if p:
                p.status = "PENDING"
                p.gateway_order_id = order_id
                p.metadata_json = json.dumps({"order_id": order_id, "amount_paise": amount_paise})
            if res:
                res.gateway_order_id = order_id
            audit = AuditLog(
                user_id=current_user.id,
                action="PAYMENT_INITIATED",
                entity_type="Payment",
                entity_id=pay_ref,
                details=f"Initiated Razorpay order {order_id} for reservation {reservation.reservation_code}, amount: ₹{amount_rupees}"
            )
            db.add(audit)

    # 4. Return or raise after transaction has committed
    if call_error:
        raise call_error

    return PaymentInitiateResponse(
        order_id=order_data["id"],
        amount_paise=amount_paise,
        amount_rupees=amount_rupees,
        currency="INR",
        razorpay_key_id=settings.RAZORPAY_KEY_ID,
        reservation_id=reservation.id,
        reservation_code=reservation.reservation_code,
        expires_at=expires_at,
        payment_reference=pay_ref
    )


@router.post("/verify", response_model=PaymentVerifyResponse)
def verify_payment(
    data: PaymentVerifyRequest,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    """
    Verifies Razorpay payment signature, fetches authoritative gateway details, validates
    amount/currency/capture status, checks for late payment / slot conflicts under immediate write lock,
    and only on verified success confirms the reservation and generates the FastPass QR token.
    Idempotent on repeated calls. All database state changes commit before HTTP responses/errors exit.
    """
    # 1. Lookup Payment by gateway_order_id
    payment = db.query(Payment).filter(Payment.gateway_order_id == data.razorpay_order_id).first()
    if not payment:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Payment order not found")

    # 2. Ownership verification
    if payment.user_id != current_user.id:
        audit = AuditLog(
            user_id=current_user.id,
            action="PAYMENT_VERIFY_FORBIDDEN",
            entity_type="Payment",
            entity_id=payment.payment_reference,
            details=f"User {current_user.id} attempted to verify payment {payment.id} owned by {payment.user_id}"
        )
        db.add(audit)
        db.commit()
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Access denied: payment does not belong to you")

    reservation = payment.reservation
    if not reservation:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Associated reservation not found")

    if reservation.user_id != current_user.id:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Access denied: reservation does not belong to you")

    # 3. Idempotency Check: if already verified as SUCCESS and CONFIRMED, return immediately
    if payment.status == "SUCCESS" and reservation.status == ReservationStatus.CONFIRMED.value:
        slot_code = reservation.slot.slot_code if reservation.slot else "N/A"
        return PaymentVerifyResponse(
            status="SUCCESS",
            payment_status=payment.status,
            reservation_id=reservation.id,
            reservation_code=reservation.reservation_code,
            qr_token=reservation.qr_token,
            slot_code=slot_code,
            start_time=reservation.start_time,
            end_time=reservation.end_time
        )

    # 4. Cryptographic signature verification (HMAC-SHA256 constant-time)
    valid_sig = razorpay_service.verify_signature(
        order_id=data.razorpay_order_id,
        payment_id=data.razorpay_payment_id,
        signature=data.razorpay_signature
    )
    if not valid_sig:
        with immediate_transaction(db):
            audit = AuditLog(
                user_id=current_user.id,
                action="PAYMENT_SIGNATURE_MISMATCH",
                entity_type="Payment",
                entity_id=payment.payment_reference,
                details=f"Signature verification failed for order {data.razorpay_order_id} and payment {data.razorpay_payment_id}"
            )
            db.add(audit)
        # Non-destructive: do NOT mark Payment as FAILED; keep eligible for retry/reconciliation
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Invalid payment signature")

    # 5. Fetch authoritative payment details from Razorpay gateway
    payment_details = razorpay_service.fetch_payment(data.razorpay_payment_id)

    # 6. Verify gateway order ID matches
    gw_order_id = payment_details.get("order_id")
    if gw_order_id != data.razorpay_order_id:
        with immediate_transaction(db):
            audit = AuditLog(
                user_id=current_user.id,
                action="PAYMENT_ORDER_MISMATCH",
                entity_type="Payment",
                entity_id=payment.payment_reference,
                details=f"Gateway payment belongs to order {gw_order_id}, expected {data.razorpay_order_id}"
            )
            db.add(audit)
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Payment order mismatch")

    # 7. Validate Amount & Currency
    expected_paise = rupees_to_paise(payment.amount)
    gw_amount = payment_details.get("amount")
    if gw_amount != expected_paise:
        with immediate_transaction(db):
            payment.status = "REQUIRES_RECONCILIATION"
            payment.failure_reason = f"Amount mismatch: expected {expected_paise} paise, received {gw_amount}"
            payment.gateway_payment_id = data.razorpay_payment_id
            audit = AuditLog(
                user_id=current_user.id,
                action="PAYMENT_AMOUNT_MISMATCH",
                entity_type="Payment",
                entity_id=payment.payment_reference,
                details=f"Amount mismatch: expected {expected_paise} paise, received {gw_amount}"
            )
            db.add(audit)
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Payment amount mismatch")

    gw_currency = payment_details.get("currency")
    if gw_currency != payment.currency:
        with immediate_transaction(db):
            payment.status = "REQUIRES_RECONCILIATION"
            payment.failure_reason = f"Currency mismatch: expected {payment.currency}, received {gw_currency}"
            payment.gateway_payment_id = data.razorpay_payment_id
            audit = AuditLog(
                user_id=current_user.id,
                action="PAYMENT_CURRENCY_MISMATCH",
                entity_type="Payment",
                entity_id=payment.payment_reference,
                details=f"Currency mismatch: expected {payment.currency}, received {gw_currency}"
            )
            db.add(audit)
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Payment currency mismatch")

    # 8. Confirm payment is actually captured
    gw_status = payment_details.get("status")
    if gw_status != "captured":
        with immediate_transaction(db):
            if gw_status == "failed":
                payment.status = "FAILED"
                payment.failure_reason = payment_details.get("error_description", "Payment failed at gateway")
            payment.gateway_payment_id = data.razorpay_payment_id
            audit = AuditLog(
                user_id=current_user.id,
                action="PAYMENT_NOT_CAPTURED",
                entity_type="Payment",
                entity_id=payment.payment_reference,
                details=f"Payment status is {gw_status} at gateway, not captured"
            )
            db.add(audit)
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=f"Payment not captured (gateway status: {gw_status})")

    # 9. Concurrency, Expiry, Capture-Time and Conflict Checks under immediate_transaction
    # All database mutations are completed and committed before any response or exception is raised
    http_error_to_raise = None

    with immediate_transaction(db):
        now = datetime.now(timezone.utc)
        res_created = reservation.created_at.replace(tzinfo=timezone.utc) if reservation.created_at.tzinfo is None else reservation.created_at
        expires_at = res_created + timedelta(minutes=settings.RESERVATION_PAYMENT_WINDOW_MINUTES)
        is_window_open = (now <= expires_at)

        if not is_window_open:
            # Verification occurs after reservation payment window expired.
            # Check if actual capture time can be established from a trustworthy source.
            # Razorpay fetch_payment entity created_at is only the attempt creation time, NOT capture time.
            explicit_captured_at = payment_details.get("captured_at")
            if explicit_captured_at:
                actual_capture_dt = datetime.fromtimestamp(explicit_captured_at, tz=timezone.utc)
                if actual_capture_dt > expires_at:
                    # Proven captured after expiry
                    payment.status = "REQUIRES_RECONCILIATION"
                    payment.failure_reason = f"Payment captured after reservation expiry ({actual_capture_dt.isoformat()} > {expires_at.isoformat()})"
                    payment.gateway_payment_id = data.razorpay_payment_id
                    reservation.status = ReservationStatus.EXPIRED.value
                    reservation.payment_status = "PAID_POST_EXPIRY"
                    audit = AuditLog(
                        user_id=current_user.id,
                        action="PAYMENT_CAPTURED_POST_EXPIRY",
                        entity_type="Payment",
                        entity_id=payment.payment_reference,
                        details=f"Payment {data.razorpay_payment_id} proven captured post-expiry. Flagged for reconciliation."
                    )
                    db.add(audit)
                    http_error_to_raise = (
                        status.HTTP_400_BAD_REQUEST,
                        "Reservation expired before payment was captured. Payment flagged for reconciliation."
                    )
            else:
                # Capture time cannot be established from a trustworthy source (created_at != capture time).
                # Fail-safe: mark captured but pending reconciliation without confirming or issuing QR token.
                payment.status = "REQUIRES_RECONCILIATION"
                payment.failure_reason = f"Payment verified after reservation expiry ({now.isoformat()} > {expires_at.isoformat()}). Capture timestamp unverifiable; pending webhook reconciliation."
                payment.gateway_payment_id = data.razorpay_payment_id
                reservation.status = ReservationStatus.EXPIRED.value
                reservation.payment_status = "PAID_PENDING_RECONCILIATION"
                audit = AuditLog(
                    user_id=current_user.id,
                    action="PAYMENT_PENDING_RECONCILIATION",
                    entity_type="Payment",
                    entity_id=payment.payment_reference,
                    details=f"Payment {data.razorpay_payment_id} verified after expiry window; capture time unverifiable. Pending webhook reconciliation."
                )
                db.add(audit)
                http_error_to_raise = (
                    status.HTTP_400_BAD_REQUEST,
                    "Payment received but reservation expired. Booking confirmation is pending reconciliation."
                )

        if not http_error_to_raise:
            # Payment was verified captured while payment window was open (now <= expires_at).
            # Re-check slot conflict
            competing = db.query(Reservation).filter(
                Reservation.slot_id == reservation.slot_id,
                Reservation.id != reservation.id,
                Reservation.status.in_([ReservationStatus.CONFIRMED.value, ReservationStatus.CHECKED_IN.value]),
                Reservation.start_time < reservation.end_time,
                Reservation.end_time > reservation.start_time
            ).first()

            if competing:
                payment.status = "REQUIRES_RECONCILIATION"
                payment.failure_reason = f"Slot conflict with confirmed reservation {competing.reservation_code}"
                payment.gateway_payment_id = data.razorpay_payment_id
                reservation.status = ReservationStatus.CANCELLED.value
                reservation.payment_status = "PAID_SLOT_CONFLICT"
                audit = AuditLog(
                    user_id=current_user.id,
                    action="PAYMENT_SLOT_CONFLICT",
                    entity_type="Payment",
                    entity_id=payment.payment_reference,
                    details=f"Slot conflict occurred for reservation {reservation.reservation_code}. Flagged for reconciliation."
                )
                db.add(audit)
                http_error_to_raise = (
                    status.HTTP_409_CONFLICT,
                    "Parking slot is no longer available. Payment flagged for reconciliation."
                )
            else:
                # All checks passed: Confirm reservation and issue genuine FastPass QR token
                payment.status = "SUCCESS"
                payment.gateway_payment_id = data.razorpay_payment_id
                payment.payment_time = now
                payment.payment_method = payment_details.get("method", "UPI/Card")

                real_qr = generate_secure_qr_token(reservation.reservation_code, current_user.id)
                reservation.status = ReservationStatus.CONFIRMED.value
                reservation.payment_status = "PAID"
                reservation.qr_token = real_qr

                notif = Notification(
                    user_id=current_user.id,
                    title="Payment Successful & Booking Confirmed",
                    message=f"Payment for parking slot {reservation.slot.slot_code if reservation.slot else 'Bay'} verified. Your entrance QR FastPass is ready.",
                    notification_type="reservation"
                )
                db.add(notif)

                audit = AuditLog(
                    user_id=current_user.id,
                    action="PAYMENT_VERIFIED_CONFIRMED",
                    entity_type="Payment",
                    entity_id=payment.payment_reference,
                    details=f"Payment {data.razorpay_payment_id} verified in-time. Reservation {reservation.reservation_code} confirmed."
                )
                db.add(audit)

    # 10. Raise error or return response AFTER transaction has cleanly committed
    if http_error_to_raise:
        err_code, err_msg = http_error_to_raise
        raise HTTPException(status_code=err_code, detail=err_msg)

    slot_code = reservation.slot.slot_code if reservation.slot else "N/A"
    return PaymentVerifyResponse(
        status="SUCCESS",
        payment_status="SUCCESS",
        reservation_id=reservation.id,
        reservation_code=reservation.reservation_code,
        qr_token=reservation.qr_token,
        slot_code=slot_code,
        start_time=reservation.start_time,
        end_time=reservation.end_time
    )

    slot_code = reservation.slot.slot_code if reservation.slot else "N/A"
    return PaymentVerifyResponse(
        status="SUCCESS",
        payment_status="SUCCESS",
        reservation_id=reservation.id,
        reservation_code=reservation.reservation_code,
        qr_token=reservation.qr_token,
        slot_code=slot_code,
        start_time=reservation.start_time,
        end_time=reservation.end_time
    )


@router.get("/history", response_model=PaymentHistoryResponse)
def get_payment_history(
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    """Returns payment history for the authenticated customer."""
    payments = db.query(Payment).filter(
        Payment.user_id == current_user.id
    ).order_by(Payment.payment_time.desc().nullslast(), Payment.id.desc()).all()

    items = []
    for p in payments:
        res = p.reservation
        items.append(
            PaymentHistoryItem(
                id=p.id,
                payment_reference=p.payment_reference,
                payment_purpose=p.payment_purpose,
                amount=p.amount,
                currency=p.currency,
                gateway=p.gateway,
                gateway_order_id=p.gateway_order_id,
                gateway_payment_id=p.gateway_payment_id,
                status=p.status,
                payment_time=p.payment_time,
                reservation_id=p.reservation_id,
                reservation_code=res.reservation_code if res else None,
                created_at=p.payment_time
            )
        )
    return PaymentHistoryResponse(items=items, total=len(items))

