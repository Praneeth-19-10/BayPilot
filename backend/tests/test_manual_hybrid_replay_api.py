"""
Backend integration tests for:
1. Manual Tracks CRUD & authorization (/manual-tracks)
2. MANUAL & HYBRID Occupancy Replay API execution & timeline seeking
3. Admin SLOT_STATUS_OVERRIDE audit logging (?action=SLOT_STATUS_OVERRIDE)
4. Phase 6 New Map -> Draft -> Approve -> Publish -> Customer Floor Polygons & Bookability Enforcement
   (blocking UNKNOWN, OCCUPIED, MAINTENANCE, and concurrent double-booking with 409 Conflict).
"""
from __future__ import annotations

from datetime import datetime, timedelta, timezone
import os
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, event
from sqlalchemy.orm import sessionmaker

import backend.app.database.session as db_session_module
import backend.app.services.scheduler_service as scheduler_service_module
from backend.app.core.security import get_password_hash
from backend.app.database.session import get_db
from backend.app.main import app
from backend.app.models.entities import Floor, Mall, ParkingSlot, User, UserRole
from backend.app.services.occupancy_replay_service import (
    OccupancyReplayService,
    get_occupancy_replay_service,
)
from backend.app.services.space_discovery_service import (
    SpaceDiscoveryService,
    get_space_discovery_service,
)
from backend.tests.conftest import (
    ORIGINAL_DB_PATH,
    capture_db_integrity_snapshot,
    clone_sqlite_readonly,
    verify_db_integrity_unchanged,
)

GEMINI_VIDEO_PATH = os.path.abspath(
    os.path.join(
        os.path.dirname(__file__),
        "..",
        "..",
        "ai",
        "evaluation",
        "footage",
        "gemini_car_entry_parking.mp4",
    )
)


class TestManualHybridReplayAndCustomerPublish:
    @pytest.fixture(scope="class")
    @classmethod
    def isolated_env(cls, tmp_path_factory):
        before_db = capture_db_integrity_snapshot(ORIGINAL_DB_PATH)
        tmp_root = tmp_path_factory.mktemp("manual_hybrid_suite")
        isolated_db_path = str(tmp_root / "isolated_mh.db")
        clone_sqlite_readonly(ORIGINAL_DB_PATH, isolated_db_path)

        test_engine = create_engine(
            f"sqlite:///{isolated_db_path}",
            connect_args={"check_same_thread": False},
        )

        @event.listens_for(test_engine, "connect")
        def _configure_sqlite(dbapi_connection, _):
            cursor = dbapi_connection.cursor()
            cursor.execute("PRAGMA busy_timeout=10000")
            cursor.execute("PRAGMA foreign_keys=ON")
            cursor.close()

        IsolatedSession = sessionmaker(autocommit=False, autoflush=False, bind=test_engine)

        with IsolatedSession() as seed_db:
            cust2 = seed_db.query(User).filter(User.email == "cust2_mh_test@parksmart.com").first()
            if not cust2:
                seed_db.add(
                    User(
                        email="cust2_mh_test@parksmart.com",
                        hashed_password=get_password_hash("cust2pass123"),
                        full_name="Second Customer",
                        role=UserRole.CUSTOMER.value,
                    )
                )
            mall = seed_db.query(Mall).filter(Mall.is_active == True).first()
            # Provision a clean empty floor dedicated to New Map publishing test
            test_floor = Floor(
                mall_id=mall.id,
                floor_level=99,
                floor_code="NM1",
                name="New Map Integration Floor",
                total_slots=0,
                is_active=True,
            )
            seed_db.add(test_floor)
            seed_db.commit()
            seed_db.refresh(test_floor)
            mall_id = mall.id
            floor_id = test_floor.id

        def override_get_db():
            db = IsolatedSession()
            try:
                yield db
            finally:
                db.close()

        storage_dir = str(tmp_root / "storage")
        disc_svc = SpaceDiscoveryService(storage_dir=storage_dir, max_upload_mb=50, max_duration_seconds=120.0)
        replay_svc = OccupancyReplayService(storage_dir=storage_dir, max_concurrent_replays=1, max_queued_replays=4)

        orig_db = app.dependency_overrides.get(get_db)
        orig_disc = app.dependency_overrides.get(get_space_discovery_service)
        orig_repl = app.dependency_overrides.get(get_occupancy_replay_service)
        orig_sl = db_session_module.SessionLocal
        orig_eng = db_session_module.engine
        orig_sch = scheduler_service_module.SessionLocal

        app.dependency_overrides[get_db] = override_get_db
        app.dependency_overrides[get_space_discovery_service] = lambda: disc_svc
        app.dependency_overrides[get_occupancy_replay_service] = lambda: replay_svc
        db_session_module.SessionLocal = IsolatedSession
        db_session_module.engine = test_engine
        scheduler_service_module.SessionLocal = IsolatedSession

        client = TestClient(app)
        admin_hdr = {
            "Authorization": f"Bearer {client.post('/api/auth/login', json={'email': 'admin@parksmart.com', 'password': 'admin123'}).json()['access_token']}"
        }
        cust1_hdr = {
            "Authorization": f"Bearer {client.post('/api/auth/login', json={'email': 'demo@parksmart.com', 'password': 'password123'}).json()['access_token']}"
        }
        cust2_hdr = {
            "Authorization": f"Bearer {client.post('/api/auth/login', json={'email': 'cust2_mh_test@parksmart.com', 'password': 'cust2pass123'}).json()['access_token']}"
        }

        try:
            yield {
                "client": client,
                "replay_svc": replay_svc,
                "admin_hdr": admin_hdr,
                "cust1_hdr": cust1_hdr,
                "cust2_hdr": cust2_hdr,
                "mall_id": mall_id,
                "floor_id": floor_id,
                "IsolatedSession": IsolatedSession,
            }
        finally:
            replay_svc.shutdown(wait=True)
            app.dependency_overrides.clear()
            if orig_db is not None:
                app.dependency_overrides[get_db] = orig_db
            if orig_disc is not None:
                app.dependency_overrides[get_space_discovery_service] = orig_disc
            if orig_repl is not None:
                app.dependency_overrides[get_occupancy_replay_service] = orig_repl
            db_session_module.SessionLocal = orig_sl
            db_session_module.engine = orig_eng
            scheduler_service_module.SessionLocal = orig_sch
            test_engine.dispose()
            verify_db_integrity_unchanged(before_db, ORIGINAL_DB_PATH)

    def test_manual_tracks_crud_replay_modes_and_customer_publish_flow(self, isolated_env):
        client = isolated_env["client"]
        replay_svc = isolated_env["replay_svc"]
        admin_hdr = isolated_env["admin_hdr"]
        cust1_hdr = isolated_env["cust1_hdr"]
        cust2_hdr = isolated_env["cust2_hdr"]
        mall_id = isolated_env["mall_id"]
        floor_id = isolated_env["floor_id"]

        # 1. Upload Gemini video into New Map workflow & fork manual map
        with open(GEMINI_VIDEO_PATH, "rb") as fh:
            up = client.post(
                "/api/admin/space-discovery/upload",
                headers=admin_hdr,
                data={"mall_id": str(mall_id), "floor_id": str(floor_id), "workflow_type": "NEW_MAP"},
                files={"file": ("gemini_car_entry_parking.mp4", fh, "video/mp4")},
            )
        assert up.status_code == 201, up.text
        job_id = up.json()["job_id"]

        # 2. Save manual New Map draft with 3 distinct non-grid 4-corner bays
        poly_f12 = [[0.42, 0.25], [0.58, 0.25], [0.60, 0.44], [0.40, 0.44]]
        poly_f13 = [[0.62, 0.25], [0.78, 0.25], [0.80, 0.44], [0.60, 0.44]]
        poly_ev1 = [[0.14, 0.56], [0.30, 0.56], [0.32, 0.78], [0.12, 0.78]]
        draft_res = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/draft",
            headers=admin_hdr,
            json={
                "mall_id": mall_id,
                "floor_id": floor_id,
                "workflow_type": "NEW_MAP",
                "map_name": "Exhibition Lot NM1",
                "reference_timestamp_seconds": 3.0,
                "manual_bays": [
                    {"slot_code": "NM-01", "bay_type": "standard", "polygon_norm": poly_f12},
                    {"slot_code": "NM-02", "bay_type": "accessible", "polygon_norm": poly_f13},
                    {"slot_code": "NM-EV1", "bay_type": "ev", "polygon_norm": poly_ev1},
                ],
            },
        )
        assert draft_res.status_code == 200, draft_res.text
        nm01_space_id = next(
            b["draft_slot_id"] for b in draft_res.json()["approved_bays"] if b["slot_code"] == "NM-01"
        )

        # 3. Customer cannot access admin manual-tracks API (403)
        assert client.get(f"/api/admin/space-discovery/jobs/{job_id}/manual-tracks", headers=cust1_hdr).status_code == 403

        # 4. Create & upsert manual tracks with multiple keyframes + duplicate rejection
        t1_res = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/manual-tracks",
            headers=admin_hdr,
            json={
                "manual_track_id": "M-1",
                "vehicle_class": "car",
                "associated_space_id": "NM-01",
                "exit_timestamp_seconds": 7.0,
                "keyframes": [
                    {"timestamp_seconds": 1.0, "norm_box": [0.15, 0.55, 0.32, 0.80], "associated_space_id": None},
                    {"timestamp_seconds": 3.0, "norm_box": [0.42, 0.24, 0.58, 0.44], "associated_space_id": "NM-01"},
                ],
            },
        )
        assert t1_res.status_code == 200, t1_res.text
        assert t1_res.json()["count"] == 1

        # Reject duplicate IDs on PUT replace
        dup_put = client.put(
            f"/api/admin/space-discovery/jobs/{job_id}/manual-tracks",
            headers=admin_hdr,
            json={
                "manual_tracks": [
                    {"manual_track_id": "M-1", "vehicle_class": "car", "keyframes": [{"timestamp_seconds": 1.0, "norm_box": [0.1, 0.2, 0.3, 0.4]}]},
                    {"manual_track_id": "M-1", "vehicle_class": "truck", "keyframes": [{"timestamp_seconds": 2.0, "norm_box": [0.5, 0.2, 0.7, 0.4]}]},
                ]
            },
        )
        assert dup_put.status_code == 422

        # Add M-2 truck in NM-EV1 then delete it to verify edit & delete
        assert client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/manual-tracks",
            headers=admin_hdr,
            json={
                "manual_track_id": "M-2",
                "vehicle_class": "truck",
                "associated_space_id": "NM-EV1",
                "keyframes": [{"timestamp_seconds": 0.5, "norm_box": [0.14, 0.55, 0.30, 0.77]}],
            },
        ).status_code == 200
        del_res = client.delete(f"/api/admin/space-discovery/jobs/{job_id}/manual-tracks/M-2", headers=admin_hdr)
        assert del_res.status_code == 200
        assert del_res.json()["count"] == 1

        # 5. Execute MANUAL replay -> verify interpolated trajectory & NM-01 lifecycle
        man_run = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay",
            headers=admin_hdr,
            json={"tracking_mode": "MANUAL", "processing_fps": 2.0},
        )
        assert man_run.status_code == 202, man_run.text
        man_rid = man_run.json()["replay_id"]
        replay_svc.wait_for_replay(job_id, man_rid, timeout=30.0)

        snap_aisle = client.get(
            f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{man_rid}/snapshot?timestamp_seconds=2.0",
            headers=admin_hdr,
        ).json()
        assert snap_aisle["tracking_mode"] == "MANUAL"
        assert snap_aisle["states"][nm01_space_id]["occupancy_state"] == "AVAILABLE"
        assert len(snap_aisle["tracked_vehicles"]) == 1
        assert snap_aisle["tracked_vehicles"][0]["track_label"] == "M-1"
        assert snap_aisle["tracked_vehicles"][0]["is_manual"] is True

        snap_parked = client.get(
            f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{man_rid}/snapshot?timestamp_seconds=4.5",
            headers=admin_hdr,
        ).json()
        assert snap_parked["states"][nm01_space_id]["occupancy_state"] == "OCCUPIED"
        assert snap_parked["states"][nm01_space_id]["associated_track_label"] == "M-1"

        snap_exited = client.get(
            f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{man_rid}/snapshot?timestamp_seconds=7.5",
            headers=admin_hdr,
        ).json()
        assert snap_exited["states"][nm01_space_id]["occupancy_state"] == "AVAILABLE"

        # 6. Execute HYBRID replay (YOLO + ByteTrack + persisted manual track M-1)
        hyb_run = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay",
            headers=admin_hdr,
            json={"tracking_mode": "HYBRID", "processing_fps": 2.0, "confidence_threshold": 0.25},
        )
        assert hyb_run.status_code == 202, hyb_run.text
        hyb_rid = hyb_run.json()["replay_id"]
        replay_svc.wait_for_replay(job_id, hyb_rid, timeout=60.0)
        hyb_stat = client.get(
            f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{hyb_rid}",
            headers=admin_hdr,
        ).json()
        assert hyb_stat["status"] == "READY"
        assert hyb_stat["tracking_mode"] == "HYBRID"

        # 7. Approve & Publish New Map -> Floor NM1
        assert client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/approve",
            headers=admin_hdr,
            json={"mall_id": mall_id, "floor_id": floor_id},
        ).status_code == 200
        pub = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/publish",
            headers=admin_hdr,
            json={"mall_id": mall_id, "floor_id": floor_id, "camera_code": "CAM-NM1"},
        )
        assert pub.status_code == 200, pub.text

        # 8. Customer views identical published polygons & UNKNOWN initial status (replay never touches live inventory)
        floor_res = client.get(f"/api/floors/{floor_id}/slots", headers=cust1_hdr)
        assert floor_res.status_code == 200, floor_res.text
        cust_slots = {s["slot_code"]: s for s in floor_res.json()["slots"]}
        assert set(cust_slots.keys()) == {"NM-01", "NM-02", "NM-EV1"}
        assert cust_slots["NM-01"]["polygon_coordinates"] == poly_f12
        assert cust_slots["NM-02"]["polygon_coordinates"] == poly_f13
        assert cust_slots["NM-EV1"]["polygon_coordinates"] == poly_ev1
        assert cust_slots["NM-01"]["bay_type"] == "standard"
        assert cust_slots["NM-02"]["bay_type"] == "accessible"
        assert cust_slots["NM-EV1"]["bay_type"] == "ev"
        assert all(s["physical_status"] == "UNKNOWN" for s in cust_slots.values())

        # 9. UNKNOWN bay cannot be booked -> 409 Conflict
        t_start = (datetime.now(timezone.utc) + timedelta(minutes=30)).replace(second=0, microsecond=0)
        t_end = t_start + timedelta(hours=1)
        unk_book = client.post(
            "/api/reservations",
            headers=cust1_hdr,
            json={"slot_id": cust_slots["NM-01"]["id"], "floor_id": floor_id, "mall_id": mall_id, "start_time": t_start.isoformat(), "end_time": t_end.isoformat()},
        )
        assert unk_book.status_code == 409

        # 10. Admin overrides NM-02 -> MAINTENANCE, NM-EV1 -> OCCUPIED, NM-01 -> AVAILABLE with reasons -> verify AuditLog
        ov1 = client.put(
            f"/api/admin/slots/{cust_slots['NM-02']['id']}/status",
            params={"status_in": "MAINTENANCE", "reason": "Repainting ADA bay stripes"},
            headers=admin_hdr,
        )
        assert ov1.status_code == 200
        assert ov1.json()["reason"] == "Repainting ADA bay stripes"

        ov2 = client.put(
            f"/api/admin/slots/{cust_slots['NM-EV1']['id']}/status",
            params={"status_in": "OCCUPIED", "reason": "Verified parked EV"},
            headers=admin_hdr,
        )
        assert ov2.status_code == 200

        ov3 = client.put(
            f"/api/admin/slots/{cust_slots['NM-01']['id']}/status",
            params={"status_in": "AVAILABLE", "reason": "Verified clear for exhibition"},
            headers=admin_hdr,
        )
        assert ov3.status_code == 200

        audit_res = client.get("/api/admin/audit-logs?action=SLOT_STATUS_OVERRIDE&limit=10", headers=admin_hdr)
        assert audit_res.status_code == 200
        audit_details = " ".join(item["details"] for item in audit_res.json())
        assert "Verified clear for exhibition" in audit_details
        assert "Repainting ADA bay stripes" in audit_details

        # MAINTENANCE bay blocked (400) & OCCUPIED bay blocked (409)
        assert client.post(
            "/api/reservations",
            headers=cust1_hdr,
            json={"slot_id": cust_slots["NM-02"]["id"], "floor_id": floor_id, "mall_id": mall_id, "start_time": t_start.isoformat(), "end_time": t_end.isoformat()},
        ).status_code == 400
        assert client.post(
            "/api/reservations",
            headers=cust1_hdr,
            json={"slot_id": cust_slots["NM-EV1"]["id"], "floor_id": floor_id, "mall_id": mall_id, "start_time": t_start.isoformat(), "end_time": t_end.isoformat()},
        ).status_code == 409

        # Customer 1 books AVAILABLE NM-01 -> 201 Created; Customer 2 overlapping interval -> 409 Conflict!
        ok_book = client.post(
            "/api/reservations",
            headers=cust1_hdr,
            json={"slot_id": cust_slots["NM-01"]["id"], "floor_id": floor_id, "mall_id": mall_id, "start_time": t_start.isoformat(), "end_time": t_end.isoformat()},
        )
        assert ok_book.status_code == 201, ok_book.text

        dup_book = client.post(
            "/api/reservations",
            headers=cust2_hdr,
            json={"slot_id": cust_slots["NM-01"]["id"], "floor_id": floor_id, "mall_id": mall_id, "start_time": t_start.isoformat(), "end_time": t_end.isoformat()},
        )
        assert dup_book.status_code == 409
