"""
Detection and occupancy evaluation metrics for BayPilot offline evaluation.

Key design guarantees:
1. Detection localization (class-agnostic IoU >= iou_threshold) is tracked
   separately from class-aware vehicle detection (IoU >= iou_threshold AND
   predicted class == GT class). Wrong-class localization never silently counts
   as a class-aware TP.
2. Partial bounding-box annotations (boxes_annotated=False, or None with empty
   vehicle_boxes={}) and DETECTOR_FAILURE/INVALID_FRAME frames are excluded from
   detection FP/FN calculations rather than corrupting precision or recall.
3. One-vs-rest occupancy confusion matrices for OCCUPIED and AVAILABLE are
   strictly symmetric and never cross-contaminate:
   - (GT=OCCUPIED, Pred=OCCUPIED)  -> occupied_tp += 1, available_tn += 1
   - (GT=OCCUPIED, Pred=AVAILABLE) -> occupied_fn += 1, available_fp += 1
   - (GT=AVAILABLE, Pred=AVAILABLE)-> available_tp += 1, occupied_tn += 1
   - (GT=AVAILABLE, Pred=OCCUPIED) -> occupied_fp += 1, available_fn += 1
4. UNKNOWN predictions, unannotated frames, OCCLUDED bays, and GT uncertain
   intervals are counted distinctly and excluded from class confusion matrices.
5. ENTRY and EXIT transitions are matched independently using strict 1-to-1
   chronological matching within configurable max_transition_delay_seconds
   (boundary inclusive: abs(pred_ts - gt_ts) <= max_transition_delay_seconds).
"""
from __future__ import annotations

import math
import statistics
from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional, Tuple

from ai.detector import STATUS_DETECTOR_FAILURE, STATUS_INVALID_FRAME
from ai.evaluation.annotation import (
    GTAnnotationManifest,
    GTFrameAnnotation,
    GTVehicleBox,
)


IOU_MATCH_THRESHOLD = 0.50   # default IoU >= threshold
DEFAULT_MIN_TRANSITION_DELAY_SECONDS = 3.0


def compute_default_transition_tolerance_seconds(
    confirmation_threshold: int = 3,
    sample_every_n_frames: int = 1,
    fps: float = 25.0,
) -> float:
    """
    Documented configurable default transition matching tolerance:
        max(3.0, 2.0 * confirmation_threshold * sample_every_n_frames / fps)

    Boundary handling: inclusive (abs(pred_ts - gt_ts) <= tolerance matches).
    """
    if isinstance(confirmation_threshold, bool) or confirmation_threshold < 1:
        raise ValueError(f"confirmation_threshold must be >= 1, got {confirmation_threshold!r}")
    if isinstance(sample_every_n_frames, bool) or sample_every_n_frames < 1:
        raise ValueError(f"sample_every_n_frames must be >= 1, got {sample_every_n_frames!r}")
    if isinstance(fps, bool) or not math.isfinite(float(fps)) or float(fps) <= 0.0:
        raise ValueError(f"fps must be positive finite number, got {fps!r}")
    return max(
        DEFAULT_MIN_TRANSITION_DELAY_SECONDS,
        2.0 * float(confirmation_threshold) * float(sample_every_n_frames) / float(fps),
    )


def validate_transition_tolerance_seconds(val: float) -> float:
    """Validate explicit transition matching tolerance (>= 0.0 and finite)."""
    if isinstance(val, bool) or not math.isfinite(float(val)) or float(val) < 0.0:
        raise ValueError(f"max_transition_delay_seconds must be finite >= 0.0, got {val!r}")
    return float(val)


# ---------------------------------------------------------------------------
# IoU helpers
# ---------------------------------------------------------------------------

def _box_iou(
    a: Tuple[float, float, float, float],
    b: Tuple[float, float, float, float],
) -> float:
    """Intersection-over-Union of two (x1,y1,x2,y2) boxes."""
    ix1 = max(a[0], b[0])
    iy1 = max(a[1], b[1])
    ix2 = min(a[2], b[2])
    iy2 = min(a[3], b[3])
    inter_w = max(0.0, ix2 - ix1)
    inter_h = max(0.0, iy2 - iy1)
    inter_area = inter_w * inter_h
    if inter_area == 0.0:
        return 0.0
    area_a = max(0.0, a[2] - a[0]) * max(0.0, a[3] - a[1])
    area_b = max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])
    union = area_a + area_b - inter_area
    return inter_area / union if union > 0 else 0.0


def _norm_label(label: Any) -> str:
    return str(label or "").strip().lower()


# ---------------------------------------------------------------------------
# Per-frame detection matching (localization + classification)
# ---------------------------------------------------------------------------

@dataclass
class FrameDetectionMatch:
    """Detection matching result for a single frame (localization + class-aware)."""
    frame_index: int
    # Class-agnostic localization counts (IoU >= iou_threshold regardless of vehicle class)
    tp: int = 0
    fp: int = 0
    fn: int = 0
    loc_tp: int = 0
    loc_fp: int = 0
    loc_fn: int = 0
    # Class-aware detection counts (require BOTH IoU >= iou_threshold AND pred_class == gt_class)
    class_tp: int = 0
    class_fp: int = 0
    class_fn: int = 0
    localized_class_correct: int = 0
    class_mismatch_count: int = 0
    class_mismatches: List[Dict[str, Any]] = field(default_factory=list)
    # Raw confidence values
    tp_confidences: List[float] = field(default_factory=list)
    fp_confidences: List[float] = field(default_factory=list)
    class_tp_confidences: List[float] = field(default_factory=list)
    class_fp_confidences: List[float] = field(default_factory=list)
    boxes_evaluated: bool = True
    skip_reason: Optional[str] = None
    detection_status: Optional[str] = None
    notes: List[str] = field(default_factory=list)
    _match_populated: bool = field(default=False, repr=False)


def match_frame_detections(
    frame_index: int,
    predicted_boxes: List[Dict[str, Any]],  # from DetectionResult.detections
    gt_frame: Optional[GTFrameAnnotation],
    iou_threshold: float = IOU_MATCH_THRESHOLD,
    *,
    detection_status: Optional[str] = None,
) -> FrameDetectionMatch:
    """
    Match predicted vehicle bounding boxes against manually annotated ground-truth boxes
    for a single frame, computing BOTH:
      1. Vehicle localization (class-agnostic IoU >= iou_threshold)
      2. Vehicle classification (class-aware IoU >= iou_threshold AND class matches)
    """
    result = FrameDetectionMatch(
        frame_index=frame_index,
        detection_status=detection_status,
        _match_populated=True,
    )

    if detection_status in (STATUS_DETECTOR_FAILURE, STATUS_INVALID_FRAME):
        result.boxes_evaluated = False
        result.skip_reason = detection_status
        result.notes.append(f"DETECTOR_UNAVAILABLE:{detection_status}")
        return result

    if gt_frame is None:
        result.boxes_evaluated = False
        result.skip_reason = "NO_GT_ANNOTATION_FOR_FRAME"
        result.notes.append("NO_GT_ANNOTATION_FOR_FRAME")
        return result

    # Flatten all annotated ground-truth boxes across all bays in this frame
    gt_boxes_all: List[GTVehicleBox] = []
    for boxes in gt_frame.vehicle_boxes.values():
        gt_boxes_all.extend(boxes)

    # Handle explicit vs implicit partial bounding-box completeness
    if gt_frame.boxes_annotated is False:
        result.boxes_evaluated = False
        result.skip_reason = "BOXES_NOT_ANNOTATED_FOR_FRAME"
        result.notes.append("BOXES_NOT_ANNOTATED_FOR_FRAME")
        return result

    if gt_frame.boxes_annotated is None and not gt_boxes_all:
        # Compatibility rule: occupancy-only frames with empty vehicle_boxes and
        # boxes_annotated=None must not produce artificial FPs against GT absence.
        result.boxes_evaluated = False
        result.skip_reason = "BOXES_NOT_ANNOTATED_FOR_FRAME"
        result.notes.append("BOXES_NOT_ANNOTATED_FOR_FRAME")
        return result

    if not predicted_boxes and not gt_boxes_all:
        return result  # Verified 0-vehicle frame with 0 predictions

    if not predicted_boxes:
        result.fn = len(gt_boxes_all)
        result.loc_fn = len(gt_boxes_all)
        result.class_fn = len(gt_boxes_all)
        return result

    if not gt_boxes_all:
        result.fp = len(predicted_boxes)
        result.loc_fp = len(predicted_boxes)
        result.class_fp = len(predicted_boxes)
        for d in predicted_boxes:
            conf = d.get("confidence")
            if isinstance(conf, (int, float)) and not isinstance(conf, bool) and math.isfinite(float(conf)):
                result.fp_confidences.append(float(conf))
                result.class_fp_confidences.append(float(conf))
        return result

    # Greedy descending by confidence
    pred_sorted = sorted(
        predicted_boxes,
        key=lambda d: (float(d.get("confidence")) if d.get("confidence") is not None else 0.0),
        reverse=True,
    )

    # Pass 1: Class-agnostic vehicle localization (IoU >= iou_threshold)
    matched_gt_loc: set = set()
    for pred in pred_sorted:
        pred_box_raw = pred.get("box")
        if not pred_box_raw or len(pred_box_raw) != 4:
            result.fp += 1
            result.loc_fp += 1
            continue
        pred_coords: Tuple[float, float, float, float] = tuple(float(c) for c in pred_box_raw)  # type: ignore[assignment]
        conf_raw = pred.get("confidence")
        conf_f = float(conf_raw) if (
            isinstance(conf_raw, (int, float)) and not isinstance(conf_raw, bool) and math.isfinite(float(conf_raw))
        ) else None

        best_iou = 0.0
        best_gt_idx: Optional[int] = None
        for gi, gt_b in enumerate(gt_boxes_all):
            if gi in matched_gt_loc:
                continue
            iou = _box_iou(pred_coords, (gt_b.x1, gt_b.y1, gt_b.x2, gt_b.y2))
            if iou > best_iou:
                best_iou = iou
                best_gt_idx = gi

        if best_gt_idx is not None and best_iou >= iou_threshold:
            matched_gt_loc.add(best_gt_idx)
            result.tp += 1
            result.loc_tp += 1
            if conf_f is not None:
                result.tp_confidences.append(conf_f)
            gt_cls = _norm_label(gt_boxes_all[best_gt_idx].vehicle_class)
            pred_cls = _norm_label(pred.get("class"))
            if pred_cls == gt_cls:
                result.localized_class_correct += 1
            else:
                result.class_mismatch_count += 1
                result.class_mismatches.append({
                    "frame_index": frame_index,
                    "gt_class": gt_cls,
                    "pred_class": pred_cls or "missing",
                    "iou": round(best_iou, 4),
                    "confidence": conf_f,
                })
                result.notes.append(f"CLASS_MISMATCH:{pred_cls or 'missing'}!={gt_cls}")
        else:
            result.fp += 1
            result.loc_fp += 1
            if conf_f is not None:
                result.fp_confidences.append(conf_f)

    result.fn = len(gt_boxes_all) - len(matched_gt_loc)
    result.loc_fn = result.fn

    # Pass 2: Class-aware detection matching (IoU >= iou_threshold AND pred_class == gt_class)
    matched_gt_cls: set = set()
    for pred in pred_sorted:
        pred_box_raw = pred.get("box")
        if not pred_box_raw or len(pred_box_raw) != 4:
            result.class_fp += 1
            continue
        pred_coords = tuple(float(c) for c in pred_box_raw)  # type: ignore[assignment]
        pred_cls = _norm_label(pred.get("class"))
        conf_raw = pred.get("confidence")
        conf_f = float(conf_raw) if (
            isinstance(conf_raw, (int, float)) and not isinstance(conf_raw, bool) and math.isfinite(float(conf_raw))
        ) else None

        best_iou = 0.0
        best_gt_idx = None
        for gi, gt_b in enumerate(gt_boxes_all):
            if gi in matched_gt_cls:
                continue
            if _norm_label(gt_b.vehicle_class) != pred_cls:
                continue
            iou = _box_iou(pred_coords, (gt_b.x1, gt_b.y1, gt_b.x2, gt_b.y2))
            if iou > best_iou:
                best_iou = iou
                best_gt_idx = gi

        if best_gt_idx is not None and best_iou >= iou_threshold:
            matched_gt_cls.add(best_gt_idx)
            result.class_tp += 1
            if conf_f is not None:
                result.class_tp_confidences.append(conf_f)
        else:
            result.class_fp += 1
            if conf_f is not None:
                result.class_fp_confidences.append(conf_f)

    result.class_fn = len(gt_boxes_all) - len(matched_gt_cls)
    return result


# ---------------------------------------------------------------------------
# Aggregate detection metrics
# ---------------------------------------------------------------------------

def _calc_prf(tp: int, fp: int, fn: int) -> Tuple[Optional[float], Optional[float], Optional[float]]:
    p = tp / (tp + fp) if (tp + fp) > 0 else None
    r = tp / (tp + fn) if (tp + fn) > 0 else None
    if p is not None and r is not None:
        f1 = (2.0 * p * r / (p + r)) if (p + r) > 0.0 else 0.0
    else:
        f1 = None
    return p, r, f1


@dataclass
class DetectionMetrics:
    """Aggregate detection evaluation metrics distinguishing localization from classification."""
    # Class-agnostic localization metrics (IoU >= threshold regardless of vehicle subclass)
    total_tp: int = 0
    total_fp: int = 0
    total_fn: int = 0
    precision: Optional[float] = None
    recall: Optional[float] = None
    f1: Optional[float] = None

    localization_tp: int = 0
    localization_fp: int = 0
    localization_fn: int = 0
    localization_precision: Optional[float] = None
    localization_recall: Optional[float] = None
    localization_f1: Optional[float] = None

    # Class-aware vehicle detection metrics (IoU >= threshold AND pred_class == gt_class)
    class_tp: int = 0
    class_fp: int = 0
    class_fn: int = 0
    class_precision: Optional[float] = None
    class_recall: Optional[float] = None
    class_f1: Optional[float] = None

    # Classification agreement among localized GT vehicles
    localized_class_correct: int = 0
    class_mismatch_count: int = 0
    class_mismatches: List[Dict[str, Any]] = field(default_factory=list)
    classification_accuracy: Optional[float] = None

    # Confidence distribution
    all_tp_confidences: List[float] = field(default_factory=list)
    all_fp_confidences: List[float] = field(default_factory=list)
    all_class_tp_confidences: List[float] = field(default_factory=list)
    all_class_fp_confidences: List[float] = field(default_factory=list)

    # Frame coverage
    frames_with_gt_boxes: int = 0
    frames_without_gt_boxes: int = 0
    frames_excluded_detector_failure: int = 0
    iou_threshold: float = IOU_MATCH_THRESHOLD
    bounding_box_gt_available: bool = False
    unavailable_reason: Optional[str] = None

    def to_dict(self) -> Dict[str, Any]:
        return {
            "bounding_box_gt_available": self.bounding_box_gt_available,
            "unavailable_reason": self.unavailable_reason,
            "iou_threshold": self.iou_threshold,
            "localization_detection": {
                "total_tp": self.localization_tp,
                "total_fp": self.localization_fp,
                "total_fn": self.localization_fn,
                "precision": self.localization_precision,
                "recall": self.localization_recall,
                "f1": self.localization_f1,
            },
            "classification_detection": {
                "total_tp": self.class_tp,
                "total_fp": self.class_fp,
                "total_fn": self.class_fn,
                "precision": self.class_precision,
                "recall": self.class_recall,
                "f1": self.class_f1,
                "class_mismatch_count": self.class_mismatch_count,
                "classification_accuracy_on_localized": self.classification_accuracy,
                "class_mismatches": self.class_mismatches,
            },
            # Top-level localization summary fields
            "total_tp": self.total_tp,
            "total_fp": self.total_fp,
            "total_fn": self.total_fn,
            "precision": self.precision,
            "recall": self.recall,
            "f1": self.f1,
            "confidence_distribution": {
                "tp_confidences": self.all_tp_confidences,
                "fp_confidences": self.all_fp_confidences,
                "tp_mean_confidence": (
                    sum(self.all_tp_confidences) / len(self.all_tp_confidences)
                    if self.all_tp_confidences else None
                ),
                "fp_mean_confidence": (
                    sum(self.all_fp_confidences) / len(self.all_fp_confidences)
                    if self.all_fp_confidences else None
                ),
            },
            "frames_with_gt_boxes": self.frames_with_gt_boxes,
            "frames_without_gt_boxes": self.frames_without_gt_boxes,
            "frames_excluded_detector_failure": self.frames_excluded_detector_failure,
        }


def compute_detection_metrics(
    frame_matches: List[FrameDetectionMatch],
    manifest: GTAnnotationManifest,
    *,
    iou_threshold: float = IOU_MATCH_THRESHOLD,
) -> DetectionMetrics:
    """
    Compute aggregate localization and class-aware detection metrics.
    Reports unavailability cleanly when no bounding-box GT exists or all frames failed.
    """
    has_any_boxes = any(
        bool(fa.vehicle_boxes) or (fa.boxes_annotated is True)
        for fa in manifest.frame_annotations
    )

    dm = DetectionMetrics(iou_threshold=iou_threshold)

    if not has_any_boxes:
        dm.bounding_box_gt_available = False
        dm.unavailable_reason = (
            "No manually annotated bounding boxes found in this manifest. "
            "Precision, recall and F1 cannot be calculated. "
            "Add GTVehicleBox annotations (or boxes_annotated=True) to enable detection metrics."
        )
        dm.frames_without_gt_boxes = len(frame_matches)
        return dm

    dm.bounding_box_gt_available = True
    for fm in frame_matches:
        if fm.skip_reason in (STATUS_DETECTOR_FAILURE, STATUS_INVALID_FRAME) or (
            fm.detection_status in (STATUS_DETECTOR_FAILURE, STATUS_INVALID_FRAME)
        ):
            dm.frames_excluded_detector_failure += 1
            continue
        if not fm.boxes_evaluated or fm.skip_reason in ("NO_GT_ANNOTATION_FOR_FRAME", "BOXES_NOT_ANNOTATED_FOR_FRAME") or (
            fm.notes and ("NO_GT_ANNOTATION_FOR_FRAME" in fm.notes or "BOXES_NOT_ANNOTATED_FOR_FRAME" in fm.notes)
        ):
            dm.frames_without_gt_boxes += 1
            continue

        dm.frames_with_gt_boxes += 1
        dm.total_tp += fm.tp
        dm.total_fp += fm.fp
        dm.total_fn += fm.fn

        if fm._match_populated:
            dm.localization_tp += fm.loc_tp
            dm.localization_fp += fm.loc_fp
            dm.localization_fn += fm.loc_fn
            dm.class_tp += fm.class_tp
            dm.class_fp += fm.class_fp
            dm.class_fn += fm.class_fn
            dm.localized_class_correct += fm.localized_class_correct
        else:
            dm.localization_tp += fm.tp
            dm.localization_fp += fm.fp
            dm.localization_fn += fm.fn
            dm.class_tp += fm.tp
            dm.class_fp += fm.fp
            dm.class_fn += fm.fn
            dm.localized_class_correct += fm.tp

        dm.class_mismatch_count += fm.class_mismatch_count
        dm.class_mismatches.extend(fm.class_mismatches)
        dm.all_tp_confidences.extend(fm.tp_confidences)
        dm.all_fp_confidences.extend(fm.fp_confidences)
        dm.all_class_tp_confidences.extend(fm.class_tp_confidences)
        dm.all_class_fp_confidences.extend(fm.class_fp_confidences)

    dm.precision, dm.recall, dm.f1 = _calc_prf(dm.total_tp, dm.total_fp, dm.total_fn)
    dm.localization_precision, dm.localization_recall, dm.localization_f1 = _calc_prf(
        dm.localization_tp, dm.localization_fp, dm.localization_fn
    )
    dm.class_precision, dm.class_recall, dm.class_f1 = _calc_prf(
        dm.class_tp, dm.class_fp, dm.class_fn
    )
    if dm.localization_tp > 0:
        dm.classification_accuracy = dm.localized_class_correct / dm.localization_tp

    return dm


# ---------------------------------------------------------------------------
# Occupancy evaluation & transition matching
# ---------------------------------------------------------------------------

@dataclass
class OccupancyFrameResult:
    """Per-frame per-slot occupancy evaluation observation."""
    frame_index: int
    slot_code: str
    gt_state: str               # AVAILABLE | OCCUPIED | UNKNOWN | OCCLUDED
    predicted_state: str        # AVAILABLE | OCCUPIED | UNKNOWN (from MultiFrameSlotMatcher)
    is_occluded: bool
    matched: bool               # predicted_state == gt_state (for determinate GT)
    is_uncertain_gt: bool       # GT says UNKNOWN, OCCLUDED, or inside uncertain_intervals
    is_detector_uncertain: bool # detector status or predicted_state uncertain
    timestamp_seconds: Optional[float] = None
    frame_duration_seconds: Optional[float] = None
    in_uncertain_interval: bool = False
    is_unannotated_gt: bool = False


@dataclass
class OccupancyMetrics:
    """Aggregate occupancy state and transition evaluation metrics."""
    # Symmetric one-vs-rest confusion matrices
    occupied_tp: int = 0   # GT=OCCUPIED, Pred=OCCUPIED
    occupied_fp: int = 0   # GT=AVAILABLE, Pred=OCCUPIED
    occupied_fn: int = 0   # GT=OCCUPIED, Pred=AVAILABLE
    occupied_tn: int = 0   # GT=AVAILABLE, Pred=AVAILABLE

    available_tp: int = 0  # GT=AVAILABLE, Pred=AVAILABLE
    available_fp: int = 0  # GT=OCCUPIED, Pred=AVAILABLE
    available_fn: int = 0  # GT=AVAILABLE, Pred=OCCUPIED
    available_tn: int = 0  # GT=OCCUPIED, Pred=OCCUPIED

    # Strictly partitioned observation counts
    total_observations: int = 0
    total_evaluated_frames: int = 0       # GT in {OCCUPIED, AVAILABLE} and annotated
    unannotated_observations: int = 0     # Frame missing or slot absent in bay_states
    occluded_frames_skipped: int = 0      # GT occluded (occluded_slots or OCCLUDED state)
    gt_uncertain_observations: int = 0    # GT explicitly UNKNOWN or inside uncertain_intervals
    unknown_frames: int = 0               # Detector/matcher predicted UNKNOWN on evaluable frame
    unknown_duration_seconds: Optional[float] = None

    # One-to-one ENTRY / EXIT transition accuracy
    correct_entry_transitions: int = 0
    correct_exit_transitions: int = 0
    false_entry_transitions: int = 0
    false_exit_transitions: int = 0
    missed_entry_transitions: int = 0
    missed_exit_transitions: int = 0
    duplicate_transitions: int = 0
    unknown_transitions: int = 0
    max_transition_delay_seconds: float = DEFAULT_MIN_TRANSITION_DELAY_SECONDS

    # Compatibility aggregate properties/fields computed automatically
    correct_transitions: int = 0
    false_occupied_transitions: int = 0
    false_available_transitions: int = 0
    missed_transitions: int = 0

    # Delay arrays (seconds): predicted_timestamp - gt_timestamp
    entry_delays_seconds: List[float] = field(default_factory=list)
    exit_delays_seconds: List[float] = field(default_factory=list)

    # Safety checks (must always be 0)
    false_available_on_detector_failure: int = 0
    false_occupied_on_uncertain: int = 0

    # Derived PR/F1 (None when denominator is zero)
    occupied_precision: Optional[float] = None
    occupied_recall: Optional[float] = None
    occupied_f1: Optional[float] = None
    available_precision: Optional[float] = None
    available_recall: Optional[float] = None
    available_f1: Optional[float] = None

    def compute_derived(self) -> None:
        self.occupied_precision, self.occupied_recall, self.occupied_f1 = _calc_prf(
            self.occupied_tp, self.occupied_fp, self.occupied_fn
        )
        self.available_precision, self.available_recall, self.available_f1 = _calc_prf(
            self.available_tp, self.available_fp, self.available_fn
        )
        self.correct_transitions = self.correct_entry_transitions + self.correct_exit_transitions
        self.false_occupied_transitions = self.false_entry_transitions
        self.false_available_transitions = self.false_exit_transitions
        self.missed_transitions = self.missed_entry_transitions + self.missed_exit_transitions

    def to_dict(self) -> Dict[str, Any]:
        return {
            "observation_breakdown": {
                "total_observations": self.total_observations,
                "evaluated_observations": self.total_evaluated_frames,
                "unannotated_observations": self.unannotated_observations,
                "occluded_observations": self.occluded_frames_skipped,
                "gt_uncertain_observations": self.gt_uncertain_observations,
                "predicted_unknown_observations": self.unknown_frames,
                "predicted_unknown_duration_seconds": self.unknown_duration_seconds,
            },
            "occupied_tp": self.occupied_tp,
            "occupied_fp": self.occupied_fp,
            "occupied_fn": self.occupied_fn,
            "occupied_tn": self.occupied_tn,
            "occupied_precision": self.occupied_precision,
            "occupied_recall": self.occupied_recall,
            "occupied_f1": self.occupied_f1,
            "available_tp": self.available_tp,
            "available_fp": self.available_fp,
            "available_fn": self.available_fn,
            "available_tn": self.available_tn,
            "available_precision": self.available_precision,
            "available_recall": self.available_recall,
            "available_f1": self.available_f1,
            "unknown_frames": self.unknown_frames,
            "unknown_duration_seconds": self.unknown_duration_seconds,
            "unannotated_observations": self.unannotated_observations,
            "gt_uncertain_observations": self.gt_uncertain_observations,
            "occluded_frames_skipped": self.occluded_frames_skipped,
            "total_evaluated_frames": self.total_evaluated_frames,
            "max_transition_delay_seconds": self.max_transition_delay_seconds,
            "correct_transitions": self.correct_transitions,
            "correct_entry_transitions": self.correct_entry_transitions,
            "correct_exit_transitions": self.correct_exit_transitions,
            "false_occupied_transitions": self.false_occupied_transitions,
            "false_available_transitions": self.false_available_transitions,
            "false_entry_transitions": self.false_entry_transitions,
            "false_exit_transitions": self.false_exit_transitions,
            "missed_transitions": self.missed_transitions,
            "missed_entry_transitions": self.missed_entry_transitions,
            "missed_exit_transitions": self.missed_exit_transitions,
            "duplicate_transitions": self.duplicate_transitions,
            "unknown_transitions": self.unknown_transitions,
            "entry_delay_seconds": {
                "count": len(self.entry_delays_seconds),
                "mean": sum(self.entry_delays_seconds) / len(self.entry_delays_seconds) if self.entry_delays_seconds else None,
                "values": self.entry_delays_seconds,
            },
            "exit_delay_seconds": {
                "count": len(self.exit_delays_seconds),
                "mean": sum(self.exit_delays_seconds) / len(self.exit_delays_seconds) if self.exit_delays_seconds else None,
                "values": self.exit_delays_seconds,
            },
            "safety": {
                "false_available_on_detector_failure": self.false_available_on_detector_failure,
                "false_occupied_on_uncertain": self.false_occupied_on_uncertain,
                "safety_contract_satisfied": (
                    self.false_available_on_detector_failure == 0
                    and self.false_occupied_on_uncertain == 0
                ),
            },
        }


def _estimate_slot_step_seconds(slot_frames: List[OccupancyFrameResult]) -> Optional[float]:
    """Infer deterministic sampling interval from sorted timestamps on one slot's stream."""
    ts_list = sorted({fr.timestamp_seconds for fr in slot_frames if fr.timestamp_seconds is not None})
    if len(ts_list) < 2:
        return None
    deltas = [ts_list[i] - ts_list[i - 1] for i in range(1, len(ts_list)) if ts_list[i] > ts_list[i - 1]]
    return statistics.median(deltas) if deltas else None


def _build_uncertain_interval_lookup(manifest: GTAnnotationManifest) -> Dict[str, List[Tuple[int, int]]]:
    lookup: Dict[str, List[Tuple[int, int]]] = {}
    for ui in manifest.uncertain_intervals:
        if not isinstance(ui, dict):
            continue
        sc = ui.get("slot_code")
        sf = ui.get("start_frame")
        ef = ui.get("end_frame")
        if sc and isinstance(sf, int) and isinstance(ef, int) and not isinstance(sf, bool) and not isinstance(ef, bool):
            lookup.setdefault(str(sc), []).append((sf, ef))
    return lookup


def compute_occupancy_metrics(
    frame_results: List[OccupancyFrameResult],
    manifest: GTAnnotationManifest,
    detected_transitions: List[Dict[str, Any]],
    *,
    max_transition_delay_seconds: Optional[float] = None,
) -> OccupancyMetrics:
    """
    Compute independent occupancy confusion matrices and 1-to-1 ENTRY/EXIT transition
    evaluation metrics against manually annotated ground truth.
    """
    if max_transition_delay_seconds is None:
        if manifest.fps and math.isfinite(float(manifest.fps)) and float(manifest.fps) > 0.0:
            tol = compute_default_transition_tolerance_seconds(3, 1, float(manifest.fps))
        else:
            tol = DEFAULT_MIN_TRANSITION_DELAY_SECONDS
    else:
        tol = validate_transition_tolerance_seconds(max_transition_delay_seconds)

    om = OccupancyMetrics(max_transition_delay_seconds=tol)
    om.total_observations = len(frame_results)

    ui_lookup = _build_uncertain_interval_lookup(manifest)

    # Group per-slot observations chronologically for UNKNOWN duration calculation
    by_slot: Dict[str, List[OccupancyFrameResult]] = {}
    for fr in frame_results:
        by_slot.setdefault(fr.slot_code, []).append(fr)

    unknown_dur_total = 0.0
    unknown_dur_known = True

    for slot_code, slot_obs in by_slot.items():
        slot_obs_sorted = sorted(slot_obs, key=lambda o: o.frame_index)
        default_step = _estimate_slot_step_seconds(slot_obs_sorted)
        intervals = ui_lookup.get(slot_code, [])

        for idx, fr in enumerate(slot_obs_sorted):
            if fr.is_unannotated_gt:
                om.unannotated_observations += 1
                continue

            if fr.is_occluded or fr.gt_state == "OCCLUDED":
                om.occluded_frames_skipped += 1
                continue

            in_interval = fr.in_uncertain_interval or any(
                sf <= fr.frame_index <= ef for sf, ef in intervals
            )
            if in_interval or fr.gt_state == "UNKNOWN":
                om.gt_uncertain_observations += 1
                continue

            # Determinate GT state (OCCUPIED or AVAILABLE)
            if fr.gt_state not in ("OCCUPIED", "AVAILABLE"):
                om.gt_uncertain_observations += 1
                continue

            om.total_evaluated_frames += 1

            # Detector/matcher UNKNOWN prediction must be tracked separately and
            # never added to AVAILABLE or OCCUPIED confusion cells.
            if fr.predicted_state == "UNKNOWN" or fr.is_detector_uncertain:
                om.unknown_frames += 1
                if fr.frame_duration_seconds is not None and math.isfinite(fr.frame_duration_seconds):
                    unknown_dur_total += float(fr.frame_duration_seconds)
                elif fr.timestamp_seconds is not None and idx + 1 < len(slot_obs_sorted) and slot_obs_sorted[idx + 1].timestamp_seconds is not None:
                    delta = float(slot_obs_sorted[idx + 1].timestamp_seconds) - float(fr.timestamp_seconds)
                    unknown_dur_total += max(0.0, delta)
                elif default_step is not None:
                    unknown_dur_total += default_step
                else:
                    unknown_dur_known = False
                continue

            gt = fr.gt_state
            pred = fr.predicted_state

            if gt == "OCCUPIED":
                if pred == "OCCUPIED":
                    om.occupied_tp += 1
                    om.available_tn += 1
                elif pred == "AVAILABLE":
                    om.occupied_fn += 1
                    om.available_fp += 1
            elif gt == "AVAILABLE":
                if pred == "AVAILABLE":
                    om.available_tp += 1
                    om.occupied_tn += 1
                elif pred == "OCCUPIED":
                    om.occupied_fp += 1
                    om.available_fn += 1

    if om.unknown_frames == 0:
        om.unknown_duration_seconds = 0.0
    elif unknown_dur_known:
        om.unknown_duration_seconds = round(unknown_dur_total, 6)
    else:
        om.unknown_duration_seconds = None

    # ------------------------------------------------------------------ #
    # 1-to-1 Chronological ENTRY / EXIT transition matching within tolerance
    # ------------------------------------------------------------------ #
    gt_by_key: Dict[Tuple[str, str], List[Any]] = {}
    for t in manifest.transitions:
        gt_by_key.setdefault((t.slot_code, t.transition_type), []).append(t)
    for k in gt_by_key:
        gt_by_key[k].sort(key=lambda t: (float(t.timestamp_seconds), int(t.frame_index)))

    pred_by_key: Dict[Tuple[str, str], List[Dict[str, Any]]] = {}
    for dt in detected_transitions:
        slot_code = str(dt.get("slot_code", ""))
        new_state = dt.get("occupancy_state", "")
        if new_state == "OCCUPIED":
            t_type = "ENTRY"
        elif new_state == "AVAILABLE":
            t_type = "EXIT"
        else:
            if new_state == "UNKNOWN":
                om.unknown_transitions += 1
            continue
        pred_by_key.setdefault((slot_code, t_type), []).append(dt)

    for k in pred_by_key:
        pred_by_key[k].sort(
            key=lambda dt: (float(dt.get("frame_timestamp_seconds", 0.0)), int(dt.get("frame_index", 0)))
        )

    consumed_gt_by_key: Dict[Tuple[str, str], set] = {k: set() for k in gt_by_key}

    for key, pred_list in pred_by_key.items():
        slot_code, t_type = key
        gt_list = gt_by_key.get(key, [])
        consumed = consumed_gt_by_key.setdefault(key, set())

        for dt in pred_list:
            pred_ts = float(dt.get("frame_timestamp_seconds", 0.0))

            # Earliest valid unmatched GT transition within tolerance (inclusive boundary <=)
            matched_idx: Optional[int] = None
            for gi, gt_t in enumerate(gt_list):
                if gi in consumed:
                    continue
                if abs(pred_ts - float(gt_t.timestamp_seconds)) <= tol:
                    matched_idx = gi
                    break

            if matched_idx is not None:
                consumed.add(matched_idx)
                matched_gt = gt_list[matched_idx]
                delay = pred_ts - float(matched_gt.timestamp_seconds)
                if t_type == "ENTRY":
                    om.correct_entry_transitions += 1
                    om.entry_delays_seconds.append(delay)
                else:
                    om.correct_exit_transitions += 1
                    om.exit_delays_seconds.append(delay)
            else:
                # Unmatched prediction -> false transition; also flag as duplicate if
                # it overlaps an already-consumed GT transition within tolerance.
                is_dup = any(
                    gi in consumed and abs(pred_ts - float(gt_list[gi].timestamp_seconds)) <= tol
                    for gi in range(len(gt_list))
                )
                if is_dup:
                    om.duplicate_transitions += 1
                if t_type == "ENTRY":
                    om.false_entry_transitions += 1
                else:
                    om.false_exit_transitions += 1

    # Any GT transitions never consumed count as missed
    for (slot_code, t_type), gt_list in gt_by_key.items():
        consumed = consumed_gt_by_key.get((slot_code, t_type), set())
        missed = len(gt_list) - len(consumed)
        if missed > 0:
            if t_type == "ENTRY":
                om.missed_entry_transitions += missed
            else:
                om.missed_exit_transitions += missed

    om.compute_derived()
    return om
