"""
Ground-truth annotation manifest for BayPilot offline evaluation.

Annotation data is ALWAYS authored independently of YOLO output.
Never uses burned-in AI counters, detection overlays, or automated YOLO passes
as a source of ground truth.

Schema version: 1.0
"""
from __future__ import annotations

import json
import math
import os
import re
from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional

from ai.polygon_matcher import validate_polygon_coordinates


MANIFEST_SCHEMA_VERSION = "1.0"

# Valid occupancy state labels in ground truth
GT_STATES = frozenset({"OCCUPIED", "AVAILABLE", "UNKNOWN", "OCCLUDED"})
_SHA256_RE = re.compile(r"^[0-9a-fA-F]{64}$")


def _is_finite_number(val: Any) -> bool:
    if isinstance(val, bool):
        return False
    try:
        return math.isfinite(float(val))
    except (TypeError, ValueError):
        return False


def _is_int(val: Any) -> bool:
    return isinstance(val, int) and not isinstance(val, bool)


# ---------------------------------------------------------------------------
# Dataclasses
# ---------------------------------------------------------------------------

@dataclass
class GTVehicleBox:
    """Manually annotated vehicle bounding box in pixel coordinates."""
    x1: float
    y1: float
    x2: float
    y2: float
    vehicle_class: str = "car"  # e.g. "car", "motorcycle", "bus", "truck"
    annotator_confidence: Optional[float] = None  # Annotator certainty [0,1], not YOLO confidence

    def to_dict(self) -> Dict[str, Any]:
        d: Dict[str, Any] = {
            "x1": self.x1, "y1": self.y1, "x2": self.x2, "y2": self.y2,
            "vehicle_class": self.vehicle_class,
        }
        if self.annotator_confidence is not None:
            d["annotator_confidence"] = self.annotator_confidence
        return d

    @classmethod
    def from_dict(cls, d: Dict[str, Any]) -> "GTVehicleBox":
        return cls(
            x1=float(d["x1"]), y1=float(d["y1"]),
            x2=float(d["x2"]), y2=float(d["y2"]),
            vehicle_class=str(d.get("vehicle_class", "car")),
            annotator_confidence=float(d["annotator_confidence"]) if d.get("annotator_confidence") is not None else None,
        )


@dataclass
class GTFrameAnnotation:
    """
    Manual ground-truth annotation for a single frame (identified by frame_index).

    boxes_annotated:
      - True:  frame has complete vehicle bounding-box GT (vehicle_boxes={} means 0 vehicles).
      - False: frame has no bounding-box GT (occupancy-only frame; skip detection FP/FN).
      - None:  compatibility mode — treated as annotated ONLY when vehicle_boxes is non-empty;
               empty vehicle_boxes={} with boxes_annotated=None is skipped for detection FP/FN
               so occupancy-only frames never create spurious false positives.
    """
    frame_index: int
    timestamp_seconds: float
    bay_states: Dict[str, str] = field(default_factory=dict)
    vehicle_boxes: Dict[str, List[GTVehicleBox]] = field(default_factory=dict)
    occluded_slots: List[str] = field(default_factory=list)
    boxes_annotated: Optional[bool] = None
    notes: Optional[str] = None

    def to_dict(self) -> Dict[str, Any]:
        d: Dict[str, Any] = {
            "frame_index": self.frame_index,
            "timestamp_seconds": self.timestamp_seconds,
            "bay_states": self.bay_states,
            "vehicle_boxes": {
                sc: [b.to_dict() for b in boxes]
                for sc, boxes in self.vehicle_boxes.items()
            },
            "occluded_slots": self.occluded_slots,
            "notes": self.notes,
        }
        if self.boxes_annotated is not None:
            d["boxes_annotated"] = self.boxes_annotated
        return d

    @classmethod
    def from_dict(cls, d: Dict[str, Any]) -> "GTFrameAnnotation":
        vehicle_boxes = {
            sc: [GTVehicleBox.from_dict(b) for b in boxes]
            for sc, boxes in d.get("vehicle_boxes", {}).items()
        }
        raw_ba = d.get("boxes_annotated")
        if raw_ba is not None and not isinstance(raw_ba, bool):
            raise AnnotationValidationError(f"boxes_annotated must be bool or null, got {type(raw_ba).__name__}")
        return cls(
            frame_index=int(d["frame_index"]),
            timestamp_seconds=float(d["timestamp_seconds"]),
            bay_states={str(k): str(v) for k, v in d.get("bay_states", {}).items()},
            vehicle_boxes=vehicle_boxes,
            occluded_slots=[str(s) for s in d.get("occluded_slots", [])],
            boxes_annotated=raw_ba,
            notes=d.get("notes"),
        )


@dataclass
class GTTransitionAnnotation:
    """Manually annotated occupancy transition event for a parking bay."""
    slot_code: str
    transition_type: str           # "ENTRY" or "EXIT"
    frame_index: int               # frame where transition visually completes
    timestamp_seconds: float
    from_state: str                # "AVAILABLE" / "OCCUPIED" / "UNKNOWN" / "OCCLUDED"
    to_state: str                  # "OCCUPIED" for ENTRY, "AVAILABLE" for EXIT
    notes: Optional[str] = None

    def to_dict(self) -> Dict[str, Any]:
        return {
            "slot_code": self.slot_code,
            "transition_type": self.transition_type,
            "frame_index": self.frame_index,
            "timestamp_seconds": self.timestamp_seconds,
            "from_state": self.from_state,
            "to_state": self.to_state,
            "notes": self.notes,
        }

    @classmethod
    def from_dict(cls, d: Dict[str, Any]) -> "GTTransitionAnnotation":
        return cls(
            slot_code=str(d["slot_code"]),
            transition_type=str(d["transition_type"]),
            frame_index=int(d["frame_index"]),
            timestamp_seconds=float(d["timestamp_seconds"]),
            from_state=str(d["from_state"]),
            to_state=str(d["to_state"]),
            notes=d.get("notes"),
        )


@dataclass
class GTPolygon:
    """Four-point (or more) bay polygon in normalized [0,1]^2 coordinates."""
    slot_code: str
    points: List[List[float]]   # list of [x, y] pairs, normalized [0,1]
    source: str = "MANUAL"     # "MANUAL" | "DATABASE" | "ESTIMATED"
    calibrated_for: Optional[str] = None  # e.g. video filename this polygon was calibrated for

    def to_dict(self) -> Dict[str, Any]:
        return {
            "slot_code": self.slot_code,
            "points": self.points,
            "source": self.source,
            "calibrated_for": self.calibrated_for,
        }

    @classmethod
    def from_dict(cls, d: Dict[str, Any]) -> "GTPolygon":
        return cls(
            slot_code=str(d["slot_code"]),
            points=[[float(c) for c in pt] for pt in d["points"]],
            source=str(d.get("source", "MANUAL")),
            calibrated_for=d.get("calibrated_for"),
        )


@dataclass
class GTAnnotationManifest:
    """
    Complete ground-truth annotation manifest for one evaluation session.
    Independent of YOLO output. Never auto-generated from detector passes.
    """
    schema_version: str
    video_filename: str
    video_sha256: Optional[str]
    evaluation_camera_id: str    # Isolated evaluation camera identifier (not a production camera code)
    frame_width: int
    frame_height: int
    fps: float
    is_synthetic: bool           # True when frames are synthetically generated
    annotated_slots: List[str]   # slot_codes covered by this manifest
    polygons: List[GTPolygon]
    frame_annotations: List[GTFrameAnnotation]
    transitions: List[GTTransitionAnnotation]
    uncertain_intervals: List[Dict[str, Any]]   # [{slot_code, start_frame, end_frame, reason}]
    notes: Optional[str] = None

    def to_dict(self) -> Dict[str, Any]:
        return {
            "schema_version": self.schema_version,
            "video_filename": self.video_filename,
            "video_sha256": self.video_sha256,
            "evaluation_camera_id": self.evaluation_camera_id,
            "frame_width": self.frame_width,
            "frame_height": self.frame_height,
            "fps": self.fps,
            "is_synthetic": self.is_synthetic,
            "annotated_slots": self.annotated_slots,
            "polygons": [p.to_dict() for p in self.polygons],
            "frame_annotations": [fa.to_dict() for fa in self.frame_annotations],
            "transitions": [t.to_dict() for t in self.transitions],
            "uncertain_intervals": self.uncertain_intervals,
            "notes": self.notes,
        }

    @classmethod
    def from_dict(cls, d: Dict[str, Any]) -> "GTAnnotationManifest":
        return cls(
            schema_version=str(d.get("schema_version", "1.0")),
            video_filename=str(d["video_filename"]),
            video_sha256=d.get("video_sha256"),
            evaluation_camera_id=str(d["evaluation_camera_id"]),
            frame_width=int(d["frame_width"]),
            frame_height=int(d["frame_height"]),
            fps=float(d["fps"]),
            is_synthetic=bool(d.get("is_synthetic", False)),
            annotated_slots=[str(s) for s in d.get("annotated_slots", [])],
            polygons=[GTPolygon.from_dict(p) for p in d.get("polygons", [])],
            frame_annotations=[GTFrameAnnotation.from_dict(fa) for fa in d.get("frame_annotations", [])],
            transitions=[GTTransitionAnnotation.from_dict(t) for t in d.get("transitions", [])],
            uncertain_intervals=d.get("uncertain_intervals", []),
            notes=d.get("notes"),
        )


# ---------------------------------------------------------------------------
# Validation
# ---------------------------------------------------------------------------

class AnnotationValidationError(ValueError):
    pass


def _box_center_in_polygon(box: GTVehicleBox, norm_poly: List[List[float]], w: int, h: int) -> bool:
    """Check whether normalized bounding-box center lies inside a normalized polygon."""
    if w <= 0 or h <= 0 or len(norm_poly) < 3:
        return False
    cx = ((box.x1 + box.x2) / 2.0) / float(w)
    cy = ((box.y1 + box.y2) / 2.0) / float(h)
    inside = False
    n = len(norm_poly)
    j = n - 1
    for i in range(n):
        xi, yi = norm_poly[i][0], norm_poly[i][1]
        xj, yj = norm_poly[j][0], norm_poly[j][1]
        intersect = ((yi > cy) != (yj > cy)) and (
            cx < (xj - xi) * (cy - yi) / ((yj - yi) if (yj - yi) != 0 else 1e-12) + xi
        )
        if intersect:
            inside = not inside
        j = i
    return inside


def validate_manifest(manifest: GTAnnotationManifest) -> List[str]:
    """
    Validate a GTAnnotationManifest and return a list of actionable error strings.
    Returns [] if the manifest is fully valid.
    Allows legitimate sparse or partially annotated frame sequences.
    """
    errors: List[str] = []

    if manifest.schema_version != MANIFEST_SCHEMA_VERSION:
        errors.append(
            f"schema_version: unsupported {manifest.schema_version!r} (expected {MANIFEST_SCHEMA_VERSION!r})"
        )

    if not manifest.video_filename or not str(manifest.video_filename).strip():
        errors.append("video_filename: must not be empty")

    if manifest.video_sha256 is not None:
        if not isinstance(manifest.video_sha256, str) or not _SHA256_RE.match(manifest.video_sha256.strip()):
            errors.append(
                f"video_sha256: invalid SHA-256 hex digest {manifest.video_sha256!r} (must be 64 hex chars or null)"
            )

    if not _is_int(manifest.frame_width) or not _is_int(manifest.frame_height) or manifest.frame_width <= 0 or manifest.frame_height <= 0:
        errors.append(f"frame_dimensions: invalid dimensions {manifest.frame_width}x{manifest.frame_height}")

    if not _is_finite_number(manifest.fps) or float(manifest.fps) <= 0.0:
        errors.append(f"fps: must be a positive finite number, got {manifest.fps!r}")

    if not manifest.evaluation_camera_id or not str(manifest.evaluation_camera_id).strip():
        errors.append("evaluation_camera_id: must not be empty")

    # Annotated slots uniqueness
    slot_set: set = set()
    for idx, slot in enumerate(manifest.annotated_slots):
        cleaned = str(slot).strip()
        if not cleaned:
            errors.append(f"annotated_slots[{idx}]: empty slot identifier")
            continue
        if cleaned in slot_set:
            errors.append(f"annotated_slots[{idx}]: duplicate slot identifier {cleaned!r}")
        slot_set.add(cleaned)

    # Validate polygons (bounds, >=3 pts, non-zero area, self-intersection)
    poly_slot_set: set = set()
    poly_by_slot: Dict[str, List[List[float]]] = {}
    valid_dims = (
        _is_int(manifest.frame_width) and manifest.frame_width > 0
        and _is_int(manifest.frame_height) and manifest.frame_height > 0
    )
    frame_shape = (manifest.frame_height, manifest.frame_width, 3) if valid_dims else None

    for i, poly in enumerate(manifest.polygons):
        if poly.slot_code not in slot_set:
            errors.append(f"polygons[{i}].slot_code {poly.slot_code!r} not in annotated_slots")
        if poly.slot_code in poly_slot_set:
            errors.append(f"polygons[{i}]: duplicate polygon for slot_code {poly.slot_code!r}")
        poly_slot_set.add(poly.slot_code)

        pts = poly.points
        if len(pts) < 3:
            errors.append(f"polygons[{i}] ({poly.slot_code}): must have >= 3 points, got {len(pts)}")
        for j, pt in enumerate(pts):
            if len(pt) != 2:
                errors.append(f"polygons[{i}] ({poly.slot_code}).points[{j}]: must be [x, y]")
                continue
            x, y = pt
            if not (_is_finite_number(x) and _is_finite_number(y)):
                errors.append(f"polygons[{i}] ({poly.slot_code}).points[{j}]: non-finite coordinate {[x, y]!r}")
            elif not (0.0 <= float(x) <= 1.0 and 0.0 <= float(y) <= 1.0):
                errors.append(
                    f"polygons[{i}] ({poly.slot_code}).points[{j}]=[{x},{y}] out of normalized [0,1] bounds"
                )

        poly_ok, validated_pts, poly_reason = validate_polygon_coordinates(
            poly.points,
            frame_shape=frame_shape,
            allow_proportional_frame_scaling=True,
        )
        if not poly_ok or validated_pts is None:
            errors.append(f"polygons[{i}] ({poly.slot_code}): invalid geometry ({poly_reason})")
        else:
            poly_by_slot[poly.slot_code] = validated_pts

    # Validate frame annotations
    seen_frame_indices: set = set()
    prev_frame_idx: Optional[int] = None
    prev_ts: Optional[float] = None
    for i, fa in enumerate(manifest.frame_annotations):
        if not _is_int(fa.frame_index) or fa.frame_index < 0:
            errors.append(f"frame_annotations[{i}].frame_index: must be >= 0 integer, got {fa.frame_index!r}")
        else:
            if fa.frame_index in seen_frame_indices:
                errors.append(f"frame_annotations[{i}].frame_index: duplicate frame_index {fa.frame_index}")
            seen_frame_indices.add(fa.frame_index)

        if not _is_finite_number(fa.timestamp_seconds) or float(fa.timestamp_seconds) < 0.0:
            errors.append(
                f"frame_annotations[{i}] (frame={fa.frame_index}).timestamp_seconds: "
                f"must be finite >= 0, got {fa.timestamp_seconds!r}"
            )
        else:
            ts_val = float(fa.timestamp_seconds)
            if prev_frame_idx is not None and _is_int(fa.frame_index) and fa.frame_index > prev_frame_idx and prev_ts is not None:
                if ts_val <= prev_ts:
                    errors.append(
                        f"frame_annotations[{i}] (frame={fa.frame_index}).timestamp_seconds={ts_val} "
                        f"is non-monotonic (preceding frame={prev_frame_idx} had timestamp_seconds={prev_ts})"
                    )
            if _is_int(fa.frame_index) and prev_frame_idx is not None and fa.frame_index < prev_frame_idx:
                errors.append(
                    f"frame_annotations[{i}].frame_index={fa.frame_index} is out of monotonic order "
                    f"(preceding frame_index={prev_frame_idx})"
                )
            if _is_int(fa.frame_index):
                prev_frame_idx = fa.frame_index
                prev_ts = ts_val

        # bay_states checks
        for sc, state in fa.bay_states.items():
            if sc not in slot_set:
                errors.append(
                    f"frame_annotations[{i}] (frame={fa.frame_index}).bay_states[{sc!r}]: slot not in annotated_slots"
                )
            if state not in GT_STATES:
                errors.append(
                    f"frame_annotations[{i}] (frame={fa.frame_index}).bay_states[{sc!r}]: "
                    f"invalid state {state!r}, must be one of {sorted(GT_STATES)}"
                )

        # occluded_slots checks + contradictions
        occ_set: set = set()
        for sc in fa.occluded_slots:
            if sc not in slot_set:
                errors.append(
                    f"frame_annotations[{i}] (frame={fa.frame_index}).occluded_slots: "
                    f"slot {sc!r} not in annotated_slots"
                )
            if sc in occ_set:
                errors.append(
                    f"frame_annotations[{i}] (frame={fa.frame_index}).occluded_slots: duplicate slot {sc!r}"
                )
            occ_set.add(sc)
            bay_st = fa.bay_states.get(sc)
            if bay_st == "AVAILABLE":
                errors.append(
                    f"frame_annotations[{i}] (frame={fa.frame_index}) slot {sc!r}: "
                    "contradiction — bay marked AVAILABLE cannot simultaneously be in occluded_slots"
                )

        # boxes_annotated vs vehicle_boxes consistency
        if fa.boxes_annotated is False and any(bool(boxes) for boxes in fa.vehicle_boxes.values()):
            errors.append(
                f"frame_annotations[{i}] (frame={fa.frame_index}): contradiction — "
                "boxes_annotated=False cannot contain non-empty vehicle_boxes"
            )

        # vehicle_boxes checks + contradictions with bay_states
        for sc, boxes in fa.vehicle_boxes.items():
            if sc not in slot_set:
                errors.append(
                    f"frame_annotations[{i}] (frame={fa.frame_index}).vehicle_boxes[{sc!r}]: slot not in annotated_slots"
                )
            bay_st = fa.bay_states.get(sc)
            if boxes and bay_st == "AVAILABLE":
                errors.append(
                    f"frame_annotations[{i}] (frame={fa.frame_index}) slot {sc!r}: "
                    "contradiction — bay marked AVAILABLE cannot have vehicle_boxes assigned to it"
                )
            for bi, box in enumerate(boxes):
                b_prefix = f"frame_annotations[{i}] (frame={fa.frame_index}).vehicle_boxes[{sc!r}][{bi}]"
                coords = (box.x1, box.y1, box.x2, box.y2)
                if not all(_is_finite_number(c) for c in coords):
                    errors.append(f"{b_prefix}: non-finite bounding-box coordinates {coords!r}")
                    continue
                if box.x2 <= box.x1 or box.y2 <= box.y1:
                    errors.append(f"{b_prefix}: inverted or zero-size box [{box.x1}, {box.y1}, {box.x2}, {box.y2}]")
                if valid_dims and (
                    box.x1 < 0.0 or box.y1 < 0.0 or box.x2 > float(manifest.frame_width) or box.y2 > float(manifest.frame_height)
                ):
                    errors.append(
                        f"{b_prefix}: box [{box.x1}, {box.y1}, {box.x2}, {box.y2}] exceeds declared "
                        f"frame bounds {manifest.frame_width}x{manifest.frame_height}"
                    )
                if not box.vehicle_class or not str(box.vehicle_class).strip():
                    errors.append(f"{b_prefix}: empty vehicle_class")
                if box.annotator_confidence is not None:
                    if not _is_finite_number(box.annotator_confidence) or not (0.0 <= float(box.annotator_confidence) <= 1.0):
                        errors.append(
                            f"{b_prefix}.annotator_confidence: must be finite in [0.0, 1.0], "
                            f"got {box.annotator_confidence!r}"
                        )
                if valid_dims and sc in poly_by_slot and bay_st == "AVAILABLE":
                    if _box_center_in_polygon(box, poly_by_slot[sc], manifest.frame_width, manifest.frame_height):
                        errors.append(f"{b_prefix}: vehicle box center lies inside bay {sc!r} marked AVAILABLE")

            if fa.boxes_annotated is True and bay_st == "OCCUPIED" and len(boxes) == 0:
                errors.append(
                    f"frame_annotations[{i}] (frame={fa.frame_index}) slot {sc!r}: "
                    "contradiction — bay marked OCCUPIED with boxes_annotated=True must include >= 1 vehicle_box"
                )

    # Validate transitions
    for i, t in enumerate(manifest.transitions):
        t_prefix = f"transitions[{i}]"
        if t.slot_code not in slot_set:
            errors.append(f"{t_prefix}.slot_code {t.slot_code!r} not in annotated_slots")
        if not _is_int(t.frame_index) or t.frame_index < 0:
            errors.append(f"{t_prefix}.frame_index: must be >= 0 integer, got {t.frame_index!r}")
        if not _is_finite_number(t.timestamp_seconds) or float(t.timestamp_seconds) < 0.0:
            errors.append(f"{t_prefix}.timestamp_seconds: must be finite >= 0, got {t.timestamp_seconds!r}")
        if t.transition_type not in ("ENTRY", "EXIT"):
            errors.append(f"{t_prefix}.transition_type: invalid {t.transition_type!r} (expected 'ENTRY' or 'EXIT')")
        if t.from_state not in GT_STATES or t.to_state not in GT_STATES:
            errors.append(f"{t_prefix}: invalid state values from={t.from_state!r} to={t.to_state!r}")
        else:
            if t.from_state == t.to_state:
                errors.append(f"{t_prefix}: impossible transition from_state == to_state ({t.from_state!r})")
            if t.transition_type == "ENTRY" and t.to_state != "OCCUPIED":
                errors.append(f"{t_prefix}: ENTRY transition must have to_state='OCCUPIED', got {t.to_state!r}")
            if t.transition_type == "EXIT" and t.to_state != "AVAILABLE":
                errors.append(f"{t_prefix}: EXIT transition must have to_state='AVAILABLE', got {t.to_state!r}")

    # Validate uncertain_intervals
    for i, ui in enumerate(manifest.uncertain_intervals):
        u_prefix = f"uncertain_intervals[{i}]"
        if not isinstance(ui, dict):
            errors.append(f"{u_prefix}: must be an object/dict")
            continue
        sc = ui.get("slot_code")
        if not sc or str(sc) not in slot_set:
            errors.append(f"{u_prefix}.slot_code {sc!r} not in annotated_slots")
        sf = ui.get("start_frame")
        ef = ui.get("end_frame")
        if not _is_int(sf) or not _is_int(ef):
            errors.append(f"{u_prefix}: start_frame={sf!r} and end_frame={ef!r} must be integers")
        else:
            if sf < 0:
                errors.append(f"{u_prefix}.start_frame must be >= 0, got {sf}")
            if ef < sf:
                errors.append(f"{u_prefix}: end_frame ({ef}) precedes start_frame ({sf})")
        if "start_timestamp_seconds" in ui or "end_timestamp_seconds" in ui:
            st = ui.get("start_timestamp_seconds")
            et = ui.get("end_timestamp_seconds")
            if not (_is_finite_number(st) and _is_finite_number(et)):
                errors.append(f"{u_prefix}: non-finite interval timestamps")
            elif float(st) < 0.0 or float(et) < float(st):
                errors.append(f"{u_prefix}: invalid interval timestamps start={st}, end={et}")

    return errors


def load_manifest(path: str) -> GTAnnotationManifest:
    """Load and validate a JSON annotation manifest from disk."""
    abs_path = os.path.abspath(path)
    if not os.path.isfile(abs_path):
        raise FileNotFoundError(f"Annotation manifest not found: {abs_path!r}")
    with open(abs_path, "r", encoding="utf-8") as fh:
        raw = json.load(fh)
    manifest = GTAnnotationManifest.from_dict(raw)
    errors = validate_manifest(manifest)
    if errors:
        raise AnnotationValidationError(
            f"Annotation manifest {abs_path!r} has {len(errors)} validation error(s):\n"
            + "\n".join(f"  - {e}" for e in errors)
        )
    return manifest


def save_manifest(manifest: GTAnnotationManifest, path: str) -> None:
    """Serialize and write a manifest to a JSON file. Directories are created as needed."""
    abs_path = os.path.abspath(path)
    os.makedirs(os.path.dirname(abs_path), exist_ok=True)
    with open(abs_path, "w", encoding="utf-8") as fh:
        json.dump(manifest.to_dict(), fh, indent=2)


# ---------------------------------------------------------------------------
# Illustrative example manifest (clearly labelled as illustrative data)
# ---------------------------------------------------------------------------

EXAMPLE_MANIFEST_DICT: Dict[str, Any] = {
    "schema_version": "1.0",
    "_note": (
        "ILLUSTRATIVE EXAMPLE ONLY — not real recorded data. "
        "Replace video_filename, video_sha256, polygons and frame_annotations "
        "with values from your actual recording session."
    ),
    "video_filename": "EXAMPLE_garage_level_b1_20261125.mp4",
    "video_sha256": None,
    "evaluation_camera_id": "EVAL-CAM-B1-EXAMPLE",
    "frame_width": 1280,
    "frame_height": 720,
    "fps": 25.0,
    "is_synthetic": False,
    "annotated_slots": ["B1-A01", "B1-A02"],
    "polygons": [
        {
            "slot_code": "B1-A01",
            "source": "MANUAL",
            "calibrated_for": "EXAMPLE_garage_level_b1_20261125.mp4",
            "points": [[0.10, 0.20], [0.28, 0.20], [0.28, 0.72], [0.10, 0.72]],
        },
        {
            "slot_code": "B1-A02",
            "source": "MANUAL",
            "calibrated_for": "EXAMPLE_garage_level_b1_20261125.mp4",
            "points": [[0.31, 0.20], [0.49, 0.20], [0.49, 0.72], [0.31, 0.72]],
        },
    ],
    "frame_annotations": [
        {
            "frame_index": 0,
            "timestamp_seconds": 0.0,
            "boxes_annotated": True,
            "bay_states": {"B1-A01": "AVAILABLE", "B1-A02": "AVAILABLE"},
            "vehicle_boxes": {},
            "occluded_slots": [],
            "notes": "Start of recording — both bays empty.",
        },
        {
            "frame_index": 75,
            "timestamp_seconds": 3.0,
            "boxes_annotated": True,
            "bay_states": {"B1-A01": "OCCUPIED", "B1-A02": "AVAILABLE"},
            "vehicle_boxes": {
                "B1-A01": [{"x1": 128, "y1": 144, "x2": 358, "y2": 518, "vehicle_class": "car", "annotator_confidence": 0.98}]
            },
            "occluded_slots": [],
            "notes": "Car has fully entered bay B1-A01.",
        },
        {
            "frame_index": 500,
            "timestamp_seconds": 20.0,
            "boxes_annotated": True,
            "bay_states": {"B1-A01": "AVAILABLE", "B1-A02": "AVAILABLE"},
            "vehicle_boxes": {},
            "occluded_slots": [],
            "notes": "Car has fully exited bay B1-A01.",
        },
    ],
    "transitions": [
        {
            "slot_code": "B1-A01",
            "transition_type": "ENTRY",
            "frame_index": 62,
            "timestamp_seconds": 2.48,
            "from_state": "AVAILABLE",
            "to_state": "OCCUPIED",
            "notes": "Car nose enters bay polygon at frame 62.",
        },
        {
            "slot_code": "B1-A01",
            "transition_type": "EXIT",
            "frame_index": 487,
            "timestamp_seconds": 19.48,
            "from_state": "OCCUPIED",
            "to_state": "AVAILABLE",
            "notes": "Car tail clears bay polygon at frame 487.",
        },
    ],
    "uncertain_intervals": [
        {
            "slot_code": "B1-A01",
            "start_frame": 60,
            "end_frame": 74,
            "reason": "Vehicle partially overlapping bay boundary during entry manoeuvre.",
        }
    ],
    "notes": (
        "This is an illustrative example manifest. "
        "All values are fabricated and must not be used as real evaluation data."
    ),
}
