"""
Offline evaluation runner for BayPilot vehicle detection and parking occupancy.

Processes a video (real or synthetic) frame-by-frame using YOLOVehicleDetector
and MultiFrameSlotMatcher against an isolated polygon configuration, validates
manifest/video/geometry compatibility before running, and computes independent
detection and occupancy metrics against manually annotated ground truth.

Safety contract:
- No live camera activation.
- No RTSP/CCTV connection.
- No backend API calls.
- No parksmart.db writes.
- Detector failure and invalid frames cannot emit AVAILABLE transitions.
"""
from __future__ import annotations

import hashlib
import math
import os
import platform
import sys
import time
from dataclasses import dataclass, field
from typing import Any, Dict, Generator, List, Optional, Tuple

import cv2

from ai.detector import (
    DetectionResult,
    STATUS_DETECTOR_FAILURE,
    STATUS_INVALID_FRAME,
    STATUS_UNCERTAIN,
    YOLOVehicleDetector,
)
from ai.polygon_matcher import MultiFrameSlotMatcher
from ai.evaluation.annotation import (
    AnnotationValidationError,
    GTAnnotationManifest,
    GTFrameAnnotation,
    validate_manifest,
)
from ai.evaluation.eval_camera import EvalPolygonConfigError, build_eval_slot_mappings
from ai.evaluation.metrics import (
    DetectionMetrics,
    FrameDetectionMatch,
    IOU_MATCH_THRESHOLD,
    OccupancyFrameResult,
    OccupancyMetrics,
    compute_default_transition_tolerance_seconds,
    compute_detection_metrics,
    compute_occupancy_metrics,
    match_frame_detections,
    validate_transition_tolerance_seconds,
)
from ai.evaluation.video_replay import ReplayFrame, SyntheticVideoReplayer, VideoReplayer


UNCERTAIN_DETECTOR_STATUSES = frozenset({
    STATUS_DETECTOR_FAILURE,
    STATUS_INVALID_FRAME,
    STATUS_UNCERTAIN,
})


def _file_sha256(path: Optional[str]) -> Optional[str]:
    if not path or not os.path.isfile(path):
        return None
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest().upper()


@dataclass
class EvalConfig:
    """
    Configuration for one evaluation run.
    All polygon specs must be manually calibrated — never copied from production DB.
    """
    # Video source (mutually exclusive: either real file or synthetic replayer)
    video_path: Optional[str] = None
    synthetic_replayer: Optional[SyntheticVideoReplayer] = None

    # Sampling & geometry
    sample_every_n_frames: int = 1
    output_size: Optional[Tuple[int, int]] = None
    expected_video_sha256: Optional[str] = None
    expected_frame_size: Optional[Tuple[int, int]] = None
    allow_proportional_frame_scaling: bool = True

    # Detector & matching thresholds
    confidence_threshold: float = 0.35
    low_confidence_floor: float = 0.10
    confirmation_threshold: int = 3
    min_overlap_ratio: float = 0.30
    unknown_threshold: Optional[int] = None
    iou_threshold: float = IOU_MATCH_THRESHOLD
    max_transition_delay_seconds: Optional[float] = None

    # Polygon specs: list of {slot_code: str, polygon: [[x,y]...]}
    polygon_specs: List[Dict[str, Any]] = field(default_factory=list)
    evaluation_camera_id: str = "EVAL_CAM"

    # Ground truth manifest
    manifest: Optional[GTAnnotationManifest] = None

    # Output
    results_dir: str = "ai/evaluation/results"
    run_label: str = "eval_run"


@dataclass
class PerFrameResult:
    """Combined per-frame result stored for CSV/JSON export."""
    frame_index: int
    sampled_index: int
    timestamp_seconds: float
    detection_status: str
    detected_vehicle_count: int
    uncertain_vehicle_count: int
    slot_events: List[Dict[str, Any]]
    slot_states: Dict[str, str]
    detection_latency_ms: float
    matching_latency_ms: float
    frame_match: Optional[FrameDetectionMatch] = None
    occupancy_results: List[OccupancyFrameResult] = field(default_factory=list)


@dataclass
class EvalRunResult:
    """Complete reproducible result of one evaluation run."""
    config: EvalConfig
    video_sha256: Optional[str]
    video_filename: str
    is_synthetic: bool
    total_frames_in_source: int
    sampled_frame_count: int
    fps: float
    frame_width: int
    frame_height: int
    valid_slot_mappings: List[Dict[str, Any]]
    rejected_slot_mappings: List[Dict[str, Any]]
    per_frame_results: List[PerFrameResult]
    all_state_transitions: List[Dict[str, Any]]
    detection_metrics: DetectionMetrics
    occupancy_metrics: Optional[OccupancyMetrics]
    execution_environment: Dict[str, Any]
    duration_seconds: float
    model_name: str = ""
    model_path: str = ""
    model_sha256: Optional[str] = None
    weights_source: str = ""
    detection_mode: str = ""
    annotation_schema_version: Optional[str] = None
    max_transition_delay_seconds: float = 3.0
    errors: List[str] = field(default_factory=list)


def _get_execution_environment() -> Dict[str, Any]:
    import torch
    import ultralytics
    env: Dict[str, Any] = {
        "python": sys.version.split()[0],
        "platform": platform.platform(),
        "cpu_count": os.cpu_count(),
        "torch": torch.__version__,
        "cuda_available": torch.cuda.is_available(),
        "ultralytics": ultralytics.__version__,
        "opencv": cv2.__version__,
    }
    try:
        import numpy as np
        env["numpy"] = np.__version__
    except ImportError:
        pass
    return env


def _validate_manifest_against_video(
    manifest: GTAnnotationManifest,
    *,
    video_sha256: Optional[str],
    source_width: int,
    source_height: int,
    source_fps: float,
    total_frames: int,
) -> None:
    """Verify manifest integrity and compatibility with the actual decoded video metadata."""
    manifest_errors = validate_manifest(manifest)
    if manifest_errors:
        raise AnnotationValidationError(
            f"Ground-truth manifest has {len(manifest_errors)} validation error(s):\n"
            + "\n".join(f"  - {e}" for e in manifest_errors)
        )

    if manifest.video_sha256 is not None and video_sha256 is not None:
        if manifest.video_sha256.upper().strip() != video_sha256.upper().strip():
            raise ValueError(
                f"Manifest video_sha256 mismatch: manifest={manifest.video_sha256!r}, "
                f"actual={video_sha256!r}"
            )

    if manifest.frame_width != source_width or manifest.frame_height != source_height:
        raise ValueError(
            f"Manifest video dimensions mismatch: manifest={manifest.frame_width}x{manifest.frame_height}, "
            f"actual={source_width}x{source_height}"
        )

    if abs(float(manifest.fps) - float(source_fps)) > 1e-2:
        raise ValueError(
            f"Manifest FPS mismatch: manifest={manifest.fps}, actual={source_fps}"
        )

    if total_frames > 0:
        for i, fa in enumerate(manifest.frame_annotations):
            if fa.frame_index >= total_frames:
                raise AnnotationValidationError(
                    f"frame_annotations[{i}].frame_index={fa.frame_index} exceeds video total_frames={total_frames}"
                )
        for i, t in enumerate(manifest.transitions):
            if t.frame_index >= total_frames:
                raise AnnotationValidationError(
                    f"transitions[{i}].frame_index={t.frame_index} exceeds video total_frames={total_frames}"
                )
        for i, ui in enumerate(manifest.uncertain_intervals):
            if isinstance(ui, dict) and isinstance(ui.get("end_frame"), int) and ui["end_frame"] >= total_frames:
                raise AnnotationValidationError(
                    f"uncertain_intervals[{i}].end_frame={ui['end_frame']} exceeds video total_frames={total_frames}"
                )


def run_evaluation(config: EvalConfig) -> EvalRunResult:
    """
    Execute one complete offline evaluation pass.

    1. Validates config thresholds and opens video source (real or synthetic).
    2. Verifies manifest validity, checksum, dimensions, FPS, and frame bounds.
    3. Validates polygon configuration against video dimensions (fails closed on mismatch).
    4. Runs YOLOVehicleDetector + MultiFrameSlotMatcher across sampled frames.
    5. Evaluates emitted events (never falsely flagging cached states) and computes
       independent detection + occupancy + transition metrics.
    """
    t_start = time.monotonic()

    if config.sample_every_n_frames < 1:
        raise ValueError(f"sample_every_n_frames must be >= 1, got {config.sample_every_n_frames}")
    if config.confirmation_threshold < 1:
        raise ValueError(f"confirmation_threshold must be >= 1, got {config.confirmation_threshold}")
    if not math.isfinite(config.iou_threshold) or not (0.0 < config.iou_threshold <= 1.0):
        raise ValueError(f"iou_threshold must be finite in (0.0, 1.0], got {config.iou_threshold}")

    # ------------------------------------------------------------------ #
    # 1. Prepare video source
    # ------------------------------------------------------------------ #
    if config.video_path is not None and config.synthetic_replayer is None:
        replayer = VideoReplayer(
            config.video_path,
            sample_every_n_frames=config.sample_every_n_frames,
            output_size=config.output_size,
            expected_sha256=config.expected_video_sha256,
        )
        props = replayer.properties
        video_sha256 = props.sha256
        video_filename = os.path.basename(props.path)
        is_synthetic = False
        total_frames = props.total_frames
        fps = props.fps
        source_w, source_h = props.width, props.height
        frame_w, frame_h = (
            (config.output_size[0], config.output_size[1])
            if config.output_size else (source_w, source_h)
        )
        frame_gen: Generator[ReplayFrame, None, None] = replayer.replay()
    elif config.synthetic_replayer is not None:
        syn = config.synthetic_replayer
        video_sha256 = syn.sha256
        video_filename = f"SYNTHETIC:{syn.total_frames}f@{syn.fps}fps"
        is_synthetic = True
        total_frames = syn.total_frames
        fps = syn.fps
        source_w, source_h = syn.width, syn.height
        if config.expected_video_sha256 is not None:
            if config.expected_video_sha256.upper().strip() != video_sha256.upper().strip():
                raise ValueError(
                    f"Synthetic video SHA-256 mismatch: expected={config.expected_video_sha256!r}, got={video_sha256!r}"
                )
        frame_w, frame_h = (
            (config.output_size[0], config.output_size[1])
            if config.output_size else (source_w, source_h)
        )
        frame_gen = syn.replay()
    else:
        raise ValueError("EvalConfig must specify either video_path or synthetic_replayer")

    # ------------------------------------------------------------------ #
    # 2. Verify manifest compatibility & transition tolerance
    # ------------------------------------------------------------------ #
    if config.manifest is not None:
        _validate_manifest_against_video(
            config.manifest,
            video_sha256=video_sha256,
            source_width=source_w,
            source_height=source_h,
            source_fps=fps,
            total_frames=total_frames,
        )

    if config.max_transition_delay_seconds is not None:
        resolved_tol = validate_transition_tolerance_seconds(config.max_transition_delay_seconds)
    else:
        resolved_tol = compute_default_transition_tolerance_seconds(
            confirmation_threshold=config.confirmation_threshold,
            sample_every_n_frames=config.sample_every_n_frames,
            fps=fps,
        )

    # ------------------------------------------------------------------ #
    # 3. Build & validate isolated polygon configuration (fail closed)
    # ------------------------------------------------------------------ #
    expected_frame_size = config.expected_frame_size
    if expected_frame_size is None:
        expected_frame_size = (
            (config.manifest.frame_width, config.manifest.frame_height)
            if config.manifest is not None
            else (source_w, source_h)
        )

    frame_shape_for_poly = (frame_h, frame_w, 3)
    valid_mappings, rejected_mappings = build_eval_slot_mappings(
        config.polygon_specs,
        frame_shape=frame_shape_for_poly,
        expected_frame_size=expected_frame_size,
        allow_proportional_frame_scaling=config.allow_proportional_frame_scaling,
        evaluation_camera_id=config.evaluation_camera_id,
    )

    if rejected_mappings:
        raise EvalPolygonConfigError(
            f"Evaluation polygon configuration rejected ({len(rejected_mappings)} invalid/incompatible mapping(s)): "
            f"{rejected_mappings}"
        )

    if config.polygon_specs and not valid_mappings:
        raise EvalPolygonConfigError("Evaluation polygon configuration produced zero valid mappings.")

    if config.manifest is not None and config.manifest.annotated_slots:
        mapped_slots = {m["slot_code"] for m in valid_mappings}
        missing_slots = [sc for sc in config.manifest.annotated_slots if sc not in mapped_slots]
        if missing_slots:
            raise EvalPolygonConfigError(
                f"Annotated slot(s) missing valid polygon mappings: {missing_slots}"
            )

    # ------------------------------------------------------------------ #
    # 4. Initialize detector and matcher
    # ------------------------------------------------------------------ #
    detector = YOLOVehicleDetector(
        model_name=None,
        confidence_threshold=config.confidence_threshold,
        low_confidence_floor=config.low_confidence_floor,
    )
    model_path = detector.model_name
    model_name = os.path.basename(model_path) if model_path else "unknown"
    model_sha256 = _file_sha256(model_path)

    matcher = MultiFrameSlotMatcher(
        confirmation_threshold=config.confirmation_threshold,
        min_overlap_ratio=config.min_overlap_ratio,
        min_confidence=config.confidence_threshold,
        unknown_threshold=config.unknown_threshold,
        expected_frame_size=expected_frame_size,
        allow_proportional_frame_scaling=config.allow_proportional_frame_scaling,
    )

    # ------------------------------------------------------------------ #
    # 5. Build GT frame & uncertain interval lookups
    # ------------------------------------------------------------------ #
    gt_frame_by_index: Dict[int, GTFrameAnnotation] = {}
    ui_by_slot: Dict[str, List[Tuple[int, int]]] = {}
    if config.manifest is not None:
        for fa in config.manifest.frame_annotations:
            gt_frame_by_index[fa.frame_index] = fa
        for ui in config.manifest.uncertain_intervals:
            if isinstance(ui, dict) and ui.get("slot_code") is not None:
                ui_by_slot.setdefault(str(ui["slot_code"]), []).append(
                    (int(ui["start_frame"]), int(ui["end_frame"]))
                )

    frame_duration_sec = float(config.sample_every_n_frames) / float(fps)

    # ------------------------------------------------------------------ #
    # 6. Frame-by-frame processing loop
    # ------------------------------------------------------------------ #
    per_frame_results: List[PerFrameResult] = []
    all_transitions: List[Dict[str, Any]] = []
    all_frame_matches: List[FrameDetectionMatch] = []
    all_occupancy_frame_results: List[OccupancyFrameResult] = []
    errors: List[str] = []
    false_avail_violations = 0
    false_occ_violations = 0

    sampled_count = 0
    for rf in frame_gen:
        sampled_count += 1
        frame_idx = rf.frame_index

        t_det0 = time.perf_counter()
        det_result: DetectionResult = detector.detect_vehicles_with_status(rf.frame)
        det_ms = (time.perf_counter() - t_det0) * 1000.0

        t_match0 = time.perf_counter()
        events = matcher.match_frame(
            frame_shape=(rf.frame.shape[0], rf.frame.shape[1]),
            slot_mappings=valid_mappings,
            detection_result=det_result,
        )
        match_ms = (time.perf_counter() - t_match0) * 1000.0

        is_det_uncertain = det_result.status in UNCERTAIN_DETECTOR_STATUSES

        for ev in events:
            ev["frame_index"] = frame_idx
            ev["frame_timestamp_seconds"] = rf.timestamp_seconds
            ev_state = ev.get("occupancy_state")
            # Evaluate actual emitted transitions — NOT cached prior slot states.
            if is_det_uncertain:
                if ev_state == "AVAILABLE":
                    false_avail_violations += 1
                    errors.append(
                        f"SAFETY_VIOLATION: frame={frame_idx} slot={ev.get('slot_code')} "
                        f"detector_status={det_result.status} emitted AVAILABLE transition"
                    )
                elif ev_state == "OCCUPIED":
                    false_occ_violations += 1
                    errors.append(
                        f"SAFETY_VIOLATION: frame={frame_idx} slot={ev.get('slot_code')} "
                        f"detector_status={det_result.status} emitted OCCUPIED transition"
                    )
        all_transitions.extend(events)

        slot_states_snapshot = {
            sc: s["current_state"]
            for sc, s in matcher.slot_states.items()
        }

        gt_frame = gt_frame_by_index.get(frame_idx)
        fm = match_frame_detections(
            frame_index=frame_idx,
            predicted_boxes=det_result.detections,
            gt_frame=gt_frame,
            iou_threshold=config.iou_threshold,
            detection_status=det_result.status,
        )
        all_frame_matches.append(fm)

        occ_results: List[OccupancyFrameResult] = []
        if config.manifest is not None:
            for slot_code in config.manifest.annotated_slots:
                is_unannotated_gt = (gt_frame is None) or (slot_code not in gt_frame.bay_states)
                gt_state = (
                    gt_frame.bay_states.get(slot_code, "UNKNOWN")
                    if gt_frame is not None
                    else "UNKNOWN"
                )
                is_occluded = (
                    (gt_frame is not None and slot_code in gt_frame.occluded_slots)
                    or gt_state == "OCCLUDED"
                )
                in_uncertain_interval = any(
                    sf <= frame_idx <= ef for sf, ef in ui_by_slot.get(slot_code, [])
                )
                pred_state = slot_states_snapshot.get(slot_code, "UNKNOWN")
                is_uncertain_gt = is_occluded or in_uncertain_interval or (gt_state in ("UNKNOWN", "OCCLUDED"))

                ofr = OccupancyFrameResult(
                    frame_index=frame_idx,
                    slot_code=slot_code,
                    gt_state=gt_state,
                    predicted_state=pred_state,
                    is_occluded=is_occluded,
                    matched=(
                        not is_unannotated_gt
                        and not is_uncertain_gt
                        and not is_det_uncertain
                        and pred_state == gt_state
                    ),
                    is_uncertain_gt=is_uncertain_gt,
                    is_detector_uncertain=is_det_uncertain,
                    timestamp_seconds=rf.timestamp_seconds,
                    frame_duration_seconds=frame_duration_sec,
                    in_uncertain_interval=in_uncertain_interval,
                    is_unannotated_gt=is_unannotated_gt,
                )
                occ_results.append(ofr)
                all_occupancy_frame_results.append(ofr)

        per_frame_results.append(PerFrameResult(
            frame_index=frame_idx,
            sampled_index=rf.sampled_index,
            timestamp_seconds=rf.timestamp_seconds,
            detection_status=det_result.status,
            detected_vehicle_count=len(det_result.detections),
            uncertain_vehicle_count=len(det_result.uncertain_detections),
            slot_events=events,
            slot_states=slot_states_snapshot,
            detection_latency_ms=round(det_ms, 3),
            matching_latency_ms=round(match_ms, 3),
            frame_match=fm,
            occupancy_results=occ_results,
        ))

    # ------------------------------------------------------------------ #
    # 7. Compute aggregate metrics
    # ------------------------------------------------------------------ #
    detection_metrics = compute_detection_metrics(
        all_frame_matches,
        config.manifest if config.manifest else _empty_manifest(),
        iou_threshold=config.iou_threshold,
    )

    occupancy_metrics: Optional[OccupancyMetrics] = None
    if config.manifest is not None:
        occupancy_metrics = compute_occupancy_metrics(
            all_occupancy_frame_results,
            config.manifest,
            all_transitions,
            max_transition_delay_seconds=resolved_tol,
        )
        occupancy_metrics.false_available_on_detector_failure = false_avail_violations
        occupancy_metrics.false_occupied_on_uncertain = false_occ_violations

    t_end = time.monotonic()

    return EvalRunResult(
        config=config,
        video_sha256=video_sha256,
        video_filename=video_filename,
        is_synthetic=is_synthetic,
        total_frames_in_source=total_frames,
        sampled_frame_count=sampled_count,
        fps=fps,
        frame_width=frame_w,
        frame_height=frame_h,
        valid_slot_mappings=valid_mappings,
        rejected_slot_mappings=rejected_mappings,
        per_frame_results=per_frame_results,
        all_state_transitions=all_transitions,
        detection_metrics=detection_metrics,
        occupancy_metrics=occupancy_metrics,
        execution_environment=_get_execution_environment(),
        duration_seconds=round(t_end - t_start, 3),
        model_name=model_name,
        model_path=model_path,
        model_sha256=model_sha256,
        weights_source=detector.weights_source,
        detection_mode=detector.get_detection_mode(),
        annotation_schema_version=config.manifest.schema_version if config.manifest else None,
        max_transition_delay_seconds=resolved_tol,
        errors=errors,
    )


def _empty_manifest() -> GTAnnotationManifest:
    """Minimal GTAnnotationManifest for metric computation when no manifest is provided."""
    from ai.evaluation.annotation import GTAnnotationManifest, MANIFEST_SCHEMA_VERSION
    return GTAnnotationManifest(
        schema_version=MANIFEST_SCHEMA_VERSION,
        video_filename="",
        video_sha256=None,
        evaluation_camera_id="",
        frame_width=0,
        frame_height=0,
        fps=0.0,
        is_synthetic=False,
        annotated_slots=[],
        polygons=[],
        frame_annotations=[],
        transitions=[],
        uncertain_intervals=[],
    )
