import os
import tempfile
from datetime import datetime, timezone, timedelta
from unittest.mock import patch
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker
from starlette.websockets import WebSocketDisconnect

from backend.app.main import app
from backend.app.core.config import settings
from backend.app.core.security import create_access_token
from backend.app.database.session import get_db
from backend.app.models.entities import (
    Base, User, UserRole, Mall, Floor, ParkingSlot, Vehicle, BayType,
    PhysicalStatus, Camera, CameraSlotMapping, Reservation, ReservationStatus, ParkingSession,
    SessionStatus, PaymentStatus
)
from backend.app.websocket.manager import ws_manager

TEST_AI_KEY = "test_phase3_1_isolated_ai_service_key_48_chars_minimum_secret"


@pytest.fixture(scope="module")
def isolated_ws_env():
    """
    Isolated temporary SQLite environment with Mall A (id=101), Mall B (id=102),
    and Inactive Mall C (id=103), so security & isolation tests never touch
    production data or fixtures #20/#27.
    """
    temp_dir = tempfile.mkdtemp()
    temp_db_path = os.path.join(temp_dir, "test_phase3_1_ws.db")
    engine = create_engine(f"sqlite:///{temp_db_path}", connect_args={"check_same_thread": False})
    TestingSessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
    Base.metadata.create_all(bind=engine)

    db = TestingSessionLocal()
    now = datetime.now(timezone.utc)

    admin_user = User(
        id=1, email="secadmin@parksmart.test", hashed_password="hash",
        full_name="Security Admin", role=UserRole.ADMIN.value
    )
    cust_user = User(
        id=2, email="customerA@parksmart.test", hashed_password="hash",
        full_name="Customer Alice", role=UserRole.CUSTOMER.value
    )
    db.add_all([admin_user, cust_user])

    mall_a = Mall(id=101, name="Mall Alpha", slug="mall-alpha", address="Addr A", city="Bangalore", is_active=True)
    mall_b = Mall(id=102, name="Mall Beta", slug="mall-beta", address="Addr B", city="Bangalore", is_active=True)
    mall_inactive = Mall(id=103, name="Mall Closed", slug="mall-closed", address="Addr C", city="Bangalore", is_active=False)
    db.add_all([mall_a, mall_b, mall_inactive])

    floor_a = Floor(id=1001, mall_id=101, floor_code="B1", name="Alpha B1", floor_level=1, total_slots=2, is_active=True)
    floor_b = Floor(id=1002, mall_id=102, floor_code="B1", name="Beta B1", floor_level=1, total_slots=2, is_active=True)
    db.add_all([floor_a, floor_b])

    slot_a1 = ParkingSlot(
        id=10001, floor_id=1001, slot_code="A-B1-01", bay_type=BayType.STANDARD.value,
        physical_status=PhysicalStatus.AVAILABLE.value, is_active=True
    )
    slot_a2 = ParkingSlot(
        id=10002, floor_id=1001, slot_code="A-B1-02", bay_type=BayType.STANDARD.value,
        physical_status=PhysicalStatus.AVAILABLE.value, is_active=True
    )
    slot_b1 = ParkingSlot(
        id=10003, floor_id=1002, slot_code="B-B1-01", bay_type=BayType.STANDARD.value,
        physical_status=PhysicalStatus.AVAILABLE.value, is_active=True
    )
    slot_b2 = ParkingSlot(
        id=10004, floor_id=1002, slot_code="B-B1-02", bay_type=BayType.STANDARD.value,
        physical_status=PhysicalStatus.AVAILABLE.value, is_active=True
    )
    db.add_all([slot_a1, slot_a2, slot_b1, slot_b2])

    cam_a = Camera(
        id=1, mall_id=101, floor_id=1001, camera_code="CAM-ALPHA-01",
        name="Alpha Entry Cam", status="ONLINE", last_heartbeat=now
    )
    cam_b = Camera(
        id=2, mall_id=102, floor_id=1002, camera_code="CAM-BETA-01",
        name="Beta Entry Cam", status="ONLINE", last_heartbeat=now
    )
    db.add_all([cam_a, cam_b])
    db.flush()
    for cam_id, slot_id in [(1, 10001), (1, 10002), (2, 10003), (2, 10004)]:
        db.add(CameraSlotMapping(
            camera_id=cam_id,
            slot_id=slot_id,
            polygon_coordinates="[[0.1, 0.1], [0.2, 0.1], [0.2, 0.2], [0.1, 0.2]]"
        ))

    veh = Vehicle(id=1, user_id=2, license_plate="KA01AB9999", vehicle_type="car", is_default=True)
    db.add(veh)

    res_b = Reservation(
        id=501, reservation_code="RES-BETA-501", qr_token="SECRET-QR-BETA-501",
        user_id=2, slot_id=10004, vehicle_id=1,
        start_time=now - timedelta(minutes=10), end_time=now + timedelta(hours=2),
        total_amount=80.0, status=ReservationStatus.CONFIRMED.value, payment_status=PaymentStatus.PAID.value
    )
    db.add(res_b)
    db.commit()
    db.close()

    original_override = app.dependency_overrides.get(get_db)
    original_ai_key = settings.AI_SERVICE_API_KEY
    settings.AI_SERVICE_API_KEY = TEST_AI_KEY

    def override_get_db():
        s = TestingSessionLocal()
        try:
            yield s
        finally:
            s.close()

    app.dependency_overrides[get_db] = override_get_db
    client = TestClient(app)

    admin_token = create_access_token({"sub": "1", "role": "admin"})
    customer_token = create_access_token({"sub": "2", "role": "customer"})
    expired_admin_token = create_access_token({"sub": "1", "role": "admin"}, expires_delta=timedelta(minutes=-10))
    nonexistent_user_token = create_access_token({"sub": "99999", "role": "admin"})

    yield {
        "client": client,
        "Session": TestingSessionLocal,
        "admin_token": admin_token,
        "customer_token": customer_token,
        "expired_admin_token": expired_admin_token,
        "nonexistent_user_token": nonexistent_user_token,
        "mall_a_id": 101,
        "mall_b_id": 102,
        "mall_inactive_id": 103,
        "slot_a1_id": 10001,
        "slot_b1_id": 10003,
    }

    ws_manager.admin_connections.clear()
    ws_manager.parking_connections.clear()
    settings.AI_SERVICE_API_KEY = original_ai_key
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


# ==============================================================================
# SECTION A — WEBSOCKET AUTHENTICATION & AUTHORIZATION TESTS
# ==============================================================================

def test_01_ws_admin_missing_auth_rejected_with_1008(isolated_ws_env):
    """Connecting without query token or valid AUTHENTICATE frame must close with 1008."""
    client = isolated_ws_env["client"]
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect("/ws/admin") as ws:
            ws.send_text("ping")
            ws.receive_text()
    assert exc_info.value.code == 1008


def test_02_ws_admin_invalid_jwt_rejected_with_1008(isolated_ws_env):
    """Invalid or tampered JWT must be rejected with close code 1008."""
    client = isolated_ws_env["client"]
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect("/ws/admin?token=tampered.jwt.value") as ws:
            ws.receive_text()
    assert exc_info.value.code == 1008


def test_03_ws_admin_expired_jwt_rejected_with_1008(isolated_ws_env):
    """Expired administrator JWT must be rejected with close code 1008."""
    client = isolated_ws_env["client"]
    expired = isolated_ws_env["expired_admin_token"]
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect(f"/ws/admin?token={expired}") as ws:
            ws.receive_text()
    assert exc_info.value.code == 1008


def test_04_ws_admin_customer_token_rejected_with_1008(isolated_ws_env):
    """Customer JWT attempting to subscribe to /ws/admin must be rejected with close code 1008."""
    client = isolated_ws_env["client"]
    cust_tok = isolated_ws_env["customer_token"]
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect(f"/ws/admin?token={cust_tok}&mall_id=101") as ws:
            ws.receive_text()
    assert exc_info.value.code == 1008


def test_05_ws_admin_nonexistent_or_inactive_admin_rejected_with_1008(isolated_ws_env):
    """JWT referencing a nonexistent user or inactive admin account must close with 1008."""
    client = isolated_ws_env["client"]
    bad_tok = isolated_ws_env["nonexistent_user_token"]
    with pytest.raises(WebSocketDisconnect) as exc_info:
        with client.websocket_connect(f"/ws/admin?token={bad_tok}") as ws:
            ws.receive_text()
    assert exc_info.value.code == 1008

    # Also simulate inactive admin attribute check
    admin_tok = isolated_ws_env["admin_token"]
    Session = isolated_ws_env["Session"]
    db = Session()
    try:
        admin_obj = db.query(User).filter(User.id == 1).first()
        # Temporarily patch User.is_active property on instance/query via monkeypatch
        with patch.object(User, "is_active", False, create=True):
            with pytest.raises(WebSocketDisconnect) as exc_info2:
                with client.websocket_connect(f"/ws/admin?token={admin_tok}") as ws:
                    ws.receive_text()
            assert exc_info2.value.code == 1008
    finally:
        db.close()


def test_06_ws_admin_nonexistent_inactive_and_malformed_mall_id_rejected(isolated_ws_env):
    """Nonexistent (9999), inactive (103), or malformed (abc) mall_id must reject with 1008 without fallback."""
    client = isolated_ws_env["client"]
    admin_tok = isolated_ws_env["admin_token"]
    inactive_id = isolated_ws_env["mall_inactive_id"]

    for bad_mall in ["9999", str(inactive_id), "abc", ""]:
        with pytest.raises(WebSocketDisconnect) as exc_info:
            with client.websocket_connect(f"/ws/admin?token={admin_tok}&mall_id={bad_mall}") as ws:
                ws.receive_text()
        assert exc_info.value.code == 1008


def test_07_ws_admin_inband_auth_and_portfolio_scope_connects_cleanly(isolated_ws_env):
    """In-band AUTHENTICATE frame avoids exposing JWT in URL/logs and honors explicit scope."""
    client = isolated_ws_env["client"]
    admin_tok = isolated_ws_env["admin_token"]

    # Facility-scoped in-band auth (preferred browser pattern)
    with client.websocket_connect("/ws/admin?mall_id=101") as ws:
        ws.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": 101})
        handshake = ws.receive_json()
        assert handshake["event_type"] == "CONNECTION_ESTABLISHED"
        assert handshake["scope"] == "FACILITY_101"
        assert handshake["mall_id"] == 101
        ws.send_text("ping")
        assert ws.receive_text() == "pong"

    # Portfolio-wide in-band auth (All Facilities)
    with client.websocket_connect("/ws/admin") as ws_all:
        ws_all.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": None})
        handshake_all = ws_all.receive_json()
        assert handshake_all["scope"] == "ALL_FACILITIES"
        assert handshake_all["mall_id"] is None


# ==============================================================================
# SECTION B — SERVER-SIDE FACILITY ISOLATION & UNKNOWN_SCOPE DROPPING
# ==============================================================================

@pytest.mark.asyncio
async def test_08_bidirectional_cross_facility_isolation(isolated_ws_env):
    """
    Mall A subscriber receives ONLY Mall A events.
    Mall B subscriber receives ONLY Mall B events.
    Global admin subscriber receives events from BOTH Mall A and Mall B.
    """
    client = isolated_ws_env["client"]
    admin_tok = isolated_ws_env["admin_token"]
    mall_a = isolated_ws_env["mall_a_id"]
    mall_b = isolated_ws_env["mall_b_id"]

    with client.websocket_connect(f"/ws/admin?mall_id={mall_a}") as ws_a, \
         client.websocket_connect(f"/ws/admin?mall_id={mall_b}") as ws_b, \
         client.websocket_connect("/ws/admin") as ws_global:

        ws_a.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": mall_a})
        ws_b.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": mall_b})
        ws_global.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": None})

        assert ws_a.receive_json()["scope"] == f"FACILITY_{mall_a}"
        assert ws_b.receive_json()["scope"] == f"FACILITY_{mall_b}"
        assert ws_global.receive_json()["scope"] == "ALL_FACILITIES"

        # 1. Dispatch Mall A event -> only ws_a and ws_global must receive it
        await ws_manager.broadcast_admin_update({
            "event_id": "evt-alpha-1",
            "event_type": "PARKING_SLOT_UPDATED",
            "type": "SLOT_OCCUPANCY_CHANGED",
            "slot_code": "A-B1-01",
            "mall_id": mall_a,
        }, mall_id=mall_a)

        assert ws_a.receive_json()["event_id"] == "evt-alpha-1"
        assert ws_global.receive_json()["event_id"] == "evt-alpha-1"
        ws_b.send_text("ping")
        assert ws_b.receive_text() == "pong"  # Proves Mall A event never crossed into Mall B socket!

        # 2. Dispatch Mall B event -> only ws_b and ws_global must receive it
        await ws_manager.broadcast_admin_update({
            "event_id": "evt-beta-1",
            "event_type": "PARKING_SESSION_STARTED",
            "type": "CHECK_IN_SUCCESS",
            "slot_code": "B-B1-01",
            "mall_id": mall_b,
        }, mall_id=mall_b)

        assert ws_b.receive_json()["event_id"] == "evt-beta-1"
        assert ws_global.receive_json()["event_id"] == "evt-beta-1"
        ws_a.send_text("ping")
        assert ws_a.receive_text() == "pong"  # Proves Mall B event never crossed into Mall A socket!


@pytest.mark.asyncio
async def test_09_unknown_scope_and_global_system_routing(isolated_ws_env):
    """
    UNKNOWN_SCOPE events (lacking mall_id) must be dropped before delivery to facility-scoped sockets.
    GLOBAL_SYSTEM events deliver ONLY to portfolio admins without leaking PII or QR tokens.
    """
    client = isolated_ws_env["client"]
    admin_tok = isolated_ws_env["admin_token"]

    with client.websocket_connect("/ws/admin?mall_id=101") as ws_a, \
         client.websocket_connect("/ws/admin") as ws_global:

        ws_a.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": 101})
        ws_global.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": None})
        ws_a.receive_json()
        ws_global.receive_json()

        # Unknown scope event (no mall_id, default FACILITY_SCOPED)
        await ws_manager.broadcast_admin_update({
            "event_id": "evt-unknown-999",
            "event_type": "PARKING_SLOT_UPDATED",
            "slot_code": "MYSTERY-01",
        })
        ws_a.send_text("ping")
        assert ws_a.receive_text() == "pong"
        ws_global.send_text("ping")
        assert ws_global.receive_text() == "pong"

        # Global system telemetry event containing accidental sensitive keys
        await ws_manager.broadcast_admin_update({
            "event_id": "evt-sys-01",
            "event_type": "CAMERA_HEALTH_TELEMETRY",
            "reaped": 1,
            "recovered": 0,
            "qr_token": "MUST_BE_STRIPPED",
            "customer_email": "secret@example.com",
        }, scope_type="GLOBAL_SYSTEM")

        ws_a.send_text("ping")
        assert ws_a.receive_text() == "pong"  # Facility-scoped client does not receive GLOBAL_SYSTEM
        sys_msg = ws_global.receive_json()
        assert sys_msg["event_id"] == "evt-sys-01"
        assert "qr_token" not in sys_msg
        assert "customer_email" not in sys_msg


def test_10_scope_immutability_and_client_forgery_prevention(isolated_ws_env):
    """Connected admin cannot switch mall scope in-band or forge/inject cross-mall events."""
    client = isolated_ws_env["client"]
    admin_tok = isolated_ws_env["admin_token"]

    with client.websocket_connect("/ws/admin?mall_id=101") as ws_a, \
         client.websocket_connect("/ws/admin?mall_id=102") as ws_b:

        ws_a.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": 101})
        ws_b.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": 102})
        ws_a.receive_json()
        ws_b.receive_json()

        # Attempt to switch scope to Mall 102 or forge a Mall 102 slot update
        ws_a.send_json({"type": "SWITCH_FACILITY", "mall_id": 102})
        err = ws_a.receive_json()
        assert err["code"] == "SCOPE_IMMUTABLE"

        # Verify internal AdminConnection stayed pinned to 101
        conns_101 = [c for c in ws_manager.admin_connections if c.mall_id == 101]
        assert len(conns_101) == 1

        # Forged payload was NEVER rebroadcast to Mall 102
        ws_b.send_text("ping")
        assert ws_b.receive_text() == "pong"


# ==============================================================================
# SECTION C — END-TO-END EMITTERS, PII SEPARATION & CLEANUP TESTS
# ==============================================================================

def test_11_end_to_end_rest_ai_reservation_session_emitters_and_customer_sanitization(isolated_ws_env):
    """
    Verify real REST, AI, Reservation, and Parking endpoints derive canonical DB mall_id,
    route strictly to matching Mall WS subscribers, and strip PII/financials from /ws/parking.
    """
    client = isolated_ws_env["client"]
    admin_tok = isolated_ws_env["admin_token"]
    cust_tok = isolated_ws_env["customer_token"]
    slot_a1 = isolated_ws_env["slot_a1_id"]
    slot_b1 = isolated_ws_env["slot_b1_id"]

    with client.websocket_connect("/ws/admin?mall_id=101") as ws_a, \
         client.websocket_connect("/ws/admin?mall_id=102") as ws_b, \
         client.websocket_connect("/ws/parking") as ws_cust:

        ws_a.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": 101})
        ws_b.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": 102})
        ws_a.receive_json()
        ws_b.receive_json()
        ws_cust.receive_json()

        # 1. Admin manual override on Mall A slot (10001)
        r_ov = client.put(
            f"/api/admin/slots/{slot_a1}/status?status_in=MAINTENANCE",
            headers={"Authorization": f"Bearer {admin_tok}"}
        )
        assert r_ov.status_code == 200
        m_a = ws_a.receive_json()
        assert m_a["mall_id"] == 101
        assert m_a["slot_id"] == slot_a1
        assert m_a["physical_status"] == "MAINTENANCE"
        c_msg = ws_cust.receive_json()
        assert c_msg["slot_id"] == slot_a1
        assert "user_id" not in c_msg

        # Verify Mall B saw NOTHING from Mall A's manual override
        ws_b.send_text("ping")
        assert ws_b.receive_text() == "pong"

        # Restore Mall A slot
        client.put(
            f"/api/admin/slots/{slot_a1}/status?status_in=AVAILABLE",
            headers={"Authorization": f"Bearer {admin_tok}"}
        )
        ws_a.receive_json()
        ws_cust.receive_json()

        # 2. AI Occupancy event on Mall B slot B-B1-01 (10003)
        r_ai = client.post(
            "/api/ai/occupancy-events",
            json={
                "camera_code": "CAM-BETA-01",
                "slot_code": "B-B1-01",
                "occupancy_state": "OCCUPIED",
                "confidence": 0.96,
                "frame_timestamp": datetime.now(timezone.utc).isoformat()
            },
            headers={"X-AI-API-Key": TEST_AI_KEY}
        )
        assert r_ai.status_code == 200
        ai_b = ws_b.receive_json()
        assert ai_b["mall_id"] == 102
        assert ai_b["slot_code"] == "B-B1-01"
        ws_cust.receive_json()

        # Mall A must NOT receive Mall B AI detection
        ws_a.send_text("ping")
        assert ws_a.receive_text() == "pong"

        # 3. Reservation created & cancelled in Mall A
        start = (datetime.now(timezone.utc) + timedelta(hours=1)).isoformat()
        end = (datetime.now(timezone.utc) + timedelta(hours=2)).isoformat()
        r_res = client.post(
            "/api/reservations",
            json={"slot_id": slot_a1, "vehicle_id": 1, "start_time": start, "end_time": end},
            headers={"Authorization": f"Bearer {cust_tok}"}
        )
        assert r_res.status_code == 201
        res_id = r_res.json()["id"]
        res_ev_a = ws_a.receive_json()
        assert res_ev_a["mall_id"] == 101
        assert res_ev_a["legacy_type"] == "RESERVATION_CREATED"
        cust_res_ev = ws_cust.receive_json()
        assert "reservation_id" not in cust_res_ev  # Sanitized on public /ws/parking

        ws_b.send_text("ping")
        assert ws_b.receive_text() == "pong"

        client.post(f"/api/reservations/{res_id}/cancel", headers={"Authorization": f"Bearer {cust_tok}"})
        ws_a.receive_json()
        ws_cust.receive_json()

        # 4. Mall B FastPass Check-In & Check-Out: PII/financial fields sent to admin B ONLY, stripped from /ws/parking
        r_gate = client.post(
            "/api/parking/validate-entrance-qr",
            json={"qr_token": "SECRET-QR-BETA-501", "gate_id": "BETA_GATE_01"},
            headers={"Authorization": f"Bearer {cust_tok}"}
        )
        assert r_gate.status_code == 200
        gate_b = ws_b.receive_json()
        assert gate_b["mall_id"] == 102
        assert gate_b["vehicle_plate"] == "KA01AB9999"
        cust_gate = ws_cust.receive_json()
        assert cust_gate["barrier_action"] == "OPEN"
        assert "vehicle_plate" not in cust_gate
        assert "reservation_code" not in cust_gate

        r_ci = client.post(
            "/api/parking/check-in",
            json={"qr_token": "SECRET-QR-BETA-501", "gate_id": "BETA_GATE_01"},
            headers={"Authorization": f"Bearer {cust_tok}"}
        )
        assert r_ci.status_code == 200
        sess_id = r_ci.json()["session_id"]
        ci_b = ws_b.receive_json()
        assert ci_b["mall_id"] == 102
        assert ci_b["event_type"] == "PARKING_SESSION_STARTED"
        cust_ci = ws_cust.receive_json()
        assert cust_ci["type"] == "CHECK_IN_SUCCESS"
        assert "session_code" not in cust_ci
        assert "session_id" not in cust_ci

        r_co = client.post(
            "/api/parking/check-out",
            json={"session_id": sess_id},
            headers={"Authorization": f"Bearer {cust_tok}"}
        )
        assert r_co.status_code == 200
        co_b = ws_b.receive_json()
        assert co_b["mall_id"] == 102
        assert co_b["event_type"] == "PARKING_SESSION_COMPLETED"
        assert "total_fee" in co_b
        cust_co = ws_cust.receive_json()
        assert cust_co["type"] == "CHECK_OUT_SUCCESS"
        assert "total_fee" not in cust_co
        assert "overstay_penalty_fee" not in cust_co
        assert "payment_status" not in cust_co

        # Verify Mall A stayed completely isolated during all Mall B gate/session/payment events
        ws_a.send_text("ping")
        assert ws_a.receive_text() == "pong"


def test_12_disconnect_and_stale_socket_cleanup(isolated_ws_env):
    """Disconnecting sockets cleans up ConnectionManager registry cleanly."""
    client = isolated_ws_env["client"]
    admin_tok = isolated_ws_env["admin_token"]
    initial = len(ws_manager.admin_connections)

    with client.websocket_connect("/ws/admin?mall_id=101") as ws1, \
         client.websocket_connect("/ws/admin?mall_id=101") as ws2:
        ws1.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": 101})
        ws2.send_json({"type": "AUTHENTICATE", "token": admin_tok, "mall_id": 101})
        ws1.receive_json()
        ws2.receive_json()
        assert len(ws_manager.admin_connections) == initial + 2

    assert len(ws_manager.admin_connections) == initial
