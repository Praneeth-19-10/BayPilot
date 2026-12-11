"""
Isolated backend integration & security test suite for Uploaded-Video Occupancy
Replay Lifecycle (`UPLOADED_VIDEO_REPLAY`).

Covers admin authorization, draft ownership/checksum/geometry validation,
real YOLOv8n replay execution on the supplied parking video, duplicate-run
de-duplication, cancellation safety, failure/missing-artifact protection,
path jail enforcement, zero WebSocket broadcasts, and zero production DB edits.
"""
import hashlib
import json
import os
import threading
from unittest.mock import patch

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, event
from sqlalchemy.orm import sessionmaker

import backend.app.database.session as db_session_module
import backend.app.services.scheduler_service as scheduler_service_module
from ai.evaluation.occupancy_replay import run_occupancy_replay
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
from backend.app.services.occupancy_replay_service import (
    OccupancyReplayService,
    get_occupancy_replay_service,
)
from backend.app.services.space_discovery_service import (
    SpaceDiscoveryService,
    get_space_discovery_service,
    resolve_safe_storage_path,
)
from backend.app.websocket.manager import ws_manager
from backend.tests.conftest import (
    ORIGINAL_DB_PATH,
    capture_db_integrity_snapshot,
    clone_sqlite_readonly,
    verify_db_integrity_unchanged,
)

REAL_VIDEO_PATH = os.path.abspath(
    os.path.join(
        os.path.dirname(__file__),
        "..",
        "..",
        "ai",
        "evaluation",
        "footage",
        "WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4",
    )
)
EXPECTED_VIDEO_SHA256 = "0883AF4E704C19F2507EDC37F000B9D32F61DAB7B1702668D821AE172F175375"


def _sha256(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest().upper()


class TestOccupancyReplayAPI:
    @pytest.fixture(scope="class")
    @classmethod
    def isolated_replay_env(cls, tmp_path_factory):
        before_db = capture_db_integrity_snapshot(ORIGINAL_DB_PATH)
        before_vid_sha = _sha256(REAL_VIDEO_PATH)
        assert before_vid_sha == EXPECTED_VIDEO_SHA256

        tmp_root = tmp_path_factory.mktemp("occ_replay_suite")
        isolated_db_path = str(tmp_root / "isolated_replay.db")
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
            admin2 = seed_db.query(User).filter(User.email == "admin2@parksmart.com").first()
            if not admin2:
                seed_db.add(
                    User(
                        email="admin2@parksmart.com",
                        hashed_password=get_password_hash("admin2pass123"),
                        full_name="Secondary Admin",
                        role=UserRole.ADMIN.value,
                    )
                )
                seed_db.commit()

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

        admin1_hdr = {
            "Authorization": f"Bearer {client.post('/api/auth/login', json={'email': 'admin@parksmart.com', 'password': 'admin123'}).json()['access_token']}"
        }
        admin2_hdr = {
            "Authorization": f"Bearer {client.post('/api/auth/login', json={'email': 'admin2@parksmart.com', 'password': 'admin2pass123'}).json()['access_token']}"
        }
        cust_hdr = {
            "Authorization": f"Bearer {client.post('/api/auth/login', json={'email': 'demo@parksmart.com', 'password': 'password123'}).json()['access_token']}"
        }

        with IsolatedSession() as chk:
            baseline = {
                "slots": chk.query(ParkingSlot).count(),
                "mappings": chk.query(CameraSlotMapping).count(),
                "cameras": [(c.id, c.camera_code, c.status) for c in chk.query(Camera).order_by(Camera.id).all()],
                "mall_1": chk.query(Mall).filter(Mall.is_active == True).first().id,
                "floor_1": chk.query(Floor).filter(Floor.is_active == True).first().id,
            }

        try:
            yield {
                "client": client,
                "disc_svc": disc_svc,
                "replay_svc": replay_svc,
                "storage_dir": storage_dir,
                "tmp_root": tmp_root,
                "IsolatedSession": IsolatedSession,
                "admin1_hdr": admin1_hdr,
                "admin2_hdr": admin2_hdr,
                "cust_hdr": cust_hdr,
                "baseline": baseline,
            }
        finally:
            replay_svc.shutdown(wait=True)
            disc_svc.shutdown(wait=True)
            db_session_module.SessionLocal = orig_sl
            db_session_module.engine = orig_eng
            scheduler_service_module.SessionLocal = orig_sch
            for dep, orig in (
                (get_db, orig_db),
                (get_space_discovery_service, orig_disc),
                (get_occupancy_replay_service, orig_repl),
            ):
                if orig is not None:
                    app.dependency_overrides[dep] = orig
                else:
                    app.dependency_overrides.pop(dep, None)
            test_engine.dispose()
            assert _sha256(REAL_VIDEO_PATH) == before_vid_sha
            verify_db_integrity_unchanged(before_db, ORIGINAL_DB_PATH)

    def test_01_authorized_admin_runs_real_yolov8n_replay_on_approved_draft(self, isolated_replay_env):
        client: TestClient = isolated_replay_env["client"]
        headers = isolated_replay_env["admin1_hdr"]
        disc_svc: SpaceDiscoveryService = isolated_replay_env["disc_svc"]
        replay_svc: OccupancyReplayService = isolated_replay_env["replay_svc"]
        baseline = isolated_replay_env["baseline"]

        with patch.object(ws_manager, "broadcast_all", side_effect=AssertionError("Replay must never broadcast WS")):
            # 1. Upload real video and run real discovery
            with open(REAL_VIDEO_PATH, "rb") as fh:
                up = client.post(
                    "/api/admin/space-discovery/upload",
                    headers=headers,
                    files={"file": ("WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4", fh, "video/mp4")},
                    data={"mall_id": str(baseline["mall_1"]), "floor_id": str(baseline["floor_1"])},
                )
            assert up.status_code == 201, up.text
            job_id = up.json()["job_id"]

            an = client.post(f"/api/admin/space-discovery/jobs/{job_id}/analyze", headers=headers)
            assert an.status_code == 202
            disc_svc.wait_for_job(job_id, timeout=30.0)

            job = client.get(f"/api/admin/space-discovery/jobs/{job_id}", headers=headers).json()
            assert job["status"] == "REVIEW_REQUIRED"

            # Select two clear unoccluded empty shadow bays discovered by AI, plus a third distinct bay
            # overridden with calibrated EVAL-DIAG-BAY-01 coordinates where a car enters mid-video.
            clear_empty = [
                c for c in job["candidates"]
                if c["status"] == "PROPOSED" and c.get("visibility") == "CLEAR"
            ]
            assert len(clear_empty) >= 2, f"Expected >=2 clear empty PROPOSED bays, got {job['candidates']}"
            c007 = clear_empty[0]
            c008 = clear_empty[1]
            used_ids = {c007["candidate_id"], c008["candidate_id"]}
            # Pick a candidate ordered after c007/c008 so DRAFT-A01/A02 map to empty bays and DRAFT-A03 maps to c010_corrected
            c010 = next(
                c for c in reversed(job["candidates"])
                if c["candidate_id"] not in used_ids
            )
            # Corrected C010 shifted slightly up/right toward calibrated EVAL-DIAG-BAY-01 region (still isolated)
            c010_corrected = [[0.3993, 0.25], [0.5055, 0.2444], [0.5861, 0.3889], [0.4799, 0.3889]]

            decisions = [
                {"candidate_id": c007["candidate_id"], "decision": "ACCEPTED", "note": "Empty shadow bay"},
                {"candidate_id": c008["candidate_id"], "decision": "ACCEPTED", "note": "Empty shadow bay"},
                {
                    "candidate_id": c010["candidate_id"],
                    "decision": "CORRECTED_AND_ACCEPTED",
                    "corrected_polygon_norm": c010_corrected,
                    "note": "Refined boundary vertices",
                },
            ]
            draft_res = client.post(
                f"/api/admin/space-discovery/jobs/{job_id}/draft",
                headers=headers,
                json={"decisions": decisions},
            )
            assert draft_res.status_code == 200, draft_res.text

            # 2. Start actual YOLOv8n offline occupancy replay at 6 FPS
            r_start = client.post(
                f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay",
                headers=headers,
                json={"processing_fps": 6.0},
            )
            assert r_start.status_code == 202, r_start.text
            replay_id = r_start.json()["replay_id"]
            assert replay_id.startswith("repl-")
            assert r_start.json()["source_type"] == "UPLOADED_VIDEO_REPLAY"
            assert r_start.json()["status"] in ("QUEUED", "ANALYZING", "READY")

            replay_svc.wait_for_replay(job_id, replay_id, timeout=240.0)

            r_stat = client.get(f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}", headers=headers)
            assert r_stat.status_code == 200
            stat_body = r_stat.json()
            assert stat_body["status"] == "READY"
            assert stat_body["approved_spaces_count"] == 3
            assert stat_body["performance_metrics"]["frames_processed"] == 274

            # 3. Verify timeline uses temporary DRAFT-A* bays, initializes UNKNOWN, transitions AVAILABLE -> OCCUPIED
            tl_res = client.get(f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}/timeline", headers=headers)
            assert tl_res.status_code == 200
            tl = tl_res.json()
            assert tl["source_type"] == "UPLOADED_VIDEO_REPLAY"
            assert tl["is_live_cctv"] is False
            assert tl["is_production_mapping"] is False
            assert [s["draft_space_id"] for s in tl["approved_spaces"]] == ["DRAFT-A01", "DRAFT-A02", "DRAFT-A03"]
            assert tl["approved_spaces"][2]["polygon_norm"] == c010_corrected
            assert tl["initial_states"]["DRAFT-A03"]["occupancy_state"] == "UNKNOWN"

            a03_transitions = [t for t in tl["transitions"] if t["draft_space_id"] == "DRAFT-A03"]
            assert any(t["previous_state"] == "UNKNOWN" and t["new_state"] == "AVAILABLE" for t in a03_transitions)
            assert any(t["previous_state"] == "AVAILABLE" and t["new_state"] == "OCCUPIED" for t in a03_transitions)

            # Aisle vehicle passing earlier in front of DRAFT-A01 / DRAFT-A02 never falsely triggers OCCUPIED
            a01_occ = [t for t in tl["transitions"] if t["draft_space_id"] == "DRAFT-A01" and t["new_state"] == "OCCUPIED"]
            a02_occ = [t for t in tl["transitions"] if t["draft_space_id"] == "DRAFT-A02" and t["new_state"] == "OCCUPIED"]
            assert a01_occ == [] and a02_occ == []

            # Verify snapshot endpoint reconstructs backward timestamp cleanly
            snap_early = client.get(
                f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}/snapshot?timestamp_seconds=0.05",
                headers=headers,
            ).json()
            assert snap_early["states"]["DRAFT-A03"]["occupancy_state"] == "UNKNOWN"

            snap_mid = client.get(
                f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}/snapshot?timestamp_seconds=10.0",
                headers=headers,
            ).json()
            assert snap_mid["states"]["DRAFT-A03"]["occupancy_state"] == "AVAILABLE"

            snap_end = client.get(
                f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}/snapshot?timestamp_seconds=45.0",
                headers=headers,
            ).json()
            assert snap_end["states"]["DRAFT-A03"]["occupancy_state"] == "OCCUPIED"

            # Verify replay file storage strictly confined under job directory
            expected_tl = resolve_safe_storage_path(
                isolated_replay_env["storage_dir"], "jobs", job_id, "replays", replay_id, "timeline.json"
            )
            assert os.path.isfile(expected_tl)

            isolated_replay_env["real_job_id"] = job_id
            isolated_replay_env["real_replay_id"] = replay_id

    def test_02_to_03_non_admin_and_other_admin_rejected(self, isolated_replay_env):
        client: TestClient = isolated_replay_env["client"]
        job_id = isolated_replay_env["real_job_id"]
        replay_id = isolated_replay_env["real_replay_id"]

        assert client.post(f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay").status_code == 401
        for hdr in (isolated_replay_env["cust_hdr"], isolated_replay_env["admin2_hdr"]):
            assert client.post(f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay", headers=hdr).status_code == 403
            assert client.get(f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replays", headers=hdr).status_code == 403
            assert client.get(f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}", headers=hdr).status_code == 403
            assert client.get(f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}/timeline", headers=hdr).status_code == 403
            assert client.get(f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}/snapshot", headers=hdr).status_code == 403
            assert client.post(f"/api/admin/space-discovery/jobs/{job_id}/occupancy-replay/{replay_id}/cancel", headers=hdr).status_code == 403

    def test_04_to_06_draft_ownership_empty_layout_and_stale_draft_rejected(self, isolated_replay_env):
        client: TestClient = isolated_replay_env["client"]
        headers = isolated_replay_env["admin1_hdr"]
        storage_dir = isolated_replay_env["storage_dir"]
        orig_job_id = isolated_replay_env["real_job_id"]

        # Create isolated duplicate job with allow_duplicate=true to test tampered drafts safely
        with open(REAL_VIDEO_PATH, "rb") as fh:
            up = client.post(
                "/api/admin/space-discovery/upload",
                headers=headers,
                files={"file": ("dup_for_stale_test.mp4", fh, "video/mp4")},
                data={"allow_duplicate": "true"},
            )
        jid = up.json()["job_id"]
        # Save draft directly before analysis -> 409 conflict
        assert client.post(f"/api/admin/space-discovery/jobs/{jid}/occupancy-replay", headers=headers).status_code == 409

        # Clone job & empty draft manually inside isolated test storage to test validation branches cleanly
        an = client.post(f"/api/admin/space-discovery/jobs/{jid}/analyze", headers=headers)
        assert an.status_code == 202
        isolated_replay_env["disc_svc"].wait_for_job(jid, timeout=30.0)

        # Save draft with ALL candidates REJECTED -> zero approved spaces -> replay must reject with 400
        job_data = client.get(f"/api/admin/space-discovery/jobs/{jid}", headers=headers).json()
        all_rej = [{"candidate_id": job_data["candidates"][0]["candidate_id"], "decision": "REJECTED"}]
        assert client.post(f"/api/admin/space-discovery/jobs/{jid}/draft", headers=headers, json={"decisions": all_rej}).status_code == 200
        empty_res = client.post(f"/api/admin/space-discovery/jobs/{jid}/occupancy-replay", headers=headers)
        assert empty_res.status_code == 400
        assert "zero" in empty_res.json()["detail"].lower()

        # Tamper draft checksum -> stale draft rejected 409
        dfile = resolve_safe_storage_path(storage_dir, "jobs", jid, "draft.json")
        with open(dfile, "r", encoding="utf-8") as fh:
            dpayload = json.load(fh)
        dpayload["source_video_sha256"] = "00" * 32
        with open(dfile, "w", encoding="utf-8") as fh:
            json.dump(dpayload, fh)
        assert client.post(f"/api/admin/space-discovery/jobs/{jid}/occupancy-replay", headers=headers).status_code == 409

        # Tamper draft reviewer user_id -> draft ownership rejected 403
        dpayload["source_video_sha256"] = EXPECTED_VIDEO_SHA256
        dpayload["reviewer"] = {"user_id": 999999, "email": "other@parksmart.com"}
        with open(dfile, "w", encoding="utf-8") as fh:
            json.dump(dpayload, fh)
        assert client.post(f"/api/admin/space-discovery/jobs/{jid}/occupancy-replay", headers=headers).status_code == 403

        # Duplicate replay request on existing valid completed job returns duplicate_reused=True without new worker
        dup_r = client.post(
            f"/api/admin/space-discovery/jobs/{orig_job_id}/occupancy-replay",
            headers=headers,
            json={"processing_fps": 6.0},
        )
        assert dup_r.status_code == 202
        assert dup_r.json()["duplicate_reused"] is True
        assert dup_r.json()["replay_id"] == isolated_replay_env["real_replay_id"]

    def test_08_to_11_cancellation_failure_and_path_jail_isolation(self, isolated_replay_env, tmp_path):
        client: TestClient = isolated_replay_env["client"]
        headers = isolated_replay_env["admin1_hdr"]
        orig_job_id = isolated_replay_env["real_job_id"]
        storage_dir = isolated_replay_env["storage_dir"]

        # Test cancellation mid-flight with slow runner override
        started = threading.Event()
        release = threading.Event()

        def _slow_runner(**kwargs):
            started.set()
            release.wait(timeout=5.0)
            if kwargs.get("cancel_check") and kwargs["cancel_check"]():
                from ai.evaluation.occupancy_replay import ReplayCancelledError
                raise ReplayCancelledError("Cancelled mid-flight")
            return run_occupancy_replay(**kwargs)

        cancel_svc = OccupancyReplayService(storage_dir=storage_dir, replay_runner=_slow_runner)
        orig_dep = app.dependency_overrides.get(get_occupancy_replay_service)
        app.dependency_overrides[get_occupancy_replay_service] = lambda: cancel_svc
        try:
            # Use different FPS (4.0) so we don't hit fingerprint reuse of READY 6.0 FPS run
            r_slow = client.post(
                f"/api/admin/space-discovery/jobs/{orig_job_id}/occupancy-replay",
                headers=headers,
                json={"processing_fps": 4.0},
            )
            assert r_slow.status_code == 202
            rid = r_slow.json()["replay_id"]
            assert started.wait(timeout=5.0)

            # Timeline unavailable while ANALYZING -> 409
            assert client.get(f"/api/admin/space-discovery/jobs/{orig_job_id}/occupancy-replay/{rid}/timeline", headers=headers).status_code == 409

            can = client.post(f"/api/admin/space-discovery/jobs/{orig_job_id}/occupancy-replay/{rid}/cancel", headers=headers)
            assert can.status_code == 200
            assert can.json()["status"] == "CANCELLED"

            release.set()
            cancel_svc.wait_for_replay(orig_job_id, rid, timeout=10.0)

            after = client.get(f"/api/admin/space-discovery/jobs/{orig_job_id}/occupancy-replay/{rid}", headers=headers)
            assert after.status_code == 200
            assert after.json()["status"] == "CANCELLED"
            assert after.json()["status"] != "READY"
            assert client.get(f"/api/admin/space-discovery/jobs/{orig_job_id}/occupancy-replay/{rid}/timeline", headers=headers).status_code == 409

            # Test runner failure sanitizes paths and never becomes READY
            def _fail_runner(**_kw):
                raise RuntimeError("YOLO crashed in C:\\secret\\path\\model.pt")

            fail_svc = OccupancyReplayService(storage_dir=storage_dir, replay_runner=_fail_runner)
            app.dependency_overrides[get_occupancy_replay_service] = lambda: fail_svc
            r_fail = client.post(
                f"/api/admin/space-discovery/jobs/{orig_job_id}/occupancy-replay",
                headers=headers,
                json={"processing_fps": 3.0},
            )
            assert r_fail.status_code == 202
            fail_rid = r_fail.json()["replay_id"]
            fail_svc.wait_for_replay(orig_job_id, fail_rid, timeout=10.0)
            f_stat = client.get(f"/api/admin/space-discovery/jobs/{orig_job_id}/occupancy-replay/{fail_rid}", headers=headers).json()
            assert f_stat["status"] == "FAILED"
            assert "C:\\secret" not in (f_stat["error_message"] or "")
            assert client.get(f"/api/admin/space-discovery/jobs/{orig_job_id}/occupancy-replay/{fail_rid}/timeline", headers=headers).status_code == 409
            fail_svc.shutdown(wait=True)

            # Test path-traversal replay_id rejected
            assert client.get(
                f"/api/admin/space-discovery/jobs/{orig_job_id}/occupancy-replay/..%2F..%2Fetc",
                headers=headers,
            ).status_code in (400, 404)
        finally:
            release.set()
            cancel_svc.shutdown(wait=True)
            app.dependency_overrides[get_occupancy_replay_service] = orig_dep

    def test_12_no_production_database_records_modified(self, isolated_replay_env):
        baseline = isolated_replay_env["baseline"]
        with isolated_replay_env["IsolatedSession"]() as chk:
            assert chk.query(ParkingSlot).count() == baseline["slots"]
            assert chk.query(CameraSlotMapping).count() == baseline["mappings"]
            cams = [(c.id, c.camera_code, c.status) for c in chk.query(Camera).order_by(Camera.id).all()]
            assert cams == baseline["cameras"]
            res27 = chk.query(Reservation).filter(Reservation.id == 27).first()
            sess20 = chk.query(ParkingSession).filter(ParkingSession.id == 20).first()
            if res27 is not None:
                assert res27.status == "CHECKED_IN"
            if sess20 is not None:
                assert sess20.status == "ACTIVE"
