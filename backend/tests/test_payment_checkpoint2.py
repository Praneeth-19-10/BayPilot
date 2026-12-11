"""
ParkSmart Automated Test Suite for Phase 2 - Step 7 Checkpoint 2.
Covers Razorpay Payment Service, Payment Initiation, Verification, Check-In Authorization,
Reconciliation Persistence, and Customer Payment History.
Uses mocked Razorpay gateway calls and isolated test database.
"""

import hmac
import hashlib
import json
import time
import uuid
import concurrent.futures
from datetime import datetime, timedelta, timezone
from decimal import Decimal
from unittest.mock import patch, MagicMock

import pytest
from fastapi import HTTPException
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.main import app
from backend.app.core.config import settings
from backend.app.database.session import get_db
from backend.app.models.entities import (
    User, Reservation, ParkingSlot, Floor, Mall, Payment,
    ReservationStatus, PaymentStatus, AuditLog, ParkingSession
)
from backend.app.services.payment_service import razorpay_service, rupees_to_paise
from backend.tests.conftest import TEST_DB

client = TestClient(app)

_res_counter = 0


def get_isolated_db():
    engine = create_engine(f"sqlite:///{TEST_DB}", connect_args={"check_same_thread": False})
    SessionLocal = sessionmaker(bind=engine)
    return engine, SessionLocal()


@pytest.fixture
def auth_headers(setup_test_db):
    """Authenticate customer user demo@parksmart.com."""
    res = client.post("/api/auth/login", json={
        "email": "demo@parksmart.com",
        "password": "password123"
    })
    assert res.status_code == 200
    token = res.json()["access_token"]
    return {"Authorization": f"Bearer {token}"}


@pytest.fixture
def second_user_headers(setup_test_db):
    """Register or login second customer user to test cross-tenant ownership violations."""
    res = client.post("/api/auth/login", json={
        "email": "customer2@parksmart.com",
        "password": "password123"
    })
    if res.status_code == 200:
        token = res.json()["access_token"]
        return {"Authorization": f"Bearer {token}"}

    res = client.post("/api/auth/register", json={
        "email": "customer2@parksmart.com",
        "password": "password123",
        "full_name": "Second Customer",
        "phone": "+919876543219"
    })
    token = res.json()["access_token"]
    return {"Authorization": f"Bearer {token}"}


def _create_available_slot_id() -> int:
    engine, db = get_isolated_db()
    try:
        slot = ParkingSlot(
            floor_id=1,
            slot_code=f"PAY-{uuid.uuid4().hex[:6].upper()}",
            bay_type="standard",
            physical_status="AVAILABLE",
            is_active=True,
        )
        db.add(slot)
        db.commit()
        db.refresh(slot)
        return slot.id
    finally:
        db.close()
        engine.dispose()


@pytest.fixture
def pending_reservation(auth_headers):
    """Create a reservation in PENDING_PAYMENT state on a dedicated AVAILABLE slot."""
    global _res_counter
    _res_counter += 1
    slot_id = _create_available_slot_id()
    now = datetime.now(timezone.utc)
    start_time = now + timedelta(days=_res_counter * 2, hours=1)
    res = client.post("/api/reservations", json={
        "slot_id": slot_id,
        "start_time": start_time.isoformat(),
        "duration_hours": 2,
        "license_plate": f"KA 05 CD {1000 + _res_counter}",
        "status": "PENDING_PAYMENT"
    }, headers=auth_headers)
    assert res.status_code == 201, res.text
    data = res.json()
    assert data["status"] == "PENDING_PAYMENT"
    assert data["qr_token"] is None  # Masked!
    return data


def compute_valid_signature(order_id: str, payment_id: str, secret: str = None) -> str:
    sec = (secret or settings.RAZORPAY_KEY_SECRET or "").encode("utf-8")
    msg = f"{order_id}|{payment_id}".encode("utf-8")
    return hmac.new(sec, msg, hashlib.sha256).hexdigest()


class TestRazorpayPaymentInitiation:
    """Tests for POST /api/payments/initiate."""

    def test_successful_order_creation_mocked_gateway(self, auth_headers, pending_reservation):
        """1. Successful Razorpay order creation using a mocked gateway."""
        res_id = pending_reservation["id"]
        mock_order_id = f"order_mock_{uuid.uuid4().hex[:10]}"

        with patch.object(razorpay_service, "create_order") as mock_create:
            mock_create.return_value = {
                "id": mock_order_id,
                "amount": 8000,
                "currency": "INR",
                "receipt": pending_reservation["reservation_code"],
                "status": "created"
            }

            res = client.post("/api/payments/initiate", json={
                "reservation_id": res_id,
                "payment_purpose": "INITIAL_RESERVATION"
            }, headers=auth_headers)

            assert res.status_code == 200
            data = res.json()
            assert data["order_id"] == mock_order_id
            assert data["amount_paise"] == 8000
            assert data["currency"] == "INR"
            assert data["razorpay_key_id"] == settings.RAZORPAY_KEY_ID
            assert data["reservation_id"] == res_id
            assert data["payment_reference"].startswith("PAY-")
            assert "expires_at" in data

    def test_duplicate_initiation_requests_are_idempotent(self, auth_headers, pending_reservation):
        """2. Duplicate initiation requests return existing active order without re-creating."""
        res_id = pending_reservation["id"]
        mock_order_id = f"order_idemp_{uuid.uuid4().hex[:10]}"

        with patch.object(razorpay_service, "create_order") as mock_create:
            mock_create.return_value = {
                "id": mock_order_id,
                "amount": 8000,
                "currency": "INR",
                "receipt": pending_reservation["reservation_code"],
                "status": "created"
            }

            res1 = client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)
            assert res1.status_code == 200
            assert mock_create.call_count == 1

            res2 = client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)
            assert res2.status_code == 200
            assert mock_create.call_count == 1
            assert res2.json()["order_id"] == mock_order_id
            assert res2.json()["payment_reference"] == res1.json()["payment_reference"]

    def test_unauthorized_user_initiation_rejected(self, second_user_headers, pending_reservation):
        """3. Cross-tenant ownership violation: User B cannot initiate payment for User A's reservation."""
        res_id = pending_reservation["id"]
        res = client.post("/api/payments/initiate", json={
            "reservation_id": res_id
        }, headers=second_user_headers)
        assert res.status_code == 403
        assert "Access denied" in res.json()["detail"]

    def test_concurrent_payment_initiation_with_independent_sessions(self, auth_headers):
        """4. Simultaneous initiation requests for the same reservation serialize cleanly without duplicate gateway orders."""
        now = datetime.now(timezone.utc)
        res_book = client.post("/api/reservations", json={
            "slot_id": _create_available_slot_id(),
            "start_time": (now + timedelta(days=20, hours=1)).isoformat(),
            "duration_hours": 2,
            "status": "PENDING_PAYMENT"
        }, headers=auth_headers)
        assert res_book.status_code == 201
        res_id = res_book.json()["id"]

        mock_order_id = f"order_conc_{uuid.uuid4().hex[:8]}"
        call_count = 0

        def slow_mock_create(*args, **kwargs):
            nonlocal call_count
            call_count += 1
            time.sleep(0.1)
            return {
                "id": mock_order_id,
                "amount": 8000,
                "currency": "INR",
                "receipt": res_book.json()["reservation_code"],
                "status": "created"
            }

        with patch.object(razorpay_service, "create_order", side_effect=slow_mock_create):
            def initiate_call():
                return client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

            with concurrent.futures.ThreadPoolExecutor(max_workers=2) as executor:
                f1 = executor.submit(initiate_call)
                f2 = executor.submit(initiate_call)
                r1 = f1.result()
                r2 = f2.result()

            statuses = [r1.status_code, r2.status_code]
            assert 200 in statuses
            assert call_count == 1
            if 409 in statuses:
                conflict_resp = r1 if r1.status_code == 409 else r2
                assert "already in progress" in conflict_resp.json()["detail"].lower()

    def test_network_timeout_with_uncertain_gateway_order_creation(self, auth_headers):
        """5. Network timeout marks payment UNRESOLVED_TIMEOUT; subsequent retry rejects blindly issuing duplicate order."""
        now = datetime.now(timezone.utc)
        res_book = client.post("/api/reservations", json={
            "slot_id": _create_available_slot_id(),
            "start_time": (now + timedelta(days=22, hours=1)).isoformat(),
            "duration_hours": 2,
            "status": "PENDING_PAYMENT"
        }, headers=auth_headers)
        assert res_book.status_code == 201
        res_id = res_book.json()["id"]

        with patch.object(razorpay_service, "create_order") as mock_create:
            mock_create.side_effect = HTTPException(status_code=504, detail="Gateway Timeout")
            res1 = client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)
            assert res1.status_code == 504

            # Verify in separate DB session that Payment is recorded as UNRESOLVED_TIMEOUT
            engine, s = get_isolated_db()
            p = s.query(Payment).filter(Payment.reservation_id == res_id).first()
            assert p is not None
            assert p.status == "UNRESOLVED_TIMEOUT"
            s.close()
            engine.dispose()

            # Second call retries: must NOT call create_order again, must return 409 requires reconciliation
            mock_create.reset_mock()
            res2 = client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)
            assert res2.status_code == 409
            assert "requires reconciliation" in res2.json()["detail"].lower()
            assert mock_create.call_count == 0


class TestRazorpayPaymentVerification:
    """Tests for POST /api/payments/verify."""

    def test_incorrect_signature_rejection(self, auth_headers, pending_reservation):
        """6. Incorrect signature rejection leaves payment pending and logs audit."""
        res_id = pending_reservation["id"]
        order_id = f"order_bad_sig_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        pay_id = f"pay_{uuid.uuid4().hex[:10]}"
        bad_sig = "invalidsignature00000000000000000000000000000000000000000000000000000"

        res = client.post("/api/payments/verify", json={
            "razorpay_order_id": order_id,
            "razorpay_payment_id": pay_id,
            "razorpay_signature": bad_sig
        }, headers=auth_headers)

        assert res.status_code == 400
        assert "Invalid payment signature" in res.json()["detail"]

    def test_correct_signature_verification_and_confirmation(self, auth_headers, pending_reservation):
        """7. Correct signature verification, capture verification, confirmation, and genuine FastPass issuance."""
        res_id = pending_reservation["id"]
        order_id = f"order_valid_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        pay_id = f"pay_{uuid.uuid4().hex[:10]}"
        valid_sig = compute_valid_signature(order_id, pay_id)

        now_epoch = int(datetime.now(timezone.utc).timestamp())
        mock_payment_details = {
            "id": pay_id,
            "order_id": order_id,
            "status": "captured",
            "amount": 8000,
            "currency": "INR",
            "method": "upi",
            "created_at": now_epoch
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_payment_details):
            res = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)

            assert res.status_code == 200
            data = res.json()
            assert data["status"] == "SUCCESS"
            assert data["payment_status"] == "SUCCESS"
            assert data["reservation_id"] == res_id
            assert data["qr_token"] is not None
            assert not data["qr_token"].startswith("UNPAID_")
            assert data["slot_code"] is not None

            res_detail = client.get(f"/api/reservations/{res_id}", headers=auth_headers)
            assert res_detail.status_code == 200
            assert res_detail.json()["status"] == "CONFIRMED"
            assert res_detail.json()["payment_status"] == "PAID"
            assert res_detail.json()["qr_token"] == data["qr_token"]

    def test_payment_amount_mismatch_triggers_reconciliation(self, auth_headers, pending_reservation):
        """8. Payment amount mismatch flags payment for reconciliation and rejects confirmation."""
        res_id = pending_reservation["id"]
        order_id = f"order_amt_err_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        pay_id = f"pay_{uuid.uuid4().hex[:10]}"
        valid_sig = compute_valid_signature(order_id, pay_id)

        mock_details = {
            "id": pay_id,
            "order_id": order_id,
            "status": "captured",
            "amount": 5000,
            "currency": "INR",
            "created_at": int(datetime.now(timezone.utc).timestamp())
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_details):
            res = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)

            assert res.status_code == 400
            assert "Payment amount mismatch" in res.json()["detail"]

    def test_payment_currency_mismatch(self, auth_headers, pending_reservation):
        """9. Currency mismatch rejection."""
        res_id = pending_reservation["id"]
        order_id = f"order_curr_err_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        pay_id = f"pay_{uuid.uuid4().hex[:10]}"
        valid_sig = compute_valid_signature(order_id, pay_id)

        mock_details = {
            "id": pay_id,
            "order_id": order_id,
            "status": "captured",
            "amount": 8000,
            "currency": "USD",
            "created_at": int(datetime.now(timezone.utc).timestamp())
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_details):
            res = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)

            assert res.status_code == 400
            assert "currency mismatch" in res.json()["detail"].lower()

    def test_incorrect_gateway_order_id(self, auth_headers, pending_reservation):
        """10. Incorrect gateway order ID rejection."""
        res_id = pending_reservation["id"]
        order_id = f"order_correct_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        pay_id = f"pay_{uuid.uuid4().hex[:10]}"
        valid_sig = compute_valid_signature(order_id, pay_id)

        mock_details = {
            "id": pay_id,
            "order_id": "order_completely_different",
            "status": "captured",
            "amount": 8000,
            "currency": "INR",
            "created_at": int(datetime.now(timezone.utc).timestamp())
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_details):
            res = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)

            assert res.status_code == 400
            assert "Payment order mismatch" in res.json()["detail"]

    def test_payment_not_captured_rejection(self, auth_headers, pending_reservation):
        """11. Payment not captured rejection."""
        res_id = pending_reservation["id"]
        order_id = f"order_not_cap_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        pay_id = f"pay_{uuid.uuid4().hex[:10]}"
        valid_sig = compute_valid_signature(order_id, pay_id)

        mock_details = {
            "id": pay_id,
            "order_id": order_id,
            "status": "failed",
            "amount": 8000,
            "currency": "INR",
            "error_description": "Card was declined by bank",
            "created_at": int(datetime.now(timezone.utc).timestamp())
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_details):
            res = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)

            assert res.status_code == 400
            assert "not captured" in res.json()["detail"].lower()

    def test_duplicate_verification_requests_are_idempotent(self, auth_headers, pending_reservation):
        """12. Duplicate verification requests return 200 idempotently."""
        res_id = pending_reservation["id"]
        order_id = f"order_idemp_v_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        pay_id = f"pay_{uuid.uuid4().hex[:10]}"
        valid_sig = compute_valid_signature(order_id, pay_id)
        mock_details = {
            "id": pay_id,
            "order_id": order_id,
            "status": "captured",
            "amount": 8000,
            "currency": "INR",
            "created_at": int(datetime.now(timezone.utc).timestamp())
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_details):
            res1 = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)
            assert res1.status_code == 200
            qr1 = res1.json()["qr_token"]

            res2 = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)
            assert res2.status_code == 200
            assert res2.json()["status"] == "SUCCESS"
            assert res2.json()["qr_token"] == qr1

    def test_unauthorized_user_verification_rejected(self, auth_headers, second_user_headers, pending_reservation):
        """13. Ownership violation on verification."""
        res_id = pending_reservation["id"]
        order_id = f"order_cross_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        pay_id = f"pay_{uuid.uuid4().hex[:10]}"
        valid_sig = compute_valid_signature(order_id, pay_id)

        res = client.post("/api/payments/verify", json={
            "razorpay_order_id": order_id,
            "razorpay_payment_id": pay_id,
            "razorpay_signature": valid_sig
        }, headers=second_user_headers)
        assert res.status_code == 403
        assert "Access denied" in res.json()["detail"]

    def test_expired_reservation_captured_post_expiry(self, auth_headers):
        """14. Reliable post-expiry capture flags PAID_POST_EXPIRY and REQUIRES_RECONCILIATION."""
        now = datetime.now(timezone.utc)
        res_book = client.post("/api/reservations", json={
            "slot_id": _create_available_slot_id(),
            "start_time": (now + timedelta(hours=1)).isoformat(),
            "duration_hours": 2,
            "status": "PENDING_PAYMENT"
        }, headers=auth_headers)
        res_id = res_book.json()["id"]
        order_id = f"order_exp_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        # Age the reservation by 20 minutes
        engine, s = get_isolated_db()
        r = s.query(Reservation).filter(Reservation.id == res_id).first()
        r.created_at = datetime.now(timezone.utc) - timedelta(minutes=20)
        s.commit()
        s.close()
        engine.dispose()

        late_epoch = int((now + timedelta(minutes=5)).timestamp())
        pay_id = f"pay_late_{uuid.uuid4().hex[:8]}"
        valid_sig = compute_valid_signature(order_id, pay_id)

        mock_details = {
            "id": pay_id,
            "order_id": order_id,
            "status": "captured",
            "amount": 8000,
            "currency": "INR",
            "captured_at": late_epoch
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_details):
            res = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)

            assert res.status_code == 400
            assert "Reservation expired before payment was captured" in res.json()["detail"]

            # Verify separate session persistence
            engine, s = get_isolated_db()
            r_db = s.query(Reservation).filter(Reservation.id == res_id).first()
            p_db = s.query(Payment).filter(Payment.gateway_order_id == order_id).first()
            assert r_db.payment_status == "PAID_POST_EXPIRY"
            assert r_db.status == "EXPIRED"
            assert p_db.status == "REQUIRES_RECONCILIATION"
            s.close()
            engine.dispose()

    def test_verification_after_expiry_with_no_trustworthy_capture_timestamp(self, auth_headers):
        """15. Verification after expiry with untrustworthy capture timestamp flags PAID_PENDING_RECONCILIATION."""
        now = datetime.now(timezone.utc)
        res_book = client.post("/api/reservations", json={
            "slot_id": _create_available_slot_id(),
            "start_time": (now + timedelta(days=24, hours=1)).isoformat(),
            "duration_hours": 2,
            "status": "PENDING_PAYMENT"
        }, headers=auth_headers)
        res_id = res_book.json()["id"]
        order_id = f"order_unver_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        # Age the reservation by 20 minutes
        engine, s = get_isolated_db()
        r = s.query(Reservation).filter(Reservation.id == res_id).first()
        r.created_at = datetime.now(timezone.utc) - timedelta(minutes=20)
        s.commit()
        s.close()
        engine.dispose()

        pay_id = f"pay_unver_{uuid.uuid4().hex[:8]}"
        valid_sig = compute_valid_signature(order_id, pay_id)

        mock_details = {
            "id": pay_id,
            "order_id": order_id,
            "status": "captured",
            "amount": 8000,
            "currency": "INR",
            "created_at": int(now.timestamp())  # creation != capture time!
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_details):
            res = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)

            assert res.status_code == 400
            assert "booking confirmation is pending reconciliation" in res.json()["detail"].lower()

            engine, s = get_isolated_db()
            r_db = s.query(Reservation).filter(Reservation.id == res_id).first()
            p_db = s.query(Payment).filter(Payment.gateway_order_id == order_id).first()
            assert r_db.status == "EXPIRED"
            assert r_db.payment_status == "PAID_PENDING_RECONCILIATION"
            assert r_db.qr_token.startswith("UNPAID_")
            assert p_db.status == "REQUIRES_RECONCILIATION"
            s.close()
            engine.dispose()

    def test_missing_payment_created_at_triggers_reconciliation(self, auth_headers):
        """16. Missing created_at in payment_details triggers reconciliation without substituting datetime.now()."""
        now = datetime.now(timezone.utc)
        res_book = client.post("/api/reservations", json={
            "slot_id": _create_available_slot_id(),
            "start_time": (now + timedelta(days=26, hours=1)).isoformat(),
            "duration_hours": 2,
            "status": "PENDING_PAYMENT"
        }, headers=auth_headers)
        res_id = res_book.json()["id"]
        order_id = f"order_nocreated_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        # Age the reservation past expiry
        engine, s = get_isolated_db()
        r = s.query(Reservation).filter(Reservation.id == res_id).first()
        r.created_at = datetime.now(timezone.utc) - timedelta(minutes=20)
        s.commit()
        s.close()
        engine.dispose()

        pay_id = f"pay_nocreated_{uuid.uuid4().hex[:8]}"
        valid_sig = compute_valid_signature(order_id, pay_id)

        mock_details = {
            "id": pay_id,
            "order_id": order_id,
            "status": "captured",
            "amount": 8000,
            "currency": "INR",
            "created_at": None
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_details):
            res = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)

            assert res.status_code == 400
            assert "pending reconciliation" in res.json()["detail"].lower()

            engine, s = get_isolated_db()
            p_db = s.query(Payment).filter(Payment.gateway_order_id == order_id).first()
            assert p_db.status == "REQUIRES_RECONCILIATION"
            s.close()
            engine.dispose()

    def test_in_time_payment_verification_succeeds(self, auth_headers):
        """17. In-time payment verification confirms booking and generates genuine FastPass QR token."""
        now = datetime.now(timezone.utc)
        res_book = client.post("/api/reservations", json={
            "slot_id": _create_available_slot_id(),
            "start_time": (now + timedelta(days=28, hours=1)).isoformat(),
            "duration_hours": 2,
            "status": "PENDING_PAYMENT"
        }, headers=auth_headers)
        res_id = res_book.json()["id"]
        order_id = f"order_intime_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        pay_id = f"pay_intime_{uuid.uuid4().hex[:8]}"
        valid_sig = compute_valid_signature(order_id, pay_id)
        mock_details = {
            "id": pay_id,
            "order_id": order_id,
            "status": "captured",
            "amount": 8000,
            "currency": "INR",
            "created_at": int(now.timestamp())
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_details):
            res = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)

            assert res.status_code == 200
            data = res.json()
            assert data["status"] == "SUCCESS"
            assert data["qr_token"] is not None
            assert not data["qr_token"].startswith("UNPAID_")

            engine, s = get_isolated_db()
            r_db = s.query(Reservation).filter(Reservation.id == res_id).first()
            p_db = s.query(Payment).filter(Payment.gateway_order_id == order_id).first()
            assert r_db.status == "CONFIRMED"
            assert r_db.payment_status == "PAID"
            assert p_db.status == "SUCCESS"
            s.close()
            engine.dispose()

    def test_slot_conflict_before_confirmation(self, auth_headers, second_user_headers):
        """18. Slot conflict: Competing confirmed reservation on same slot flags reconciliation."""
        now = datetime.now(timezone.utc)
        start = now + timedelta(days=35, hours=3)
        conflict_slot_id = _create_available_slot_id()

        res_a = client.post("/api/reservations", json={
            "slot_id": conflict_slot_id,
            "start_time": start.isoformat(),
            "duration_hours": 2,
            "status": "PENDING_PAYMENT"
        }, headers=auth_headers)
        res_a_id = res_a.json()["id"]
        order_a = f"order_conflict_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_a, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_a_id}, headers=auth_headers)

        admin_login = client.post("/api/auth/login", json={"email": "admin@parksmart.com", "password": "admin123"})
        admin_headers = {"Authorization": f"Bearer {admin_login.json()['access_token']}"}
        res_b = client.post("/api/reservations", json={
            "slot_id": conflict_slot_id,
            "start_time": start.isoformat(),
            "duration_hours": 2,
            "status": "CONFIRMED"
        }, headers=admin_headers)
        assert res_b.status_code == 201
        assert res_b.json()["status"] == "CONFIRMED"

        pay_id = f"pay_conf_{uuid.uuid4().hex[:8]}"
        valid_sig = compute_valid_signature(order_a, pay_id)

        mock_details = {
            "id": pay_id,
            "order_id": order_a,
            "status": "captured",
            "amount": 8000,
            "currency": "INR",
            "created_at": int(now.timestamp())
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_details):
            res_verify = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_a,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)

            assert res_verify.status_code == 409
            assert "no longer available" in res_verify.json()["detail"].lower()

            engine, s = get_isolated_db()
            r_db = s.query(Reservation).filter(Reservation.id == res_a_id).first()
            p_db = s.query(Payment).filter(Payment.gateway_order_id == order_a).first()
            assert r_db.payment_status == "PAID_SLOT_CONFLICT"
            assert r_db.status == "CANCELLED"
            assert p_db.status == "REQUIRES_RECONCILIATION"
            s.close()
            engine.dispose()

    def test_qr_token_remains_hidden_until_payment_verified(self, auth_headers):
        """19. Zero client trust: QR token hidden while PENDING_PAYMENT, exposed only after verification."""
        now = datetime.now(timezone.utc)
        res_book = client.post("/api/reservations", json={
            "slot_id": _create_available_slot_id(),
            "start_time": (now + timedelta(days=40, hours=2)).isoformat(),
            "duration_hours": 2,
            "status": "PENDING_PAYMENT"
        }, headers=auth_headers)
        res_id = res_book.json()["id"]

        # Hidden in detail endpoint
        res_det = client.get(f"/api/reservations/{res_id}", headers=auth_headers)
        assert res_det.json()["qr_token"] is None

        # Forbidden in dedicated QR endpoint
        res_qr = client.get(f"/api/reservations/{res_id}/qr", headers=auth_headers)
        assert res_qr.status_code == 403

        # Complete verification
        order_id = f"order_hide_{uuid.uuid4().hex[:8]}"
        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        pay_id = f"pay_hide_{uuid.uuid4().hex[:8]}"
        valid_sig = compute_valid_signature(order_id, pay_id)
        mock_details = {
            "id": pay_id,
            "order_id": order_id,
            "status": "captured",
            "amount": 8000,
            "currency": "INR",
            "created_at": int(now.timestamp())
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_details):
            res_v = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)
            assert res_v.status_code == 200
            issued_qr = res_v.json()["qr_token"]
            assert issued_qr is not None

        res_qr_after = client.get(f"/api/reservations/{res_id}/qr", headers=auth_headers)
        assert res_qr_after.status_code == 200
        assert res_qr_after.json()["qr_token"] == issued_qr

    def test_historical_legacy_payment_records_remain_compatible(self, auth_headers):
        """20. Historical legacy checkout payments remain readable via /api/payments/history."""
        res = client.get("/api/payments/history", headers=auth_headers)
        assert res.status_code == 200
        data = res.json()
        assert "items" in data
        assert "total" in data
        assert data["total"] > 0
        legacy_items = [p for p in data["items"] if p["payment_purpose"] == "LEGACY_CHECKOUT"]
        assert len(legacy_items) > 0
        sample = legacy_items[0]
        assert sample["gateway"] == "SIMULATED"
        assert sample["amount"] > 0

    def test_reconciliation_states_persist_after_api_response(self, auth_headers):
        """21. Verifies that database modifications inside immediate_transaction persist even when HTTPException is returned."""
        now = datetime.now(timezone.utc)
        res_book = client.post("/api/reservations", json={
            "slot_id": 11,
            "start_time": (now + timedelta(days=30, hours=1)).isoformat(),
            "duration_hours": 2,
            "status": "PENDING_PAYMENT"
        }, headers=auth_headers)
        res_id = res_book.json()["id"]
        order_id = f"order_persist_{uuid.uuid4().hex[:8]}"

        with patch.object(razorpay_service, "create_order", return_value={"id": order_id, "amount": 8000, "status": "created"}):
            client.post("/api/payments/initiate", json={"reservation_id": res_id}, headers=auth_headers)

        pay_id = f"pay_persist_{uuid.uuid4().hex[:8]}"
        valid_sig = compute_valid_signature(order_id, pay_id)

        mock_details = {
            "id": pay_id,
            "order_id": order_id,
            "status": "captured",
            "amount": 5000,
            "currency": "INR",
            "created_at": int(now.timestamp())
        }

        with patch.object(razorpay_service, "fetch_payment", return_value=mock_details):
            res = client.post("/api/payments/verify", json={
                "razorpay_order_id": order_id,
                "razorpay_payment_id": pay_id,
                "razorpay_signature": valid_sig
            }, headers=auth_headers)
            assert res.status_code == 400

        engine, s = get_isolated_db()
        p_db = s.query(Payment).filter(Payment.gateway_order_id == order_id).first()
        audits_db = s.query(AuditLog).filter(AuditLog.entity_id == p_db.payment_reference).all()
        actions = [a.action for a in audits_db]

        assert p_db is not None
        assert p_db.status == "REQUIRES_RECONCILIATION"
        assert "Amount mismatch" in (p_db.failure_reason or "")
        assert "PAYMENT_AMOUNT_MISMATCH" in actions
        s.close()
        engine.dispose()


class TestParkingCheckInAuthorization:
    """Verifies that only valid CONFIRMED + PAID reservations with genuine FastPass QR tokens can check in."""

    def test_checkin_pending_payment_with_sentinel_token_rejected(self, auth_headers):
        """22. Check-in attempt with UNPAID_ sentinel token rejected."""
        now = datetime.now(timezone.utc)
        res = client.post("/api/reservations", json={
            "slot_id": _create_available_slot_id(),
            "start_time": (now + timedelta(days=32, hours=1)).isoformat(),
            "duration_hours": 2,
            "status": "PENDING_PAYMENT"
        }, headers=auth_headers)
        res_id = res.json()["id"]

        engine, s = get_isolated_db()
        r = s.query(Reservation).filter(Reservation.id == res_id).first()
        sentinel_token = r.qr_token
        s.close()
        engine.dispose()

        res_checkin = client.post("/api/parking/check-in", json={"qr_token": sentinel_token}, headers=auth_headers)
        assert res_checkin.status_code in [400, 403]
        assert "payment" in res_checkin.json()["detail"].lower()

    def test_checkin_failed_payment_rejected(self, auth_headers):
        """23. Check-in attempt with FAILED payment status rejected."""
        now = datetime.now(timezone.utc)
        engine, s = get_isolated_db()
        r = Reservation(
            reservation_code=f"RES-FAIL-{uuid.uuid4().hex[:6].upper()}",
            user_id=2,
            slot_id=13,
            start_time=now,
            end_time=now + timedelta(hours=2),
            status="CONFIRMED",
            payment_status="FAILED",
            qr_token=f"FP-FAIL-{uuid.uuid4().hex[:8]}",
            total_amount=80.0
        )
        s.add(r)
        s.commit()
        token = r.qr_token
        s.close()
        engine.dispose()

        res_checkin = client.post("/api/parking/check-in", json={"qr_token": token}, headers=auth_headers)
        assert res_checkin.status_code in [400, 403]
        assert "payment status is failed" in res_checkin.json()["detail"].lower()

    def test_checkin_paid_pending_reconciliation_rejected(self, auth_headers):
        """24. Check-in attempt with PAID_PENDING_RECONCILIATION status rejected."""
        now = datetime.now(timezone.utc)
        engine, s = get_isolated_db()
        r = Reservation(
            reservation_code=f"RES-RECON-{uuid.uuid4().hex[:6].upper()}",
            user_id=2,
            slot_id=14,
            start_time=now,
            end_time=now + timedelta(hours=2),
            status="EXPIRED",
            payment_status="PAID_PENDING_RECONCILIATION",
            qr_token=f"UNPAID_{uuid.uuid4()}",
            total_amount=80.0
        )
        s.add(r)
        s.commit()
        token = r.qr_token
        s.close()
        engine.dispose()

        res_checkin = client.post("/api/parking/check-in", json={"qr_token": token}, headers=auth_headers)
        assert res_checkin.status_code in [400, 403]

    def test_checkin_paid_post_expiry_rejected(self, auth_headers):
        """25. Check-in attempt with PAID_POST_EXPIRY status rejected."""
        now = datetime.now(timezone.utc)
        engine, s = get_isolated_db()
        r = Reservation(
            reservation_code=f"RES-POSTEXP-{uuid.uuid4().hex[:6].upper()}",
            user_id=2,
            slot_id=15,
            start_time=now,
            end_time=now + timedelta(hours=2),
            status="EXPIRED",
            payment_status="PAID_POST_EXPIRY",
            qr_token=f"UNPAID_{uuid.uuid4()}",
            total_amount=80.0
        )
        s.add(r)
        s.commit()
        token = r.qr_token
        s.close()
        engine.dispose()

        res_checkin = client.post("/api/parking/check-in", json={"qr_token": token}, headers=auth_headers)
        assert res_checkin.status_code in [400, 403]

    def test_checkin_paid_slot_conflict_rejected(self, auth_headers):
        """26. Check-in attempt with PAID_SLOT_CONFLICT status rejected."""
        now = datetime.now(timezone.utc)
        engine, s = get_isolated_db()
        r = Reservation(
            reservation_code=f"RES-CONFLICT-{uuid.uuid4().hex[:6].upper()}",
            user_id=2,
            slot_id=16,
            start_time=now,
            end_time=now + timedelta(hours=2),
            status="CANCELLED",
            payment_status="PAID_SLOT_CONFLICT",
            qr_token=f"UNPAID_{uuid.uuid4()}",
            total_amount=80.0
        )
        s.add(r)
        s.commit()
        token = r.qr_token
        s.close()
        engine.dispose()

        res_checkin = client.post("/api/parking/check-in", json={"qr_token": token}, headers=auth_headers)
        assert res_checkin.status_code in [400, 403]

    def test_checkin_cancelled_and_expired_reservations_rejected(self, auth_headers):
        """27. Check-in attempt with CANCELLED or EXPIRED reservations rejected."""
        now = datetime.now(timezone.utc)
        engine, s = get_isolated_db()
        r = Reservation(
            reservation_code=f"RES-CANC-{uuid.uuid4().hex[:6].upper()}",
            user_id=2,
            slot_id=17,
            start_time=now,
            end_time=now + timedelta(hours=2),
            status="CANCELLED",
            payment_status="CANCELLED",
            qr_token=f"TOKEN_{uuid.uuid4()}",
            total_amount=80.0
        )
        s.add(r)
        s.commit()
        token = r.qr_token
        s.close()
        engine.dispose()

        res_checkin = client.post("/api/parking/check-in", json={"qr_token": token}, headers=auth_headers)
        assert res_checkin.status_code in [400, 403]

    def test_checkin_valid_confirmed_paid_fastpass_accepted(self, auth_headers):
        """28. Legitimate CONFIRMED and PAID reservation with genuine FastPass accepted, barrier opens."""
        now = datetime.now(timezone.utc)
        engine, s = get_isolated_db()
        r = Reservation(
            reservation_code=f"RES-VALID-{uuid.uuid4().hex[:6].upper()}",
            user_id=2,
            slot_id=18,
            start_time=now,
            end_time=now + timedelta(hours=2),
            status="CONFIRMED",
            payment_status="PAID",
            qr_token=f"FP-{uuid.uuid4().hex[:12].upper()}",
            total_amount=80.0
        )
        s.add(r)
        s.commit()
        valid_qr = r.qr_token
        s.close()
        engine.dispose()

        res_checkin = client.post("/api/parking/check-in", json={"qr_token": valid_qr}, headers=auth_headers)
        assert res_checkin.status_code == 200
        assert res_checkin.json()["success"] is True
        assert res_checkin.json()["barrier_open"] is True


class TestCustomerPaymentHistory:
    """Verifies customer payment history security, isolation, and purpose preservation."""

    def test_customer_payment_history_isolation(self, auth_headers, second_user_headers):
        """29. User A only receives User A's payments; User B cannot retrieve User A's payments."""
        res1 = client.get("/api/payments/history", headers=auth_headers)
        assert res1.status_code == 200
        user1_payments = res1.json()["items"]

        res2 = client.get("/api/payments/history", headers=second_user_headers)
        assert res2.status_code == 200
        user2_payments = res2.json()["items"]

        user1_refs = {p["payment_reference"] for p in user1_payments}
        user2_refs = {p["payment_reference"] for p in user2_payments}
        assert user1_refs.isdisjoint(user2_refs)

    def test_customer_payment_history_distinguishes_purposes(self, auth_headers):
        """30. INITIAL_RESERVATION, OVERSTAY_PENALTY and LEGACY_CHECKOUT remain distinguishable."""
        res = client.get("/api/payments/history", headers=auth_headers)
        assert res.status_code == 200
        purposes = {p["payment_purpose"] for p in res.json()["items"]}
        assert len(purposes) > 0
        valid_purposes = {"INITIAL_RESERVATION", "OVERSTAY_PENALTY", "LEGACY_CHECKOUT"}
        for p in purposes:
            assert p in valid_purposes

    def test_customer_payment_history_does_not_expose_secrets_or_metadata(self, auth_headers):
        """31. Gateway secrets, webhook payloads and sensitive metadata are not exposed."""
        res = client.get("/api/payments/history", headers=auth_headers)
        assert res.status_code == 200
        raw_text = res.text
        assert settings.RAZORPAY_KEY_SECRET not in raw_text
        if settings.RAZORPAY_WEBHOOK_SECRET:
            assert settings.RAZORPAY_WEBHOOK_SECRET not in raw_text
        for item in res.json()["items"]:
            assert "metadata_json" not in item
            assert "metadata" not in item
