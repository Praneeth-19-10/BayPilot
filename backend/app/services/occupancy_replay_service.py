"""
Isolated backend service managing asynchronous YOLO occupancy replay jobs
for administrator-approved parking-space drafts.

Guarantees:
- Uses only saved draft layouts belonging to the authenticated admin & job.
- Re-validates video SHA-256, frame dimensions, approved-only decisions, and
  polygon geometry before launching background replay.
- Confines all replay state & timeline artifacts strictly under
  `<storage_dir>/jobs/<job_id>/replays/<replay_id>/`.
- Bounds concurrent replay jobs and prevents duplicate runs for identical drafts.
- Never modifies production parking slots, camera mappings, or live WebSockets.
"""
from __future__ import annotations

from concurrent.futures import Future, ThreadPoolExecutor
import hashlib
import json
import logging
import os
import re
import threading
import uuid
from typing import Any, Callable, Dict, List, Optional

from fastapi import Depends, HTTPException, status

from ai.evaluation.occupancy_replay import (
    ReplayCancelledError,
    ReplayValidationError,
    SOURCE_TYPE_UPLOADED_VIDEO_REPLAY,
    TRACKING_MODE_AUTOMATIC,
    TRACKING_MODE_HYBRID,
    TRACKING_MODE_MANUAL,
    extract_approved_draft_mappings,
    normalize_and_validate_manual_tracks,
    normalize_tracking_mode,
    reconstruct_states_at_timestamp,
    run_occupancy_replay,
)
from backend.app.core.config import settings
from backend.app.services.space_discovery_service import (
    SpaceDiscoveryService,
    _atomic_write_json,
    _read_json,
    _sanitize_error_message,
    _utc_now_iso,
    get_space_discovery_service,
    resolve_safe_storage_path,
    validate_safe_job_id,
)

logger = logging.getLogger("parksmart.occupancy_replay")

REPLAY_STATES = ("QUEUED", "ANALYZING", "READY", "FAILED", "CANCELLED")
REPLAY_NON_CANCELLABLE_STATES = frozenset({"READY", "FAILED", "CANCELLED"})
REPLAY_ACTIVE_OR_REUSABLE_STATES = frozenset({"QUEUED", "ANALYZING", "READY"})
REPLAY_ID_PATTERN = re.compile(r"^repl-[a-f0-9]{12,32}$")

ReplayRunnerFn = Callable[..., Dict[str, Any]]


def validate_safe_replay_id(replay_id: str) -> str:
    if not isinstance(replay_id, str) or not REPLAY_ID_PATTERN.match(replay_id):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Invalid occupancy replay job identifier",
        )
    return replay_id


def _sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest().upper()


class OccupancyReplayService:
    """Thread-safe manager for bounded, isolated uploaded-video occupancy replay jobs."""

    def __init__(
        self,
        storage_dir: Optional[str] = None,
        max_concurrent_replays: int = 1,
        max_queued_replays: int = 4,
        replay_runner: Optional[ReplayRunnerFn] = None,
    ) -> None:
        self._explicit_storage_dir = storage_dir
        self._max_concurrent_replays = max(1, int(max_concurrent_replays))
        self._max_queued_replays = max(1, int(max_queued_replays))
        self._replay_runner = replay_runner or run_occupancy_replay

        self._lock = threading.RLock()
        self._replay_locks: Dict[str, threading.Lock] = {}
        self._futures: Dict[str, Future] = {}
        self._executor = ThreadPoolExecutor(
            max_workers=self._max_concurrent_replays,
            thread_name_prefix="baypilot-replay",
        )

    def _storage_root(self, discovery_svc: Optional[SpaceDiscoveryService] = None) -> str:
        if self._explicit_storage_dir:
            return os.path.realpath(self._explicit_storage_dir)
        if discovery_svc is not None:
            return os.path.realpath(discovery_svc.storage_dir)
        return os.path.realpath(settings.DISCOVERY_STORAGE_DIR)

    def _job_dir(self, job_id: str, discovery_svc: Optional[SpaceDiscoveryService] = None) -> str:
        safe_jid = validate_safe_job_id(job_id)
        jobs_root = os.path.join(self._storage_root(discovery_svc), "jobs")
        return resolve_safe_storage_path(jobs_root, safe_jid)

    def _replays_root(self, job_id: str, discovery_svc: Optional[SpaceDiscoveryService] = None) -> str:
        jdir = self._job_dir(job_id, discovery_svc)
        rroot = resolve_safe_storage_path(jdir, "replays")
        os.makedirs(rroot, exist_ok=True)
        return rroot

    def _replay_dir(
        self,
        job_id: str,
        replay_id: str,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> str:
        safe_rid = validate_safe_replay_id(replay_id)
        return resolve_safe_storage_path(self._replays_root(job_id, discovery_svc), safe_rid)

    def _replay_job_file(
        self,
        job_id: str,
        replay_id: str,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> str:
        return resolve_safe_storage_path(self._replay_dir(job_id, replay_id, discovery_svc), "replay_job.json")

    def _timeline_file(
        self,
        job_id: str,
        replay_id: str,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> str:
        return resolve_safe_storage_path(self._replay_dir(job_id, replay_id, discovery_svc), "timeline.json")

    def _manual_tracks_file(
        self,
        job_id: str,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> str:
        return resolve_safe_storage_path(self._job_dir(job_id, discovery_svc), "manual_tracks.json")

    def _load_owned_job_meta_and_optional_draft(
        self,
        job_id: str,
        *,
        owner_admin_id: int,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> tuple[Dict[str, Any], Optional[Dict[str, Any]], str]:
        safe_jid = validate_safe_job_id(job_id)
        jdir = self._job_dir(safe_jid, discovery_svc)
        jfile = resolve_safe_storage_path(jdir, "job.json")
        if not os.path.isfile(jfile):
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail=f"Discovery job '{safe_jid}' not found",
            )
        job = _read_json(jfile)
        if int(job.get("owner_admin_id", -1)) != int(owner_admin_id):
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Access denied: you do not own this discovery job",
            )
        dfile = resolve_safe_storage_path(jdir, "draft.json")
        draft = _read_json(dfile) if os.path.isfile(dfile) else None
        return job, draft, jdir

    def _read_manual_tracks_unlocked(
        self,
        job_id: str,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> List[Dict[str, Any]]:
        tfile = self._manual_tracks_file(job_id, discovery_svc)
        if not os.path.isfile(tfile):
            return []
        try:
            payload = _read_json(tfile)
            tracks = payload.get("manual_tracks") if isinstance(payload, dict) else []
            return list(tracks) if isinstance(tracks, list) else []
        except Exception:
            return []

    def list_manual_tracks(
        self,
        job_id: str,
        *,
        owner_admin_id: int,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> Dict[str, Any]:
        safe_jid = validate_safe_job_id(job_id)
        self._load_owned_job_meta_and_optional_draft(
            safe_jid, owner_admin_id=owner_admin_id, discovery_svc=discovery_svc
        )
        tracks = self._read_manual_tracks_unlocked(safe_jid, discovery_svc)
        return {"job_id": safe_jid, "manual_tracks": tracks, "count": len(tracks)}

    def _approved_mappings_for_draft(self, draft: Optional[Dict[str, Any]]) -> Optional[List[Dict[str, Any]]]:
        if not isinstance(draft, dict) or not (draft.get("approved_bays")):
            return None
        try:
            return extract_approved_draft_mappings(draft)
        except Exception:
            return None

    def save_manual_tracks(
        self,
        job_id: str,
        manual_tracks_in: List[Dict[str, Any]],
        *,
        owner_admin_id: int,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> Dict[str, Any]:
        safe_jid = validate_safe_job_id(job_id)
        _, draft, _ = self._load_owned_job_meta_and_optional_draft(
            safe_jid, owner_admin_id=owner_admin_id, discovery_svc=discovery_svc
        )
        approved_mappings = self._approved_mappings_for_draft(draft)
        try:
            validated = normalize_and_validate_manual_tracks(
                manual_tracks_in, approved_mappings=approved_mappings
            )
        except ReplayValidationError as exc:
            raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_CONTENT, detail=str(exc)) from exc

        now_iso = _utc_now_iso()
        existing_by_id = {
            t["manual_track_id"]: t
            for t in self._read_manual_tracks_unlocked(safe_jid, discovery_svc)
            if isinstance(t, dict) and t.get("manual_track_id")
        }
        stored = []
        for vt in validated:
            prev = existing_by_id.get(vt["manual_track_id"]) or {}
            stored_item = {
                "manual_track_id": vt["manual_track_id"],
                "track_label": vt["track_label"],
                "vehicle_class": vt["vehicle_class"],
                "associated_space_id": vt["associated_space_id"],
                "replaces_track_id": vt.get("replaces_track_id"),
                "exit_timestamp_seconds": vt.get("exit_timestamp_seconds"),
                "notes": vt.get("notes"),
                "keyframes": vt["keyframes"],
                "created_at": prev.get("created_at") or now_iso,
                "updated_at": now_iso,
            }
            stored.append(stored_item)

        _atomic_write_json(
            self._manual_tracks_file(safe_jid, discovery_svc),
            {"job_id": safe_jid, "updated_at": now_iso, "manual_tracks": stored},
        )
        return {"job_id": safe_jid, "manual_tracks": stored, "count": len(stored)}

    def upsert_manual_track(
        self,
        job_id: str,
        track_in: Dict[str, Any],
        *,
        owner_admin_id: int,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> Dict[str, Any]:
        safe_jid = validate_safe_job_id(job_id)
        existing = self._read_manual_tracks_unlocked(safe_jid, discovery_svc)
        target_id = str(track_in.get("manual_track_id") or "").strip()
        updated_list: List[Dict[str, Any]] = []
        replaced = False
        for item in existing:
            if isinstance(item, dict) and item.get("manual_track_id") == target_id:
                updated_list.append(track_in)
                replaced = True
            else:
                updated_list.append(item)
        if not replaced:
            updated_list.append(track_in)
        saved = self.save_manual_tracks(
            safe_jid, updated_list, owner_admin_id=owner_admin_id, discovery_svc=discovery_svc
        )
        saved_track = next(
            (t for t in saved["manual_tracks"] if t["manual_track_id"] == target_id),
            None,
        )
        return {"job_id": safe_jid, "track": saved_track, "manual_tracks": saved["manual_tracks"], "count": saved["count"]}

    def delete_manual_track(
        self,
        job_id: str,
        manual_track_id: str,
        *,
        owner_admin_id: int,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> Dict[str, Any]:
        safe_jid = validate_safe_job_id(job_id)
        existing = self._read_manual_tracks_unlocked(safe_jid, discovery_svc)
        target_id = str(manual_track_id or "").strip()
        remaining = [t for t in existing if not (isinstance(t, dict) and t.get("manual_track_id") == target_id)]
        if len(remaining) == len(existing):
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail=f"Manual track '{target_id}' not found on job '{safe_jid}'",
            )
        saved = self.save_manual_tracks(
            safe_jid, remaining, owner_admin_id=owner_admin_id, discovery_svc=discovery_svc
        )
        return {
            "job_id": safe_jid,
            "deleted_manual_track_id": target_id,
            "manual_tracks": saved["manual_tracks"],
            "count": saved["count"],
        }

    def _get_lock(self, key: str) -> threading.Lock:
        with self._lock:
            if key not in self._replay_locks:
                self._replay_locks[key] = threading.Lock()
            return self._replay_locks[key]

    def _load_owned_job_and_draft(
        self,
        job_id: str,
        *,
        owner_admin_id: int,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> tuple[Dict[str, Any], Dict[str, Any], str]:
        safe_jid = validate_safe_job_id(job_id)
        jdir = self._job_dir(safe_jid, discovery_svc)
        jfile = resolve_safe_storage_path(jdir, "job.json")
        if not os.path.isfile(jfile):
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail=f"Discovery job '{safe_jid}' not found",
            )
        job = _read_json(jfile)
        if int(job.get("owner_admin_id", -1)) != int(owner_admin_id):
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Access denied: you do not own this discovery job",
            )

        dfile = resolve_safe_storage_path(jdir, "draft.json")
        if not os.path.isfile(dfile):
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail="Save a reviewed parking draft layout before starting occupancy replay",
            )
        draft = _read_json(dfile)
        draft_owner = (draft.get("reviewer") or {}).get("user_id")
        if draft_owner is not None and int(draft_owner) != int(owner_admin_id):
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Access denied: saved draft does not belong to current administrator",
            )
        if draft.get("job_id") != safe_jid:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail="Saved draft does not match discovery job identifier",
            )

        vid_meta = job.get("video") or {}
        stored_name = vid_meta.get("stored_filename")
        if not stored_name:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="Uploaded video file missing for discovery job",
            )
        vpath = resolve_safe_storage_path(jdir, stored_name)
        if not os.path.isfile(vpath):
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="Uploaded video recording is missing from isolated storage",
            )

        actual_sha = _sha256_file(vpath)
        expected_sha = str(vid_meta.get("sha256") or "").upper().strip()
        if not expected_sha or actual_sha != expected_sha:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail="Source video checksum no longer matches job metadata",
            )

        try:
            extract_approved_draft_mappings(
                draft,
                frame_shape=(int(vid_meta.get("height") or 0), int(vid_meta.get("width") or 0)),
                expected_job_id=safe_jid,
                expected_video_sha256=expected_sha,
                expected_frame_dimensions=(
                    int(vid_meta.get("width") or 0),
                    int(vid_meta.get("height") or 0),
                ),
            )
        except ReplayValidationError as exc:
            err_msg = str(exc)
            if "zero administrator-approved" in err_msg.lower():
                raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=err_msg) from exc
            if "mismatch" in err_msg.lower() or "stale" in err_msg.lower():
                raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=err_msg) from exc
            raise HTTPException(
                status_code=status.HTTP_422_UNPROCESSABLE_CONTENT,
                detail=err_msg,
            ) from exc

        return job, draft, vpath

    def _load_replay_raw(
        self,
        job_id: str,
        replay_id: str,
        *,
        owner_admin_id: Optional[int] = None,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> Dict[str, Any]:
        safe_jid = validate_safe_job_id(job_id)
        safe_rid = validate_safe_replay_id(replay_id)
        rfile = self._replay_job_file(safe_jid, safe_rid, discovery_svc)
        if not os.path.isfile(rfile):
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail=f"Occupancy replay job '{safe_rid}' not found",
            )
        rjob = _read_json(rfile)
        if owner_admin_id is not None and int(rjob.get("owner_admin_id", -1)) != int(owner_admin_id):
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Access denied: you do not own this occupancy replay job",
            )
        return rjob

    def _verify_replay_integrity(
        self,
        job_id: str,
        replay_id: str,
        rjob: Dict[str, Any],
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> Dict[str, Any]:
        if rjob.get("status") == "READY":
            tfile = self._timeline_file(job_id, replay_id, discovery_svc)
            if not os.path.isfile(tfile) or os.path.getsize(tfile) <= 0:
                rjob["status"] = "FAILED"
                rjob["stage_label"] = "Replay timeline artifact missing"
                rjob["error_message"] = "Generated occupancy timeline file is missing or empty; re-run replay."
                rjob["updated_at"] = _utc_now_iso()
                _atomic_write_json(self._replay_job_file(job_id, replay_id, discovery_svc), rjob)
        return rjob

    @staticmethod
    def _public_replay_payload(rjob: Dict[str, Any]) -> Dict[str, Any]:
        return {
            "replay_id": rjob["replay_id"],
            "job_id": rjob["job_id"],
            "draft_id": rjob.get("draft_id"),
            "source_type": SOURCE_TYPE_UPLOADED_VIDEO_REPLAY,
            "tracking_mode": rjob.get("tracking_mode", TRACKING_MODE_AUTOMATIC),
            "manual_track_count": int(rjob.get("manual_track_count", 0)),
            "is_live_cctv": False,
            "status": rjob.get("status"),
            "stage_label": rjob.get("stage_label"),
            "progress_pct": rjob.get("progress_pct", 0),
            "frames_processed": rjob.get("frames_processed", 0),
            "total_sampled_frames": rjob.get("total_sampled_frames", 0),
            "cancel_requested": bool(rjob.get("cancel_requested", False)),
            "duplicate_reused": bool(rjob.get("duplicate_reused", False)),
            "processing_fps": rjob.get("processing_fps"),
            "approved_spaces_count": rjob.get("approved_spaces_count", 0),
            "transition_count": rjob.get("transition_count", 0),
            "latest_snapshot": rjob.get("latest_snapshot"),
            "performance_metrics": rjob.get("performance_metrics"),
            "error_message": rjob.get("error_message"),
            "created_at": rjob.get("created_at"),
            "updated_at": rjob.get("updated_at"),
            "completed_at": rjob.get("completed_at"),
        }

    @staticmethod
    def _draft_fingerprint(
        draft: Dict[str, Any],
        *,
        processing_fps: float,
        processing_imgsz: Optional[int] = None,
        confidence_threshold: float,
        confirmation_threshold: int,
        unknown_threshold: int,
        tracking_mode: str = TRACKING_MODE_AUTOMATIC,
        manual_tracks: Optional[List[Dict[str, Any]]] = None,
    ) -> str:
        canonical = json.dumps(
            {
                "draft_id": draft.get("draft_id"),
                "reviewed_at": draft.get("reviewed_at"),
                "sha256": draft.get("source_video_sha256"),
                "approved_bays": draft.get("approved_bays"),
                "processing_fps": round(float(processing_fps), 3),
                "processing_imgsz": int(processing_imgsz) if processing_imgsz is not None else "auto",
                "confidence_threshold": round(float(confidence_threshold), 3),
                "confirmation_threshold": int(confirmation_threshold),
                "unknown_threshold": int(unknown_threshold),
                "tracking_mode": tracking_mode,
                "manual_tracks": manual_tracks or [],
            },
            sort_keys=True,
        )
        return hashlib.sha256(canonical.encode("utf-8")).hexdigest()[:24]

    def _count_active_replays_global(
        self,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> int:
        jobs_root = os.path.join(self._storage_root(discovery_svc), "jobs")
        if not os.path.isdir(jobs_root):
            return 0
        count = 0
        for jid in os.listdir(jobs_root):
            rroot = os.path.join(jobs_root, jid, "replays")
            if not os.path.isdir(rroot):
                continue
            for rid in os.listdir(rroot):
                rfile = os.path.join(rroot, rid, "replay_job.json")
                if not os.path.isfile(rfile):
                    continue
                try:
                    rj = _read_json(rfile)
                    if rj.get("status") in ("QUEUED", "ANALYZING"):
                        count += 1
                except Exception:
                    continue
        return count

    def start_replay(
        self,
        job_id: str,
        *,
        owner_admin_id: int,
        owner_admin_email: str,
        processing_fps: float = 6.0,
        processing_imgsz: Optional[int] = None,
        confidence_threshold: float = 0.35,
        confirmation_threshold: int = 3,
        unknown_threshold: int = 5,
        tracking_mode: str = TRACKING_MODE_AUTOMATIC,
        manual_tracks_override: Optional[List[Dict[str, Any]]] = None,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> Dict[str, Any]:
        safe_jid = validate_safe_job_id(job_id)
        try:
            mode = normalize_tracking_mode(tracking_mode)
        except ReplayValidationError as exc:
            raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_CONTENT, detail=str(exc)) from exc

        job, draft, video_path = self._load_owned_job_and_draft(
            safe_jid,
            owner_admin_id=owner_admin_id,
            discovery_svc=discovery_svc,
        )

        raw_manual_tracks = (
            manual_tracks_override
            if manual_tracks_override is not None
            else self._read_manual_tracks_unlocked(safe_jid, discovery_svc)
        )
        if mode in (TRACKING_MODE_MANUAL, TRACKING_MODE_HYBRID):
            try:
                approved_mappings = self._approved_mappings_for_draft(draft)
                validated_manual = normalize_and_validate_manual_tracks(
                    raw_manual_tracks, approved_mappings=approved_mappings
                )
            except ReplayValidationError as exc:
                raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_CONTENT, detail=str(exc)) from exc
        else:
            validated_manual = []

        fingerprint = self._draft_fingerprint(
            draft,
            processing_fps=processing_fps,
            processing_imgsz=processing_imgsz,
            confidence_threshold=confidence_threshold,
            confirmation_threshold=confirmation_threshold,
            unknown_threshold=unknown_threshold,
            tracking_mode=mode,
            manual_tracks=validated_manual,
        )

        # Prevent duplicate concurrent/existing replays for exact same reviewed draft + config
        rroot = self._replays_root(safe_jid, discovery_svc)
        for entry in os.listdir(rroot):
            if not REPLAY_ID_PATTERN.match(entry):
                continue
            rfile = os.path.join(rroot, entry, "replay_job.json")
            if not os.path.isfile(rfile):
                continue
            try:
                existing = _read_json(rfile)
            except Exception:
                continue
            if int(existing.get("owner_admin_id", -1)) != int(owner_admin_id):
                continue
            if existing.get("fingerprint") != fingerprint:
                continue
            existing = self._verify_replay_integrity(safe_jid, entry, existing, discovery_svc)
            if existing.get("status") in REPLAY_ACTIVE_OR_REUSABLE_STATES:
                reused = dict(existing)
                reused["duplicate_reused"] = True
                return self._public_replay_payload(reused)

        if self._count_active_replays_global(discovery_svc) >= self._max_queued_replays:
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail="Occupancy replay queue is at capacity. Please wait for active replay to complete.",
            )

        replay_id = f"repl-{uuid.uuid4().hex[:16]}"
        rdir = self._replay_dir(safe_jid, replay_id, discovery_svc)
        os.makedirs(rdir, exist_ok=True)

        now_iso = _utc_now_iso()
        approved_bays = draft.get("approved_bays") or []
        rjob: Dict[str, Any] = {
            "replay_id": replay_id,
            "job_id": safe_jid,
            "draft_id": draft.get("draft_id"),
            "owner_admin_id": int(owner_admin_id),
            "owner_admin_email": owner_admin_email,
            "fingerprint": fingerprint,
            "source_type": SOURCE_TYPE_UPLOADED_VIDEO_REPLAY,
            "tracking_mode": mode,
            "manual_track_count": len(validated_manual),
            "manual_tracks": validated_manual,
            "status": "QUEUED",
            "stage_label": f"Queued for {mode.title()} tracking occupancy analysis",
            "progress_pct": 5,
            "frames_processed": 0,
            "total_sampled_frames": 0,
            "cancel_requested": False,
            "duplicate_reused": False,
            "processing_fps": float(processing_fps),
            "processing_imgsz": int(processing_imgsz) if processing_imgsz is not None else None,
            "confidence_threshold": float(confidence_threshold),
            "confirmation_threshold": int(confirmation_threshold),
            "unknown_threshold": int(unknown_threshold),
            "approved_spaces_count": len(approved_bays),
            "transition_count": 0,
            "latest_snapshot": None,
            "performance_metrics": None,
            "error_message": None,
            "created_at": now_iso,
            "updated_at": now_iso,
            "completed_at": None,
        }
        _atomic_write_json(self._replay_job_file(safe_jid, replay_id, discovery_svc), rjob)

        storage_root = self._storage_root(discovery_svc)
        fut = self._executor.submit(
            self._run_replay_worker,
            safe_jid,
            replay_id,
            video_path,
            draft,
            job,
            storage_root,
        )
        with self._lock:
            self._futures[f"{safe_jid}:{replay_id}"] = fut

        return self._public_replay_payload(rjob)

    def _run_replay_worker(
        self,
        job_id: str,
        replay_id: str,
        video_path: str,
        draft: Dict[str, Any],
        job: Dict[str, Any],
        storage_root: str,
    ) -> None:
        # Use explicit storage root captured when queued to keep isolated worker deterministic
        svc_view = SpaceDiscoveryService(storage_dir=storage_root)
        lock = self._get_lock(f"{job_id}:{replay_id}")
        rfile = self._replay_job_file(job_id, replay_id, svc_view)
        tfile = self._timeline_file(job_id, replay_id, svc_view)

        with lock:
            try:
                rjob = _read_json(rfile)
            except Exception:
                return
            if rjob.get("cancel_requested") or rjob.get("status") == "CANCELLED":
                rjob["status"] = "CANCELLED"
                rjob["stage_label"] = "Cancelled before occupancy analysis began"
                rjob["updated_at"] = _utc_now_iso()
                _atomic_write_json(rfile, rjob)
                return

            rjob["status"] = "ANALYZING"
            rjob["stage_label"] = "Running YOLOv8n detection & multi-frame bay state tracking"
            rjob["progress_pct"] = 15
            rjob["updated_at"] = _utc_now_iso()
            _atomic_write_json(rfile, rjob)

        last_reported_pct = 15

        def _on_progress(done_frames: int, total_est: int) -> None:
            nonlocal last_reported_pct
            pct = 15 + int(round(75.0 * min(1.0, done_frames / max(1, total_est))))
            if pct >= last_reported_pct + 5 or done_frames == total_est:
                last_reported_pct = pct
                with lock:
                    try:
                        cur = _read_json(rfile)
                        if cur.get("cancel_requested") or cur.get("status") == "CANCELLED":
                            return
                        bounded_pct = min(90, pct)
                        cur["progress_pct"] = bounded_pct
                        cur["frames_processed"] = done_frames
                        cur["total_sampled_frames"] = total_est
                        cur["stage_label"] = f"Processing video ({done_frames}/{total_est} frames · {bounded_pct}%)"
                        cur["updated_at"] = _utc_now_iso()
                        _atomic_write_json(rfile, cur)
                    except Exception:
                        pass

        def _is_cancelled() -> bool:
            try:
                cur = _read_json(rfile)
                return bool(cur.get("cancel_requested") or cur.get("status") == "CANCELLED")
            except Exception:
                return False

        try:
            vid_meta = job.get("video") or {}
            runner_kwargs: Dict[str, Any] = {
                "video_path": video_path,
                "draft_payload": draft,
                "expected_job_id": job_id,
                "expected_video_sha256": vid_meta.get("sha256"),
                "processing_fps": float(rjob.get("processing_fps", 6.0)),
                "confidence_threshold": float(rjob.get("confidence_threshold", 0.35)),
                "confirmation_threshold": int(rjob.get("confirmation_threshold", 3)),
                "unknown_threshold": int(rjob.get("unknown_threshold", 5)),
                "tracking_mode": str(rjob.get("tracking_mode") or TRACKING_MODE_AUTOMATIC),
                "manual_tracks": rjob.get("manual_tracks") or [],
                "progress_callback": _on_progress,
                "cancel_check": _is_cancelled,
            }
            if rjob.get("processing_imgsz") is not None:
                runner_kwargs["processing_imgsz"] = int(rjob["processing_imgsz"])
            timeline = self._replay_runner(**runner_kwargs)

            with lock:
                latest = _read_json(rfile)
                if latest.get("cancel_requested") or latest.get("status") == "CANCELLED":
                    latest["status"] = "CANCELLED"
                    latest["stage_label"] = "Cancelled by administrator during replay"
                    latest["updated_at"] = _utc_now_iso()
                    _atomic_write_json(rfile, latest)
                    return

                _atomic_write_json(tfile, timeline)
                if not os.path.isfile(tfile) or os.path.getsize(tfile) <= 0:
                    raise RuntimeError("Occupancy timeline output could not be persisted cleanly")

                now_iso = _utc_now_iso()
                perf = timeline.get("performance_metrics") or {}
                latest["status"] = "READY"
                latest["stage_label"] = "Occupancy timeline ready for synchronized video playback"
                latest["progress_pct"] = 100
                latest["frames_processed"] = int(perf.get("frames_processed", 0))
                latest["total_sampled_frames"] = int(perf.get("frames_processed", 0))
                latest["transition_count"] = len(timeline.get("transitions") or [])
                latest["latest_snapshot"] = timeline.get("latest_snapshot")
                latest["performance_metrics"] = perf
                latest["error_message"] = None
                latest["completed_at"] = now_iso
                latest["updated_at"] = now_iso
                _atomic_write_json(rfile, latest)

        except ReplayCancelledError:
            with lock:
                try:
                    if os.path.exists(tfile):
                        os.remove(tfile)
                    latest = _read_json(rfile)
                    latest["status"] = "CANCELLED"
                    latest["stage_label"] = "Cancelled by administrator"
                    latest["updated_at"] = _utc_now_iso()
                    _atomic_write_json(rfile, latest)
                except Exception:
                    pass
        except Exception as exc:
            logger.exception("Occupancy replay worker failed for %s/%s", job_id, replay_id)
            with lock:
                try:
                    if os.path.exists(tfile):
                        os.remove(tfile)
                    latest = _read_json(rfile)
                    if latest.get("cancel_requested") or latest.get("status") == "CANCELLED":
                        latest["status"] = "CANCELLED"
                        latest["stage_label"] = "Cancelled by administrator"
                    else:
                        latest["status"] = "FAILED"
                        latest["stage_label"] = "Occupancy replay failed"
                        latest["error_message"] = _sanitize_error_message(str(exc))
                    latest["updated_at"] = _utc_now_iso()
                    _atomic_write_json(rfile, latest)
                except Exception:
                    pass

    def wait_for_replay(self, job_id: str, replay_id: str, timeout: float = 90.0) -> None:
        with self._lock:
            fut = self._futures.get(f"{job_id}:{replay_id}")
        if fut is not None:
            fut.result(timeout=timeout)

    def list_replays(
        self,
        job_id: str,
        *,
        owner_admin_id: int,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> List[Dict[str, Any]]:
        safe_jid = validate_safe_job_id(job_id)
        jdir = self._job_dir(safe_jid, discovery_svc)
        jfile = resolve_safe_storage_path(jdir, "job.json")
        if not os.path.isfile(jfile):
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail=f"Discovery job '{safe_jid}' not found",
            )
        job = _read_json(jfile)
        if int(job.get("owner_admin_id", -1)) != int(owner_admin_id):
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Access denied: you do not own this discovery job",
            )

        rroot = self._replays_root(safe_jid, discovery_svc)
        items: List[Dict[str, Any]] = []
        for entry in os.listdir(rroot):
            if not REPLAY_ID_PATTERN.match(entry):
                continue
            rfile = os.path.join(rroot, entry, "replay_job.json")
            if not os.path.isfile(rfile):
                continue
            try:
                rj = _read_json(rfile)
                rj = self._verify_replay_integrity(safe_jid, entry, rj, discovery_svc)
                items.append(self._public_replay_payload(rj))
            except Exception:
                continue
        items.sort(key=lambda item: item.get("created_at") or "", reverse=True)
        return items

    def get_replay_job(
        self,
        job_id: str,
        replay_id: str,
        *,
        owner_admin_id: int,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> Dict[str, Any]:
        safe_jid = validate_safe_job_id(job_id)
        safe_rid = validate_safe_replay_id(replay_id)
        lock = self._get_lock(f"{safe_jid}:{safe_rid}")
        with lock:
            rjob = self._load_replay_raw(
                safe_jid,
                safe_rid,
                owner_admin_id=owner_admin_id,
                discovery_svc=discovery_svc,
            )
            rjob = self._verify_replay_integrity(safe_jid, safe_rid, rjob, discovery_svc)
            return self._public_replay_payload(rjob)

    def get_replay_timeline(
        self,
        job_id: str,
        replay_id: str,
        *,
        owner_admin_id: int,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> Dict[str, Any]:
        safe_jid = validate_safe_job_id(job_id)
        safe_rid = validate_safe_replay_id(replay_id)
        rjob = self._load_replay_raw(
            safe_jid,
            safe_rid,
            owner_admin_id=owner_admin_id,
            discovery_svc=discovery_svc,
        )
        rjob = self._verify_replay_integrity(safe_jid, safe_rid, rjob, discovery_svc)
        if rjob.get("status") != "READY":
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"Occupancy timeline is unavailable while replay status is '{rjob.get('status')}'",
            )
        tfile = self._timeline_file(safe_jid, safe_rid, discovery_svc)
        return _read_json(tfile)

    def get_replay_snapshot(
        self,
        job_id: str,
        replay_id: str,
        *,
        owner_admin_id: int,
        timestamp_seconds: Optional[float] = None,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> Dict[str, Any]:
        timeline = self.get_replay_timeline(
            job_id,
            replay_id,
            owner_admin_id=owner_admin_id,
            discovery_svc=discovery_svc,
        )
        if timestamp_seconds is None:
            return timeline.get("latest_snapshot") or reconstruct_states_at_timestamp(timeline, 0.0)
        return reconstruct_states_at_timestamp(timeline, float(timestamp_seconds))

    def cancel_replay(
        self,
        job_id: str,
        replay_id: str,
        *,
        owner_admin_id: int,
        discovery_svc: Optional[SpaceDiscoveryService] = None,
    ) -> Dict[str, Any]:
        safe_jid = validate_safe_job_id(job_id)
        safe_rid = validate_safe_replay_id(replay_id)
        lock = self._get_lock(f"{safe_jid}:{safe_rid}")
        with lock:
            rjob = self._load_replay_raw(
                safe_jid,
                safe_rid,
                owner_admin_id=owner_admin_id,
                discovery_svc=discovery_svc,
            )
            current = rjob.get("status")
            if current in REPLAY_NON_CANCELLABLE_STATES:
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail=f"Cannot cancel replay job in '{current}' state",
                )
            rjob["cancel_requested"] = True
            rjob["status"] = "CANCELLED"
            rjob["stage_label"] = "Cancelled by administrator"
            rjob["updated_at"] = _utc_now_iso()
            _atomic_write_json(self._replay_job_file(safe_jid, safe_rid, discovery_svc), rjob)
            return self._public_replay_payload(rjob)

    def shutdown(self, wait: bool = True) -> None:
        self._executor.shutdown(wait=wait)


occupancy_replay_service = OccupancyReplayService()


def get_occupancy_replay_service() -> OccupancyReplayService:
    return occupancy_replay_service
