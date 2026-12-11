"""
Repeatable Multi-Video Compatibility & Failure Matrix Test Suite.

Tests offline video ingestion, normalization, suitability detection, AI parking bay
discovery, manual assisted mapping, chunked resumable upload/retry/cancellation,
replay isolation, and safe inventory publication across diverse real and synthetic
parking video characteristics.

Strictly isolated from `parksmart.db` and production media.
"""
import hashlib
import os
import struct
import time
from typing import List, Tuple

import cv2
import numpy as np
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, event
from sqlalchemy.orm import sessionmaker

import backend.app.database.session as db_session_module
import backend.app.services.scheduler_service as scheduler_service_module
from ai.evaluation.occupancy_replay import run_occupancy_replay
from ai.evaluation.space_discovery import (
    DiscoveryConfig,
    STATUS_NEEDS_REVIEW,
    STATUS_REJECTED,
    discover_parking_spaces_from_video,
)
from ai.evaluation.video_replay import _parse_isobmff_rotation_degrees, probe_video
from backend.app.database.session import get_db
from backend.app.main import app
from backend.app.models.entities import (
    Camera,
    Floor,
    ParkingSlot,
    PhysicalStatus,
    User,
    UserRole,
    Vehicle,
)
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


def _sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        while True:
            b = fh.read(65536)
            if not b:
                break
            h.update(b)
    return h.hexdigest().upper()


def _make_parking_lot_frame(
    width: int,
    height: int,
    *,
    perpendicular: bool = False,
    bg_luma: int = 72,
    line_luma: int = 242,
    shadow_half: bool = False,
    glare_patch: bool = False,
    blur_ksize: int = 0,
    occluded_mid: bool = False,
    x_shift: int = 0,
    y_shift: int = 0,
    car_x: int = -1,
) -> np.ndarray:
    frame = np.full((height, width, 3), bg_luma, dtype=np.uint8)
    y_top = int(round(height * 0.25)) + y_shift
    y_bot = int(round(height * 0.68)) + y_shift
    x_left = int(round(width * 0.08)) + x_shift
    x_right = int(round(width * 0.92)) + x_shift
    thick = max(2, int(round(min(width, height) / 95.0)))

    cv2.line(frame, (x_left, y_top), (x_right, y_top), (line_luma, line_luma, line_luma), thick)
    skew = 0 if perpendicular else int(round((y_bot - y_top) * 0.26))
    cv2.line(frame, (x_left + skew, y_bot), (x_right + skew, y_bot), (line_luma, line_luma, line_luma), thick)

    div_xs = np.linspace(width * 0.14, width * 0.84, 5)
    for idx, x0 in enumerate(div_xs):
        if occluded_mid and idx == 2:
            # Simulates an intermediate painted divider occluded by cargo/car
            continue
        xi = int(round(x0)) + x_shift
        cv2.line(frame, (xi, y_top), (xi + skew, y_bot), (line_luma, line_luma, line_luma), thick)

    if occluded_mid:
        cx = int(round(div_xs[2])) + x_shift
        cv2.rectangle(
            frame,
            (cx - thick * 4, y_top + thick * 2),
            (cx + thick * 4, y_bot - thick * 2),
            (35, 35, 190),
            -1,
        )

    if car_x >= 0:
        cw = max(18, int(round(width * 0.09)))
        ch = max(12, int(round(height * 0.08)))
        cy = int(round(height * 0.82))
        cv2.rectangle(frame, (car_x, cy), (car_x + cw, cy + ch), (210, 210, 210), -1)

    if shadow_half:
        frame[:, width // 2 :] = np.clip(frame[:, width // 2 :].astype(np.int16) - 65, 8, 255).astype(np.uint8)
        frame[:, : width // 2] = np.clip(frame[:, : width // 2].astype(np.int16) + 45, 0, 255).astype(np.uint8)

    if glare_patch:
        cv2.rectangle(frame, (int(width * 0.05), int(height * 0.05)), (int(width * 0.95), int(height * 0.92)), (252, 252, 252), -1)

    if blur_ksize >= 3:
        frame = cv2.GaussianBlur(frame, (blur_ksize | 1, blur_ksize | 1), 0)

    return frame


def _write_video_file(
    out_path: str,
    frames: List[np.ndarray],
    *,
    fps: float = 10.0,
    fourcc_str: str = "mp4v",
) -> str:
    h, w = frames[0].shape[:2]
    fourcc = cv2.VideoWriter_fourcc(*fourcc_str)
    writer = cv2.VideoWriter(out_path, fourcc, fps, (w, h))
    assert writer.isOpened(), f"VideoWriter failed for {out_path} ({fourcc_str})"
    try:
        for f in frames:
            writer.write(f)
    finally:
        writer.release()
    return out_path


def _inject_tkhd_90deg_rotation(mp4_path: str) -> None:
    """
    Patch an MP4's video `tkhd` atom rotation matrix to 90 degrees clockwise
    (`a=0, b=+1, c=-1, d=0` in 16.16 fixed-point) for ISO-BMFF orientation verification.
    """
    data = bytearray(open(mp4_path, "rb").read())
    rot_90_matrix = struct.pack(">9i", 0, 65536, 0, -65536, 0, 0, 0, 0, 1073741824)
    idx = 0
    patched = False
    while idx < len(data) - 80:
        pos = data.find(b"tkhd", idx)
        if pos == -1:
            break
        version = data[pos + 4]
        matrix_off = pos + 4 + (52 if version == 1 else 40)
        if matrix_off + 36 <= len(data):
            data[matrix_off : matrix_off + 36] = rot_90_matrix
            patched = True
        idx = pos + 4
    assert patched, "Failed to locate tkhd matrix in synthetic MP4"
    with open(mp4_path, "wb") as fh:
        fh.write(data)


# ===========================================================================
# Part A: Direct Multi-Video Compatibility & Suitability Matrix Tests
# ===========================================================================


class TestVideoCompatibilityMatrix:
    @pytest.mark.parametrize(
        "filename,fourcc,w,h,perpendicular",
        [
            ("landscape_standard.mp4", "mp4v", 640, 360, False),
            ("landscape_perpendicular.mp4", "mp4v", 640, 360, True),
            ("portrait_mobile.mp4", "mp4v", 360, 640, True),
            ("low_res.mp4", "mp4v", 320, 240, False),
            ("full_hd_1080p.mp4", "mp4v", 1920, 1080, True),
            ("quicktime_sample.mov", "mp4v", 640, 360, False),
            ("itunes_sample.m4v", "mp4v", 640, 360, False),
            ("avi_mjpg.avi", "MJPG", 640, 360, False),
            ("avi_xvid.avi", "XVID", 640, 360, False),
            ("mkv_mjpg.mkv", "MJPG", 640, 360, False),
            ("mkv_mp4v.mkv", "mp4v", 640, 360, False),
        ],
    )
    def test_supported_containers_resolutions_orientations(
        self, tmp_path, filename, fourcc, w, h, perpendicular
    ):
        frames = [
            _make_parking_lot_frame(w, h, perpendicular=perpendicular, car_x=20 + i * 18)
            for i in range(10)
        ]
        vpath = _write_video_file(str(tmp_path / filename), frames, fps=10.0, fourcc_str=fourcc)
        props = probe_video(vpath)
        assert props.width == w
        assert props.height == h
        assert props.total_frames >= 8

        res = discover_parking_spaces_from_video(vpath, config=DiscoveryConfig(sample_count=8))
        assert not res.errors, f"Unexpected errors on {filename}: {res.errors}"
        assert res.frame_width <= 960 and res.frame_height <= 960
        assert len(res.candidates) >= 2, f"Expected >=2 bays on {filename}, got {len(res.candidates)}"
        assert res.suitability["motion_classification"] in ("STATIC", "SLIGHT_DRIFT")

    def test_4k_uhd_scaled_within_memory_bounds(self, tmp_path):
        frames = [
            _make_parking_lot_frame(3840, 2160, perpendicular=True, car_x=100 + i * 40)
            for i in range(4)
        ]
        vpath = _write_video_file(str(tmp_path / "uhd_4k.mp4"), frames, fps=10.0, fourcc_str="mp4v")
        props = probe_video(vpath)
        assert props.width == 3840 and props.height == 2160

        res = discover_parking_spaces_from_video(vpath, config=DiscoveryConfig(sample_count=4))
        assert res.frame_width == 960 and res.frame_height == 540
        assert not res.errors
        assert len(res.candidates) >= 2

    def test_tkhd_rotation_metadata_restores_portrait_orientation(self, tmp_path):
        # Write coded 640x360 with tkhd matrix rotation -> display dimensions must become 360x640
        frames = [_make_parking_lot_frame(640, 360, perpendicular=True) for _ in range(6)]
        vpath = _write_video_file(str(tmp_path / "rotated_90.mp4"), frames, fps=10.0)
        _inject_tkhd_90deg_rotation(vpath)

        assert _parse_isobmff_rotation_degrees(vpath) in (90, 270)
        props = probe_video(vpath)
        assert props.rotation_degrees in (90, 270)
        assert props.width == 360 and props.height == 640

    def test_short_clip_and_occluded_middle_divider(self, tmp_path):
        frames = [
            _make_parking_lot_frame(640, 360, occluded_mid=True)
            for _ in range(4)
        ]
        vpath = _write_video_file(str(tmp_path / "occluded_short.mp4"), frames, fps=12.0)
        res = discover_parking_spaces_from_video(vpath, config=DiscoveryConfig(sample_count=4))
        assert not res.errors
        assert len(res.candidates) >= 3
        assert any(c.status in (STATUS_NEEDS_REVIEW, STATUS_REJECTED) for c in res.candidates)

    def test_low_light_glare_and_shadow_diagnostics(self, tmp_path):
        dark_frames = [
            _make_parking_lot_frame(640, 360, bg_luma=12, line_luma=34)
            for _ in range(6)
        ]
        dark_path = _write_video_file(str(tmp_path / "dark_lot.mp4"), dark_frames, fps=10.0)
        dark_res = discover_parking_spaces_from_video(dark_path, config=DiscoveryConfig(sample_count=6))
        assert "LOW_LIGHTING" in dark_res.suitability["quality_flags"]

        glare_frames = [
            _make_parking_lot_frame(640, 360, glare_patch=True)
            for _ in range(6)
        ]
        glare_path = _write_video_file(str(tmp_path / "glare_lot.mp4"), glare_frames, fps=10.0)
        glare_res = discover_parking_spaces_from_video(glare_path, config=DiscoveryConfig(sample_count=6))
        assert "OVEREXPOSED" in glare_res.suitability["quality_flags"]

        shadow_frames = [
            _make_parking_lot_frame(640, 360, shadow_half=True)
            for _ in range(6)
        ]
        shadow_path = _write_video_file(str(tmp_path / "shadow_lot.mp4"), shadow_frames, fps=10.0)
        shadow_res = discover_parking_spaces_from_video(shadow_path, config=DiscoveryConfig(sample_count=6))
        assert "STRONG_SHADOWS" in shadow_res.suitability["quality_flags"]

    def test_moving_camera_pan_and_scene_cuts_prevent_blind_averaging(self, tmp_path):
        pan_frames = [
            _make_parking_lot_frame(640, 360, x_shift=i * 22, y_shift=i * 8)
            for i in range(8)
        ]
        pan_path = _write_video_file(str(tmp_path / "pan_camera.mp4"), pan_frames, fps=10.0)
        pan_res = discover_parking_spaces_from_video(pan_path, config=DiscoveryConfig(sample_count=8))
        assert pan_res.suitability["motion_classification"] == "MOVING_CAMERA"
        assert pan_res.requires_admin_assisted_mapping is True
        assert pan_res.sampled_frames_count <= 2

        cut_a = _make_parking_lot_frame(640, 360, bg_luma=30, line_luma=220)
        cut_b = _make_parking_lot_frame(640, 360, perpendicular=True, bg_luma=170, line_luma=250)
        cut_frames = [cut_a] * 4 + [cut_b] * 4
        cut_path = _write_video_file(str(tmp_path / "scene_cuts.mp4"), cut_frames, fps=10.0)
        cut_res = discover_parking_spaces_from_video(cut_path, config=DiscoveryConfig(sample_count=8))
        assert cut_res.suitability["scene_cuts_detected"] >= 1
        assert cut_res.suitability["motion_classification"] == "SCENE_CUTS"
        assert cut_res.requires_admin_assisted_mapping is True


# ===========================================================================
# Part B: Full End-to-End API Matrix (Chunked Upload, Retry, Manual Bays, Replay)
# ===========================================================================


class TestOfflineWorkflowApiReliability:
    @pytest.fixture(scope="class")
    @classmethod
    def api_env(cls, tmp_path_factory):
        before_db = capture_db_integrity_snapshot(ORIGINAL_DB_PATH)
        tmp_root = tmp_path_factory.mktemp("corpus_api_suite")
        isolated_db = str(tmp_root / "corpus_test.db")
        clone_sqlite_readonly(ORIGINAL_DB_PATH, isolated_db)

        engine = create_engine(f"sqlite:///{isolated_db}", connect_args={"check_same_thread": False})

        @event.listens_for(engine, "connect")
        def _pragmas(dbapi_conn, _):
            cur = dbapi_conn.cursor()
            cur.execute("PRAGMA foreign_keys=ON;")
            cur.execute("PRAGMA busy_timeout=5000;")
            cur.close()

        SessionLocalIso = sessionmaker(autocommit=False, autoflush=False, bind=engine)
        orig_sl = db_session_module.SessionLocal
        orig_eng = db_session_module.engine
        orig_sched = scheduler_service_module.SessionLocal
        db_session_module.SessionLocal = SessionLocalIso
        db_session_module.engine = engine
        scheduler_service_module.SessionLocal = SessionLocalIso

        def override_db():
            db = SessionLocalIso()
            try:
                yield db
            finally:
                db.close()

        disc_svc = SpaceDiscoveryService(storage_dir=str(tmp_root / "disc_store"), max_upload_mb=50, max_duration_seconds=120.0)
        rep_svc = OccupancyReplayService(storage_dir=str(tmp_root / "disc_store"))

        orig_disc = app.dependency_overrides.get(get_space_discovery_service)
        orig_rep = app.dependency_overrides.get(get_occupancy_replay_service)
        orig_db = app.dependency_overrides.get(get_db)

        app.dependency_overrides[get_db] = override_db
        app.dependency_overrides[get_space_discovery_service] = lambda: disc_svc
        app.dependency_overrides[get_occupancy_replay_service] = lambda: rep_svc

        client = TestClient(app)
        admin_res = client.post("/api/auth/login", json={"email": "admin@parksmart.com", "password": "admin123"})
        assert admin_res.status_code == 200
        admin_h = {"Authorization": f"Bearer {admin_res.json()['access_token']}"}

        cust_res = client.post(
            "/api/auth/register",
            json={
                "email": "corpus_cust@parksmart.com",
                "password": "Password123!",
                "full_name": "Corpus Customer",
                "phone": "+919876543211",
            },
        )
        if cust_res.status_code == 400:
            cust_res = client.post("/api/auth/login", json={"email": "corpus_cust@parksmart.com", "password": "Password123!"})
        assert cust_res.status_code in (200, 201), cust_res.text
        cust_h = {"Authorization": f"Bearer {cust_res.json()['access_token']}"}

        with SessionLocalIso() as db:
            floor = db.query(Floor).filter(Floor.mall_id == 1, Floor.floor_code == "L4").first()
            if not floor:
                floor = Floor(
                    mall_id=1,
                    name="Level 4 Corpus",
                    floor_code="L4",
                    floor_level=4,
                    total_slots=0,
                    ev_slots=0,
                    accessible_slots=0,
                    is_active=True,
                )
                db.add(floor)
                db.commit()
                db.refresh(floor)
            floor_id = floor.id
            user = db.query(User).filter(User.email == "corpus_cust@parksmart.com").first()
            veh = db.query(Vehicle).filter(Vehicle.user_id == user.id).first()
            if not veh:
                veh = Vehicle(user_id=user.id, license_plate="KA01CR9999", vehicle_type="car", make="Kia", model="EV6", is_default=True)
                db.add(veh)
                db.commit()
                db.refresh(veh)
            veh_id = veh.id

        yield {
            "client": client,
            "tmp_root": tmp_root,
            "disc_svc": disc_svc,
            "admin_h": admin_h,
            "cust_h": cust_h,
            "floor_id": floor_id,
            "veh_id": veh_id,
            "Session": SessionLocalIso,
        }

        rep_svc.shutdown(wait=True)
        disc_svc.shutdown(wait=True)
        if orig_db is not None:
            app.dependency_overrides[get_db] = orig_db
        else:
            app.dependency_overrides.pop(get_db, None)
        if orig_disc is not None:
            app.dependency_overrides[get_space_discovery_service] = orig_disc
        else:
            app.dependency_overrides.pop(get_space_discovery_service, None)
        if orig_rep is not None:
            app.dependency_overrides[get_occupancy_replay_service] = orig_rep
        else:
            app.dependency_overrides.pop(get_occupancy_replay_service, None)
        db_session_module.SessionLocal = orig_sl
        db_session_module.engine = orig_eng
        scheduler_service_module.SessionLocal = orig_sched
        engine.dispose()
        verify_db_integrity_unchanged(before_db, ORIGINAL_DB_PATH)

    def test_01_chunked_resumable_upload_retry_cancel_and_dedup(self, api_env):
        client = api_env["client"]
        admin_h = api_env["admin_h"]
        tmp_root = api_env["tmp_root"]
        floor_id = api_env["floor_id"]

        frames = [_make_parking_lot_frame(640, 360) for _ in range(6)]
        mkv_path = _write_video_file(str(tmp_root / "chunk_test.mkv"), frames, fps=10.0, fourcc_str="MJPG")
        raw = open(mkv_path, "rb").read()
        sha = _sha256_file(mkv_path)

        # Cancel mid-upload and verify chunk directory cleanup
        r_c_init = client.post(
            "/api/admin/space-discovery/upload/init",
            headers=admin_h,
            json={"filename": "cancel.mkv", "total_bytes": len(raw), "sha256": sha.lower(), "mall_id": 1, "floor_id": floor_id},
        )
        assert r_c_init.status_code == 200, r_c_init.text
        c_sid = r_c_init.json()["upload_session_id"]
        assert client.put(
            f"/api/admin/space-discovery/upload/{c_sid}/chunk",
            params={"offset": 0},
            headers=admin_h,
            content=raw[:4096],
        ).status_code == 200
        assert client.delete(f"/api/admin/space-discovery/upload/{c_sid}", headers=admin_h).status_code == 200
        chunk_root = api_env["disc_svc"]._chunk_uploads_root()
        assert c_sid not in os.listdir(chunk_root)

        # Full chunked upload with an idempotent retry of chunk 0 and SHA-256 verification
        init_res = client.post(
            "/api/admin/space-discovery/upload/init",
            headers=admin_h,
            json={
                "filename": "chunk_test.mkv",
                "total_bytes": len(raw),
                "sha256": sha.lower(),
                "mall_id": 1,
                "floor_id": floor_id,
            },
        )
        assert init_res.status_code == 200, init_res.text
        sid = init_res.json()["upload_session_id"]
        half = len(raw) // 2
        assert client.put(
            f"/api/admin/space-discovery/upload/{sid}/chunk",
            params={"offset": 0},
            headers=admin_h,
            content=raw[:half],
        ).status_code == 200
        # Retry same offset -> idempotent
        assert client.put(
            f"/api/admin/space-discovery/upload/{sid}/chunk",
            params={"offset": 0},
            headers=admin_h,
            content=raw[:half],
        ).status_code == 200
        assert client.put(
            f"/api/admin/space-discovery/upload/{sid}/chunk",
            params={"offset": half},
            headers=admin_h,
            content=raw[half:],
        ).status_code == 200

        comp_res = client.post(
            f"/api/admin/space-discovery/upload/{sid}/complete",
            headers=admin_h,
            json={"sha256": sha.lower(), "allow_duplicate": False},
        )
        assert comp_res.status_code == 201, comp_res.text
        body = comp_res.json()
        assert body["video"]["format"] == "MKV"
        assert "thumbnail" in body["artifact_urls"]
        assert client.get(body["artifact_urls"]["thumbnail"], headers=admin_h).status_code == 200

        # Duplicate SHA-256 init reuses active job safely
        dup_res = client.post(
            "/api/admin/space-discovery/upload/init",
            headers=admin_h,
            json={
                "filename": "chunk_test.mkv",
                "total_bytes": len(raw),
                "sha256": sha.lower(),
                "mall_id": 1,
                "floor_id": floor_id,
            },
        )
        assert dup_res.status_code == 200
        assert dup_res.json()["duplicate_reused"] is True
        assert dup_res.json()["job"]["job_id"] == body["job_id"]

    def test_02_blank_video_manual_mapping_replay_frame_and_publish_protection(self, api_env):
        client = api_env["client"]
        admin_h = api_env["admin_h"]
        cust_h = api_env["cust_h"]
        tmp_root = api_env["tmp_root"]
        floor_id = api_env["floor_id"]

        # Blank gray video (no painted parking lines at all)
        blank_frames = [np.full((360, 640, 3), 75, dtype=np.uint8) for _ in range(6)]
        blank_path = _write_video_file(str(tmp_root / "blank_asphalt.mp4"), blank_frames, fps=10.0)
        with open(blank_path, "rb") as fh:
            up = client.post(
                "/api/admin/space-discovery/upload",
                headers=admin_h,
                data={"mall_id": "1", "floor_id": str(floor_id)},
                files={"file": ("blank_asphalt.mp4", fh, "video/mp4")},
            )
        assert up.status_code == 201
        job_id = up.json()["job_id"]

        assert client.post(f"/api/admin/space-discovery/jobs/{job_id}/analyze", headers=admin_h, json={}).status_code == 202
        api_env["disc_svc"].wait_for_job(job_id, timeout=15.0)

        job = client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=admin_h).json()
        assert job["status"] == "REVIEW_REQUIRED"
        assert job["requires_admin_assisted_mapping"] is True
        assert job["candidates"] == []

        # Representative frame extraction endpoint works cleanly
        frame_res = client.get(f"/api/admin/space-discovery/jobs/{job_id}/frame?timestamp_seconds=0.3", headers=admin_h)
        assert frame_res.status_code == 200
        assert frame_res.headers["content-type"].startswith("image/jpeg")

        # Cancel & Retry check on another short job? Also verify Save Draft with ONLY manual_bays
        poly_a = [[0.10, 0.25], [0.30, 0.25], [0.30, 0.65], [0.10, 0.65]]
        poly_b = [[0.40, 0.25], [0.60, 0.25], [0.60, 0.65], [0.40, 0.65]]
        draft_res = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/draft",
            headers=admin_h,
            json={
                "mall_id": 1,
                "floor_id": floor_id,
                "decisions": [],
                "manual_bays": [
                    {"candidate_id": "MAN-001", "polygon_norm": poly_a, "slot_code": "M4-01", "bay_type": "ev"},
                    {"candidate_id": "MAN-002", "polygon_norm": poly_b, "slot_code": "M4-02", "bay_type": "accessible"},
                ],
            },
        )
        assert draft_res.status_code == 200, draft_res.text
        assert len(draft_res.json()["approved_bays"]) == 2
        assert draft_res.json()["summary_counts"]["manual_added_count"] == 2

        # Offline YOLO replay accepts MANUAL_ADDED bays without modifying production inventory
        rep_start = client.post(f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay", headers=admin_h, json={})
        assert rep_start.status_code in (200, 202), rep_start.text
        rid = rep_start.json()["replay_id"]
        for _ in range(120):
            rst = client.get(f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{rid}", headers=admin_h).json()
            if rst["status"] in ("READY", "FAILED"):
                break
            time.sleep(0.25)
        assert rst["status"] == "READY"
        assert rst["approved_spaces_count"] == 2

        # Approve -> Publish -> Customer inventory shows M4-01 & M4-02 as UNKNOWN
        assert client.post(f"/api/admin/space-discovery/jobs/{job_id}/approve", headers=admin_h, json={"mall_id": 1, "floor_id": floor_id}).status_code == 200
        pub = client.post(f"/api/admin/space-discovery/jobs/{job_id}/publish", headers=admin_h, json={"mall_id": 1, "floor_id": floor_id})
        assert pub.status_code == 200, pub.text
        slot_ids = {s["slot_code"]: s["id"] for s in pub.json()["slots"]}
        assert set(slot_ids.keys()) == {"M4-01", "M4-02"}

        # Admin verifies M4-01 AVAILABLE and customer creates reservation -> protects M4-01 against removal!
        assert client.put(f"/api/admin/slots/{slot_ids['M4-01']}/status", headers=admin_h, params={"status_in": "AVAILABLE"}).status_code == 200
        from datetime import datetime, timedelta, timezone
        s_utc = (datetime.now(timezone.utc) + timedelta(hours=2)).replace(minute=0, second=0, microsecond=0)
        bk = client.post(
            "/api/reservations",
            headers=cust_h,
            json={"slot_id": slot_ids["M4-01"], "vehicle_id": api_env["veh_id"], "start_time": s_utc.isoformat(), "end_time": (s_utc + timedelta(hours=1)).isoformat()},
        )
        assert bk.status_code in (200, 201), bk.text

        # Now try re-saving draft removing M4-01, approving, and publishing -> MUST fail 409 Conflict!
        client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/draft",
            headers=admin_h,
            json={
                "mall_id": 1,
                "floor_id": floor_id,
                "decisions": [],
                "manual_bays": [
                    {"candidate_id": "MAN-002", "polygon_norm": poly_b, "slot_code": "M4-02", "bay_type": "accessible"},
                ],
            },
        )
        assert client.post(f"/api/admin/space-discovery/jobs/{job_id}/approve", headers=admin_h, json={"mall_id": 1, "floor_id": floor_id}).status_code == 200
        blocked_pub = client.post(f"/api/admin/space-discovery/jobs/{job_id}/publish", headers=admin_h, json={"mall_id": 1, "floor_id": floor_id})
        assert blocked_pub.status_code == 409
        assert "M4-01" in blocked_pub.text

    def test_03_retry_endpoint_recovers_cancelled_or_failed_job(self, api_env):
        client = api_env["client"]
        admin_h = api_env["admin_h"]
        tmp_root = api_env["tmp_root"]
        floor_id = api_env["floor_id"]

        frames = [_make_parking_lot_frame(640, 360) for _ in range(6)]
        mp4_path = _write_video_file(str(tmp_root / "retry_lot.mp4"), frames, fps=10.0)
        with open(mp4_path, "rb") as fh:
            up = client.post(
                "/api/admin/space-discovery/upload",
                headers=admin_h,
                data={"mall_id": "1", "floor_id": str(floor_id)},
                files={"file": ("retry_lot.mp4", fh, "video/mp4")},
            )
        assert up.status_code == 201
        job_id = up.json()["job_id"]

        assert client.post(f"/api/admin/space-discovery/jobs/{job_id}/cancel", headers=admin_h).status_code == 200
        assert client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=admin_h).json()["status"] == "CANCELLED"

        retried = client.post(f"/api/admin/space-discovery/jobs/{job_id}/retry", headers=admin_h, json={})
        assert retried.status_code == 202, retried.text
        api_env["disc_svc"].wait_for_job(job_id, timeout=15.0)
        final_job = client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=admin_h).json()
        assert final_job["status"] == "REVIEW_REQUIRED"
        assert len(final_job["candidates"]) >= 2

    def test_04_moving_camera_abstains_cleanly_and_enters_manual_review(self, api_env):
        client = api_env["client"]
        admin_h = api_env["admin_h"]
        tmp_root = api_env["tmp_root"]
        floor_id = api_env["floor_id"]

        pan_frames = [
            _make_parking_lot_frame(640, 360, x_shift=i * 22, y_shift=i * 8)
            for i in range(8)
        ]
        pan_mp4 = _write_video_file(str(tmp_root / "moving_pan_api.mp4"), pan_frames, fps=10.0)
        with open(pan_mp4, "rb") as fh:
            up = client.post(
                "/api/admin/space-discovery/upload",
                headers=admin_h,
                data={"mall_id": "1", "floor_id": str(floor_id)},
                files={"file": ("moving_pan_api.mp4", fh, "video/mp4")},
            )
        assert up.status_code == 201, up.text
        job_id = up.json()["job_id"]

        an = client.post(f"/api/admin/space-discovery/jobs/{job_id}/analyze", headers=admin_h, json={"sample_frames": 8})
        assert an.status_code in (200, 202), an.text
        api_env["disc_svc"].wait_for_job(job_id, timeout=15.0)
        job = client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=admin_h).json()
        assert job["status"] == "REVIEW_REQUIRED"
        assert job["requires_admin_assisted_mapping"] is True
        assert job["candidates"] == []

