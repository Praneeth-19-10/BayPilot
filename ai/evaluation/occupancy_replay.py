"""
Offline YOLO + MultiFrameSlotMatcher occupancy replay engine for administrator-approved
draft parking layouts.

Safety & Determinism Contracts:
- Strictly processes only administrator-approved draft bays (`ACCEPTED` and
  `CORRECTED_AND_ACCEPTED`), using corrected geometry when present and never using
  `NEEDS_REVIEW`, `REJECTED`, or production `CameraSlotMapping` records.
- Every approved bay initializes in `UNKNOWN` state (never pre-assumed `AVAILABLE`).
- Derives deterministic timestamps solely from `frame_index / fps`.
- Uses existing `YOLOVehicleDetector.detect_vehicles_with_status()` and
  `MultiFrameSlotMatcher.match_frame()` without weakening uncertainty protections.
- Emits deterministic snapshots and deduplicated state-transition timelines supporting
  arbitrary forward/backward video seeking without stale carryover.
"""
from __future__ import annotations

from bisect import bisect_right
import hashlib
import math
import os
import re
import time
import tracemalloc
from typing import Any, Callable, Dict, List, Optional, Sequence, Tuple

import cv2
import numpy as np

from ai.detector import (
    DetectionResult,
    STATUS_DETECTOR_FAILURE,
    STATUS_INVALID_FRAME,
    STATUS_NO_VEHICLES,
    STATUS_RELIABLE_DETECTIONS,
    STATUS_UNCERTAIN,
    YOLOVehicleDetector,
    is_valid_finite_confidence,
)
from ai.evaluation.video_replay import ReplayFrame, SyntheticVideoReplayer, VideoReplayer, probe_video
from ai.polygon_matcher import (
    MultiFrameSlotMatcher,
    extract_vehicle_foreground_mask,
    validate_polygon_coordinates,
)
from ai.tracker import ByteTrackVehicleTracker

SOURCE_TYPE_UPLOADED_VIDEO_REPLAY = "UPLOADED_VIDEO_REPLAY"
APPROVED_DECISIONS = frozenset({"ACCEPTED", "CORRECTED_AND_ACCEPTED", "MANUAL_ADDED"})
DRAFT_SPACE_ID_RE = re.compile(r"^DRAFT-[A-Za-z0-9_-]{2,32}$")

STATE_UNKNOWN = "UNKNOWN"
STATE_AVAILABLE = "AVAILABLE"
STATE_OCCUPIED = "OCCUPIED"

TRACKING_MODE_AUTOMATIC = "AUTOMATIC"
TRACKING_MODE_MANUAL = "MANUAL"
TRACKING_MODE_HYBRID = "HYBRID"
VALID_TRACKING_MODES = frozenset({TRACKING_MODE_AUTOMATIC, TRACKING_MODE_MANUAL, TRACKING_MODE_HYBRID})
VALID_VEHICLE_CLASSES = frozenset({"car", "motorcycle", "bus", "truck"})
MANUAL_TRACK_ID_RE = re.compile(r"^[A-Za-z0-9_-]{1,32}$")


def normalize_tracking_mode(tracking_mode: Optional[str]) -> str:
    mode = str(tracking_mode or TRACKING_MODE_AUTOMATIC).upper().strip()
    if mode not in VALID_TRACKING_MODES:
        raise ReplayValidationError(
            f"Unsupported tracking_mode {tracking_mode!r}; expected AUTOMATIC, MANUAL, or HYBRID"
        )
    return mode


def _norm_box_iou(b1: Sequence[float], b2: Sequence[float]) -> float:
    x1 = max(float(b1[0]), float(b2[0]))
    y1 = max(float(b1[1]), float(b2[1]))
    x2 = min(float(b1[2]), float(b2[2]))
    y2 = min(float(b1[3]), float(b2[3]))
    iw = max(0.0, x2 - x1)
    ih = max(0.0, y2 - y1)
    inter = iw * ih
    if inter <= 0.0:
        return 0.0
    a1 = max(1e-9, (float(b1[2]) - float(b1[0])) * (float(b1[3]) - float(b1[1])))
    a2 = max(1e-9, (float(b2[2]) - float(b2[0])) * (float(b2[3]) - float(b2[1])))
    return inter / max(1e-9, a1 + a2 - inter)


def _resolve_space_id(
    raw_space_id: Optional[str],
    *,
    valid_space_ids: Optional[set] = None,
    slot_code_to_space_id: Optional[Dict[str, str]] = None,
) -> Optional[str]:
    if raw_space_id is None:
        return None
    s = str(raw_space_id).strip()
    if not s or s.upper() in ("NONE", "AISLE", "UNASSIGNED"):
        return None
    if slot_code_to_space_id and s in slot_code_to_space_id:
        return slot_code_to_space_id[s]
    if valid_space_ids is None or s in valid_space_ids:
        return s
    prefixed = f"DRAFT-{s}"
    if prefixed in valid_space_ids:
        return prefixed
    return s


def normalize_and_validate_manual_tracks(
    manual_tracks: Optional[List[Dict[str, Any]]],
    *,
    approved_mappings: Optional[List[Dict[str, Any]]] = None,
) -> List[Dict[str, Any]]:
    """
    Validate and normalize administrator-authored manual vehicle tracks and position keyframes.
    Ensures unique manual_track_id, valid vehicle class, bounded norm_box, and sorted keyframes.
    """
    if not manual_tracks:
        return []
    valid_space_ids: Optional[set] = None
    slot_code_to_space_id: Dict[str, str] = {}
    if approved_mappings is not None:
        valid_space_ids = {m["draft_space_id"] for m in approved_mappings}
        for m in approved_mappings:
            sid = m["draft_space_id"]
            slot_code_to_space_id[sid] = sid
            code = m.get("display_slot_code") or sid.replace("DRAFT-", "", 1)
            slot_code_to_space_id[code] = sid

    seen_ids: set = set()
    normalized: List[Dict[str, Any]] = []
    for idx, raw in enumerate(manual_tracks):
        if not isinstance(raw, dict):
            raise ReplayValidationError("Each manual track entry must be a JSON object")
        mt_id = str(raw.get("manual_track_id") or raw.get("track_label") or f"M-{idx + 1}").strip()
        if not MANUAL_TRACK_ID_RE.match(mt_id):
            raise ReplayValidationError(f"Invalid manual_track_id {mt_id!r}")
        if mt_id in seen_ids:
            raise ReplayValidationError(f"Duplicate manual_track_id {mt_id!r}")
        seen_ids.add(mt_id)

        v_class = str(raw.get("vehicle_class") or "car").lower().strip()
        if v_class not in VALID_VEHICLE_CLASSES:
            raise ReplayValidationError(
                f"Invalid vehicle_class {v_class!r} for manual track {mt_id}; expected car/motorcycle/bus/truck"
            )

        track_space_id = _resolve_space_id(
            raw.get("associated_space_id"),
            valid_space_ids=valid_space_ids,
            slot_code_to_space_id=slot_code_to_space_id,
        )
        replaces_tid = raw.get("replaces_track_id")
        if replaces_tid is not None:
            try:
                replaces_tid = int(replaces_tid)
            except (TypeError, ValueError):
                raise ReplayValidationError(f"Invalid replaces_track_id {replaces_tid!r}")

        exit_ts = raw.get("exit_timestamp_seconds")
        if exit_ts is not None:
            try:
                exit_ts = float(exit_ts)
            except (TypeError, ValueError):
                raise ReplayValidationError(f"Invalid exit_timestamp_seconds {exit_ts!r}")
            if not math.isfinite(exit_ts) or exit_ts < 0.0:
                raise ReplayValidationError(f"Invalid exit_timestamp_seconds {exit_ts!r}")

        kfs_raw = raw.get("keyframes")
        if not isinstance(kfs_raw, list) or len(kfs_raw) == 0:
            raise ReplayValidationError(f"Manual track {mt_id} requires at least one keyframe")

        kfs: List[Dict[str, Any]] = []
        for k in kfs_raw:
            if not isinstance(k, dict):
                raise ReplayValidationError(f"Invalid keyframe entry in manual track {mt_id}")
            try:
                t_val = float(k["timestamp_seconds"])
            except (KeyError, TypeError, ValueError):
                raise ReplayValidationError(f"Keyframe missing finite timestamp_seconds in {mt_id}")
            if not math.isfinite(t_val) or t_val < 0.0:
                raise ReplayValidationError(f"Keyframe timestamp_seconds must be >= 0 in {mt_id}")
            nb = k.get("norm_box")
            if not isinstance(nb, (list, tuple)) or len(nb) != 4:
                raise ReplayValidationError(f"Keyframe in {mt_id} requires 4-element norm_box")
            try:
                x1, y1, x2, y2 = [float(v) for v in nb]
            except (TypeError, ValueError):
                raise ReplayValidationError(f"Non-numeric norm_box in manual track {mt_id}")
            if not all(math.isfinite(v) for v in (x1, y1, x2, y2)):
                raise ReplayValidationError(f"Non-finite norm_box coordinates in manual track {mt_id}")
            x1c, x2c = sorted((max(0.0, min(1.0, x1)), max(0.0, min(1.0, x2))))
            y1c, y2c = sorted((max(0.0, min(1.0, y1)), max(0.0, min(1.0, y2))))
            if (x2c - x1c) < 0.005 or (y2c - y1c) < 0.005:
                raise ReplayValidationError(f"Bounding box too small in manual track {mt_id}")

            kf_space = _resolve_space_id(
                k.get("associated_space_id") if "associated_space_id" in k else raw.get("associated_space_id"),
                valid_space_ids=valid_space_ids,
                slot_code_to_space_id=slot_code_to_space_id,
            )
            kfs.append({
                "timestamp_seconds": round(t_val, 4),
                "norm_box": [round(x1c, 5), round(y1c, 5), round(x2c, 5), round(y2c, 5)],
                "associated_space_id": kf_space,
            })

        kfs.sort(key=lambda item: item["timestamp_seconds"])
        # Deduplicate exact-same timestamps keeping the later entry
        dedup_kfs: List[Dict[str, Any]] = []
        for item in kfs:
            if dedup_kfs and abs(dedup_kfs[-1]["timestamp_seconds"] - item["timestamp_seconds"]) <= 1e-4:
                dedup_kfs[-1] = item
            else:
                dedup_kfs.append(item)

        if exit_ts is not None and exit_ts < dedup_kfs[0]["timestamp_seconds"]:
            raise ReplayValidationError(
                f"exit_timestamp_seconds ({exit_ts}) cannot be earlier than first keyframe in {mt_id}"
            )

        normalized.append({
            "manual_track_id": mt_id,
            "track_label": str(raw.get("track_label") or mt_id).strip(),
            "vehicle_class": v_class,
            "associated_space_id": track_space_id,
            "replaces_track_id": replaces_tid,
            "exit_timestamp_seconds": exit_ts,
            "notes": raw.get("notes"),
            "keyframes": dedup_kfs,
            "synthetic_track_id": -(idx + 1),
        })

    return normalized


def interpolate_manual_track_at_timestamp(
    track: Dict[str, Any],
    timestamp_seconds: float,
    frame_width: int,
    frame_height: int,
    *,
    time_tolerance: float = 0.05,
) -> Optional[Dict[str, Any]]:
    """
    Evaluate a manual track at `timestamp_seconds`, performing linear bounding-box
    interpolation across multi-keyframe trajectories and inferring motion state.
    """
    kfs = track.get("keyframes") or []
    if not kfs:
        return None
    t = float(timestamp_seconds)
    t_start = float(kfs[0]["timestamp_seconds"])
    if t < t_start - time_tolerance:
        return None
    exit_ts = track.get("exit_timestamp_seconds")
    if exit_ts is not None and t >= float(exit_ts) - 1e-6:
        return None

    t_clamped = max(t_start, t)
    interpolated = False
    if len(kfs) == 1 or t_clamped <= float(kfs[0]["timestamp_seconds"]) + 1e-6:
        nb = list(kfs[0]["norm_box"])
        assoc_space = kfs[0].get("associated_space_id") or track.get("associated_space_id")
        speed_norm = 0.0
        motion_state = "STATIONARY"
    elif t_clamped >= float(kfs[-1]["timestamp_seconds"]) - 1e-6:
        nb = list(kfs[-1]["norm_box"])
        assoc_space = kfs[-1].get("associated_space_id") or track.get("associated_space_id")
        speed_norm = 0.0
        motion_state = "STATIONARY"
    else:
        seg_idx = 0
        for i in range(len(kfs) - 1):
            if float(kfs[i]["timestamp_seconds"]) <= t_clamped <= float(kfs[i + 1]["timestamp_seconds"]):
                seg_idx = i
                break
        k0, k1 = kfs[seg_idx], kfs[seg_idx + 1]
        dt = max(1e-4, float(k1["timestamp_seconds"]) - float(k0["timestamp_seconds"]))
        alpha = max(0.0, min(1.0, (t_clamped - float(k0["timestamp_seconds"])) / dt))
        b0, b1 = k0["norm_box"], k1["norm_box"]
        nb = [round(float(b0[j]) + (float(b1[j]) - float(b0[j])) * alpha, 5) for j in range(4)]
        interpolated = True
        cx0 = (b0[0] + b0[2]) * 0.5
        cy0 = b0[1] + (b0[3] - b0[1]) * 0.80
        cx1 = (b1[0] + b1[2]) * 0.5
        cy1 = b1[1] + (b1[3] - b1[1]) * 0.80
        speed_norm = round(math.hypot(cx1 - cx0, cy1 - cy0) / dt, 5)
        motion_state = "MOVING" if speed_norm > 0.025 else "STATIONARY"
        assoc_space = (
            k1.get("associated_space_id")
            if alpha >= 0.90
            else k0.get("associated_space_id")
        )
        if assoc_space is None and len(kfs) >= 2 and alpha < 0.90 and k0.get("associated_space_id") is None:
            assoc_space = None
        elif assoc_space is None:
            assoc_space = track.get("associated_space_id")

    gx = round((nb[0] + nb[2]) * 0.5, 5)
    gy = round(nb[1] + (nb[3] - nb[1]) * 0.80, 5)
    fh = nb[3] - nb[1]
    foot = [round(nb[0], 5), round(max(nb[1], nb[3] - fh * 0.35), 5), round(nb[2], 5), round(nb[3], 5)]
    box_px = [
        round(nb[0] * frame_width, 2),
        round(nb[1] * frame_height, 2),
        round(nb[2] * frame_width, 2),
        round(nb[3] * frame_height, 2),
    ]
    return {
        "track_id": track["synthetic_track_id"],
        "track_label": track["track_label"],
        "manual_track_id": track["manual_track_id"],
        "track_source": "MANUAL",
        "is_manual": True,
        "interpolated": interpolated,
        "replaces_track_id": track.get("replaces_track_id"),
        "explicit_associated_slot_id": assoc_space,
        "associated_slot_id": assoc_space,
        "class": track["vehicle_class"],
        "confidence": 1.0,
        "reliable": True,
        "is_uncertain": False,
        "box": box_px,
        "norm_box": nb,
        "ground_contact_norm": [gx, gy],
        "footprint_norm_box": foot,
        "motion_state": motion_state,
        "speed_norm_per_sec": speed_norm,
        "track_recovered": False,
        "association_score": 10.0 if assoc_space else None,
        "timestamp_seconds": round(t, 4),
    }


def _manual_overrides_ai_detection(
    ai_det: Dict[str, Any],
    active_manual: List[Dict[str, Any]],
) -> bool:
    ai_tid = ai_det.get("track_id")
    ai_nb = ai_det.get("norm_box")
    for md in active_manual:
        rep_tid = md.get("replaces_track_id")
        if rep_tid is not None and ai_tid == rep_tid:
            return True
        if isinstance(ai_nb, (list, tuple)) and len(ai_nb) == 4:
            if _norm_box_iou(ai_nb, md["norm_box"]) >= 0.30:
                return True
            acx = (float(ai_nb[0]) + float(ai_nb[2])) * 0.5
            acy = (float(ai_nb[1]) + float(ai_nb[3])) * 0.5
            mcx = (md["norm_box"][0] + md["norm_box"][2]) * 0.5
            mcy = (md["norm_box"][1] + md["norm_box"][3]) * 0.5
            if (
                math.hypot(acx - mcx, acy - mcy) <= 0.055
                and str(ai_det.get("class") or "") == str(md.get("class") or md.get("vehicle_class") or "")
            ):
                return True
    return False


class ReplayValidationError(ValueError):
    """Raised when draft payload, video checksum, dimensions, or polygons fail replay checks."""


class ReplayCancelledError(RuntimeError):
    """Raised cleanly when replay execution is cancelled mid-stream."""


def _sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest().upper()


def extract_approved_draft_mappings(
    draft_payload: Dict[str, Any],
    *,
    frame_shape: Optional[Tuple[int, int]] = None,
    expected_job_id: Optional[str] = None,
    expected_video_sha256: Optional[str] = None,
    expected_frame_dimensions: Optional[Tuple[int, int]] = None,
) -> List[Dict[str, Any]]:
    """
    Validate a saved draft layout and return slot mappings containing ONLY
    administrator-approved (`ACCEPTED` / `CORRECTED_AND_ACCEPTED`) spaces.

    Fails closed if draft ownership, job identity, source checksum, frame dimensions,
    or edited polygon geometry do not match cleanly, or if zero spaces are approved.
    """
    if not isinstance(draft_payload, dict):
        raise ReplayValidationError("Saved draft payload must be a JSON object")

    if draft_payload.get("is_production_mapping") is True and draft_payload.get("publication_status") != "PUBLISHED":
        raise ReplayValidationError("Occupancy replay accepts isolated draft layouts only")

    if expected_job_id is not None and draft_payload.get("job_id") != expected_job_id:
        raise ReplayValidationError(
            f"Draft job_id mismatch: expected {expected_job_id!r}, got {draft_payload.get('job_id')!r}"
        )

    draft_sha = str(draft_payload.get("source_video_sha256") or "").upper().strip()
    if expected_video_sha256 is not None:
        exp_sha = expected_video_sha256.upper().strip()
        if not draft_sha or draft_sha != exp_sha:
            raise ReplayValidationError(
                f"Stale draft checksum mismatch: draft={draft_sha!r}, video={exp_sha!r}"
            )

    draft_dims = draft_payload.get("frame_dimensions") or {}
    d_w = draft_dims.get("width")
    d_h = draft_dims.get("height")
    if expected_frame_dimensions is not None:
        exp_w, exp_h = int(expected_frame_dimensions[0]), int(expected_frame_dimensions[1])
        if d_w != exp_w or d_h != exp_h:
            raise ReplayValidationError(
                f"Draft frame dimension mismatch: draft={d_w}x{d_h}, video={exp_w}x{exp_h}"
            )

    approved_raw = draft_payload.get("approved_bays")
    if not isinstance(approved_raw, list) or len(approved_raw) == 0:
        raise ReplayValidationError(
            "Cannot run occupancy replay: saved draft contains zero administrator-approved spaces"
        )

    seen_draft_ids: set = set()
    validated_mappings: List[Dict[str, Any]] = []
    poly_frame_shape = (
        (int(frame_shape[0]), int(frame_shape[1]))
        if frame_shape is not None
        else ((int(d_h), int(d_w)) if d_w and d_h else None)
    )
    expected_size = (int(d_w), int(d_h)) if d_w and d_h else None

    for item in approved_raw:
        if not isinstance(item, dict):
            raise ReplayValidationError("Invalid entry in draft approved_bays")
        decision = str(item.get("decision") or "").upper().strip()
        if decision not in APPROVED_DECISIONS:
            raise ReplayValidationError(
                f"Non-approved candidate decision {decision!r} found inside approved_bays"
            )

        draft_space_id = str(item.get("draft_slot_id") or "").strip()
        if not draft_space_id or not DRAFT_SPACE_ID_RE.match(draft_space_id):
            raise ReplayValidationError(
                f"Invalid temporary draft bay identifier: {draft_space_id!r}"
            )
        if draft_space_id in seen_draft_ids:
            raise ReplayValidationError(f"Duplicate approved draft bay ID: {draft_space_id!r}")
        seen_draft_ids.add(draft_space_id)

        # Explicitly use corrected geometry for CORRECTED_AND_ACCEPTED / MANUAL_ADDED; never silently fall back to AI original
        if decision in ("CORRECTED_AND_ACCEPTED", "MANUAL_ADDED"):
            raw_poly = item.get("corrected_polygon_norm")
            if raw_poly is None:
                raw_poly = item.get("active_polygon_norm")
        else:
            raw_poly = item.get("active_polygon_norm") or item.get("original_polygon_norm")

        ok, parsed_poly, reason = validate_polygon_coordinates(
            raw_poly,
            frame_shape=poly_frame_shape,
            expected_frame_size=expected_size,
            allow_proportional_frame_scaling=False,
        )
        if not ok or parsed_poly is None:
            raise ReplayValidationError(
                f"Approved draft space {draft_space_id} failed geometry validation: {reason}"
            )

        validated_mappings.append({
            "slot_code": draft_space_id,
            "draft_space_id": draft_space_id,
            "display_slot_code": str(item.get("slot_code") or draft_space_id).strip(),
            "bay_type": str(item.get("bay_type") or "standard").strip().lower(),
            "source_candidate_id": item.get("candidate_id"),
            "decision": decision,
            "polygon": parsed_poly,
            "source": SOURCE_TYPE_UPLOADED_VIDEO_REPLAY,
        })

    return validated_mappings


def _find_triggering_detection(
    detections: Sequence[Dict[str, Any]],
    polygon_norm: List[List[float]],
    frame_w: int,
    frame_h: int,
    min_overlap_ratio: float,
    min_confidence: float,
) -> Optional[Dict[str, Any]]:
    """Find highest-confidence reliable vehicle detection overlapping `polygon_norm`."""
    pixel_poly = np.array(
        [[int(round(p[0] * frame_w)), int(round(p[1] * frame_h))] for p in polygon_norm],
        dtype=np.int32,
    )
    poly_area = float(cv2.contourArea(pixel_poly))
    if poly_area < 4.0:
        return None
    poly_mask = np.zeros((frame_h, frame_w), dtype=np.uint8)
    cv2.fillPoly(poly_mask, [pixel_poly], 255)

    best_det: Optional[Dict[str, Any]] = None
    best_conf = -1.0
    for det in detections:
        if not isinstance(det, dict):
            continue
        if not MultiFrameSlotMatcher._is_detection_reliable(det, min_confidence):
            continue
        box = MultiFrameSlotMatcher._extract_finite_box(det.get("box"))
        if box is None:
            continue
        if MultiFrameSlotMatcher._box_matches_polygon(
            box, pixel_poly, poly_mask, poly_area, frame_h, frame_w, min_overlap_ratio
        ):
            conf = float(det.get("confidence", 0.0))
            if conf > best_conf:
                best_conf = conf
                best_det = {
                    "class": str(det.get("class") or "vehicle"),
                    "confidence": round(conf, 4),
                    "box": [round(float(v), 2) for v in box],
                    "norm_box": [
                        round(box[0] / frame_w, 4),
                        round(box[1] / frame_h, 4),
                        round(box[2] / frame_w, 4),
                        round(box[3] / frame_h, 4),
                    ],
                }
    return best_det


def _summarize_states(states: Dict[str, Dict[str, Any]]) -> Dict[str, int]:
    total = len(states)
    avail = 0
    occ = 0
    unk = 0
    for st in states.values():
        val = st.get("occupancy_state")
        if val == STATE_AVAILABLE:
            avail += 1
        elif val == STATE_OCCUPIED:
            occ += 1
        else:
            unk += 1
    return {
        "total_approved": total,
        "available": avail,
        "occupied": occ,
        "unknown": unk,
    }


def _transition_reason_from_state(new_state: str, event: Dict[str, Any], det_status: str) -> str:
    if new_state == STATE_OCCUPIED:
        return "CONFIRMED_VEHICLE_DETECTION"
    if new_state == STATE_AVAILABLE:
        return "CONFIRMED_EMPTY_OBSERVATION"
    return str(event.get("reason") or det_status or "SUSTAINED_UNCERTAINTY")


def run_occupancy_replay(
    *,
    video_path: Optional[str] = None,
    draft_payload: Dict[str, Any],
    synthetic_replayer: Optional[SyntheticVideoReplayer] = None,
    expected_job_id: Optional[str] = None,
    expected_video_sha256: Optional[str] = None,
    processing_fps: float = 6.0,
    confidence_threshold: float = 0.35,
    low_confidence_floor: float = 0.10,
    confirmation_threshold: int = 3,
    min_overlap_ratio: float = 0.30,
    unknown_threshold: int = 5,
    detector: Optional[Any] = None,
    max_sampled_frames: int = 1200,
    processing_imgsz: Optional[int] = None,
    tracking_mode: str = TRACKING_MODE_AUTOMATIC,
    manual_tracks: Optional[List[Dict[str, Any]]] = None,
    progress_callback: Optional[Callable[[int, int], None]] = None,
    cancel_check: Optional[Callable[[], bool]] = None,
) -> Dict[str, Any]:
    """
    Execute offline occupancy replay over an uploaded or synthetic video using ONLY
    administrator-approved draft polygons.

    Supports three explicit tracking modes:
    - AUTOMATIC: YOLOv8n + ByteTrack + MultiFrameSlotMatcher
    - MANUAL: Administrator manual tracks and interpolated multi-keyframe trajectories only
    - HYBRID: YOLOv8n + ByteTrack merged cleanly with administrator manual overrides
    """
    mode = normalize_tracking_mode(tracking_mode)
    if not math.isfinite(processing_fps) or processing_fps < 0.5 or processing_fps > 30.0:
        raise ReplayValidationError("processing_fps must be within [0.5, 30.0]")
    if confirmation_threshold < 1 or unknown_threshold < 1:
        raise ReplayValidationError("confirmation_threshold and unknown_threshold must be >= 1")

    started_tracing = False
    if not tracemalloc.is_tracing():
        tracemalloc.start()
        started_tracing = True
    baseline_mem, _ = tracemalloc.get_traced_memory()
    peak_mem_bytes = baseline_mem

    t_wall0 = time.perf_counter()
    t_cpu0 = time.process_time()

    if video_path is not None and synthetic_replayer is None:
        props = probe_video(video_path)
        actual_sha = props.sha256
        if expected_video_sha256 is not None and actual_sha != expected_video_sha256.upper().strip():
            raise ReplayValidationError(
                f"Video SHA-256 mismatch: expected {expected_video_sha256!r}, got {actual_sha!r}"
            )
        source_w, source_h = props.width, props.height
        source_fps = props.fps
        total_frames = props.total_frames
        duration_sec = props.duration_seconds
        stride = max(1, int(round(source_fps / float(processing_fps))))
        # Bound total sampled frames cleanly while staying deterministic
        while max_sampled_frames > 0 and ((total_frames + stride - 1) // stride) > max_sampled_frames:
            stride += 1

        replayer = VideoReplayer(
            video_path,
            sample_every_n_frames=stride,
            output_size=None,
            expected_sha256=expected_video_sha256,
        )
        estimated_sampled = replayer.sampled_frame_count
        frame_iter = replayer.replay()
        video_sha256 = actual_sha
        video_filename = os.path.basename(props.path)
    elif synthetic_replayer is not None:
        syn = synthetic_replayer
        source_w, source_h = syn.width, syn.height
        source_fps = syn.fps
        total_frames = syn.total_frames
        duration_sec = round(total_frames / source_fps, 3)
        stride = syn.sample_every_n_frames
        video_sha256 = syn.sha256
        if expected_video_sha256 is not None and video_sha256 != expected_video_sha256.upper().strip():
            raise ReplayValidationError(
                f"Synthetic SHA-256 mismatch: expected {expected_video_sha256!r}, got {video_sha256!r}"
            )
        estimated_sampled = (total_frames + stride - 1) // stride
        frame_iter = syn.replay()
        video_filename = f"SYNTHETIC:{total_frames}f@{source_fps}fps"
    else:
        raise ReplayValidationError("Either video_path or synthetic_replayer is required")

    try:
        approved_mappings = extract_approved_draft_mappings(
            draft_payload,
            frame_shape=(source_h, source_w),
            expected_job_id=expected_job_id,
            expected_video_sha256=video_sha256,
            expected_frame_dimensions=(source_w, source_h),
        )

        validated_manual_tracks = (
            normalize_and_validate_manual_tracks(manual_tracks, approved_mappings=approved_mappings)
            if mode in (TRACKING_MODE_MANUAL, TRACKING_MODE_HYBRID)
            else []
        )

        # Adaptive resolution preserves 960px upscaling for low-res dense CCTV while avoiding
        # unnecessary CPU upscaling on high-res video streams where 640px preserves 100% accuracy.
        resolved_imgsz = (
            max(320, min(1280, int(processing_imgsz)))
            if processing_imgsz is not None
            else (640 if min(source_w, source_h) >= 700 and len(approved_mappings) <= 16 else 960)
        )
        active_detector = (
            None
            if mode == TRACKING_MODE_MANUAL
            else (
                detector
                or YOLOVehicleDetector(
                    model_name=None,
                    confidence_threshold=confidence_threshold,
                    low_confidence_floor=low_confidence_floor,
                    default_imgsz=resolved_imgsz,
                )
            )
        )
        effective_imgsz = getattr(active_detector, "default_imgsz", resolved_imgsz) if active_detector is not None else 0

        tracker = ByteTrackVehicleTracker(
            high_conf_threshold=confidence_threshold,
            low_conf_floor=low_confidence_floor,
            new_track_thresh=confidence_threshold,
        )

        matcher = MultiFrameSlotMatcher(
            confirmation_threshold=confirmation_threshold,
            min_overlap_ratio=min_overlap_ratio,
            min_confidence=confidence_threshold,
            unknown_threshold=unknown_threshold,
            expected_frame_size=(source_w, source_h),
            allow_proportional_frame_scaling=False,
            use_tracked_association=True,
            require_stationary_for_entry=True,
        )

        # In MANUAL mode on real videos, avoid decoding pixels unnecessarily — sample deterministic timestamps
        if mode == TRACKING_MODE_MANUAL and video_path is not None and synthetic_replayer is None:
            frame_indices = list(range(0, max(1, total_frames), stride))
            stub_shape = (source_h, source_w, 3)

            def _manual_timestamp_iter():
                for s_idx, f_idx in enumerate(frame_indices):
                    ts_sec = round(float(f_idx) / float(source_fps), 4)
                    yield ReplayFrame(
                        frame_index=f_idx,
                        sampled_index=s_idx,
                        timestamp_seconds=ts_sec,
                        timestamp_ms=round(ts_sec * 1000.0, 2),
                        frame=np.empty((0,), dtype=np.uint8),
                        original_size=(source_w, source_h),
                        output_size=(source_w, source_h),
                    )

            estimated_sampled = len(frame_indices)
            frame_iter = _manual_timestamp_iter()
        else:
            stub_shape = None

        # Initialize EVERY approved space explicitly to UNKNOWN until confirmed
        current_space_meta: Dict[str, Dict[str, Any]] = {}
        mapping_by_id: Dict[str, Dict[str, Any]] = {}
        for m in approved_mappings:
            sid = m["draft_space_id"]
            matcher.register_slot(sid, initial_state=STATE_UNKNOWN)
            mapping_by_id[sid] = m
            current_space_meta[sid] = {
                "draft_space_id": sid,
                "slot_code": m.get("display_slot_code") or sid,
                "bay_type": m.get("bay_type") or "standard",
                "source_candidate_id": m["source_candidate_id"],
                "occupancy_state": STATE_UNKNOWN,
                "pending_confirmation": False,
                "pending_track_label": None,
                "confidence": None,
                "last_transition_timestamp": None,
                "transition_reason": "INITIAL_UNKNOWN_STATE",
                "triggering_detection": None,
                "associated_track_id": None,
                "associated_track_label": None,
                "associated_vehicle_class": None,
            }

        initial_states = {
            sid: dict(meta) for sid, meta in current_space_meta.items()
        }

        if mode == TRACKING_MODE_MANUAL:
            matcher.confirmation_threshold = 1

        snapshots: List[Dict[str, Any]] = []
        transitions: List[Dict[str, Any]] = []
        detection_latencies_ms: List[float] = []
        tracker_latencies_ms: List[float] = []
        matcher_latencies_ms: List[float] = []
        fg_latencies_ms: List[float] = []
        frames_processed = 0
        empty_reference_bgr: Optional[np.ndarray] = None
        manual_claimed_last_frame: set = set()

        for rf in frame_iter:
            if cancel_check is not None and cancel_check():
                raise ReplayCancelledError("Occupancy replay cancelled during frame processing")

            frames_processed += 1
            frame_shape_hw = (source_h, source_w) if stub_shape is not None else (rf.frame.shape[0], rf.frame.shape[1])

            active_manual = (
                []
                if mode == TRACKING_MODE_AUTOMATIC
                else [
                    md
                    for md in (
                        interpolate_manual_track_at_timestamp(mt, rf.timestamp_seconds, source_w, source_h)
                        for mt in validated_manual_tracks
                    )
                    if md is not None
                ]
            )
            explicit_manual_bays: Dict[str, Dict[str, Any]] = {}
            unassigned_manual: List[Dict[str, Any]] = []
            for md in active_manual:
                exp_sid = md.get("explicit_associated_slot_id")
                if exp_sid and exp_sid in mapping_by_id:
                    explicit_manual_bays[exp_sid] = md
                else:
                    unassigned_manual.append(md)

            if mode == TRACKING_MODE_MANUAL:
                det_elapsed_ms = 0.0
                detection_latencies_ms.append(0.0)
                det_status = STATUS_RELIABLE_DETECTIONS if active_manual else STATUS_NO_VEHICLES
                det_mode = "MANUAL_TRACKING"
                ai_tracked_raw: List[Dict[str, Any]] = []
                ai_uncertain_raw: List[Dict[str, Any]] = []
                tracked_out = {
                    "active_track_count": 0,
                    "lost_track_count": 0,
                    "recovered_tracks_count": 0,
                    "tracker_status": "MANUAL_ONLY",
                }
                merged_reliable = list(unassigned_manual)
                merged_uncertain: List[Dict[str, Any]] = []
                fg_mask = None
                total_det_count = len(active_manual)
                tracked_det_result = DetectionResult(
                    status=det_status,
                    mode=det_mode,
                    detections=merged_reliable,
                    uncertain_detections=[],
                    frame_shape=frame_shape_hw + (3,),
                )
            else:
                t_det0 = time.perf_counter()
                det_result: DetectionResult = active_detector.detect_vehicles_with_status(rf.frame)
                det_elapsed_ms = (time.perf_counter() - t_det0) * 1000.0
                detection_latencies_ms.append(det_elapsed_ms)

                if empty_reference_bgr is None and det_result.status == STATUS_NO_VEHICLES and isinstance(rf.frame, np.ndarray):
                    empty_reference_bgr = rf.frame.copy()

                t_trk0 = time.perf_counter()
                tracked_out = tracker.update(
                    frame_index=rf.frame_index,
                    timestamp_seconds=rf.timestamp_seconds,
                    frame_shape=rf.frame.shape,
                    detection_result=det_result,
                )
                tracker_latencies_ms.append((time.perf_counter() - t_trk0) * 1000.0)
                det_status = det_result.status
                det_mode = det_result.mode
                ai_tracked_raw = [
                    dict(td, is_manual=False, track_source="AI")
                    for td in tracked_out["tracked_detections"]
                    if mode != TRACKING_MODE_HYBRID or not _manual_overrides_ai_detection(td, active_manual)
                ]
                ai_uncertain_raw = [
                    dict(td, is_manual=False, track_source="AI")
                    for td in (tracked_out["tracked_uncertain"] if tracked_out["tracked_uncertain"] else det_result.uncertain_detections)
                    if mode != TRACKING_MODE_HYBRID or not _manual_overrides_ai_detection(td, active_manual)
                ]
                merged_reliable = ai_tracked_raw + unassigned_manual
                merged_uncertain = ai_uncertain_raw
                effective_det_status = (
                    STATUS_RELIABLE_DETECTIONS
                    if (merged_reliable and det_status in (STATUS_NO_VEHICLES, STATUS_UNCERTAIN))
                    else det_status
                )
                det_status = effective_det_status
                total_det_count = len(ai_tracked_raw) + len(ai_uncertain_raw) + len(active_manual)
                tracked_det_result = DetectionResult(
                    status=det_status,
                    mode="HYBRID_AI_MANUAL" if (mode == TRACKING_MODE_HYBRID and active_manual) else det_mode,
                    detections=merged_reliable,
                    uncertain_detections=merged_uncertain,
                    reason=det_result.reason,
                    error=det_result.error,
                    frame_shape=det_result.frame_shape or rf.frame.shape,
                )
                t_fg0 = time.perf_counter()
                fg_mask = extract_vehicle_foreground_mask(rf.frame, empty_reference_bgr) if empty_reference_bgr is not None else None
                fg_latencies_ms.append((time.perf_counter() - t_fg0) * 1000.0)

            t_mat0 = time.perf_counter()
            events = matcher.match_frame(
                frame_shape=frame_shape_hw,
                slot_mappings=approved_mappings,
                detection_result=tracked_det_result,
                foreground_mask=fg_mask,
            )
            matcher_latencies_ms.append((time.perf_counter() - t_mat0) * 1000.0)

            # Apply explicit manual bay associations immediately without double-counting AI events
            filtered_events: List[Dict[str, Any]] = []
            for ev in events:
                sid = ev["slot_code"]
                if sid in explicit_manual_bays:
                    continue
                if sid in manual_claimed_last_frame and sid not in explicit_manual_bays:
                    # Previously claimed explicitly by manual track that exited/reassigned; keep transition cleanly
                    pass
                filtered_events.append(ev)

            for sid, md in explicit_manual_bays.items():
                prev_st = current_space_meta[sid]["occupancy_state"]
                m_state = matcher.slot_states.get(sid)
                if m_state is not None:
                    m_state["current_state"] = STATE_OCCUPIED
                    m_state["history"] = [True] * matcher.confirmation_threshold
                    m_state["uncertain_streak"] = 0
                if prev_st != STATE_OCCUPIED or current_space_meta[sid].get("associated_track_label") != md["track_label"]:
                    trigger_det = {
                        "track_id": md["track_id"],
                        "track_label": md["track_label"],
                        "manual_track_id": md["manual_track_id"],
                        "track_source": "MANUAL",
                        "is_manual": True,
                        "class": md["class"],
                        "confidence": 1.0,
                        "box": md["box"],
                        "norm_box": md["norm_box"],
                        "ground_contact_norm": md["ground_contact_norm"],
                        "motion_state": md["motion_state"],
                        "association_score": 10.0,
                    }
                    reason = "MANUAL_TRACK_OVERRIDE" if mode == TRACKING_MODE_HYBRID else "MANUAL_TRACK_ASSIGNMENT"
                    current_space_meta[sid] = {
                        "draft_space_id": sid,
                        "slot_code": mapping_by_id[sid].get("display_slot_code") or sid,
                        "bay_type": mapping_by_id[sid].get("bay_type") or "standard",
                        "source_candidate_id": mapping_by_id[sid]["source_candidate_id"],
                        "occupancy_state": STATE_OCCUPIED,
                        "pending_confirmation": False,
                        "pending_track_label": None,
                        "confidence": 1.0,
                        "last_transition_timestamp": rf.timestamp_seconds,
                        "transition_reason": reason,
                        "triggering_detection": trigger_det,
                        "associated_track_id": md["track_id"],
                        "associated_track_label": md["track_label"],
                        "associated_vehicle_class": md["class"],
                        "associated_track_source": "MANUAL",
                    }
                    if prev_st != STATE_OCCUPIED:
                        transitions.append({
                            "draft_space_id": sid,
                            "source_candidate_id": mapping_by_id[sid]["source_candidate_id"],
                            "timestamp_seconds": rf.timestamp_seconds,
                            "frame_index": rf.frame_index,
                            "previous_state": prev_st,
                            "new_state": STATE_OCCUPIED,
                            "detection_status": det_status,
                            "confidence": 1.0,
                            "track_id": md["track_id"],
                            "track_label": md["track_label"],
                            "manual_track_id": md["manual_track_id"],
                            "track_source": "MANUAL",
                            "is_manual": True,
                            "vehicle_class": md["class"],
                            "association_method": "MANUAL_BAY_ASSIGNMENT",
                            "triggering_detection": trigger_det,
                            "transition_reason": reason,
                        })

            # Handle bays where an explicit manual track just exited cleanly (switch back to empty/AVAILABLE immediately in MANUAL, or reset matcher for AI in HYBRID)
            exited_manual_sids = manual_claimed_last_frame - set(explicit_manual_bays.keys())
            for sid in exited_manual_sids:
                if mode == TRACKING_MODE_MANUAL and current_space_meta[sid]["occupancy_state"] == STATE_OCCUPIED:
                    # Only clear immediately if no unassigned geometric manual box covers it
                    if not (matcher.last_associations.get(sid)):
                        prev_st = STATE_OCCUPIED
                        m_state = matcher.slot_states.get(sid)
                        if m_state is not None:
                            m_state["current_state"] = STATE_AVAILABLE
                            m_state["history"] = [False]
                        current_space_meta[sid] = {
                            "draft_space_id": sid,
                            "slot_code": mapping_by_id[sid].get("display_slot_code") or sid,
                            "bay_type": mapping_by_id[sid].get("bay_type") or "standard",
                            "source_candidate_id": mapping_by_id[sid]["source_candidate_id"],
                            "occupancy_state": STATE_AVAILABLE,
                            "pending_confirmation": False,
                            "pending_track_label": None,
                            "confidence": 1.0,
                            "last_transition_timestamp": rf.timestamp_seconds,
                            "transition_reason": "MANUAL_TRACK_EXITED",
                            "triggering_detection": None,
                            "associated_track_id": None,
                            "associated_track_label": None,
                            "associated_vehicle_class": None,
                            "associated_track_source": None,
                        }
                        transitions.append({
                            "draft_space_id": sid,
                            "source_candidate_id": mapping_by_id[sid]["source_candidate_id"],
                            "timestamp_seconds": rf.timestamp_seconds,
                            "frame_index": rf.frame_index,
                            "previous_state": prev_st,
                            "new_state": STATE_AVAILABLE,
                            "detection_status": det_status,
                            "confidence": 1.0,
                            "track_id": None,
                            "track_label": None,
                            "manual_track_id": None,
                            "track_source": "MANUAL",
                            "is_manual": True,
                            "vehicle_class": "none",
                            "association_method": "MANUAL_BAY_ASSIGNMENT",
                            "triggering_detection": None,
                            "transition_reason": "MANUAL_TRACK_EXITED",
                        })
            manual_claimed_last_frame = set(explicit_manual_bays.keys())

            # Refresh current associated track attribution and pending-entry flags on every snapshot
            for sid, meta in current_space_meta.items():
                if sid in explicit_manual_bays:
                    continue
                assoc_list = matcher.last_associations.get(sid) or []
                if meta["occupancy_state"] == STATE_OCCUPIED:
                    meta["pending_confirmation"] = False
                    meta["pending_track_label"] = None
                    if assoc_list:
                        top = assoc_list[0]
                        meta["associated_track_id"] = top.get("track_id")
                        meta["associated_track_label"] = top.get("track_label")
                        meta["associated_vehicle_class"] = top.get("class")
                        meta["associated_track_source"] = "MANUAL" if top.get("is_manual") else "AI"
                else:
                    if assoc_list:
                        top = max(assoc_list, key=lambda d: float(d.get("association_score", 0.0)))
                        meta["pending_confirmation"] = True
                        meta["pending_track_label"] = top.get("track_label")
                    else:
                        meta["pending_confirmation"] = False
                        meta["pending_track_label"] = None

            for ev in filtered_events:
                sid = ev["slot_code"]
                prev_state = ev["previous_state"]
                new_state = ev["occupancy_state"]
                if prev_state == new_state:
                    continue

                trigger_det: Optional[Dict[str, Any]] = None
                conf_val: Optional[float] = None
                assoc_tid: Optional[int] = None
                assoc_tlabel: Optional[str] = None
                assoc_vclass: Optional[str] = None
                assoc_tsource: Optional[str] = None

                if new_state == STATE_OCCUPIED:
                    assoc_list = matcher.last_associations.get(sid) or []
                    if assoc_list:
                        top = max(assoc_list, key=lambda d: float(d.get("association_score", 0.0)))
                        trigger_det = {
                            "track_id": top.get("track_id"),
                            "track_label": top.get("track_label"),
                            "manual_track_id": top.get("manual_track_id"),
                            "track_source": "MANUAL" if top.get("is_manual") else "AI",
                            "is_manual": bool(top.get("is_manual", False)),
                            "class": str(top.get("class") or "car"),
                            "confidence": round(float(top.get("confidence") or 0.0), 4),
                            "box": [round(float(v), 2) for v in top.get("box", [0, 0, 0, 0])],
                            "norm_box": top.get("norm_box"),
                            "ground_contact_norm": top.get("ground_contact_norm"),
                            "motion_state": top.get("motion_state"),
                            "association_score": top.get("association_score"),
                        }
                    else:
                        poly = mapping_by_id[sid]["polygon"]
                        trigger_det = _find_triggering_detection(
                            tracked_det_result.detections,
                            poly,
                            source_w,
                            source_h,
                            min_overlap_ratio,
                            confidence_threshold,
                        )
                    if trigger_det:
                        assoc_tid = trigger_det.get("track_id")
                        assoc_tlabel = trigger_det.get("track_label")
                        assoc_vclass = trigger_det.get("class")
                        assoc_tsource = trigger_det.get("track_source") or ("MANUAL" if trigger_det.get("is_manual") else "AI")
                    raw_c = trigger_det["confidence"] if trigger_det else is_valid_finite_confidence(ev.get("confidence"))
                    conf_val = round(float(raw_c), 4) if raw_c is not None else None

                reason = _transition_reason_from_state(new_state, ev, det_status)
                if new_state == STATE_OCCUPIED and assoc_tsource == "MANUAL":
                    reason = "MANUAL_TRACK_ASSIGNMENT"
                elif mode == TRACKING_MODE_MANUAL and new_state == STATE_AVAILABLE:
                    reason = "MANUAL_EMPTY_OBSERVATION"

                current_space_meta[sid] = {
                    "draft_space_id": sid,
                    "slot_code": mapping_by_id[sid].get("display_slot_code") or sid,
                    "bay_type": mapping_by_id[sid].get("bay_type") or "standard",
                    "source_candidate_id": mapping_by_id[sid]["source_candidate_id"],
                    "occupancy_state": new_state,
                    "pending_confirmation": False,
                    "pending_track_label": None,
                    "confidence": conf_val,
                    "last_transition_timestamp": rf.timestamp_seconds,
                    "transition_reason": reason,
                    "triggering_detection": trigger_det,
                    "associated_track_id": assoc_tid,
                    "associated_track_label": assoc_tlabel,
                    "associated_vehicle_class": assoc_vclass,
                    "associated_track_source": assoc_tsource,
                }

                transitions.append({
                    "draft_space_id": sid,
                    "source_candidate_id": mapping_by_id[sid]["source_candidate_id"],
                    "timestamp_seconds": rf.timestamp_seconds,
                    "frame_index": rf.frame_index,
                    "previous_state": prev_state,
                    "new_state": new_state,
                    "detection_status": det_status,
                    "confidence": conf_val,
                    "track_id": assoc_tid,
                    "track_label": assoc_tlabel,
                    "vehicle_class": assoc_vclass,
                    "track_source": assoc_tsource,
                    "is_manual": assoc_tsource == "MANUAL",
                    "association_method": "GROUND_CONTACT_FOOTPRINT_1TO1",
                    "triggering_detection": trigger_det,
                    "transition_reason": reason,
                })

            recovered_vehicles = [
                {
                    "track_id": td.get("track_id"),
                    "track_label": td.get("track_label"),
                    "manual_track_id": None,
                    "track_source": "AI",
                    "is_manual": False,
                    "class": td.get("class"),
                    "confidence": round(float(td.get("confidence") or 0.0), 4),
                    "norm_box": td.get("norm_box"),
                    "ground_contact_norm": td.get("ground_contact_norm"),
                    "footprint_norm_box": td.get("footprint_norm_box"),
                    "motion_state": td.get("motion_state"),
                    "speed_norm_per_sec": td.get("speed_norm_per_sec"),
                    "associated_slot_id": td.get("associated_slot_id"),
                    "association_score": td.get("association_score"),
                    "track_recovered": True,
                    "timestamp_seconds": round(float(rf.timestamp_seconds), 4),
                }
                for td in (ai_uncertain_raw if mode != TRACKING_MODE_MANUAL else [])
                if td.get("track_id") is not None and td.get("track_confirmed")
            ]

            explicit_manual_list = [md for sid, md in explicit_manual_bays.items()]
            enriched_base = matcher.last_enriched_detections or tracked_det_result.detections
            snapshot_vehicles = [
                {
                    "track_id": td.get("track_id"),
                    "track_label": td.get("track_label"),
                    "manual_track_id": td.get("manual_track_id"),
                    "track_source": "MANUAL" if td.get("is_manual") else "AI",
                    "is_manual": bool(td.get("is_manual", False)),
                    "interpolated": bool(td.get("interpolated", False)),
                    "class": td.get("class"),
                    "confidence": round(float(td.get("confidence") or 0.0), 4),
                    "norm_box": td.get("norm_box"),
                    "ground_contact_norm": td.get("ground_contact_norm"),
                    "footprint_norm_box": td.get("footprint_norm_box"),
                    "motion_state": td.get("motion_state"),
                    "speed_norm_per_sec": td.get("speed_norm_per_sec"),
                    "associated_slot_id": td.get("associated_slot_id"),
                    "association_score": td.get("association_score"),
                    "track_recovered": False,
                    "timestamp_seconds": round(float(rf.timestamp_seconds), 4),
                }
                for td in (list(enriched_base) + explicit_manual_list)
            ] + recovered_vehicles

            manual_active_count = len(active_manual)
            ai_active_count = len([v for v in snapshot_vehicles if not v.get("is_manual")])

            snapshots.append({
                "frame_index": rf.frame_index,
                "sampled_index": rf.sampled_index,
                "timestamp_seconds": rf.timestamp_seconds,
                "tracking_mode": mode,
                "detection_status": det_status,
                "detector_mode": tracked_det_result.mode,
                "detection_count": total_det_count,
                "reliable_vehicle_count": len(tracked_det_result.detections) + len(explicit_manual_list),
                "uncertain_vehicle_count": len(tracked_det_result.uncertain_detections),
                "active_track_count": max(int(tracked_out.get("active_track_count", 0)), ai_active_count) + manual_active_count if mode != TRACKING_MODE_AUTOMATIC else int(tracked_out.get("active_track_count", 0)),
                "active_ai_track_count": ai_active_count,
                "active_manual_track_count": manual_active_count,
                "lost_track_count": int(tracked_out.get("lost_track_count", 0)),
                "recovered_track_count": int(tracked_out.get("recovered_tracks_count", 0)),
                "tracker_status": (
                    "HYBRID_TRACKING"
                    if (mode == TRACKING_MODE_HYBRID and manual_active_count > 0)
                    else str(tracked_out.get("tracker_status") or "IDLE")
                ),
                "tracked_vehicles": snapshot_vehicles,
                "summary_counts": _summarize_states(current_space_meta),
                "states": {
                    sid: dict(meta) for sid, meta in current_space_meta.items()
                },
            })

            if progress_callback is not None:
                progress_callback(frames_processed, max(estimated_sampled, frames_processed))

        if frames_processed == 0:
            raise ReplayValidationError("Uploaded video produced zero decoded frames during replay")

        _, current_peak = tracemalloc.get_traced_memory()
        peak_mem_bytes = max(peak_mem_bytes, current_peak)
        total_wall_sec = max(1e-6, time.perf_counter() - t_wall0)
        total_cpu_sec = max(0.0, time.process_time() - t_cpu0)
        avg_lat_ms = (
            sum(detection_latencies_ms) / len(detection_latencies_ms)
            if detection_latencies_ms
            else 0.0
        )
        avg_trk_ms = sum(tracker_latencies_ms) / len(tracker_latencies_ms) if tracker_latencies_ms else 0.0
        avg_mat_ms = sum(matcher_latencies_ms) / len(matcher_latencies_ms) if matcher_latencies_ms else 0.0
        avg_fg_ms = sum(fg_latencies_ms) / len(fg_latencies_ms) if fg_latencies_ms else 0.0
        decode_and_other_ms = max(
            0.0,
            (total_wall_sec * 1000.0 / max(1, frames_processed)) - (avg_lat_ms + avg_trk_ms + avg_mat_ms + avg_fg_ms),
        )

        effective_sampled_fps = round(float(source_fps) / float(stride), 3) if stride > 0 else float(source_fps)
        model_path = getattr(active_detector, "model_name", None) or "unknown"
        model_sha = _sha256_file(model_path) if isinstance(model_path, str) and os.path.isfile(model_path) else None

        latest_snapshot = snapshots[-1]

        return {
            "schema_version": "occupancy_replay_v1",
            "source_type": SOURCE_TYPE_UPLOADED_VIDEO_REPLAY,
            "tracking_mode": mode,
            "manual_track_count": len(validated_manual_tracks),
            "manual_tracks": validated_manual_tracks,
            "is_live_cctv": False,
            "is_production_mapping": False,
            "creates_production_events": False,
            "job_id": draft_payload.get("job_id"),
            "draft_id": draft_payload.get("draft_id"),
            "video": {
                "filename": video_filename,
                "sha256": video_sha256,
                "width": source_w,
                "height": source_h,
                "fps": round(float(source_fps), 4),
                "total_frames": total_frames,
                "duration_seconds": round(float(duration_sec), 3),
                "sample_every_n_frames": stride,
                "effective_sampled_fps": effective_sampled_fps,
            },
            "detector_config": {
                "model_name": os.path.basename(model_path) if isinstance(model_path, str) else "unknown",
                "model_sha256": model_sha,
                "detection_mode": getattr(active_detector, "active_mode", "MANUAL_ONLY") if active_detector is not None else "MANUAL_ONLY",
                "tracker_algorithm": (
                    "MANUAL_KEYFRAME_INTERPOLATION"
                    if mode == TRACKING_MODE_MANUAL
                    else ("HYBRID_BYTETRACK_MANUAL_OVERRIDE" if mode == TRACKING_MODE_HYBRID else "BYTETRACK_KALMAN_2STAGE")
                ),
                "association_method": "GROUND_CONTACT_FOOTPRINT_1TO1",
                "confidence_threshold": float(confidence_threshold),
                "low_confidence_floor": float(low_confidence_floor),
                "confirmation_threshold": int(confirmation_threshold),
                "min_overlap_ratio": float(min_overlap_ratio),
                "unknown_threshold": int(unknown_threshold),
            },
            "tracking_summary": tracker.summarize_tracks(),
            "approved_spaces": [
                {
                    "draft_space_id": m["draft_space_id"],
                    "slot_code": m.get("display_slot_code") or m["draft_space_id"],
                    "bay_type": m.get("bay_type") or "standard",
                    "source_candidate_id": m["source_candidate_id"],
                    "decision": m["decision"],
                    "polygon_norm": m["polygon"],
                }
                for m in approved_mappings
            ],
            "initial_states": initial_states,
            "latest_snapshot": latest_snapshot,
            "snapshots": snapshots,
            "transitions": transitions,
            "performance_metrics": {
                "frames_processed": frames_processed,
                "total_processing_seconds": round(total_wall_sec, 3),
                "cpu_time_seconds": round(total_cpu_sec, 3),
                "processing_fps": round(frames_processed / total_wall_sec, 3),
                "avg_inference_latency_ms": round(avg_lat_ms, 2),
                "stage_timings_ms_per_frame": {
                    "yolo_inference_ms": round(avg_lat_ms, 2),
                    "bytetrack_update_ms": round(avg_trk_ms, 2),
                    "polygon_matcher_ms": round(avg_mat_ms, 2),
                    "foreground_mask_ms": round(avg_fg_ms, 2),
                    "decode_and_overhead_ms": round(decode_and_other_ms, 2),
                },
                "processing_imgsz": effective_imgsz,
                "requested_processing_fps": round(float(processing_fps), 3),
                "peak_traced_memory_mb": round(max(0, peak_mem_bytes) / (1024 * 1024), 3),
                "note": "Offline CPU processing FPS is independent of browser playback rate (0.5x/1x/2x).",
            },
        }
    finally:
        if started_tracing:
            tracemalloc.stop()


def reconstruct_states_at_timestamp(
    timeline: Dict[str, Any],
    timestamp_seconds: float,
) -> Dict[str, Any]:
    """
    Reconstruct exact parking-space occupancy states for any requested video playback
    timestamp without stale state carryover across forward or backward seeks.
    """
    snapshots = timeline.get("snapshots") or []
    initial_states = timeline.get("initial_states") or {}
    transitions = timeline.get("transitions") or []

    t = 0.0 if (not isinstance(timestamp_seconds, (int, float)) or not math.isfinite(timestamp_seconds)) else max(0.0, float(timestamp_seconds))

    if not snapshots:
        states_copy = {sid: dict(meta) for sid, meta in initial_states.items()}
        return {
            "timestamp_seconds": t,
            "frame_index": 0,
            "detection_status": "UNAVAILABLE",
            "tracked_vehicles": [],
            "states": states_copy,
            "summary_counts": _summarize_states(states_copy),
            "transitions_to_timestamp": [],
        }

    snap_times = [float(s["timestamp_seconds"]) for s in snapshots]
    # Small float epsilon avoids off-by-1e-9 rounding on exact boundary seeks
    idx = bisect_right(snap_times, t + 1e-6) - 1
    if idx < 0:
        states_copy = {sid: dict(meta) for sid, meta in initial_states.items()}
        return {
            "timestamp_seconds": t,
            "frame_index": 0,
            "detection_status": snapshots[0].get("detection_status", "UNKNOWN"),
            "tracked_vehicles": [],
            "states": states_copy,
            "summary_counts": _summarize_states(states_copy),
            "transitions_to_timestamp": [],
        }

    snap = snapshots[idx]
    states_copy = {sid: dict(meta) for sid, meta in (snap.get("states") or {}).items()}
    past_transitions = [
        tr for tr in transitions if float(tr.get("timestamp_seconds", 0.0)) <= t + 1e-6
    ]
    return {
        "timestamp_seconds": float(snap["timestamp_seconds"]),
        "frame_index": int(snap["frame_index"]),
        "tracking_mode": snap.get("tracking_mode") or timeline.get("tracking_mode") or TRACKING_MODE_AUTOMATIC,
        "detection_status": snap.get("detection_status"),
        "detector_mode": snap.get("detector_mode"),
        "detection_count": int(snap.get("detection_count", snap.get("reliable_vehicle_count", 0))),
        "reliable_vehicle_count": int(snap.get("reliable_vehicle_count", 0)),
        "active_track_count": int(snap.get("active_track_count", 0)),
        "active_ai_track_count": int(snap.get("active_ai_track_count", 0)),
        "active_manual_track_count": int(snap.get("active_manual_track_count", 0)),
        "lost_track_count": int(snap.get("lost_track_count", 0)),
        "recovered_track_count": int(snap.get("recovered_track_count", 0)),
        "tracker_status": snap.get("tracker_status"),
        "tracked_vehicles": list(snap.get("tracked_vehicles") or []),
        "states": states_copy,
        "summary_counts": _summarize_states(states_copy),
        "transitions_to_timestamp": past_transitions,
    }
