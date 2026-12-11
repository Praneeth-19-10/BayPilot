import pytest
import uuid
from datetime import datetime, timedelta, timezone
from concurrent.futures import ThreadPoolExecutor
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.main import app
from backend.app.core.config import settings
from backend.app.models.entities import Reservation, ParkingSlot, Vehicle, User, Mall, Floor
from backend.tests.conftest import TEST_DB

client = TestClient(app)

_user_counter = 700

def get_isolated_db():
    engine = create_engine(f"sqlite:///{TEST_DB}", connect_args={"check_same_thread": False})
    SessionLocal = sessionmaker(bind=engine)
    return engine, SessionLocal()

def get_auth_token(email: str = "demo@parksmart.com", password: str = "password123"):
    res = client.post("/api/auth/login", json={"email": email, "password": password})
    assert res.status_code == 200, f"Login failed for {email}: {res.text}"
    return res.json()["access_token"]

def create_unique_customer(db):
    global _user_counter
    _user_counter += 1
    from backend.app.core.security import get_password_hash
    user = User(
        email=f"cust_m2b_{_user_counter}_{uuid.uuid4().hex[:4]}@test.com",
        hashed_password=get_password_hash("password123"),
        full_name=f"Customer {_user_counter}",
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
            slot_code=f"T{uuid.uuid4().hex[:4].upper()}",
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
        clean_db.query(Reservation).filter(Reservation.slot_id == slot_id).delete()
        s = clean_db.query(ParkingSlot).filter(ParkingSlot.id == slot_id).first()
        if s:
            clean_db.delete(s)
        clean_db.commit()
    finally:
        clean_db.close()
        engine.dispose()


def test_m2b_01_create_pending_hold_on_available_slot(fresh_slot):
    token = get_auth_token()
    headers = {"Authorization": f"Bearer {token}"}

    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 2,
        "license_plate": "KA 01 AB 1234",
        "status": "PENDING_PAYMENT"
    }, headers=headers)

    assert res.status_code == 201, res.text
    data = res.json()
    assert data["status"] == "PENDING_PAYMENT"
    assert data["payment_status"] == "PENDING"
    assert data["qr_token"] is None  # Masked!
    assert data["expires_at"] is not None
    assert data["hold_duration_minutes"] == 15
    assert data["total_amount"] > 0


def test_m2b_02_create_hold_on_occupied_slot_fails(fresh_slot):
    token = get_auth_token()
    headers = {"Authorization": f"Bearer {token}"}

    engine, db = get_isolated_db()
    try:
        slot = db.query(ParkingSlot).filter(ParkingSlot.id == fresh_slot).first()
        slot.physical_status = "OCCUPIED"
        db.commit()
    finally:
        db.close()
        engine.dispose()

    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 1,
        "license_plate": "KA 01 CD 5678",
        "status": "PENDING_PAYMENT"
    }, headers=headers)

    assert res.status_code in (400, 409), res.text


def test_m2b_03_create_hold_on_already_held_slot_fails(fresh_slot):
    token = get_auth_token()
    headers = {"Authorization": f"Bearer {token}"}

    # Hold 1
    res1 = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 2,
        "license_plate": "KA 01 AB 1111",
        "status": "PENDING_PAYMENT"
    }, headers=headers)
    assert res1.status_code == 201, res1.text

    # Hold 2 for same slot in overlapping time
    res2 = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 2,
        "license_plate": "KA 01 AB 2222",
        "status": "PENDING_PAYMENT"
    }, headers=headers)
    assert res2.status_code == 409
    assert "reserved by another customer" in res2.json()["detail"].lower()


def test_m2b_04_create_hold_on_expired_hold_slot_succeeds(fresh_slot):
    token = get_auth_token()
    headers = {"Authorization": f"Bearer {token}"}

    engine, db = get_isolated_db()
    try:
        user = db.query(User).filter(User.email == "demo@parksmart.com").first()
        past_time = datetime.now(timezone.utc) - timedelta(minutes=20)
        expired_res = Reservation(
            reservation_code=f"RES-EXP-{uuid.uuid4().hex[:6]}",
            user_id=user.id,
            slot_id=fresh_slot,
            start_time=past_time,
            end_time=past_time + timedelta(hours=2),
            status="PENDING_PAYMENT",
            payment_status="PENDING",
            qr_token=f"UNPAID_EXP_{uuid.uuid4().hex}",
            total_amount=80.0,
            created_at=past_time
        )
        db.add(expired_res)
        db.commit()
    finally:
        db.close()
        engine.dispose()

    # Since hold expired (>15 min ago), new customer should succeed
    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 2,
        "license_plate": "KA 01 AB 3333",
        "status": "PENDING_PAYMENT"
    }, headers=headers)
    assert res.status_code == 201, res.text


def test_m2b_05_concurrent_hold_race_condition_under_immediate_tx(fresh_slot):
    token = get_auth_token()
    headers = {"Authorization": f"Bearer {token}"}

    def try_reserve(plate):
        c = TestClient(app)
        r = c.post("/api/reservations", json={
            "slot_id": fresh_slot,
            "duration_hours": 2,
            "license_plate": plate,
            "status": "PENDING_PAYMENT"
        }, headers=headers)
        return r.status_code

    with ThreadPoolExecutor(max_workers=2) as executor:
        f1 = executor.submit(try_reserve, "KA 01 RACE 1")
        f2 = executor.submit(try_reserve, "KA 01 RACE 2")
        results = [f1.result(), f2.result()]

    # Exactly one must succeed (201) and one must be rejected (409)
    assert 201 in results, f"Neither succeeded: {results}"
    assert 409 in results, f"Expected 409 for loser: {results}"


def test_m2b_06_vehicle_ownership_validation(fresh_slot):
    engine, db = get_isolated_db()
    try:
        cust_a = create_unique_customer(db)
        cust_b = create_unique_customer(db)

        # Vehicle belonging to customer A
        v_a = Vehicle(
            user_id=cust_a.id,
            license_plate=f"KA 04 VA {cust_a.id}",
            vehicle_type="car"
        )
        db.add(v_a)
        db.commit()
        db.refresh(v_a)
        v_a_id = v_a.id

        token_b = get_auth_token(email=cust_b.email, password="password123")
    finally:
        db.close()
        engine.dispose()

    headers_b = {"Authorization": f"Bearer {token_b}"}

    # Customer B tries to reserve using Customer A's vehicle
    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 2,
        "vehicle_id": v_a_id,
        "status": "PENDING_PAYMENT"
    }, headers=headers_b)

    assert res.status_code == 403, res.text
    assert "belong" in res.json()["detail"].lower()


def test_m2b_07_mall_and_floor_validation(fresh_slot):
    token = get_auth_token()
    headers = {"Authorization": f"Bearer {token}"}

    engine, db = get_isolated_db()
    try:
        slot = db.query(ParkingSlot).filter(ParkingSlot.id == fresh_slot).first()
        mismatched_floor_id = slot.floor_id + 9999
    finally:
        db.close()
        engine.dispose()

    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "floor_id": mismatched_floor_id,
        "duration_hours": 1,
        "license_plate": "KA 01 MISMATCH",
        "status": "PENDING_PAYMENT"
    }, headers=headers)
    assert res.status_code == 400
    assert "floor" in res.json()["detail"].lower()


def test_m2b_08_owner_can_cancel_pending_hold(fresh_slot):
    engine, db = get_isolated_db()
    try:
        cust = create_unique_customer(db)
        token = get_auth_token(email=cust.email, password="password123")
    finally:
        db.close()
        engine.dispose()

    headers = {"Authorization": f"Bearer {token}"}

    # Create hold
    create_res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 1,
        "license_plate": "KA 01 CANCEL 1",
        "status": "PENDING_PAYMENT"
    }, headers=headers)
    assert create_res.status_code == 201, create_res.text
    hold_id = create_res.json()["id"]

    # Cancel hold
    cancel_res = client.post(f"/api/reservations/{hold_id}/cancel", headers=headers)
    assert cancel_res.status_code == 200, cancel_res.text
    cancel_data = cancel_res.json()
    assert cancel_data["status"] == "CANCELLED"

    # Check slot is available again
    slot_res = client.get(f"/api/slots/{fresh_slot}")
    assert slot_res.status_code == 200
    assert slot_res.json()["is_reserved"] is False


def test_m2b_09_non_owner_cannot_cancel_hold(fresh_slot):
    engine, db = get_isolated_db()
    try:
        cust_a = create_unique_customer(db)
        cust_b = create_unique_customer(db)
        token_a = get_auth_token(email=cust_a.email, password="password123")
        token_b = get_auth_token(email=cust_b.email, password="password123")
    finally:
        db.close()
        engine.dispose()

    # Cust A creates hold
    res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 1,
        "license_plate": "KA 01 CANCEL 2",
        "status": "PENDING_PAYMENT"
    }, headers={"Authorization": f"Bearer {token_a}"})
    assert res.status_code == 201, res.text
    hold_id = res.json()["id"]

    # Cust B tries to cancel Cust A's hold
    cancel_res = client.post(f"/api/reservations/{hold_id}/cancel", headers={"Authorization": f"Bearer {token_b}"})
    assert cancel_res.status_code == 403


def test_m2b_10_unconfirmed_reservation_never_returns_qr(fresh_slot):
    token = get_auth_token()
    headers = {"Authorization": f"Bearer {token}"}

    # Create hold
    create_res = client.post("/api/reservations", json={
        "slot_id": fresh_slot,
        "duration_hours": 1,
        "license_plate": "KA 01 QR SAFE",
        "status": "PENDING_PAYMENT"
    }, headers=headers)
    assert create_res.status_code == 201, create_res.text
    hold_id = create_res.json()["id"]
    assert create_res.json()["qr_token"] is None

    # Fetch detail endpoint
    detail_res = client.get(f"/api/reservations/{hold_id}", headers=headers)
    assert detail_res.status_code == 200
    assert detail_res.json()["qr_token"] is None

    # Access QR pass endpoint directly
    qr_endpoint_res = client.get(f"/api/reservations/{hold_id}/qr", headers=headers)
    assert qr_endpoint_res.status_code == 403
    assert "not available until payment" in qr_endpoint_res.json()["detail"].lower()


def test_m2b_11_hold_expiry_releases_slot_in_slot_listing(fresh_slot):
    # Unexpired hold
    now = datetime.now(timezone.utc)
    engine, db = get_isolated_db()
    try:
        user = db.query(User).filter(User.email == "demo@parksmart.com").first()
        res_active = Reservation(
            reservation_code=f"RES-EXP-{uuid.uuid4().hex[:6]}",
            user_id=user.id,
            slot_id=fresh_slot,
            start_time=now,
            end_time=now + timedelta(hours=2),
            status="PENDING_PAYMENT",
            payment_status="PENDING",
            qr_token="UNPAID_M2B_ACTIVE",
            total_amount=80.0,
            created_at=now
        )
        db.add(res_active)
        db.commit()
        res_id = res_active.id
    finally:
        db.close()
        engine.dispose()

    # Slot query should show is_reserved == True
    slot_res1 = client.get(f"/api/slots/{fresh_slot}")
    assert slot_res1.json()["is_reserved"] is True

    # Now simulate expiry by aging created_at to 16 minutes ago
    engine, db = get_isolated_db()
    try:
        r = db.query(Reservation).filter(Reservation.id == res_id).first()
        r.created_at = now - timedelta(minutes=16)
        db.commit()
    finally:
        db.close()
        engine.dispose()

    # Slot query should now show is_reserved == False
    slot_res2 = client.get(f"/api/slots/{fresh_slot}")
    assert slot_res2.json()["is_reserved"] is False


def test_m2b_12_pricing_calculation_accuracy(fresh_slot):
    token = get_auth_token()
    headers = {"Authorization": f"Bearer {token}"}

    engine, db = get_isolated_db()
    try:
        slot = db.query(ParkingSlot).filter(ParkingSlot.id == fresh_slot).first()
        floor = db.query(Floor).filter(Floor.id == slot.floor_id).first()
        mall = db.query(Mall).filter(Mall.id == floor.mall_id).first()
        rate = mall.base_hourly_rate
    finally:
        db.close()
        engine.dispose()

    for hours in [1, 2, 4, 6]:
        engine, db = get_isolated_db()
        try:
            db.query(Reservation).filter(Reservation.slot_id == fresh_slot).delete()
            db.commit()
        finally:
            db.close()
            engine.dispose()

        res = client.post("/api/reservations", json={
            "slot_id": fresh_slot,
            "duration_hours": hours,
            "license_plate": f"KA 01 RATE {hours}",
            "status": "PENDING_PAYMENT"
        }, headers=headers)
        assert res.status_code == 201, res.text
        expected = round(rate * hours, 2)
        assert res.json()["total_amount"] == expected
