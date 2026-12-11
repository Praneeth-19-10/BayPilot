"""
Section 5 — Independent Manual Mapping Verification (Zero Dependency on AI Candidates).

Confirms cleanly on an isolated database that an administrator can:
  1. Start from a completely blank parking lot frame with 0 AI candidates
  2. Draw/add multiple 4-corner parking bay polygons (standard, EV, accessible)
  3. Correct corners and reject/delete unwanted candidate bays
  4. Save draft, reopen draft cleanly without data loss, approve, and publish
  5. Verify Customer inventory exposes exact manually mapped bays initialized UNKNOWN
"""
from __future__ import annotations

import cv2
import numpy as np
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, event
from sqlalchemy.orm import sessionmaker

import backend.app.database.session as db_session_module
import backend.app.services.scheduler_service as scheduler_service_module
from backend.app.database.session import get_db
from backend.app.main import app
from backend.app.models.entities import Floor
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


def _make_blank_frame_video(out_path: str, w: int = 640, h: int = 360) -> str:
    fourcc = cv2.VideoWriter_fourcc(*"mp4v")
    writer = cv2.VideoWriter(out_path, fourcc, 10.0, (w, h))
    assert writer.isOpened()
    try:
        # Uniform unmarked asphalt lot -> AI detects 0 lines cleanly
        frame = np.full((h, w, 3), 78, dtype=np.uint8)
        for _ in range(6):
            writer.write(frame)
    finally:
        writer.release()
    return out_path


def test_independent_manual_mapping_from_blank_frame_end_to_end(tmp_path):
    before_db = capture_db_integrity_snapshot(ORIGINAL_DB_PATH)
    iso_db = str(tmp_path / "manual_map_iso.db")
    clone_sqlite_readonly(ORIGINAL_DB_PATH, iso_db)

    engine = create_engine(f"sqlite:///{iso_db}", connect_args={"check_same_thread": False})

    @event.listens_for(engine, "connect")
    def _pragmas(dbapi_conn, _):
        cur = dbapi_conn.cursor()
        cur.execute("PRAGMA foreign_keys=ON;")
        cur.execute("PRAGMA busy_timeout=5000;")
        cur.close()

    IsoSession = sessionmaker(autocommit=False, autoflush=False, bind=engine)
    orig_sl = db_session_module.SessionLocal
    orig_eng = db_session_module.engine
    orig_sched = scheduler_service_module.SessionLocal
    db_session_module.SessionLocal = IsoSession
    db_session_module.engine = engine
    scheduler_service_module.SessionLocal = IsoSession

    with IsoSession() as db:
        floor = Floor(
            mall_id=1, floor_code="MAN-L5", name="Manual Mapping Deck L5",
            floor_level=5, total_slots=0, ev_slots=0, accessible_slots=0, is_active=True,
        )
        db.add(floor)
        db.commit()
        db.refresh(floor)
        floor_id = floor.id

    disc_svc = SpaceDiscoveryService(storage_dir=str(tmp_path / "manual_storage"))
    orig_db_ov = app.dependency_overrides.get(get_db)
    orig_svc_ov = app.dependency_overrides.get(get_space_discovery_service)

    def _get_iso_db():
        db = IsoSession()
        try:
            yield db
        finally:
            db.close()

    app.dependency_overrides[get_db] = _get_iso_db
    app.dependency_overrides[get_space_discovery_service] = lambda: disc_svc

    try:
        client = TestClient(app)
        admin_res = client.post("/api/auth/login", json={"email": "admin@parksmart.com", "password": "admin123"})
        assert admin_res.status_code == 200, admin_res.text
        ah = {"Authorization": "Bearer " + admin_res.json()["access_token"]}
        cust_res = client.post("/api/auth/login", json={"email": "customer2@parksmart.com", "password": "user123"})
        if cust_res.status_code != 200:
            cust_res = client.post(
                "/api/auth/register",
                json={"email": "manual_map_cust@test.com", "password": "CustomerPass123!", "full_name": "Manual Map Tester", "phone": "+919876543210"},
            )
        assert cust_res.status_code in (200, 201), cust_res.text
        ch = {"Authorization": "Bearer " + cust_res.json()["access_token"]}

        vpath = _make_blank_frame_video(str(tmp_path / "empty_asphalt.mp4"))
        with open(vpath, "rb") as fh:
            up = client.post(
                "/api/admin/space-discovery/upload",
                headers=ah,
                data={"mall_id": "1", "floor_id": str(floor_id)},
                files={"file": ("empty_asphalt.mp4", fh, "video/mp4")},
            )
        assert up.status_code == 201
        job_id = up.json()["job_id"]

        client.post(f"/api/admin/space-discovery/jobs/{job_id}/analyze", headers=ah, json={"sample_frames": 6})
        disc_svc.wait_for_job(job_id, timeout=15.0)
        job = client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=ah).json()
        assert job["status"] == "REVIEW_REQUIRED"
        assert job["candidates"] == []
        assert job["requires_admin_assisted_mapping"] is True

        # Admin creates 3 manual polygons from scratch, deletes 1 temporary draft, edits corners on M-02, saves draft
        b1 = [[0.10, 0.22], [0.24, 0.22], [0.27, 0.48], [0.13, 0.48]]
        b2_initial = [[0.26, 0.22], [0.40, 0.22], [0.43, 0.48], [0.29, 0.48]]
        b_delete = [[0.70, 0.60], [0.82, 0.60], [0.82, 0.85], [0.70, 0.85]]

        d1 = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/draft",
            headers=ah,
            json={
                "mall_id": 1,
                "floor_id": floor_id,
                "decisions": [],
                "manual_bays": [
                    {"candidate_id": "MAN-1", "polygon_norm": b1, "slot_code": "L5-01", "bay_type": "standard"},
                    {"candidate_id": "MAN-2", "polygon_norm": b2_initial, "slot_code": "L5-02", "bay_type": "ev"},
                    {"candidate_id": "MAN-DEL", "polygon_norm": b_delete, "slot_code": "L5-TMP", "bay_type": "standard"},
                ],
            },
        )
        assert d1.status_code == 200, d1.text

        # Simulate deleting MAN-DEL and adjusting MAN-2 corners, then re-saving and reopening draft
        b2_edited = [[0.27, 0.22], [0.41, 0.22], [0.44, 0.49], [0.30, 0.49]]
        b3 = [[0.43, 0.22], [0.57, 0.22], [0.60, 0.49], [0.46, 0.49]]
        d2 = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/draft",
            headers=ah,
            json={
                "mall_id": 1,
                "floor_id": floor_id,
                "decisions": [],
                "manual_bays": [
                    {"candidate_id": "MAN-1", "polygon_norm": b1, "slot_code": "L5-01", "bay_type": "standard"},
                    {"candidate_id": "MAN-2", "polygon_norm": b2_edited, "slot_code": "L5-02", "bay_type": "ev"},
                    {"candidate_id": "MAN-3", "polygon_norm": b3, "slot_code": "L5-03", "bay_type": "accessible"},
                ],
            },
        )
        assert d2.status_code == 200, d2.text

        # Reopen draft via GET endpoints & verify zero lost edits and zero deleted TMP bay
        reopened_job = client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=ah).json()
        reopened_draft = client.get(f"/api/admin/space-discovery/jobs/{job_id}/draft", headers=ah).json()
        assert reopened_job["draft_summary"]["approved_count"] == 3
        by_code = {b["slot_code"]: b for b in reopened_draft["approved_bays"]}
        assert set(by_code.keys()) == {"L5-01", "L5-02", "L5-03"}
        assert by_code["L5-02"]["active_polygon_norm"] == b2_edited
        assert by_code["L5-03"]["bay_type"] == "accessible"

        # Approve & Publish strictly from manual bays
        assert client.post(f"/api/admin/space-discovery/jobs/{job_id}/approve", headers=ah, json={"mall_id": 1, "floor_id": floor_id}).status_code == 200
        pub = client.post(f"/api/admin/space-discovery/jobs/{job_id}/publish", headers=ah, json={"mall_id": 1, "floor_id": floor_id})
        assert pub.status_code == 200, pub.text
        assert pub.json()["total_published"] == 3

        cust_resp = client.get(f"/api/floors/{floor_id}/slots", headers=ch)
        assert cust_resp.status_code == 200, cust_resp.text
        cust_slots = cust_resp.json()["slots"]
        assert {s["slot_code"]: s["physical_status"] for s in cust_slots} == {
            "L5-01": "UNKNOWN",
            "L5-02": "UNKNOWN",
            "L5-03": "UNKNOWN",
        }
        c_by_code = {s["slot_code"]: s["polygon_coordinates"] for s in cust_slots}
        assert c_by_code["L5-01"] == b1
        assert c_by_code["L5-02"] == b2_edited
        assert c_by_code["L5-03"] == b3
    finally:
        if orig_db_ov is not None:
            app.dependency_overrides[get_db] = orig_db_ov
        else:
            app.dependency_overrides.pop(get_db, None)
        if orig_svc_ov is not None:
            app.dependency_overrides[get_space_discovery_service] = orig_svc_ov
        else:
            app.dependency_overrides.pop(get_space_discovery_service, None)
        db_session_module.SessionLocal = orig_sl
        db_session_module.engine = orig_eng
        scheduler_service_module.SessionLocal = orig_sched
        engine.dispose()
        verify_db_integrity_unchanged(before_db, ORIGINAL_DB_PATH)
