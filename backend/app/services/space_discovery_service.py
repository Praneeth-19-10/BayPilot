"""
Isolated backend service for Admin Video Upload & AI Parking-Space Discovery.

Security, Lifecycle, and Isolation Guarantees:
- Streams uploads in 64 KB chunks to avoid loading videos into memory.
- Enforces size limits while streaming, verifies file magic/container headers,
  and validates real OpenCV video decoding, dimensions, FPS, frame count, and duration.
- Stores uploaded videos, artifacts, job manifests, and reviewed drafts strictly
  inside the configured isolated discovery storage directory using validated
  server-generated job IDs (`disc-<hex>`) and `os.path.realpath` containment checks.
- Executes CPU-intensive `discover_parking_spaces_from_video()` asynchronously on
  a bounded thread pool (`ThreadPoolExecutor`) so FastAPI stays non-blocking and
  concurrent CPU usage is capped.
- Never writes to `parking_slots`, `camera_slot_mappings`, `cameras`, or live feeds.
"""
from __future__ import annotations

from concurrent.futures import Future, ThreadPoolExecutor
from datetime import datetime, timedelta, timezone
import hashlib
import json
import logging
import math
import os
import re
import shutil
import threading
import uuid
from typing import Any, Callable, Dict, List, Optional, Tuple

import cv2
from fastapi import HTTPException, UploadFile, status
from sqlalchemy.orm import Session

from ai.evaluation.space_discovery import (
    DiscoveryConfig,
    DiscoveryResult,
    SCORE_METHOD_DESCRIPTION,
    STATUS_NEEDS_REVIEW,
    STATUS_PROPOSED,
    STATUS_REJECTED,
    discover_parking_spaces_from_video,
    save_discovery_deliverables,
)
from ai.evaluation.video_replay import _apply_rotation_if_needed, probe_video
from ai.polygon_matcher import find_overlapping_polygons, validate_polygon_coordinates
from backend.app.core.config import settings
from backend.app.database.session import immediate_transaction
from backend.app.models.entities import (
    AuditLog,
    BayType,
    Camera,
    CameraSlotMapping,
    CameraSourceType,
    CameraStatus,
    Floor,
    Mall,
    ParkingSlot,
    ParkingZone,
    PhysicalStatus,
)
from backend.app.services.occupancy_freshness_service import slot_has_active_protection

logger = logging.getLogger("parksmart.space_discovery")

# ---------------------------------------------------------------------------
# Lifecycle & Contract Constants
# ---------------------------------------------------------------------------

JOB_STATES = (
    "UPLOADED",
    "QUEUED",
    "ANALYZING",
    "REVIEW_REQUIRED",
    "COMPLETED",
    "FAILED",
    "CANCELLED",
)
NON_CANCELLABLE_STATES = frozenset({"REVIEW_REQUIRED", "COMPLETED", "FAILED", "CANCELLED"})
ACTIVE_DUPLICATE_STATES = frozenset({"UPLOADED", "QUEUED", "ANALYZING", "REVIEW_REQUIRED", "COMPLETED"})

DECISION_ACCEPTED = "ACCEPTED"
DECISION_CORRECTED = "CORRECTED_AND_ACCEPTED"
DECISION_MANUAL_ADDED = "MANUAL_ADDED"
DECISION_NEEDS_REVIEW = "NEEDS_REVIEW"
DECISION_REJECTED = "REJECTED"
VALID_ADMIN_DECISIONS = frozenset({
    DECISION_ACCEPTED,
    DECISION_CORRECTED,
    DECISION_MANUAL_ADDED,
    DECISION_NEEDS_REVIEW,
    DECISION_REJECTED,
})

ALLOWED_VIDEO_EXTENSIONS = frozenset({"mp4", "mov", "m4v", "avi", "mkv"})
PROCESSING_VERSION = "space_discovery_v2"

ARTIFACT_FILENAMES: Dict[str, str] = {
    "thumbnail": "00_video_thumbnail.jpg",
    "representative_frame": "01_original_representative_frame.png",
    "line_detection": "02_parking_line_detection.png",
    "segment_grouping": "03_line_segment_grouping.png",
    "candidate_polygons": "04_candidate_polygons.png",
    "candidate_scores": "05_candidate_ids_and_scores.png",
    "rejected_review": "06_rejected_and_review_candidates.png",
    "consolidated_layout": "07_final_consolidated_layout.png",
    "manifest_json": "08_candidate_manifest.json",
    "report_md": "09_discovery_report.md",
}

REQUIRED_COMPLETION_ARTIFACTS = (
    "representative_frame",
    "line_detection",
    "segment_grouping",
    "candidate_polygons",
    "candidate_scores",
    "rejected_review",
    "consolidated_layout",
    "manifest_json",
)

JOB_ID_PATTERN = re.compile(r"^disc-[a-f0-9]{12,32}$")
UPLOAD_SESSION_PATTERN = re.compile(r"^upl-[a-f0-9]{12,32}$")
UPLOAD_CHUNK_BYTES = 65536

_NON_VIDEO_MAGIC_PREFIXES = (
    b"\x89PNG\r\n\x1a\n",  # PNG
    b"%PDF-",              # PDF
    b"\xff\xd8\xff",       # JPEG
    b"GIF87a",             # GIF
    b"GIF89a",             # GIF
    b"PK\x03\x04",         # ZIP/Office/APK
    b"MZ",                 # PE/EXE
    b"\x7fELF",            # ELF binary
    b"OggS",               # OGG
    b"fLaC",               # FLAC
    b"<!DOC",              # HTML
    b"<html",              # HTML
)

_ISOBMFF_ATOMS = frozenset({b"ftyp", b"moov", b"mdat", b"free", b"wide", b"skip", b"pnot"})


# ---------------------------------------------------------------------------
# Path Safety & Serialization Helpers
# ---------------------------------------------------------------------------

def resolve_safe_storage_path(base_dir: str, *parts: str) -> str:
    """
    Resolve a child path inside `base_dir` while strictly preventing directory
    traversal, drive-letter injection, null bytes, or symlink escapes.
    """
    base_real = os.path.realpath(base_dir)
    if not parts:
        raise ValueError("Storage relative path cannot be empty")

    cleaned_parts: List[str] = []
    for raw_part in parts:
        if not isinstance(raw_part, str) or not raw_part:
            raise ValueError("Invalid storage path segment")
        if "\x00" in raw_part or "/" in raw_part or "\\" in raw_part or ":" in raw_part:
            raise ValueError("Path separators or special characters are prohibited in path segments")
        if raw_part in (".", "..") or os.path.isabs(raw_part):
            raise ValueError("Path traversal segment is prohibited")
        cleaned_parts.append(raw_part)

    target_real = os.path.realpath(os.path.join(base_real, *cleaned_parts))
    try:
        common = os.path.commonpath([base_real, target_real])
    except ValueError as exc:
        raise ValueError("Storage path escapes configured root") from exc
    if common != base_real or target_real == base_real:
        raise ValueError("Storage path escapes configured root")
    return target_real


def validate_safe_job_id(job_id: str) -> str:
    if not isinstance(job_id, str) or not JOB_ID_PATTERN.match(job_id):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Invalid discovery job identifier",
        )
    return job_id


def validate_safe_upload_session_id(upload_session_id: str) -> str:
    if not isinstance(upload_session_id, str) or not UPLOAD_SESSION_PATTERN.match(upload_session_id):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Invalid chunked upload session identifier",
        )
    return upload_session_id


def sanitize_display_filename(filename: Optional[str]) -> str:
    if not filename:
        return "uploaded_video.mp4"
    # Strip both POSIX and Windows directory components safely
    base = filename.replace("\\", "/").split("/")[-1].strip()
    cleaned = re.sub(r"[^A-Za-z0-9._ -]+", "_", base).strip(". ")
    if not cleaned:
        return "uploaded_video.mp4"
    return cleaned[:120]


def _utc_now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


def _atomic_write_json(path: str, payload: Dict[str, Any]) -> None:
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp_path = f"{path}.{uuid.uuid4().hex[:8]}.tmp"
    with open(tmp_path, "w", encoding="utf-8") as fh:
        json.dump(payload, fh, indent=2)
    os.replace(tmp_path, path)


def _read_json(path: str) -> Dict[str, Any]:
    with open(path, "r", encoding="utf-8") as fh:
        return json.load(fh)


def _sanitize_error_message(raw_message: str) -> str:
    """Strip filesystem paths cleanly before surfacing failure summaries via API."""
    text = str(raw_message or "Space discovery failed cleanly")
    text = re.sub(r"[A-Za-z]:\\[^\s'\"]+", "<storage_path>", text)
    text = re.sub(r"/[^\s'\"]+/[^\s'\"]+", "<storage_path>", text)
    return text[:400]


def _inspect_container_header(file_path: str, declared_ext: str) -> str:
    """
    Validate actual container header magic bytes independently of MIME types.
    Returns normalized container label or raises HTTPException(400/415).
    """
    with open(file_path, "rb") as fh:
        header = fh.read(64)

    if len(header) < 12:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Uploaded file is too small or empty to be a valid video recording",
        )

    header_lower = header.lstrip().lower()
    for sig in _NON_VIDEO_MAGIC_PREFIXES:
        if header.startswith(sig) or header_lower.startswith(sig.lower()):
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="File content does not match a supported video container",
            )

    if header.startswith(b"{") or header.startswith(b"["):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Uploaded content appears to be text/JSON rather than a video file",
        )

    # Check printable ASCII text files disguised as .mp4/.avi/.mov
    sample = header[:32]
    if all((32 <= b <= 126 or b in (9, 10, 13)) for b in sample) and not header.startswith(b"RIFF"):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Uploaded file contains plain text rather than binary video streams",
        )

    if declared_ext == "avi":
        if not (header[:4] == b"RIFF" and header[8:12] == b"AVI "):
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Invalid AVI file content: missing RIFF/AVI container header",
            )
        return "AVI"

    if declared_ext == "mkv":
        if header[:4] != b"\x1a\x45\xdf\xa3":
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Invalid MKV file content: missing EBML/Matroska container header",
            )
        return "MKV"

    if declared_ext in ("mp4", "mov", "m4v"):
        atom_type = header[4:8]
        if atom_type not in _ISOBMFF_ATOMS:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"Invalid {declared_ext.upper()} file content: unrecognized ISO-BMFF/QuickTime container header",
            )
        return declared_ext.upper()

    raise HTTPException(
        status_code=status.HTTP_415_UNSUPPORTED_MEDIA_TYPE,
        detail=f"Unsupported video format '.{declared_ext}'. Supported formats: MP4, MOV, M4V, AVI, MKV.",
    )


def _probe_and_verify_video_content(
    file_path: str,
    max_duration_seconds: float,
    *,
    thumbnail_out_path: Optional[str] = None,
) -> Dict[str, Any]:
    """
    Validate stream readability, codec, dimensions, rotation metadata, VFR timing,
    duration limits, and decode an oriented preview thumbnail safely.
    """
    try:
        props = probe_video(file_path)
    except ValueError as exc:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=str(exc),
        ) from exc

    if props.width < 16 or props.height < 16:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Invalid or corrupted video resolution ({props.width}x{props.height})",
        )
    if props.duration_seconds > max_duration_seconds:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=(
                f"Video duration ({props.duration_seconds:.1f}s) exceeds maximum allowed "
                f"limit of {max_duration_seconds:.0f}s"
            ),
        )

    if thumbnail_out_path:
        cap = cv2.VideoCapture(file_path)
        try:
            coded_w = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
            coded_h = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
            ori_meta = float(cap.get(cv2.CAP_PROP_ORIENTATION_META))
            auto_oriented = bool(cap.get(cv2.CAP_PROP_ORIENTATION_AUTO) >= 0.5)
            thumb_frame = None
            for _ in range(8):
                ok, raw_f = cap.read()
                if ok and raw_f is not None and raw_f.size > 0:
                    thumb_frame = _apply_rotation_if_needed(
                        raw_f,
                        rotation_degrees=props.rotation_degrees,
                        coded_w=coded_w,
                        coded_h=coded_h,
                        auto_oriented=auto_oriented,
                        cv_ori_meta=ori_meta,
                    )
                    break
            if thumb_frame is not None:
                os.makedirs(os.path.dirname(thumbnail_out_path), exist_ok=True)
                th, tw = thumb_frame.shape[:2]
                if max(tw, th) > 640:
                    scale = 640.0 / float(max(tw, th))
                    thumb_frame = cv2.resize(
                        thumb_frame,
                        (max(16, int(round(tw * scale))), max(16, int(round(th * scale)))),
                        interpolation=cv2.INTER_AREA,
                    )
                cv2.imwrite(thumbnail_out_path, thumb_frame, [cv2.IMWRITE_JPEG_QUALITY, 85])
        finally:
            cap.release()

    return {
        "width": int(props.width),
        "height": int(props.height),
        "fps": round(float(props.fps), 4),
        "frame_count": int(props.total_frames),
        "duration_seconds": round(float(props.duration_seconds), 3),
        "codec": props.codec,
        "rotation_degrees": int(props.rotation_degrees),
        "is_vfr": bool(props.is_vfr),
        "is_portrait": bool(props.height > props.width),
        "aspect_ratio": round(float(props.width) / float(max(1, props.height)), 3),
        "corrupt_frames_skipped": int(props.corrupt_frames_skipped),
    }


# ---------------------------------------------------------------------------
# Service Implementation
# ---------------------------------------------------------------------------

DiscoveryRunnerFn = Callable[..., DiscoveryResult]


class SpaceDiscoveryService:
    """
    Thread-safe isolated manager for uploaded videos, background space discovery
    jobs, visual artifacts, and administrator draft layouts.
    """

    def __init__(
        self,
        storage_dir: Optional[str] = None,
        max_upload_mb: Optional[int] = None,
        max_duration_seconds: Optional[float] = None,
        max_concurrent_jobs: Optional[int] = None,
        max_queued_jobs: Optional[int] = None,
        retention_hours: Optional[int] = None,
        discovery_runner: Optional[DiscoveryRunnerFn] = None,
        max_upload_bytes: Optional[int] = None,
    ) -> None:
        self._explicit_storage_dir = storage_dir
        self._explicit_max_upload_mb = max_upload_mb
        self._explicit_max_upload_bytes = max_upload_bytes
        self._explicit_max_duration_seconds = max_duration_seconds
        self._explicit_max_concurrent_jobs = max_concurrent_jobs
        self._explicit_max_queued_jobs = max_queued_jobs
        self._explicit_retention_hours = retention_hours
        self._discovery_runner = discovery_runner or discover_parking_spaces_from_video

        self._lock = threading.RLock()
        self._job_locks: Dict[str, threading.Lock] = {}
        self._futures: Dict[str, Future] = {}
        workers = self.max_concurrent_jobs
        self._executor = ThreadPoolExecutor(max_workers=workers, thread_name_prefix="baypilot-disc")

    @property
    def storage_dir(self) -> str:
        return self._explicit_storage_dir or settings.DISCOVERY_STORAGE_DIR

    @property
    def max_upload_mb(self) -> int:
        val = self._explicit_max_upload_mb if self._explicit_max_upload_mb is not None else settings.DISCOVERY_MAX_UPLOAD_MB
        return int(val)

    @property
    def max_upload_bytes(self) -> int:
        if self._explicit_max_upload_bytes is not None:
            return int(self._explicit_max_upload_bytes)
        return self.max_upload_mb * 1024 * 1024

    @property
    def max_duration_seconds(self) -> float:
        val = (
            self._explicit_max_duration_seconds
            if self._explicit_max_duration_seconds is not None
            else settings.DISCOVERY_MAX_DURATION_SECONDS
        )
        return float(val)

    @property
    def max_concurrent_jobs(self) -> int:
        val = (
            self._explicit_max_concurrent_jobs
            if self._explicit_max_concurrent_jobs is not None
            else settings.DISCOVERY_MAX_CONCURRENT_JOBS
        )
        return max(1, int(val))

    @property
    def max_queued_jobs(self) -> int:
        val = (
            self._explicit_max_queued_jobs
            if self._explicit_max_queued_jobs is not None
            else settings.DISCOVERY_MAX_QUEUED_JOBS
        )
        return max(1, int(val))

    @property
    def retention_hours(self) -> int:
        val = (
            self._explicit_retention_hours
            if self._explicit_retention_hours is not None
            else settings.DISCOVERY_RETENTION_HOURS
        )
        return max(1, int(val))

    def _jobs_root(self) -> str:
        root = os.path.realpath(self.storage_dir)
        jobs_dir = os.path.join(root, "jobs")
        staging_dir = os.path.join(root, "_staging")
        os.makedirs(jobs_dir, exist_ok=True)
        os.makedirs(staging_dir, exist_ok=True)
        return jobs_dir

    def _staging_root(self) -> str:
        self._jobs_root()
        return os.path.realpath(os.path.join(self.storage_dir, "_staging"))

    def _chunk_uploads_root(self) -> str:
        path = os.path.realpath(os.path.join(self.storage_dir, "_chunk_uploads"))
        os.makedirs(path, exist_ok=True)
        return path

    def _get_job_lock(self, job_id: str) -> threading.Lock:
        with self._lock:
            if job_id not in self._job_locks:
                self._job_locks[job_id] = threading.Lock()
            return self._job_locks[job_id]

    def _job_dir(self, job_id: str) -> str:
        safe_id = validate_safe_job_id(job_id)
        return resolve_safe_storage_path(self._jobs_root(), safe_id)

    def _job_file(self, job_id: str) -> str:
        return resolve_safe_storage_path(self._job_dir(job_id), "job.json")

    def _draft_file(self, job_id: str) -> str:
        return resolve_safe_storage_path(self._job_dir(job_id), "draft.json")

    def _artifacts_dir(self, job_id: str) -> str:
        return resolve_safe_storage_path(self._job_dir(job_id), "artifacts")

    def _load_job_raw(self, job_id: str, owner_admin_id: Optional[int] = None) -> Dict[str, Any]:
        job_path = self._job_file(job_id)
        if not os.path.isfile(job_path):
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail=f"Discovery job '{job_id}' not found",
            )
        job = _read_json(job_path)
        if owner_admin_id is not None and int(job.get("owner_admin_id", -1)) != int(owner_admin_id):
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Access denied: you do not own this discovery job",
            )
        return job

    def _artifacts_valid_for_job(self, job_id: str) -> bool:
        try:
            art_dir = self._artifacts_dir(job_id)
        except ValueError:
            return False
        if not os.path.isdir(art_dir):
            return False
        for key in REQUIRED_COMPLETION_ARTIFACTS:
            fname = ARTIFACT_FILENAMES[key]
            fpath = resolve_safe_storage_path(art_dir, fname)
            if not os.path.isfile(fpath) or os.path.getsize(fpath) <= 0:
                return False
        return True

    def _verify_and_sync_job_integrity(self, job_id: str, job: Dict[str, Any]) -> Dict[str, Any]:
        """Never report REVIEW_REQUIRED or COMPLETED if required output artifacts are missing."""
        current_status = job.get("status")
        if current_status in ("REVIEW_REQUIRED", "COMPLETED"):
            is_manual = str(job.get("mapping_mode") or "").upper() == "MANUAL"
            has_draft = os.path.isfile(self._draft_file(job_id))
            if is_manual and has_draft:
                return job
            if not self._artifacts_valid_for_job(job_id):
                job["status"] = "FAILED"
                job["stage_label"] = "Missing discovery artifacts"
                job["error_message"] = "Discovery artifacts are missing or corrupted; re-run analysis."
                job["updated_at"] = _utc_now_iso()
                _atomic_write_json(self._job_file(job_id), job)
        return job

    def _public_job_payload(self, job: Dict[str, Any], include_candidates: bool = True) -> Dict[str, Any]:
        job_id = job["job_id"]
        draft_summary = None
        draft_path = self._draft_file(job_id)
        if os.path.isfile(draft_path):
            try:
                draft = _read_json(draft_path)
                draft_summary = {
                    "draft_id": draft.get("draft_id"),
                    "map_id": draft.get("map_id") or f"map-{job_id}",
                    "map_name": draft.get("map_name") or job.get("map_name"),
                    "workflow_type": draft.get("workflow_type") or job.get("workflow_type"),
                    "publication_status": draft.get("publication_status", "REVIEWED"),
                    "mapping_version": draft.get("mapping_version", 1),
                    "mapping_source": draft.get("mapping_source"),
                    "reference_timestamp_seconds": draft.get("reference_timestamp_seconds"),
                    "approved_count": len(draft.get("approved_bays", [])),
                    "rejected_count": len(draft.get("rejected_entries", [])),
                    "pending_count": len(draft.get("pending_entries", [])),
                    "overlapping_pairs_count": len(draft.get("overlapping_pairs", []) or []),
                    "reviewed_at": draft.get("reviewed_at"),
                    "approved_at": draft.get("approved_at"),
                    "published_at": draft.get("published_at"),
                    "published_slot_count": len(draft.get("published_slot_ids", []) or []),
                    "reviewer_email": (draft.get("reviewer") or {}).get("email"),
                    "is_production_mapping": bool(draft.get("is_production_mapping", False)),
                }
            except Exception:
                draft_summary = None

        artifact_urls: Dict[str, str] = {}
        art_dir = self._artifacts_dir(job_id)
        thumb_path = os.path.join(art_dir, ARTIFACT_FILENAMES["thumbnail"])
        if os.path.isfile(thumb_path) and os.path.getsize(thumb_path) > 0:
            artifact_urls["thumbnail"] = f"/api/admin/space-discovery/jobs/{job_id}/artifacts/thumbnail"
        if job.get("status") in ("REVIEW_REQUIRED", "COMPLETED") and self._artifacts_valid_for_job(job_id):
            for key, fname in ARTIFACT_FILENAMES.items():
                try:
                    fpath = resolve_safe_storage_path(art_dir, fname)
                except ValueError:
                    continue
                if os.path.isfile(fpath) and os.path.getsize(fpath) > 0:
                    artifact_urls[key] = f"/api/admin/space-discovery/jobs/{job_id}/artifacts/{key}"

        pub_status = job.get("publication_status") or (draft_summary["publication_status"] if draft_summary else "DRAFT")
        lifecycle_stage = job.get("lifecycle_stage")
        if not lifecycle_stage:
            st = job.get("status")
            if pub_status == "PUBLISHED":
                lifecycle_stage = "PUBLISHED"
            elif pub_status == "APPROVED":
                lifecycle_stage = "APPROVED"
            elif st == "QUEUED":
                lifecycle_stage = "PREPROCESSING"
            elif st == "ANALYZING":
                lifecycle_stage = "ANALYSING"
            elif st in ("REVIEW_REQUIRED", "COMPLETED"):
                lifecycle_stage = "REVIEW_REQUIRED"
            else:
                lifecycle_stage = st or "UPLOADED"

        summary = job.get("discovery_summary") or {}
        candidates_list = job.get("candidates", []) or []
        candidate_count = int(
            job.get("candidate_count")
            if job.get("candidate_count") is not None
            else summary.get("total_candidates", len(candidates_list))
        )
        approved_count = (
            draft_summary["approved_count"]
            if draft_summary is not None
            else int(job.get("approved_count") or 0)
        )
        rejected_count = (
            draft_summary["rejected_count"]
            if draft_summary is not None
            else int(job.get("rejected_count") or summary.get("rejected_count", 0))
        )

        payload: Dict[str, Any] = {
            "job_id": job_id,
            "map_id": (draft_summary or {}).get("map_id") or job.get("map_id") or f"map-{job_id}",
            "map_name": (draft_summary or {}).get("map_name") or job.get("map_name"),
            "workflow_type": (draft_summary or {}).get("workflow_type") or job.get("workflow_type"),
            "mapping_mode": job.get("mapping_mode"),
            "mapping_version": (draft_summary or {}).get("mapping_version") or job.get("mapping_version"),
            "status": job.get("status"),
            "lifecycle_stage": lifecycle_stage,
            "processing_version": job.get("processing_version") or PROCESSING_VERSION,
            "stage_label": job.get("stage_label"),
            "progress_pct": job.get("progress_pct", 0),
            "cancel_requested": bool(job.get("cancel_requested", False)),
            "duplicate_reused": bool(job.get("duplicate_reused", False)),
            "mall_id": job.get("mall_id"),
            "mall_name": job.get("mall_name"),
            "floor_id": job.get("floor_id"),
            "floor_code": job.get("floor_code"),
            "floor_name": job.get("floor_name"),
            "video": job.get("video"),
            "video_url": f"/api/admin/space-discovery/jobs/{job_id}/video",
            "discovery_summary": job.get("discovery_summary"),
            "suitability": job.get("suitability") or summary.get("suitability"),
            "requires_admin_assisted_mapping": bool(
                job.get("requires_admin_assisted_mapping")
                or summary.get("requires_admin_assisted_mapping", False)
            ),
            "candidate_count": candidate_count,
            "approved_count": approved_count,
            "rejected_count": rejected_count,
            "rows": job.get("rows", []),
            "temporal_sampling": job.get("temporal_sampling"),
            "score_method": SCORE_METHOD_DESCRIPTION,
            "prototype_disclaimer": (
                "Offline AI-assisted boundary discovery prototype output. Proposal scores are "
                "heuristic geometric metrics (NOT calibrated probabilities). Drafts are isolated "
                "from production parking slots and camera mappings."
            ),
            "artifact_urls": artifact_urls,
            "publication_status": pub_status,
            "draft_summary": draft_summary,
            "error_message": job.get("error_message"),
            "created_at": job.get("created_at"),
            "updated_at": job.get("updated_at"),
            "completed_at": job.get("completed_at"),
        }
        if include_candidates:
            payload["candidates"] = candidates_list
        return payload

    def get_public_config(self) -> Dict[str, Any]:
        return {
            "max_upload_mb": self.max_upload_mb,
            "max_upload_bytes": self.max_upload_bytes,
            "max_duration_seconds": self.max_duration_seconds,
            "max_concurrent_jobs": self.max_concurrent_jobs,
            "allowed_extensions": sorted(ALLOWED_VIDEO_EXTENSIONS),
            "lifecycle_states": list(JOB_STATES),
            "processing_version": PROCESSING_VERSION,
            "chunked_upload_supported": True,
            "recommended_chunk_bytes": 512 * 1024,
            "score_method": SCORE_METHOD_DESCRIPTION,
            "prototype_disclaimer": (
                "Offline AI-assisted boundary discovery only. Draft layouts do NOT create "
                "production ParkingSlot or CameraSlotMapping records."
            ),
        }

    def cleanup_expired_jobs(self) -> int:
        """Delete abandoned UPLOADED/FAILED/CANCELLED jobs and expired chunk sessions older than retention_hours."""
        jobs_root = self._jobs_root()
        cutoff = datetime.now(timezone.utc) - timedelta(hours=self.retention_hours)
        removed = 0
        for entry in os.listdir(jobs_root):
            if not JOB_ID_PATTERN.match(entry):
                continue
            jdir = os.path.join(jobs_root, entry)
            jfile = os.path.join(jdir, "job.json")
            if not os.path.isdir(jdir) or not os.path.isfile(jfile):
                continue
            try:
                job = _read_json(jfile)
                if job.get("status") not in ("UPLOADED", "FAILED", "CANCELLED"):
                    continue
                if os.path.isfile(os.path.join(jdir, "draft.json")):
                    continue
                updated_raw = job.get("updated_at") or job.get("created_at")
                if not updated_raw:
                    continue
                updated_dt = datetime.fromisoformat(updated_raw.replace("Z", "+00:00"))
                if updated_dt.tzinfo is None:
                    updated_dt = updated_dt.replace(tzinfo=timezone.utc)
                if updated_dt < cutoff:
                    shutil.rmtree(jdir, ignore_errors=True)
                    removed += 1
            except Exception:
                continue

        chunk_root = self._chunk_uploads_root()
        for entry in os.listdir(chunk_root):
            sdir = os.path.join(chunk_root, entry)
            sfile = os.path.join(sdir, "session.json")
            if not os.path.isdir(sdir) or not os.path.isfile(sfile):
                continue
            try:
                meta = _read_json(sfile)
                updated_raw = meta.get("updated_at") or meta.get("created_at")
                if not updated_raw:
                    continue
                updated_dt = datetime.fromisoformat(updated_raw.replace("Z", "+00:00"))
                if updated_dt.tzinfo is None:
                    updated_dt = updated_dt.replace(tzinfo=timezone.utc)
                if updated_dt < cutoff:
                    shutil.rmtree(sdir, ignore_errors=True)
                    removed += 1
            except Exception:
                continue
        return removed

    def _validate_facility_context(
        self,
        db: Session,
        mall_id: Optional[int],
        floor_id: Optional[int],
    ) -> Tuple[Optional[Mall], Optional[Floor]]:
        mall: Optional[Mall] = None
        floor: Optional[Floor] = None

        if mall_id is not None:
            mall = db.query(Mall).filter(Mall.id == mall_id, Mall.is_active == True).first()
            if not mall:
                raise HTTPException(
                    status_code=status.HTTP_404_NOT_FOUND,
                    detail=f"Facility with ID {mall_id} does not exist",
                )

        if floor_id is not None:
            floor = db.query(Floor).filter(Floor.id == floor_id, Floor.is_active == True).first()
            if not floor:
                raise HTTPException(
                    status_code=status.HTTP_404_NOT_FOUND,
                    detail=f"Floor with ID {floor_id} does not exist",
                )
            if mall_id is not None and int(floor.mall_id) != int(mall_id):
                raise HTTPException(
                    status_code=status.HTTP_400_BAD_REQUEST,
                    detail=f"Floor {floor_id} does not belong to facility {mall_id}",
                )
            if mall is None:
                mall = db.query(Mall).filter(Mall.id == floor.mall_id, Mall.is_active == True).first()
                if not mall:
                    raise HTTPException(
                        status_code=status.HTTP_404_NOT_FOUND,
                        detail=f"Facility for floor {floor_id} does not exist or is inactive",
                    )

        return mall, floor

    def _find_duplicate_active_job(
        self,
        owner_admin_id: int,
        video_sha256: str,
        mall_id: Optional[int],
        floor_id: Optional[int],
    ) -> Optional[Dict[str, Any]]:
        jobs_root = self._jobs_root()
        for entry in os.listdir(jobs_root):
            if not JOB_ID_PATTERN.match(entry):
                continue
            jfile = os.path.join(jobs_root, entry, "job.json")
            if not os.path.isfile(jfile):
                continue
            try:
                job = _read_json(jfile)
            except Exception:
                continue
            if int(job.get("owner_admin_id", -1)) != int(owner_admin_id):
                continue
            if job.get("status") not in ACTIVE_DUPLICATE_STATES:
                continue
            if job.get("mall_id") != mall_id or job.get("floor_id") != floor_id:
                continue
            vid = job.get("video") or {}
            if vid.get("sha256") != video_sha256:
                continue
            # Ensure video file still exists cleanly (and artifacts if REVIEW_REQUIRED/COMPLETED)
            stored_name = vid.get("stored_filename")
            if not stored_name:
                continue
            try:
                vpath = resolve_safe_storage_path(os.path.join(jobs_root, entry), stored_name)
            except ValueError:
                continue
            if not os.path.isfile(vpath):
                continue
            if job.get("status") in ("REVIEW_REQUIRED", "COMPLETED") and not self._artifacts_valid_for_job(entry):
                continue
            return job
        return None

    def _finalize_uploaded_video_file(
        self,
        *,
        temp_path: str,
        staged_thumb_path: str,
        display_name: str,
        ext: str,
        total_bytes: int,
        video_sha256: str,
        owner_admin_id: int,
        owner_admin_email: str,
        mall: Optional[Mall],
        floor: Optional[Floor],
        allow_duplicate: bool,
        workflow_type: Optional[str] = None,
        map_name: Optional[str] = None,
    ) -> Dict[str, Any]:
        container_label = _inspect_container_header(temp_path, ext)
        probe_info = _probe_and_verify_video_content(
            temp_path,
            self.max_duration_seconds,
            thumbnail_out_path=staged_thumb_path,
        )

        eff_mall_id = mall.id if mall else None
        eff_floor_id = floor.id if floor else None

        if not allow_duplicate:
            existing = self._find_duplicate_active_job(
                owner_admin_id=owner_admin_id,
                video_sha256=video_sha256,
                mall_id=eff_mall_id,
                floor_id=eff_floor_id,
            )
            if existing is not None:
                reused = dict(existing)
                reused["duplicate_reused"] = True
                return self._public_job_payload(reused, include_candidates=True)

        job_id = f"disc-{uuid.uuid4().hex[:16]}"
        job_dir = self._job_dir(job_id)
        os.makedirs(job_dir, exist_ok=True)
        artifacts_dir = self._artifacts_dir(job_id)
        os.makedirs(artifacts_dir, exist_ok=True)

        stored_filename = f"source_video.{ext}"
        final_video_path = resolve_safe_storage_path(job_dir, stored_filename)
        os.replace(temp_path, final_video_path)

        if staged_thumb_path and os.path.isfile(staged_thumb_path):
            final_thumb_path = resolve_safe_storage_path(artifacts_dir, ARTIFACT_FILENAMES["thumbnail"])
            os.replace(staged_thumb_path, final_thumb_path)

        now_iso = _utc_now_iso()
        clean_wf = (workflow_type or "").strip().upper() or None
        clean_map_name = (map_name or "").strip()[:120] or None
        job_record: Dict[str, Any] = {
            "job_id": job_id,
            "map_id": f"map-{job_id}",
            "map_name": clean_map_name,
            "workflow_type": clean_wf,
            "owner_admin_id": int(owner_admin_id),
            "owner_admin_email": owner_admin_email,
            "status": "UPLOADED",
            "lifecycle_stage": "VALIDATING",
            "processing_version": PROCESSING_VERSION,
            "stage_label": "Video validated & ready for AI boundary discovery",
            "progress_pct": 15,
            "cancel_requested": False,
            "duplicate_reused": False,
            "mall_id": eff_mall_id,
            "mall_name": mall.name if mall else None,
            "floor_id": eff_floor_id,
            "floor_code": floor.floor_code if floor else None,
            "floor_name": floor.name if floor else None,
            "video": {
                "original_filename": display_name,
                "stored_filename": stored_filename,
                "format": container_label,
                "codec": probe_info.get("codec"),
                "size_bytes": total_bytes,
                "sha256": video_sha256,
                "width": probe_info["width"],
                "height": probe_info["height"],
                "fps": probe_info["fps"],
                "frame_count": probe_info["frame_count"],
                "duration_seconds": probe_info["duration_seconds"],
                "rotation_degrees": probe_info.get("rotation_degrees", 0),
                "is_vfr": probe_info.get("is_vfr", False),
                "is_portrait": probe_info.get("is_portrait", False),
                "aspect_ratio": probe_info.get("aspect_ratio"),
                "corrupt_frames_skipped": probe_info.get("corrupt_frames_skipped", 0),
            },
            "discovery_summary": None,
            "suitability": None,
            "requires_admin_assisted_mapping": False,
            "rows": [],
            "temporal_sampling": None,
            "candidates": [],
            "error_message": None,
            "created_at": now_iso,
            "updated_at": now_iso,
            "completed_at": None,
        }
        _atomic_write_json(self._job_file(job_id), job_record)
        return self._public_job_payload(job_record, include_candidates=True)

    async def handle_video_upload(
        self,
        upload_file: UploadFile,
        *,
        owner_admin_id: int,
        owner_admin_email: str,
        db: Session,
        mall_id: Optional[int] = None,
        floor_id: Optional[int] = None,
        allow_duplicate: bool = False,
    ) -> Dict[str, Any]:
        self.cleanup_expired_jobs()
        mall, floor = self._validate_facility_context(db, mall_id, floor_id)

        raw_name = upload_file.filename or ""
        display_name = sanitize_display_filename(raw_name)
        ext = display_name.rsplit(".", 1)[-1].lower() if "." in display_name else ""
        if ext not in ALLOWED_VIDEO_EXTENSIONS:
            raise HTTPException(
                status_code=status.HTTP_415_UNSUPPORTED_MEDIA_TYPE,
                detail=f"Unsupported video format '.{ext or 'unknown'}'. Supported formats: MP4, MOV, M4V, AVI, MKV.",
            )

        staging_dir = self._staging_root()
        stage_token = uuid.uuid4().hex
        temp_path = resolve_safe_storage_path(staging_dir, f"stage_{stage_token}.{ext}")
        staged_thumb_path = resolve_safe_storage_path(staging_dir, f"thumb_{stage_token}.jpg")
        max_bytes = self.max_upload_bytes

        total_bytes = 0
        sha256_hash = hashlib.sha256()

        try:
            with open(temp_path, "wb") as out_fh:
                while True:
                    chunk = await upload_file.read(UPLOAD_CHUNK_BYTES)
                    if not chunk:
                        break
                    total_bytes += len(chunk)
                    if total_bytes > max_bytes:
                        raise HTTPException(
                            status_code=status.HTTP_413_CONTENT_TOO_LARGE,
                            detail=(
                                f"Uploaded file exceeds maximum allowed size of "
                                f"{self.max_upload_mb} MB"
                            ),
                        )
                    sha256_hash.update(chunk)
                    out_fh.write(chunk)

            if total_bytes == 0:
                raise HTTPException(
                    status_code=status.HTTP_400_BAD_REQUEST,
                    detail="Uploaded video file is empty (0 bytes)",
                )

            video_sha256 = sha256_hash.hexdigest().upper()
            return self._finalize_uploaded_video_file(
                temp_path=temp_path,
                staged_thumb_path=staged_thumb_path,
                display_name=display_name,
                ext=ext,
                total_bytes=total_bytes,
                video_sha256=video_sha256,
                owner_admin_id=owner_admin_id,
                owner_admin_email=owner_admin_email,
                mall=mall,
                floor=floor,
                allow_duplicate=allow_duplicate,
            )
        finally:
            for stale_path in (temp_path, staged_thumb_path):
                if os.path.exists(stale_path):
                    try:
                        os.remove(stale_path)
                    except Exception:
                        pass

    def init_chunked_upload(
        self,
        *,
        owner_admin_id: int,
        db: Session,
        filename: str,
        total_bytes: int,
        sha256: Optional[str] = None,
        mall_id: Optional[int] = None,
        floor_id: Optional[int] = None,
        chunk_size: int = 512 * 1024,
        allow_duplicate: bool = False,
        workflow_type: Optional[str] = None,
        map_name: Optional[str] = None,
    ) -> Dict[str, Any]:
        self.cleanup_expired_jobs()
        mall, floor = self._validate_facility_context(db, mall_id, floor_id)

        display_name = sanitize_display_filename(filename)
        ext = display_name.rsplit(".", 1)[-1].lower() if "." in display_name else ""
        if ext not in ALLOWED_VIDEO_EXTENSIONS:
            raise HTTPException(
                status_code=status.HTTP_415_UNSUPPORTED_MEDIA_TYPE,
                detail=f"Unsupported video format '.{ext or 'unknown'}'. Supported formats: MP4, MOV, M4V, AVI, MKV.",
            )
        if total_bytes <= 0:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Uploaded video file is empty (0 bytes)",
            )
        if total_bytes > self.max_upload_bytes:
            raise HTTPException(
                status_code=status.HTTP_413_CONTENT_TOO_LARGE,
                detail=f"Uploaded file exceeds maximum allowed size of {self.max_upload_mb} MB",
            )

        clean_sha = (sha256 or "").strip().upper() or None
        if clean_sha and not re.match(r"^[A-F0-9]{64}$", clean_sha):
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="sha256 must be a 64-character hex SHA-256 digest",
            )

        if clean_sha and not allow_duplicate:
            existing = self._find_duplicate_active_job(
                owner_admin_id=owner_admin_id,
                video_sha256=clean_sha,
                mall_id=mall.id if mall else None,
                floor_id=floor.id if floor else None,
            )
            if existing is not None:
                reused = dict(existing)
                reused["duplicate_reused"] = True
                return {
                    "upload_session_id": None,
                    "duplicate_reused": True,
                    "bytes_received": int(total_bytes),
                    "total_bytes": int(total_bytes),
                    "chunk_size_recommended": max(65536, min(int(chunk_size or 524288), 2 * 1024 * 1024)),
                    "job": self._public_job_payload(reused, include_candidates=True),
                }

        upload_session_id = f"upl-{uuid.uuid4().hex[:16]}"
        sdir = resolve_safe_storage_path(self._chunk_uploads_root(), upload_session_id)
        os.makedirs(sdir, exist_ok=True)
        part_path = resolve_safe_storage_path(sdir, f"upload.{ext}.part")
        with open(part_path, "wb"):
            pass

        now_iso = _utc_now_iso()
        eff_chunk = max(65536, min(int(chunk_size or 524288), 2 * 1024 * 1024))
        meta = {
            "upload_session_id": upload_session_id,
            "owner_admin_id": int(owner_admin_id),
            "filename": display_name,
            "ext": ext,
            "total_size_bytes": int(total_bytes),
            "bytes_received": 0,
            "sha256_expected": clean_sha,
            "mall_id": mall.id if mall else None,
            "floor_id": floor.id if floor else None,
            "allow_duplicate": bool(allow_duplicate),
            "workflow_type": (workflow_type or "").strip().upper() or None,
            "map_name": (map_name or "").strip()[:120] or None,
            "part_filename": f"upload.{ext}.part",
            "created_at": now_iso,
            "updated_at": now_iso,
        }
        _atomic_write_json(resolve_safe_storage_path(sdir, "session.json"), meta)
        return {
            "upload_session_id": upload_session_id,
            "duplicate_reused": False,
            "bytes_received": 0,
            "total_bytes": int(total_bytes),
            "chunk_size_recommended": eff_chunk,
            "job": None,
        }

    def receive_upload_chunk(
        self,
        upload_session_id: str,
        *,
        owner_admin_id: int,
        offset: int,
        chunk_bytes: bytes,
    ) -> Dict[str, Any]:
        safe_sid = validate_safe_upload_session_id(upload_session_id)
        sdir = resolve_safe_storage_path(self._chunk_uploads_root(), safe_sid)
        sfile = resolve_safe_storage_path(sdir, "session.json")
        if not os.path.isfile(sfile):
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Chunked upload session not found")

        lock = self._get_job_lock(safe_sid)
        with lock:
            meta = _read_json(sfile)
            if int(meta.get("owner_admin_id", -1)) != int(owner_admin_id):
                raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Not authorized for this upload session")

            expected_total = int(meta["total_size_bytes"])
            if offset < 0 or offset > expected_total:
                raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Invalid chunk byte offset")
            if not chunk_bytes:
                raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Empty upload chunk")
            if offset + len(chunk_bytes) > expected_total or offset + len(chunk_bytes) > self.max_upload_bytes:
                raise HTTPException(
                    status_code=status.HTTP_413_CONTENT_TOO_LARGE,
                    detail="Chunk exceeds declared or maximum allowed upload size",
                )

            part_path = resolve_safe_storage_path(sdir, meta["part_filename"])
            current_size = os.path.getsize(part_path) if os.path.isfile(part_path) else 0
            # Allow idempotent retry of the same or earlier contiguous chunk offset without duplicating bytes
            if offset > current_size:
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail=f"Out-of-order upload chunk: expected offset <= {current_size}, got {offset}",
                )

            with open(part_path, "r+b" if os.path.isfile(part_path) else "wb") as fh:
                fh.seek(offset)
                fh.write(chunk_bytes)

            new_size = max(current_size, offset + len(chunk_bytes))
            meta["bytes_received"] = int(new_size)
            meta["updated_at"] = _utc_now_iso()
            _atomic_write_json(sfile, meta)
            return {
                "upload_session_id": safe_sid,
                "bytes_received": int(new_size),
                "total_size_bytes": expected_total,
                "complete": new_size >= expected_total,
            }

    def complete_chunked_upload(
        self,
        upload_session_id: str,
        *,
        owner_admin_id: int,
        owner_admin_email: str,
        db: Session,
        expected_sha256: Optional[str] = None,
        allow_duplicate: bool = False,
    ) -> Dict[str, Any]:
        safe_sid = validate_safe_upload_session_id(upload_session_id)
        sdir = resolve_safe_storage_path(self._chunk_uploads_root(), safe_sid)
        sfile = resolve_safe_storage_path(sdir, "session.json")
        if not os.path.isfile(sfile):
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Chunked upload session not found")

        meta = _read_json(sfile)
        if int(meta.get("owner_admin_id", -1)) != int(owner_admin_id):
            raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Not authorized for this upload session")

        part_path = resolve_safe_storage_path(sdir, meta["part_filename"])
        if not os.path.isfile(part_path):
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Uploaded partial video file missing")

        actual_size = os.path.getsize(part_path)
        expected_total = int(meta["total_size_bytes"])
        if actual_size != expected_total:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"Incomplete upload: received {actual_size} of {expected_total} bytes",
            )

        sha256_hash = hashlib.sha256()
        with open(part_path, "rb") as fh:
            while True:
                buf = fh.read(UPLOAD_CHUNK_BYTES)
                if not buf:
                    break
                sha256_hash.update(buf)
        actual_sha = sha256_hash.hexdigest().upper()

        expected_sha = (expected_sha256 or meta.get("sha256_expected") or "").strip().upper() or None
        if expected_sha and actual_sha != expected_sha:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Upload integrity checksum mismatch (SHA-256 verification failed)",
            )

        mall, floor = self._validate_facility_context(db, meta.get("mall_id"), meta.get("floor_id"))
        staged_thumb_path = resolve_safe_storage_path(sdir, "thumb.jpg")
        ready_path = resolve_safe_storage_path(sdir, f"upload.{meta['ext']}")
        os.replace(part_path, ready_path)
        try:
            payload = self._finalize_uploaded_video_file(
                temp_path=ready_path,
                staged_thumb_path=staged_thumb_path,
                display_name=meta["filename"],
                ext=meta["ext"],
                total_bytes=actual_size,
                video_sha256=actual_sha,
                owner_admin_id=owner_admin_id,
                owner_admin_email=owner_admin_email,
                mall=mall,
                floor=floor,
                allow_duplicate=bool(allow_duplicate or meta.get("allow_duplicate", False)),
                workflow_type=meta.get("workflow_type"),
                map_name=meta.get("map_name"),
            )
            return payload
        finally:
            shutil.rmtree(sdir, ignore_errors=True)

    def fork_manual_map_from_job(
        self,
        source_job_id: str,
        *,
        owner_admin_id: int,
        owner_admin_email: str,
        db: Session,
        mall_id: Optional[int] = None,
        floor_id: Optional[int] = None,
        map_name: Optional[str] = None,
    ) -> Dict[str, Any]:
        """Create a fresh isolated NEW_MAP session reusing the video from an existing job."""
        safe_src_id = validate_safe_job_id(source_job_id)
        src_job = self._load_job_raw(safe_src_id, owner_admin_id=owner_admin_id)
        src_vid = src_job.get("video") or {}
        stored_name = src_vid.get("stored_filename")
        if not stored_name:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Source video recording not found")
        src_vpath = resolve_safe_storage_path(self._job_dir(safe_src_id), stored_name)
        if not os.path.isfile(src_vpath):
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Source video file missing from storage")

        eff_mall_id = mall_id if mall_id is not None else src_job.get("mall_id")
        eff_floor_id = floor_id if floor_id is not None else src_job.get("floor_id")
        mall, floor = self._validate_facility_context(db, eff_mall_id, eff_floor_id)

        new_job_id = f"disc-{uuid.uuid4().hex[:16]}"
        new_job_dir = self._job_dir(new_job_id)
        os.makedirs(new_job_dir, exist_ok=True)
        new_art_dir = self._artifacts_dir(new_job_id)
        os.makedirs(new_art_dir, exist_ok=True)

        dst_vpath = resolve_safe_storage_path(new_job_dir, stored_name)
        shutil.copy2(src_vpath, dst_vpath)

        src_thumb = resolve_safe_storage_path(self._artifacts_dir(safe_src_id), ARTIFACT_FILENAMES["thumbnail"])
        if os.path.isfile(src_thumb):
            shutil.copy2(src_thumb, resolve_safe_storage_path(new_art_dir, ARTIFACT_FILENAMES["thumbnail"]))

        now_iso = _utc_now_iso()
        clean_name = (map_name or "").strip()[:120] or f"Manual Map ({src_vid.get('original_filename') or new_job_id[-6:]})"
        job_record: Dict[str, Any] = {
            "job_id": new_job_id,
            "map_id": f"map-{new_job_id}",
            "map_name": clean_name,
            "workflow_type": "NEW_MAP",
            "mapping_mode": "MANUAL",
            "source_video_job_id": safe_src_id,
            "owner_admin_id": int(owner_admin_id),
            "owner_admin_email": owner_admin_email,
            "status": "UPLOADED",
            "lifecycle_stage": "VALIDATING",
            "processing_version": PROCESSING_VERSION,
            "stage_label": "Video ready for New Map 4-corner bay creation",
            "progress_pct": 15,
            "cancel_requested": False,
            "duplicate_reused": False,
            "mall_id": mall.id if mall else eff_mall_id,
            "mall_name": mall.name if mall else src_job.get("mall_name"),
            "floor_id": floor.id if floor else eff_floor_id,
            "floor_code": floor.floor_code if floor else src_job.get("floor_code"),
            "floor_name": floor.name if floor else src_job.get("floor_name"),
            "video": dict(src_vid),
            "discovery_summary": None,
            "suitability": None,
            "requires_admin_assisted_mapping": False,
            "rows": [],
            "temporal_sampling": None,
            "candidates": [],
            "error_message": None,
            "created_at": now_iso,
            "updated_at": now_iso,
            "completed_at": None,
        }
        _atomic_write_json(self._job_file(new_job_id), job_record)
        return self._public_job_payload(job_record, include_candidates=True)

    def cancel_chunked_upload(self, upload_session_id: str, *, owner_admin_id: int) -> Dict[str, Any]:
        safe_sid = validate_safe_upload_session_id(upload_session_id)
        sdir = resolve_safe_storage_path(self._chunk_uploads_root(), safe_sid)
        sfile = resolve_safe_storage_path(sdir, "session.json")
        if os.path.isfile(sfile):
            meta = _read_json(sfile)
            if int(meta.get("owner_admin_id", -1)) != int(owner_admin_id):
                raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Not authorized for this upload session")
        shutil.rmtree(sdir, ignore_errors=True)
        return {"upload_session_id": safe_sid, "cancelled": True}

    def _count_queued_or_analyzing(self) -> int:
        jobs_root = self._jobs_root()
        active = 0
        for entry in os.listdir(jobs_root):
            if not JOB_ID_PATTERN.match(entry):
                continue
            jfile = os.path.join(jobs_root, entry, "job.json")
            if not os.path.isfile(jfile):
                continue
            try:
                job = _read_json(jfile)
                if job.get("status") in ("QUEUED", "ANALYZING"):
                    active += 1
            except Exception:
                continue
        return active

    def start_analysis(
        self,
        job_id: str,
        *,
        owner_admin_id: int,
        sample_count: int = 12,
    ) -> Dict[str, Any]:
        safe_id = validate_safe_job_id(job_id)
        bounded_samples = max(4, min(int(sample_count or 12), 24))
        jlock = self._get_job_lock(safe_id)
        with jlock:
            job = self._load_job_raw(safe_id, owner_admin_id=owner_admin_id)
            job = self._verify_and_sync_job_integrity(safe_id, job)
            current = job.get("status")

            # Idempotent guard against duplicate /analyze submissions
            if current in ("QUEUED", "ANALYZING", "REVIEW_REQUIRED", "COMPLETED"):
                return self._public_job_payload(job, include_candidates=True)

            if current in ("CANCELLED", "FAILED"):
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail=f"Discovery job in state '{current}' cannot be analyzed",
                )

            if self._count_queued_or_analyzing() >= self.max_queued_jobs:
                raise HTTPException(
                    status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                    detail="Too many concurrent parking-space discovery jobs are queued. Try again shortly.",
                )

            job["status"] = "QUEUED"
            job["lifecycle_stage"] = "PREPROCESSING"
            job["stage_label"] = "Queued for background geometric boundary discovery"
            job["progress_pct"] = 25
            job["cancel_requested"] = False
            job["error_message"] = None
            job["updated_at"] = _utc_now_iso()
            _atomic_write_json(self._job_file(safe_id), job)

            future = self._executor.submit(self._run_discovery_worker, safe_id, bounded_samples)
            with self._lock:
                self._futures[safe_id] = future

            return self._public_job_payload(job, include_candidates=True)

    def retry_analysis(
        self,
        job_id: str,
        *,
        owner_admin_id: int,
        sample_count: int = 12,
    ) -> Dict[str, Any]:
        safe_id = validate_safe_job_id(job_id)
        jlock = self._get_job_lock(safe_id)
        with jlock:
            job = self._load_job_raw(safe_id, owner_admin_id=owner_admin_id)
            vid = job.get("video") or {}
            stored_name = vid.get("stored_filename")
            if not stored_name or not os.path.isfile(resolve_safe_storage_path(self._job_dir(safe_id), stored_name)):
                raise HTTPException(
                    status_code=status.HTTP_404_NOT_FOUND,
                    detail="Source video file is missing and cannot be retried",
                )
            current = job.get("status")
            if current in ("QUEUED", "ANALYZING"):
                return self._public_job_payload(job, include_candidates=True)
            if current not in ("FAILED", "CANCELLED", "UPLOADED"):
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail=f"Retry is only supported for UPLOADED, FAILED, or CANCELLED jobs (current: {current})",
                )
            job["status"] = "UPLOADED"
            job["lifecycle_stage"] = "VALIDATING"
            job["cancel_requested"] = False
            job["error_message"] = None
            job["updated_at"] = _utc_now_iso()
            _atomic_write_json(self._job_file(safe_id), job)

        return self.start_analysis(safe_id, owner_admin_id=owner_admin_id, sample_count=sample_count)

    def _run_discovery_worker(self, job_id: str, sample_count: int) -> None:
        jlock = self._get_job_lock(job_id)
        with jlock:
            try:
                job = self._load_job_raw(job_id)
            except Exception:
                return

            if job.get("cancel_requested") or job.get("status") == "CANCELLED":
                job["status"] = "CANCELLED"
                job["lifecycle_stage"] = "CANCELLED"
                job["stage_label"] = "Cancelled before analysis began"
                job["updated_at"] = _utc_now_iso()
                _atomic_write_json(self._job_file(job_id), job)
                return

            video_meta = job.get("video") or {}
            stored_name = video_meta.get("stored_filename")
            expected_sha = video_meta.get("sha256")
            job["status"] = "ANALYZING"
            job["lifecycle_stage"] = "ANALYSING"
            job["stage_label"] = "Extracting painted pavement lines & temporal persistence"
            job["progress_pct"] = 55
            job["updated_at"] = _utc_now_iso()
            _atomic_write_json(self._job_file(job_id), job)

        try:
            job_dir = self._job_dir(job_id)
            video_path = resolve_safe_storage_path(job_dir, stored_name)
            artifacts_dir = self._artifacts_dir(job_id)
            os.makedirs(artifacts_dir, exist_ok=True)

            cfg = DiscoveryConfig(sample_count=sample_count)
            result: DiscoveryResult = self._discovery_runner(
                video_path,
                config=cfg,
                expected_sha256=expected_sha,
            )

            # Check cancellation right after compute step
            with jlock:
                latest = self._load_job_raw(job_id)
                if latest.get("cancel_requested") or latest.get("status") == "CANCELLED":
                    latest["status"] = "CANCELLED"
                    latest["lifecycle_stage"] = "CANCELLED"
                    latest["stage_label"] = "Cancelled by administrator during analysis"
                    latest["updated_at"] = _utc_now_iso()
                    _atomic_write_json(self._job_file(job_id), latest)
                    return

            allow_manual_assisted = (
                result is not None
                and result.frame_width > 0
                and result.frame_height > 0
                and result.median_frame is not None
                and bool(result.errors)
                and set(result.errors).issubset({
                    "NO_PARKING_LINE_SEGMENTS_DETECTED",
                    "CAMERA_MOTION_UNSUITABLE_FOR_AUTO_DISCOVERY",
                })
            )
            if result is None or ((result.errors and not allow_manual_assisted) or result.frame_width <= 0 or result.frame_height <= 0):
                err_txt = "; ".join(result.errors) if (result and result.errors) else "Discovery engine produced empty frame metrics"
                with jlock:
                    latest = self._load_job_raw(job_id)
                    if not latest.get("cancel_requested"):
                        latest["status"] = "FAILED"
                        latest["lifecycle_stage"] = "FAILED"
                        latest["stage_label"] = "Space discovery failed"
                        latest["error_message"] = _sanitize_error_message(err_txt)
                        latest["updated_at"] = _utc_now_iso()
                        _atomic_write_json(self._job_file(job_id), latest)
                return

            # Render visual deliverables & manifest inside isolated artifact folder
            save_discovery_deliverables(result, artifacts_dir)
            if not self._artifacts_valid_for_job(job_id):
                raise RuntimeError("One or more required visual discovery artifacts were not saved")

            manifest = result.to_manifest_dict()
            summary = manifest.get("summary") or {}
            suitability = manifest.get("suitability") or summary.get("suitability")
            manual_assisted = bool(
                allow_manual_assisted
                or manifest.get("requires_admin_assisted_mapping")
                or summary.get("requires_admin_assisted_mapping", False)
            )
            cands = manifest.get("candidates", []) or []

            with jlock:
                latest = self._load_job_raw(job_id)
                if latest.get("cancel_requested") or latest.get("status") == "CANCELLED":
                    # Wipe artifacts cleanly if cancelled right before commit so cancelled never impersonates success
                    shutil.rmtree(artifacts_dir, ignore_errors=True)
                    os.makedirs(artifacts_dir, exist_ok=True)
                    latest["status"] = "CANCELLED"
                    latest["lifecycle_stage"] = "CANCELLED"
                    latest["stage_label"] = "Cancelled by administrator"
                    latest["updated_at"] = _utc_now_iso()
                    _atomic_write_json(self._job_file(job_id), latest)
                    return

                latest["status"] = "REVIEW_REQUIRED"
                latest["lifecycle_stage"] = "REVIEW_REQUIRED"
                latest["processing_version"] = PROCESSING_VERSION
                latest["stage_label"] = (
                    "Manual-assisted mapping required — review frame & add/adjust bays"
                    if (manual_assisted or not cands)
                    else "Discovery complete — awaiting administrator polygon review"
                )
                latest["progress_pct"] = 90
                latest["discovery_summary"] = summary
                latest["suitability"] = suitability
                latest["requires_admin_assisted_mapping"] = manual_assisted
                latest["candidate_count"] = len(cands)
                latest["rejected_count"] = int(summary.get("rejected_count", 0))
                latest["rows"] = manifest.get("rows", [])
                latest["temporal_sampling"] = manifest.get("temporal_sampling")
                latest["candidates"] = cands
                latest["error_message"] = None
                latest["updated_at"] = _utc_now_iso()
                _atomic_write_json(self._job_file(job_id), latest)
        except Exception as exc:
            logger.exception("Space discovery worker failed for job %s", job_id)
            with jlock:
                try:
                    latest = self._load_job_raw(job_id)
                    if latest.get("cancel_requested") or latest.get("status") == "CANCELLED":
                        latest["status"] = "CANCELLED"
                        latest["stage_label"] = "Cancelled by administrator"
                    else:
                        latest["status"] = "FAILED"
                        latest["stage_label"] = "Discovery analysis failed"
                        latest["error_message"] = _sanitize_error_message(str(exc))
                    latest["updated_at"] = _utc_now_iso()
                    _atomic_write_json(self._job_file(job_id), latest)
                except Exception:
                    pass

    def wait_for_job(self, job_id: str, timeout: float = 30.0) -> None:
        """Await background discovery worker future (used in isolated tests)."""
        with self._lock:
            fut = self._futures.get(job_id)
        if fut is not None:
            fut.result(timeout=timeout)

    def get_job(self, job_id: str, *, owner_admin_id: int) -> Dict[str, Any]:
        safe_id = validate_safe_job_id(job_id)
        jlock = self._get_job_lock(safe_id)
        with jlock:
            job = self._load_job_raw(safe_id, owner_admin_id=owner_admin_id)
            job = self._verify_and_sync_job_integrity(safe_id, job)
            return self._public_job_payload(job, include_candidates=True)

    def list_jobs(
        self,
        *,
        owner_admin_id: int,
        db: Session,
        mall_id: Optional[int] = None,
        limit: int = 20,
    ) -> List[Dict[str, Any]]:
        if mall_id is not None:
            self._validate_facility_context(db, mall_id, None)

        jobs_root = self._jobs_root()
        items: List[Dict[str, Any]] = []
        for entry in os.listdir(jobs_root):
            if not JOB_ID_PATTERN.match(entry):
                continue
            jfile = os.path.join(jobs_root, entry, "job.json")
            if not os.path.isfile(jfile):
                continue
            try:
                job = _read_json(jfile)
            except Exception:
                continue
            if int(job.get("owner_admin_id", -1)) != int(owner_admin_id):
                continue
            if mall_id is not None and job.get("mall_id") != mall_id:
                continue
            job = self._verify_and_sync_job_integrity(entry, job)
            items.append(self._public_job_payload(job, include_candidates=False))

        items.sort(key=lambda item: item.get("created_at") or "", reverse=True)
        return items[: max(1, min(int(limit), 100))]

    def cancel_job(self, job_id: str, *, owner_admin_id: int) -> Dict[str, Any]:
        safe_id = validate_safe_job_id(job_id)
        jlock = self._get_job_lock(safe_id)
        with jlock:
            job = self._load_job_raw(safe_id, owner_admin_id=owner_admin_id)
            current = job.get("status")
            if current in NON_CANCELLABLE_STATES:
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail=f"Cannot cancel job in '{current}' state",
                )

            job["cancel_requested"] = True
            job["status"] = "CANCELLED"
            job["stage_label"] = "Cancelled by administrator"
            job["updated_at"] = _utc_now_iso()
            _atomic_write_json(self._job_file(safe_id), job)
            return self._public_job_payload(job, include_candidates=True)

    def get_video_file_info(self, job_id: str, *, owner_admin_id: int) -> Tuple[str, str]:
        safe_id = validate_safe_job_id(job_id)
        job = self._load_job_raw(safe_id, owner_admin_id=owner_admin_id)
        vid = job.get("video") or {}
        stored_name = vid.get("stored_filename")
        if not stored_name:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Video recording not found")
        vpath = resolve_safe_storage_path(self._job_dir(safe_id), stored_name)
        if not os.path.isfile(vpath):
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Video recording file missing")
        ext = stored_name.rsplit(".", 1)[-1].lower()
        media_type = {
            "mp4": "video/mp4",
            "m4v": "video/x-m4v",
            "avi": "video/x-msvideo",
            "mov": "video/quicktime",
            "mkv": "video/x-matroska",
        }.get(ext, "application/octet-stream")
        return vpath, media_type

    def extract_job_frame_jpeg(
        self,
        job_id: str,
        *,
        owner_admin_id: int,
        timestamp_seconds: float = 0.0,
        max_side: int = 1280,
    ) -> bytes:
        safe_id = validate_safe_job_id(job_id)
        job = self._load_job_raw(safe_id, owner_admin_id=owner_admin_id)
        vid = job.get("video") or {}
        stored_name = vid.get("stored_filename")
        if not stored_name:
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Video recording not found")
        vpath = resolve_safe_storage_path(self._job_dir(safe_id), stored_name)
        if not os.path.isfile(vpath):
            raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Video recording file missing")

        duration = max(0.0, float(vid.get("duration_seconds") or 0.0))
        target_sec = max(0.0, float(timestamp_seconds))
        if duration > 0.0:
            target_sec = min(target_sec, max(0.0, duration - 0.04))

        cap = cv2.VideoCapture(vpath)
        if not cap.isOpened():
            raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_CONTENT, detail="Unable to open video for frame extraction")
        try:
            coded_w = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
            coded_h = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
            ori_meta = float(cap.get(cv2.CAP_PROP_ORIENTATION_META))
            auto_oriented = bool(cap.get(cv2.CAP_PROP_ORIENTATION_AUTO) >= 0.5)
            fps = float(cap.get(cv2.CAP_PROP_FPS) or vid.get("fps") or 25.0)
            rotation_deg = int(vid.get("rotation_degrees") or 0)
            if target_sec > 0.0:
                cap.set(cv2.CAP_PROP_POS_MSEC, target_sec * 1000.0)
            ok, frame = cap.read()
            if (not ok or frame is None or frame.size == 0) and fps > 0:
                cap.set(cv2.CAP_PROP_POS_FRAMES, max(0, int(round(target_sec * fps))))
                ok, frame = cap.read()
            if (not ok or frame is None or frame.size == 0):
                cap.set(cv2.CAP_PROP_POS_FRAMES, 0)
                ok, frame = cap.read()
            if not ok or frame is None or frame.size == 0:
                raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_CONTENT, detail="Failed to decode requested video frame")
            frame = _apply_rotation_if_needed(
                frame,
                rotation_degrees=rotation_deg,
                coded_w=coded_w,
                coded_h=coded_h,
                auto_oriented=auto_oriented,
                cv_ori_meta=ori_meta,
            )
            fh, fw = frame.shape[:2]
            if max(fw, fh) > max_side:
                scale = float(max_side) / float(max(fw, fh))
                frame = cv2.resize(
                    frame,
                    (max(16, int(round(fw * scale))), max(16, int(round(fh * scale)))),
                    interpolation=cv2.INTER_AREA,
                )
            enc_ok, buf = cv2.imencode(".jpg", frame, [cv2.IMWRITE_JPEG_QUALITY, 86])
            if not enc_ok:
                raise HTTPException(status_code=status.HTTP_500_INTERNAL_SERVER_ERROR, detail="Failed to encode extracted video frame")
            return bytes(buf)
        finally:
            cap.release()

    def get_artifact_path(self, job_id: str, artifact_key: str, *, owner_admin_id: int) -> Tuple[str, str]:
        safe_id = validate_safe_job_id(job_id)
        if artifact_key not in ARTIFACT_FILENAMES:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="Requested discovery artifact key is not valid",
            )
        job = self._load_job_raw(safe_id, owner_admin_id=owner_admin_id)
        if artifact_key != "thumbnail" and job.get("status") not in ("REVIEW_REQUIRED", "COMPLETED"):
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail="Discovery artifacts are not available in the current job state",
            )
        fname = ARTIFACT_FILENAMES[artifact_key]
        fpath = resolve_safe_storage_path(self._artifacts_dir(safe_id), fname)
        if not os.path.isfile(fpath):
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="Requested discovery artifact missing from storage",
            )
        if fname.endswith(".png"):
            mtype = "image/png"
        elif fname.endswith(".jpg") or fname.endswith(".jpeg"):
            mtype = "image/jpeg"
        elif fname.endswith(".json"):
            mtype = "application/json"
        else:
            mtype = "text/markdown; charset=utf-8"
        return fpath, mtype

    def validate_candidate_polygon(
        self,
        job_id: str,
        *,
        owner_admin_id: int,
        polygon_norm: Any,
        other_polygons: Optional[List[Any]] = None,
    ) -> Dict[str, Any]:
        safe_id = validate_safe_job_id(job_id)
        job = self._load_job_raw(safe_id, owner_admin_id=owner_admin_id)
        vid = job.get("video") or {}
        width = int(vid.get("width") or 0)
        height = int(vid.get("height") or 0)
        frame_shape = (height, width) if width > 0 and height > 0 else None

        is_valid, parsed, reason = validate_polygon_coordinates(polygon_norm, frame_shape=frame_shape)
        overlaps: List[Dict[str, Any]] = []
        if is_valid and parsed is not None and other_polygons:
            labeled = [("ACTIVE", parsed)] + [
                (f"BAY-{idx + 1}", op) for idx, op in enumerate(other_polygons) if isinstance(op, list) and len(op) >= 3
            ]
            overlaps = [
                o for o in find_overlapping_polygons(labeled, iou_threshold=0.20)
                if o["bay_a"] == "ACTIVE" or o["bay_b"] == "ACTIVE"
            ]
        return {
            "valid": bool(is_valid) and not overlaps,
            "reason": reason or ("OVERLAPPING_BAY_POLYGON" if overlaps else None),
            "normalized_polygon": parsed,
            "overlaps": overlaps,
        }

    def save_draft(
        self,
        job_id: str,
        *,
        owner_admin_id: int,
        owner_admin_email: str,
        db: Session,
        mall_id: Optional[int],
        floor_id: Optional[int],
        camera_id: Optional[int] = None,
        camera_code: Optional[str] = None,
        reference_timestamp_seconds: Optional[float] = None,
        reject_overlaps: bool = False,
        decisions: List[Dict[str, Any]],
        manual_bays: Optional[List[Dict[str, Any]]] = None,
        notes: Optional[str] = None,
        map_name: Optional[str] = None,
        workflow_type: Optional[str] = None,
    ) -> Dict[str, Any]:
        safe_id = validate_safe_job_id(job_id)
        mall, floor = self._validate_facility_context(db, mall_id, floor_id)

        jlock = self._get_job_lock(safe_id)
        with jlock:
            job = self._load_job_raw(safe_id, owner_admin_id=owner_admin_id)
            job = self._verify_and_sync_job_integrity(safe_id, job)

            if job.get("status") not in ("UPLOADED", "NEEDS_MANUAL_MAPPING", "REVIEW_REQUIRED", "COMPLETED"):
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail=f"Draft cannot be saved when job is in '{job.get('status')}' state",
                )
            if job.get("status") in ("UPLOADED", "NEEDS_MANUAL_MAPPING") and not (decisions or manual_bays):
                raise HTTPException(
                    status_code=status.HTTP_400_BAD_REQUEST,
                    detail="Draw or submit at least one manual parking bay before saving a draft",
                )

            # Determine target mall/floor preserving initial context if caller omitted override
            eff_mall_id = mall.id if mall else job.get("mall_id")
            eff_floor_id = floor.id if floor else job.get("floor_id")
            eff_mall_name = mall.name if mall else job.get("mall_name")
            eff_floor_code = floor.floor_code if floor else job.get("floor_code")
            eff_floor_name = floor.name if floor else job.get("floor_name")

            if eff_mall_id is not None and eff_floor_id is not None:
                mall_chk, floor_chk = self._validate_facility_context(db, eff_mall_id, eff_floor_id)
                eff_mall_name = mall_chk.name if mall_chk else eff_mall_name
                eff_floor_code = floor_chk.floor_code if floor_chk else eff_floor_code
                eff_floor_name = floor_chk.name if floor_chk else eff_floor_name

            candidates = job.get("candidates", [])
            by_id = {c["candidate_id"]: c for c in candidates}

            vid = job.get("video") or {}
            width = int(vid.get("width") or 0)
            height = int(vid.get("height") or 0)
            frame_shape = (height, width) if width > 0 and height > 0 else None

            submitted_by_id: Dict[str, Dict[str, Any]] = {}
            inline_manual_items: List[Dict[str, Any]] = []
            valid_bay_types = {b.value for b in BayType}
            for item in decisions:
                cid = str(item.get("candidate_id") or "").strip()
                dec = str(item.get("decision") or "").strip().upper()
                if dec not in VALID_ADMIN_DECISIONS:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail=f"Invalid admin decision '{dec}' for '{cid}'",
                    )
                raw_slot_code = (item.get("slot_code") or "").strip().upper() or None
                raw_bay_type = (item.get("bay_type") or "").strip().lower() or None
                if raw_bay_type is not None and raw_bay_type not in valid_bay_types:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail=f"Invalid bay_type '{raw_bay_type}' for '{cid}'",
                    )
                if dec == DECISION_MANUAL_ADDED or (cid.upper().startswith("MAN-") and cid not in by_id):
                    inline_manual_items.append({
                        "candidate_id": cid or f"MAN-{len(inline_manual_items) + 1:03d}",
                        "polygon_norm": item.get("corrected_polygon_norm") or item.get("polygon_norm"),
                        "slot_code": raw_slot_code,
                        "bay_type": raw_bay_type or BayType.STANDARD.value,
                        "zone_id": item.get("zone_id"),
                        "angle_deg": item.get("angle_deg"),
                        "initial_status": (item.get("initial_status") or "").strip().upper() or None,
                        "note": (item.get("note") or "").strip() or None,
                    })
                    continue
                if cid not in by_id:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail=f"Unknown candidate_id '{cid}' for discovery job",
                    )
                if cid in submitted_by_id:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail=f"Duplicate review decision submitted for candidate '{cid}'",
                    )
                submitted_by_id[cid] = {
                    "candidate_id": cid,
                    "decision": dec,
                    "corrected_polygon_norm": item.get("corrected_polygon_norm"),
                    "slot_code": raw_slot_code,
                    "bay_type": raw_bay_type,
                    "zone_id": item.get("zone_id"),
                    "angle_deg": item.get("angle_deg"),
                    "initial_status": (item.get("initial_status") or "").strip().upper() or None,
                    "note": (item.get("note") or "").strip() or None,
                }

            is_new_map_wf = (
                str(workflow_type or job.get("workflow_type") or "").strip().upper() == "NEW_MAP"
            )
            all_manual_inputs = list(inline_manual_items)
            for mb in (manual_bays or []):
                raw_bay_type = (mb.get("bay_type") or "").strip().lower() or BayType.STANDARD.value
                if raw_bay_type not in valid_bay_types:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail=f"Invalid bay_type '{raw_bay_type}' for manual bay",
                    )
                raw_code = (mb.get("slot_code") or "").strip()
                fmt_code = (raw_code if is_new_map_wf else raw_code.upper()) or None
                all_manual_inputs.append({
                    "candidate_id": str(mb.get("candidate_id") or f"MAN-{len(all_manual_inputs) + 1:03d}").strip(),
                    "polygon_norm": mb.get("polygon_norm"),
                    "slot_code": fmt_code,
                    "bay_type": raw_bay_type,
                    "zone_id": mb.get("zone_id"),
                    "angle_deg": mb.get("angle_deg"),
                    "initial_status": (mb.get("initial_status") or "").strip().upper() or None,
                    "note": (mb.get("note") or "").strip() or None,
                })

            now_iso = _utc_now_iso()
            approved_bays: List[Dict[str, Any]] = []
            rejected_entries: List[Dict[str, Any]] = []
            pending_entries: List[Dict[str, Any]] = []
            decision_records: List[Dict[str, Any]] = []
            validation_failures: List[str] = []

            draft_counter = 1
            for c in candidates:
                cid = c["candidate_id"]
                orig_norm = c["polygon_norm"]
                sub = submitted_by_id.get(cid)

                if sub is not None:
                    dec = sub["decision"]
                    corr_norm = sub["corrected_polygon_norm"]
                    custom_slot_code = sub["slot_code"]
                    custom_bay_type = sub["bay_type"] or BayType.STANDARD.value
                    custom_zone_id = sub["zone_id"]
                    note = sub["note"]
                else:
                    # Unexplicitly reviewed candidates NEVER auto-promote to accepted draft bays
                    if c.get("status") == STATUS_REJECTED:
                        dec = DECISION_REJECTED
                        note = ", ".join(c.get("review_reasons") or ["AI rejected geometry"])
                    else:
                        dec = DECISION_NEEDS_REVIEW
                        note = "Pending explicit administrator review"
                    corr_norm = None
                    custom_slot_code = None
                    custom_bay_type = BayType.STANDARD.value
                    custom_zone_id = None

                if dec == DECISION_CORRECTED:
                    if not corr_norm:
                        validation_failures.append(f"{cid}: corrected_polygon_norm is required for CORRECTED_AND_ACCEPTED")
                        continue
                    target_poly = corr_norm
                else:
                    target_poly = orig_norm

                is_valid, parsed_poly, reason = validate_polygon_coordinates(target_poly, frame_shape=frame_shape)

                if dec in (DECISION_ACCEPTED, DECISION_CORRECTED) and not is_valid:
                    validation_failures.append(f"{cid}: {reason}")
                    continue

                geo_result = {
                    "valid": bool(is_valid),
                    "reason": reason,
                }

                base_entry = {
                    "candidate_id": cid,
                    "row_id": c.get("row_id"),
                    "ai_original_status": c.get("status"),
                    "proposal_score": c.get("proposal_score"),
                    "score_method": c.get("score_method"),
                    "decision": dec,
                    "original_polygon_norm": orig_norm,
                    "corrected_polygon_norm": parsed_poly if (dec == DECISION_CORRECTED and is_valid) else corr_norm,
                    "active_polygon_norm": parsed_poly if is_valid else target_poly,
                    "geometry_validation": geo_result,
                    "slot_code": custom_slot_code,
                    "bay_type": custom_bay_type,
                    "zone_id": custom_zone_id,
                    "angle_deg": sub.get("angle_deg") if sub is not None else None,
                    "initial_status": sub.get("initial_status") if sub is not None else None,
                    "ai_occupancy_state": c.get("ai_occupancy_state", "UNKNOWN"),
                    "detected_vehicle_class": c.get("detected_vehicle_class"),
                    "detected_vehicle_confidence": c.get("detected_vehicle_confidence"),
                    "note": note,
                    "review_timestamp": now_iso,
                    "reviewer_id": int(owner_admin_id),
                    "reviewer_email": owner_admin_email,
                }
                decision_records.append(base_entry)

                if dec in (DECISION_ACCEPTED, DECISION_CORRECTED):
                    draft_slot_id = f"DRAFT-A{draft_counter:02d}"
                    draft_counter += 1
                    approved_bays.append({
                        **base_entry,
                        "draft_slot_id": draft_slot_id,
                        "slot_code": custom_slot_code or draft_slot_id,
                        "is_production_mapping": False,
                    })
                elif dec == DECISION_REJECTED:
                    rejected_entries.append(base_entry)
                else:
                    pending_entries.append(base_entry)

            manual_seen_ids = set()
            for mb_idx, mb in enumerate(all_manual_inputs, start=1):
                mcid = mb["candidate_id"] or f"MAN-{mb_idx:03d}"
                if mcid in manual_seen_ids:
                    mcid = f"{mcid}-{mb_idx}"
                manual_seen_ids.add(mcid)
                poly = mb.get("polygon_norm")
                if not poly:
                    validation_failures.append(f"{mcid}: polygon_norm is required for manual bay")
                    continue
                is_valid, parsed_poly, reason = validate_polygon_coordinates(poly, frame_shape=frame_shape)
                if not is_valid:
                    validation_failures.append(f"{mcid}: {reason}")
                    continue
                draft_slot_id = f"DRAFT-A{draft_counter:02d}"
                draft_counter += 1
                corner_px = (
                    [[round(float(pt[0]) * width, 2), round(float(pt[1]) * height, 2)] for pt in parsed_poly]
                    if (width > 0 and height > 0 and parsed_poly)
                    else []
                )
                manual_entry = {
                    "candidate_id": mcid,
                    "row_id": "MANUAL",
                    "ai_original_status": "MANUAL_ADDED",
                    "proposal_score": 1.0,
                    "score_method": "Admin manual drawing",
                    "decision": DECISION_MANUAL_ADDED,
                    "original_polygon_norm": parsed_poly,
                    "corrected_polygon_norm": parsed_poly,
                    "active_polygon_norm": parsed_poly,
                    "corner_coordinates_px": corner_px,
                    "geometry_validation": {"valid": True, "reason": reason},
                    "slot_code": mb.get("slot_code") or draft_slot_id,
                    "bay_type": mb.get("bay_type") or BayType.STANDARD.value,
                    "zone_id": mb.get("zone_id"),
                    "angle_deg": mb.get("angle_deg"),
                    "initial_status": mb.get("initial_status") or "AVAILABLE",
                    "note": mb.get("note") or "Manually drawn by administrator",
                    "review_timestamp": now_iso,
                    "reviewer_id": int(owner_admin_id),
                    "reviewer_email": owner_admin_email,
                    "draft_slot_id": draft_slot_id,
                    "is_production_mapping": False,
                }
                decision_records.append(manual_entry)
                approved_bays.append(manual_entry)

            if validation_failures:
                raise HTTPException(
                    status_code=status.HTTP_422_UNPROCESSABLE_CONTENT,
                    detail="Geometry validation failed for approved/edited polygon(s): " + "; ".join(validation_failures),
                )

            labeled_approved = [
                (b["slot_code"], b["active_polygon_norm"])
                for b in approved_bays
                if b.get("active_polygon_norm")
            ]
            overlapping_pairs = find_overlapping_polygons(labeled_approved, iou_threshold=0.20)
            blocking_overlaps = [
                o for o in overlapping_pairs
                if reject_overlaps or float(o.get("iou", 0.0)) >= 0.60
            ]
            if blocking_overlaps:
                pair_desc = ", ".join(f"{o['bay_a']} & {o['bay_b']} (IoU {o['iou']:.2f})" for o in blocking_overlaps)
                raise HTTPException(
                    status_code=status.HTTP_422_UNPROCESSABLE_CONTENT,
                    detail=f"Overlapping parking bay polygons detected: {pair_desc}",
                )

            prev_version = 0
            draft_file = self._draft_file(safe_id)
            if os.path.isfile(draft_file):
                try:
                    prev_version = int((_read_json(draft_file) or {}).get("mapping_version") or 1)
                except Exception:
                    prev_version = 1
            mapping_version = prev_version + 1
            mapping_source = (
                "MANUAL"
                if (len(candidates) == 0 or (approved_bays and all(b.get("decision") == DECISION_MANUAL_ADDED for b in approved_bays)))
                else "AI_ASSISTED"
            )

            eff_camera_id = camera_id
            eff_camera_code = (camera_code or "").strip() or None
            if eff_camera_id is None and eff_floor_id is not None:
                floor_cam = db.query(Camera).filter(Camera.floor_id == eff_floor_id).order_by(Camera.id.asc()).first()
                if floor_cam is not None:
                    eff_camera_id = floor_cam.id
                    eff_camera_code = eff_camera_code or floor_cam.camera_code

            if mapping_source == "MANUAL":
                rep_path = resolve_safe_storage_path(self._artifacts_dir(safe_id), ARTIFACT_FILENAMES["representative_frame"])
                should_extract_rep = (
                    not os.path.isfile(rep_path)
                    or os.path.getsize(rep_path) == 0
                    or reference_timestamp_seconds is not None
                )
                if should_extract_rep:
                    try:
                        os.makedirs(self._artifacts_dir(safe_id), exist_ok=True)
                        ref_bytes = self.extract_job_frame_jpeg(
                            safe_id,
                            timestamp_seconds=float(reference_timestamp_seconds or 0.0),
                            owner_admin_id=owner_admin_id,
                        )
                        with open(rep_path, "wb") as rf_out:
                            rf_out.write(ref_bytes)
                    except Exception:
                        pass

            eff_map_id = job.get("map_id") or f"map-{safe_id}"
            eff_map_name = (map_name or "").strip()[:120] or job.get("map_name")
            eff_workflow_type = (workflow_type or "").strip().upper() or job.get("workflow_type")

            draft_payload: Dict[str, Any] = {
                "schema_version": "space_discovery_draft_v1",
                "draft_id": f"draft-{safe_id}",
                "map_id": eff_map_id,
                "map_name": eff_map_name,
                "workflow_type": eff_workflow_type,
                "job_id": safe_id,
                "mapping_version": mapping_version,
                "mapping_source": mapping_source,
                "reference_timestamp_seconds": reference_timestamp_seconds,
                "publication_status": "REVIEWED",
                "is_production_mapping": False,
                "creates_production_slots": False,
                "source_video_sha256": vid.get("sha256"),
                "frame_dimensions": {
                    "width": width,
                    "height": height,
                },
                "facility_context": {
                    "mall_id": eff_mall_id,
                    "mall_name": eff_mall_name,
                    "floor_id": eff_floor_id,
                    "floor_code": eff_floor_code,
                    "floor_name": eff_floor_name,
                    "camera_id": eff_camera_id,
                    "camera_code": eff_camera_code,
                },
                "reviewed_at": now_iso,
                "reviewer": {
                    "user_id": int(owner_admin_id),
                    "email": owner_admin_email,
                },
                "notes": (notes or "").strip() or None,
                "overlapping_pairs": overlapping_pairs,
                "summary_counts": {
                    "total_candidates": len(candidates) + len(all_manual_inputs),
                    "ai_proposed_count": sum(1 for c in candidates if c.get("status") == STATUS_PROPOSED),
                    "accepted_count": sum(1 for b in approved_bays if b["decision"] == DECISION_ACCEPTED),
                    "corrected_and_accepted_count": sum(1 for b in approved_bays if b["decision"] == DECISION_CORRECTED),
                    "manual_added_count": sum(1 for b in approved_bays if b["decision"] == DECISION_MANUAL_ADDED),
                    "approved_total_count": len(approved_bays),
                    "needs_review_count": len(pending_entries),
                    "rejected_count": len(rejected_entries),
                },
                "approved_bays": approved_bays,
                "rejected_entries": rejected_entries,
                "pending_entries": pending_entries,
                "decisions": decision_records,
            }

            _atomic_write_json(self._draft_file(safe_id), draft_payload)

            job["mall_id"] = eff_mall_id
            job["mall_name"] = eff_mall_name
            job["floor_id"] = eff_floor_id
            job["floor_code"] = eff_floor_code
            job["floor_name"] = eff_floor_name
            job["map_id"] = eff_map_id
            if eff_map_name is not None:
                job["map_name"] = eff_map_name
            if eff_workflow_type is not None:
                job["workflow_type"] = eff_workflow_type
            job["mapping_mode"] = mapping_source
            job["mapping_version"] = mapping_version
            job["status"] = "COMPLETED"
            job["lifecycle_stage"] = "REVIEW_REQUIRED"
            job["publication_status"] = "REVIEWED"
            job["approved_count"] = len(approved_bays)
            job["rejected_count"] = len(rejected_entries)
            job["stage_label"] = "Draft parking layout reviewed and saved"
            job["progress_pct"] = 100
            job["completed_at"] = now_iso
            job["updated_at"] = now_iso
            _atomic_write_json(self._job_file(safe_id), job)

            return draft_payload

    def get_draft(self, job_id: str, *, owner_admin_id: int) -> Dict[str, Any]:
        safe_id = validate_safe_job_id(job_id)
        self._load_job_raw(safe_id, owner_admin_id=owner_admin_id)
        draft_path = self._draft_file(safe_id)
        if not os.path.isfile(draft_path):
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail=f"No reviewed draft layout has been saved yet for job '{safe_id}'",
            )
        return _read_json(draft_path)

    @staticmethod
    def _polygon_norm_to_slot_bounds(
        poly_norm: List[List[float]],
        frame_width: int,
        frame_height: int,
    ) -> Tuple[float, float, float, float, float]:
        """Project normalized polygon [0..1] into consistent 2D virtual floor canvas coordinates."""
        canvas_w = 1000.0
        aspect = (float(frame_height) / float(frame_width)) if frame_width > 0 and frame_height > 0 else 0.6
        canvas_h = max(320.0, min(2200.0, round(canvas_w * aspect, 2)))
        pts = [(float(p[0]) * canvas_w, float(p[1]) * canvas_h) for p in poly_norm]
        if len(pts) == 4:
            cx = sum(p[0] for p in pts) / 4.0
            cy = sum(p[1] for p in pts) / 4.0
            dx01 = pts[1][0] - pts[0][0]
            dy01 = pts[1][1] - pts[0][1]
            dx12 = pts[2][0] - pts[1][0]
            dy12 = pts[2][1] - pts[1][1]
            len01 = max(16.0, math.hypot(dx01, dy01))
            len12 = max(16.0, math.hypot(dx12, dy12))
            angle = math.degrees(math.atan2(dy01, dx01))
            # Normalize rotation to (-90, 90] and keep top-left relative to center
            while angle <= -90.0:
                angle += 180.0
            while angle > 90.0:
                angle -= 180.0
            return (
                round(cx - len01 / 2.0, 2),
                round(cy - len12 / 2.0, 2),
                round(len01, 2),
                round(len12, 2),
                round(angle, 2),
            )
        xs = [p[0] for p in pts]
        ys = [p[1] for p in pts]
        min_x, max_x = min(xs), max(xs)
        min_y, max_y = min(ys), max(ys)
        return (
            round(min_x, 2),
            round(min_y, 2),
            round(max(24.0, max_x - min_x), 2),
            round(max(24.0, max_y - min_y), 2),
            0.0,
        )

    def approve_draft(
        self,
        job_id: str,
        *,
        owner_admin_id: int,
        owner_admin_email: str,
        db: Session,
        mall_id: Optional[int] = None,
        floor_id: Optional[int] = None,
    ) -> Dict[str, Any]:
        safe_id = validate_safe_job_id(job_id)
        lock = self._get_job_lock(safe_id)
        with lock:
            job = self._load_job_raw(safe_id, owner_admin_id=owner_admin_id)
            draft_path = self._draft_file(safe_id)
            if not os.path.isfile(draft_path):
                raise HTTPException(
                    status_code=status.HTTP_404_NOT_FOUND,
                    detail=f"No reviewed draft layout found for job '{safe_id}'. Save a draft review first.",
                )
            draft = _read_json(draft_path)
            ctx = draft.get("facility_context") or {}
            eff_mall_id = mall_id if mall_id is not None else (ctx.get("mall_id") or job.get("mall_id"))
            eff_floor_id = floor_id if floor_id is not None else (ctx.get("floor_id") or job.get("floor_id"))
            if eff_mall_id is None or eff_floor_id is None:
                raise HTTPException(
                    status_code=status.HTTP_400_BAD_REQUEST,
                    detail="Target mall_id and floor_id are required to approve this layout.",
                )
            mall_chk, floor_chk = self._validate_facility_context(db, int(eff_mall_id), int(eff_floor_id))
            approved_bays = draft.get("approved_bays") or []
            if not approved_bays:
                raise HTTPException(
                    status_code=status.HTTP_422_UNPROCESSABLE_CONTENT,
                    detail="At least one ACCEPTED or CORRECTED_AND_ACCEPTED bay is required to approve.",
                )
            seen_codes = set()
            for idx, bay in enumerate(approved_bays, start=1):
                code = str(bay.get("slot_code") or bay.get("draft_slot_id") or f"BAY-{idx:02d}").strip().upper()
                if not code:
                    raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Bay slot_code cannot be blank.")
                if code in seen_codes:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail=f"Duplicate bay slot_code '{code}' in layout.",
                    )
                seen_codes.add(code)
                bay["slot_code"] = code

            now_iso = _utc_now_iso()
            draft["publication_status"] = "APPROVED"
            draft["approved_at"] = now_iso
            draft["approver"] = {"user_id": int(owner_admin_id), "email": owner_admin_email}
            draft["facility_context"] = {
                "mall_id": mall_chk.id,
                "mall_name": mall_chk.name,
                "floor_id": floor_chk.id,
                "floor_code": floor_chk.floor_code,
                "floor_name": floor_chk.name,
            }
            _atomic_write_json(draft_path, draft)

            job["mall_id"] = mall_chk.id
            job["mall_name"] = mall_chk.name
            job["floor_id"] = floor_chk.id
            job["floor_code"] = floor_chk.floor_code
            job["floor_name"] = floor_chk.name
            job["lifecycle_stage"] = "APPROVED"
            job["publication_status"] = "APPROVED"
            job["approved_count"] = len(approved_bays)
            job["stage_label"] = "Layout approved by administrator — ready to publish"
            job["updated_at"] = now_iso
            _atomic_write_json(self._job_file(safe_id), job)
            return draft

    def publish_draft(
        self,
        job_id: str,
        *,
        owner_admin_id: int,
        owner_admin_email: str,
        db: Session,
        mall_id: Optional[int] = None,
        floor_id: Optional[int] = None,
        camera_id: Optional[int] = None,
        camera_code: Optional[str] = None,
        zone_id: Optional[int] = None,
    ) -> Dict[str, Any]:
        safe_id = validate_safe_job_id(job_id)
        lock = self._get_job_lock(safe_id)
        with lock:
            job = self._load_job_raw(safe_id, owner_admin_id=owner_admin_id)
            draft_path = self._draft_file(safe_id)
            if not os.path.isfile(draft_path):
                raise HTTPException(
                    status_code=status.HTTP_404_NOT_FOUND,
                    detail=f"No reviewed draft layout found for job '{safe_id}'.",
                )
            draft = _read_json(draft_path)
            pub_status = draft.get("publication_status", "REVIEWED")
            if pub_status not in ("APPROVED", "PUBLISHED"):
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail=f"Layout must be APPROVED before publishing (current state: '{pub_status}').",
                )

            ctx = draft.get("facility_context") or {}
            eff_mall_id = mall_id if mall_id is not None else (ctx.get("mall_id") or job.get("mall_id"))
            eff_floor_id = floor_id if floor_id is not None else (ctx.get("floor_id") or job.get("floor_id"))
            if eff_mall_id is None or eff_floor_id is None:
                raise HTTPException(
                    status_code=status.HTTP_400_BAD_REQUEST,
                    detail="Target mall_id and floor_id are required to publish this layout.",
                )
            mall, floor = self._validate_facility_context(db, int(eff_mall_id), int(eff_floor_id))
            approved_bays = draft.get("approved_bays") or []
            if not approved_bays:
                raise HTTPException(
                    status_code=status.HTTP_422_UNPROCESSABLE_CONTENT,
                    detail="Cannot publish empty bay layout.",
                )

            if zone_id is not None:
                z = db.query(ParkingZone).filter(ParkingZone.id == int(zone_id), ParkingZone.floor_id == floor.id).first()
                if not z:
                    raise HTTPException(
                        status_code=status.HTTP_404_NOT_FOUND,
                        detail=f"Zone {zone_id} does not belong to floor {floor.id}.",
                    )

            vid = job.get("video") or {}
            width = int(vid.get("width") or 0)
            height = int(vid.get("height") or 0)
            frame_shape = (height, width) if width > 0 and height > 0 else None
            valid_bay_types = {b.value for b in BayType}

            # Pre-validate all geometries and bay codes before opening write transaction
            normalized_entries: List[Tuple[str, str, Optional[int], List[List[float]]]] = []
            seen_codes = set()
            for idx, bay in enumerate(approved_bays, start=1):
                code = str(bay.get("slot_code") or bay.get("draft_slot_id") or f"BAY-{idx:02d}").strip().upper()
                if not code or code in seen_codes:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail=f"Invalid or duplicate slot_code '{code}'.",
                    )
                seen_codes.add(code)
                poly = bay.get("active_polygon_norm") or bay.get("original_polygon_norm")
                is_valid, parsed_poly, reason = validate_polygon_coordinates(poly, frame_shape=frame_shape)
                if not is_valid or not parsed_poly:
                    raise HTTPException(
                        status_code=status.HTTP_422_UNPROCESSABLE_CONTENT,
                        detail=f"Invalid polygon geometry for '{code}': {reason}",
                    )
                btype = str(bay.get("bay_type") or BayType.STANDARD.value).strip().lower()
                if btype not in valid_bay_types:
                    btype = BayType.STANDARD.value
                eff_zone = bay.get("zone_id") if bay.get("zone_id") is not None else zone_id
                normalized_entries.append((code, btype, eff_zone, parsed_poly))

            created_count = 0
            updated_count = 0
            published_slots_out: List[Dict[str, Any]] = []
            published_slot_ids: List[int] = []
            now_dt = datetime.now(timezone.utc)
            now_iso = _utc_now_iso()

            with immediate_transaction(db):
                if camera_id is not None:
                    cam = db.query(Camera).filter(Camera.id == int(camera_id)).first()
                    if not cam or cam.mall_id != mall.id or cam.floor_id != floor.id:
                        raise HTTPException(
                            status_code=status.HTTP_404_NOT_FOUND,
                            detail=f"Camera {camera_id} not found on mall {mall.id} floor {floor.id}.",
                        )
                else:
                    target_cam_code = (camera_code or f"CAM-{floor.floor_code}-DISC-{safe_id[-6:].upper()}").strip()
                    cam = db.query(Camera).filter(Camera.camera_code == target_cam_code).first()
                    if not cam:
                        cam = Camera(
                            mall_id=mall.id,
                            floor_id=floor.id,
                            camera_code=target_cam_code,
                            name=f"{floor.floor_code} AI Mapped Camera",
                            source_type=CameraSourceType.VIDEO_FILE.value,
                            source_url=vid.get("stored_filename"),
                            status=CameraStatus.OFFLINE.value,
                        )
                        db.add(cam)
                        db.flush()
                        # Clear column default heartbeat so an OFFLINE camera is not auto-promoted before live stream connects
                        cam.last_heartbeat = None
                        db.flush()

                for code, btype, eff_zone, parsed_poly in normalized_entries:
                    x_pos, y_pos, bw, bh, rot = self._polygon_norm_to_slot_bounds(parsed_poly, width, height)
                    slot = (
                        db.query(ParkingSlot)
                        .filter(ParkingSlot.floor_id == floor.id, ParkingSlot.slot_code == code)
                        .first()
                    )
                    if slot is None:
                        slot = ParkingSlot(
                            floor_id=floor.id,
                            zone_id=eff_zone,
                            slot_code=code,
                            bay_type=btype,
                            # Historical upload never counts as verified live availability
                            physical_status=PhysicalStatus.UNKNOWN.value,
                            x_pos=x_pos,
                            y_pos=y_pos,
                            width=bw,
                            height=bh,
                            rotation=rot,
                            is_active=True,
                            last_status_change=now_dt,
                        )
                        db.add(slot)
                        db.flush()
                        created_count += 1
                    else:
                        if eff_zone is not None:
                            slot.zone_id = eff_zone
                        slot.bay_type = btype
                        slot.x_pos = x_pos
                        slot.y_pos = y_pos
                        slot.width = bw
                        slot.height = bh
                        slot.rotation = rot
                        slot.is_active = True
                        # Preserve explicit non-live/verified status only if live camera is online; else default UNKNOWN when previously unavailable
                        if cam.status != CameraStatus.ONLINE.value and slot.physical_status == PhysicalStatus.UNKNOWN.value:
                            slot.physical_status = PhysicalStatus.UNKNOWN.value
                        updated_count += 1

                    mapping = (
                        db.query(CameraSlotMapping)
                        .filter(CameraSlotMapping.camera_id == cam.id, CameraSlotMapping.slot_id == slot.id)
                        .first()
                    )
                    poly_json = json.dumps(parsed_poly)
                    if mapping is None:
                        db.add(
                            CameraSlotMapping(
                                camera_id=cam.id,
                                slot_id=slot.id,
                                polygon_coordinates=poly_json,
                            )
                        )
                    else:
                        mapping.polygon_coordinates = poly_json

                    published_slot_ids.append(slot.id)
                    published_slots_out.append({
                        "id": slot.id,
                        "floor_id": floor.id,
                        "zone_id": slot.zone_id,
                        "slot_code": slot.slot_code,
                        "bay_type": slot.bay_type,
                        "physical_status": slot.physical_status,
                        "x_pos": slot.x_pos,
                        "y_pos": slot.y_pos,
                        "width": slot.width,
                        "height": slot.height,
                        "rotation": slot.rotation,
                        "polygon_coordinates": parsed_poly,
                    })

                deactivated_count = 0
                published_id_set = set(published_slot_ids)
                now_naive = now_dt.replace(tzinfo=None)
                existing_cam_mappings = (
                    db.query(CameraSlotMapping)
                    .filter(CameraSlotMapping.camera_id == cam.id)
                    .all()
                )
                for old_mapping in existing_cam_mappings:
                    if old_mapping.slot_id in published_id_set:
                        continue
                    old_slot = db.query(ParkingSlot).filter(ParkingSlot.id == old_mapping.slot_id).first()
                    if old_slot is not None and old_slot.is_active:
                        if slot_has_active_protection(db, old_slot.id, now_naive):
                            raise HTTPException(
                                status_code=status.HTTP_409_CONFLICT,
                                detail=(
                                    f"Cannot remove bay '{old_slot.slot_code}' during republish because "
                                    "it has an active parking session or reservation."
                                ),
                            )
                        old_slot.is_active = False
                        deactivated_count += 1
                    db.delete(old_mapping)

                db.flush()
                active_floor_slots = (
                    db.query(ParkingSlot)
                    .filter(ParkingSlot.floor_id == floor.id, ParkingSlot.is_active == True)
                    .all()
                )
                floor.total_slots = len(active_floor_slots)
                floor.ev_slots = sum(1 for s in active_floor_slots if s.bay_type == BayType.EV.value)
                floor.accessible_slots = sum(1 for s in active_floor_slots if s.bay_type == BayType.ACCESSIBLE.value)

                db.add(
                    AuditLog(
                        user_id=owner_admin_id,
                        action="SPACE_DISCOVERY_LAYOUT_PUBLISHED",
                        entity_type="Floor",
                        entity_id=str(floor.id),
                        details=(
                            f"Admin {owner_admin_email} published job {safe_id} to mall_id={mall.id}, "
                            f"floor_id={floor.id}, camera={cam.camera_code}: "
                            f"created={created_count}, updated={updated_count}, deactivated={deactivated_count}"
                        ),
                    )
                )

            draft["publication_status"] = "PUBLISHED"
            draft["is_production_mapping"] = True
            draft["creates_production_slots"] = True
            draft["published_at"] = now_iso
            draft["publisher"] = {"user_id": int(owner_admin_id), "email": owner_admin_email}
            draft["published_camera_id"] = cam.id
            draft["published_camera_code"] = cam.camera_code
            draft["published_slot_ids"] = published_slot_ids
            for bay in approved_bays:
                bay["is_production_mapping"] = True
            _atomic_write_json(draft_path, draft)

            job["mall_id"] = mall.id
            job["mall_name"] = mall.name
            job["floor_id"] = floor.id
            job["floor_code"] = floor.floor_code
            job["floor_name"] = floor.name
            job["lifecycle_stage"] = "PUBLISHED"
            job["publication_status"] = "PUBLISHED"
            job["approved_count"] = len(published_slot_ids)
            job["stage_label"] = f"Published {len(published_slot_ids)} bays to {floor.floor_code}"
            job["updated_at"] = now_iso
            _atomic_write_json(self._job_file(safe_id), job)

            return {
                "job_id": safe_id,
                "draft_id": draft["draft_id"],
                "publication_status": "PUBLISHED",
                "mall_id": mall.id,
                "mall_name": mall.name,
                "floor_id": floor.id,
                "floor_code": floor.floor_code,
                "camera_id": cam.id,
                "camera_code": cam.camera_code,
                "camera_status": cam.status,
                "created_count": created_count,
                "updated_count": updated_count,
                "total_published": len(published_slots_out),
                "published_at": now_iso,
                "slots": published_slots_out,
            }

    def shutdown(self, wait: bool = True) -> None:
        self._executor.shutdown(wait=wait)


# Module-level singleton instance (tests may isolate via dependency override or service params)
space_discovery_service = SpaceDiscoveryService()


def get_space_discovery_service() -> SpaceDiscoveryService:
    return space_discovery_service
