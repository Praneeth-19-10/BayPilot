"""
Phase 3 Backend Tests — Time-Slot Scheduling, Interval Availability,
Timezone Normalization (Asia/Kolkata -> UTC), Conflict Protection, and Pricing.

All tests execute strictly against the isolated scratch DB managed by conftest.py.
Never mutates parksmart.db.
"""

import uuid
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.main import app
from backend.app.models.entities import (
    Floor,
    Mall,
    ParkingSession,
    ParkingSlot,
    PhysicalStatus,
    Reservation,
    ReservationStatus,
    SessionStatus,
    User,
)
from backend.tests.conftest import TEST_DB

IST = ZoneInfo("Asia/Kolkata")
client = TestClient(app)


def _get_db():
    engine = create_engine(f"sqlite:///{TEST_DB}", connect_args={"check_same_thread": False})
    SessionLocal = sessionmaker(bind=engine)
    return engine, SessionLocal()


def _auth_headers(email: str = "demo@parksmart.com", password: str = "password123") -> dict:
    res = client.post("/api/auth/login", json={"email": email, "password": password})
    assert res.status_code == 200, res.text
    return {"Authorization": f"Bearer {res.json()['access_token']}"}


@pytest.fixture
def isolated_slot():
    engine, db = _get_db()
    try:
        floor = db.query(Floor).filter(Floor.id == 1).first() or db.query(Floor).first()
        slot = ParkingSlot(
            floor_id=floor.id,
            zone_id=1,
            slot_code=f"TS-{uuid.uuid4().hex[:5].upper()}",
            bay_type="standard",
            physical_status=PhysicalStatus.AVAILABLE.value,
            is_active=True,
        )
        db.add(slot)
        db.commit()
        db.refresh(slot)
        slot_id = slot.id
    finally:
        db.close()
        engine.dispose()

    yield slot_id

    engine, clean = _get_db()
    try:
        clean.query(ParkingSession).filter(ParkingSession.slot_id == slot_id).delete()
        clean.query(Reservation).filter(Reservation.slot_id == slot_id).delete()
        s = clean.query(ParkingSlot).filter(ParkingSlot.id == slot_id).first()
        if s:
            clean.delete(s)
        clean.commit()
    finally:
        clean.close()
        engine.dispose()


def test_ts_01_valid_future_reservation(isolated_slot):
    headers = _auth_headers()
    start_dt = (datetime.now(timezone.utc) + timedelta(days=1)).replace(minute=0, second=0, microsecond=0)
    end_dt = start_dt + timedelta(hours=3)

    res = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": start_dt.isoformat(),
            "end_time": end_dt.isoformat(),
            "license_plate": "KA-01-TS-0001",
            "status": "PENDING_PAYMENT",
        },
        headers=headers,
    )
    assert res.status_code == 201, res.text
    body = res.json()
    assert body["status"] == "PENDING_PAYMENT"
    assert body["qr_token"] is None
    returned_start = datetime.fromisoformat(body["start_time"].replace("Z", "+00:00"))
    returned_end = datetime.fromisoformat(body["end_time"].replace("Z", "+00:00"))
    assert returned_start == start_dt
    assert returned_end == end_dt


def test_ts_02_invalid_time_range(isolated_slot):
    headers = _auth_headers()
    now_utc = datetime.now(timezone.utc).replace(minute=0, second=0, microsecond=0)

    # Past start time
    past_start = now_utc - timedelta(hours=2)
    r_past = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": past_start.isoformat(),
            "end_time": (past_start + timedelta(hours=2)).isoformat(),
            "license_plate": "KA-01-TS-0002",
        },
        headers=headers,
    )
    assert r_past.status_code == 400

    # End time <= start time
    future_start = now_utc + timedelta(hours=4)
    r_reversed = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": future_start.isoformat(),
            "end_time": (future_start - timedelta(hours=1)).isoformat(),
            "license_plate": "KA-01-TS-0002",
        },
        headers=headers,
    )
    assert r_reversed.status_code == 400

    # Exceeds 24h max duration
    r_long = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": future_start.isoformat(),
            "end_time": (future_start + timedelta(hours=25)).isoformat(),
            "license_plate": "KA-01-TS-0002",
        },
        headers=headers,
    )
    assert r_long.status_code == 400


def test_ts_03_overlapping_reservation_rejected(isolated_slot):
    headers = _auth_headers()
    base = (datetime.now(timezone.utc) + timedelta(days=1)).replace(hour=4, minute=30, second=0, microsecond=0)

    r1 = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": base.isoformat(),
            "end_time": (base + timedelta(hours=2)).isoformat(),
            "license_plate": "KA-01-OVL-001",
        },
        headers=headers,
    )
    assert r1.status_code == 201, r1.text

    # Partial overlap: starts 1h into existing booking
    r2 = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": (base + timedelta(hours=1)).isoformat(),
            "end_time": (base + timedelta(hours=3)).isoformat(),
            "license_plate": "KA-01-OVL-002",
        },
        headers=headers,
    )
    assert r2.status_code == 409


def test_ts_04_non_overlapping_and_adjacent_reservations_allowed(isolated_slot):
    headers = _auth_headers()
    base = (datetime.now(timezone.utc) + timedelta(days=1)).replace(hour=4, minute=30, second=0, microsecond=0)

    # 10:00 - 12:00 IST (04:30 - 06:30 UTC)
    r1 = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": base.isoformat(),
            "end_time": (base + timedelta(hours=2)).isoformat(),
            "license_plate": "KA-01-ADJ-001",
        },
        headers=headers,
    )
    assert r1.status_code == 201, r1.text

    # 12:00 - 14:00 IST (adjacent boundary, non-overlapping)
    r_adj = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": (base + timedelta(hours=2)).isoformat(),
            "end_time": (base + timedelta(hours=4)).isoformat(),
            "license_plate": "KA-01-ADJ-002",
        },
        headers=headers,
    )
    assert r_adj.status_code == 201, r_adj.text

    # 15:00 - 17:00 IST (1 hour gap later)
    r_later = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": (base + timedelta(hours=5)).isoformat(),
            "end_time": (base + timedelta(hours=7)).isoformat(),
            "license_plate": "KA-01-ADJ-003",
        },
        headers=headers,
    )
    assert r_later.status_code == 201, r_later.text


def test_ts_05_unknown_slot_rejected(isolated_slot):
    engine, db = _get_db()
    try:
        slot = db.query(ParkingSlot).filter(ParkingSlot.id == isolated_slot).first()
        slot.physical_status = PhysicalStatus.UNKNOWN.value
        db.commit()
    finally:
        db.close()
        engine.dispose()

    headers = _auth_headers()
    future_start = (datetime.now(timezone.utc) + timedelta(days=1)).replace(minute=0, second=0, microsecond=0)
    res = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": future_start.isoformat(),
            "end_time": (future_start + timedelta(hours=2)).isoformat(),
            "license_plate": "KA-01-UNK-001",
        },
        headers=headers,
    )
    assert res.status_code == 409
    assert "unknown" in res.json()["detail"].lower()


def test_ts_06_occupied_slot_rejected(isolated_slot):
    engine, db = _get_db()
    try:
        slot = db.query(ParkingSlot).filter(ParkingSlot.id == isolated_slot).first()
        slot.physical_status = PhysicalStatus.OCCUPIED.value
        db.commit()
    finally:
        db.close()
        engine.dispose()

    headers = _auth_headers()
    future_start = (datetime.now(timezone.utc) + timedelta(days=1)).replace(minute=0, second=0, microsecond=0)
    res = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": future_start.isoformat(),
            "end_time": (future_start + timedelta(hours=2)).isoformat(),
            "license_plate": "KA-01-OCC-001",
        },
        headers=headers,
    )
    assert res.status_code == 409
    assert "occupied" in res.json()["detail"].lower()


def test_ts_07_maintenance_slot_rejected(isolated_slot):
    engine, db = _get_db()
    try:
        slot = db.query(ParkingSlot).filter(ParkingSlot.id == isolated_slot).first()
        slot.physical_status = PhysicalStatus.MAINTENANCE.value
        db.commit()
    finally:
        db.close()
        engine.dispose()

    headers = _auth_headers()
    future_start = (datetime.now(timezone.utc) + timedelta(days=1)).replace(minute=0, second=0, microsecond=0)
    res = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": future_start.isoformat(),
            "end_time": (future_start + timedelta(hours=2)).isoformat(),
            "license_plate": "KA-01-MNT-001",
        },
        headers=headers,
    )
    assert res.status_code == 400
    assert "maintenance" in res.json()["detail"].lower()


def test_ts_08_concurrent_future_booking_race_protection(isolated_slot):
    headers = _auth_headers()
    future_start = (datetime.now(timezone.utc) + timedelta(days=2)).replace(minute=0, second=0, microsecond=0)
    future_end = future_start + timedelta(hours=2)

    def attempt(plate: str):
        c = TestClient(app)
        return c.post(
            "/api/reservations",
            json={
                "slot_id": isolated_slot,
                "start_time": future_start.isoformat(),
                "end_time": future_end.isoformat(),
                "license_plate": plate,
            },
            headers=headers,
        ).status_code

    with ThreadPoolExecutor(max_workers=2) as pool:
        f1 = pool.submit(attempt, "KA-01-RAC-1")
        f2 = pool.submit(attempt, "KA-01-RAC-2")
        statuses = [f1.result(), f2.result()]

    assert sorted(statuses) == [201, 409], f"Expected [201, 409], got {statuses}"


def test_ts_09_pricing_correctness_including_fractional_intervals(isolated_slot):
    engine, db = _get_db()
    try:
        slot = db.query(ParkingSlot).filter(ParkingSlot.id == isolated_slot).first()
        floor = db.query(Floor).filter(Floor.id == slot.floor_id).first()
        mall = db.query(Mall).filter(Mall.id == floor.mall_id).first()
        rate = mall.base_hourly_rate
    finally:
        db.close()
        engine.dispose()

    headers = _auth_headers()
    start_dt = (datetime.now(timezone.utc) + timedelta(days=1)).replace(minute=0, second=0, microsecond=0)
    end_dt = start_dt + timedelta(minutes=90)  # 1.5 hours

    avail_res = client.get(
        f"/api/slots/{isolated_slot}/availability",
        params={"start_time": start_dt.isoformat(), "end_time": end_dt.isoformat()},
        headers=headers,
    )
    assert avail_res.status_code == 200, avail_res.text
    avail_json = avail_res.json()
    expected = round(rate * 1.5, 2)
    assert avail_json["duration_minutes"] == 90
    assert avail_json["estimated_amount"] == expected

    create_res = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": start_dt.isoformat(),
            "end_time": end_dt.isoformat(),
            "license_plate": "KA-01-PRC-001",
        },
        headers=headers,
    )
    assert create_res.status_code == 201, create_res.text
    assert create_res.json()["total_amount"] == expected


def test_ts_10_ist_timezone_and_midnight_boundary_handling(isolated_slot):
    headers = _auth_headers()
    tomorrow_ist = (datetime.now(IST) + timedelta(days=1)).date()
    start_ist = datetime(tomorrow_ist.year, tomorrow_ist.month, tomorrow_ist.day, 23, 30, tzinfo=IST)
    end_ist = start_ist + timedelta(hours=2)  # Crosses midnight -> 01:30 AM IST next day

    res = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": start_ist.isoformat(),
            "end_time": end_ist.isoformat(),
            "license_plate": "KA-01-MID-001",
        },
        headers=headers,
    )
    assert res.status_code == 201, res.text
    body = res.json()

    expected_start_utc = start_ist.astimezone(timezone.utc)
    expected_end_utc = end_ist.astimezone(timezone.utc)
    actual_start = datetime.fromisoformat(body["start_time"].replace("Z", "+00:00"))
    actual_end = datetime.fromisoformat(body["end_time"].replace("Z", "+00:00"))
    assert actual_start == expected_start_utc
    assert actual_end == expected_end_utc
    assert actual_start.astimezone(IST).hour == 23
    assert actual_end.astimezone(IST).hour == 1
    assert actual_end.astimezone(IST).date() == tomorrow_ist + timedelta(days=1)


def test_ts_11_immediate_reservation_compatibility(isolated_slot):
    headers = _auth_headers()
    res = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "duration_hours": 2,
            "license_plate": "KA-01-IMM-001",
            "status": "PENDING_PAYMENT",
        },
        headers=headers,
    )
    assert res.status_code == 201, res.text
    body = res.json()
    s = datetime.fromisoformat(body["start_time"].replace("Z", "+00:00"))
    e = datetime.fromisoformat(body["end_time"].replace("Z", "+00:00"))
    assert int((e - s).total_seconds()) == 7200


def test_ts_12_active_session_conflict_protection(isolated_slot):
    engine, db = _get_db()
    now_naive = datetime.now(timezone.utc).replace(tzinfo=None)
    try:
        user = db.query(User).filter(User.email == "demo@parksmart.com").first()
        sess = ParkingSession(
            session_code=f"SES-TS-{uuid.uuid4().hex[:6]}",
            slot_id=isolated_slot,
            user_id=user.id,
            entry_time=now_naive - timedelta(minutes=20),
            scheduled_start_time=now_naive - timedelta(minutes=20),
            scheduled_end_time=now_naive + timedelta(hours=3),
            status=SessionStatus.ACTIVE.value,
            payment_status="PENDING",
        )
        db.add(sess)
        db.commit()
    finally:
        db.close()
        engine.dispose()

    headers = _auth_headers()
    # Booking within the active session's scheduled window (now+1h .. now+3h) must fail with 409
    overlap_start = (datetime.now(timezone.utc) + timedelta(hours=1)).replace(second=0, microsecond=0)
    res_overlap = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": overlap_start.isoformat(),
            "end_time": (overlap_start + timedelta(hours=2)).isoformat(),
            "license_plate": "KA-01-SES-001",
        },
        headers=headers,
    )
    assert res_overlap.status_code == 409

    # Booking cleanly after the scheduled end time succeeds
    safe_start = (datetime.now(timezone.utc) + timedelta(hours=5)).replace(second=0, microsecond=0)
    res_safe = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": safe_start.isoformat(),
            "end_time": (safe_start + timedelta(hours=2)).isoformat(),
            "license_plate": "KA-01-SES-002",
        },
        headers=headers,
    )
    assert res_safe.status_code == 201, res_safe.text


def test_ts_13_reservation_retrieval_and_interval_availability_endpoints(isolated_slot):
    headers = _auth_headers()
    base = (datetime.now(timezone.utc) + timedelta(days=1)).replace(hour=5, minute=0, second=0, microsecond=0)
    end_dt = base + timedelta(hours=2)

    created = client.post(
        "/api/reservations",
        json={
            "slot_id": isolated_slot,
            "start_time": base.isoformat(),
            "end_time": end_dt.isoformat(),
            "license_plate": "KA-01-RET-001",
        },
        headers=headers,
    )
    assert created.status_code == 201, created.text
    res_id = created.json()["id"]

    # Retrieve single and list endpoints preserve timestamps
    detail = client.get(f"/api/reservations/{res_id}", headers=headers)
    assert detail.status_code == 200
    assert datetime.fromisoformat(detail.json()["start_time"].replace("Z", "+00:00")) == base

    # Query floor slots for conflicting interval -> bay marked is_reserved=True
    floor_conflict = client.get(
        "/api/floors/1/slots",
        params={"start_time": base.isoformat(), "end_time": end_dt.isoformat()},
        headers=headers,
    )
    assert floor_conflict.status_code == 200
    fc_body = floor_conflict.json()
    assert len(fc_body["zones"]) >= 2
    slot_c = next(s for s in fc_body["slots"] if s["id"] == isolated_slot)
    assert slot_c["is_reserved"] is True
    assert len(slot_c["reserved_windows"]) == 1
    assert slot_c["reserved_windows"][0]["is_own_booking"] is True

    # Query floor slots for non-overlapping later interval -> bay marked is_reserved=False
    later_start = base + timedelta(hours=3)
    later_end = later_start + timedelta(hours=2)
    floor_free = client.get(
        "/api/floors/1/slots",
        params={"start_time": later_start.isoformat(), "end_time": later_end.isoformat()},
        headers=headers,
    )
    assert floor_free.status_code == 200
    slot_f = next(s for s in floor_free.json()["slots"] if s["id"] == isolated_slot)
    assert slot_f["is_reserved"] is False

    # Booking policy endpoint
    policy = client.get("/api/malls/1/booking-policy")
    assert policy.status_code == 200
    assert policy.json()["interval_minutes"] == 15
    assert policy.json()["timezone"] == "Asia/Kolkata"
