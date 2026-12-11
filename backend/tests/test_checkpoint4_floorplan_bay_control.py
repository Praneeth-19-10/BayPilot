import os
import tempfile
from datetime import datetime, timezone, timedelta
from unittest.mock import patch
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.main import app
from backend.app.core.security import create_access_token
from backend.app.database.session import get_db
from backend.app.models.entities import (
    Base, User, UserRole, Mall, Floor, ParkingZone, ParkingSlot, Vehicle,
    BayType, PhysicalStatus, Camera, CameraSlotMapping, Reservation,
    ReservationStatus, ParkingSession, SessionStatus, PaymentStatus,
    OccupancyLog, AuditLog
)
from backend.app.websocket.manager import ws_manager


@pytest.fixture(scope="module")
def cp4_env():
    """Isolated temporary SQLite environment for Checkpoint 4 floor plan & bay control tests."""
    temp_dir = tempfile.mkdtemp()
    temp_db_path = os.path.join(temp_dir, "test_cp4_floorplan.db")
    engine = create_engine(f"sqlite:///{temp_db_path}", connect_args={"check_same_thread": False})
    TestingSessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
    Base.metadata.create_all(bind=engine)

    db = TestingSessionLocal()
    now = datetime.now(timezone.utc)

    admin_user = User(
        id=1, email="cp4admin@parksmart.test", hashed_password="hash",
        full_name="CP4 Facility Admin", role=UserRole.ADMIN.value
    )
    cust_user = User(
        id=2, email="cp4cust@parksmart.test", hashed_password="hash",
        full_name="CP4 Driver", role=UserRole.CUSTOMER.value
    )
    db.add_all([admin_user, cust_user])

    mall_a = Mall(
        id=101, name="Mall Alpha Towers", slug="mall-alpha-cp4",
        address="100 MG Road", city="Bangalore", is_active=True
    )
    mall_b = Mall(
        id=102, name="Orion Empty Plaza", slug="orion-empty-cp4",
        address="200 Whitefield", city="Bangalore", is_active=True
    )
    mall_inactive = Mall(
        id=103, name="Archived Mall", slug="archived-cp4",
        address="300 Old Airport", city="Bangalore", is_active=False
    )
    db.add_all([mall_a, mall_b, mall_inactive])

    fl_a1 = Floor(
        id=1001, mall_id=101, floor_code="B1", name="Basement 1",
        floor_level=1, total_slots=5, ev_slots=1, accessible_slots=1, is_active=True
    )
    fl_b1 = Floor(
        id=1002, mall_id=102, floor_code="L1", name="Ground Level Empty",
        floor_level=1, total_slots=0, is_active=True
    )
    fl_b2 = Floor(
        id=1003, mall_id=102, floor_code="B1", name="Underground Empty",
        floor_level=2, total_slots=0, is_active=True
    )
    fl_inactive = Floor(
        id=1004, mall_id=103, floor_code="B1", name="Closed B1",
        floor_level=1, total_slots=1, is_active=True
    )
    db.add_all([fl_a1, fl_b1, fl_b2, fl_inactive])

    z_north = ParkingZone(id=201, floor_id=1001, code="Zone A", name="North Wing", zone_type="standard")
    z_south = ParkingZone(id=202, floor_id=1001, code="Zone B", name="South Wing", zone_type="ev_accessible")
    db.add_all([z_north, z_south])

    slots = [
        ParkingSlot(
            id=10001, floor_id=1001, zone_id=201, slot_code="A-B1-01",
            bay_type=BayType.EV.value, physical_status=PhysicalStatus.AVAILABLE.value,
            x_pos=80.0, y_pos=60.0, width=55.0, height=95.0, rotation=0.0,
            distance_to_entrance=12.0, is_active=True
        ),
        ParkingSlot(
            id=10002, floor_id=1001, zone_id=201, slot_code="A-B1-02",
            bay_type=BayType.ACCESSIBLE.value, physical_status=PhysicalStatus.AVAILABLE.value,
            x_pos=155.0, y_pos=60.0, width=55.0, height=95.0, rotation=0.0,
            distance_to_entrance=15.0, is_active=True
        ),
        ParkingSlot(
            id=10003, floor_id=1001, zone_id=202, slot_code="A-B1-03",
            bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.OCCUPIED.value,
            x_pos=80.0, y_pos=280.0, width=55.0, height=95.0, rotation=180.0,
            distance_to_entrance=22.0, is_active=True
        ),
        ParkingSlot(
            id=10004, floor_id=1001, zone_id=202, slot_code="A-B1-04",
            bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.MAINTENANCE.value,
            x_pos=155.0, y_pos=280.0, width=55.0, height=95.0, rotation=180.0,
            distance_to_entrance=25.0, is_active=True
        ),
        ParkingSlot(
            id=10005, floor_id=1001, zone_id=202, slot_code="A-B1-05",
            bay_type=BayType.COMPACT.value, physical_status=PhysicalStatus.UNKNOWN.value,
            x_pos=230.0, y_pos=280.0, width=55.0, height=95.0, rotation=180.0,
            distance_to_entrance=28.0, is_active=True
        ),
        ParkingSlot(
            id=10006, floor_id=1004, slot_code="ARCH-01",
            bay_type=BayType.STANDARD.value, physical_status=PhysicalStatus.AVAILABLE.value,
            x_pos=80.0, y_pos=60.0, width=55.0, height=95.0, rotation=0.0,
            is_active=True
        ),
    ]
    db.add_all(slots)

    cam_online = Camera(
        id=1, mall_id=101, floor_id=1001, camera_code="CAM-ALPHA-ON",
        name="Alpha North Cam", status="ONLINE", last_heartbeat=now
    )
    cam_offline = Camera(
        id=2, mall_id=101, floor_id=1001, camera_code="CAM-ALPHA-OFF",
        name="Alpha South Cam", status="OFFLINE", last_heartbeat=now - timedelta(hours=1)
    )
    db.add_all([cam_online, cam_offline])

    db.add_all([
        CameraSlotMapping(id=1, camera_id=1, slot_id=10001, polygon_coordinates="[[0,0],[1,0],[1,1],[0,1]]"),
        CameraSlotMapping(id=2, camera_id=1, slot_id=10002, polygon_coordinates="[[0,0],[1,0],[1,1],[0,1]]"),
        CameraSlotMapping(id=3, camera_id=2, slot_id=10003, polygon_coordinates="[[0,0],[1,0],[1,1],[0,1]]"),
    ])

    veh = Vehicle(id=1, user_id=2, license_plate="KA01CP4000", vehicle_type="car", is_default=True)
    db.add(veh)

    res_conf = Reservation(
        id=501, reservation_code="RES-CP4-CONF", qr_token="QR-CP4-CONF",
        user_id=2, slot_id=10002, vehicle_id=1,
        start_time=now + timedelta(minutes=15), end_time=now + timedelta(hours=2),
        total_amount=80.0, status=ReservationStatus.CONFIRMED.value, payment_status=PaymentStatus.PAID.value
    )
    res_checked_in = Reservation(
        id=502, reservation_code="RES-CP4-CHKIN", qr_token="QR-CP4-CHKIN",
        user_id=2, slot_id=10003, vehicle_id=1,
        start_time=now - timedelta(hours=3), end_time=now - timedelta(hours=1),
        total_amount=80.0, status=ReservationStatus.CHECKED_IN.value, payment_status=PaymentStatus.PAID.value
    )
    db.add_all([res_conf, res_checked_in])

    sess_active = ParkingSession(
        id=601, session_code="SES-CP4-ACT", reservation_id=502,
        slot_id=10003, user_id=2, vehicle_id=1,
        entry_time=now - timedelta(hours=2), status=SessionStatus.ACTIVE.value,
        scheduled_start_time=now - timedelta(hours=3), scheduled_end_time=now - timedelta(hours=1),
        payment_status=PaymentStatus.PAID.value
    )
    db.add(sess_active)

    db.commit()
    db.close()

    def override_get_db():
        s = TestingSessionLocal()
        try:
            yield s
        finally:
            s.close()

    prior_override = app.dependency_overrides.get(get_db)
    app.dependency_overrides[get_db] = override_get_db

    admin_token = create_access_token(data={"sub": "1", "role": "admin"})
    cust_token = create_access_token(data={"sub": "2", "role": "customer"})

    with TestClient(app) as client:
        yield {
            "client": client,
            "SessionLocal": TestingSessionLocal,
            "admin_token": admin_token,
            "cust_token": cust_token,
            "admin_headers": {"Authorization": f"Bearer {admin_token}"},
            "cust_headers": {"Authorization": f"Bearer {cust_token}"},
        }

    if prior_override is not None:
        app.dependency_overrides[get_db] = prior_override
    else:
        app.dependency_overrides.pop(get_db, None)

    try:
        engine.dispose()
    except Exception:
        pass


def test_01_rbac_enforcement_on_slot_endpoints(cp4_env):
    client = cp4_env["client"]
    assert client.get("/api/admin/slots").status_code == 401
    assert client.get("/api/admin/slots/10001").status_code == 401
    assert client.put("/api/admin/slots/10001/status?status_in=MAINTENANCE").status_code == 401

    assert client.get("/api/admin/slots", headers=cp4_env["cust_headers"]).status_code == 403
    assert client.get("/api/admin/slots/10001", headers=cp4_env["cust_headers"]).status_code == 403
    assert (
        client.put("/api/admin/slots/10001/status?status_in=MAINTENANCE", headers=cp4_env["cust_headers"]).status_code
        == 403
    )


def test_02_admin_floors_scoping_and_bookable_counts(cp4_env):
    client = cp4_env["client"]
    headers = cp4_env["admin_headers"]

    res1 = client.get("/api/admin/floors?mall_id=101", headers=headers)
    assert res1.status_code == 200
    floors1 = res1.json()
    assert len(floors1) == 1
    fl = floors1[0]
    assert fl["id"] == 1001
    assert fl["total_slots"] == 5
    assert fl["available_slots"] == 2
    assert fl["reserved_slots"] == 1
    assert fl["bookable_available_slots"] == 1
    assert fl["occupied_slots"] == 1
    assert fl["maintenance_slots"] == 1
    assert fl["unknown_slots"] == 1
    assert fl["active_reservations"] == 2

    res2 = client.get("/api/admin/floors?mall_id=102", headers=headers)
    assert res2.status_code == 200
    floors2 = res2.json()
    assert len(floors2) == 2
    assert all(f["total_slots"] == 0 and f["occupied_slots"] == 0 for f in floors2)

    # Inactive mall floors are excluded from unfiltered All Facilities floors
    res_all = client.get("/api/admin/floors", headers=headers)
    assert res_all.status_code == 200
    assert {f["mall_id"] for f in res_all.json()} == {101, 102}


def test_03_admin_slots_enrichment_geometry_and_operational_statuses(cp4_env):
    client = cp4_env["client"]
    res = client.get("/api/admin/slots?mall_id=101&floor_id=1001", headers=cp4_env["admin_headers"])
    assert res.status_code == 200
    by_code = {s["slot_code"]: s for s in res.json()}
    assert set(by_code.keys()) == {"A-B1-01", "A-B1-02", "A-B1-03", "A-B1-04", "A-B1-05"}

    s1 = by_code["A-B1-01"]
    assert s1["mall_id"] == 101
    assert s1["mall_name"] == "Mall Alpha Towers"
    assert s1["floor_code"] == "B1"
    assert s1["zone_code"] == "Zone A"
    assert s1["zone_name"] == "North Wing"
    assert s1["operational_status"] == "AVAILABLE"
    assert s1["camera_code"] == "CAM-ALPHA-ON"
    assert s1["camera_status"] == "ONLINE"
    assert (s1["x_pos"], s1["y_pos"], s1["width"], s1["height"]) == (80.0, 60.0, 55.0, 95.0)

    s2 = by_code["A-B1-02"]
    assert s2["physical_status"] == "AVAILABLE"
    assert s2["is_reserved"] is True
    assert s2["operational_status"] == "RESERVED"
    assert s2["active_reservation_code"] == "RES-CP4-CONF"
    assert s2["vehicle_plate"] == "KA01CP4000"

    s3 = by_code["A-B1-03"]
    assert s3["physical_status"] == "OCCUPIED"
    assert s3["operational_status"] == "OCCUPIED"
    assert s3["has_active_session"] is True
    assert s3["active_session_code"] == "SES-CP4-ACT"
    assert s3["is_reserved"] is True
    assert s3["active_reservation_code"] == "RES-CP4-CHKIN"
    assert s3["camera_code"] == "CAM-ALPHA-OFF"
    assert s3["camera_status"] == "OFFLINE"

    assert by_code["A-B1-04"]["operational_status"] == "MAINTENANCE"
    assert by_code["A-B1-05"]["operational_status"] == "UNKNOWN"


def test_04_cross_facility_and_invalid_filter_validation(cp4_env):
    client = cp4_env["client"]
    headers = cp4_env["admin_headers"]

    # Floor 1001 belongs to Mall 101, not Mall 102
    assert client.get("/api/admin/slots?mall_id=102&floor_id=1001", headers=headers).status_code == 400
    assert client.get("/api/admin/slots?mall_id=101&floor_id=99999", headers=headers).status_code == 404
    assert client.get("/api/admin/slots?mall_id=99999", headers=headers).status_code == 404
    assert client.get("/api/admin/slots?mall_id=103", headers=headers).status_code == 404


def test_05_empty_facility_preserves_zero_bays_without_fabrication(cp4_env):
    client = cp4_env["client"]
    headers = cp4_env["admin_headers"]

    r1 = client.get("/api/admin/slots?mall_id=102&floor_id=1002", headers=headers)
    assert r1.status_code == 200
    assert r1.json() == []

    r2 = client.get("/api/admin/slots?mall_id=102", headers=headers)
    assert r2.status_code == 200
    assert r2.json() == []


def test_06_single_slot_detail_ownership_and_history(cp4_env):
    client = cp4_env["client"]
    headers = cp4_env["admin_headers"]

    ok = client.get("/api/admin/slots/10001?mall_id=101&floor_id=1001", headers=headers)
    assert ok.status_code == 200
    body = ok.json()
    assert body["slot_code"] == "A-B1-01"
    assert isinstance(body["recent_logs"], list)

    assert client.get("/api/admin/slots/10001?mall_id=102", headers=headers).status_code == 400
    assert client.get("/api/admin/slots/10001?floor_id=1002", headers=headers).status_code == 400
    assert client.get("/api/admin/slots/10006", headers=headers).status_code == 404
    assert client.get("/api/admin/slots/99999", headers=headers).status_code == 404


def test_07_manual_override_persists_occupancy_and_audit_logs(cp4_env):
    client = cp4_env["client"]
    headers = cp4_env["admin_headers"]

    res = client.put(
        "/api/admin/slots/10001/status?status_in=MAINTENANCE&mall_id=101&floor_id=1001&reason=LampRepair",
        headers=headers,
    )
    assert res.status_code == 200
    body = res.json()
    assert body["status"] == "success"
    assert body["previous_status"] == "AVAILABLE"
    assert body["new_status"] == "MAINTENANCE"
    assert body["mall_id"] == 101
    assert body["floor_id"] == 1001

    db = cp4_env["SessionLocal"]()
    try:
        log = (
            db.query(OccupancyLog)
            .filter(OccupancyLog.slot_id == 10001, OccupancyLog.detection_source == "MANUAL_OVERRIDE")
            .order_by(OccupancyLog.id.desc())
            .first()
        )
        assert log is not None
        assert log.previous_status == "AVAILABLE"
        assert log.new_status == "MAINTENANCE"

        audit = (
            db.query(AuditLog)
            .filter(AuditLog.action == "SLOT_STATUS_OVERRIDE", AuditLog.entity_id == "A-B1-01")
            .order_by(AuditLog.id.desc())
            .first()
        )
        assert audit is not None
        assert "LampRepair" in audit.details
    finally:
        db.close()

    # Restore clean state
    restore = client.put(
        "/api/admin/slots/10001/status?status_in=AVAILABLE&mall_id=101&floor_id=1001",
        headers=headers,
    )
    assert restore.status_code == 200
    assert restore.json()["new_status"] == "AVAILABLE"


def test_08_invalid_status_enum_rejected(cp4_env):
    client = cp4_env["client"]
    res = client.put(
        "/api/admin/slots/10001/status?status_in=RESERVED_FAKE&mall_id=101",
        headers=cp4_env["admin_headers"],
    )
    assert res.status_code == 400
    assert "Invalid slot status" in res.json()["detail"]


def test_09_cross_facility_and_cross_floor_override_rejected(cp4_env):
    client = cp4_env["client"]
    headers = cp4_env["admin_headers"]

    r_mall = client.put(
        "/api/admin/slots/10001/status?status_in=MAINTENANCE&mall_id=102",
        headers=headers,
    )
    assert r_mall.status_code == 409

    r_floor = client.put(
        "/api/admin/slots/10001/status?status_in=MAINTENANCE&mall_id=101&floor_id=1002",
        headers=headers,
    )
    assert r_floor.status_code == 409

    r_inactive = client.put(
        "/api/admin/slots/10006/status?status_in=MAINTENANCE",
        headers=headers,
    )
    assert r_inactive.status_code == 404


def test_10_override_conflict_with_active_session_blocked(cp4_env):
    client = cp4_env["client"]
    headers = cp4_env["admin_headers"]

    for blocked_target in ("AVAILABLE", "MAINTENANCE", "UNKNOWN"):
        res = client.put(
            f"/api/admin/slots/10003/status?status_in={blocked_target}&mall_id=101&floor_id=1001",
            headers=headers,
        )
        assert res.status_code == 409
        assert "SES-CP4-ACT" in res.json()["detail"]

    detail = client.get("/api/admin/slots/10003", headers=headers).json()
    assert detail["physical_status"] == "OCCUPIED"


def test_11_override_conflict_with_confirmed_reservation_blocked(cp4_env):
    client = cp4_env["client"]
    headers = cp4_env["admin_headers"]

    for blocked_target in ("AVAILABLE", "MAINTENANCE", "UNKNOWN"):
        res = client.put(
            f"/api/admin/slots/10002/status?status_in={blocked_target}&mall_id=101&floor_id=1001",
            headers=headers,
        )
        assert res.status_code == 409
        assert "RES-CP4-CONF" in res.json()["detail"]

    detail = client.get("/api/admin/slots/10002", headers=headers).json()
    assert detail["operational_status"] == "RESERVED"


def test_12_commit_before_broadcast_and_facility_scoped_ws_delivery(cp4_env):
    client = cp4_env["client"]
    headers = cp4_env["admin_headers"]
    admin_token = cp4_env["admin_token"]

    observed_db_status_during_broadcast = []
    original_broadcast = ws_manager.broadcast_all

    async def spy_broadcast(message, mall_id=None, scope_type="FACILITY_SCOPED"):
        s = cp4_env["SessionLocal"]()
        try:
            row = s.query(ParkingSlot).filter(ParkingSlot.id == 10001).first()
            observed_db_status_during_broadcast.append((row.physical_status, mall_id))
        finally:
            s.close()
        return await original_broadcast(message, mall_id=mall_id, scope_type=scope_type)

    with client.websocket_connect("/ws/admin?mall_id=101") as ws_m1, client.websocket_connect(
        "/ws/admin?mall_id=102"
    ) as ws_m2:
        ws_m1.send_json({"type": "AUTHENTICATE", "token": admin_token})
        assert ws_m1.receive_json()["event_type"] == "CONNECTION_ESTABLISHED"

        ws_m2.send_json({"type": "AUTHENTICATE", "token": admin_token})
        assert ws_m2.receive_json()["event_type"] == "CONNECTION_ESTABLISHED"

        with patch.object(ws_manager, "broadcast_all", side_effect=spy_broadcast):
            res = client.put(
                "/api/admin/slots/10001/status?status_in=OCCUPIED&mall_id=101&floor_id=1001",
                headers=headers,
            )
            assert res.status_code == 200

        # Assert DB commit completed strictly before broadcast_all fired
        assert observed_db_status_during_broadcast == [("OCCUPIED", 101)]

        # Mall 101 subscriber receives scoped PARKING_SLOT_UPDATED
        ev_m1 = ws_m1.receive_json()
        assert ev_m1["event_type"] == "PARKING_SLOT_UPDATED"
        assert ev_m1["mall_id"] == 101
        assert ev_m1["floor_id"] == 1001
        assert ev_m1["slot_id"] == 10001
        assert ev_m1["physical_status"] == "OCCUPIED"

        # Mall 102 subscriber must NOT receive Mall 101's event before ping->pong barrier
        ws_m2.send_text("ping")
        assert ws_m2.receive_text() == "pong"

    # Restore clean state
    client.put("/api/admin/slots/10001/status?status_in=AVAILABLE&mall_id=101&floor_id=1001", headers=headers)


def test_13_full_status_cycle_and_recent_logs_ordering(cp4_env):
    client = cp4_env["client"]
    headers = cp4_env["admin_headers"]

    for target in ("UNKNOWN", "OCCUPIED", "AVAILABLE", "MAINTENANCE"):
        r = client.put(
            f"/api/admin/slots/10004/status?status_in={target}&mall_id=101&floor_id=1001",
            headers=headers,
        )
        assert r.status_code == 200
        assert r.json()["new_status"] == target

    detail = client.get("/api/admin/slots/10004", headers=headers).json()
    assert detail["physical_status"] == "MAINTENANCE"
    assert len(detail["recent_logs"]) >= 4
    assert detail["recent_logs"][0]["new_status"] == "MAINTENANCE"
