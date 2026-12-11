"""
ParkSmart Razorpay Payment Service (Phase 2 - Step 7 Checkpoint 2).

Provides server-side order creation, cryptographic HMAC-SHA256 signature verification,
payment status inspection, and decimal-based rupee/paise conversions.
Does not hardcode gateway secrets.
"""

import hmac
import hashlib
import json
import logging
import re
import uuid
from datetime import datetime, timezone, timedelta
from decimal import Decimal, ROUND_HALF_UP
from typing import Dict, Any, Optional, Union, List

import httpx
from fastapi import HTTPException, status
from sqlalchemy.orm import Session

from backend.app.core.config import settings
from backend.app.database.session import immediate_transaction
from backend.app.models.entities import (
    User, Reservation, Payment, PaymentWebhook, AuditLog,
    ReservationStatus, PaymentStatus, Notification
)
from backend.app.services.qr_service import generate_secure_qr_token

logger = logging.getLogger("parksmart.payments")

MAX_WEBHOOK_RETRIES = 5


def rupees_to_paise(amount_rupees: Union[float, Decimal, int, str]) -> int:
    """Convert rupee amount to paise integer using decimal arithmetic to prevent float drift."""
    dec_amount = Decimal(str(amount_rupees))
    paise = (dec_amount * Decimal("100")).quantize(Decimal("1"), rounding=ROUND_HALF_UP)
    return int(paise)


def paise_to_rupees(paise: int) -> str:
    """Convert paise integer to formatted rupee string with 2 decimal places."""
    dec_amount = Decimal(paise) / Decimal("100")
    return f"{dec_amount:.2f}"


class RazorpayService:
    """
    Communicates with Razorpay REST API using HTTP Basic Authentication.
    Handles order creation, cryptographic signature verification, and payment inspection.
    """

    BASE_URL = "https://api.razorpay.com/v1"

    def __init__(self, key_id: Optional[str] = None, key_secret: Optional[str] = None):
        self.key_id = (key_id or settings.RAZORPAY_KEY_ID or "").strip()
        self.key_secret = (key_secret or settings.RAZORPAY_KEY_SECRET or "").strip()

    def create_order(
        self,
        amount_paise: int,
        currency: str = "INR",
        receipt: Optional[str] = None,
        notes: Optional[Dict[str, Any]] = None
    ) -> Dict[str, Any]:
        """
        Creates a server-side order on Razorpay.
        Never trust client-supplied amount.
        """
        if not self.key_id or not self.key_secret:
            logger.error("Attempted to create Razorpay order but key_id or key_secret is missing.")
            raise HTTPException(
                status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
                detail="Payment gateway credentials are not configured on the server"
            )

        url = f"{self.BASE_URL}/orders"
        payload = {
            "amount": amount_paise,
            "currency": currency,
            "receipt": receipt or "RECEIPT-PARKSMART",
            "notes": notes or {}
        }

        try:
            with httpx.Client(timeout=10.0) as client:
                response = client.post(
                    url,
                    json=payload,
                    auth=(self.key_id, self.key_secret)
                )
                if response.status_code >= 400:
                    logger.error(f"Razorpay order creation failed: {response.status_code} {response.text}")
                    raise HTTPException(
                        status_code=status.HTTP_502_BAD_GATEWAY,
                        detail=f"Payment gateway error: {response.text}"
                    )
                return response.json()
        except httpx.RequestError as exc:
            logger.error(f"Network error while connecting to Razorpay: {exc}")
            raise HTTPException(
                status_code=status.HTTP_504_GATEWAY_TIMEOUT,
                detail="Payment gateway timed out or unreachable. Please try again."
            )

    def verify_signature(
        self,
        order_id: str,
        payment_id: str,
        signature: str
    ) -> bool:
        """
        Verifies client-submitted Razorpay payment signature using HMAC-SHA256 and constant-time comparison.
        Payload format: f"{order_id}|{payment_id}"
        """
        if not self.key_secret:
            logger.error("RAZORPAY_KEY_SECRET is not configured for signature verification.")
            return False
        if not order_id or not payment_id or not signature:
            return False

        message = f"{order_id}|{payment_id}".encode("utf-8")
        secret = self.key_secret.encode("utf-8")
        expected_signature = hmac.new(secret, message, hashlib.sha256).hexdigest()

        # Constant-time comparison to prevent timing side-channel attacks
        return hmac.compare_digest(expected_signature, signature.strip())

    def fetch_payment(self, payment_id: str) -> Dict[str, Any]:
        """
        Fetches authoritative payment record from Razorpay API to verify status == 'captured'.
        """
        if not self.key_id or not self.key_secret:
            logger.error("Cannot fetch payment details: gateway credentials missing.")
            raise HTTPException(
                status_code=status.HTTP_500_INTERNAL_SERVER_ERROR,
                detail="Payment gateway credentials are not configured on the server"
            )

        url = f"{self.BASE_URL}/payments/{payment_id}"
        try:
            with httpx.Client(timeout=10.0) as client:
                response = client.get(
                    url,
                    auth=(self.key_id, self.key_secret)
                )
                if response.status_code == 404:
                    raise HTTPException(
                        status_code=status.HTTP_404_NOT_FOUND,
                        detail="Payment not found at gateway"
                    )
                if response.status_code >= 400:
                    logger.error(f"Razorpay fetch payment failed: {response.status_code} {response.text}")
                    raise HTTPException(
                        status_code=status.HTTP_502_BAD_GATEWAY,
                        detail=f"Payment gateway error while fetching payment: {response.text}"
                    )
                return response.json()
        except httpx.RequestError as exc:
            logger.error(f"Network error while connecting to Razorpay: {exc}")
            raise HTTPException(
                status_code=status.HTTP_504_GATEWAY_TIMEOUT,
                detail="Payment gateway timed out or unreachable while fetching payment status."
            )

    def fetch_order(self, order_id: str) -> Dict[str, Any]:
        """Fetch order details from Razorpay by order_id."""
        if not self.key_id or not self.key_secret:
            raise HTTPException(status_code=status.HTTP_500_INTERNAL_SERVER_ERROR, detail="Gateway credentials unconfigured")
        url = f"{self.BASE_URL}/orders/{order_id}"
        try:
            with httpx.Client(timeout=10.0) as client:
                resp = client.get(url, auth=(self.key_id, self.key_secret))
                if resp.status_code == 404:
                    raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Order not found at gateway")
                if resp.status_code >= 400:
                    raise HTTPException(status_code=status.HTTP_502_BAD_GATEWAY, detail=f"Gateway error: {resp.text}")
                return resp.json()
        except httpx.RequestError as exc:
            logger.error(f"Network error while fetching Razorpay order: {exc}")
            raise HTTPException(status_code=status.HTTP_504_GATEWAY_TIMEOUT, detail="Payment gateway timed out while fetching order")

    def find_order_by_receipt(self, receipt: str) -> Optional[Dict[str, Any]]:
        """Look up order on Razorpay by receipt (returns first match or None)."""
        if not self.key_id or not self.key_secret:
            return None
        url = f"{self.BASE_URL}/orders"
        try:
            with httpx.Client(timeout=10.0) as client:
                resp = client.get(url, params={"receipt": receipt, "count": 1}, auth=(self.key_id, self.key_secret))
                if resp.status_code == 200:
                    data = resp.json()
                    items = data.get("items", [])
                    if items:
                        return items[0]
                return None
        except Exception as exc:
            logger.warning(f"Error looking up order by receipt {receipt}: {exc}")
            return None

    def fetch_order_payments(self, order_id: str) -> List[Dict[str, Any]]:
        """Fetch payments associated with an order from Razorpay."""
        if not self.key_id or not self.key_secret:
            return []
        url = f"{self.BASE_URL}/orders/{order_id}/payments"
        try:
            with httpx.Client(timeout=10.0) as client:
                resp = client.get(url, auth=(self.key_id, self.key_secret))
                if resp.status_code == 200:
                    data = resp.json()
                    return data.get("items", [])
                return []
        except Exception as exc:
            logger.warning(f"Error fetching payments for order {order_id}: {exc}")
            return []


# Singleton instance using environment configuration
razorpay_service = RazorpayService()


def _get_webhook_retry_count(error_message: Optional[str]) -> int:
    """Extract retry count from error_message header [RETRIES: N]."""
    if not error_message:
        return 0
    m = re.match(r"^\[RETRIES:\s*(\d+)\]", error_message)
    if m:
        try:
            return int(m.group(1))
        except ValueError:
            return 0
    return 0


def process_webhook_event(event_id: str, db: Session) -> Dict[str, Any]:
    """
    Authoritative business processing for ingested Razorpay webhook events (Phase 2 - Step 7 Checkpoint 3).
    Implements Cases A through F:
      - Case A: In-time payment captured at or before expiry -> Confirms booking and generates genuine FastPass QR token.
      - Case B: Late payment captured post-expiry -> Flags PAID_POST_EXPIRY and REQUIRES_RECONCILIATION.
      - Case C: Capture time missing, invalid or ambiguous -> Flags PAID_PENDING_RECONCILIATION.
      - Case D: Slot conflict -> Flags PAID_SLOT_CONFLICT and REQUIRES_RECONCILIATION.
      - Case E: Already processed payment -> Completes idempotently without duplication.
      - Case F: Additional distinct captured payment for paid order -> Flags duplicate payment for reconciliation.
    Guarantees out-of-order protection (older events cannot downgrade captured payment).
    """
    webhook = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
    if not webhook:
        return {"status": "not_found", "event_id": event_id}

    if webhook.status == "PROCESSED":
        return {"status": "already_processed", "event_id": event_id}

    if webhook.status == "IGNORED":
        return {"status": "ignored", "event_id": event_id}

    retries = _get_webhook_retry_count(webhook.error_message)
    if retries >= MAX_WEBHOOK_RETRIES:
        logger.warning(f"Webhook {event_id} has exhausted all {MAX_WEBHOOK_RETRIES} retries. Retained for manual reconciliation.")
        return {"status": "retry_exhausted", "event_id": event_id}

    try:
        payload_data = json.loads(webhook.payload)
    except Exception as exc:
        webhook.status = "ERROR"
        webhook.error_message = f"[RETRIES: {retries + 1}] [EXHAUSTED] Malformed JSON payload: {exc}"
        db.commit()
        return {"status": "malformed_json", "event_id": event_id}

    event_type = payload_data.get("event")

    # Handle out-of-order or non-captured events
    if event_type != "payment.captured":
        payment_entity = payload_data.get("payload", {}).get("payment", {}).get("entity", {})
        order_id = payment_entity.get("order_id")
        if order_id:
            payment = db.query(Payment).filter(Payment.gateway_order_id == order_id).first()
            if payment and payment.status in ["SUCCESS", "REQUIRES_RECONCILIATION"]:
                # Monotonic status rule: older event cannot downgrade captured/success payment
                audit = AuditLog(
                    action="WEBHOOK_OUT_OF_ORDER_IGNORED",
                    entity_type="PaymentWebhook",
                    entity_id=event_id,
                    details=f"Older/out-of-order event {event_type} ignored; payment {payment.payment_reference} is already {payment.status}"
                )
                db.add(audit)
                webhook.status = "PROCESSED"
                webhook.processed_at = datetime.now(timezone.utc)
                db.commit()
                return {"status": "out_of_order_ignored", "event_id": event_id}

            if event_type == "payment.failed" and payment and payment.status in ["PENDING", "INITIATING"]:
                with immediate_transaction(db):
                    payment.status = "FAILED"
                    payment.failure_reason = payment_entity.get("error_description", "Payment failed at gateway")
                    webhook.status = "PROCESSED"
                    webhook.processed_at = datetime.now(timezone.utc)
                    db.add(AuditLog(
                        action="WEBHOOK_PAYMENT_FAILED",
                        entity_type="Payment",
                        entity_id=payment.payment_reference,
                        details=f"Recorded payment failure from webhook {event_id}"
                    ))
                return {"status": "payment_failed_recorded", "event_id": event_id}

        # Non-captured recognized events (like refund.processed or stub payment.failed) remain RECEIVED
        return {"status": "event_received", "event_id": event_id}

    # Process payment.captured
    payment_entity = payload_data.get("payload", {}).get("payment", {}).get("entity")
    if not payment_entity:
        # Empty stub payload from ingestion-only test; leave as RECEIVED
        return {"status": "empty_payload_received", "event_id": event_id}

    payment_id = payment_entity.get("id")
    order_id = payment_entity.get("order_id")
    amount_paise = payment_entity.get("amount")
    currency = payment_entity.get("currency")
    gw_status = payment_entity.get("status")
    method = payment_entity.get("method", "UPI/Card")

    if not order_id:
        # Payload lacks order_id (e.g. Step 6A stub test); remain RECEIVED
        return {"status": "unassociated_order_received", "event_id": event_id}

    try:
        with immediate_transaction(db):
            # Locate Payment
            payment = db.query(Payment).filter(Payment.gateway_order_id == order_id).first()
            if not payment:
                webhook.status = "ERROR"
                webhook.error_message = f"[RETRIES: {retries + 1}] Gateway order ID {order_id} not found in database"
                db.add(AuditLog(
                    action="WEBHOOK_ORDER_NOT_FOUND",
                    entity_type="PaymentWebhook",
                    entity_id=event_id,
                    details=f"Received captured event for unknown order {order_id}"
                ))
                return {"status": "order_not_found", "event_id": event_id}

            reservation = payment.reservation
            if not reservation:
                reservation = db.query(Reservation).filter(Reservation.id == payment.reservation_id).first()
            if not reservation:
                webhook.status = "ERROR"
                webhook.error_message = f"[RETRIES: {retries + 1}] Reservation not associated with payment"
                return {"status": "reservation_not_found", "event_id": event_id}

            # Scope isolation: only INITIAL_RESERVATION triggers reservation confirmation
            if payment.payment_purpose != "INITIAL_RESERVATION":
                webhook.status = "PROCESSED"
                webhook.processed_at = datetime.now(timezone.utc)
                db.add(AuditLog(
                    action="WEBHOOK_NON_RESERVATION_PAYMENT",
                    entity_type="Payment",
                    entity_id=payment.payment_reference,
                    details=f"Payment for {payment.payment_purpose} processed via webhook"
                ))
                return {"status": "non_reservation_processed", "event_id": event_id}

            # Validate Amount & Currency
            expected_paise = rupees_to_paise(payment.amount)
            if amount_paise != expected_paise:
                payment.status = "REQUIRES_RECONCILIATION"
                payment.failure_reason = f"Amount mismatch: expected {expected_paise} paise, received {amount_paise}"
                payment.gateway_payment_id = payment_id
                webhook.status = "PROCESSED"
                webhook.processed_at = datetime.now(timezone.utc)
                db.add(AuditLog(
                    action="WEBHOOK_AMOUNT_MISMATCH",
                    entity_type="Payment",
                    entity_id=payment.payment_reference,
                    details=f"Amount mismatch in webhook: expected {expected_paise}, got {amount_paise}"
                ))
                return {"status": "amount_mismatch", "event_id": event_id}

            if currency != payment.currency:
                payment.status = "REQUIRES_RECONCILIATION"
                payment.failure_reason = f"Currency mismatch: expected {payment.currency}, received {currency}"
                payment.gateway_payment_id = payment_id
                webhook.status = "PROCESSED"
                webhook.processed_at = datetime.now(timezone.utc)
                db.add(AuditLog(
                    action="WEBHOOK_CURRENCY_MISMATCH",
                    entity_type="Payment",
                    entity_id=payment.payment_reference,
                    details=f"Currency mismatch in webhook: expected {payment.currency}, got {currency}"
                ))
                return {"status": "currency_mismatch", "event_id": event_id}

            if gw_status != "captured":
                payment.status = "REQUIRES_RECONCILIATION"
                payment.failure_reason = f"Payment not captured (status: {gw_status})"
                payment.gateway_payment_id = payment_id
                webhook.status = "PROCESSED"
                webhook.processed_at = datetime.now(timezone.utc)
                db.add(AuditLog(
                    action="WEBHOOK_NOT_CAPTURED",
                    entity_type="Payment",
                    entity_id=payment.payment_reference,
                    details=f"Payment status is {gw_status} in captured event"
                ))
                return {"status": "not_captured", "event_id": event_id}

            # Case E: Already successfully processed
            if payment.status == "SUCCESS" and reservation.status == ReservationStatus.CONFIRMED.value and (reservation.payment_status or "").upper() == "PAID":
                if payment.gateway_payment_id == payment_id or payment.gateway_payment_id is None:
                    payment.gateway_payment_id = payment_id
                    webhook.status = "PROCESSED"
                    webhook.processed_at = datetime.now(timezone.utc)
                    db.add(AuditLog(
                        action="WEBHOOK_ALREADY_CONFIRMED",
                        entity_type="Payment",
                        entity_id=payment.payment_reference,
                        details="Duplicate captured webhook for already confirmed reservation"
                    ))
                    return {"status": "already_confirmed", "event_id": event_id}

            # Case F: Additional distinct captured payment for paid order
            if (payment.status == "SUCCESS" or (reservation.payment_status or "").upper() == "PAID") and payment.gateway_payment_id != payment_id and payment.gateway_payment_id is not None:
                existing_dup = db.query(Payment).filter(Payment.gateway_payment_id == payment_id).first()
                if not existing_dup:
                    dup_payment = Payment(
                        reservation_id=reservation.id,
                        user_id=reservation.user_id,
                        amount=float(paise_to_rupees(amount_paise)),
                        currency=currency,
                        payment_method=method,
                        transaction_reference=f"TXN-DUP-{uuid.uuid4().hex[:12].upper()}",
                        payment_reference=f"PAY-{reservation.reservation_code}-DUP-{uuid.uuid4().hex[:4].upper()}",
                        payment_purpose=payment.payment_purpose,
                        gateway="RAZORPAY",
                        gateway_order_id=order_id,
                        gateway_payment_id=payment_id,
                        status="REQUIRES_RECONCILIATION",
                        failure_reason=f"Duplicate distinct payment {payment_id} captured for already-paid order {order_id}",
                        payment_time=datetime.now(timezone.utc)
                    )
                    db.add(dup_payment)
                    db.add(AuditLog(
                        action="WEBHOOK_DUPLICATE_PAYMENT_FLAGGED",
                        entity_type="Payment",
                        entity_id=dup_payment.payment_reference,
                        details=f"Distinct second payment {payment_id} captured for order {order_id}; flagged for reconciliation"
                    ))
                webhook.status = "PROCESSED"
                webhook.processed_at = datetime.now(timezone.utc)
                return {"status": "duplicate_payment_flagged", "event_id": event_id}

            # Authoritative Timestamp Analysis (Root-level event created_at)
            root_created_at = payload_data.get("created_at")
            is_valid_ts = isinstance(root_created_at, (int, float)) and root_created_at > 0

            if not is_valid_ts:
                # Case C: Capture time unavailable / invalid / ambiguous
                payment.status = "REQUIRES_RECONCILIATION"
                payment.failure_reason = "Missing or invalid capture timestamp in webhook event"
                payment.gateway_payment_id = payment_id
                reservation.status = ReservationStatus.EXPIRED.value
                reservation.payment_status = "PAID_PENDING_RECONCILIATION"
                db.add(AuditLog(
                    action="WEBHOOK_CAPTURE_TIME_UNVERIFIABLE",
                    entity_type="Payment",
                    entity_id=payment.payment_reference,
                    details=f"Capture timestamp missing or invalid ({root_created_at}). Flagged for reconciliation."
                ))
                webhook.status = "PROCESSED"
                webhook.processed_at = datetime.now(timezone.utc)
                return {"status": "capture_time_unverifiable", "event_id": event_id}

            capture_dt = datetime.fromtimestamp(root_created_at, tz=timezone.utc)
            res_created = reservation.created_at.replace(tzinfo=timezone.utc) if reservation.created_at.tzinfo is None else reservation.created_at
            expires_at = res_created + timedelta(minutes=settings.RESERVATION_PAYMENT_WINDOW_MINUTES)

            if capture_dt > expires_at:
                # Case B: Payment captured after expiry
                payment.status = "REQUIRES_RECONCILIATION"
                payment.gateway_payment_id = payment_id
                payment.payment_time = capture_dt
                payment.failure_reason = f"Payment captured after reservation expiry ({capture_dt.isoformat()} > {expires_at.isoformat()})"
                reservation.status = ReservationStatus.EXPIRED.value
                reservation.payment_status = "PAID_POST_EXPIRY"
                db.add(AuditLog(
                    action="WEBHOOK_PAYMENT_POST_EXPIRY",
                    entity_type="Payment",
                    entity_id=payment.payment_reference,
                    details=f"Payment {payment_id} captured post-expiry. Flagged for reconciliation."
                ))
                webhook.status = "PROCESSED"
                webhook.processed_at = datetime.now(timezone.utc)
                return {"status": "captured_post_expiry", "event_id": event_id}

            # Case A: Payment captured before or at expiry (In-Time)
            if reservation.status in [ReservationStatus.CANCELLED.value, ReservationStatus.COMPLETED.value]:
                payment.status = "REQUIRES_RECONCILIATION"
                payment.gateway_payment_id = payment_id
                payment.failure_reason = f"Reservation is {reservation.status}"
                reservation.payment_status = "PAID_INVALID_RESERVATION"
                db.add(AuditLog(
                    action="WEBHOOK_RESERVATION_INVALID",
                    entity_type="Payment",
                    entity_id=payment.payment_reference,
                    details=f"Payment captured for {reservation.status} reservation. Flagged for reconciliation."
                ))
                webhook.status = "PROCESSED"
                webhook.processed_at = datetime.now(timezone.utc)
                return {"status": "reservation_invalid", "event_id": event_id}

            # Re-check slot availability
            competing = db.query(Reservation).filter(
                Reservation.slot_id == reservation.slot_id,
                Reservation.id != reservation.id,
                Reservation.status.in_([ReservationStatus.CONFIRMED.value, ReservationStatus.CHECKED_IN.value]),
                Reservation.start_time < reservation.end_time,
                Reservation.end_time > reservation.start_time
            ).first()

            if competing:
                # Case D: Slot conflict
                payment.status = "REQUIRES_RECONCILIATION"
                payment.gateway_payment_id = payment_id
                payment.failure_reason = f"Slot conflict with confirmed reservation {competing.reservation_code}"
                reservation.status = ReservationStatus.CANCELLED.value
                reservation.payment_status = "PAID_SLOT_CONFLICT"
                db.add(AuditLog(
                    action="WEBHOOK_SLOT_CONFLICT",
                    entity_type="Payment",
                    entity_id=payment.payment_reference,
                    details=f"Slot conflict for reservation {reservation.reservation_code} with {competing.reservation_code}. Flagged for reconciliation."
                ))
                webhook.status = "PROCESSED"
                webhook.processed_at = datetime.now(timezone.utc)
                return {"status": "slot_conflict", "event_id": event_id}

            # Case A Success: Confirm booking & issue genuine FastPass token
            payment.status = "SUCCESS"
            payment.gateway_payment_id = payment_id
            payment.payment_time = capture_dt
            payment.payment_method = method

            real_qr = generate_secure_qr_token(reservation.reservation_code, reservation.user_id)
            reservation.status = ReservationStatus.CONFIRMED.value
            reservation.payment_status = "PAID"
            reservation.qr_token = real_qr

            db.add(Notification(
                user_id=reservation.user_id,
                title="Booking Confirmed via Payment Webhook",
                message=f"Payment of ₹{payment.amount:.2f} verified. Your QR FastPass is ready.",
                notification_type="reservation"
            ))
            db.add(AuditLog(
                user_id=reservation.user_id,
                action="WEBHOOK_PAYMENT_CONFIRMED",
                entity_type="Payment",
                entity_id=payment.payment_reference,
                details=f"Payment {payment_id} verified via webhook. Reservation {reservation.reservation_code} confirmed."
            ))

            webhook.status = "PROCESSED"
            webhook.processed_at = datetime.now(timezone.utc)
            webhook.error_message = None

            return {"status": "confirmed", "reservation_id": reservation.id, "event_id": event_id}

    except Exception as exc:
        db.rollback()
        logger.error(f"Error during business processing of webhook {event_id}: {exc}", exc_info=True)
        # Record ERROR in separate transaction
        try:
            wh_err = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
            if wh_err:
                wh_err.status = "ERROR"
                wh_err.error_message = f"[RETRIES: {retries + 1}] {str(exc)[:300]}"
                db.commit()
        except Exception:
            db.rollback()
        return {"status": "error", "event_id": event_id, "error": str(exc)}


def recover_pending_webhooks(db: Session, max_retries: int = MAX_WEBHOOK_RETRIES) -> Dict[str, Any]:
    """
    Recovers unfinalized webhooks (RECEIVED or ERROR) with retry limits.
    Prevents re-processing PROCESSED or IGNORED events.
    """
    webhooks = db.query(PaymentWebhook).filter(
        PaymentWebhook.status.in_(["RECEIVED", "ERROR"])
    ).all()

    processed_count = 0
    skipped_count = 0
    failed_count = 0

    for wh in webhooks:
        retries = _get_webhook_retry_count(wh.error_message)
        if retries >= max_retries:
            skipped_count += 1
            continue

        res = process_webhook_event(wh.event_id, db)
        outcome = res.get("status")
        if outcome in [
            "confirmed", "already_confirmed", "already_processed",
            "captured_post_expiry", "slot_conflict", "amount_mismatch",
            "currency_mismatch", "not_captured", "duplicate_payment_flagged",
            "capture_time_unverifiable", "out_of_order_ignored", "payment_failed_recorded"
        ]:
            processed_count += 1
        elif outcome in ["empty_payload_received", "ignored"]:
            skipped_count += 1
        else:
            failed_count += 1

    return {
        "total_evaluated": len(webhooks),
        "processed": processed_count,
        "skipped": skipped_count,
        "failed": failed_count
    }


def recover_stuck_payment_attempts(db: Session, stale_minutes: int = 5) -> Dict[str, Any]:
    """
    Finds and recovers stale INITIATING and UNRESOLVED_TIMEOUT payment attempts.
    Inspects gateway order existence by receipt (reservation_code).
    Never blindly creates duplicate orders.
    """
    now = datetime.now(timezone.utc)
    cutoff = now - timedelta(minutes=stale_minutes)

    stale_payments = db.query(Payment).join(Reservation).filter(
        Payment.payment_purpose == "INITIAL_RESERVATION",
        Payment.status.in_(["INITIATING", "UNRESOLVED_TIMEOUT"]),
        Reservation.created_at <= cutoff
    ).all()

    recovered = 0
    abandoned = 0
    unresolved = 0

    for payment in stale_payments:
        reservation = payment.reservation
        if not reservation:
            continue

        receipt = reservation.reservation_code
        res_created = reservation.created_at.replace(tzinfo=timezone.utc) if reservation.created_at.tzinfo is None else reservation.created_at
        expires_at = res_created + timedelta(minutes=settings.RESERVATION_PAYMENT_WINDOW_MINUTES)

        try:
            gw_order = razorpay_service.find_order_by_receipt(receipt)
        except Exception as e:
            logger.warning(f"Error checking gateway order for receipt {receipt}: {e}")
            gw_order = None

        with immediate_transaction(db):
            if gw_order:
                # Order exists at gateway! Validate amount and currency
                expected_paise = rupees_to_paise(payment.amount)
                if (
                    gw_order.get("receipt") == receipt
                    and gw_order.get("amount") == expected_paise
                    and gw_order.get("currency") == payment.currency
                ):
                    order_id = gw_order["id"]
                    payment.gateway_order_id = order_id
                    reservation.gateway_order_id = order_id
                    gw_order_status = gw_order.get("status")

                    if gw_order_status == "paid":
                        try:
                            order_payments = razorpay_service.fetch_order_payments(order_id)
                        except Exception:
                            order_payments = []

                        captured_p = next((p for p in order_payments if p.get("status") == "captured"), None)
                        if captured_p:
                            payment.gateway_payment_id = captured_p["id"]
                            if now <= expires_at:
                                payment.status = "SUCCESS"
                                payment.payment_time = now
                                reservation.status = ReservationStatus.CONFIRMED.value
                                reservation.payment_status = "PAID"
                                reservation.qr_token = generate_secure_qr_token(reservation.reservation_code, reservation.user_id)
                                db.add(AuditLog(
                                    action="PAYMENT_ATTEMPT_RECOVERED_PAID",
                                    entity_type="Payment",
                                    entity_id=payment.payment_reference,
                                    details=f"Recovered order {order_id} as paid and confirmed"
                                ))
                            else:
                                payment.status = "REQUIRES_RECONCILIATION"
                                reservation.status = ReservationStatus.EXPIRED.value
                                reservation.payment_status = "PAID_POST_EXPIRY"
                                db.add(AuditLog(
                                    action="PAYMENT_ATTEMPT_RECOVERED_EXPIRED",
                                    entity_type="Payment",
                                    entity_id=payment.payment_reference,
                                    details=f"Recovered order {order_id} as paid post-expiry"
                                ))
                        else:
                            payment.status = "PENDING"
                            db.add(AuditLog(
                                action="PAYMENT_ATTEMPT_RECOVERED",
                                entity_type="Payment",
                                entity_id=payment.payment_reference,
                                details=f"Recovered order {order_id} from gateway"
                            ))
                    else:
                        payment.status = "PENDING"
                        db.add(AuditLog(
                            action="PAYMENT_ATTEMPT_RECOVERED",
                            entity_type="Payment",
                            entity_id=payment.payment_reference,
                            details=f"Linked gateway order {order_id} to payment"
                        ))
                    recovered += 1
                else:
                    payment.status = "UNRESOLVED_TIMEOUT"
                    db.add(AuditLog(
                        action="PAYMENT_ATTEMPT_MISMATCH",
                        entity_type="Payment",
                        entity_id=payment.payment_reference,
                        details="Gateway order details mismatch"
                    ))
                    unresolved += 1
            else:
                # No order found at gateway
                if now > expires_at:
                    payment.status = "FAILED"
                    payment.failure_reason = "Initiation abandoned; no order created at gateway"
                    reservation.status = ReservationStatus.EXPIRED.value
                    db.add(AuditLog(
                        action="PAYMENT_ATTEMPT_ABANDONED",
                        entity_type="Payment",
                        entity_id=payment.payment_reference,
                        details="Abandoned stale initiating attempt with no gateway order"
                    ))
                    abandoned += 1
                else:
                    payment.status = "UNRESOLVED_TIMEOUT"
                    unresolved += 1

    return {
        "total_evaluated": len(stale_payments),
        "recovered": recovered,
        "abandoned": abandoned,
        "unresolved": unresolved
    }
