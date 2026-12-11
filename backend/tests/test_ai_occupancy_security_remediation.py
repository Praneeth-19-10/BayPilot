import json
import os
import tempfile
from datetime import datetime, timedelta, timezone
from unittest.mock import AsyncMock, patch

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.exc import SQLAlchemyError
from sqlalchemy.orm import sessionmaker

from backend.app.core.config import settings
from backend.app.database.session import get_db
from backend.app.main import app
from backend.app.models.entities import (
    Base,
    BayType,
    Camera,
    CameraSlotMapping,
    Floor,
    Mall,
    OccupancyLog,
    ParkingSession,
    ParkingSlot,
    PaymentStatus,
    PhysicalStatus,
    Reservation,
    ReservationStatus,
    SessionStatus,
    User,
    UserRole,
)
from backend.app.websocket.manager import ws_manager

TEST_AI_KEY = "test_ai_security_remediation_secret_key_48_chars_minimum_xyz"
POLY = json.dumps([[0.1, 0.1], [0.2, 0.1], [0.2, 0.2], [0.1, 0.2]])


@pytest.fixture(scope="module")
def ai_security_env():
    """
    Isolated temporary SQLite DB for AI occupancy ingestion security tests.
    Never modifies parksmart.db.
    """
    temp_dir = tempfile.mkdtemp()
    temp_db_path = os.path.join(temp_dir, "test_ai_security.db")
    engine = create_engine(f"sqlite:///{temp_db_path}", connect_args={"check_same_thread": False})
    SessionLocalTest = sessionmaker(autocommit=False, autoflush=False, bind=engine)
    Base.metadata.create_all(bind=engine)

    db = SessionLocalTest()
    now = datetime.now(timezone.utc)

    user = User(
        id=1,
        email="driver_ai_sec@example.com",
        hashed_password="hash",
        full_name="Driver Sec",
        role=UserRole.CUSTOMER.value,
    )
    db.add(user)

    mall1 = Mall(id=1, name="Mall One", slug="mall-one", address="Addr 1", city="BLR", is_active=True)
    mall2 = Mall(id=2, name="Mall Two", slug="mall-two", address="Addr 2", city="BLR", is_active=True)
    mall3 = Mall(id=3, name="Mall Inactive", slug="mall-three", address="Addr 3", city="BLR", is_active=False)
    db.add_all([mall1, mall2, mall3])

    f11 = Floor(id=11, mall_id=1, floor_code="B1", name="Mall 1 B1", floor_level=1, total_slots=6, is_active=True)
    f12 = Floor(id=12, mall_id=1, floor_code="B2", name="Mall 1 B2", floor_level=2, total_slots=2, is_active=True)
    f13 = Floor(id=13, mall_id=1, floor_code="B3", name="Mall 1 Inactive", floor_level=3, total_slots=1, is_active=False)
    f21 = Floor(id=21, mall_id=2, floor_code="B1", name="Mall 2 B1", floor_level=1, total_slots=2, is_active=True)
    f31 = Floor(id=31, mall_id=3, floor_code="B1", name="Mall 3 Inactive", floor_level=1, total_slots=1, is_active=True)
    db.add_all([f11, f12, f13, f21, f31])

    # Deliberately reuse slot_code 'SHARED-A01' across Mall 1 (id=101) and Mall 2 (id=201)
    s101 = ParkingSlot(id=101, floor_id=11, slot_code="SHARED-A01", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    s102 = ParkingSlot(id=102, floor_id=11, slot_code="M1-F1-UNMAPPED", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    s103 = ParkingSlot(id=103, floor_id=11, slot_code="M1-F1-INACTIVE", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=False)
    s104 = ParkingSlot(id=104, floor_id=11, slot_code="M1-F1-MAINT", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.MAINTENANCE.value, is_active=True)
    s105 = ParkingSlot(id=105, floor_id=11, slot_code="M1-F1-RES", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.OCCUPIED.value, is_active=True)
    s106 = ParkingSlot(id=106, floor_id=11, slot_code="M1-F1-SES", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.OCCUPIED.value, is_active=True)
    s107 = ParkingSlot(id=107, floor_id=12, slot_code="M1-F2-01", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    s108 = ParkingSlot(id=108, floor_id=12, slot_code="M1-F2-CROSSMAP", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    s109 = ParkingSlot(id=109, floor_id=13, slot_code="M1-F3-INACTIVE-FLOOR", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    s201 = ParkingSlot(id=201, floor_id=21, slot_code="SHARED-A01", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    s202 = ParkingSlot(id=202, floor_id=21, slot_code="M2-F1-CROSSMAP", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    s301 = ParkingSlot(id=301, floor_id=31, slot_code="M3-F1-INACTIVE-MALL", bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value, is_active=True)
    db.add_all([s101, s102, s103, s104, s105, s106, s107, s108, s109, s201, s202, s301])

    cam1 = Camera(id=1, mall_id=1, floor_id=11, camera_code="CAM-M1-F1-ON", name="M1 F1 On", status="ONLINE", last_heartbeat=now - timedelta(hours=1))
    cam2 = Camera(id=2, mall_id=1, floor_id=11, camera_code="CAM-M1-F1-OFF", name="M1 F1 Off", status="OFFLINE", last_heartbeat=now - timedelta(hours=1))
    cam3 = Camera(id=3, mall_id=1, floor_id=11, camera_code="CAM-M1-F1-ERR", name="M1 F1 Err", status="ERROR", last_heartbeat=now - timedelta(hours=1))
    cam4 = Camera(id=4, mall_id=1, floor_id=12, camera_code="CAM-M1-F2-ON", name="M1 F2 On", status="ONLINE", last_heartbeat=now - timedelta(hours=1))
    cam5 = Camera(id=5, mall_id=2, floor_id=21, camera_code="CAM-M2-F1-ON", name="M2 F1 On", status="ONLINE", last_heartbeat=now - timedelta(hours=1))
    cam6 = Camera(id=6, mall_id=1, floor_id=13, camera_code="CAM-M1-F3-INACTFLOOR", name="M1 F3", status="ONLINE", last_heartbeat=now - timedelta(hours=1))
    cam7 = Camera(id=7, mall_id=3, floor_id=31, camera_code="CAM-M3-F1-INACTMALL", name="M3 F1", status="ONLINE", last_heartbeat=now - timedelta(hours=1))
    # Corrupted camera whose mall_id disagrees with floor.mall_id (cam.mall_id=1, cam.floor_id=21 which belongs to mall 2)
    cam8 = Camera(id=8, mall_id=1, floor_id=21, camera_code="CAM-CORRUPT-OWNER", name="Corrupt Owner", status="ONLINE", last_heartbeat=now - timedelta(hours=1))
    db.add_all([cam1, cam2, cam3, cam4, cam5, cam6, cam7, cam8])
    db.flush()

    # Authorized mappings (plus s108/s202 mapped cross-floor/cross-mall to verify endpoint still blocks mismatched mappings)
    for cid, sid in [
        (1, 101), (1, 103), (1, 104), (1, 105), (1, 106),
        (1, 108),  # cross-floor DB corruption test
        (1, 202),  # cross-mall DB corruption test
        (2, 101),  # OFFLINE cam mapped to s101
        (3, 101),  # ERROR cam mapped to s101
        (4, 107),
        (5, 201),
        (6, 109),
        (7, 301),
        (8, 201),
    ]:
        db.add(CameraSlotMapping(camera_id=cid, slot_id=sid, polygon_coordinates=POLY))

    db.add(Reservation(
        id=501,
        reservation_code="RES-AI-501",
        qr_token="QR-AI-501",
        user_id=1,
        slot_id=105,
        start_time=now - timedelta(minutes=15),
        end_time=now + timedelta(hours=2),
        status=ReservationStatus.CONFIRMED.value,
        payment_status=PaymentStatus.PAID.value,
    ))
    db.add(ParkingSession(
        id=601,
        session_code="SES-AI-601",
        slot_id=106,
        user_id=1,
        entry_time=now - timedelta(minutes=20),
        status=SessionStatus.ACTIVE.value,
        payment_status=PaymentStatus.PENDING.value,
    ))
    db.commit()
    db.close()

    original_override = app.dependency_overrides.get(get_db)
    original_key = settings.AI_SERVICE_API_KEY
    settings.AI_SERVICE_API_KEY = TEST_AI_KEY

    def override_get_db():
        s = SessionLocalTest()
        try:
            yield s
        finally:
            s.close()

    app.dependency_overrides[get_db] = override_get_db
    client = TestClient(app)

    yield {"client": client, "Session": SessionLocalTest, "engine": engine}

    settings.AI_SERVICE_API_KEY = original_key
    if original_override is not None:
        app.dependency_overrides[get_db] = original_override
    else:
        app.dependency_overrides.pop(get_db, None)
    Base.metadata.drop_all(bind=engine)
    engine.dispose()
    try:
        os.remove(temp_db_path)
        os.rmdir(temp_dir)
    except Exception:
        pass


def _headers():
    return {"X-AI-API-Key": TEST_AI_KEY}


def _now_iso(offset_sec: int = 0) -> str:
    return (datetime.now(timezone.utc) + timedelta(seconds=offset_sec)).isoformat()


def _snapshot_db(SessionCls):
    db = SessionCls()
    try:
        slots = {s.id: s.physical_status for s in db.query(ParkingSlot).order_by(ParkingSlot.id).all()}
        logs_count = db.query(OccupancyLog).count()
        cams = {c.camera_code: (c.status, c.last_heartbeat) for c in db.query(Camera).all()}
        return slots, logs_count, cams
    finally:
        db.close()


# ------------------------------------------------------------------------------
# 1 & 15 & 16. Valid camera/mapping, duplicate-slot disambiguation, commit-before-broadcast, dedup
# ------------------------------------------------------------------------------

def test_01_valid_camera_mapping_disambiguates_shared_slot_code_and_commits_before_broadcast(ai_security_env):
    client = ai_security_env["client"]
    SessionCls = ai_security_env["Session"]

    commit_verified_inside_broadcast = False

    async def verify_committed_before_ws(data, mall_id=None):
        nonlocal commit_verified_inside_broadcast
        verify_db = SessionCls()
        try:
            s101 = verify_db.query(ParkingSlot).filter(ParkingSlot.id == 101).first()
            s201 = verify_db.query(ParkingSlot).filter(ParkingSlot.id == 201).first()
            assert s101.physical_status == PhysicalStatus.OCCUPIED.value
            assert s201.physical_status == PhysicalStatus.AVAILABLE.value
            latest_log = verify_db.query(OccupancyLog).filter(OccupancyLog.slot_id == 101).order_by(OccupancyLog.id.desc()).first()
            assert latest_log is not None and latest_log.new_status == PhysicalStatus.OCCUPIED.value
            assert mall_id == 1
            commit_verified_inside_broadcast = True
        finally:
            verify_db.close()

    with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock) as mock_ws:
        mock_ws.side_effect = verify_committed_before_ws
        res = client.post(
            "/api/ai/occupancy-events",
            json={
                "camera_code": "CAM-M1-F1-ON",
                "slot_code": "SHARED-A01",
                "mall_id": 1,
                "floor_id": 11,
                "occupancy_state": "OCCUPIED",
                "confidence": 0.95,
                "frame_timestamp": _now_iso(),
            },
            headers=_headers(),
        )
        assert res.status_code == 200
        assert res.json()["status"] == "success"
        assert res.json()["changed"] is True
        mock_ws.assert_called_once()
        assert commit_verified_inside_broadcast is True

    # Test 16: Repeated unchanged state creates ZERO duplicate OccupancyLog rows and ZERO WS broadcasts
    _, logs_before, _ = _snapshot_db(SessionCls)
    with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock) as mock_ws:
        res_dup = client.post(
            "/api/ai/occupancy-events",
            json={
                "camera_code": "CAM-M1-F1-ON",
                "slot_code": "SHARED-A01",
                "occupancy_state": "OCCUPIED",
                "confidence": 0.99,
                "frame_timestamp": _now_iso(),
            },
            headers=_headers(),
        )
        assert res_dup.status_code == 200
        assert res_dup.json()["changed"] is False
        mock_ws.assert_not_called()
    _, logs_after, _ = _snapshot_db(SessionCls)
    assert logs_after == logs_before

    # Supported boundary values (0.0 confidence and UNKNOWN -> AVAILABLE transitions) succeed cleanly
    with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock) as mock_ws:
        res_unk = client.post(
            "/api/ai/occupancy-events",
            json={
                "camera_code": "CAM-M1-F1-ON",
                "slot_code": "SHARED-A01",
                "occupancy_state": "UNKNOWN",
                "confidence": 0.0,
                "frame_timestamp": _now_iso(),
            },
            headers=_headers(),
        )
        assert res_unk.status_code == 200 and res_unk.json()["physical_status"] == "UNKNOWN"
        res_avail = client.post(
            "/api/ai/occupancy-events",
            json={
                "camera_code": "CAM-M1-F1-ON",
                "slot_code": "SHARED-A01",
                "occupancy_state": "AVAILABLE",
                "confidence": 1.0,
                "frame_timestamp": _now_iso(),
            },
            headers=_headers(),
        )
        assert res_avail.status_code == 200 and res_avail.json()["physical_status"] == "AVAILABLE"
        assert mock_ws.call_count == 2


# ------------------------------------------------------------------------------
# 2, 3, 4, 5, 6, 7, 8, 9, 13, 14. Unknown/Inactive/Cross-Mall/Cross-Floor/Unmapped/Inactive-Slot
# ------------------------------------------------------------------------------

@pytest.mark.parametrize(
    "label,payload,expected_status,expected_reason",
    [
        (
            "unknown_camera",
            {"camera_code": "CAM-DOES-NOT-EXIST", "slot_code": "SHARED-A01", "occupancy_state": "OCCUPIED", "confidence": 0.9},
            404,
            "UNKNOWN_CAMERA",
        ),
        (
            "offline_camera",
            {"camera_code": "CAM-M1-F1-OFF", "slot_code": "SHARED-A01", "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "INACTIVE_CAMERA",
        ),
        (
            "error_camera",
            {"camera_code": "CAM-M1-F1-ERR", "slot_code": "SHARED-A01", "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "INACTIVE_CAMERA",
        ),
        (
            "camera_mall_mismatch_payload",
            {"camera_code": "CAM-M1-F1-ON", "slot_code": "SHARED-A01", "mall_id": 2, "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "CAMERA_MALL_MISMATCH",
        ),
        (
            "camera_floor_mismatch_payload",
            {"camera_code": "CAM-M1-F1-ON", "slot_code": "SHARED-A01", "floor_id": 12, "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "CAMERA_FLOOR_MISMATCH",
        ),
        (
            "corrupt_camera_facility_ownership",
            {"camera_code": "CAM-CORRUPT-OWNER", "slot_code": "SHARED-A01", "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "CAMERA_FACILITY_MISMATCH",
        ),
        (
            "inactive_floor_camera",
            {"camera_code": "CAM-M1-F3-INACTFLOOR", "slot_code": "M1-F3-INACTIVE-FLOOR", "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "INACTIVE_FACILITY_OR_FLOOR",
        ),
        (
            "inactive_mall_camera",
            {"camera_code": "CAM-M3-F1-INACTMALL", "slot_code": "M3-F1-INACTIVE-MALL", "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "INACTIVE_FACILITY_OR_FLOOR",
        ),
        (
            "unmapped_same_floor_slot",
            {"camera_code": "CAM-M1-F1-ON", "slot_code": "M1-F1-UNMAPPED", "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "UNMAPPED_SLOT",
        ),
        (
            "cross_floor_slot_unmapped",
            {"camera_code": "CAM-M1-F1-ON", "slot_code": "M1-F2-01", "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "SLOT_FLOOR_MISMATCH",
        ),
        (
            "cross_floor_slot_even_with_corrupt_mapping",
            {"camera_code": "CAM-M1-F1-ON", "slot_code": "M1-F2-CROSSMAP", "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "SLOT_FLOOR_MISMATCH",
        ),
        (
            "cross_mall_cam2_to_mall1_slot",
            {"camera_code": "CAM-M2-F1-ON", "slot_code": "M1-F1-UNMAPPED", "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "SLOT_MALL_MISMATCH",
        ),
        (
            "cross_mall_slot_even_with_corrupt_mapping",
            {"camera_code": "CAM-M1-F1-ON", "slot_code": "M2-F1-CROSSMAP", "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "SLOT_MALL_MISMATCH",
        ),
        (
            "inactive_parking_slot",
            {"camera_code": "CAM-M1-F1-ON", "slot_code": "M1-F1-INACTIVE", "occupancy_state": "OCCUPIED", "confidence": 0.9},
            403,
            "INACTIVE_SLOT",
        ),
    ],
)
def test_02_authorization_ownership_mapping_and_active_checks_fail_closed(
    ai_security_env, label, payload, expected_status, expected_reason
):
    client = ai_security_env["client"]
    SessionCls = ai_security_env["Session"]
    slots_before, logs_before, cams_before = _snapshot_db(SessionCls)

    body = {**payload, "frame_timestamp": _now_iso()}
    with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock) as mock_ws:
        res = client.post("/api/ai/occupancy-events", json=body, headers=_headers())
        assert res.status_code == expected_status, f"{label}: got {res.status_code} {res.text}"
        detail = res.json()["detail"]
        assert detail["status"] == "rejected"
        assert detail["reason"] == expected_reason
        mock_ws.assert_not_called()

    slots_after, logs_after, cams_after = _snapshot_db(SessionCls)
    assert slots_after == slots_before, f"{label} mutated slots!"
    assert logs_after == logs_before, f"{label} added OccupancyLog!"
    assert cams_after == cams_before, f"{label} modified camera status/heartbeat!"


# ------------------------------------------------------------------------------
# 10 & 11. Invalid Confidence (neg, >1, NaN, inf, bool) & Unsupported States
# ------------------------------------------------------------------------------

@pytest.mark.parametrize(
    "raw_json_fragment",
    [
        '"confidence": -0.01',
        '"confidence": 1.001',
        '"confidence": NaN',
        '"confidence": Infinity',
        '"confidence": -Infinity',
        '"confidence": "0.95"',
        '"confidence": true',
    ],
)
def test_03_invalid_confidence_values_rejected_without_db_or_ws_side_effects(ai_security_env, raw_json_fragment):
    client = ai_security_env["client"]
    SessionCls = ai_security_env["Session"]
    slots_before, logs_before, _ = _snapshot_db(SessionCls)

    raw_body = (
        '{"camera_code": "CAM-M1-F1-ON", "slot_code": "SHARED-A01", '
        '"occupancy_state": "OCCUPIED", '
        + raw_json_fragment
        + f', "frame_timestamp": "{_now_iso()}"}}'
    )
    with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock) as mock_ws:
        res = client.post(
            "/api/ai/occupancy-events",
            content=raw_body,
            headers={**_headers(), "Content-Type": "application/json"},
        )
        assert res.status_code == 422, f"{raw_json_fragment} -> {res.status_code} {res.text}"
        mock_ws.assert_not_called()

    slots_after, logs_after, _ = _snapshot_db(SessionCls)
    assert slots_after == slots_before
    assert logs_after == logs_before


@pytest.mark.parametrize("bad_state", ["MAINTENANCE", "RESERVED", "INVALID_STATE", "", "   "])
def test_04_unsupported_occupancy_states_rejected_never_coerced_to_unknown(ai_security_env, bad_state):
    client = ai_security_env["client"]
    SessionCls = ai_security_env["Session"]
    slots_before, logs_before, _ = _snapshot_db(SessionCls)

    with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock) as mock_ws:
        res = client.post(
            "/api/ai/occupancy-events",
            json={
                "camera_code": "CAM-M1-F1-ON",
                "slot_code": "SHARED-A01",
                "occupancy_state": bad_state,
                "confidence": 0.9,
                "frame_timestamp": _now_iso(),
            },
            headers=_headers(),
        )
        assert res.status_code == 422
        mock_ws.assert_not_called()

    slots_after, logs_after, _ = _snapshot_db(SessionCls)
    assert slots_after == slots_before
    assert logs_after == logs_before


# ------------------------------------------------------------------------------
# 12 & 14 & 15 & 17. Key Auth, Replay/Stale, Commit Failure No-Broadcast, Protections
# ------------------------------------------------------------------------------

def test_05_existing_auth_stale_future_and_protections_preserved(ai_security_env):
    client = ai_security_env["client"]
    SessionCls = ai_security_env["Session"]
    slots_before, logs_before, _ = _snapshot_db(SessionCls)

    with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock) as mock_ws:
        # Missing/bad AI key
        r_noauth = client.post(
            "/api/ai/occupancy-events",
            json={"camera_code": "CAM-M1-F1-ON", "slot_code": "SHARED-A01", "occupancy_state": "OCCUPIED", "confidence": 0.9, "frame_timestamp": _now_iso()},
        )
        assert r_noauth.status_code == 401

        # Stale / replayed frame (> AI_EVENT_MAX_AGE_SECONDS)
        r_stale = client.post(
            "/api/ai/occupancy-events",
            json={"camera_code": "CAM-M1-F1-ON", "slot_code": "SHARED-A01", "occupancy_state": "OCCUPIED", "confidence": 0.9, "frame_timestamp": _now_iso(-30)},
            headers=_headers(),
        )
        assert r_stale.status_code == 422
        assert r_stale.json()["detail"]["reason"] == "STALE_TIMESTAMP"

        # Naive timestamp
        r_naive = client.post(
            "/api/ai/occupancy-events",
            json={"camera_code": "CAM-M1-F1-ON", "slot_code": "SHARED-A01", "occupancy_state": "OCCUPIED", "confidence": 0.9, "frame_timestamp": "2026-11-26T10:00:00"},
            headers=_headers(),
        )
        assert r_naive.status_code == 422
        assert r_naive.json()["detail"]["reason"] == "NAIVE_TIMESTAMP"

        # Existing maintenance, active reservation, active session protections remain enforced
        r_maint = client.post(
            "/api/ai/occupancy-events",
            json={"camera_code": "CAM-M1-F1-ON", "slot_code": "M1-F1-MAINT", "occupancy_state": "OCCUPIED", "confidence": 0.95, "frame_timestamp": _now_iso()},
            headers=_headers(),
        )
        assert r_maint.status_code == 200 and r_maint.json()["reason"] == "ADMIN_MAINTENANCE_LOCK"

        r_res = client.post(
            "/api/ai/occupancy-events",
            json={"camera_code": "CAM-M1-F1-ON", "slot_code": "M1-F1-RES", "occupancy_state": "AVAILABLE", "confidence": 0.95, "frame_timestamp": _now_iso()},
            headers=_headers(),
        )
        assert r_res.status_code == 200 and r_res.json()["reason"] == "ACTIVE_RESERVATION_PROTECTION"

        r_ses = client.post(
            "/api/ai/occupancy-events",
            json={"camera_code": "CAM-M1-F1-ON", "slot_code": "M1-F1-SES", "occupancy_state": "AVAILABLE", "confidence": 0.95, "frame_timestamp": _now_iso()},
            headers=_headers(),
        )
        assert r_ses.status_code == 200 and r_ses.json()["reason"] == "ACTIVE_SESSION_PROTECTION"

        mock_ws.assert_not_called()

    slots_after, logs_after, _ = _snapshot_db(SessionCls)
    assert slots_after == slots_before
    assert logs_after == logs_before


def test_06_commit_failure_rolls_back_and_never_broadcasts(ai_security_env):
    SessionCls = ai_security_env["Session"]
    slots_before, logs_before, _ = _snapshot_db(SessionCls)

    def failing_override_get_db():
        db = SessionCls()
        orig_commit = db.commit

        def fail_commit():
            raise SQLAlchemyError("Simulated database commit failure")

        db.commit = fail_commit
        try:
            yield db
        finally:
            db.commit = orig_commit
            db.close()

    prev = app.dependency_overrides[get_db]
    app.dependency_overrides[get_db] = failing_override_get_db
    client = TestClient(app, raise_server_exceptions=False)
    try:
        with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock) as mock_ws:
            res = client.post(
                "/api/ai/occupancy-events",
                json={
                    "camera_code": "CAM-M1-F1-ON",
                    "slot_code": "SHARED-A01",
                    "occupancy_state": "OCCUPIED",
                    "confidence": 0.92,
                    "frame_timestamp": _now_iso(),
                },
                headers=_headers(),
            )
            assert res.status_code == 500
            mock_ws.assert_not_called()
    finally:
        app.dependency_overrides[get_db] = prev

    slots_after, logs_after, _ = _snapshot_db(SessionCls)
    assert slots_after == slots_before
    assert logs_after == logs_before


def test_07_batch_rejects_mismatched_camera_code_within_batch(ai_security_env):
    client = ai_security_env["client"]
    SessionCls = ai_security_env["Session"]
    slots_before, logs_before, _ = _snapshot_db(SessionCls)

    with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock) as mock_ws:
        res = client.post(
            "/api/ai/batch-events",
            json={
                "camera_code": "CAM-M1-F1-ON",
                "events": [
                    {
                        "camera_code": "CAM-M2-F1-ON",  # spoofed different camera inside CAM-M1-F1-ON batch
                        "slot_code": "SHARED-A01",
                        "occupancy_state": "OCCUPIED",
                        "confidence": 0.9,
                        "frame_timestamp": _now_iso(),
                    }
                ],
            },
            headers=_headers(),
        )
        assert res.status_code == 200
        ev = res.json()["events"][0]
        assert ev["status"] == "rejected"
        assert ev["detail"]["reason"] == "CAMERA_BATCH_MISMATCH"
        mock_ws.assert_not_called()

    slots_after, logs_after, _ = _snapshot_db(SessionCls)
    assert slots_after == slots_before
    assert logs_after == logs_before
