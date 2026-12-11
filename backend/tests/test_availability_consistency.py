"""
BayPilot Workstream A — Backend Parking Availability Consistency Regression Tests.

Verifies against an isolated temporary SQLite database:
  1. Single authoritative bookable-bay definition across /api/malls, /api/malls/{id},
     /api/malls/{id}/floors, /api/floors/{id}, and /api/floors/{id}/slots.
  2. Reproduction of audited 9-vs-6 discrepancy (UNKNOWN/RESERVED bays excluded).
  3. AVAILABLE, OCCUPIED, unexpired CONFIRMED, unexpired PENDING_PAYMENT hold,
     expired PENDING_PAYMENT hold, expired CONFIRMED reservation, UNKNOWN,
     MAINTENANCE, inactive bays, and multiple historical reservations.
  4. Concurrent reservation race condition reduces mall/floor/slot availability by 1 consistently.
"""

import os
import tempfile
import uuid
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.core.security import create_access_token, get_password_hash
from backend.app.database.session import get_db
from backend.app.main import app
from backend.app.models.entities import (
    Base,
    BayType,
    Floor,
    Mall,
    ParkingSlot,
    PaymentStatus,
    PhysicalStatus,
    Reservation,
    ReservationStatus,
    User,
    UserRole,
)


@pytest.fixture(scope="module")
def avail_db_env():
    """Isolated temporary SQLite DB for availability consistency tests."""
    temp_dir = tempfile.mkdtemp()
    temp_db_path = os.path.join(temp_dir, "test_availability_ws_a.db")
    engine = create_engine(
        f"sqlite:///{temp_db_path}",
        connect_args={"check_same_thread": False},
    )
    TestingSessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
    Base.metadata.create_all(bind=engine)

    db = TestingSessionLocal()
    cust = User(
        id=10,
        email="driver@avail.io",
        hashed_password=get_password_hash("Password123!"),
        full_name="Availability Driver",
        role=UserRole.CUSTOMER.value,
    )
    db.add(cust)
    db.commit()
    db.close()

    yield TestingSessionLocal

    Base.metadata.drop_all(bind=engine)
    engine.dispose()
    try:
        os.remove(temp_db_path)
        os.rmdir(temp_dir)
    except Exception:
        pass


@pytest.fixture
def avail_client(avail_db_env):
    original_override = app.dependency_overrides.get(get_db)

    def override_get_db():
        db = avail_db_env()
        try:
            yield db
        finally:
            db.close()

    app.dependency_overrides[get_db] = override_get_db
    client = TestClient(app)
    yield client
    if original_override is not None:
        app.dependency_overrides[get_db] = original_override
    else:
        app.dependency_overrides.pop(get_db, None)


def _reset_facilities(db):
    db.query(Reservation).delete()
    db.query(ParkingSlot).delete()
    db.query(Floor).delete()
    db.query(Mall).delete()
    db.commit()


def test_01_reproduces_audited_9_vs_6_discrepancy_and_confirms_consistent_6(
    avail_client, avail_db_env
):
    """
    Reproduces Floor 1 condition (20 active bays: 11 OCCUPIED, 3 UNKNOWN, 6 AVAILABLE).
    Previously total-occupied-maintenance yielded 9 while slot grid had 6 free.
    All customer endpoints must now consistently report 6.
    """
    db = avail_db_env()
    try:
        _reset_facilities(db)
        mall = Mall(
            id=1,
            name="Benchmark Central",
            slug="benchmark-central",
            address="MG Road",
            city="Bengaluru",
            base_hourly_rate=40.0,
            is_active=True,
        )
        floor = Floor(
            id=1,
            mall_id=1,
            floor_code="B1",
            name="Basement 1",
            floor_level=1,
            total_slots=20,
            is_active=True,
        )
        db.add_all([mall, floor])
        db.flush()

        for i in range(1, 21):
            status = (
                PhysicalStatus.UNKNOWN.value
                if i <= 3
                else PhysicalStatus.OCCUPIED.value
                if i <= 14
                else PhysicalStatus.AVAILABLE.value
            )
            db.add(
                ParkingSlot(
                    id=i,
                    floor_id=1,
                    slot_code=f"B1-{i:02d}",
                    bay_type=BayType.STANDARD.value,
                    physical_status=status,
                    is_active=True,
                )
            )
        db.commit()
    finally:
        db.close()

    malls_res = avail_client.get("/api/malls").json()
    assert malls_res[0]["total_capacity"] == 20
    assert malls_res[0]["available_count"] == 6

    detail_res = avail_client.get("/api/malls/1").json()
    assert detail_res["available_count"] == 6
    assert detail_res["floors"][0]["available_slots"] == 6

    floor_res = avail_client.get("/api/floors/1").json()
    assert floor_res["available_slots"] == 6

    slots_res = avail_client.get("/api/floors/1/slots").json()
    assert slots_res["floor"]["available_slots"] == 6
    bookable_in_list = [
        s for s in slots_res["slots"] if s["physical_status"] == "AVAILABLE" and not s["is_reserved"]
    ]
    assert len(bookable_in_list) == 6


def test_02_all_bay_states_expiry_and_historical_reservations_consistent(
    avail_client, avail_db_env
):
    """
    Tests every bay state & reservation lifecycle state on one floor + mall:
      - slot 101: AVAILABLE (bookable #1)
      - slot 102: OCCUPIED (excluded)
      - slot 103: AVAILABLE + unexpired CONFIRMED reservation (excluded, RESERVED)
      - slot 104: AVAILABLE + unexpired PENDING_PAYMENT hold (excluded, RESERVED)
      - slot 105: AVAILABLE + expired PENDING_PAYMENT hold >20m ago (bookable #2)
      - slot 106: AVAILABLE + expired CONFIRMED reservation end_time<now (bookable #3)
      - slot 107: UNKNOWN (excluded)
      - slot 108: MAINTENANCE (excluded)
      - slot 109: inactive is_active=False (excluded from total and available)
      - slot 110: AVAILABLE + 3 historical COMPLETED/CANCELLED/EXPIRED reservations (bookable #4, no double counting)
    Total active bays = 9, Bookable available bays = 4.
    """
    now = datetime.now(timezone.utc)
    db = avail_db_env()
    try:
        _reset_facilities(db)
        mall = Mall(
            id=2,
            name="State Matrix Mall",
            slug="state-matrix",
            address="Koramangala",
            city="Bengaluru",
            base_hourly_rate=50.0,
            is_active=True,
        )
        fl1 = Floor(id=10, mall_id=2, floor_code="B1", name="Deck 1", floor_level=1, total_slots=9, is_active=True)
        fl2 = Floor(id=11, mall_id=2, floor_code="B2", name="Deck 2", floor_level=2, total_slots=1, is_active=True)
        db.add_all([mall, fl1, fl2])
        db.flush()

        slots = [
            ParkingSlot(id=101, floor_id=10, slot_code="B1-01", physical_status="AVAILABLE", is_active=True),
            ParkingSlot(id=102, floor_id=10, slot_code="B1-02", physical_status="OCCUPIED", is_active=True),
            ParkingSlot(id=103, floor_id=10, slot_code="B1-03", physical_status="AVAILABLE", is_active=True),
            ParkingSlot(id=104, floor_id=10, slot_code="B1-04", physical_status="AVAILABLE", is_active=True),
            ParkingSlot(id=105, floor_id=10, slot_code="B1-05", physical_status="AVAILABLE", is_active=True),
            ParkingSlot(id=106, floor_id=10, slot_code="B1-06", physical_status="AVAILABLE", is_active=True),
            ParkingSlot(id=107, floor_id=10, slot_code="B1-07", physical_status="UNKNOWN", is_active=True),
            ParkingSlot(id=108, floor_id=10, slot_code="B1-08", physical_status="MAINTENANCE", is_active=True),
            ParkingSlot(id=109, floor_id=10, slot_code="B1-09", physical_status="AVAILABLE", is_active=False),
            ParkingSlot(id=110, floor_id=10, slot_code="B1-10", physical_status="AVAILABLE", is_active=True),
            # Floor 2: 1 AVAILABLE bay
            ParkingSlot(id=111, floor_id=11, slot_code="B2-01", physical_status="AVAILABLE", is_active=True),
        ]
        db.add_all(slots)
        db.flush()

        # Reservations on Floor 1
        db.add_all([
            # Unexpired CONFIRMED on 103
            Reservation(
                reservation_code="RES-MAT-103",
                user_id=10,
                slot_id=103,
                start_time=(now - timedelta(minutes=5)).replace(tzinfo=None),
                end_time=(now + timedelta(hours=2)).replace(tzinfo=None),
                created_at=(now - timedelta(minutes=10)).replace(tzinfo=None),
                status=ReservationStatus.CONFIRMED.value,
                payment_status=PaymentStatus.PAID.value,
                qr_token="FP-MAT-103",
                total_amount=100.0,
            ),
            # Unexpired PENDING_PAYMENT hold on 104 (created 3m ago)
            Reservation(
                reservation_code="RES-MAT-104",
                user_id=10,
                slot_id=104,
                start_time=now.replace(tzinfo=None),
                end_time=(now + timedelta(hours=1)).replace(tzinfo=None),
                created_at=(now - timedelta(minutes=3)).replace(tzinfo=None),
                status="PENDING_PAYMENT",
                payment_status="PENDING",
                qr_token="UNPAID_MAT_104",
                total_amount=50.0,
            ),
            # Expired PENDING_PAYMENT hold on 105 (created 25m ago -> expired!)
            Reservation(
                reservation_code="RES-MAT-105",
                user_id=10,
                slot_id=105,
                start_time=(now - timedelta(minutes=25)).replace(tzinfo=None),
                end_time=(now + timedelta(hours=1)).replace(tzinfo=None),
                created_at=(now - timedelta(minutes=25)).replace(tzinfo=None),
                status="PENDING_PAYMENT",
                payment_status="PENDING",
                qr_token="UNPAID_MAT_105",
                total_amount=50.0,
            ),
            # Expired CONFIRMED reservation on 106 (end_time in the past -> expired!)
            Reservation(
                reservation_code="RES-MAT-106",
                user_id=10,
                slot_id=106,
                start_time=(now - timedelta(hours=3)).replace(tzinfo=None),
                end_time=(now - timedelta(minutes=10)).replace(tzinfo=None),
                created_at=(now - timedelta(hours=3)).replace(tzinfo=None),
                status=ReservationStatus.CONFIRMED.value,
                payment_status=PaymentStatus.PAID.value,
                qr_token="FP-MAT-106",
                total_amount=100.0,
            ),
            # Multiple historical rows on 110 (COMPLETED, CANCELLED, EXPIRED -> must NOT count!)
            Reservation(
                reservation_code="RES-HIST-1",
                user_id=10,
                slot_id=110,
                start_time=(now - timedelta(days=2)).replace(tzinfo=None),
                end_time=(now - timedelta(days=2, hours=-2)).replace(tzinfo=None),
                created_at=(now - timedelta(days=2)).replace(tzinfo=None),
                status=ReservationStatus.COMPLETED.value,
                payment_status=PaymentStatus.PAID.value,
                qr_token="FP-HIST-1",
                total_amount=100.0,
            ),
            Reservation(
                reservation_code="RES-HIST-2",
                user_id=10,
                slot_id=110,
                start_time=(now - timedelta(days=1)).replace(tzinfo=None),
                end_time=(now - timedelta(days=1, hours=-1)).replace(tzinfo=None),
                created_at=(now - timedelta(days=1)).replace(tzinfo=None),
                status=ReservationStatus.CANCELLED.value,
                payment_status="CANCELLED",
                qr_token="FP-HIST-2",
                total_amount=50.0,
            ),
            Reservation(
                reservation_code="RES-HIST-3",
                user_id=10,
                slot_id=110,
                start_time=(now - timedelta(hours=4)).replace(tzinfo=None),
                end_time=(now - timedelta(hours=3)).replace(tzinfo=None),
                created_at=(now - timedelta(hours=4)).replace(tzinfo=None),
                status=ReservationStatus.EXPIRED.value,
                payment_status="EXPIRED",
                qr_token="UNPAID_HIST_3",
                total_amount=50.0,
            ),
        ])
        db.commit()
    finally:
        db.close()

    # Check Floor 10 slots list + summary
    f10_slots = avail_client.get("/api/floors/10/slots").json()
    f10_sum = f10_slots["floor"]
    assert f10_sum["total_slots"] == 9  # Excludes inactive 109
    assert f10_sum["available_slots"] == 4  # 101, 105, 106, 110
    assert f10_sum["occupied_slots"] == 1  # 102
    assert f10_sum["reserved_slots"] == 2  # 103, 104
    assert f10_sum["maintenance_slots"] == 1  # 108

    bookable_codes = {
        s["slot_code"] for s in f10_slots["slots"] if s["physical_status"] == "AVAILABLE" and not s["is_reserved"]
    }
    assert bookable_codes == {"B1-01", "B1-05", "B1-06", "B1-10"}

    # Check GET /api/floors/10 agrees
    assert avail_client.get("/api/floors/10").json()["available_slots"] == 4

    # Check GET /api/malls/{id} and GET /api/malls/{id}/floors agree (4 + 1 = 5 across Mall 2)
    mall_detail = avail_client.get("/api/malls/2").json()
    assert mall_detail["total_capacity"] == 10
    assert mall_detail["available_count"] == 5
    assert mall_detail["floors"][0]["available_slots"] == 4
    assert mall_detail["floors"][1]["available_slots"] == 1

    # Check GET /api/malls agrees
    all_malls = avail_client.get("/api/malls").json()
    mall2 = next(m for m in all_malls if m["id"] == 2)
    assert mall2["total_capacity"] == 10
    assert mall2["available_count"] == 5


def test_03_concurrent_reservation_race_updates_all_summaries_consistently(
    avail_client, avail_db_env
):
    """Concurrent booking race allows only one winner and decrements mall/floor/slot availability consistently."""
    db = avail_db_env()
    try:
        _reset_facilities(db)
        mall = Mall(id=3, name="Race Mall", slug="race-mall", address="Indiranagar", city="Bengaluru", base_hourly_rate=50.0, is_active=True)
        floor = Floor(id=20, mall_id=3, floor_code="L1", name="Level 1", floor_level=1, total_slots=2, is_active=True)
        db.add_all([mall, floor])
        db.flush()
        db.add_all([
            ParkingSlot(id=201, floor_id=20, slot_code="L1-01", physical_status="AVAILABLE", is_active=True),
            ParkingSlot(id=202, floor_id=20, slot_code="L1-02", physical_status="AVAILABLE", is_active=True),
        ])
        db.commit()
    finally:
        db.close()

    assert avail_client.get("/api/malls/3").json()["available_count"] == 2
    token = create_access_token(data={"sub": "10", "role": "customer"})
    headers = {"Authorization": f"Bearer {token}"}

    def attempt(plate_suffix: str):
        c = TestClient(app)
        return c.post(
            "/api/reservations",
            json={
                "slot_id": 201,
                "floor_id": 20,
                "mall_id": 3,
                "duration_hours": 1,
                "license_plate": f"KA01RC{plate_suffix}",
            },
            headers=headers,
        ).status_code

    with ThreadPoolExecutor(max_workers=2) as pool:
        f1 = pool.submit(attempt, "11")
        f2 = pool.submit(attempt, "22")
        codes = [f1.result(), f2.result()]

    assert sorted(codes) == [201, 409]

    assert avail_client.get("/api/malls").json()[0]["available_count"] == 1
    assert avail_client.get("/api/malls/3").json()["available_count"] == 1
    assert avail_client.get("/api/floors/20").json()["available_slots"] == 1
    slots_payload = avail_client.get("/api/floors/20/slots").json()
    assert slots_payload["floor"]["available_slots"] == 1
    s201 = next(s for s in slots_payload["slots"] if s["id"] == 201)
    assert s201["is_reserved"] is True
