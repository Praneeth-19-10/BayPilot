import pytest
import uuid
from decimal import Decimal
from datetime import datetime, timedelta, timezone
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.main import app
from backend.app.core.config import settings
from backend.app.models.entities import (
    Reservation, ParkingSlot, Vehicle, User, Mall, Floor, Payment, ParkingSession, SessionStatus
)
from backend.tests.conftest import TEST_DB

client = TestClient(app)

_user_counter = 900

def get_isolated_db():
    engine = create_engine(f"sqlite:///{TEST_DB}", connect_args={"check_same_thread": False})
    SessionLocal = sessionmaker(bind=engine)
    return engine, SessionLocal()

def get_auth_token(email: str = "demo@parksmart.com", password: str = "password123"):
    res = client.post("/api/auth/login", json={"email": email, "password": password})
    assert res.status_code == 200, f"Login failed for {email}: {res.text}"
    return res.json()["access_token"]

def get_admin_token():
    res = client.post("/api/auth/login", json={"email": "admin@parksmart.com", "password": "admin123"})
    assert res.status_code == 200, f"Admin login failed: {res.text}"
    return res.json()["access_token"]

def create_unique_customer(db):
    global _user_counter
    _user_counter += 1
    from backend.app.core.security import get_password_hash
    user = User(
        email=f"cust_m2c_{_user_counter}_{uuid.uuid4().hex[:4]}@test.com",
        hashed_password=get_password_hash("password123"),
        full_name=f"Customer M2C {_user_counter}",
        role="customer"
    )
    db.add(user)
    db.commit()
    db.refresh(user)

    v = Vehicle(
        user_id=user.id,
        license_plate=f"KA 04 M2C {_user_counter:04d}",
        vehicle_type="car",
        is_default=True
    )
    db.add(v)
    db.commit()
    db.refresh(v)
    return user, v


def test_checkin_requires_confirmed_paid_reservation():
    """Verify that only confirmed and paid reservations with genuine QR tokens can check in."""
    _, db = get_isolated_db()
    try:
        user, vehicle = create_unique_customer(db)
        token = get_auth_token(user.email, "password123")
        headers = {"Authorization": f"Bearer {token}"}

        # Find an available slot not used by other test suites (id >= 10)
        slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 10, ParkingSlot.physical_status == "AVAILABLE").first()
        if not slot:
            slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 10).first()
        assert slot is not None

        # 1. Customer creates a reservation (which is strictly PENDING_PAYMENT)
        res_create = client.post("/api/reservations", json={
            "slot_id": slot.id,
            "duration_hours": 2,
            "vehicle_id": vehicle.id
        }, headers=headers)
        assert res_create.status_code == 201
        hold_data = res_create.json()
        # Per Milestone 2B security corrections, qr_token is masked as None in customer responses
        assert hold_data["qr_token"] is None

        # Inspect DB record to verify the UNPAID_ sentinel token was stored
        db_res = db.query(Reservation).filter(Reservation.id == hold_data["id"]).first()
        assert db_res is not None
        unpaid_qr = db_res.qr_token
        assert unpaid_qr.startswith("UNPAID_")

        # 2. Attempt check-in with UNPAID_ sentinel token -> strictly rejected with 403
        res_fail1 = client.post("/api/parking/check-in", json={
            "qr_token": unpaid_qr,
            "gate_id": "MAIN_GATE_01"
        }, headers=headers)
        assert res_fail1.status_code == 403
        assert "Payment has not been completed" in res_fail1.json()["detail"]

        # 3. Attempt check-in with arbitrary non-existent QR token -> 404
        res_fail2 = client.post("/api/parking/check-in", json={
            "qr_token": "FAKE_TOKEN_999",
            "gate_id": "MAIN_GATE_01"
        }, headers=headers)
        assert res_fail2.status_code == 404

        # 4. Create an authorized confirmed & paid reservation
        now = datetime.now(timezone.utc)
        genuine_qr = f"FP-M2C-{uuid.uuid4().hex[:12].upper()}"
        res_confirmed = Reservation(
            reservation_code=f"RES-{uuid.uuid4().hex[:8].upper()}",
            user_id=user.id,
            slot_id=slot.id,
            vehicle_id=vehicle.id,
            start_time=now - timedelta(minutes=5),
            end_time=now + timedelta(hours=2),
            status="CONFIRMED",
            payment_status="PAID",
            qr_token=genuine_qr,
            total_amount=80.0
        )
        db.add(res_confirmed)
        db.commit()
        db.refresh(res_confirmed)

        # 5. Check in with genuine QR -> 200 OK, barrier open
        res_checkin = client.post("/api/parking/check-in", json={
            "qr_token": genuine_qr,
            "gate_id": "MAIN_GATE_01"
        }, headers=headers)
        assert res_checkin.status_code == 200
        checkin_data = res_checkin.json()
        assert checkin_data["success"] is True
        assert checkin_data["barrier_open"] is True
        assert checkin_data["slot_code"] == slot.slot_code

        # Confirm slot physical status updated to OCCUPIED
        db.refresh(slot)
        assert slot.physical_status == "OCCUPIED"

        # Confirm reservation status updated to CHECKED_IN
        db.refresh(res_confirmed)
        assert res_confirmed.status == "CHECKED_IN"

        # 6. Attempt duplicate check-in -> 400 Bad Request
        res_dup = client.post("/api/parking/check-in", json={
            "qr_token": genuine_qr,
            "gate_id": "MAIN_GATE_01"
        }, headers=headers)
        assert res_dup.status_code == 400
        assert "Duplicate scan" in res_dup.json()["detail"]

    finally:
        db.query(ParkingSession).filter(ParkingSession.user_id == user.id).delete()
        db.query(Reservation).filter(Reservation.user_id == user.id).delete()
        if slot:
            slot.physical_status = "AVAILABLE"
        db.commit()
        db.close()


def test_active_session_authoritative_contract_and_read_only_safety():
    """Verify that GET /api/parking/sessions/active returns the complete contract with zero mutations."""
    _, db = get_isolated_db()
    slot = None
    user = None
    try:
        user, vehicle = create_unique_customer(db)
        token = get_auth_token(user.email, "password123")
        headers = {"Authorization": f"Bearer {token}"}

        # 1. Before check-in: no active session returns null
        res_empty = client.get("/api/parking/sessions/active", headers=headers)
        assert res_empty.status_code == 200
        assert res_empty.json() is None

        # 2. Setup confirmed booking & check-in
        slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 10, ParkingSlot.physical_status == "AVAILABLE").first()
        if not slot:
            slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 10).first()
        now = datetime.now(timezone.utc)
        genuine_qr = f"FP-M2C-ACTIVE-{uuid.uuid4().hex[:8].upper()}"
        res_confirmed = Reservation(
            reservation_code=f"RES-{uuid.uuid4().hex[:8].upper()}",
            user_id=user.id,
            slot_id=slot.id,
            vehicle_id=vehicle.id,
            start_time=now - timedelta(minutes=10),
            end_time=now + timedelta(hours=2),
            status="CONFIRMED",
            payment_status="PAID",
            qr_token=genuine_qr,
            total_amount=80.0
        )
        db.add(res_confirmed)
        db.commit()

        checkin_res = client.post("/api/parking/check-in", json={"qr_token": genuine_qr}, headers=headers)
        assert checkin_res.status_code == 200
        session_id = checkin_res.json()["session_id"]

        # 3. Fetch active session
        res_active = client.get("/api/parking/sessions/active", headers=headers)
        assert res_active.status_code == 200
        active_data = res_active.json()
        assert active_data is not None
        assert active_data["id"] == session_id
        assert active_data["status"] == "ACTIVE"
        assert active_data["slot_code"] == slot.slot_code
        assert active_data["server_current_time"] is not None
        assert active_data["entry_time"] is not None
        assert active_data["is_late_departure"] is False
        assert active_data["is_within_grace"] is False
        assert active_data["is_overstay"] is False
        assert float(active_data["overstay_penalty_fee"]) == 0.0

        # Verify zero checkout payments were created
        legacy_payments = db.query(Payment).filter(
            Payment.session_id == session_id,
            Payment.payment_purpose == "LEGACY_CHECKOUT"
        ).all()
        assert len(legacy_payments) == 0

        # Verify session actual_exit_time is still None
        sess = db.query(ParkingSession).filter(ParkingSession.id == session_id).first()
        assert sess.actual_exit_time is None
        assert sess.status == SessionStatus.ACTIVE.value

    finally:
        if user:
            db.query(ParkingSession).filter(ParkingSession.user_id == user.id).delete()
            db.query(Reservation).filter(Reservation.user_id == user.id).delete()
        if slot:
            slot.physical_status = "AVAILABLE"
        db.commit()
        db.close()


def test_active_session_dynamic_overstay_valuation():
    """Verify that grace buffer and overstay billing calculate dynamically without altering DB."""
    _, db = get_isolated_db()
    slot = None
    user = None
    try:
        user, vehicle = create_unique_customer(db)
        token = get_auth_token(user.email, "password123")
        headers = {"Authorization": f"Bearer {token}"}

        slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 10, ParkingSlot.physical_status == "AVAILABLE").first()
        if not slot:
            slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 10).first()
        now = datetime.now(timezone.utc)
        genuine_qr = f"FP-M2C-OVERSTAY-{uuid.uuid4().hex[:8].upper()}"
        res_confirmed = Reservation(
            reservation_code=f"RES-{uuid.uuid4().hex[:8].upper()}",
            user_id=user.id,
            slot_id=slot.id,
            vehicle_id=vehicle.id,
            start_time=now - timedelta(hours=2),
            end_time=now + timedelta(hours=1),
            status="CONFIRMED",
            payment_status="PAID",
            qr_token=genuine_qr,
            total_amount=80.0
        )
        db.add(res_confirmed)
        db.commit()

        checkin_res = client.post("/api/parking/check-in", json={"qr_token": genuine_qr}, headers=headers)
        assert checkin_res.status_code == 200
        session_id = checkin_res.json()["session_id"]

        # Case A: Simulate 5 minutes past booked end time (within 15-min grace)
        res_confirmed.end_time = (now - timedelta(minutes=5)).replace(tzinfo=None)
        db.commit()

        res_grace = client.get("/api/parking/sessions/active", headers=headers)
        assert res_grace.status_code == 200
        grace_data = res_grace.json()
        assert grace_data["is_late_departure"] is True
        assert grace_data["is_within_grace"] is True
        assert grace_data["is_overstay"] is False
        assert float(grace_data["overstay_penalty_fee"]) == 0.0

        # Case B: Simulate 35 minutes past booked end time (15-min grace applied, 20 min chargeable = 2 blocks = ₹60)
        res_confirmed.end_time = (now - timedelta(minutes=35)).replace(tzinfo=None)
        db.commit()

        res_over = client.get("/api/parking/sessions/active", headers=headers)
        assert res_over.status_code == 200
        over_data = res_over.json()
        assert over_data["is_late_departure"] is True
        assert over_data["is_within_grace"] is False
        assert over_data["is_overstay"] is True
        assert over_data["chargeable_overstay_minutes"] == 20
        assert float(over_data["overstay_penalty_fee"]) == 60.0

        # Check that session record in DB was NOT mutated
        sess = db.query(ParkingSession).filter(ParkingSession.id == session_id).first()
        assert sess.status == SessionStatus.ACTIVE.value
        assert sess.actual_exit_time is None
        assert sess.overstay_penalty_fee == Decimal("0.00")

    finally:
        if user:
            db.query(ParkingSession).filter(ParkingSession.user_id == user.id).delete()
            db.query(Reservation).filter(Reservation.user_id == user.id).delete()
        if slot:
            slot.physical_status = "AVAILABLE"
        db.commit()
        db.close()
