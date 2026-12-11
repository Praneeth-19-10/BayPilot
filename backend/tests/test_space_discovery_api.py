"""
Isolated backend integration & security test suite for Admin Video Upload &
AI Parking-Space Discovery workflow.

Uses an isolated clone of parksmart.db and isolated scratch storage directories.
Verifies byte-for-byte preservation of both `parksmart.db` and the reference video,
plus zero side effects to production parking slots, camera mappings, cameras,
Reservation #27, or ParkingSession #20.
"""
import hashlib
import os
import threading
import time
from typing import Tuple

import cv2
import numpy as np
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, event
from sqlalchemy.orm import Session, sessionmaker

import backend.app.database.session as db_session_module
import backend.app.services.scheduler_service as scheduler_service_module
from ai.evaluation.space_discovery import discover_parking_spaces_from_video
from backend.app.core.security import get_password_hash
from backend.app.database.session import get_db
from backend.app.main import app
from backend.app.models.entities import (
    Camera,
    CameraSlotMapping,
    Floor,
    Mall,
    ParkingSession,
    ParkingSlot,
    Reservation,
    User,
    UserRole,
)
from backend.app.services.space_discovery_service import (
    SpaceDiscoveryService,
    get_space_discovery_service,
    resolve_safe_storage_path,
)
from backend.tests.conftest import (
    ORIGINAL_DB_PATH,
    capture_db_integrity_snapshot,
    clone_sqlite_readonly,
    verify_db_integrity_unchanged,
)

REAL_VIDEO_PATH = os.path.join(
    os.path.dirname(__file__),
    "..",
    "..",
    "ai",
    "evaluation",
    "footage",
    "WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4",
)
REAL_VIDEO_PATH = os.path.abspath(REAL_VIDEO_PATH)
EXPECTED_VIDEO_SHA256 = "0883AF4E704C19F2507EDC37F000B9D32F61DAB7B1702668D821AE172F175375"


def _sha256(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest().upper()


def _create_synthetic_video(
    out_path: str,
    *,
    ext: str = "mp4",
    width: int = 320,
    height: int = 200,
    fps: float = 10.0,
    num_frames: int = 12,
) -> str:
    fourcc_map = {
        "mp4": "mp4v",
        "avi": "MJPG",
        "mov": "mp4v",
    }
    fourcc = cv2.VideoWriter_fourcc(*fourcc_map[ext])
    writer = cv2.VideoWriter(out_path, fourcc, fps, (width, height))
    if not writer.isOpened():
        raise RuntimeError(f"OpenCV VideoWriter could not open {out_path}")
    try:
        for idx in range(num_frames):
            frame = np.full((height, width, 3), 70, dtype=np.uint8)
            # Draw diagonal painted white parking lines + horizontal spine so real discovery works
            cv2.line(frame, (30, 50), (290, 50), (245, 245, 245), 3)
            cv2.line(frame, (55, 135), (315, 135), (245, 245, 245), 3)
            for x0 in (40, 100, 160, 220):
                cv2.line(frame, (x0, 50), (x0 + 35, 135), (245, 245, 245), 3)
            # Moving highlight blob in bottom aisle
            mx = 30 + (idx * 15) % 220
            cv2.rectangle(frame, (mx, 155), (mx + 25, 175), (220, 220, 220), -1)
            writer.write(frame)
    finally:
        writer.release()
    return out_path


class TestSpaceDiscoveryAdminWorkflow:
    @pytest.fixture(scope="class")
    @classmethod
    def isolated_env(cls, tmp_path_factory):
        before_db = capture_db_integrity_snapshot(ORIGINAL_DB_PATH)
        before_vid_sha = _sha256(REAL_VIDEO_PATH)
        assert before_vid_sha == EXPECTED_VIDEO_SHA256

        tmp_root = tmp_path_factory.mktemp("disc_api_suite")
        isolated_db_path = str(tmp_root / "isolated_discovery.db")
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

        # Create a secondary admin user in the isolated DB for cross-admin ownership checks
        with IsolatedSession() as seed_db:
            second_admin = seed_db.query(User).filter(User.email == "admin2@parksmart.com").first()
            if not second_admin:
                second_admin = User(
                    email="admin2@parksmart.com",
                    hashed_password=get_password_hash("admin2pass123"),
                    full_name="Secondary Facility Admin",
                    role=UserRole.ADMIN.value,
                )
                seed_db.add(second_admin)
                seed_db.commit()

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

        # Tokens
        admin1_res = client.post("/api/auth/login", json={"email": "admin@parksmart.com", "password": "admin123"})
        assert admin1_res.status_code == 200
        admin1_headers = {"Authorization": f"Bearer {admin1_res.json()['access_token']}"}

        admin2_res = client.post("/api/auth/login", json={"email": "admin2@parksmart.com", "password": "admin2pass123"})
        assert admin2_res.status_code == 200
        admin2_headers = {"Authorization": f"Bearer {admin2_res.json()['access_token']}"}

        cust_res = client.post("/api/auth/login", json={"email": "demo@parksmart.com", "password": "password123"})
        assert cust_res.status_code == 200
        cust_headers = {"Authorization": f"Bearer {cust_res.json()['access_token']}"}

        # Lookup initial baseline table counts inside isolated DB
        with IsolatedSession() as chk_db:
            baseline_counts = {
                "slots": chk_db.query(ParkingSlot).count(),
                "mappings": chk_db.query(CameraSlotMapping).count(),
                "cameras": [(c.id, c.camera_code, c.status) for c in chk_db.query(Camera).order_by(Camera.id).all()],
                "mall_1": chk_db.query(Mall).filter(Mall.is_active == True).first().id,
                "floor_1": chk_db.query(Floor).filter(Floor.is_active == True).first().id,
            }

        try:
            yield {
                "client": client,
                "svc": svc,
                "storage_dir": storage_dir,
                "tmp_root": tmp_root,
                "IsolatedSession": IsolatedSession,
                "admin1_headers": admin1_headers,
                "admin2_headers": admin2_headers,
                "cust_headers": cust_headers,
                "baseline_counts": baseline_counts,
            }
        finally:
            svc.shutdown(wait=True)
            db_session_module.SessionLocal = orig_session_local
            db_session_module.engine = orig_engine
            scheduler_service_module.SessionLocal = orig_scheduler_sl
            if orig_db_override is not None:
                app.dependency_overrides[get_db] = orig_db_override
            else:
                app.dependency_overrides.pop(get_db, None)
            if orig_svc_override is not None:
                app.dependency_overrides[get_space_discovery_service] = orig_svc_override
            else:
                app.dependency_overrides.pop(get_space_discovery_service, None)
            test_engine.dispose()
            assert _sha256(REAL_VIDEO_PATH) == before_vid_sha
            verify_db_integrity_unchanged(before_db, ORIGINAL_DB_PATH)

    def _upload_file(self, client: TestClient, headers: dict, file_path: str, filename: str, data=None, mime="video/mp4"):
        with open(file_path, "rb") as fh:
            return client.post(
                "/api/admin/space-discovery/upload",
                headers=headers,
                files={"file": (filename, fh, mime)},
                data=data or {},
            )

    def test_01_authorized_admin_uploads_valid_real_video_and_streams(self, isolated_env):
        client = isolated_env["client"]
        headers = isolated_env["admin1_headers"]

        res = self._upload_file(
            client,
            headers,
            REAL_VIDEO_PATH,
            "WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4",
            data={"mall_id": str(isolated_env["baseline_counts"]["mall_1"]), "floor_id": str(isolated_env["baseline_counts"]["floor_1"])},
        )
        assert res.status_code == 201, res.text
        body = res.json()
        assert body["job_id"].startswith("disc-")
        assert body["status"] == "UPLOADED"
        assert body["video"]["width"] == 546
        assert body["video"]["height"] == 360
        assert body["video"]["sha256"] == EXPECTED_VIDEO_SHA256
        assert "C:\\" not in str(body)
        assert "storage" not in str(body.get("video", {}))

        # Stream with HTTP Range requires admin JWT
        unauth_vid = client.get(body["video_url"])
        assert unauth_vid.status_code == 401

        range_vid = client.get(body["video_url"], headers={**headers, "Range": "bytes=0-1023"})
        assert range_vid.status_code == 206
        assert len(range_vid.content) == 1024
        assert range_vid.headers["accept-ranges"] == "bytes"
        isolated_env["real_job_id"] = body["job_id"]

    def test_02_non_admin_upload_rejected(self, isolated_env, tmp_path):
        client = isolated_env["client"]
        vid_path = _create_synthetic_video(str(tmp_path / "cust.mp4"), ext="mp4")

        res_unauth = self._upload_file(client, {}, vid_path, "cust.mp4")
        assert res_unauth.status_code == 401

        res_cust = self._upload_file(client, isolated_env["cust_headers"], vid_path, "cust.mp4")
        assert res_cust.status_code == 403

    def test_03_invalid_video_rejected(self, isolated_env, tmp_path):
        client = isolated_env["client"]
        headers = isolated_env["admin1_headers"]

        # PNG disguised as .mp4
        fake_png = tmp_path / "fake.mp4"
        fake_png.write_bytes(b"\x89PNG\r\n\x1a\n" + b"\x00" * 128)
        r1 = self._upload_file(client, headers, str(fake_png), "fake.mp4")
        assert r1.status_code == 400

        # Plain text disguised as .mp4
        fake_txt = tmp_path / "plain.mp4"
        fake_txt.write_bytes(b"hello world this is definitely not an mp4 video stream")
        r2 = self._upload_file(client, headers, str(fake_txt), "plain.mp4")
        assert r2.status_code == 400

        # Empty 0-byte .mp4
        empty = tmp_path / "empty.mp4"
        empty.write_bytes(b"")
        r3 = self._upload_file(client, headers, str(empty), "empty.mp4")
        assert r3.status_code == 400

    def test_04_unsupported_format_rejected_and_avi_supported(self, isolated_env, tmp_path):
        client = isolated_env["client"]
        headers = isolated_env["admin1_headers"]

        # Unsupported extension .flv -> 415
        flv = tmp_path / "clip.flv"
        flv.write_bytes(b"FLV\x01\x05" + b"\x00" * 64)
        r_flv = self._upload_file(client, headers, str(flv), "clip.flv", mime="video/x-flv")
        assert r_flv.status_code == 415

        # Valid MKV EBML magic with garbage stream rejected as corrupt (400)
        corrupt_mkv = tmp_path / "corrupt.mkv"
        corrupt_mkv.write_bytes(b"\x1a\x45\xdf\xa3" + b"\x00" * 64)
        r_corrupt_mkv = self._upload_file(client, headers, str(corrupt_mkv), "corrupt.mkv", mime="video/x-matroska")
        assert r_corrupt_mkv.status_code == 400

        # Valid AVI file works through actual container & decoder check
        avi_path = _create_synthetic_video(str(tmp_path / "lot_sample.avi"), ext="avi")
        r_avi = self._upload_file(client, headers, avi_path, "lot_sample.avi", mime="video/x-msvideo")
        assert r_avi.status_code == 201, r_avi.text
        assert r_avi.json()["video"]["format"] == "AVI"

        # AVI bytes spoofed with .mp4 extension rejected cleanly
        r_spoof = self._upload_file(client, headers, avi_path, "spoofed.mp4", mime="video/mp4")
        assert r_spoof.status_code == 400

    def test_05_corrupted_video_rejected(self, isolated_env, tmp_path):
        client = isolated_env["client"]
        headers = isolated_env["admin1_headers"]

        corrupt_mp4 = tmp_path / "corrupt.mp4"
        # Valid ISO-BMFF header prefix followed by corrupted random garbage
        corrupt_mp4.write_bytes(b"\x00\x00\x00\x18ftypisom\x00\x00\x02\x00isomiso2" + os.urandom(2048))
        r = self._upload_file(client, headers, str(corrupt_mp4), "corrupt.mp4")
        assert r.status_code == 400

    def test_06_file_size_limit_and_duration_limit_enforced(self, isolated_env, tmp_path):
        tiny_svc = SpaceDiscoveryService(
            storage_dir=str(tmp_path / "tiny_storage"),
            max_upload_mb=1,
            max_upload_bytes=1024,  # 1 KB strict byte limit
            max_duration_seconds=2.0,
        )
        orig = app.dependency_overrides.get(get_space_discovery_service)
        app.dependency_overrides[get_space_discovery_service] = lambda: tiny_svc
        try:
            client = isolated_env["client"]
            headers = isolated_env["admin1_headers"]

            big_mp4 = _create_synthetic_video(str(tmp_path / "too_big.mp4"), ext="mp4", num_frames=10)
            r_big = self._upload_file(client, headers, big_mp4, "too_big.mp4")
            assert r_big.status_code == 413

            # Verify no orphaned .part staging files remain
            staging_files = os.listdir(os.path.join(str(tmp_path / "tiny_storage"), "_staging"))
            assert staging_files == []

            # Now test duration limit enforcement cleanly with sufficient size limit
            short_dur_svc = SpaceDiscoveryService(
                storage_dir=str(tmp_path / "dur_storage"),
                max_upload_mb=10,
                max_duration_seconds=0.5,  # 12 frames at 10fps = 1.2s -> exceeds 0.5s
            )
            app.dependency_overrides[get_space_discovery_service] = lambda: short_dur_svc
            r_dur = self._upload_file(client, headers, big_mp4, "too_long.mp4")
            assert r_dur.status_code == 400
            assert "duration" in r_dur.json()["detail"].lower()
            short_dur_svc.shutdown(wait=True)
        finally:
            tiny_svc.shutdown(wait=True)
            app.dependency_overrides[get_space_discovery_service] = orig

    def test_07_and_08_job_status_and_real_space_discovery_execution(self, isolated_env):
        client = isolated_env["client"]
        headers = isolated_env["admin1_headers"]
        svc: SpaceDiscoveryService = isolated_env["svc"]
        job_id = isolated_env["real_job_id"]

        cfg_res = client.get("/api/admin/space-discovery/config", headers=headers)
        assert cfg_res.status_code == 200
        assert "mp4" in cfg_res.json()["allowed_extensions"]

        # Trigger background analysis
        an_res = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/analyze",
            headers=headers,
            json={"sample_count": 12},
        )
        assert an_res.status_code == 202, an_res.text
        assert an_res.json()["status"] in ("QUEUED", "ANALYZING", "REVIEW_REQUIRED")

        svc.wait_for_job(job_id, timeout=30.0)

        job_res = client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=headers)
        assert job_res.status_code == 200
        job = job_res.json()
        assert job["status"] == "REVIEW_REQUIRED"  # never COMPLETED before human review
        assert job["discovery_summary"]["total_candidates"] >= 10
        assert any(c["status"] == "PROPOSED" for c in job["candidates"])
        assert any(c["status"] == "NEEDS_REVIEW" for c in job["candidates"])
        assert "heuristic" in job["score_method"].lower()
        assert "representative_frame" in job["artifact_urls"]
        assert "consolidated_layout" in job["artifact_urls"]

        # Verify visual artifact serves cleanly at 546x360 and requires auth
        art_url = job["artifact_urls"]["consolidated_layout"]
        assert client.get(art_url).status_code == 401
        art_res = client.get(art_url, headers=headers)
        assert art_res.status_code == 200
        arr = np.frombuffer(art_res.content, dtype=np.uint8)
        img = cv2.imdecode(arr, cv2.IMREAD_COLOR)
        assert img.shape[:2] == (360, 546)

    def test_09_discovery_failure_produces_failed_and_missing_artifact_fails(self, isolated_env, tmp_path):
        def failing_runner(*_args, **_kwargs):
            raise RuntimeError("Decoder crash inside C:\\internal\\secret\\dir\\weights.bin")

        fail_svc = SpaceDiscoveryService(
            storage_dir=str(tmp_path / "fail_storage"),
            discovery_runner=failing_runner,
        )
        orig = app.dependency_overrides.get(get_space_discovery_service)
        app.dependency_overrides[get_space_discovery_service] = lambda: fail_svc
        try:
            client = isolated_env["client"]
            headers = isolated_env["admin1_headers"]
            vid_path = _create_synthetic_video(str(tmp_path / "fail_vid.mp4"), ext="mp4")
            up = self._upload_file(client, headers, vid_path, "fail_vid.mp4")
            assert up.status_code == 201
            jid = up.json()["job_id"]

            an = client.post(f"/api/admin/space-discovery/jobs/{jid}/analyze", headers=headers)
            assert an.status_code == 202
            fail_svc.wait_for_job(jid, timeout=15.0)

            res = client.get(f"/api/admin/space-discovery/jobs/{jid}", headers=headers)
            assert res.status_code == 200
            body = res.json()
            assert body["status"] == "FAILED"
            assert "C:\\internal" not in (body["error_message"] or "")

            # Saving draft on FAILED job rejected cleanly
            dres = client.post(
                f"/api/admin/space-discovery/jobs/{jid}/draft",
                headers=headers,
                json={"decisions": []},
            )
            assert dres.status_code == 409

            # Missing artifact detection on completed/review-ready job
            ok_svc = SpaceDiscoveryService(storage_dir=str(tmp_path / "missing_art_storage"))
            app.dependency_overrides[get_space_discovery_service] = lambda: ok_svc
            up2 = self._upload_file(client, headers, vid_path, "miss_art.mp4")
            jid2 = up2.json()["job_id"]
            client.post(f"/api/admin/space-discovery/jobs/{jid2}/analyze", headers=headers)
            ok_svc.wait_for_job(jid2, timeout=15.0)
            # Delete a required artifact unexpectedly from disk
            art_file = resolve_safe_storage_path(str(tmp_path / "missing_art_storage"), "jobs", jid2, "artifacts", "07_final_consolidated_layout.png")
            os.remove(art_file)
            res2 = client.get(f"/api/admin/space-discovery/jobs/{jid2}", headers=headers)
            assert res2.status_code == 200
            assert res2.json()["status"] == "FAILED"
            assert "missing" in res2.json()["error_message"].lower()
            ok_svc.shutdown(wait=True)
        finally:
            fail_svc.shutdown(wait=True)
            app.dependency_overrides[get_space_discovery_service] = orig

    def test_10_unauthorized_job_access_rejected(self, isolated_env):
        client = isolated_env["client"]
        admin2_headers = isolated_env["admin2_headers"]
        cust_headers = isolated_env["cust_headers"]
        job_id = isolated_env["real_job_id"]

        for hdr in (admin2_headers, cust_headers):
            expected = 403
            assert client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=hdr).status_code == expected
            assert client.get(f"/api/admin/space-discovery/jobs/{job_id}/video", headers=hdr).status_code == expected
            assert client.post(f"/api/admin/space-discovery/jobs/{job_id}/cancel", headers=hdr).status_code == expected
            assert client.post(
                f"/api/admin/space-discovery/jobs/{job_id}/draft",
                headers=hdr,
                json={"decisions": []},
            ).status_code == expected

        # Admin 2 list does not contain Admin 1's jobs
        list_res = client.get("/api/admin/space-discovery/jobs", headers=admin2_headers)
        assert list_res.status_code == 200
        assert all(j["job_id"] != job_id for j in list_res.json())

    def test_11_to_14_draft_validation_rejection_retrieval_and_db_isolation(self, isolated_env):
        client = isolated_env["client"]
        headers = isolated_env["admin1_headers"]
        job_id = isolated_env["real_job_id"]
        baseline = isolated_env["baseline_counts"]

        job = client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=headers).json()
        proposed = [c for c in job["candidates"] if c["status"] == "PROPOSED"]
        needs_review = [c for c in job["candidates"] if c["status"] == "NEEDS_REVIEW"]
        assert len(proposed) >= 2 and len(needs_review) >= 1

        # 12. Edited polygons undergo authoritative geometry validation (bowtie self-intersection rejected)
        bad_bowtie = [[0.2, 0.2], [0.4, 0.4], [0.4, 0.2], [0.2, 0.4]]
        v_bad = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/validate-polygon",
            headers=headers,
            json={"polygon_norm": bad_bowtie},
        )
        assert v_bad.status_code == 200
        assert v_bad.json()["valid"] is False
        assert v_bad.json()["reason"] == "SELF_INTERSECTING_POLYGON"

        # Submitting invalid edited polygon in draft returns 422
        bad_draft_res = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/draft",
            headers=headers,
            json={
                "decisions": [
                    {
                        "candidate_id": needs_review[0]["candidate_id"],
                        "decision": "CORRECTED_AND_ACCEPTED",
                        "corrected_polygon_norm": bad_bowtie,
                    }
                ]
            },
        )
        assert bad_draft_res.status_code == 422

        # Valid edit + accept + reject + needs_review draft save
        orig_pts = needs_review[0]["polygon_norm"]
        valid_edited_pts = [[round(min(0.99, p[0] + 0.005), 4), round(p[1], 4)] for p in orig_pts]

        v_ok = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/validate-polygon",
            headers=headers,
            json={"polygon_norm": valid_edited_pts},
        )
        assert v_ok.status_code == 200
        assert v_ok.json()["valid"] is True

        decisions_payload = [
            {"candidate_id": proposed[0]["candidate_id"], "decision": "ACCEPTED", "note": "Clear rails"},
            {"candidate_id": proposed[1]["candidate_id"], "decision": "REJECTED", "note": "False edge"},
            {
                "candidate_id": needs_review[0]["candidate_id"],
                "decision": "CORRECTED_AND_ACCEPTED",
                "corrected_polygon_norm": valid_edited_pts,
                "note": "Shifted +0.005 X",
            },
        ]
        if len(needs_review) > 1:
            decisions_payload.append({
                "candidate_id": needs_review[1]["candidate_id"],
                "decision": "NEEDS_REVIEW",
                "note": "Check shadow angle on site",
            })

        draft_res = client.post(
            f"/api/admin/space-discovery/jobs/{job_id}/draft",
            headers=headers,
            json={
                "mall_id": baseline["mall_1"],
                "floor_id": baseline["floor_1"],
                "decisions": decisions_payload,
                "notes": "Initial offline review draft",
            },
        )
        assert draft_res.status_code == 200, draft_res.text
        draft = draft_res.json()
        assert draft["is_production_mapping"] is False
        assert draft["creates_production_slots"] is False
        assert draft["source_video_sha256"] == EXPECTED_VIDEO_SHA256
        assert draft["frame_dimensions"] == {"width": 546, "height": 360}
        assert draft["reviewer"]["email"] == "admin@parksmart.com"

        # 13. Only ACCEPTED + CORRECTED_AND_ACCEPTED get temporary DRAFT-A* IDs; REJECTED excluded
        approved_cids = {b["candidate_id"] for b in draft["approved_bays"]}
        assert approved_cids == {proposed[0]["candidate_id"], needs_review[0]["candidate_id"]}
        assert [b["draft_slot_id"] for b in draft["approved_bays"]] == ["DRAFT-A01", "DRAFT-A02"]
        rejected_cids = {r["candidate_id"] for r in draft["rejected_entries"]}
        assert proposed[1]["candidate_id"] in rejected_cids

        # Original AI candidate geometry preserved untouched
        updated_job = client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=headers).json()
        assert updated_job["status"] == "COMPLETED"
        orig_cand_after = next(c for c in updated_job["candidates"] if c["candidate_id"] == needs_review[0]["candidate_id"])
        assert orig_cand_after["polygon_norm"] == orig_pts

        # 14. Draft retrieval preserves admin decisions cleanly
        fetched_draft = client.get(f"/api/admin/space-discovery/jobs/{job_id}/draft", headers=headers)
        assert fetched_draft.status_code == 200
        assert fetched_draft.json() == draft

        # Production parking tables in isolated DB remain untouched
        with isolated_env["IsolatedSession"]() as chk_db:
            assert chk_db.query(ParkingSlot).count() == baseline["slots"]
            assert chk_db.query(CameraSlotMapping).count() == baseline["mappings"]
            cams_after = [(c.id, c.camera_code, c.status) for c in chk_db.query(Camera).order_by(Camera.id).all()]
            assert cams_after == baseline["cameras"]
            res27 = chk_db.query(Reservation).filter(Reservation.id == 27).first()
            sess20 = chk_db.query(ParkingSession).filter(ParkingSession.id == 20).first()
            if res27 is not None:
                assert res27.status == "CHECKED_IN"
            if sess20 is not None:
                assert sess20.status == "ACTIVE"

    def test_15_duplicate_submissions_handled_safely(self, isolated_env):
        client = isolated_env["client"]
        headers = isolated_env["admin1_headers"]
        baseline = isolated_env["baseline_counts"]

        # Same admin re-uploading exact same video for same mall/floor reuses existing active job safely
        dup_res = self._upload_file(
            client,
            headers,
            REAL_VIDEO_PATH,
            "duplicate_copy.mp4",
            data={"mall_id": str(baseline["mall_1"]), "floor_id": str(baseline["floor_1"])},
        )
        assert dup_res.status_code == 201
        assert dup_res.json()["duplicate_reused"] is True
        assert dup_res.json()["job_id"] == isolated_env["real_job_id"]

        # Duplicate /analyze call on COMPLETED/REVIEW_REQUIRED job is safely idempotent
        an_again = client.post(f"/api/admin/space-discovery/jobs/{isolated_env['real_job_id']}/analyze", headers=headers)
        assert an_again.status_code == 202
        assert an_again.json()["status"] == "COMPLETED"

    def test_16_cancellation_does_not_falsely_report_completed(self, isolated_env, tmp_path):
        started_event = threading.Event()
        release_event = threading.Event()

        def slow_runner(video_path, *, config=None, expected_sha256=None):
            started_event.set()
            release_event.wait(timeout=5.0)
            return discover_parking_spaces_from_video(video_path, config=config, expected_sha256=expected_sha256)

        cancel_svc = SpaceDiscoveryService(
            storage_dir=str(tmp_path / "cancel_storage"),
            discovery_runner=slow_runner,
        )
        orig = app.dependency_overrides.get(get_space_discovery_service)
        app.dependency_overrides[get_space_discovery_service] = lambda: cancel_svc
        try:
            client = isolated_env["client"]
            headers = isolated_env["admin1_headers"]
            vid_path = _create_synthetic_video(str(tmp_path / "cancel_vid.mp4"), ext="mp4")

            up = self._upload_file(client, headers, vid_path, "cancel_vid.mp4")
            assert up.status_code == 201
            jid = up.json()["job_id"]

            an = client.post(f"/api/admin/space-discovery/jobs/{jid}/analyze", headers=headers)
            assert an.status_code == 202
            assert started_event.wait(timeout=5.0)

            can = client.post(f"/api/admin/space-discovery/jobs/{jid}/cancel", headers=headers)
            assert can.status_code == 200
            assert can.json()["status"] == "CANCELLED"

            release_event.set()
            cancel_svc.wait_for_job(jid, timeout=10.0)

            after = client.get(f"/api/admin/space-discovery/jobs/{jid}", headers=headers)
            assert after.status_code == 200
            assert after.json()["status"] == "CANCELLED"
            assert after.json()["status"] != "COMPLETED"

            # Re-cancelling or analyzing a cancelled job returns 409 Conflict
            assert client.post(f"/api/admin/space-discovery/jobs/{jid}/cancel", headers=headers).status_code == 409
            assert client.post(f"/api/admin/space-discovery/jobs/{jid}/analyze", headers=headers).status_code == 409
        finally:
            release_event.set()
            cancel_svc.shutdown(wait=True)
            app.dependency_overrides[get_space_discovery_service] = orig

    def test_17_storage_paths_cannot_escape_configured_directory(self, isolated_env, tmp_path):
        base = str(tmp_path / "jail")
        os.makedirs(base, exist_ok=True)
        with pytest.raises(ValueError):
            resolve_safe_storage_path(base, "..", "escape.txt")
        with pytest.raises(ValueError):
            resolve_safe_storage_path(base, "sub/../../escape.txt")
        with pytest.raises(ValueError):
            resolve_safe_storage_path(base, "C:\\Windows\\System32")

        client = isolated_env["client"]
        headers = isolated_env["admin1_headers"]

        # Malicious path-traversal job ID rejected cleanly
        assert client.get("/api/admin/space-discovery/jobs/..%2F..%2Fetc", headers=headers).status_code in (400, 404)
        assert client.get(
            f"/api/admin/space-discovery/jobs/{isolated_env['real_job_id']}/artifacts/..%2Fjob.json",
            headers=headers,
        ).status_code in (400, 404)

        # Path-traversal filename on upload is sanitized strictly and stored under server job UUID
        vid_path = _create_synthetic_video(str(tmp_path / "safe.mp4"), ext="mp4")
        up = self._upload_file(client, headers, vid_path, "../../evil/..\\outside.mp4")
        assert up.status_code == 201
        job = up.json()
        assert job["video"]["original_filename"] == "outside.mp4"
        expected_disk_file = resolve_safe_storage_path(
            isolated_env["storage_dir"], "jobs", job["job_id"], "source_video.mp4"
        )
        assert os.path.isfile(expected_disk_file)

    def test_18_manual_upload_to_draft_without_ai_and_overlap_validation(self, isolated_env, tmp_path):
        client = isolated_env["client"]
        headers = isolated_env["admin1_headers"]
        vid_path = _create_synthetic_video(str(tmp_path / "manual_map.mp4"), ext="mp4")
        up = self._upload_file(client, headers, vid_path, "manual_map.mp4")
        assert up.status_code == 201, up.text
        jid = up.json()["job_id"]
        assert up.json()["status"] == "UPLOADED"

        poly1 = [[0.10, 0.20], [0.28, 0.20], [0.28, 0.55], [0.10, 0.55]]
        poly2 = [[0.34, 0.20], [0.52, 0.20], [0.52, 0.55], [0.34, 0.55]]
        poly_overlap = [[0.11, 0.21], [0.27, 0.21], [0.27, 0.54], [0.11, 0.54]]

        # Validate polygon detects overlap when other_polygons supplied
        val_res = client.post(
            f"/api/admin/space-discovery/jobs/{jid}/validate-polygon",
            headers=headers,
            json={"polygon_norm": poly_overlap, "other_polygons": [poly1]},
        )
        assert val_res.status_code == 200
        assert val_res.json()["valid"] is False
        assert "overlap" in (val_res.json()["reason"] or "").lower()

        # Severe overlap rejected with 422 on manual draft save
        bad_draft = client.post(
            f"/api/admin/space-discovery/jobs/{jid}/draft",
            headers=headers,
            json={
                "decisions": [],
                "manual_bays": [
                    {"polygon_norm": poly1, "slot_code": "A01", "bay_type": "standard"},
                    {"polygon_norm": poly_overlap, "slot_code": "A02", "bay_type": "ev"},
                ],
                "reject_overlaps": True,
            },
        )
        assert bad_draft.status_code == 422

        # Clean manual mapping draft directly from UPLOADED without running AI discovery
        good_draft = client.post(
            f"/api/admin/space-discovery/jobs/{jid}/draft",
            headers=headers,
            json={
                "decisions": [],
                "manual_bays": [
                    {
                        "polygon_norm": poly1,
                        "slot_code": "A01",
                        "bay_type": "ev",
                        "angle_deg": 0.0,
                        "initial_status": "AVAILABLE",
                    },
                    {
                        "polygon_norm": poly2,
                        "slot_code": "A02",
                        "bay_type": "accessible",
                        "angle_deg": 90.0,
                        "initial_status": "UNKNOWN",
                    },
                ],
                "reference_timestamp_seconds": 1.25,
                "camera_code": "CAM-MANUAL-1",
            },
        )
        assert good_draft.status_code == 200, good_draft.text
        d1 = good_draft.json()
        assert d1["mapping_version"] == 1
        assert len(d1["approved_bays"]) == 2
        assert d1["approved_bays"][0]["slot_code"] == "A01"
        assert d1["approved_bays"][0]["bay_type"] == "ev"
        assert d1["approved_bays"][1]["initial_status"] == "UNKNOWN"

        # Resaving increments mapping_version
        resave = client.post(
            f"/api/admin/space-discovery/jobs/{jid}/draft",
            headers=headers,
            json={
                "decisions": [],
                "manual_bays": [
                    {"polygon_norm": poly1, "slot_code": "A01", "bay_type": "ev"},
                    {"polygon_norm": poly2, "slot_code": "A02", "bay_type": "standard"},
                ],
            },
        )
        assert resave.status_code == 200
        assert resave.json()["mapping_version"] == 2

    def test_19_new_map_fork_from_existing_video_and_unlimited_bays(self, isolated_env, tmp_path):
        client = isolated_env["client"]
        headers = isolated_env["admin1_headers"]
        vid_path = _create_synthetic_video(str(tmp_path / "lot_overview.mp4"), ext="mp4")
        src_up = self._upload_file(client, headers, vid_path, "lot_overview.mp4")
        assert src_up.status_code == 201, src_up.text
        src_jid = src_up.json()["job_id"]

        fork = client.post(
            f"/api/admin/space-discovery/jobs/{src_jid}/fork-manual-map",
            headers=headers,
            json={"map_name": "Exhibition Annex North"},
        )
        assert fork.status_code == 201, fork.text
        fork_data = fork.json()
        new_jid = fork_data["job_id"]
        assert new_jid != src_jid
        assert fork_data["workflow_type"] == "NEW_MAP"
        assert fork_data["map_name"] == "Exhibition Annex North"
        assert fork_data["status"] == "UPLOADED"

        # Map 12 distinct non-overlapping bays (2 rows x 6 cols) with mixed Standard / EV / ADA types
        manual_bays = []
        idx = 1
        for row_idx, (y1, y2) in enumerate([(0.12, 0.36), (0.60, 0.84)]):
            for col_idx in range(6):
                x1 = 0.06 + col_idx * 0.15
                x2 = x1 + 0.11
                btype = "ev" if idx in (3, 9) else ("accessible" if idx == 12 else "standard")
                manual_bays.append({
                    "polygon_norm": [[x1, y1], [x2, y1], [x2, y2], [x1, y2]],
                    "slot_code": f"Bay {idx:02d}",
                    "bay_type": btype,
                    "initial_status": "UNKNOWN",
                })
                idx += 1

        saved = client.post(
            f"/api/admin/space-discovery/jobs/{new_jid}/draft",
            headers=headers,
            json={
                "decisions": [],
                "manual_bays": manual_bays,
                "reference_timestamp_seconds": 0.5,
                "reject_overlaps": True,
                "map_name": "Exhibition Annex North",
                "workflow_type": "NEW_MAP",
            },
        )
        assert saved.status_code == 200, saved.text
        s_json = saved.json()
        assert s_json["map_id"] == f"map-{new_jid}"
        assert s_json["map_name"] == "Exhibition Annex North"
        assert s_json["workflow_type"] == "NEW_MAP"
        assert s_json["mapping_version"] == 1
        assert s_json["reviewed_at"]
        assert len(s_json["approved_bays"]) == 12
        assert s_json["approved_bays"][0]["slot_code"] == "Bay 01"
        assert s_json["approved_bays"][2]["bay_type"] == "ev"
        assert s_json["approved_bays"][11]["bay_type"] == "accessible"
        assert len(s_json["approved_bays"][0]["corner_coordinates_px"]) == 4

        # Reopen saved map & verify frame dimensions + all 12 bay coordinates preserved
        reopened = client.get(f"/api/admin/space-discovery/jobs/{new_jid}/draft", headers=headers)
        assert reopened.status_code == 200
        rj = reopened.json()
        assert len(rj["approved_bays"]) == 12
        assert rj["frame_dimensions"]["width"] > 0
        assert rj["frame_dimensions"]["height"] > 0
        assert rj["approved_bays"][11]["slot_code"] == "Bay 12"
