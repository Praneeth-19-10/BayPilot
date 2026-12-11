import os
import tempfile
import pytest
from datetime import datetime, timezone, timedelta
from unittest.mock import AsyncMock, patch
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.main import app
from backend.app.database.session import get_db
from backend.app.core.config import settings
from backend.app.models.entities import (
    Base, User, UserRole, Mall, Floor, ParkingSlot, BayType,
    PhysicalStatus, Camera, CameraSlotMapping, OccupancyLog, Reservation, ReservationStatus,
    ParkingSession, SessionStatus, PaymentStatus
)
from backend.app.websocket.manager import ws_manager

TEST_VALID_API_KEY = "test_isolated_secret_api_key_48_bytes_minimum_length_abcdef123456"

@pytest.fixture(scope="module")
def isolated_db():
    """Creates an isolated temporary SQLite database for test execution."""
    temp_dir = tempfile.mkdtemp()
    temp_db_path = os.path.join(temp_dir, "test_remediation.db")
    engine = create_engine(f"sqlite:///{temp_db_path}", connect_args={"check_same_thread": False})
    TestingSessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
    
    Base.metadata.create_all(bind=engine)
    
    # Seed initial test data in isolated DB
    db = TestingSessionLocal()
    
    # 1. User
    user = User(
        id=1,
        email="test_driver@example.com",
        full_name="Test Driver",
        hashed_password="hash",
        phone="9999999999",
        role=UserRole.CUSTOMER.value
    )
    db.add(user)
    
    # 2. Mall & Floor
    mall = Mall(id=1, name="Test Mall", slug="test-mall", address="123 Test St", city="Bangalore", is_active=True)
    db.add(mall)
    floor = Floor(id=1, mall_id=1, floor_code="B1", name="Basement 1", floor_level=1, total_slots=10, is_active=True)
    db.add(floor)
    
    # 3. Camera
    camera = Camera(
        id=1,
        mall_id=1,
        floor_id=1,
        camera_code="CAM-B1-01",
        name="Test Camera 1",
        source_url="http://localhost:8001/video_feed",
        status="ONLINE"
    )
    db.add(camera)
    
    # 4. Slots
    # Slot 1: Normal AVAILABLE
    s1 = ParkingSlot(id=1, floor_id=1, slot_code="B1-A01", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    # Slot 2: Normal OCCUPIED
    s2 = ParkingSlot(id=2, floor_id=1, slot_code="B1-A02", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.OCCUPIED.value, is_active=True)
    # Slot 3: Administrative MAINTENANCE lock
    s3 = ParkingSlot(id=3, floor_id=1, slot_code="B1-A03", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.MAINTENANCE.value, is_active=True)
    # Slot 4: Reserved slot (CONFIRMED)
    s4 = ParkingSlot(id=4, floor_id=1, slot_code="B1-A04", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.OCCUPIED.value, is_active=True)
    # Slot 5: Active parking session
    s5 = ParkingSlot(id=5, floor_id=1, slot_code="B1-A05", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.OCCUPIED.value, is_active=True)
    db.add_all([s1, s2, s3, s4, s5])
    db.flush()
    for s in (s1, s2, s3, s4, s5):
        db.add(CameraSlotMapping(
            camera_id=camera.id,
            slot_id=s.id,
            polygon_coordinates="[[0.1, 0.1], [0.2, 0.1], [0.2, 0.2], [0.1, 0.2]]"
        ))
    db.commit()
    
    now = datetime.now(timezone.utc)
    # 5. Active reservation on Slot 4
    res = Reservation(
        id=101,
        reservation_code="RES-TEST-001",
        qr_token="QR-TEST-TOKEN-001",
        user_id=1,
        slot_id=4,
        start_time=now - timedelta(minutes=10),
        end_time=now + timedelta(hours=2),
        total_amount=150.0,
        status=ReservationStatus.CONFIRMED.value,
        payment_status=PaymentStatus.PAID.value
    )
    db.add(res)
    
    # 6. Active session on Slot 5
    ps = ParkingSession(
        id=201,
        session_code="SES-TEST-001",
        slot_id=5,
        user_id=1,
        entry_time=now - timedelta(minutes=30),
        status=SessionStatus.ACTIVE.value,
        payment_status=PaymentStatus.PENDING.value
    )
    db.add(ps)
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
    """Provides a TestClient wired to the isolated temporary DB with mocked settings and WS manager."""
    original_get_db_override = app.dependency_overrides.get(get_db)
    def override_get_db():
        db = isolated_db()
        try:
            yield db
        finally:
            db.close()
            
    app.dependency_overrides[get_db] = override_get_db
    
    original_key = settings.AI_SERVICE_API_KEY
    settings.AI_SERVICE_API_KEY = TEST_VALID_API_KEY
    
    client = TestClient(app)
    yield client
    
    settings.AI_SERVICE_API_KEY = original_key
    if original_get_db_override is not None:
        app.dependency_overrides[get_db] = original_get_db_override
    else:
        app.dependency_overrides.pop(get_db, None)


# ==============================================================================
# SECTION A — AI API KEY SECURITY & AUTHENTICATION TESTS
# ==============================================================================

def test_ai_auth_missing_header_rejected(test_client):
    """Requests missing X-AI-API-Key header must be rejected with 401."""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A01",
        "occupancy_state": "OCCUPIED",
        "confidence": 0.95,
        "frame_timestamp": datetime.now(timezone.utc).isoformat()
    }
    res = test_client.post("/api/ai/occupancy-events", json=payload)
    assert res.status_code == 401
    assert "Invalid or missing" in res.json()["detail"]


def test_ai_auth_invalid_key_rejected(test_client):
    """Requests with incorrect API key must be rejected with 401."""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A01",
        "occupancy_state": "OCCUPIED",
        "confidence": 0.95,
        "frame_timestamp": datetime.now(timezone.utc).isoformat()
    }
    headers = {"X-AI-API-Key": "completely_wrong_key"}
    res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
    assert res.status_code == 401


def test_ai_auth_old_compromised_key_rejected(test_client):
    """The previously exposed key 'parksmart_ai_internal_token_secure_4982' must be rejected with 401."""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A01",
        "occupancy_state": "OCCUPIED",
        "confidence": 0.95,
        "frame_timestamp": datetime.now(timezone.utc).isoformat()
    }
    headers = {"X-AI-API-Key": "parksmart_ai_internal_token_secure_4982"}
    res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
    assert res.status_code == 401


def test_ai_auth_unconfigured_server_fails_closed(test_client):
    """If server has no key configured (empty), requests must fail closed with 503."""
    settings.AI_SERVICE_API_KEY = ""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A01",
        "occupancy_state": "OCCUPIED",
        "confidence": 0.95,
        "frame_timestamp": datetime.now(timezone.utc).isoformat()
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
    assert res.status_code == 503
    assert "not configured" in res.json()["detail"]
    # Restore key
    settings.AI_SERVICE_API_KEY = TEST_VALID_API_KEY


def test_ai_auth_valid_key_accepted(test_client):
    """Requests with configured valid key must succeed."""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A01",
        "occupancy_state": "AVAILABLE",
        "confidence": 0.95,
        "frame_timestamp": datetime.now(timezone.utc).isoformat()
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
    assert res.status_code == 200
    assert res.json()["status"] == "success"


# ==============================================================================
# SECTION B — STALE & FUTURE TIMESTAMP VALIDATION TESTS
# ==============================================================================

def test_timestamp_fresh_event_accepted(test_client):
    """Fresh event within TTL window must be accepted."""
    now = datetime.now(timezone.utc)
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A01",
        "occupancy_state": "AVAILABLE",
        "confidence": 0.92,
        "frame_timestamp": (now - timedelta(seconds=2)).isoformat()
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
    assert res.status_code == 200
    assert res.json()["status"] == "success"


def test_timestamp_stale_event_rejected(test_client, isolated_db):
    """Event older than AI_EVENT_MAX_AGE_SECONDS (10s) must be rejected with 422."""
    now = datetime.now(timezone.utc)
    stale_time = now - timedelta(seconds=25)  # 25s old > 10s max
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A01",
        "occupancy_state": "OCCUPIED",
        "confidence": 0.95,
        "frame_timestamp": stale_time.isoformat()
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    
    with patch.object(ws_manager, 'broadcast_all', new_callable=AsyncMock) as mock_broadcast:
        res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
        assert res.status_code == 422
        data = res.json()["detail"]
        assert data["status"] == "rejected"
        assert data["reason"] == "STALE_TIMESTAMP"
        # No broadcast
        mock_broadcast.assert_not_called()

    # Verify slot remains AVAILABLE in DB
    db = isolated_db()
    slot = db.query(ParkingSlot).filter(ParkingSlot.slot_code == "B1-A01").first()
    assert slot.physical_status == PhysicalStatus.AVAILABLE.value
    db.close()


def test_timestamp_future_event_rejected(test_client, isolated_db):
    """Event more than AI_EVENT_FUTURE_TOLERANCE_SECONDS (5s) in future must be rejected with 422."""
    now = datetime.now(timezone.utc)
    future_time = now + timedelta(seconds=30)  # 30s future > 5s tolerance
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A01",
        "occupancy_state": "OCCUPIED",
        "confidence": 0.95,
        "frame_timestamp": future_time.isoformat()
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    
    with patch.object(ws_manager, 'broadcast_all', new_callable=AsyncMock) as mock_broadcast:
        res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
        assert res.status_code == 422
        data = res.json()["detail"]
        assert data["status"] == "rejected"
        assert data["reason"] == "FUTURE_TIMESTAMP"
        mock_broadcast.assert_not_called()

    # Slot remains untouched
    db = isolated_db()
    slot = db.query(ParkingSlot).filter(ParkingSlot.slot_code == "B1-A01").first()
    assert slot.physical_status == PhysicalStatus.AVAILABLE.value
    db.close()


def test_timestamp_missing_rejected(test_client):
    """Missing frame_timestamp must be rejected with 422."""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A01",
        "occupancy_state": "OCCUPIED",
        "confidence": 0.95
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
    assert res.status_code == 422


def test_timestamp_invalid_format_rejected(test_client):
    """Invalid non-date string as timestamp must be rejected with 422."""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A01",
        "occupancy_state": "OCCUPIED",
        "confidence": 0.95,
        "frame_timestamp": "not-a-timestamp"
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
    assert res.status_code == 422


def test_timestamp_naive_rejected(test_client):
    """Naive timestamp without timezone must be rejected with 422."""
    naive_ts = "2026-11-21T10:00:00"  # No +00:00 or Z
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A01",
        "occupancy_state": "OCCUPIED",
        "confidence": 0.95,
        "frame_timestamp": naive_ts
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
    assert res.status_code == 422
    assert res.json()["detail"]["reason"] == "NAIVE_TIMESTAMP"


# ==============================================================================
# SECTION C — ADMINISTRATIVE MAINTENANCE OVERRIDE PROTECTION TESTS
# ==============================================================================

def test_maintenance_lock_camera_available_rejected(test_client, isolated_db):
    """Camera observing AVAILABLE for a MAINTENANCE bay must be rejected to protect admin lock."""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A03",  # Seeded as MAINTENANCE
        "occupancy_state": "AVAILABLE",
        "confidence": 0.98,
        "frame_timestamp": datetime.now(timezone.utc).isoformat()
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    
    with patch.object(ws_manager, 'broadcast_all', new_callable=AsyncMock) as mock_broadcast:
        res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
        assert res.status_code == 200
        data = res.json()
        assert data["status"] == "rejected"
        assert data["reason"] == "ADMIN_MAINTENANCE_LOCK"
        assert data["physical_status"] == PhysicalStatus.MAINTENANCE.value
        assert data["changed"] is False
        mock_broadcast.assert_not_called()

    # Verify slot remains MAINTENANCE in database
    db = isolated_db()
    slot = db.query(ParkingSlot).filter(ParkingSlot.slot_code == "B1-A03").first()
    assert slot.physical_status == PhysicalStatus.MAINTENANCE.value
    db.close()


def test_maintenance_lock_camera_occupied_rejected(test_client, isolated_db):
    """Camera observing OCCUPIED for a MAINTENANCE bay must be rejected to protect admin lock."""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A03",  # Seeded as MAINTENANCE
        "occupancy_state": "OCCUPIED",
        "confidence": 0.98,
        "frame_timestamp": datetime.now(timezone.utc).isoformat()
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    
    with patch.object(ws_manager, 'broadcast_all', new_callable=AsyncMock) as mock_broadcast:
        res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
        assert res.status_code == 200
        data = res.json()
        assert data["status"] == "rejected"
        assert data["reason"] == "ADMIN_MAINTENANCE_LOCK"
        assert data["physical_status"] == PhysicalStatus.MAINTENANCE.value
        assert data["changed"] is False
        mock_broadcast.assert_not_called()

    db = isolated_db()
    slot = db.query(ParkingSlot).filter(ParkingSlot.slot_code == "B1-A03").first()
    assert slot.physical_status == PhysicalStatus.MAINTENANCE.value
    db.close()


# ==============================================================================
# SECTION D — ACTIVE RESERVATION & SESSION PROTECTION TESTS
# ==============================================================================

def test_active_reservation_protection_camera_available_rejected(test_client, isolated_db):
    """Camera observing AVAILABLE for a bay with active CONFIRMED reservation must be rejected."""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A04",  # Has active reservation #101
        "occupancy_state": "AVAILABLE",
        "confidence": 0.95,
        "frame_timestamp": datetime.now(timezone.utc).isoformat()
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    
    with patch.object(ws_manager, 'broadcast_all', new_callable=AsyncMock) as mock_broadcast:
        res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
        assert res.status_code == 200
        data = res.json()
        assert data["status"] == "rejected"
        assert data["reason"] == "ACTIVE_RESERVATION_PROTECTION"
        assert data["changed"] is False
        mock_broadcast.assert_not_called()

    # Slot remains OCCUPIED in database
    db = isolated_db()
    slot = db.query(ParkingSlot).filter(ParkingSlot.slot_code == "B1-A04").first()
    assert slot.physical_status == PhysicalStatus.OCCUPIED.value
    db.close()


def test_active_session_protection_camera_available_rejected(test_client, isolated_db):
    """Camera observing AVAILABLE for a bay with an active parking session must be rejected."""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A05",  # Has active session #201
        "occupancy_state": "AVAILABLE",
        "confidence": 0.95,
        "frame_timestamp": datetime.now(timezone.utc).isoformat()
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    
    with patch.object(ws_manager, 'broadcast_all', new_callable=AsyncMock) as mock_broadcast:
        res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
        assert res.status_code == 200
        data = res.json()
        assert data["status"] == "rejected"
        assert data["reason"] == "ACTIVE_SESSION_PROTECTION"
        assert data["changed"] is False
        mock_broadcast.assert_not_called()

    # Slot remains OCCUPIED in database
    db = isolated_db()
    slot = db.query(ParkingSlot).filter(ParkingSlot.slot_code == "B1-A05").first()
    assert slot.physical_status == PhysicalStatus.OCCUPIED.value
    db.close()


# ==============================================================================
# SECTION E — NORMAL OCCUPANCY TRANSITIONS (AVAILABLE <-> OCCUPIED)
# ==============================================================================

def test_normal_bay_available_to_occupied_transition(test_client, isolated_db):
    """Normal AVAILABLE bay observed as OCCUPIED must transition and broadcast."""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A01",  # Seeded as AVAILABLE
        "occupancy_state": "OCCUPIED",
        "confidence": 0.91,
        "frame_timestamp": datetime.now(timezone.utc).isoformat()
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    
    with patch.object(ws_manager, 'broadcast_all', new_callable=AsyncMock) as mock_broadcast:
        res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
        assert res.status_code == 200
        data = res.json()
        assert data["status"] == "success"
        assert data["physical_status"] == PhysicalStatus.OCCUPIED.value
        assert data["changed"] is True
        
        # Verify WebSocket broadcast was dispatched
        mock_broadcast.assert_called_once()
        broadcast_call = mock_broadcast.call_args[0][0]
        assert broadcast_call["slot_code"] == "B1-A01"
        assert broadcast_call["physical_status"] == "OCCUPIED"

    # Verify database state was committed
    db = isolated_db()
    slot = db.query(ParkingSlot).filter(ParkingSlot.slot_code == "B1-A01").first()
    assert slot.physical_status == PhysicalStatus.OCCUPIED.value
    
    # Verify OccupancyLog record exists
    log = db.query(OccupancyLog).filter(OccupancyLog.slot_id == slot.id).order_by(OccupancyLog.id.desc()).first()
    assert log is not None
    assert log.new_status == "OCCUPIED"
    db.close()


def test_normal_bay_occupied_to_available_transition(test_client, isolated_db):
    """Normal OCCUPIED bay (without reservation or session) observed as AVAILABLE must transition and broadcast."""
    payload = {
        "camera_code": "CAM-B1-01",
        "slot_code": "B1-A02",  # Seeded as OCCUPIED, no reservation, no session
        "occupancy_state": "AVAILABLE",
        "confidence": 0.94,
        "frame_timestamp": datetime.now(timezone.utc).isoformat()
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    
    with patch.object(ws_manager, 'broadcast_all', new_callable=AsyncMock) as mock_broadcast:
        res = test_client.post("/api/ai/occupancy-events", json=payload, headers=headers)
        assert res.status_code == 200
        data = res.json()
        assert data["status"] == "success"
        assert data["physical_status"] == PhysicalStatus.AVAILABLE.value
        assert data["changed"] is True
        
        mock_broadcast.assert_called_once()
        broadcast_call = mock_broadcast.call_args[0][0]
        assert broadcast_call["slot_code"] == "B1-A02"
        assert broadcast_call["physical_status"] == "AVAILABLE"

    db = isolated_db()
    slot = db.query(ParkingSlot).filter(ParkingSlot.slot_code == "B1-A02").first()
    assert slot.physical_status == PhysicalStatus.AVAILABLE.value
    db.close()


# ==============================================================================
# SECTION F — BATCH PROCESSING WITH GRACEFUL REJECTION HANDLING
# ==============================================================================

def test_batch_occupancy_processing(test_client):
    """Batch endpoint must process valid and rejected events gracefully without crashing."""
    now = datetime.now(timezone.utc)
    batch_payload = {
        "camera_code": "CAM-B1-01",
        "events": [
            {
                "camera_code": "CAM-B1-01",
                "slot_code": "B1-A03",  # MAINTENANCE -> rejected
                "occupancy_state": "OCCUPIED",
                "confidence": 0.92,
                "frame_timestamp": now.isoformat()
            },
            {
                "camera_code": "CAM-B1-01",
                "slot_code": "B1-A01",  # Fresh event -> success
                "occupancy_state": "OCCUPIED",
                "confidence": 0.90,
                "frame_timestamp": now.isoformat()
            }
        ]
    }
    headers = {"X-AI-API-Key": TEST_VALID_API_KEY}
    res = test_client.post("/api/ai/batch-events", json=batch_payload, headers=headers)
    assert res.status_code == 200
    data = res.json()
    assert data["processed"] == 2
    assert data["events"][0]["status"] == "rejected"
    assert data["events"][0]["reason"] == "ADMIN_MAINTENANCE_LOCK"
    assert data["events"][1]["status"] == "success"
