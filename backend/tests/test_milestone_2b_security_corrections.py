import pytest
import uuid
from decimal import Decimal
from datetime import datetime, timedelta, timezone
from concurrent.futures import ThreadPoolExecutor
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.main import app
from backend.app.core.config import settings
from backend.app.models.entities import Reservation, ParkingSlot, Vehicle, User, Mall, Floor, Payment
from backend.tests.conftest import TEST_DB

client = TestClient(app)

_user_counter = 800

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
        email=f"cust_sec_{_user_counter}_{uuid.uuid4().hex[:4]}@test.com",
        hashed_password=get_password_hash("password123"),
        full_name=f"Customer Sec {_user_counter}",
        role="customer"
    )
    db.add(user)
    db.commit()
    db.refresh(user)
    return user

@pytest.fixture
def fresh_slot():
    engine, db = get_isolated_db()
    try:
        floor = db.query(Floor).filter(Floor.id == 1).first()
        if not floor:
            floor = db.query(Floor).first()

        slot = ParkingSlot(
            floor_id=floor.id,
            slot_code=f"S{uuid.uuid4().hex[:4].upper()}",
            bay_type="standard",
            physical_status="AVAILABLE",
            is_active=True
        )
        db.add(slot)
        db.commit()
        db.refresh(slot)
        slot_id = slot.id
    finally:
        db.close()
        engine.dispose()

    yield slot_id

    engine, clean_db = get_isolated_db()
    try:
        clean_db.query(Payment).filter(Payment.reservation_id.in_(
            clean_db.query(Reservation.id).filter(Reservation.slot_id == slot_id)
        )).delete(synchronize_session=False)
        clean_db.query(Reservation).filter(Reservation.slot_id == slot_id).delete()
        s = clean_db.query(ParkingSlot).filter(ParkingSlot.id == slot_id).first()
        if s:
            clean_db.delete(s)
        clean_db.commit()
    finally:
        clean_db.close()
        engine.dispose()


# =========================================================================
# 1. CRITICAL — Prevent Unpaid Confirmed Reservations
# =========================================================================

def test_sec_01_customer_omits_status_forces_pending_hold(fresh_slot):
    """When a customer omits status, the server must force PENDING_PAYMENT and PENDING."""
    cust_token = get_auth_token()
    headers = {"Authorization": f"Bearer {cust_token}"}

    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 2,
        "license_plate": "KA 01 OMIT 01"
    }, headers=headers)

    assert res.status_code == 201, res.text
    data = res.json()
    assert data["status"] == "PENDING_PAYMENT"
    assert data["payment_status"] == "PENDING"
    assert data["qr_token"] is None
    assert data["expires_at"] is not None


def test_sec_02_customer_submits_confirmed_forces_pending_hold(fresh_slot):
    """A customer submitting status='CONFIRMED' MUST NOT get a confirmed paid pass."""
    cust_token = get_auth_token()
    headers = {"Authorization": f"Bearer {cust_token}"}

    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 2,
        "license_plate": "KA 01 CONF 02",
        "status": "CONFIRMED"
    }, headers=headers)

    assert res.status_code == 201, res.text
    data = res.json()
    assert data["status"] == "PENDING_PAYMENT"
    assert data["payment_status"] == "PENDING"
    assert data["qr_token"] is None


def test_sec_03_customer_submits_paid_in_payload_ignored(fresh_slot):
    """A customer submitting extra payment_status or status='PAID' cannot bypass payment."""
    cust_token = get_auth_token()
    headers = {"Authorization": f"Bearer {cust_token}"}

    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 2,
        "license_plate": "KA 01 PAID 03",
        "status": "PAID"
    }, headers=headers)

    assert res.status_code == 201, res.text
    data = res.json()
    assert data["status"] == "PENDING_PAYMENT"
    assert data["payment_status"] == "PENDING"
    assert data["qr_token"] is None


def test_sec_04_customer_cannot_obtain_genuine_qr_token(fresh_slot):
    """Customer-created reservations must have sentinel internal token and null in API response."""
    cust_token = get_auth_token()
    headers = {"Authorization": f"Bearer {cust_token}"}

    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 1,
        "license_plate": "KA 01 NOQR 04"
    }, headers=headers)

    assert res.status_code == 201
    res_id = res.json()["id"]
    assert res.json()["qr_token"] is None

    # Verify directly in DB that internal token is UNPAID sentinel
    engine, db = get_isolated_db()
    try:
        r = db.query(Reservation).filter(Reservation.id == res_id).first()
        assert r.qr_token.startswith("UNPAID_")
    finally:
        db.close()
        engine.dispose()

    # QR pass endpoint returns 403
    qr_res = client.get(f"/api/reservations/{res_id}/qr", headers=headers)
    assert qr_res.status_code == 403


def test_sec_05_admin_can_create_confirmed_booking(fresh_slot):
    """Legitimate internal/admin authorization allows creating CONFIRMED paid bookings."""
    admin_token = get_admin_token()
    headers = {"Authorization": f"Bearer {admin_token}"}

    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 2,
        "license_plate": "KA 01 ADMN 05",
        "status": "CONFIRMED"
    }, headers=headers)

    assert res.status_code == 201, res.text
    data = res.json()
    assert data["status"] == "CONFIRMED"
    assert data["payment_status"] == "PAID"
    assert data["qr_token"] is not None
    assert data["qr_token"].startswith("PKSM-")


# =========================================================================
# 2. CRITICAL — Restrict Cancellation of Paid Reservations
# =========================================================================

def test_sec_06_cancel_confirmed_paid_reservation_rejected_with_409(fresh_slot):
    """Confirmed paid reservation cannot be cancelled via unpaid hold release (returns 409)."""
    admin_token = get_admin_token()
    headers = {"Authorization": f"Bearer {admin_token}"}

    # Admin creates confirmed paid booking
    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 2,
        "license_plate": "KA 01 PAID 06",
        "status": "CONFIRMED"
    }, headers=headers)
    assert res.status_code == 201
    res_id = res.json()["id"]

    # Attempt to cancel via unpaid-hold release endpoint
    cancel_res = client.post(f"/api/reservations/{res_id}/cancel", headers=headers)
    assert cancel_res.status_code == 409
    assert "refund workflow" in cancel_res.json()["detail"].lower()


def test_sec_07_cancel_reservation_with_active_payment_rejected(fresh_slot):
    """Reservation with associated payment requiring reconciliation returns 409."""
    cust_token = get_auth_token()
    headers = {"Authorization": f"Bearer {cust_token}"}

    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 2,
        "license_plate": "KA 01 RECON 07"
    }, headers=headers)
    assert res.status_code == 201
    res_id = res.json()["id"]

    # Attach payment in REQUIRES_RECONCILIATION
    engine, db = get_isolated_db()
    try:
        user = db.query(User).filter(User.email == "demo@parksmart.com").first()
        payment = Payment(
            reservation_id=res_id,
            user_id=user.id,
            amount=80.0,
            currency="INR",
            payment_method="RAZORPAY",
            transaction_reference="TXN_TEST_RECON",
            status="REQUIRES_RECONCILIATION",
            payment_reference="PAY_REF_TEST"
        )
        db.add(payment)
        db.commit()
    finally:
        db.close()
        engine.dispose()

    cancel_res = client.post(f"/api/reservations/{res_id}/cancel", headers=headers)
    assert cancel_res.status_code == 409
    assert "reconciliation" in cancel_res.json()["detail"].lower()


def test_sec_08_cancel_expired_hold_rejected(fresh_slot):
    """Attempting to cancel an already expired hold returns 400."""
    cust_token = get_auth_token()
    headers = {"Authorization": f"Bearer {cust_token}"}

    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 1,
        "license_plate": "KA 01 EXP 08"
    }, headers=headers)
    assert res.status_code == 201
    res_id = res.json()["id"]

    # Age created_at to 20 minutes ago
    engine, db = get_isolated_db()
    try:
        r = db.query(Reservation).filter(Reservation.id == res_id).first()
        r.created_at = datetime.now(timezone.utc) - timedelta(minutes=20)
        db.commit()
    finally:
        db.close()
        engine.dispose()

    cancel_res = client.post(f"/api/reservations/{res_id}/cancel", headers=headers)
    assert cancel_res.status_code == 400
    assert "expired" in cancel_res.json()["detail"].lower()


# =========================================================================
# 3. HIGH — Concurrency with Immediate Transaction
# =========================================================================

def test_sec_09_cancellation_racing_with_slot_re_reservation(fresh_slot):
    """Verify concurrent cancellation and re-reservation under immediate_transaction."""
    cust_token = get_auth_token()
    headers = {"Authorization": f"Bearer {cust_token}"}

    # Create hold
    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 2,
        "license_plate": "KA 01 RACE 09"
    }, headers=headers)
    assert res.status_code == 201
    hold_id = res.json()["id"]

    def do_cancel():
        c = TestClient(app)
        return c.post(f"/api/reservations/{hold_id}/cancel", headers=headers).status_code

    def do_reserve():
        c = TestClient(app)
        return c.post("/api/reservations", json={
            "slot_id": fresh_slot,
            "duration_hours": 2,
            "license_plate": "KA 01 NEW 09"
        }, headers=headers).status_code

    with ThreadPoolExecutor(max_workers=2) as executor:
        f1 = executor.submit(do_cancel)
        f2 = executor.submit(do_reserve)
        r1, r2 = f1.result(), f2.result()

    # The cancel should succeed (200)
    assert r1 == 200, f"Cancel failed: {r1}"
    # The reserve either succeeds (201 if after cancel) or fails (409 if before cancel)
    assert r2 in (201, 409), f"Unexpected reserve code: {r2}"


# =========================================================================
# 4. HIGH — Duration Validation
# =========================================================================

@pytest.mark.parametrize("duration", [1, 2, 12, 24])
def test_sec_10_valid_duration_boundaries(fresh_slot, duration):
    """Valid durations (1 to 24 hours) succeed."""
    cust_token = get_auth_token()
    headers = {"Authorization": f"Bearer {cust_token}"}

    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": duration,
        "license_plate": f"KA 01 DUR {duration}"
    }, headers=headers)
    assert res.status_code == 201


@pytest.mark.parametrize("invalid_duration", [0, -1, -5, 25, 100])
def test_sec_11_invalid_duration_boundaries_rejected(fresh_slot, invalid_duration):
    """Invalid durations (<=0 or >24) are rejected with 422 or 400."""
    cust_token = get_auth_token()
    headers = {"Authorization": f"Bearer {cust_token}"}

    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": invalid_duration,
        "license_plate": "KA 01 BAD DUR"
    }, headers=headers)
    assert res.status_code in (400, 422), f"Expected rejection for {invalid_duration}: {res.status_code}"


# =========================================================================
# 5. HIGH — Monetary Precision with Decimal Arithmetic
# =========================================================================

def test_sec_12_monetary_calculation_precision(fresh_slot):
    """Verify Decimal arithmetic precision with fractional rates."""
    engine, db = get_isolated_db()
    mall_id = None
    original_rate = 40.0
    try:
        slot = db.query(ParkingSlot).filter(ParkingSlot.id == fresh_slot).first()
        floor = db.query(Floor).filter(Floor.id == slot.floor_id).first()
        mall_id = floor.mall_id
        mall = db.query(Mall).filter(Mall.id == mall_id).first()
        original_rate = mall.base_hourly_rate
        # Set fractional rate that would suffer from float binary representation
        mall.base_hourly_rate = 45.55
        db.commit()
    finally:
        db.close()
        engine.dispose()

    try:
        cust_token = get_auth_token()
        headers = {"Authorization": f"Bearer {cust_token}"}

        # 45.55 * 3 = 136.65
        res = client.post("/api/reservations", json={
            "slot_id": fresh_slot,
            "duration_hours": 3,
            "license_plate": "KA 01 DEC 12"
        }, headers=headers)

        assert res.status_code == 201
        assert res.json()["total_amount"] == 136.65
    finally:
        # Restore rate
        engine, db = get_isolated_db()
        try:
            m = db.query(Mall).filter(Mall.id == mall_id).first()
            if m:
                m.base_hourly_rate = original_rate
                db.commit()
        finally:
            db.close()
            engine.dispose()
