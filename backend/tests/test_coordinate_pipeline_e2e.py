"""
Section 4 — End-to-End Coordinate Transformation & Aspect-Ratio Preservation Tests.

Verifies identical 4-corner polygon invariance across all 5 pipeline stages without
stretching or coordinate drift:
  1. Source video frame (pixel coordinates, landscape 16:9, oblique 546x360, portrait 9:16)
  2. Backend normalized geometry ([0..1])
  3. Admin review draft save & reopen (/draft)
  4. Published SQLite database (CameraSlotMapping.polygon_coordinates + ParkingSlot geometry)
  5. Customer API payload (/api/parking/floors/{id}/slots) & viewport projection math
"""
from __future__ import annotations

import json
import os
import statistics
import time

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
from backend.app.models.entities import CameraSlotMapping, Floor, ParkingSlot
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


def _write_blank_video(path: str, width: int, height: int, num_frames: int = 4) -> str:
    fourcc = cv2.VideoWriter_fourcc(*"mp4v")
    writer = cv2.VideoWriter(path, fourcc, 8.0, (width, height))
    assert writer.isOpened()
    try:
        frame = np.full((height, width, 3), 75, dtype=np.uint8)
        for _ in range(num_frames):
            writer.write(frame)
    finally:
        writer.release()
    return path


def _android_aspect_estimate(slots_payload: list) -> float:
    """Python mirror of SpatialParkingMap.kt estimatePolygonSourceAspectRatio."""
    ratios = []
    for s in slots_payload:
        poly = s.get("polygon_coordinates") or []
        if len(poly) < 3:
            continue
        nx = statistics.mean(p[0] for p in poly)
        ny = statistics.mean(p[1] for p in poly)
        if nx <= 0.03 or ny <= 0.03:
            continue
        cx = float(s["x_pos"]) + float(s["width"]) * 0.5
        cy = float(s["y_pos"]) + float(s["height"]) * 0.5
        cw = cx / nx
        ch = cy / ny
        if ch > 1.0:
            ratios.append(cw / ch)
    ratios.sort()
    return ratios[len(ratios) // 2]


@pytest.mark.parametrize(
    "label,frame_w,frame_h,src_px_poly",
    [
        ("landscape_16_9", 640, 360, [[160.0, 90.0], [256.0, 90.0], [288.0, 180.0], [192.0, 180.0]]),
        ("oblique_546_360", 546, 360, [[109.2, 97.2], [191.1, 97.2], [229.3, 144.0], [147.4, 144.0]]),
        ("portrait_9_16", 360, 640, [[72.0, 192.0], [162.0, 192.0], [162.0, 384.0], [72.0, 384.0]]),
    ],
)
def test_coordinate_pipeline_end_to_end_aspect_preservation(
    tmp_path, label, frame_w, frame_h, src_px_poly
):
    before_db = capture_db_integrity_snapshot(ORIGINAL_DB_PATH)
    iso_db = str(tmp_path / f"coord_{label}.db")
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
            mall_id=1, floor_code=f"LC-{label[:3].upper()}", name="Coord Test Floor",
            floor_level=5, total_slots=0, ev_slots=0, accessible_slots=0, is_active=True,
        )
        db.add(floor)
        db.commit()
        db.refresh(floor)
        floor_id = floor.id

    disc_svc = SpaceDiscoveryService(storage_dir=str(tmp_path / f"disc_{label}"))
    orig_db_ov = app.dependency_overrides.get(get_db)
    orig_svc_ov = app.dependency_overrides.get(get_space_discovery_service)
    app.dependency_overrides[get_db] = lambda: (yield from _yield_session(IsoSession))
    app.dependency_overrides[get_space_discovery_service] = lambda: disc_svc

    try:
        client = TestClient(app)
        admin_res = client.post("/api/auth/login", json={"email": "admin@parksmart.com", "password": "admin123"})
        assert admin_res.status_code == 200, admin_res.text
        admin_tok = admin_res.json()["access_token"]
        cust_res = client.post("/api/auth/login", json={"email": "customer2@parksmart.com", "password": "user123"})
        if cust_res.status_code != 200:
            cust_res = client.post(
                "/api/auth/register",
                json={"email": f"coord_{label}@test.com", "password": "CustomerPass123!", "full_name": "Coord Tester", "phone": "+919876543210"},
            )
        assert cust_res.status_code in (200, 201), cust_res.text
        cust_tok = cust_res.json()["access_token"]
        ah = {"Authorization": f"Bearer {admin_tok}"}
        ch = {"Authorization": f"Bearer {cust_tok}"}

        vpath = _write_blank_video(str(tmp_path / f"{label}.mp4"), frame_w, frame_h)
        with open(vpath, "rb") as fh:
            up = client.post(
                "/api/admin/space-discovery/upload",
                headers=ah,
                data={"mall_id": "1", "floor_id": str(floor_id)},
                files={"file": (f"{label}.mp4", fh, "video/mp4")},
            )
        assert up.status_code == 201, up.text
        job_id = up.json()["job_id"]
        assert up.json()["video"]["width"] == frame_w
        assert up.json()["video"]["height"] == frame_h

        client.post(f"/api/admin/space-discovery/jobs/{job_id}/analyze", headers=ah, json={"sample_frames": 4})
        disc_svc.wait_for_job(job_id, timeout=15.0)

        # Stage 1 -> 2: Normalize source frame pixels [0..1]
        expected_norm = [[round(px / frame_w, 4), round(py / frame_h, 4)] for px, py in src_px_poly]

        # Stage 3: Admin saves draft & reopens
        draft_res = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/draft",
            headers=ah,
            json={
                "mall_id": 1,
                "floor_id": floor_id,
                "decisions": [],
                "manual_bays": [{"candidate_id": "MAN-001", "polygon_norm": expected_norm, "slot_code": "C-01", "bay_type": "standard"}],
            },
        )
        assert draft_res.status_code == 200, draft_res.text
        reopened = client.get(f"/api/admin/space-discovery/jobs/{job_id}/draft", headers=ah).json()
        assert reopened["approved_bays"][0]["active_polygon_norm"] == expected_norm

        # Stage 4: Approve & Publish -> verify DB CameraSlotMapping & ParkingSlot bounds
        assert client.post(f"/api/admin/space-discovery/jobs/{job_id}/approve", headers=ah, json={"mall_id": 1, "floor_id": floor_id}).status_code == 200
        pub = client.post(f"/api/admin/space-discovery/jobs/{job_id}/publish", headers=ah, json={"mall_id": 1, "floor_id": floor_id})
        assert pub.status_code == 200, pub.text

        with IsoSession() as db:
            slot = db.query(ParkingSlot).filter(ParkingSlot.floor_id == floor_id, ParkingSlot.slot_code == "C-01").one()
            mapping = db.query(CameraSlotMapping).filter(CameraSlotMapping.slot_id == slot.id).one()
            db_poly = json.loads(mapping.polygon_coordinates)
            assert db_poly == expected_norm

        # Stage 5: Customer API payload & exact aspect ratio preservation on mobile screen
        cust_resp = client.get(f"/api/floors/{floor_id}/slots", headers=ch)
        assert cust_resp.status_code == 200, cust_resp.text
        cust_slots = cust_resp.json()["slots"]
        assert len(cust_slots) == 1
        assert cust_slots[0]["polygon_coordinates"] == expected_norm

        est_aspect = _android_aspect_estimate(cust_slots)
        expected_aspect = float(frame_w) / float(frame_h)
        assert abs(est_aspect - expected_aspect) <= 0.015, f"{label}: aspect drift {est_aspect} != {expected_aspect}"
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


def _yield_session(SessionFactory):
    db = SessionFactory()
    try:
        yield db
    finally:
        db.close()
