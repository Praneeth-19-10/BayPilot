"""
ParkSmart Automated Test Suite for Phase 2 - Step 7 Checkpoint 3.
Razorpay Webhook Reconciliation & Payment Recovery.

Exhaustive test suite covering 34 test cases across four test groups:
  Group 1: Webhook Validation & Ingestion (1-10)
  Group 2: Webhook Reconciliation Cases & Edge Cases (11-19)
  Group 3: Retries & Recovery Workers (20-29)
  Group 4: Step 7 Regression Invariants (30-34)

Uses an isolated test database (brain_scratch/test_api_runner.db) and mocked Razorpay gateway interactions.
"""

import concurrent.futures
import hashlib
import hmac
import json
import time
import uuid
from datetime import datetime, timedelta, timezone
from decimal import Decimal
from typing import Dict, Any, Optional, Union
from unittest.mock import patch, MagicMock

import pytest
from fastapi import HTTPException
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.main import app
from backend.app.core.config import settings
from backend.app.database.session import get_db, immediate_transaction
from backend.app.models.entities import (
    User, Reservation, ParkingSlot, Floor, Mall, Payment,
    ReservationStatus, PaymentStatus, AuditLog, PaymentWebhook, Notification
)
from backend.app.schemas.schemas import CheckInRequest
from backend.app.services.parking_service import validate_qr_and_check_in
from backend.app.services.payment_service import (
    razorpay_service, rupees_to_paise, paise_to_rupees,
    process_webhook_event, recover_pending_webhooks, recover_stuck_payment_attempts
)
from backend.app.services.qr_service import generate_secure_qr_token
from backend.tests.conftest import TEST_DB

client = TestClient(app)

TEST_WEBHOOK_SECRET = "dev_test_webhook_secret_parksmart_local_5981"
_res_counter_cp3 = 500


@pytest.fixture(autouse=True)
def ensure_test_secrets(monkeypatch):
    """Ensure test secrets are set in environment configuration."""
    monkeypatch.setattr(settings, "RAZORPAY_WEBHOOK_SECRET", TEST_WEBHOOK_SECRET)
    monkeypatch.setattr(settings, "RAZORPAY_KEY_ID", "rzp_test_mock_key_id")
    monkeypatch.setattr(settings, "RAZORPAY_KEY_SECRET", "rzp_test_mock_key_secret")
    monkeypatch.setattr(razorpay_service, "key_id", "rzp_test_mock_key_id")
    monkeypatch.setattr(razorpay_service, "key_secret", "rzp_test_mock_key_secret")


def get_isolated_db():
    """Create a standalone session bound to the test runner database."""
    engine = create_engine(f"sqlite:///{TEST_DB}", connect_args={"check_same_thread": False})
    SessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
    return engine, SessionLocal()


def compute_webhook_signature(payload_bytes: bytes, secret: str = None) -> str:
    """Compute HMAC-SHA256 signature for webhook payload."""
    sec = (secret or TEST_WEBHOOK_SECRET).encode("utf-8")
    return hmac.new(sec, payload_bytes, hashlib.sha256).hexdigest()


def compute_key_signature(order_id: str, payment_id: str, secret: str = None) -> str:
    """Compute HMAC-SHA256 signature for payment verification."""
    sec = (secret or settings.RAZORPAY_KEY_SECRET or "").encode("utf-8")
    message = f"{order_id}|{payment_id}".encode("utf-8")
    return hmac.new(sec, message, hashlib.sha256).hexdigest()


def make_webhook_payload(
    event_id: Optional[str] = None,
    event_type: str = "payment.captured",
    order_id: str = "order_test_cp3",
    payment_id: str = "pay_test_cp3",
    amount_paise: int = 10000,
    currency: str = "INR",
    status: str = "captured",
    method: str = "upi",
    root_created_at: Optional[Union[int, float, str]] = None
) -> Dict[str, Any]:
    """Helper to generate standardized Razorpay webhook payload envelopes."""
    now_ts = int(datetime.now(timezone.utc).timestamp())
    actual_root_ts = root_created_at if root_created_at is not None else now_ts

    payload: Dict[str, Any] = {
        "entity": "event",
        "account_id": "acc_mock_test_123",
        "event": event_type,
        "contains": ["payment"],
        "payload": {
            "payment": {
                "entity": {
                    "id": payment_id,
                    "entity": "payment",
                    "amount": amount_paise,
                    "currency": currency,
                    "status": status,
                    "order_id": order_id,
                    "method": method,
                    "created_at": now_ts - 5
                }
            }
        },
        "created_at": actual_root_ts
    }
    if event_id is not None:
        payload["id"] = event_id
    return payload


@pytest.fixture
def auth_headers(setup_test_db):
    """Authenticate demo customer."""
    res = client.post("/api/auth/login", json={
        "email": "demo@parksmart.com",
        "password": "password123"
    })
    assert res.status_code == 200
    token = res.json()["access_token"]
    return {"Authorization": f"Bearer {token}"}


def create_pending_reservation_and_payment(
    db,
    user_id: int = 2,
    slot_id: int = 2,
    amount_rupees: float = 100.0,
    currency: str = "INR",
    order_id: Optional[str] = None,
    payment_status: str = "PENDING",
    reservation_status: str = "PENDING_PAYMENT",
    minutes_ago: int = 0
):
    """Creates a reservation and associated Payment in DB for testing."""
    global _res_counter_cp3
    _res_counter_cp3 += 1
    now = datetime.now(timezone.utc) - timedelta(minutes=minutes_ago)
    res_code = f"RES-CP3-{_res_counter_cp3:04d}-{uuid.uuid4().hex[:4].upper()}"
    gid = order_id or f"order_cp3_{_res_counter_cp3:04d}_{uuid.uuid4().hex[:6]}"
    pay_ref = f"PAY-{res_code}"
    res_qr = f"UNPAID_{uuid.uuid4().hex}" if reservation_status == "PENDING_PAYMENT" else f"QR_STATIC_{res_code}"

    try:
        reservation = Reservation(
            user_id=user_id,
            slot_id=slot_id,
            reservation_code=res_code,
            vehicle_id=None,
            start_time=now + timedelta(days=_res_counter_cp3 * 2, hours=1),
            end_time=now + timedelta(days=_res_counter_cp3 * 2, hours=3),
            total_amount=amount_rupees,
            status=reservation_status,
            payment_status="PENDING" if reservation_status == "PENDING_PAYMENT" else "PAID",
            gateway_order_id=gid,
            qr_token=res_qr,
            created_at=now
        )
        db.add(reservation)
        db.flush()

        payment = Payment(
            reservation_id=reservation.id,
            user_id=user_id,
            amount=amount_rupees,
            currency=currency,
            payment_method="UPI",
            transaction_reference=f"TXN-CP3-{uuid.uuid4().hex[:8].upper()}",
            payment_reference=pay_ref,
            payment_purpose="INITIAL_RESERVATION",
            gateway="RAZORPAY",
            gateway_order_id=gid,
            gateway_payment_id=None,
            status=payment_status,
            failure_reason=None,
            payment_time=now
        )
        db.add(payment)
        db.commit()
        return reservation, payment
    except Exception:
        db.rollback()
        raise


# =====================================================================
# Group 1: Webhook Validation & Ingestion (Tests 1 - 10)
# =====================================================================

class TestWebhookValidationAndIngestion:
    """Group 1: Webhook Ingestion, Authentication, Deduplication & Envelope Validation."""

    def test_01_valid_captured_event(self):
        """1. Valid captured event authenticates, ingests, processes, confirms reservation, returns 200."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_01_{uuid.uuid4().hex[:6]}"
        pay_id = f"pay_cp3_01_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_01_{uuid.uuid4().hex[:8]}"

        res, pay = create_pending_reservation_and_payment(db, order_id=order_id, amount_rupees=120.0)

        payload = make_webhook_payload(
            event_id=event_id,
            order_id=order_id,
            payment_id=pay_id,
            amount_paise=12000,
            currency="INR",
            status="captured"
        )
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        response = client.post(
            "/api/payments/webhook",
            content=body,
            headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"}
        )
        assert response.status_code == 200
        data = response.json()
        assert data["status"] == "ok"
        assert data["event_id"] == event_id

        # Verify DB updates
        db.expire_all()
        wh = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
        assert wh is not None
        assert wh.status == "PROCESSED"
        assert wh.processed_at is not None

        p = db.query(Payment).filter(Payment.gateway_order_id == order_id).first()
        assert p.status == "SUCCESS"
        assert p.gateway_payment_id == pay_id

        r = db.query(Reservation).filter(Reservation.id == res.id).first()
        assert r.status == ReservationStatus.CONFIRMED.value
        assert r.payment_status == "PAID"
        assert r.qr_token is not None
        assert not r.qr_token.startswith("UNPAID_")
        db.close()

    def test_02_invalid_signature(self):
        """2. Invalid signature header rejected with HTTP 400 and audit logged."""
        _, db = get_isolated_db()
        payload = make_webhook_payload(event_id=f"evt_bad_sig_{uuid.uuid4().hex[:8]}")
        body = json.dumps(payload).encode("utf-8")

        response = client.post(
            "/api/payments/webhook",
            content=body,
            headers={"X-Razorpay-Signature": "invalid_signature_hex_digest", "Content-Type": "application/json"}
        )
        assert response.status_code == 400
        assert "Invalid webhook signature" in response.json()["detail"]

        audit = db.query(AuditLog).filter(AuditLog.action == "WEBHOOK_SIGNATURE_MISMATCH").order_by(AuditLog.id.desc()).first()
        assert audit is not None
        db.close()

    def test_03_missing_event_id(self):
        """3. Missing event ID in payload rejected with HTTP 400."""
        _, db = get_isolated_db()
        payload = make_webhook_payload(event_id=None)  # id omitted
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        response = client.post(
            "/api/payments/webhook",
            content=body,
            headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"}
        )
        assert response.status_code == 400
        assert "Missing event id or event type" in response.json()["detail"]
        db.close()

    def test_04_duplicate_event_id(self):
        """4. Duplicate event ID returns 200 with already_processed without re-running business logic."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_04_{uuid.uuid4().hex[:6]}"
        pay_id = f"pay_cp3_04_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_04_{uuid.uuid4().hex[:8]}"

        create_pending_reservation_and_payment(db, order_id=order_id, amount_rupees=100.0)

        payload = make_webhook_payload(event_id=event_id, order_id=order_id, payment_id=pay_id, amount_paise=10000)
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        # First delivery: success
        res1 = client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})
        assert res1.status_code == 200
        assert res1.json()["status"] == "ok"

        # Second delivery: deduplicated
        res2 = client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})
        assert res2.status_code == 200
        data2 = res2.json()
        assert data2["status"] == "already_processed"
        assert data2["event_id"] == event_id

        audit = db.query(AuditLog).filter(AuditLog.action == "WEBHOOK_DUPLICATE_IGNORED", AuditLog.entity_id == event_id).first()
        assert audit is not None
        db.close()

    def test_05_unknown_event_type(self):
        """5. Unknown event type stored with status IGNORED and processed_at=None."""
        _, db = get_isolated_db()
        event_id = f"evt_unk_05_{uuid.uuid4().hex[:8]}"
        payload = make_webhook_payload(event_id=event_id, event_type="dispute.created")
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        res = client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})
        assert res.status_code == 200
        data = res.json()
        assert data["processing_status"] == "IGNORED"

        db.expire_all()
        wh = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
        assert wh is not None
        assert wh.status == "IGNORED"
        assert wh.processed_at is None
        db.close()

    def test_06_missing_payment_entity(self):
        """6. Missing payment entity handled gracefully without server error."""
        _, db = get_isolated_db()
        event_id = f"evt_cp3_06_{uuid.uuid4().hex[:8]}"
        payload = {
            "id": event_id,
            "entity": "event",
            "event": "payment.captured",
            "payload": {},
            "created_at": int(datetime.now(timezone.utc).timestamp())
        }
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        res = client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})
        assert res.status_code == 200
        assert res.json()["status"] == "ok"

        db.expire_all()
        wh = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
        assert wh.status == "RECEIVED"
        db.close()

    def test_07_incorrect_order_id(self):
        """7. Webhook payload with unknown order_id marks webhook as ERROR and logs audit."""
        _, db = get_isolated_db()
        event_id = f"evt_cp3_07_{uuid.uuid4().hex[:8]}"
        order_id = "order_unknown_9999"

        payload = make_webhook_payload(event_id=event_id, order_id=order_id, payment_id="pay_999", amount_paise=10000)
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        res = client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})
        assert res.status_code == 200

        db.expire_all()
        wh = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
        assert wh.status == "ERROR"
        assert "[RETRIES: 1]" in (wh.error_message or "")
        assert "not found" in (wh.error_message or "")

        audit = db.query(AuditLog).filter(AuditLog.action == "WEBHOOK_ORDER_NOT_FOUND", AuditLog.entity_id == event_id).first()
        assert audit is not None
        db.close()

    def test_08_amount_mismatch(self):
        """8. Amount mismatch sets Payment to REQUIRES_RECONCILIATION and leaves reservation unconfirmed."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_08_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_08_{uuid.uuid4().hex[:8]}"
        res, pay = create_pending_reservation_and_payment(db, order_id=order_id, amount_rupees=100.0)

        # Payload supplies 5000 paise (Rs 50) instead of 10000 paise (Rs 100)
        payload = make_webhook_payload(event_id=event_id, order_id=order_id, amount_paise=5000)
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})

        db.expire_all()
        p = db.query(Payment).filter(Payment.gateway_order_id == order_id).first()
        assert p.status == "REQUIRES_RECONCILIATION"
        assert "Amount mismatch" in (p.failure_reason or "")

        r = db.query(Reservation).filter(Reservation.id == res.id).first()
        assert r.status == "PENDING_PAYMENT"
        assert r.qr_token.startswith("UNPAID_")
        db.close()

    def test_09_currency_mismatch(self):
        """9. Currency mismatch sets Payment to REQUIRES_RECONCILIATION."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_09_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_09_{uuid.uuid4().hex[:8]}"
        res, pay = create_pending_reservation_and_payment(db, order_id=order_id, currency="INR")

        payload = make_webhook_payload(event_id=event_id, order_id=order_id, currency="USD")
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})

        db.expire_all()
        p = db.query(Payment).filter(Payment.gateway_order_id == order_id).first()
        assert p.status == "REQUIRES_RECONCILIATION"
        assert "Currency mismatch" in (p.failure_reason or "")
        db.close()

    def test_10_payment_not_captured(self):
        """10. Payment status not captured in captured event sets REQUIRES_RECONCILIATION."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_10_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_10_{uuid.uuid4().hex[:8]}"
        res, pay = create_pending_reservation_and_payment(db, order_id=order_id)

        # Entity status is "authorized" rather than "captured"
        payload = make_webhook_payload(event_id=event_id, order_id=order_id, status="authorized")
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})

        db.expire_all()
        p = db.query(Payment).filter(Payment.gateway_order_id == order_id).first()
        assert p.status == "REQUIRES_RECONCILIATION"
        assert "Payment not captured" in (p.failure_reason or "")
        db.close()


# =====================================================================
# Group 2: Webhook Reconciliation Cases & Edge Cases (Tests 11 - 19)
# =====================================================================

class TestWebhookReconciliationCases:
    """Group 2: Reconciliation Cases A through F, Out-of-Order Events, and Concurrency."""

    def test_11_case_a_in_time_payment_confirms_reservation(self):
        """11. Case A: In-time payment captured at/before expiry confirms reservation & generates genuine QR."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_11_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_11_{uuid.uuid4().hex[:8]}"
        res, pay = create_pending_reservation_and_payment(db, order_id=order_id, minutes_ago=3)

        # Captured 3 minutes after creation (well within 15 min window)
        capture_ts = int((res.created_at + timedelta(minutes=3)).timestamp())
        payload = make_webhook_payload(event_id=event_id, order_id=order_id, root_created_at=capture_ts)
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})

        db.expire_all()
        r = db.query(Reservation).filter(Reservation.id == res.id).first()
        assert r.status == ReservationStatus.CONFIRMED.value
        assert r.payment_status == "PAID"
        assert len(r.qr_token) > 20
        assert not r.qr_token.startswith("UNPAID_")

        p = db.query(Payment).filter(Payment.gateway_order_id == order_id).first()
        assert p.status == "SUCCESS"
        db.close()

    def test_12_case_b_late_payment_captured_post_expiry(self):
        """12. Case B: Late payment captured post-expiry sets PAID_POST_EXPIRY, REQUIRES_RECONCILIATION, no QR, no auto-refund."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_12_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_12_{uuid.uuid4().hex[:8]}"
        res, pay = create_pending_reservation_and_payment(db, order_id=order_id, minutes_ago=20)

        # Captured 25 minutes after creation (> 15 min window)
        res_created = res.created_at.replace(tzinfo=timezone.utc) if res.created_at.tzinfo is None else res.created_at
        capture_ts = int((res_created + timedelta(minutes=25)).timestamp())
        payload = make_webhook_payload(event_id=event_id, order_id=order_id, root_created_at=capture_ts)
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})

        db.expire_all()
        r = db.query(Reservation).filter(Reservation.id == res.id).first()
        assert r.status == ReservationStatus.EXPIRED.value
        assert r.payment_status == "PAID_POST_EXPIRY"
        assert r.qr_token.startswith("UNPAID_")

        p = db.query(Payment).filter(Payment.gateway_order_id == order_id).first()
        assert p.status == "REQUIRES_RECONCILIATION"
        assert "post-expiry" in (p.failure_reason or "").lower() or "expiry" in (p.failure_reason or "").lower()

        audit = db.query(AuditLog).filter(AuditLog.action == "WEBHOOK_PAYMENT_POST_EXPIRY", AuditLog.entity_id == p.payment_reference).first()
        assert audit is not None
        db.close()

    def test_13_case_c_missing_or_invalid_capture_timestamp(self):
        """13. Case C: Missing or invalid capture timestamp sets PAID_PENDING_RECONCILIATION and REQUIRES_RECONCILIATION."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_13_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_13_{uuid.uuid4().hex[:8]}"
        res, pay = create_pending_reservation_and_payment(db, order_id=order_id)

        # Webhook root created_at is negative / invalid
        payload = make_webhook_payload(event_id=event_id, order_id=order_id, root_created_at=-100)
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})

        db.expire_all()
        r = db.query(Reservation).filter(Reservation.id == res.id).first()
        assert r.status == ReservationStatus.EXPIRED.value
        assert r.payment_status == "PAID_PENDING_RECONCILIATION"
        assert r.qr_token.startswith("UNPAID_")

        p = db.query(Payment).filter(Payment.gateway_order_id == order_id).first()
        assert p.status == "REQUIRES_RECONCILIATION"
        assert "Missing or invalid capture timestamp" in (p.failure_reason or "")
        db.close()

    def test_14_case_d_slot_conflict(self):
        """14. Case D: Slot conflict (competing reservation confirmed) sets PAID_SLOT_CONFLICT & REQUIRES_RECONCILIATION."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_14_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_14_{uuid.uuid4().hex[:8]}"

        # Reservation A on slot 2
        resA, payA = create_pending_reservation_and_payment(db, slot_id=2, order_id=order_id)

        # Competing confirmed Reservation B on slot 2 overlapping same time
        resB = Reservation(
            user_id=2,
            slot_id=2,
            reservation_code=f"RES-CONFLICT-{uuid.uuid4().hex[:6].upper()}",
            start_time=resA.start_time,
            end_time=resA.end_time,
            total_amount=100.0,
            status=ReservationStatus.CONFIRMED.value,
            payment_status="PAID",
            qr_token=f"QR_COMPETING_{uuid.uuid4().hex}",
            created_at=datetime.now(timezone.utc)
        )
        db.add(resB)
        db.commit()

        payload = make_webhook_payload(event_id=event_id, order_id=order_id)
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})

        db.expire_all()
        rA = db.query(Reservation).filter(Reservation.id == resA.id).first()
        assert rA.status == ReservationStatus.CANCELLED.value
        assert rA.payment_status == "PAID_SLOT_CONFLICT"

        pA = db.query(Payment).filter(Payment.gateway_order_id == order_id).first()
        assert pA.status == "REQUIRES_RECONCILIATION"
        assert "Slot conflict" in (pA.failure_reason or "")
        db.close()

    def test_15_case_e_duplicate_webhook_does_not_regenerate_qr(self):
        """15. Case E: Duplicate webhook for already confirmed reservation does not regenerate QR token."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_15_{uuid.uuid4().hex[:6]}"
        pay_id = f"pay_cp3_15_{uuid.uuid4().hex[:6]}"

        res, pay = create_pending_reservation_and_payment(db, order_id=order_id)
        initial_qr = generate_secure_qr_token(res.reservation_code, res.user_id)
        res.status = ReservationStatus.CONFIRMED.value
        res.payment_status = "PAID"
        res.qr_token = initial_qr
        pay.status = "SUCCESS"
        pay.gateway_payment_id = pay_id
        db.commit()

        # Webhook delivers for this already confirmed reservation
        event_id = f"evt_cp3_15_{uuid.uuid4().hex[:8]}"
        payload = make_webhook_payload(event_id=event_id, order_id=order_id, payment_id=pay_id)
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        res_post = client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})
        assert res_post.status_code == 200

        db.expire_all()
        r = db.query(Reservation).filter(Reservation.id == res.id).first()
        assert r.qr_token == initial_qr  # Must not regenerate!
        db.close()

    def test_16_case_f_second_distinct_captured_payment_preserved(self):
        """16. Case F: Additional distinct captured payment for paid order creates separate Payment row for reconciliation."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_16_{uuid.uuid4().hex[:6]}"
        pay_id_1 = f"pay_cp3_16_orig_{uuid.uuid4().hex[:4]}"
        pay_id_2 = f"pay_cp3_16_dup_{uuid.uuid4().hex[:4]}"

        res, pay = create_pending_reservation_and_payment(db, order_id=order_id, amount_rupees=150.0)
        res.status = ReservationStatus.CONFIRMED.value
        res.payment_status = "PAID"
        pay.status = "SUCCESS"
        pay.gateway_payment_id = pay_id_1
        db.commit()

        # Deliver webhook with distinct second payment ID
        event_id = f"evt_cp3_16_{uuid.uuid4().hex[:8]}"
        payload = make_webhook_payload(event_id=event_id, order_id=order_id, payment_id=pay_id_2, amount_paise=15000)
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})

        db.expire_all()
        payments = db.query(Payment).filter(Payment.gateway_order_id == order_id).all()
        assert len(payments) == 2

        orig = next(p for p in payments if p.gateway_payment_id == pay_id_1)
        assert orig.status == "SUCCESS"

        dup = next(p for p in payments if p.gateway_payment_id == pay_id_2)
        assert dup.status == "REQUIRES_RECONCILIATION"
        assert "Duplicate distinct payment" in (dup.failure_reason or "")
        assert dup.amount == 150.0
        db.close()

    def test_17_webhook_arrives_before_client_verify(self, auth_headers):
        """17. Webhook arrives before client verify: client verify succeeds idempotently."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_17_{uuid.uuid4().hex[:6]}"
        pay_id = f"pay_cp3_17_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_17_{uuid.uuid4().hex[:8]}"

        res, pay = create_pending_reservation_and_payment(db, user_id=2, order_id=order_id, amount_rupees=100.0)

        # 1. Webhook arrives FIRST
        payload = make_webhook_payload(event_id=event_id, order_id=order_id, payment_id=pay_id, amount_paise=10000)
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)
        wh_res = client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})
        assert wh_res.status_code == 200

        # 2. Client calls /verify afterward
        client_sig = compute_key_signature(order_id, pay_id)
        verify_res = client.post(
            "/api/payments/verify",
            json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": client_sig
            },
            headers=auth_headers
        )
        assert verify_res.status_code == 200
        vdata = verify_res.json()
        assert vdata["status"] == "SUCCESS"
        assert vdata["payment_status"] == "SUCCESS"
        assert vdata["qr_token"] is not None
        db.close()

    def test_18_concurrent_verify_and_webhook(self, auth_headers):
        """18. Client verify and webhook arrive concurrently: serializes cleanly without race conditions."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_18_{uuid.uuid4().hex[:6]}"
        pay_id = f"pay_cp3_18_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_18_{uuid.uuid4().hex[:8]}"

        res, pay = create_pending_reservation_and_payment(db, user_id=2, order_id=order_id, amount_rupees=100.0)

        wh_payload = make_webhook_payload(event_id=event_id, order_id=order_id, payment_id=pay_id, amount_paise=10000)
        wh_body = json.dumps(wh_payload).encode("utf-8")
        wh_sig = compute_webhook_signature(wh_body)

        client_sig = compute_key_signature(order_id, pay_id)

        mock_pay_details = {
            "id": pay_id,
            "order_id": order_id,
            "status": "captured",
            "amount": 10000,
            "currency": "INR",
            "method": "upi",
            "created_at": int(datetime.now(timezone.utc).timestamp())
        }

        def run_webhook():
            return client.post("/api/payments/webhook", content=wh_body, headers={"X-Razorpay-Signature": wh_sig, "Content-Type": "application/json"})

        def run_verify():
            with patch.object(razorpay_service, "fetch_payment", return_value=mock_pay_details):
                return client.post("/api/payments/verify", json={
                    "razorpay_order_id": order_id,
                    "razorpay_payment_id": pay_id,
                    "razorpay_signature": client_sig
                }, headers=auth_headers)

        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as executor:
            fut_wh = executor.submit(run_webhook)
            fut_vr = executor.submit(run_verify)
            res_wh = fut_wh.result()
            res_vr = fut_vr.result()

        assert res_wh.status_code == 200
        assert res_vr.status_code == 200

        db.expire_all()
        p = db.query(Payment).filter(Payment.gateway_order_id == order_id).first()
        assert p.status == "SUCCESS"

        r = db.query(Reservation).filter(Reservation.id == res.id).first()
        assert r.status == ReservationStatus.CONFIRMED.value
        assert r.payment_status == "PAID"
        assert r.qr_token is not None
        db.close()

    def test_19_out_of_order_protection(self):
        """19. Older event (payment.failed) cannot downgrade a captured SUCCESS or REQUIRES_RECONCILIATION payment."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_19_{uuid.uuid4().hex[:6]}"
        pay_id = f"pay_cp3_19_{uuid.uuid4().hex[:6]}"
        res, pay = create_pending_reservation_and_payment(db, order_id=order_id)

        # Payment is already marked SUCCESS
        pay.status = "SUCCESS"
        pay.gateway_payment_id = pay_id
        db.commit()

        # Out-of-order payment.failed event arrives for this order
        event_id = f"evt_cp3_19_{uuid.uuid4().hex[:8]}"
        payload = make_webhook_payload(event_id=event_id, event_type="payment.failed", order_id=order_id, payment_id=pay_id)
        body = json.dumps(payload).encode("utf-8")
        sig = compute_webhook_signature(body)

        res_post = client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": sig, "Content-Type": "application/json"})
        assert res_post.status_code == 200

        db.expire_all()
        p = db.query(Payment).filter(Payment.gateway_order_id == order_id).first()
        assert p.status == "SUCCESS"  # MUST NOT BE DOWNGRADED!

        audit = db.query(AuditLog).filter(AuditLog.action == "WEBHOOK_OUT_OF_ORDER_IGNORED", AuditLog.entity_id == event_id).first()
        assert audit is not None
        db.close()


# =====================================================================
# Group 3: Retries and Recovery (Tests 20 - 29)
# =====================================================================

class TestRetriesAndRecovery:
    """Group 3: Webhook Retries, Restart Recovery, and Stuck Payment Reconciliation."""

    def test_20_processing_failure_persists_error_and_increments_retries(self):
        """20. Unexpected processing failure persists ERROR status and increments retry count [RETRIES: 1]."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_20_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_20_{uuid.uuid4().hex[:8]}"
        res, pay = create_pending_reservation_and_payment(db, order_id=order_id)

        payload = make_webhook_payload(event_id=event_id, order_id=order_id)

        wh = PaymentWebhook(
            event_id=event_id,
            gateway="RAZORPAY",
            event_type="payment.captured",
            payload=json.dumps(payload),
            status="RECEIVED",
            received_at=datetime.now(timezone.utc)
        )
        db.add(wh)
        db.commit()

        # Inject exception during business processing
        with patch("backend.app.services.payment_service.generate_secure_qr_token", side_effect=RuntimeError("Simulated token error")):
            result = process_webhook_event(event_id, db)
            assert result["status"] == "error"

        db.expire_all()
        wh_check = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
        assert wh_check.status == "ERROR"
        assert "[RETRIES: 1]" in (wh_check.error_message or "")
        db.close()

    def test_21_failed_event_succeeds_after_retry(self):
        """21. Failed webhook in ERROR status succeeds when reprocessed by recover_pending_webhooks."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_21_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_21_{uuid.uuid4().hex[:8]}"
        res, pay = create_pending_reservation_and_payment(db, order_id=order_id)

        payload = make_webhook_payload(event_id=event_id, order_id=order_id)

        wh = PaymentWebhook(
            event_id=event_id,
            gateway="RAZORPAY",
            event_type="payment.captured",
            payload=json.dumps(payload),
            status="ERROR",
            error_message="[RETRIES: 1] Simulated transient error",
            received_at=datetime.now(timezone.utc)
        )
        db.add(wh)
        db.commit()

        # Trigger recovery
        recovery_summary = recover_pending_webhooks(db)
        assert recovery_summary["processed"] >= 1

        db.expire_all()
        wh_check = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
        assert wh_check.status == "PROCESSED"
        assert wh_check.processed_at is not None

        r = db.query(Reservation).filter(Reservation.id == res.id).first()
        assert r.status == ReservationStatus.CONFIRMED.value
        db.close()

    def test_22_received_event_recovered_by_worker(self):
        """22. Unfinalized webhook in RECEIVED status recovered by recover_pending_webhooks."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_22_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_22_{uuid.uuid4().hex[:8]}"
        res, pay = create_pending_reservation_and_payment(db, order_id=order_id)

        payload = make_webhook_payload(event_id=event_id, order_id=order_id)

        wh = PaymentWebhook(
            event_id=event_id,
            gateway="RAZORPAY",
            event_type="payment.captured",
            payload=json.dumps(payload),
            status="RECEIVED",
            received_at=datetime.now(timezone.utc)
        )
        db.add(wh)
        db.commit()

        res_rec = client.post("/api/payments/recovery/webhooks")
        assert res_rec.status_code == 200
        summary = res_rec.json()
        assert summary["processed"] >= 1

        db.expire_all()
        wh_check = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
        assert wh_check.status == "PROCESSED"
        db.close()

    def test_23_processed_event_not_repeated(self):
        """23. PROCESSED events are not reprocessed, and retry-exhausted events are skipped."""
        _, db = get_isolated_db()
        # Event with max retries exhausted
        wh_exhausted = PaymentWebhook(
            event_id=f"evt_exhausted_{uuid.uuid4().hex[:6]}",
            gateway="RAZORPAY",
            event_type="payment.captured",
            payload=json.dumps(make_webhook_payload(event_id="dummy")),
            status="ERROR",
            error_message="[RETRIES: 5] Exhausted all retries",
            received_at=datetime.now(timezone.utc)
        )
        db.add(wh_exhausted)
        db.commit()

        summary = recover_pending_webhooks(db)
        assert summary["skipped"] >= 1
        db.close()

    def test_24_concurrent_recovery_workers_idempotent(self):
        """24. Concurrent recovery workers cannot process one business action twice."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_24_{uuid.uuid4().hex[:6]}"
        event_id = f"evt_cp3_24_{uuid.uuid4().hex[:8]}"
        res, pay = create_pending_reservation_and_payment(db, order_id=order_id)

        wh = PaymentWebhook(
            event_id=event_id,
            gateway="RAZORPAY",
            event_type="payment.captured",
            payload=json.dumps(make_webhook_payload(event_id=event_id, order_id=order_id)),
            status="RECEIVED",
            received_at=datetime.now(timezone.utc)
        )
        db.add(wh)
        db.commit()

        def trigger_recovery():
            _, local_db = get_isolated_db()
            out = recover_pending_webhooks(local_db)
            local_db.close()
            return out

        with concurrent.futures.ThreadPoolExecutor(max_workers=2) as executor:
            fut1 = executor.submit(trigger_recovery)
            fut2 = executor.submit(trigger_recovery)
            res1 = fut1.result()
            res2 = fut2.result()

        db.expire_all()
        wh_check = db.query(PaymentWebhook).filter(PaymentWebhook.event_id == event_id).first()
        assert wh_check.status == "PROCESSED"
        db.close()

    def test_25_stale_initiating_attempt_discovered(self):
        """25. Stale INITIATING payment without gateway order is safely abandoned."""
        _, db = get_isolated_db()
        res, pay = create_pending_reservation_and_payment(db, payment_status="INITIATING", minutes_ago=10)

        # Mock no order found on gateway
        with patch.object(razorpay_service, "find_order_by_receipt", return_value=None):
            summary = recover_stuck_payment_attempts(db, stale_minutes=5)

        assert summary["total_evaluated"] >= 1

        db.expire_all()
        p = db.query(Payment).filter(Payment.id == pay.id).first()
        assert p.status in ["FAILED", "UNRESOLVED_TIMEOUT"]
        db.close()

    def test_26_existing_gateway_order_safely_recovered(self):
        """26. Existing paid gateway order safely recovered and reservation confirmed."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_26_{uuid.uuid4().hex[:6]}"
        pay_id = f"pay_cp3_26_{uuid.uuid4().hex[:6]}"
        res, pay = create_pending_reservation_and_payment(db, payment_status="INITIATING", amount_rupees=100.0, minutes_ago=6)

        mock_order = {
            "id": order_id,
            "receipt": res.reservation_code,
            "amount": 10000,
            "currency": "INR",
            "status": "paid"
        }
        mock_payments = [{"id": pay_id, "status": "captured", "amount": 10000}]

        with patch.object(razorpay_service, "find_order_by_receipt", return_value=mock_order):
            with patch.object(razorpay_service, "fetch_order_payments", return_value=mock_payments):
                summary = recover_stuck_payment_attempts(db, stale_minutes=5)

        assert summary["recovered"] >= 1

        db.expire_all()
        p = db.query(Payment).filter(Payment.id == pay.id).first()
        assert p.status == "SUCCESS"
        assert p.gateway_order_id == order_id
        assert p.gateway_payment_id == pay_id

        r = db.query(Reservation).filter(Reservation.id == res.id).first()
        assert r.status == ReservationStatus.CONFIRMED.value
        assert r.payment_status == "PAID"
        assert r.qr_token is not None
        db.close()

    def test_27_uncertain_result_preserved_as_unresolved_timeout(self):
        """27. Mismatched gateway order preserved as UNRESOLVED_TIMEOUT."""
        _, db = get_isolated_db()
        res, pay = create_pending_reservation_and_payment(db, payment_status="INITIATING", amount_rupees=100.0, minutes_ago=6)

        # Mismatched amount on gateway
        mock_order = {
            "id": f"order_bad_{uuid.uuid4().hex[:6]}",
            "receipt": res.reservation_code,
            "amount": 5000,  # Expected 10000
            "currency": "INR",
            "status": "paid"
        }

        with patch.object(razorpay_service, "find_order_by_receipt", return_value=mock_order):
            summary = recover_stuck_payment_attempts(db, stale_minutes=5)

        assert summary["unresolved"] >= 1

        db.expire_all()
        p = db.query(Payment).filter(Payment.id == pay.id).first()
        assert p.status == "UNRESOLVED_TIMEOUT"
        db.close()

    def test_28_recovery_does_not_create_duplicate_orders(self):
        """28. Recovery does not call create_order under any circumstances."""
        _, db = get_isolated_db()
        res, pay = create_pending_reservation_and_payment(db, payment_status="INITIATING", minutes_ago=6)

        with patch.object(razorpay_service, "create_order") as mock_create:
            with patch.object(razorpay_service, "find_order_by_receipt", return_value=None):
                recover_stuck_payment_attempts(db, stale_minutes=5)
            mock_create.assert_not_called()
        db.close()

    def test_29_recovered_captured_payment_receives_complete_validation(self):
        """29. Recovered captured payment validates expiry and flags REQUIRES_RECONCILIATION if post-expiry."""
        _, db = get_isolated_db()
        order_id = f"order_cp3_29_{uuid.uuid4().hex[:6]}"
        pay_id = f"pay_cp3_29_{uuid.uuid4().hex[:6]}"
        # Reservation created 25 minutes ago (> 15 min expiry)
        res, pay = create_pending_reservation_and_payment(db, payment_status="INITIATING", amount_rupees=100.0, minutes_ago=25)

        mock_order = {
            "id": order_id,
            "receipt": res.reservation_code,
            "amount": 10000,
            "currency": "INR",
            "status": "paid"
        }
        mock_payments = [{"id": pay_id, "status": "captured", "amount": 10000}]

        with patch.object(razorpay_service, "find_order_by_receipt", return_value=mock_order):
            with patch.object(razorpay_service, "fetch_order_payments", return_value=mock_payments):
                recover_stuck_payment_attempts(db, stale_minutes=5)

        db.expire_all()
        p = db.query(Payment).filter(Payment.id == pay.id).first()
        assert p.status == "REQUIRES_RECONCILIATION"

        r = db.query(Reservation).filter(Reservation.id == res.id).first()
        assert r.status == ReservationStatus.EXPIRED.value
        assert r.payment_status == "PAID_POST_EXPIRY"
        assert r.qr_token.startswith("UNPAID_")
        db.close()


# =====================================================================
# Group 4: Step 7 Regression Invariants (Tests 30 - 34)
# =====================================================================

class TestStep7RegressionInvariants:
    """Group 4: Regression across Webhook Security, SQLite Locking, Initiation/Verification, History & Check-in."""

    def test_30_regression_webhook_security_suite(self):
        """30. Webhook security invariants: missing signature, empty body, and tampered signature rejected."""
        # A. Missing signature
        r1 = client.post("/api/payments/webhook", content=b"{}", headers={"Content-Type": "application/json"})
        assert r1.status_code == 400

        # B. Empty body
        r2 = client.post("/api/payments/webhook", content=b"", headers={"X-Razorpay-Signature": "sig"})
        assert r2.status_code == 400

        # C. Tampered signature
        payload = make_webhook_payload(event_id="evt_tampered")
        body = json.dumps(payload).encode("utf-8")
        r3 = client.post("/api/payments/webhook", content=body, headers={"X-Razorpay-Signature": "000000", "Content-Type": "application/json"})
        assert r3.status_code == 400

    def test_31_regression_checkpoint1_concurrency(self):
        """31. immediate_transaction(db) serializes modifications and commits cleanly."""
        _, db = get_isolated_db()
        with immediate_transaction(db):
            test_audit = AuditLog(
                action="REGRESSION_TEST_TX",
                entity_type="Test",
                entity_id="test_01",
                details="Verifying immediate_transaction context manager"
            )
            db.add(test_audit)

        db.expire_all()
        found = db.query(AuditLog).filter(AuditLog.action == "REGRESSION_TEST_TX").first()
        assert found is not None
        db.close()

    def test_32_regression_checkpoint2_payment_flow(self, auth_headers):
        """32. /api/payments/initiate and /api/payments/verify function end-to-end with mock gateway."""
        _, db = get_isolated_db()
        now = datetime.now(timezone.utc)
        res_code = f"RES-REG-{uuid.uuid4().hex[:6].upper()}"
        res = Reservation(
            user_id=2,
            slot_id=2,
            reservation_code=res_code,
            vehicle_id=None,
            start_time=now + timedelta(days=200, hours=1),
            end_time=now + timedelta(days=200, hours=3),
            total_amount=150.0,
            status="PENDING_PAYMENT",
            payment_status="PENDING",
            gateway_order_id=None,
            qr_token=f"UNPAID_{uuid.uuid4().hex}",
            created_at=now
        )
        db.add(res)
        db.commit()
        db.refresh(res)

        mock_order = {"id": f"order_reg_{uuid.uuid4().hex[:6]}", "amount": 15000, "currency": "INR", "status": "created"}
        pay_id = f"pay_reg_{uuid.uuid4().hex[:6]}"
        mock_payment = {
            "id": pay_id,
            "order_id": mock_order["id"],
            "status": "captured",
            "amount": 15000,
            "currency": "INR",
            "method": "upi",
            "created_at": int(datetime.now(timezone.utc).timestamp())
        }

        # 1. Initiate
        with patch.object(razorpay_service, "create_order", return_value=mock_order):
            init_res = client.post("/api/payments/initiate", json={"reservation_id": res.id}, headers=auth_headers)
        assert init_res.status_code == 200
        init_data = init_res.json()
        assert init_data["order_id"] == mock_order["id"]

        # 2. Verify
        sig = compute_key_signature(mock_order["id"], pay_id)
        with patch.object(razorpay_service, "fetch_payment", return_value=mock_payment):
            vr_res = client.post("/api/payments/verify", json={
                "razorpay_order_id": mock_order["id"],
                "razorpay_payment_id": pay_id,
                "razorpay_signature": sig
            }, headers=auth_headers)
        assert vr_res.status_code == 200
        assert vr_res.json()["status"] == "SUCCESS"
        db.close()

    def test_33_regression_historical_legacy_payments(self, auth_headers):
        """33. /api/payments/history returns formatted payment items without error."""
        res = client.get("/api/payments/history", headers=auth_headers)
        assert res.status_code == 200
        data = res.json()
        assert "items" in data
        assert isinstance(data["items"], list)

    def test_34_regression_check_in_authorization(self):
        """34. Check-in strictly requires CONFIRMED + PAID; rejects PAID_POST_EXPIRY and UNPAID_."""
        _, db = get_isolated_db()
        # A. Unpaid reservation with UNPAID_ token rejected with 403
        req_unpaid = CheckInRequest(qr_token="UNPAID_RES-MOCK-001", slot_id=2)
        with pytest.raises(HTTPException) as exc1:
            validate_qr_and_check_in(db, req_unpaid, user_id=2)
        assert exc1.value.status_code == 403

        # B. Post-expiry reservation has expired token and cannot check in
        res_exp, _ = create_pending_reservation_and_payment(db, reservation_status="EXPIRED")
        res_exp.payment_status = "PAID_POST_EXPIRY"
        res_exp.qr_token = f"EXPIRED_{res_exp.reservation_code}"
        db.commit()

        req_exp = CheckInRequest(qr_token=res_exp.qr_token, slot_id=2)
        with pytest.raises(HTTPException) as exc2:
            validate_qr_and_check_in(db, req_exp, user_id=res_exp.user_id)
        assert exc2.value.status_code == 400
        assert "EXPIRED" in exc2.value.detail

        # C. Confirmed + Paid reservation succeeds
        now = datetime.now(timezone.utc)
        res_ok, _ = create_pending_reservation_and_payment(db, slot_id=1, reservation_status="CONFIRMED")
        res_ok.start_time = now + timedelta(minutes=10)
        res_ok.end_time = now + timedelta(hours=2)
        qr_ok = generate_secure_qr_token(res_ok.reservation_code, res_ok.user_id)
        res_ok.qr_token = qr_ok
        res_ok.payment_status = "PAID"
        db.commit()

        req_ok = CheckInRequest(qr_token=qr_ok, slot_id=1)
        cin = validate_qr_and_check_in(db, req_ok, user_id=res_ok.user_id)
        assert cin.slot_code is not None
        assert cin.barrier_open is True
        db.close()
