import os
import pytest
from datetime import datetime, timezone, timedelta
from decimal import Decimal
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, event
from sqlalchemy.orm import Session, sessionmaker

import backend.app.database.session as db_session_module
import backend.app.services.scheduler_service as scheduler_service_module
from backend.app.database.session import get_db
from backend.app.main import app
from backend.app.models.entities import (
    User, UserRole, Mall, Floor, ParkingSlot, Camera, CameraSlotMapping,
    Reservation, ParkingSession, Payment, PhysicalStatus, ReservationStatus, SessionStatus,
    AuditLog, Notification
)
from backend.app.services.scheduler_service import reap_camera_heartbeats, monitor_active_overstays, scheduler_state
from backend.tests.conftest import (
    ORIGINAL_DB_PATH,
    capture_db_integrity_snapshot,
    clone_sqlite_readonly,
    verify_db_integrity_unchanged,
)

client = None


class TestPhase3AdminPlatform:
    """Comprehensive test suite for Phase 3 Admin Facility Management Platform."""

    @pytest.fixture(scope="class", autouse=True)
    @classmethod
    def isolated_admin_db(cls, tmp_path_factory):
        global client
        before_snapshot = capture_db_integrity_snapshot(ORIGINAL_DB_PATH)
        isolated_db_path = str(tmp_path_factory.mktemp("phase3_admin") / "test_phase3_admin.db")
        clone_sqlite_readonly(ORIGINAL_DB_PATH, isolated_db_path)

        test_engine = create_engine(
            f"sqlite:///{isolated_db_path}",
            connect_args={"check_same_thread": False},
        )

        @event.listens_for(test_engine, "connect")
        def _configure_sqlite(dbapi_connection, connection_record):
            cursor = dbapi_connection.cursor()
            cursor.execute("PRAGMA busy_timeout=10000")
            cursor.execute("PRAGMA foreign_keys=ON")
            cursor.close()

        IsolatedSessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=test_engine)

        def override_get_db():
            db = IsolatedSessionLocal()
            try:
                yield db
            finally:
                db.close()

        original_override = app.dependency_overrides.get(get_db)
        orig_session_local = db_session_module.SessionLocal
        orig_engine = db_session_module.engine
        orig_scheduler_session_local = scheduler_service_module.SessionLocal

        app.dependency_overrides[get_db] = override_get_db
        db_session_module.SessionLocal = IsolatedSessionLocal
        db_session_module.engine = test_engine
        scheduler_service_module.SessionLocal = IsolatedSessionLocal

        client = TestClient(app)
        try:
            yield IsolatedSessionLocal, isolated_db_path
        finally:
            client = None
            db_session_module.SessionLocal = orig_session_local
            db_session_module.engine = orig_engine
            scheduler_service_module.SessionLocal = orig_scheduler_session_local
            if original_override is not None:
                app.dependency_overrides[get_db] = original_override
            else:
                app.dependency_overrides.pop(get_db, None)
            test_engine.dispose()
            verify_db_integrity_unchanged(before_snapshot, ORIGINAL_DB_PATH)

    @pytest.fixture(autouse=True)
    def setup_data(self, isolated_admin_db):
        IsolatedSessionLocal, isolated_db_path = isolated_admin_db
        self.isolated_db_path = isolated_db_path
        self.db: Session = IsolatedSessionLocal()

        # Login admin to obtain JWT
        res = client.post("/api/auth/login", json={"email": "admin@parksmart.com", "password": "admin123"})
        assert res.status_code == 200, f"Admin login failed: {res.text}"
        self.admin_token = res.json()["access_token"]
        self.admin_headers = {"Authorization": f"Bearer {self.admin_token}"}

        # Login customer to obtain customer JWT
        res_cust = client.post("/api/auth/login", json={"email": "demo@parksmart.com", "password": "password123"})
        assert res_cust.status_code == 200, f"Customer login failed: {res_cust.text}"
        self.customer_token = res_cust.json()["access_token"]
        self.customer_headers = {"Authorization": f"Bearer {self.customer_token}"}

        yield

        self.db.close()

    def test_01_dashboard_stats_global_and_scoped(self):
        # Global request
        res = client.get("/api/admin/dashboard", headers=self.admin_headers)
        assert res.status_code == 200
        data = res.json()
        assert "total_capacity" in data
        assert "occupancy_rate_percentage" in data
        assert "online_cameras" in data
        assert "offline_cameras" in data
        assert "verified_collected_revenue" in data
        assert "pending_penalty_revenue" in data

        # Scoped to Mall 1
        res_m1 = client.get("/api/admin/dashboard?mall_id=1", headers=self.admin_headers)
        assert res_m1.status_code == 200
        d1 = res_m1.json()
        assert d1["selected_mall_id"] == 1
        assert d1["total_capacity"] > 0

    def test_02_admin_malls_comparison_metrics(self):
        res = client.get("/api/admin/malls", headers=self.admin_headers)
        assert res.status_code == 200
        malls = res.json()
        assert isinstance(malls, list)
        assert len(malls) >= 1
        m1 = malls[0]
        assert "total_capacity" in m1
        assert "utilization_percentage" in m1
        assert "online_cameras" in m1
        assert "status" in m1

    def test_03_admin_floors_and_slots(self):
        res_fl = client.get("/api/admin/floors?mall_id=1", headers=self.admin_headers)
        assert res_fl.status_code == 200
        floors = res_fl.json()
        assert len(floors) >= 1

        fl_id = floors[0]["id"]
        res_sl = client.get(f"/api/admin/slots?floor_id={fl_id}", headers=self.admin_headers)
        assert res_sl.status_code == 200
        slots = res_sl.json()
        assert len(slots) >= 1
        s0 = slots[0]
        assert "slot_code" in s0
        assert "physical_status" in s0
        assert "x_pos" in s0
        assert "camera_status" in s0

    def test_04_admin_cameras_inventory_and_detection_mode(self):
        res = client.get("/api/admin/cameras", headers=self.admin_headers)
        assert res.status_code == 200
        cams = res.json()
        assert isinstance(cams, list)
        assert len(cams) >= 1
        c0 = cams[0]
        assert c0["detection_mode"] == "OPENCV_FALLBACK"
        assert "heartbeat_age_seconds" in c0
        assert "mappings" in c0

    def test_05_camera_heartbeat_reaper_timeout_and_unknown_safety(self):
        import uuid
        assert os.path.abspath(str(self.db.get_bind().url.database)) == os.path.abspath(self.isolated_db_path)
        assert os.path.abspath(self.isolated_db_path) != os.path.abspath(ORIGINAL_DB_PATH)

        now = datetime.now(timezone.utc)
        test_code = f"CAM-TEST-STALE-{uuid.uuid4().hex[:6]}"
        # Create a test camera with stale heartbeat in isolated test DB only
        stale_cam = Camera(
            mall_id=1,
            floor_id=1,
            camera_code=test_code,
            name="Test Stale Camera",
            status="ONLINE",
            last_heartbeat=now - timedelta(seconds=120)  # >60s old
        )
        self.db.add(stale_cam)
        self.db.commit()

        # Execute reaper explicitly with isolated DB session
        reaper_res = reap_camera_heartbeats(self.db)
        assert test_code in reaper_res["reaped"]

        # Verify camera is now OFFLINE and audit/notification written in isolated DB
        self.db.refresh(stale_cam)
        assert stale_cam.status == "OFFLINE"
        audit = (
            self.db.query(AuditLog)
            .filter(AuditLog.action == "CAMERA_HEARTBEAT_TIMEOUT", AuditLog.entity_id == test_code)
            .first()
        )
        assert audit is not None
        notif = (
            self.db.query(Notification)
            .filter(Notification.title == "Camera Offline Warning", Notification.message.contains(test_code))
            .first()
        )
        assert notif is not None

        # Restore baseline fixtures CAM-B1-01 and CAM-B1-02 to ONLINE for subsequent tests
        for code in ["CAM-B1-01", "CAM-B1-02"]:
            c = self.db.query(Camera).filter(Camera.camera_code == code).first()
            if c:
                c.status = "ONLINE"
                c.last_heartbeat = now
        self.db.commit()

    def test_06_admin_sessions_with_overstay_breakdown(self):
        res = client.get("/api/admin/sessions", headers=self.admin_headers)
        assert res.status_code == 200
        sessions = res.json()
        assert isinstance(sessions, list)
        if sessions:
            s0 = sessions[0]
            assert "session_code" in s0
            assert "is_overstay" in s0
            assert "overstay_penalty_fee" in s0

    def test_07_financials_separation_collected_vs_pending(self):
        res = client.get("/api/admin/financials", headers=self.admin_headers)
        assert res.status_code == 200
        fin = res.json()
        assert "verified_collected_revenue" in fin
        assert "prepaid_reservation_revenue" in fin
        assert "outstanding_penalties" in fin
        assert "gateway_status" in fin
        assert fin["gateway_status"] == "PAUSED (ENABLE_RAZORPAY=false)"
        assert "ledger_items" in fin

    def test_08_admin_alerts_and_acknowledgement(self):
        res = client.get("/api/admin/alerts", headers=self.admin_headers)
        assert res.status_code == 200
        alerts = res.json()
        assert isinstance(alerts, list)

        # Test acknowledge endpoint
        ack_res = client.post("/api/admin/alerts/notif-1/acknowledge", headers=self.admin_headers)
        assert ack_res.status_code == 200
        assert ack_res.json()["status"] == "acknowledged"

    def test_09_admin_gates_operations(self):
        res = client.get("/api/admin/gates", headers=self.admin_headers)
        assert res.status_code == 200
        gates = res.json()
        assert gates["gate_id"] == "MAIN_GATE_01"
        assert "disclaimer" in gates
        assert "SOFTWARE SIMULATION ONLY" in gates["disclaimer"]
        assert "recent_attempts" in gates

    def test_10_system_health_diagnostic_endpoint(self):
        res = client.get("/api/admin/system-health", headers=self.admin_headers)
        assert res.status_code == 200
        health = res.json()
        assert "overall_status" in health
        assert "subsystems" in health
        subs = health["subsystems"]
        assert subs["sqlite_database"]["alembic_head"] == "b74c19e83f21"
        assert subs["ai_camera_service"]["detection_mode"] == "OPENCV_FALLBACK"
        assert "camera_heartbeat_reaper" in subs

    def test_11_rbac_customer_rejected_from_all_admin_endpoints(self):
        endpoints = [
            "/api/admin/dashboard",
            "/api/admin/analytics",
            "/api/admin/malls",
            "/api/admin/sessions",
            "/api/admin/cameras",
            "/api/admin/financials",
            "/api/admin/alerts",
            "/api/admin/gates",
            "/api/admin/system-health"
        ]
        for ep in endpoints:
            res = client.get(ep, headers=self.customer_headers)
            assert res.status_code == 403, f"Expected 403 for customer on {ep}, got {res.status_code}"
            assert "Administrative privileges required" in res.json().get("detail", "")

    def test_12_protected_fixtures_strictly_preserved(self):
        # Verify Session #20 and Reservation #27 untouched
        res27 = self.db.query(Reservation).filter(Reservation.id == 27).first()
        assert res27 is not None
        assert res27.status == "CHECKED_IN"
        assert res27.qr_token == "PKSM-RES-E4ED6E67-86d242eefe1f6e63"

        sess20 = self.db.query(ParkingSession).filter(ParkingSession.id == 20).first()
        assert sess20 is not None
        assert sess20.status == "ACTIVE"
        assert sess20.payment_status == "PENDING"

    def test_13_original_db_isolation_and_integrity_guard(self, tmp_path):
        import sqlite3
        with db_session_module.SessionLocal() as direct_sess:
            assert os.path.abspath(str(direct_sess.get_bind().url.database)) != os.path.abspath(ORIGINAL_DB_PATH)
        with scheduler_service_module.SessionLocal() as sched_sess:
            assert os.path.abspath(str(sched_sess.get_bind().url.database)) != os.path.abspath(ORIGINAL_DB_PATH)

        dummy_db = str(tmp_path / "dummy_guard.db")
        conn = sqlite3.connect(dummy_db)
        conn.execute("CREATE TABLE t (x INT)")
        conn.commit()
        conn.close()

        snap = capture_db_integrity_snapshot(dummy_db)
        verify_db_integrity_unchanged(snap, dummy_db)

        conn = sqlite3.connect(dummy_db)
        conn.execute("INSERT INTO t VALUES (1)")
        conn.commit()
        conn.close()

        with pytest.raises(AssertionError, match="was modified during test execution"):
            verify_db_integrity_unchanged(snap, dummy_db)
