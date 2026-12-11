import os
import tempfile
import pytest
from datetime import datetime, timezone, timedelta
from unittest.mock import AsyncMock, patch
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.main import app
from backend.app.core.security import create_access_token
from backend.app.database.session import get_db
from backend.app.models.entities import (
    Base, User, UserRole, Mall, Floor, ParkingSlot, BayType,
    PhysicalStatus, Reservation, ReservationStatus, ParkingSession,
    SessionStatus, PaymentStatus, AuditLog
)
from backend.app.websocket.manager import ws_manager

@pytest.fixture(scope="module")
def isolated_db():
    """Isolated temporary SQLite database for Phase 2D entrance simulation tests."""
    temp_dir = tempfile.mkdtemp()
    temp_db_path = os.path.join(temp_dir, "test_phase2d.db")
    engine = create_engine(f"sqlite:///{temp_db_path}", connect_args={"check_same_thread": False})
    TestingSessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
    
    Base.metadata.create_all(bind=engine)
    db = TestingSessionLocal()
    
    # 1. Users
    user1 = User(id=1, email="alice@example.com", full_name="Alice Smith", hashed_password="hash", role=UserRole.CUSTOMER.value)
    user2 = User(id=2, email="bob@example.com", full_name="Bob Jones", hashed_password="hash", role=UserRole.CUSTOMER.value)
    admin = User(id=3, email="admin@parksmart.com", full_name="Admin", hashed_password="hash", role=UserRole.ADMIN.value)
    db.add_all([user1, user2, admin])
    
    # 2. Facilities
    mall1 = Mall(id=1, name="Orion Mall", slug="orion-mall", address="Dr Rajkumar Rd", city="Bangalore", is_active=True)
    mall2 = Mall(id=2, name="Nexus Mall", slug="nexus-mall", address="Koramangala", city="Bangalore", is_active=True)
    db.add_all([mall1, mall2])
    
    floor1 = Floor(id=1, mall_id=1, floor_code="B1", name="Basement 1", floor_level=1, total_slots=10, is_active=True)
    floor2 = Floor(id=2, mall_id=2, floor_code="L1", name="Level 1", floor_level=1, total_slots=10, is_active=True)
    db.add_all([floor1, floor2])
    
    # 3. Slots
    s1 = ParkingSlot(id=1, floor_id=1, slot_code="B1-A01", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    s2 = ParkingSlot(id=2, floor_id=1, slot_code="B1-A02", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    s3 = ParkingSlot(id=3, floor_id=1, slot_code="B1-A03", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    s4 = ParkingSlot(id=4, floor_id=1, slot_code="B1-A04", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    s5 = ParkingSlot(id=5, floor_id=1, slot_code="B1-A05", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    s6 = ParkingSlot(id=6, floor_id=2, slot_code="L1-B01", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    db.add_all([s1, s2, s3, s4, s5, s6])
    db.commit()
    
    now = datetime.now(timezone.utc)
    
    # 4. Reservations:
    # Res 1: Valid Confirmed & Paid (Alice)
    r1 = Reservation(
        id=1, reservation_code="RES-CONFIRMED-01", qr_token="PKSM-RES-CONFIRMED-01-token123456",
        user_id=1, slot_id=1, start_time=now - timedelta(minutes=10), end_time=now + timedelta(hours=2),
        status=ReservationStatus.CONFIRMED.value, payment_status=PaymentStatus.PAID.value, total_amount=80.0
    )
    # Res 2: Pending Payment Hold with UNPAID_ sentinel (Alice)
    r2 = Reservation(
        id=2, reservation_code="RES-HOLD-02", qr_token="UNPAID_sentinel_uuid_0000000002",
        user_id=1, slot_id=2, start_time=now, end_time=now + timedelta(hours=1),
        status="PENDING_PAYMENT", payment_status="PENDING", total_amount=40.0
    )
    # Res 3: Cancelled (Alice)
    r3 = Reservation(
        id=3, reservation_code="RES-CANCELLED-03", qr_token="PKSM-RES-CANCELLED-03-token123456",
        user_id=1, slot_id=3, start_time=now - timedelta(minutes=5), end_time=now + timedelta(hours=1),
        status=ReservationStatus.CANCELLED.value, payment_status=PaymentStatus.PAID.value, total_amount=40.0
    )
    # Res 4: Expired Validity Window (Alice - yesterday)
    r4 = Reservation(
        id=4, reservation_code="RES-EXPIRED-04", qr_token="PKSM-RES-EXPIRED-04-token123456",
        user_id=1, slot_id=4, start_time=now - timedelta(days=1, hours=2), end_time=now - timedelta(days=1),
        status=ReservationStatus.CONFIRMED.value, payment_status=PaymentStatus.PAID.value, total_amount=80.0
    )
    # Res 5: Not Yet Valid (Alice - tomorrow)
    r5 = Reservation(
        id=5, reservation_code="RES-FUTURE-05", qr_token="PKSM-RES-FUTURE-05-token123456",
        user_id=1, slot_id=5, start_time=now + timedelta(hours=5), end_time=now + timedelta(hours=7),
        status=ReservationStatus.CONFIRMED.value, payment_status=PaymentStatus.PAID.value, total_amount=80.0
    )
    # Res 6: Valid Confirmed at Mall 2 (Bob)
    r6 = Reservation(
        id=6, reservation_code="RES-BOB-06", qr_token="PKSM-RES-BOB-06-token123456",
        user_id=2, slot_id=6, start_time=now - timedelta(minutes=10), end_time=now + timedelta(hours=2),
        status=ReservationStatus.CONFIRMED.value, payment_status=PaymentStatus.PAID.value, total_amount=80.0
    )
    db.add_all([r1, r2, r3, r4, r5, r6])
    db.commit()
    db.close()
    
    yield TestingSessionLocal
    
    Base.metadata.drop_all(bind=engine)
    try:
        os.remove(temp_db_path)
        os.rmdir(temp_dir)
    except Exception:
        pass

@pytest.fixture
def test_client(isolated_db):
    original_get_db_override = app.dependency_overrides.get(get_db)
    def override_get_db():
        db = isolated_db()
        try:
            yield db
        finally:
            db.close()
    app.dependency_overrides[get_db] = override_get_db
    client = TestClient(app)
    yield client
    if original_get_db_override is not None:
        app.dependency_overrides[get_db] = original_get_db_override
    else:
        app.dependency_overrides.pop(get_db, None)


@pytest.fixture
def alice_headers():
    token = create_access_token(data={"sub": "1", "role": "customer"})
    return {"Authorization": f"Bearer {token}"}


@pytest.fixture
def bob_headers():
    token = create_access_token(data={"sub": "2", "role": "customer"})
    return {"Authorization": f"Bearer {token}"}


# ==============================================================================
# PHASE 2D — ENTRANCE VALIDATION & BARRIER SIMULATION TESTS
# ==============================================================================

def test_01_valid_eligible_fastpass_authorizes_barrier_opening(test_client, isolated_db, alice_headers):
    """Eligible confirmed & paid FastPass returns AUTHORIZED, barrier_action OPEN, leaves session untouched."""
    payload = {
        "qr_token": "PKSM-RES-CONFIRMED-01-token123456",
        "gate_id": "MAIN_GATE_NORTH"
    }
    with patch.object(ws_manager, 'broadcast_all', new_callable=AsyncMock) as mock_broadcast:
        res = test_client.post("/api/parking/validate-entrance-qr", json=payload, headers=alice_headers)
        assert res.status_code == 200
        data = res.json()
        assert data["decision"] == "AUTHORIZED"
        assert data["authorized"] is True
        assert data["barrier_action"] == "OPEN"
        assert data["reservation_code"] == "RES-CONFIRMED-01"
        assert data["slot_code"] == "B1-A01"
        assert "SOFTWARE SIMULATION ONLY" in data["disclaimer"]

        # WebSocket broadcast check
        mock_broadcast.assert_called_once()
        broadcast_call = mock_broadcast.call_args[0][0]
        assert broadcast_call["decision"] == "AUTHORIZED"
        assert broadcast_call["barrier_action"] == "OPEN"

    # STRICT PHASE 2E BOUNDARY VERIFICATION:
    # 1. No ParkingSession must be created
    db = isolated_db()
    session_count = db.query(ParkingSession).filter(ParkingSession.reservation_id == 1).count()
    assert session_count == 0, "Phase 2D must not create ParkingSession (Phase 2E boundary violation!)"
    
    # 2. Reservation status must remain CONFIRMED (not CHECKED_IN)
    res_record = db.query(Reservation).filter(Reservation.id == 1).first()
    assert res_record.status == ReservationStatus.CONFIRMED.value, "Phase 2D must not mark reservation CHECKED_IN"
    
    # 3. AuditLog must record authorization
    audit = db.query(AuditLog).filter(
        AuditLog.action == "SIMULATED_ENTRY_AUTHORIZATION",
        AuditLog.entity_id == "RES-CONFIRMED-01"
    ).first()
    assert audit is not None
    db.close()


def test_02_duplicate_scan_prevention_rejects_second_attempt(test_client, isolated_db, alice_headers):
    """A second scan of the consumed FastPass must be rejected as DUPLICATE_SCAN with barrier KEEP_CLOSED."""
    payload = {
        "qr_token": "PKSM-RES-CONFIRMED-01-token123456",
        "gate_id": "MAIN_GATE_NORTH"
    }
    with patch.object(ws_manager, 'broadcast_all', new_callable=AsyncMock) as mock_broadcast:
        res = test_client.post("/api/parking/validate-entrance-qr", json=payload, headers=alice_headers)
        assert res.status_code == 200
        data = res.json()
        assert data["decision"] == "DUPLICATE_SCAN"
        assert data["authorized"] is False
        assert data["barrier_action"] == "KEEP_CLOSED"
        assert "already been consumed" in data["reason"]

    # Verify duplicate rejection audit log exists
    db = isolated_db()
    dup_log = db.query(AuditLog).filter(
        AuditLog.action == "DUPLICATE_SCAN_REJECTED",
        AuditLog.entity_id == "RES-CONFIRMED-01"
    ).first()
    assert dup_log is not None
    db.close()


def test_03_pending_hold_sentinel_token_rejected(test_client, alice_headers):
    """UNPAID_ sentinel token from a pending hold must be rejected as PENDING_PAYMENT."""
    payload = {
        "qr_token": "UNPAID_sentinel_uuid_0000000002",
        "gate_id": "MAIN_GATE_NORTH"
    }
    res = test_client.post("/api/parking/validate-entrance-qr", json=payload, headers=alice_headers)
    assert res.status_code == 200
    data = res.json()
    assert data["decision"] == "PENDING_PAYMENT"
    assert data["authorized"] is False
    assert data["barrier_action"] == "KEEP_CLOSED"


def test_04_cancelled_reservation_rejected(test_client, alice_headers):
    """Cancelled reservation QR must be rejected as RESERVATION_CANCELLED."""
    payload = {
        "qr_token": "PKSM-RES-CANCELLED-03-token123456",
        "gate_id": "MAIN_GATE_NORTH"
    }
    res = test_client.post("/api/parking/validate-entrance-qr", json=payload, headers=alice_headers)
    assert res.status_code == 200
    data = res.json()
    assert data["decision"] == "RESERVATION_CANCELLED"
    assert data["authorized"] is False
    assert data["barrier_action"] == "KEEP_CLOSED"


def test_05_expired_validity_window_rejected(test_client, alice_headers):
    """Reservation whose booked end_time has passed must be rejected as EXPIRED_VALIDITY_WINDOW."""
    payload = {
        "qr_token": "PKSM-RES-EXPIRED-04-token123456",
        "gate_id": "MAIN_GATE_NORTH"
    }
    res = test_client.post("/api/parking/validate-entrance-qr", json=payload, headers=alice_headers)
    assert res.status_code == 200
    data = res.json()
    assert data["decision"] == "EXPIRED_VALIDITY_WINDOW"
    assert data["authorized"] is False
    assert data["barrier_action"] == "KEEP_CLOSED"


def test_06_not_yet_valid_too_early_rejected(test_client, alice_headers):
    """Reservation booked for future (>30 min ahead) must be rejected as NOT_YET_VALID."""
    payload = {
        "qr_token": "PKSM-RES-FUTURE-05-token123456",
        "gate_id": "MAIN_GATE_NORTH"
    }
    res = test_client.post("/api/parking/validate-entrance-qr", json=payload, headers=alice_headers)
    assert res.status_code == 200
    data = res.json()
    assert data["decision"] == "NOT_YET_VALID"
    assert data["authorized"] is False
    assert data["barrier_action"] == "KEEP_CLOSED"


def test_07_invalid_tampered_qr_rejected(test_client, alice_headers):
    """Unknown or tampered QR token must be rejected as INVALID_QR."""
    payload = {
        "qr_token": "PKSM-RES-FAKE-999999999",
        "gate_id": "MAIN_GATE_NORTH"
    }
    res = test_client.post("/api/parking/validate-entrance-qr", json=payload, headers=alice_headers)
    assert res.status_code == 200
    data = res.json()
    assert data["decision"] == "INVALID_QR"
    assert data["authorized"] is False
    assert data["barrier_action"] == "KEEP_CLOSED"


def test_08_empty_qr_token_rejected(test_client, alice_headers):
    """Empty or blank QR token must be rejected as INVALID_QR."""
    payload = {
        "qr_token": "   ",
        "gate_id": "MAIN_GATE_NORTH"
    }
    res = test_client.post("/api/parking/validate-entrance-qr", json=payload, headers=alice_headers)
    assert res.status_code == 200
    data = res.json()
    assert data["decision"] == "INVALID_QR"
    assert data["authorized"] is False
    assert data["barrier_action"] == "KEEP_CLOSED"


def test_09_wrong_facility_rejected(test_client, bob_headers):
    """Scanning at Mall 1 when reservation is for Mall 2 must be rejected as WRONG_FACILITY."""
    payload = {
        "qr_token": "PKSM-RES-BOB-06-token123456",
        "gate_id": "GATE_01",
        "mall_id": 1  # Res 6 is for Mall 2!
    }
    res = test_client.post("/api/parking/validate-entrance-qr", json=payload, headers=bob_headers)
    assert res.status_code == 200
    data = res.json()
    assert data["decision"] == "WRONG_FACILITY"
    assert data["authorized"] is False
    assert data["barrier_action"] == "KEEP_CLOSED"
