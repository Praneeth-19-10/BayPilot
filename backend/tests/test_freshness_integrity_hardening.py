"""
Comprehensive hardening verification suite covering:
1. Physical occupancy freshness & manual verification auth, audit, attribution, and expiry.
2. Historical uploaded-video replay isolation across published layouts, seeks, and restarts.
3. Camera OFFLINE behavior, protection of MAINTENANCE & active reservations, and recovery.
4. Concurrent reservation race condition, time-window overlap/boundary, holds, cancellation, & history.
5. Idempotent AI layout publication, rejected-candidate exclusion, slot_id preservation, & polygon persistence.
6. Checkout occupancy reconciliation without invalid RESERVED physical_status.
"""
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
import json
import os
import time
from typing import List

import cv2
import numpy as np
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, event
from sqlalchemy.orm import sessionmaker

import backend.app.database.session as db_session_module
import backend.app.services.occupancy_replay_service as replay_svc_module
import backend.app.services.scheduler_service as scheduler_service_module
from backend.app.core.config import settings
from backend.app.database.session import get_db
from backend.app.main import app
from backend.app.models.entities import (
    AuditLog,
    Camera,
    CameraSlotMapping,
    CameraStatus,
    Floor,
    OccupancyLog,
    ParkingSession,
    ParkingSlot,
    PhysicalStatus,
    Reservation,
    ReservationStatus,
    SessionStatus,
    Vehicle,
)
from backend.app.services.occupancy_replay_service import (
    OccupancyReplayService,
    get_occupancy_replay_service,
)
from backend.app.services.scheduler_service import reap_camera_heartbeats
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

TEST_AI_API_KEY = "test_hardening_ai_api_key_64_bytes_minimum_length_0123456789abcdef"


def _create_sample_video(out_path: str) -> str:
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


@pytest.fixture(scope="module")
def hardening_env(tmp_path_factory):
    before_snapshot = capture_db_integrity_snapshot(ORIGINAL_DB_PATH)
    tmp_root = tmp_path_factory.mktemp("hardening_suite")
    iso_db_path = str(tmp_root / "hardening.db")
    clone_sqlite_readonly(ORIGINAL_DB_PATH, iso_db_path)

    engine = create_engine(
        f"sqlite:///{iso_db_path}",
        connect_args={"check_same_thread": False},
    )

    @event.listens_for(engine, "connect")
    def _configure_sqlite(dbapi_connection, _):
        dbapi_connection.isolation_level = None
        cursor = dbapi_connection.cursor()
        cursor.execute("PRAGMA journal_mode=WAL")
        cursor.execute("PRAGMA busy_timeout=10000")
        cursor.execute("PRAGMA foreign_keys=ON")
        cursor.close()

    IsoSession = sessionmaker(autocommit=False, autoflush=False, bind=engine)

    with IsoSession() as sdb:
        floor = Floor(
            mall_id=1,
            floor_code="H9",
            name="Hardening Verification Floor",
            floor_level=9,
            total_slots=0,
            ev_slots=0,
            accessible_slots=0,
            is_active=True,
        )
        sdb.add(floor)
        sdb.commit()
        sdb.refresh(floor)
        floor_id = floor.id

    def override_get_db():
        db = IsoSession()
        try:
            yield db
        finally:
            db.close()

    storage_dir = str(tmp_root / "discovery_storage")
    disc_svc = SpaceDiscoveryService(storage_dir=storage_dir, max_upload_mb=25, max_duration_seconds=120.0)
    replay_svc = OccupancyReplayService()

    orig_get_db = app.dependency_overrides.get(get_db)
    orig_disc_override = app.dependency_overrides.get(get_space_discovery_service)
    orig_replay_override = app.dependency_overrides.get(get_occupancy_replay_service)
    orig_sl = db_session_module.SessionLocal
    orig_eng = db_session_module.engine
    orig_sched_sl = scheduler_service_module.SessionLocal
    orig_ai_key = settings.AI_SERVICE_API_KEY

    app.dependency_overrides[get_db] = override_get_db
    app.dependency_overrides[get_space_discovery_service] = lambda: disc_svc
    app.dependency_overrides[get_occupancy_replay_service] = lambda: replay_svc
    db_session_module.SessionLocal = IsoSession
    db_session_module.engine = engine
    scheduler_service_module.SessionLocal = IsoSession
    settings.AI_SERVICE_API_KEY = TEST_AI_API_KEY

    client = TestClient(app)

    admin_res = client.post("/api/auth/login", json={"email": "admin@parksmart.com", "password": "admin123"})
    assert admin_res.status_code == 200
    admin_headers = {"Authorization": f"Bearer {admin_res.json()['access_token']}"}
    admin_user_id = admin_res.json()["user"]["id"]

    # Two distinct customer accounts for concurrent race & isolation tests
    cust1_res = client.post(
        "/api/auth/register",
        json={
            "email": "hardening_cust1@parksmart.com",
            "password": "CustomerPass123!",
            "full_name": "Hardening Customer One",
            "phone": "+919876543211",
        },
    )
    if cust1_res.status_code == 400:
        cust1_res = client.post(
            "/api/auth/login",
            json={"email": "hardening_cust1@parksmart.com", "password": "CustomerPass123!"},
        )
    assert cust1_res.status_code in (200, 201)
    cust1_headers = {"Authorization": f"Bearer {cust1_res.json()['access_token']}"}
    cust1_id = cust1_res.json()["user"]["id"]

    cust2_res = client.post(
        "/api/auth/register",
        json={
            "email": "hardening_cust2@parksmart.com",
            "password": "CustomerPass123!",
            "full_name": "Hardening Customer Two",
            "phone": "+919876543212",
        },
    )
    if cust2_res.status_code == 400:
        cust2_res = client.post(
            "/api/auth/login",
            json={"email": "hardening_cust2@parksmart.com", "password": "CustomerPass123!"},
        )
    assert cust2_res.status_code in (200, 201)
    cust2_headers = {"Authorization": f"Bearer {cust2_res.json()['access_token']}"}
    cust2_id = cust2_res.json()["user"]["id"]

    with IsoSession() as sdb:
        v1 = Vehicle(user_id=cust1_id, license_plate="KA01HR1111", vehicle_type="car", is_default=True)
        v2 = Vehicle(user_id=cust2_id, license_plate="KA01HR2222", vehicle_type="car", is_default=True)
        sdb.add_all([v1, v2])
        sdb.commit()
        sdb.refresh(v1)
        sdb.refresh(v2)
        v1_id, v2_id = v1.id, v2.id

    video_path = _create_sample_video(str(tmp_root / "hardening_lot.mp4"))

    yield {
        "client": client,
        "Session": IsoSession,
        "engine": engine,
        "tmp_root": tmp_root,
        "storage_dir": storage_dir,
        "disc_svc": disc_svc,
        "replay_svc": replay_svc,
        "floor_id": floor_id,
        "admin_headers": admin_headers,
        "admin_user_id": admin_user_id,
        "cust1_headers": cust1_headers,
        "cust1_id": cust1_id,
        "cust1_vehicle_id": v1_id,
        "cust2_headers": cust2_headers,
        "cust2_id": cust2_id,
        "cust2_vehicle_id": v2_id,
        "video_path": video_path,
        "ai_headers": {"X-AI-API-Key": TEST_AI_API_KEY},
    }

    replay_svc.shutdown(wait=True)
    disc_svc.shutdown(wait=True)
    settings.AI_SERVICE_API_KEY = orig_ai_key
    if orig_get_db is not None:
        app.dependency_overrides[get_db] = orig_get_db
    else:
        app.dependency_overrides.pop(get_db, None)
    if orig_disc_override is not None:
        app.dependency_overrides[get_space_discovery_service] = orig_disc_override
    else:
        app.dependency_overrides.pop(get_space_discovery_service, None)
    if orig_replay_override is not None:
        app.dependency_overrides[get_occupancy_replay_service] = orig_replay_override
    else:
        app.dependency_overrides.pop(get_occupancy_replay_service, None)

    db_session_module.SessionLocal = orig_sl
    db_session_module.engine = orig_eng
    scheduler_service_module.SessionLocal = orig_sched_sl
    engine.dispose()

    verify_db_integrity_unchanged(before_snapshot, ORIGINAL_DB_PATH)


def _upload_approve_publish_layout(env, *, slot_codes=("H9-01", "H9-02", "H9-03"), rejected_code="H9-REJ"):
    client = env["client"]
    admin_h = env["admin_headers"]
    floor_id = env["floor_id"]

    with open(env["video_path"], "rb") as vf:
        up = client.post(
            "/api/admin/space-discovery/upload",
            data={"mall_id": "1", "floor_id": str(floor_id)},
            files={"file": ("hardening_lot.mp4", vf, "video/mp4")},
            headers=admin_h,
        )
    assert up.status_code == 201, up.text
    job_id = up.json()["job_id"]

    an = client.post(
        f"/api/admin/space-discovery/jobs/{job_id}/analyze",
        json={"sample_frames": 3},
        headers=admin_h,
    )
    assert an.status_code in (200, 202), an.text

    deadline = time.time() + 20.0
    job_detail = None
    while time.time() < deadline:
        r = client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=admin_h)
        assert r.status_code == 200
        job_detail = r.json()
        if job_detail["status"] in ("REVIEW_REQUIRED", "COMPLETED", "FAILED"):
            break
        time.sleep(0.1)
    assert job_detail is not None and job_detail["status"] in ("REVIEW_REQUIRED", "COMPLETED"), job_detail
    candidates = job_detail["candidates"]
    assert len(candidates) >= 2, f"Expected >= 2 candidates, got {len(candidates)}"

    first_poly = [[0.08, 0.22], [0.24, 0.22], [0.24, 0.62], [0.08, 0.62]]
    accepted_from_cands = slot_codes[: max(1, len(candidates) - 1)]
    decisions = []
    for idx, code in enumerate(accepted_from_cands):
        cand = candidates[idx]
        if idx == 0:
            decisions.append({
                "candidate_id": cand["candidate_id"],
                "decision": "CORRECTED_AND_ACCEPTED",
                "corrected_polygon_norm": first_poly,
                "slot_code": code,
                "bay_type": "standard",
            })
        else:
            decisions.append({
                "candidate_id": cand["candidate_id"],
                "decision": "ACCEPTED",
                "slot_code": code,
                "bay_type": "standard",
            })
    decisions.append({
        "candidate_id": candidates[-1]["candidate_id"],
        "decision": "REJECTED",
        "slot_code": rejected_code,
        "bay_type": "standard",
    })

    draft_res = client.post(
        f"/api/admin/space-discovery/jobs/{job_id}/draft",
        json={
            "mall_id": 1,
            "floor_id": floor_id,
            "decisions": decisions,
            "notes": "Hardening test approved layout",
        },
        headers=admin_h,
    )
    assert draft_res.status_code == 200, draft_res.text

    app_res = client.post(
        f"/api/admin/space-discovery/jobs/{job_id}/approve",
        json={"mall_id": 1, "floor_id": floor_id},
        headers=admin_h,
    )
    assert app_res.status_code == 200, app_res.text

    pub_res = client.post(
        f"/api/admin/space-discovery/jobs/{job_id}/publish",
        json={"mall_id": 1, "floor_id": floor_id},
        headers=admin_h,
    )
    assert pub_res.status_code == 200, pub_res.text
    return job_id, pub_res.json()


def test_01_publish_idempotency_rejected_exclusion_and_polygon_persistence(hardening_env):
    """Section 6: Double publication is idempotent, excludes rejected bays, preserves slot_ids & polygons."""
    client = hardening_env["client"]
    admin_h = hardening_env["admin_headers"]
    cust_h = hardening_env["cust1_headers"]
    floor_id = hardening_env["floor_id"]
    Session = hardening_env["Session"]

    job_id, first_pub = _upload_approve_publish_layout(
        hardening_env,
        slot_codes=("H9-01", "H9-02", "H9-03"),
        rejected_code="H9-REJ-01",
    )
    first_slots = {s["slot_code"]: s for s in first_pub["slots"]}
    expected_ai_codes = set(first_slots.keys())
    assert "H9-01" in expected_ai_codes
    assert "H9-REJ-01" not in expected_ai_codes
    ai_published_count = len(first_slots)

    with Session() as db:
        slot_count_before = db.query(ParkingSlot).filter(ParkingSlot.floor_id == floor_id).count()
        mapping_count_before = db.query(CameraSlotMapping).filter(CameraSlotMapping.camera_id == first_pub["camera_id"]).count()
        assert slot_count_before == ai_published_count
        assert mapping_count_before == ai_published_count

    # Manually verify H9-01 & place a booking so we confirm re-publish preserves slot_id and reservation link
    ver = client.put(
        f"/api/admin/slots/{first_slots['H9-01']['id']}/status",
        params={"status_in": "AVAILABLE", "mall_id": 1, "floor_id": floor_id, "reason": "Manual verification pre-republish"},
        headers=admin_h,
    )
    assert ver.status_code == 200

    res = client.post(
        "/api/reservations",
        json={
            "slot_id": first_slots["H9-01"]["id"],
            "mall_id": 1,
            "floor_id": floor_id,
            "duration_hours": 1,
            "vehicle_id": hardening_env["cust1_vehicle_id"],
        },
        headers=cust_h,
    )
    assert res.status_code == 201, res.text
    created_res_id = res.json()["id"]

    # Re-publish identical approved layout -> idempotent!
    second_pub_res = client.post(
        f"/api/admin/space-discovery/jobs/{job_id}/publish",
        json={"mall_id": 1, "floor_id": floor_id},
        headers=admin_h,
    )
    assert second_pub_res.status_code == 200, second_pub_res.text
    second_pub = second_pub_res.json()
    second_slots = {s["slot_code"]: s for s in second_pub["slots"]}
    assert [second_slots[c]["id"] for c in sorted(expected_ai_codes)] == [
        first_slots[c]["id"] for c in sorted(expected_ai_codes)
    ]

    with Session() as db:
        assert db.query(ParkingSlot).filter(ParkingSlot.floor_id == floor_id).count() == ai_published_count
        assert db.query(CameraSlotMapping).filter(CameraSlotMapping.camera_id == first_pub["camera_id"]).count() == ai_published_count
        kept_res = db.query(Reservation).filter(Reservation.id == created_res_id).first()
        assert kept_res is not None
        assert kept_res.slot_id == first_slots["H9-01"]["id"]

    # Clean up the test reservation hold so later tests start from a clean schedule
    cancel = client.post(f"/api/reservations/{created_res_id}/cancel", headers=cust_h)
    assert cancel.status_code == 200

    # Reset H9-01 to UNKNOWN and ensure H9-02/H9-03 camera-mapped bays exist for tests 02..06
    with Session() as db:
        s1 = db.query(ParkingSlot).filter(ParkingSlot.id == first_slots["H9-01"]["id"]).first()
        s1.physical_status = PhysicalStatus.UNKNOWN.value
        for extra_idx, extra_code in enumerate(("H9-02", "H9-03"), start=1):
            existing = db.query(ParkingSlot).filter(ParkingSlot.floor_id == floor_id, ParkingSlot.slot_code == extra_code).first()
            if existing is None:
                existing = ParkingSlot(
                    floor_id=floor_id,
                    slot_code=extra_code,
                    bay_type="standard",
                    physical_status=PhysicalStatus.UNKNOWN.value,
                    x_pos=150.0 + extra_idx * 90.0,
                    y_pos=80.0,
                    width=60.0,
                    height=110.0,
                    rotation=0.0,
                    is_active=True,
                )
                db.add(existing)
                db.flush()
                db.add(CameraSlotMapping(
                    camera_id=first_pub["camera_id"],
                    slot_id=existing.id,
                    polygon_coordinates=json.dumps([[0.35 + extra_idx * 0.2, 0.22], [0.5 + extra_idx * 0.2, 0.22], [0.5 + extra_idx * 0.2, 0.62], [0.35 + extra_idx * 0.2, 0.62]]),
                ))
        db.commit()

    # Verify customer endpoint serves persisted polygon_coordinates cleanly after service re-instantiation
    restarted_svc = SpaceDiscoveryService(storage_dir=hardening_env["storage_dir"], max_upload_mb=25, max_duration_seconds=120.0)
    try:
        reloaded = restarted_svc.get_job(job_id, owner_admin_id=hardening_env["admin_user_id"])
        assert reloaded["job_id"] == job_id
    finally:
        restarted_svc.shutdown(wait=True)

    floor_slots_res = client.get(f"/api/floors/{floor_id}/slots", headers=cust_h)
    assert floor_slots_res.status_code == 200
    by_code = {s["slot_code"]: s for s in floor_slots_res.json()["slots"]}
    assert by_code["H9-01"]["polygon_coordinates"] == [[0.08, 0.22], [0.24, 0.22], [0.24, 0.62], [0.08, 0.62]]
    # H9-02 / H9-03 were never verified -> must remain UNKNOWN and unbookable
    assert by_code["H9-02"]["physical_status"] == PhysicalStatus.UNKNOWN.value
    assert by_code["H9-03"]["physical_status"] == PhysicalStatus.UNKNOWN.value

    hardening_env["disc_job_id"] = job_id
    hardening_env["camera_id"] = first_pub["camera_id"]
    hardening_env["camera_code"] = first_pub["camera_code"]
    hardening_env["slots_by_code"] = by_code


def test_02_manual_verification_auth_audit_distinct_source_and_expiry(hardening_env):
    """Section 2: Manual verification auth, attribution, source distinction, and TTL expiry -> UNKNOWN."""
    client = hardening_env["client"]
    admin_h = hardening_env["admin_headers"]
    cust_h = hardening_env["cust1_headers"]
    floor_id = hardening_env["floor_id"]
    Session = hardening_env["Session"]
    slot_h9_02 = hardening_env["slots_by_code"]["H9-02"]
    slot_id = slot_h9_02["id"]

    # Auth enforcement
    assert client.put(f"/api/admin/slots/{slot_id}/status", params={"status_in": "AVAILABLE"}).status_code == 401
    assert client.put(f"/api/admin/slots/{slot_id}/status", params={"status_in": "AVAILABLE"}, headers=cust_h).status_code == 403

    # Verify with reason
    ver = client.put(
        f"/api/admin/slots/{slot_id}/status",
        params={"status_in": "AVAILABLE", "mall_id": 1, "floor_id": floor_id, "reason": "On-site attendant visual check"},
        headers=admin_h,
    )
    assert ver.status_code == 200, ver.text
    vbody = ver.json()
    assert vbody["verification_source"] == "MANUAL_OVERRIDE"
    assert vbody["verified_by"] == "admin@parksmart.com"
    assert vbody["verified_by_user_id"] == hardening_env["admin_user_id"]
    assert vbody["verification_expires_at"] is not None
    assert vbody["reason"] == "On-site attendant visual check"

    # Distinct from AI_YOLO in OccupancyLog & AuditLog
    with Session() as db:
        occ_log = db.query(OccupancyLog).filter(OccupancyLog.slot_id == slot_id).order_by(OccupancyLog.id.desc()).first()
        assert occ_log is not None
        assert occ_log.detection_source == "MANUAL_OVERRIDE"
        assert occ_log.camera_id is None
        audit = (
            db.query(AuditLog)
            .filter(AuditLog.entity_id == "H9-02", AuditLog.action == "SLOT_STATUS_OVERRIDE")
            .order_by(AuditLog.id.desc())
            .first()
        )
        assert audit is not None
        assert audit.user_id == hardening_env["admin_user_id"]
        assert "On-site attendant visual check" in audit.details

    # Confirm recommend & floor slots recognize H9-02 as AVAILABLE while fresh
    rec_fresh = client.get(f"/api/parking/recommendations?floor_id={floor_id}", headers=cust_h)
    assert rec_fresh.status_code == 200
    assert rec_fresh.json()["recommended_slot"] is not None
    assert rec_fresh.json()["recommended_slot"]["slot"]["slot_code"] != "H9-03"  # UNKNOWN H9-03 never recommended!

    # Backdate MANUAL_OVERRIDE beyond MANUAL_VERIFICATION_FRESHNESS_SECONDS
    expired_ts = datetime.now(timezone.utc) - timedelta(seconds=settings.MANUAL_VERIFICATION_FRESHNESS_SECONDS + 30)
    with Session() as db:
        occ_log = db.query(OccupancyLog).filter(OccupancyLog.slot_id == slot_id).order_by(OccupancyLog.id.desc()).first()
        occ_log.triggered_at = expired_ts.replace(tzinfo=None)
        s = db.query(ParkingSlot).filter(ParkingSlot.id == slot_id).first()
        s.last_status_change = expired_ts.replace(tzinfo=None)
        db.commit()

    # Even BEFORE background reaper ticks, read-time + availability + recommendation + booking reject expired bay as UNKNOWN!
    slots_after = client.get(f"/api/floors/{floor_id}/slots", headers=cust_h).json()["slots"]
    h9_02_after = {s["slot_code"]: s for s in slots_after}["H9-02"]
    assert h9_02_after["physical_status"] == PhysicalStatus.UNKNOWN.value

    rec_expired = client.get(f"/api/parking/recommendations?floor_id={floor_id}", headers=cust_h).json()
    if rec_expired["recommended_slot"]:
        assert rec_expired["recommended_slot"]["slot"]["slot_code"] != "H9-02"

    start_iso = (datetime.now(timezone.utc) + timedelta(minutes=30)).isoformat()
    end_iso = (datetime.now(timezone.utc) + timedelta(minutes=90)).isoformat()
    avail_res = client.get(
        f"/api/slots/{slot_id}/availability",
        params={"start_time": start_iso, "end_time": end_iso},
        headers=cust_h,
    )
    assert avail_res.status_code == 200
    assert avail_res.json()["is_available_for_interval"] is False
    assert avail_res.json()["physical_status"] == PhysicalStatus.UNKNOWN.value

    book_res = client.post(
        "/api/reservations",
        json={"slot_id": slot_id, "mall_id": 1, "floor_id": floor_id, "duration_hours": 1, "vehicle_id": hardening_env["cust1_vehicle_id"]},
        headers=cust_h,
    )
    assert book_res.status_code == 409
    assert "UNKNOWN" in book_res.json()["detail"].upper()

    # Re-verify H9-02 as AVAILABLE and confirm background reaper ALSO persists UNKNOWN on expiry
    assert client.put(
        f"/api/admin/slots/{slot_id}/status",
        params={"status_in": "AVAILABLE", "mall_id": 1, "floor_id": floor_id, "reason": "Reaper expiry test"},
        headers=admin_h,
    ).status_code == 200
    with Session() as db:
        prior_logs = db.query(OccupancyLog).filter(OccupancyLog.slot_id == slot_id).order_by(OccupancyLog.id.asc()).all()
        for idx, plog in enumerate(prior_logs):
            # Preserve chronological ordering while placing all prior logs past the TTL window
            plog.triggered_at = (expired_ts - timedelta(seconds=(len(prior_logs) - idx) * 5)).replace(tzinfo=None)
        s = db.query(ParkingSlot).filter(ParkingSlot.id == slot_id).first()
        s.last_status_change = expired_ts.replace(tzinfo=None)
        db.commit()
    with Session() as db:
        reap_res = reap_camera_heartbeats(db)
        s = db.query(ParkingSlot).filter(ParkingSlot.id == slot_id).first()
        cams_dbg = [(c.camera_code, c.status, str(c.last_heartbeat)) for c in db.query(Camera).filter(Camera.floor_id == floor_id).all()]
        logs_dbg = [(l.id, l.detection_source, str(l.triggered_at)) for l in db.query(OccupancyLog).filter(OccupancyLog.slot_id == slot_id).all()]
        assert any(item["slot_code"] == "H9-02" for item in reap_res["expired_manual_verifications"]), (
            f"reap_res={reap_res}, slot_status={s.physical_status}, cams={cams_dbg}, logs={logs_dbg}"
        )
        assert s.physical_status == PhysicalStatus.UNKNOWN.value


def test_03_historical_replay_isolation_across_seeks_overrides_and_restart(hardening_env):
    """Section 3: Historical video replay never mutates production PhysicalStatus across seeks or overrides."""
    client = hardening_env["client"]
    admin_h = hardening_env["admin_headers"]
    floor_id = hardening_env["floor_id"]
    job_id = hardening_env["disc_job_id"]
    Session = hardening_env["Session"]
    slot_h9_01_id = hardening_env["slots_by_code"]["H9-01"]["id"]

    # Set H9-01 to AVAILABLE via admin manual verification before replay
    ver = client.put(
        f"/api/admin/slots/{slot_h9_01_id}/status",
        params={"status_in": "AVAILABLE", "mall_id": 1, "floor_id": floor_id, "reason": "Pre-replay baseline"},
        headers=admin_h,
    )
    assert ver.status_code == 200

    with Session() as db:
        before_statuses = {
            s.slot_code: s.physical_status
            for s in db.query(ParkingSlot).filter(ParkingSlot.floor_id == floor_id).all()
        }
        before_occ_count = db.query(OccupancyLog).count()

    start_res = client.post(
        f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay",
        json={"processing_fps": 6.0},
        headers=admin_h,
    )
    assert start_res.status_code == 202, start_res.text
    replay_id = start_res.json()["replay_id"]
    assert start_res.json()["source_type"] == "UPLOADED_VIDEO_REPLAY"

    deadline = time.time() + 30.0
    st = None
    while time.time() < deadline:
        r = client.get(
            f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}",
            headers=admin_h,
        )
        assert r.status_code == 200
        st = r.json()
        if st["status"] in ("READY", "FAILED"):
            break
        time.sleep(0.1)
    assert st is not None and st["status"] == "READY", st

    # Exercise forward and backward timestamp seeks cleanly without mutating live slots
    tl_res = client.get(
        f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}/timeline",
        headers=admin_h,
    )
    assert tl_res.status_code == 200, tl_res.text
    assert tl_res.json()["source_type"] == "UPLOADED_VIDEO_REPLAY"
    assert tl_res.json()["is_production_mapping"] is False

    for seek_ts in (1.0, 0.05, 0.5):
        snap_res = client.get(
            f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}/snapshot",
            params={"timestamp_seconds": seek_ts},
            headers=admin_h,
        )
        assert snap_res.status_code == 200, snap_res.text
        assert "states" in snap_res.json()

    # Simulate service re-instantiation (restart isolation check)
    restarted_replay_svc = OccupancyReplayService()
    try:
        reloaded_replay = restarted_replay_svc.get_replay_job(
            job_id,
            replay_id,
            owner_admin_id=hardening_env["admin_user_id"],
            discovery_svc=hardening_env["disc_svc"],
        )
        assert reloaded_replay["status"] == "READY"
    finally:
        restarted_replay_svc.shutdown(wait=True)

    # Assert zero mutation to production slots or occupancy logs
    with Session() as db:
        after_statuses = {
            s.slot_code: s.physical_status
            for s in db.query(ParkingSlot).filter(ParkingSlot.floor_id == floor_id).all()
        }
        after_occ_count = db.query(OccupancyLog).count()
    assert after_statuses == before_statuses
    assert after_occ_count == before_occ_count


def test_04_camera_offline_protection_and_recovery_lifecycle(hardening_env):
    """Section 4: Camera OFFLINE marks unreserved/non-maintenance bays UNKNOWN and protects reservations."""
    client = hardening_env["client"]
    admin_h = hardening_env["admin_headers"]
    cust_h = hardening_env["cust1_headers"]
    ai_h = hardening_env["ai_headers"]
    floor_id = hardening_env["floor_id"]
    cam_id = hardening_env["camera_id"]
    cam_code = hardening_env["camera_code"]
    Session = hardening_env["Session"]

    s1_id = hardening_env["slots_by_code"]["H9-01"]["id"]
    s2_id = hardening_env["slots_by_code"]["H9-02"]["id"]
    s3_id = hardening_env["slots_by_code"]["H9-03"]["id"]

    # Bring camera ONLINE via PUT and send fresh AI_YOLO states to establish live monitoring
    assert client.put(f"/api/cameras/{cam_id}", json={"status": "ONLINE"}, headers=admin_h).status_code == 200
    now_iso = datetime.now(timezone.utc).isoformat()
    for code, state in (("H9-01", "AVAILABLE"), ("H9-02", "AVAILABLE")):
        ev = client.post(
            "/api/ai/occupancy-events",
            json={"camera_code": cam_code, "slot_code": code, "occupancy_state": state, "confidence": 0.94, "frame_timestamp": now_iso},
            headers=ai_h,
        )
        assert ev.status_code == 200 and ev.json()["status"] == "success", ev.text

    # Place H9-03 under MAINTENANCE and put a CONFIRMED reservation on H9-02
    assert client.put(
        f"/api/admin/slots/{s3_id}/status",
        params={"status_in": "MAINTENANCE", "mall_id": 1, "floor_id": floor_id, "reason": "Lighting repair"},
        headers=admin_h,
    ).status_code == 200

    res_h9_02 = client.post(
        "/api/reservations",
        json={"slot_id": s2_id, "mall_id": 1, "floor_id": floor_id, "duration_hours": 1, "license_plate": "KA01ADM02"},
        headers=admin_h,  # admin creates CONFIRMED reservation cleanly
    )
    assert res_h9_02.status_code == 201, res_h9_02.text
    res2_id = res_h9_02.json()["id"]

    # Take camera OFFLINE manually via PUT /api/cameras/{id}
    off_res = client.put(f"/api/cameras/{cam_id}", json={"status": "OFFLINE"}, headers=admin_h)
    assert off_res.status_code == 200
    assert off_res.json()["status"] == "OFFLINE"

    with Session() as db:
        b1 = db.query(ParkingSlot).filter(ParkingSlot.id == s1_id).first()
        b2 = db.query(ParkingSlot).filter(ParkingSlot.id == s2_id).first()
        b3 = db.query(ParkingSlot).filter(ParkingSlot.id == s3_id).first()
        r2 = db.query(Reservation).filter(Reservation.id == res2_id).first()
        assert b1.physical_status == PhysicalStatus.UNKNOWN.value  # Unreserved bay -> UNKNOWN
        assert b2.physical_status == PhysicalStatus.AVAILABLE.value  # Protected by active CONFIRMED reservation
        assert b3.physical_status == PhysicalStatus.MAINTENANCE.value  # Maintenance preserved
        assert r2.status == ReservationStatus.CONFIRMED.value  # Reservation untouched

    # Customer cannot book UNKNOWN bay H9-01
    rej = client.post(
        "/api/reservations",
        json={"slot_id": s1_id, "mall_id": 1, "floor_id": floor_id, "duration_hours": 1, "vehicle_id": hardening_env["cust1_vehicle_id"]},
        headers=cust_h,
    )
    assert rej.status_code == 409

    # Camera reconnects (ONLINE) -> bay H9-01 STILL remains UNKNOWN until fresh AI frame arrives!
    on_res = client.put(f"/api/cameras/{cam_id}", json={"status": "ONLINE"}, headers=admin_h)
    assert on_res.status_code == 200
    slots_reconnect = {
        s["slot_code"]: s for s in client.get(f"/api/floors/{floor_id}/slots", headers=cust_h).json()["slots"]
    }
    assert slots_reconnect["H9-01"]["physical_status"] == PhysicalStatus.UNKNOWN.value

    # Fresh AI detection arrives -> bay H9-01 becomes trusted AVAILABLE again
    rec_ev = client.post(
        "/api/ai/occupancy-events",
        json={"camera_code": cam_code, "slot_code": "H9-01", "occupancy_state": "AVAILABLE", "confidence": 0.96, "frame_timestamp": datetime.now(timezone.utc).isoformat()},
        headers=ai_h,
    )
    assert rec_ev.status_code == 200 and rec_ev.json()["physical_status"] == "AVAILABLE"

    # Also release admin CONFIRMED reservation cleanly so next test has clear schedule
    with Session() as db:
        r2 = db.query(Reservation).filter(Reservation.id == res2_id).first()
        r2.status = ReservationStatus.CANCELLED.value
        db.commit()


def test_05_concurrent_booking_race_intervals_cancellation_and_hold_expiry(hardening_env):
    """Section 5: Simultaneous two-customer race, overlap/back-to-back windows, cancel, hold expiry & history."""
    client = hardening_env["client"]
    floor_id = hardening_env["floor_id"]
    Session = hardening_env["Session"]
    s1_id = hardening_env["slots_by_code"]["H9-01"]["id"]

    # Ensure H9-01 has fresh AI telemetry & camera ONLINE
    base_start = (datetime.now(timezone.utc) + timedelta(hours=4)).replace(minute=0, second=0, microsecond=0)
    end_1 = base_start + timedelta(hours=2)
    overlap_start = base_start + timedelta(hours=1)
    overlap_end = base_start + timedelta(hours=3)
    adjacent_start = end_1
    adjacent_end = end_1 + timedelta(hours=2)

    # 1. Simultaneous two-customer race on exact same bay & time window
    results: List[tuple[int, dict]] = []

    def _book_as(headers, vehicle_id):
        res = client.post(
            "/api/reservations",
            json={
                "slot_id": s1_id,
                "mall_id": 1,
                "floor_id": floor_id,
                "vehicle_id": vehicle_id,
                "start_time": base_start.isoformat(),
                "end_time": end_1.isoformat(),
            },
            headers=headers,
        )
        return res.status_code, res.json()

    with ThreadPoolExecutor(max_workers=2) as pool:
        f1 = pool.submit(_book_as, hardening_env["cust1_headers"], hardening_env["cust1_vehicle_id"])
        f2 = pool.submit(_book_as, hardening_env["cust2_headers"], hardening_env["cust2_vehicle_id"])
        results = [f1.result(), f2.result()]

    codes = sorted(code for code, _ in results)
    assert codes == [201, 409], f"Expected [201, 409] under race condition, got {results}"
    winner_idx = 0 if results[0][0] == 201 else 1
    winner_body = results[winner_idx][1]
    winner_headers = hardening_env["cust1_headers"] if winner_idx == 0 else hardening_env["cust2_headers"]
    winner_id = winner_body["id"]

    # 2. Availability reflects new booking immediately
    avail_overlap = client.get(
        f"/api/slots/{s1_id}/availability",
        params={"start_time": overlap_start.isoformat(), "end_time": overlap_end.isoformat()},
        headers=hardening_env["cust1_headers"],
    )
    assert avail_overlap.status_code == 200
    assert avail_overlap.json()["is_available_for_interval"] is False

    # 3. Overlapping window booking fails with 409
    overlap_try = client.post(
        "/api/reservations",
        json={
            "slot_id": s1_id,
            "mall_id": 1,
            "floor_id": floor_id,
            "vehicle_id": hardening_env["cust2_vehicle_id"],
            "start_time": overlap_start.isoformat(),
            "end_time": overlap_end.isoformat(),
        },
        headers=hardening_env["cust2_headers"],
    )
    assert overlap_try.status_code == 409

    # 4. Back-to-back exact boundary booking (end_1 == adjacent_start) succeeds cleanly
    adj_res = client.post(
        "/api/reservations",
        json={
            "slot_id": s1_id,
            "mall_id": 1,
            "floor_id": floor_id,
            "vehicle_id": hardening_env["cust2_vehicle_id"],
            "start_time": adjacent_start.isoformat(),
            "end_time": adjacent_end.isoformat(),
        },
        headers=hardening_env["cust2_headers"],
    )
    assert adj_res.status_code == 201, adj_res.text

    # 5. Booking history matches server state
    hist = client.get("/api/reservations", headers=winner_headers)
    assert hist.status_code == 200
    assert any(r["id"] == winner_id and r["status"] == "PENDING_PAYMENT" for r in hist.json())

    # 6. Cancellation frees original window immediately
    assert client.post(f"/api/reservations/{winner_id}/cancel", headers=winner_headers).status_code == 200
    rebook = client.post(
        "/api/reservations",
        json={
            "slot_id": s1_id,
            "mall_id": 1,
            "floor_id": floor_id,
            "vehicle_id": hardening_env["cust1_vehicle_id"],
            "start_time": base_start.isoformat(),
            "end_time": end_1.isoformat(),
        },
        headers=hardening_env["cust1_headers"],
    )
    assert rebook.status_code == 201
    hold_id = rebook.json()["id"]

    # 7. PENDING_PAYMENT hold expiration releases the window automatically
    expired_created = datetime.now(timezone.utc) - timedelta(minutes=settings.RESERVATION_PAYMENT_WINDOW_MINUTES + 2)
    with Session() as db:
        r_hold = db.query(Reservation).filter(Reservation.id == hold_id).first()
        r_hold.created_at = expired_created.replace(tzinfo=None)
        db.commit()

    avail_after_expiry = client.get(
        f"/api/slots/{s1_id}/availability",
        params={"start_time": base_start.isoformat(), "end_time": end_1.isoformat()},
        headers=hardening_env["cust2_headers"],
    )
    assert avail_after_expiry.status_code == 200
    assert avail_after_expiry.json()["is_available_for_interval"] is True

    # Re-booking same window now succeeds for customer 2
    after_hold_book = client.post(
        "/api/reservations",
        json={
            "slot_id": s1_id,
            "mall_id": 1,
            "floor_id": floor_id,
            "vehicle_id": hardening_env["cust2_vehicle_id"],
            "start_time": base_start.isoformat(),
            "end_time": end_1.isoformat(),
        },
        headers=hardening_env["cust2_headers"],
    )
    assert after_hold_book.status_code == 201


def test_06_checkout_never_writes_reserved_physical_status(hardening_env):
    """Checkout reconciliation must never write invalid RESERVED string into physical_status."""
    client = hardening_env["client"]
    cust1_h = hardening_env["cust1_headers"]
    floor_id = hardening_env["floor_id"]
    Session = hardening_env["Session"]
    s2_id = hardening_env["slots_by_code"]["H9-02"]["id"]

    # Bring H9-02 online + AVAILABLE
    assert client.put(f"/api/cameras/{hardening_env['camera_id']}", json={"status": "ONLINE"}, headers=hardening_env["admin_headers"]).status_code == 200
    client.post(
        "/api/ai/occupancy-events",
        json={
            "camera_code": hardening_env["camera_code"],
            "slot_code": "H9-02",
            "occupancy_state": "AVAILABLE",
            "confidence": 0.95,
            "frame_timestamp": datetime.now(timezone.utc).isoformat(),
        },
        headers=hardening_env["ai_headers"],
    )

    # Create active CONFIRMED reservation + ACTIVE session on H9-02 and a future reservation on H9-02
    now_utc = datetime.now(timezone.utc)
    with Session() as db:
        res1 = Reservation(
            reservation_code="RES-H9-CHK1",
            qr_token="QR-H9-CHK1",
            user_id=hardening_env["cust1_id"],
            slot_id=s2_id,
            vehicle_id=hardening_env["cust1_vehicle_id"],
            start_time=(now_utc - timedelta(minutes=30)).replace(tzinfo=None),
            end_time=(now_utc + timedelta(minutes=30)).replace(tzinfo=None),
            status=ReservationStatus.CHECKED_IN.value,
            payment_status="PAID",
            total_amount=40.0,
        )
        res_future = Reservation(
            reservation_code="RES-H9-FUT2",
            qr_token="QR-H9-FUT2",
            user_id=hardening_env["cust2_id"],
            slot_id=s2_id,
            vehicle_id=hardening_env["cust2_vehicle_id"],
            start_time=(now_utc + timedelta(hours=3)).replace(tzinfo=None),
            end_time=(now_utc + timedelta(hours=5)).replace(tzinfo=None),
            status=ReservationStatus.CONFIRMED.value,
            payment_status="PAID",
            total_amount=80.0,
        )
        db.add_all([res1, res_future])
        db.flush()
        sess = ParkingSession(
            session_code="SES-H9-CHK1",
            user_id=hardening_env["cust1_id"],
            reservation_id=res1.id,
            slot_id=s2_id,
            vehicle_id=hardening_env["cust1_vehicle_id"],
            entry_time=(now_utc - timedelta(minutes=25)).replace(tzinfo=None),
            scheduled_end_time=(now_utc + timedelta(minutes=30)).replace(tzinfo=None),
            status=SessionStatus.ACTIVE.value,
        )
        db.add(sess)
        slot = db.query(ParkingSlot).filter(ParkingSlot.id == s2_id).first()
        slot.physical_status = PhysicalStatus.AVAILABLE.value
        db.commit()
        sess_id = sess.id

    chk = client.post("/api/parking/check-out", json={"session_id": sess_id}, headers=cust1_h)
    assert chk.status_code == 200, chk.text

    with Session() as db:
        slot = db.query(ParkingSlot).filter(ParkingSlot.id == s2_id).first()
        assert slot.physical_status == PhysicalStatus.AVAILABLE.value
        assert slot.physical_status != "RESERVED"
