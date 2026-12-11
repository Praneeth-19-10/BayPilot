"""
Isolated backend end-to-end tests for Admin Space Discovery Approval & Publication
to customer-facing ParkingSlot + CameraSlotMapping inventory.
"""
import os
import time
from datetime import datetime, timedelta, timezone

import cv2
import numpy as np
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, event
from sqlalchemy.orm import sessionmaker

import backend.app.database.session as db_session_module
import backend.app.services.scheduler_service as scheduler_service_module
from backend.app.database.session import get_db
from backend.app.main import app
from backend.app.models.entities import (
    Camera,
    CameraSlotMapping,
    CameraStatus,
    Floor,
    ParkingSlot,
    PhysicalStatus,
    Vehicle,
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


def _create_test_lot_video(out_path: str) -> str:
    width, height, fps, num_frames = 320, 200, 10.0, 12
    fourcc = cv2.VideoWriter_fourcc(*"mp4v")
    writer = cv2.VideoWriter(out_path, fourcc, fps, (width, height))
    assert writer.isOpened()
    try:
        for idx in range(num_frames):
            frame = np.full((height, width, 3), 70, dtype=np.uint8)
            cv2.line(frame, (30, 50), (290, 50), (245, 245, 245), 3)
            cv2.line(frame, (55, 135), (315, 135), (245, 245, 245), 3)
            for x0 in (40, 100, 160, 220):
                cv2.line(frame, (x0, 50), (x0 + 35, 135), (245, 245, 245), 3)
            mx = 30 + (idx * 15) % 220
            cv2.rectangle(frame, (mx, 155), (mx + 25, 175), (220, 220, 220), -1)
            writer.write(frame)
    finally:
        writer.release()
    return out_path


class TestDiscoveryPublishWorkflow:
    @pytest.fixture(scope="class")
    @classmethod
    def isolated_env(cls, tmp_path_factory):
        before_db = capture_db_integrity_snapshot(ORIGINAL_DB_PATH)
        tmp_root = tmp_path_factory.mktemp("disc_publish_suite")
        isolated_db_path = str(tmp_root / "isolated_publish.db")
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

        # Create a clean target floor (L4) on Mall 1 to verify fresh discovery publish cleanly
        with IsolatedSession() as seed_db:
            floor = Floor(
                mall_id=1,
                floor_code="L4",
                name="AI Discovery Level 4",
                floor_level=4,
                total_slots=0,
                ev_slots=0,
                accessible_slots=0,
                is_active=True,
            )
            seed_db.add(floor)
            seed_db.commit()
            seed_db.refresh(floor)
            target_floor_id = floor.id

        def override_get_db():
            db = IsolatedSession()
            try:
                yield db
            finally:
                db.close()

        storage_dir = str(tmp_root / "storage")
        svc = SpaceDiscoveryService(storage_dir=storage_dir, max_upload_mb=25, max_duration_seconds=120.0)

        orig_db_override = app.dependency_overrides.get(get_db)
        orig_svc_override = app.dependency_overrides.get(get_space_discovery_service)
        orig_session_local = db_session_module.SessionLocal
        orig_engine = db_session_module.engine
        orig_scheduler_sl = scheduler_service_module.SessionLocal

        app.dependency_overrides[get_db] = override_get_db
        app.dependency_overrides[get_space_discovery_service] = lambda: svc
        db_session_module.SessionLocal = IsolatedSession
        db_session_module.engine = test_engine
        scheduler_service_module.SessionLocal = IsolatedSession

        client = TestClient(app)

        admin_res = client.post("/api/auth/login", json={"email": "admin@parksmart.com", "password": "admin123"})
        assert admin_res.status_code == 200
        admin_headers = {"Authorization": f"Bearer {admin_res.json()['access_token']}"}

        cust_res = client.post("/api/auth/login", json={"email": "customer2@parksmart.com", "password": "user123"})
        if cust_res.status_code != 200:
            cust_res = client.post(
                "/api/auth/register",
                json={
                    "email": "e2e_pub_customer@parksmart.com",
                    "password": "CustomerPass123!",
                    "full_name": "E2E Publish Customer",
                    "phone": "+919876543210",
                },
            )
        assert cust_res.status_code in (200, 201)
        cust_headers = {"Authorization": f"Bearer {cust_res.json()['access_token']}"}
        cust_user_id = cust_res.json()["user"]["id"]

        with IsolatedSession() as sdb:
            veh = sdb.query(Vehicle).filter(Vehicle.user_id == cust_user_id).first()
            if not veh:
                veh = Vehicle(
                    user_id=cust_user_id,
                    license_plate="KA01AB9988",
                    vehicle_type="car",
                    make="Honda",
                    model="City",
                    is_default=True,
                )
                sdb.add(veh)
                sdb.commit()
                sdb.refresh(veh)
            cust_vehicle_id = veh.id

        vid_path = _create_test_lot_video(str(tmp_root / "publish_lot.mp4"))

        yield {
            "client": client,
            "Session": IsolatedSession,
            "admin_headers": admin_headers,
            "cust_headers": cust_headers,
            "cust_vehicle_id": cust_vehicle_id,
            "target_floor_id": target_floor_id,
            "video_path": vid_path,
        }

        svc.shutdown(wait=True)
        if orig_db_override is not None:
            app.dependency_overrides[get_db] = orig_db_override
        else:
            app.dependency_overrides.pop(get_db, None)
        if orig_svc_override is not None:
            app.dependency_overrides[get_space_discovery_service] = orig_svc_override
        else:
            app.dependency_overrides.pop(get_space_discovery_service, None)
        db_session_module.SessionLocal = orig_session_local
        db_session_module.engine = orig_engine
        scheduler_service_module.SessionLocal = orig_scheduler_sl
        test_engine.dispose()

        verify_db_integrity_unchanged(before_db, ORIGINAL_DB_PATH)

    def test_upload_review_approve_publish_and_customer_inventory(self, isolated_env):
        client = isolated_env["client"]
        admin_h = isolated_env["admin_headers"]
        cust_h = isolated_env["cust_headers"]
        floor_id = isolated_env["target_floor_id"]

        # 1. Upload video
        with open(isolated_env["video_path"], "rb") as fh:
            up_res = client.post(
                "/api/admin/space-discovery/upload",
                headers=admin_h,
                data={"mall_id": "1", "floor_id": str(floor_id)},
                files={"file": ("publish_lot.mp4", fh, "video/mp4")},
            )
        assert up_res.status_code == 201, up_res.text
        job_id = up_res.json()["job_id"]

        # 2. Analyze and poll
        an_res = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/analyze",
            headers=admin_h,
            json={"sample_frames": 3},
        )
        assert an_res.status_code in (200, 202), an_res.text

        job_data = None
        for _ in range(40):
            poll = client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=admin_h)
            assert poll.status_code == 200
            job_data = poll.json()
            if job_data["status"] in ("REVIEW_REQUIRED", "COMPLETED", "FAILED"):
                break
            time.sleep(0.15)
        assert job_data is not None and job_data["status"] == "REVIEW_REQUIRED"
        candidates = job_data["candidates"]
        assert len(candidates) >= 2

        # 3. Customer is strictly blocked from admin approve/publish endpoints
        cust_pub = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/publish",
            headers=cust_h,
            json={"mall_id": 1, "floor_id": floor_id},
        )
        assert cust_pub.status_code == 403

        # 4. Save draft with corrected polygon + custom bay IDs/types
        c0, c1 = candidates[0], candidates[1]
        edited_poly = [[0.14, 0.25], [0.28, 0.25], [0.28, 0.65], [0.14, 0.65]]
        draft_res = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/draft",
            headers=admin_h,
            json={
                "mall_id": 1,
                "floor_id": floor_id,
                "decisions": [
                    {
                        "candidate_id": c0["candidate_id"],
                        "decision": "CORRECTED_AND_ACCEPTED",
                        "corrected_polygon_norm": edited_poly,
                        "slot_code": "L4-01",
                        "bay_type": "ev",
                    },
                    {
                        "candidate_id": c1["candidate_id"],
                        "decision": "ACCEPTED",
                        "slot_code": "L4-02",
                        "bay_type": "standard",
                    },
                ],
                "notes": "Verified L4 test layout",
            },
        )
        assert draft_res.status_code == 200, draft_res.text
        draft_body = draft_res.json()
        assert draft_body["publication_status"] == "REVIEWED"
        assert draft_body["is_production_mapping"] is False

        # Draft alone MUST NOT create production slots yet
        floor_before = client.get(f"/api/floors/{floor_id}/slots", headers=cust_h)
        assert floor_before.status_code == 200
        assert len(floor_before.json()["slots"]) == 0

        # 5. Publishing before explicit approval MUST return 409
        premature_pub = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/publish",
            headers=admin_h,
            json={"mall_id": 1, "floor_id": floor_id},
        )
        assert premature_pub.status_code == 409

        # 6. Explicit admin Approve -> Publish
        app_res = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/approve",
            headers=admin_h,
            json={"mall_id": 1, "floor_id": floor_id},
        )
        assert app_res.status_code == 200, app_res.text
        assert app_res.json()["publication_status"] == "APPROVED"

        pub_res = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/publish",
            headers=admin_h,
            json={"mall_id": 1, "floor_id": floor_id},
        )
        assert pub_res.status_code == 200, pub_res.text
        pub_body = pub_res.json()
        assert pub_body["publication_status"] == "PUBLISHED"
        assert pub_body["camera_status"] == CameraStatus.OFFLINE.value
        assert pub_body["created_count"] == 2
        assert pub_body["total_published"] == 2

        # 7. Idempotent re-publish updates without duplicating slots
        repub_res = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/publish",
            headers=admin_h,
            json={"mall_id": 1, "floor_id": floor_id},
        )
        assert repub_res.status_code == 200
        assert repub_res.json()["created_count"] == 0
        assert repub_res.json()["updated_count"] == 2

        # 8. Customer floor inventory reflects exact IDs, normalized polygons, and defaults to UNKNOWN
        cust_floor = client.get(f"/api/floors/{floor_id}/slots", headers=cust_h)
        assert cust_floor.status_code == 200
        slots_data = cust_floor.json()["slots"]
        assert [s["slot_code"] for s in slots_data] == ["L4-01", "L4-02"]
        assert all(s["physical_status"] == PhysicalStatus.UNKNOWN.value for s in slots_data)
        assert slots_data[0]["bay_type"] == "ev"
        assert slots_data[0]["polygon_coordinates"] == edited_poly
        assert slots_data[1]["polygon_coordinates"] is not None

        # 9. Customer CANNOT book an UNKNOWN bay (must be rejected)
        start_utc = (datetime.now(timezone.utc) + timedelta(hours=1)).replace(minute=0, second=0, microsecond=0)
        end_utc = start_utc + timedelta(hours=2)
        bad_book = client.post(
            "/api/reservations",
            headers=cust_h,
            json={
                "slot_id": slots_data[0]["id"],
                "vehicle_id": isolated_env["cust_vehicle_id"],
                "start_time": start_utc.isoformat(),
                "end_time": end_utc.isoformat(),
            },
        )
        assert bad_book.status_code in (400, 409)
        assert "UNKNOWN" in bad_book.text.upper() or "UNAVAILABLE" in bad_book.text.upper() or "OFFLINE" in bad_book.text.upper()

        # 10. Admin explicitly marks L4-01 AVAILABLE -> Customer can book it cleanly
        verify_res = client.put(
            f"/api/admin/slots/{slots_data[0]['id']}/status",
            headers=admin_h,
            params={"status_in": "AVAILABLE"},
        )
        assert verify_res.status_code == 200, verify_res.text

        good_book = client.post(
            "/api/reservations",
            headers=cust_h,
            json={
                "slot_id": slots_data[0]["id"],
                "vehicle_id": isolated_env["cust_vehicle_id"],
                "start_time": start_utc.isoformat(),
                "end_time": end_utc.isoformat(),
            },
        )
        assert good_book.status_code in (200, 201), good_book.text
        assert good_book.json()["status"] == "PENDING_PAYMENT"
        assert good_book.json()["payment_status"] == "PENDING"
        assert good_book.json().get("qr_token") in (None, "")
