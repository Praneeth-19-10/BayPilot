import math
from typing import Any, Dict, List, Optional, Tuple

import cv2
import numpy as np

from ai.detector import (
    DetectionList,
    DetectionResult,
    STATUS_DETECTOR_FAILURE,
    STATUS_INVALID_FRAME,
    STATUS_NO_VEHICLES,
    STATUS_RELIABLE_DETECTIONS,
    STATUS_UNCERTAIN,
    is_valid_finite_confidence,
)

UNCERTAIN_DETECTOR_STATUSES = frozenset({
    STATUS_INVALID_FRAME,
    STATUS_DETECTOR_FAILURE,
    STATUS_UNCERTAIN,
})

MIN_NORMALIZED_POLYGON_AREA = 1e-6
MIN_PIXEL_POLYGON_AREA = 4.0
MIN_PIXEL_POLYGON_SPAN = 2.0
MAX_ASPECT_RATIO_DRIFT = 0.05


_MORPH_KERNEL_3X3 = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (3, 3))
_SLOT_GEOM_CACHE: Dict[Tuple[Any, ...], Dict[str, Any]] = {}
_SLOT_GEOM_CACHE_MAX = 24


def _build_slot_signature(slot_mappings: List[Dict[str, Any]]) -> Tuple[Any, ...]:
    sig_items = []
    for m in slot_mappings:
        sc = str(m.get("slot_code") or "")
        poly = m.get("polygon")
        if isinstance(poly, list):
            try:
                poly_t = tuple((float(p[0]), float(p[1])) for p in poly)
            except Exception:
                poly_t = repr(poly)
        else:
            poly_t = repr(poly)
        sig_items.append((sc, poly_t))
    return tuple(sig_items)


def _get_compiled_slot_geometries(
    slot_mappings: List[Dict[str, Any]],
    frame_h: int,
    frame_w: int,
    *,
    expected_frame_size: Optional[Tuple[int, int]] = None,
    allow_proportional_frame_scaling: bool = True,
) -> Dict[str, Any]:
    """
    Validate and precompile pixel polygons + tight local ROI binary masks once per layout & resolution.
    Eliminates repeated polygon validation & full-frame cv2.fillPoly allocations across replay frames.
    """
    try:
        cache_key = (
            int(frame_h),
            int(frame_w),
            expected_frame_size,
            bool(allow_proportional_frame_scaling),
            _build_slot_signature(slot_mappings),
        )
    except Exception:
        cache_key = None

    if cache_key is not None:
        cached = _SLOT_GEOM_CACHE.get(cache_key)
        if cached is not None:
            return cached

    geoms: Dict[str, Dict[str, Any]] = {}
    valid_list: List[Dict[str, Any]] = []
    invalid_reasons: Dict[str, str] = {}

    for mapping in slot_mappings:
        sc = str(mapping.get("slot_code") or "")
        if not sc:
            continue
        ok, vpoly, reason = validate_polygon_coordinates(
            mapping.get("polygon"),
            frame_shape=(frame_h, frame_w),
            expected_frame_size=expected_frame_size,
            allow_proportional_frame_scaling=allow_proportional_frame_scaling,
        )
        if not ok or vpoly is None:
            invalid_reasons[sc] = reason or "INVALID_MAPPING_POLYGON"
            continue
        px_poly = np.array([[int(round(p[0] * frame_w)), int(round(p[1] * frame_h))] for p in vpoly], dtype=np.int32)
        p_area = float(cv2.contourArea(px_poly))
        if p_area < MIN_PIXEL_POLYGON_AREA:
            invalid_reasons[sc] = "POLYGON_PIXEL_AREA_TOO_SMALL"
            continue
        bx1 = max(0, int(px_poly[:, 0].min()))
        by1 = max(0, int(px_poly[:, 1].min()))
        bx2 = min(frame_w, int(px_poly[:, 0].max()) + 1)
        by2 = min(frame_h, int(px_poly[:, 1].max()) + 1)
        rw = max(1, bx2 - bx1)
        rh = max(1, by2 - by1)
        roi_mask = np.zeros((rh, rw), dtype=np.uint8)
        shifted_poly = px_poly - np.array([bx1, by1], dtype=np.int32)
        cv2.fillPoly(roi_mask, [shifted_poly], 255)
        entry = {
            "slot_code": sc,
            "px_poly": px_poly,
            "bbox": (bx1, by1, bx2, by2),
            "roi_mask": roi_mask,
            "p_area": p_area,
        }
        geoms[sc] = entry
        valid_list.append(entry)

    bundle = {
        "valid_list": valid_list,
        "by_slot": geoms,
        "invalid_reasons": invalid_reasons,
    }
    if cache_key is not None:
        if len(_SLOT_GEOM_CACHE) >= _SLOT_GEOM_CACHE_MAX:
            _SLOT_GEOM_CACHE.clear()
        _SLOT_GEOM_CACHE[cache_key] = bundle
    return bundle


def extract_vehicle_foreground_mask(
    frame_bgr: Optional[np.ndarray],
    background_bgr: Optional[np.ndarray],
    *,
    diff_threshold: int = 22,
) -> Optional[np.ndarray]:
    """
    Extract a shadow-mitigated binary foreground mask (`uint8` 0/255) relative to an
    empty reference frame when available. Returns `None` if inputs are unusable.
    """
    if frame_bgr is None or background_bgr is None:
        return None
    if not isinstance(frame_bgr, np.ndarray) or not isinstance(background_bgr, np.ndarray):
        return None
    if frame_bgr.shape != background_bgr.shape or frame_bgr.ndim < 2:
        return None

    diff = cv2.absdiff(frame_bgr, background_bgr)
    max_diff = diff.max(axis=2) if diff.ndim == 3 else diff
    fg = np.where(max_diff >= int(diff_threshold), np.uint8(255), np.uint8(0))
    fg = cv2.morphologyEx(fg, cv2.MORPH_OPEN, _MORPH_KERNEL_3X3)
    fg = cv2.morphologyEx(fg, cv2.MORPH_CLOSE, _MORPH_KERNEL_3X3)
    return fg


def associate_vehicles_to_slots(
    frame_shape: Tuple[int, ...],
    slot_mappings: List[Dict[str, Any]],
    detections: Optional[List[Dict[str, Any]]],
    *,
    min_confidence: float = 0.35,
    min_footprint_overlap: float = 0.18,
    foreground_mask: Optional[np.ndarray] = None,
    expected_frame_size: Optional[Tuple[int, int]] = None,
    allow_proportional_frame_scaling: bool = True,
) -> Tuple[Dict[str, List[Dict[str, Any]]], List[Dict[str, Any]]]:
    """
    Associate reliable vehicle detections to individual approved bay polygons using:
      1. Ground-contact / wheel-base reference point `(cx, y1 + 0.80 * h)` & 5-pt lower probe.
      2. Lower-chassis footprint region refined with `foreground_mask` when present.
      3. Polygon intersection and 1-to-1 primary bay spatial consistency (each vehicle
         claims at most one best-matching bay, preventing aisle / overhang multi-bay triggers).
    """
    from ai.tracker import compute_vehicle_reference_geometry

    h, w = int(frame_shape[0]), int(frame_shape[1])
    compiled = _get_compiled_slot_geometries(
        slot_mappings,
        h,
        w,
        expected_frame_size=expected_frame_size,
        allow_proportional_frame_scaling=allow_proportional_frame_scaling,
    )
    valid_geoms = compiled["valid_list"]

    associations: Dict[str, List[Dict[str, Any]]] = {g["slot_code"]: [] for g in valid_geoms}
    enriched_dets: List[Dict[str, Any]] = []

    has_fg = (
        foreground_mask is not None
        and isinstance(foreground_mask, np.ndarray)
        and foreground_mask.shape[:2] == (h, w)
    )

    for det in detections or []:
        if not isinstance(det, dict):
            continue
        box = MultiFrameSlotMatcher._extract_finite_box(det.get("box"))
        rec = dict(det)
        if box is None or not MultiFrameSlotMatcher._is_detection_reliable(det, min_confidence):
            rec["associated_slot_id"] = None
            rec["association_score"] = 0.0
            enriched_dets.append(rec)
            continue

        bx1, by1, bx2, by2 = box
        if bx2 <= bx1 or by2 <= by1:
            rec["associated_slot_id"] = None
            rec["association_score"] = 0.0
            enriched_dets.append(rec)
            continue

        ref = compute_vehicle_reference_geometry(box, w, h)
        gx, gy = ref["ground_contact"]
        pts_norm = det.get("footprint_points_norm") or ref["footprint_points_norm"]
        pts_px = [(float(pt[0]) * w, float(pt[1]) * h) for pt in pts_norm]
        fp_box = ref["footprint_box"]
        fx1 = max(0, min(w - 1, int(round(fp_box[0]))))
        fy1 = max(0, min(h - 1, int(round(fp_box[1]))))
        fx2 = max(fx1 + 1, min(w, int(round(fp_box[2]))))
        fy2 = max(fy1 + 1, min(h, int(round(fp_box[3]))))

        fg_roi = None
        if has_fg:
            roi = foreground_mask[fy1:fy2, fx1:fx2]
            rect_area = max(1, (fx2 - fx1) * (fy2 - fy1))
            if int(np.count_nonzero(roi)) >= max(36, int(0.18 * rect_area)):
                fg_roi = roi
                fp_area = max(1.0, float(np.count_nonzero(fg_roi)))
            else:
                fp_area = max(1.0, float(rect_area))
        else:
            fp_area = max(1.0, float((fx2 - fx1) * (fy2 - fy1)))
        cx_px, cy_px = (bx1 + bx2) * 0.5, (by1 + by2) * 0.5

        best_slot: Optional[str] = None
        best_score = -1.0
        best_meta: Dict[str, Any] = {}

        for g in valid_geoms:
            sc = g["slot_code"]
            px_poly = g["px_poly"]
            pbx1, pby1, pbx2, pby2 = g["bbox"]
            # Fast tight-AABB culling before running mask/pointPolygonTest
            ix1 = max(fx1, pbx1)
            iy1 = max(fy1, pby1)
            ix2 = min(fx2, pbx2)
            iy2 = min(fy2, pby2)
            if ix2 <= ix1 or iy2 <= iy1:
                continue

            gc_in = cv2.pointPolygonTest(px_poly, (float(gx), float(gy)), False) >= 0
            pts_in = sum(1 for px_pt in pts_px if cv2.pointPolygonTest(px_poly, px_pt, False) >= 0)
            pts_frac = float(pts_in) / max(1, len(pts_px))
            # Never associate from bare upper-bbox overlap alone
            if not (gc_in or pts_frac >= 0.40):
                continue

            poly_sub = g["roi_mask"][iy1 - pby1:iy2 - pby1, ix1 - pbx1:ix2 - pbx1]
            if fg_roi is not None:
                fg_sub = fg_roi[iy1 - fy1:iy2 - fy1, ix1 - fx1:ix2 - fx1]
                inter_px = float(np.count_nonzero((poly_sub > 0) & (fg_sub > 0)))
            else:
                inter_px = float(np.count_nonzero(poly_sub))

            p_area = g["p_area"]
            fp_overlap = inter_px / min(fp_area, p_area)
            poly_cov = inter_px / p_area
            if fp_overlap < min_footprint_overlap and poly_cov < min_footprint_overlap:
                continue

            center_in = cv2.pointPolygonTest(px_poly, (cx_px, cy_px), False) >= 0
            score = (
                (2.0 if gc_in else 0.0)
                + (1.5 * pts_frac)
                + (1.2 * fp_overlap)
                + (0.3 if center_in else 0.0)
            )
            if score > best_score:
                best_score = score
                best_slot = sc
                best_meta = {
                    "ground_contact_inside": gc_in,
                    "footprint_points_inside_frac": round(pts_frac, 3),
                    "footprint_overlap": round(fp_overlap, 4),
                    "bay_coverage": round(poly_cov, 4),
                }

        rec.setdefault("ground_contact", ref["ground_contact"])
        rec.setdefault("ground_contact_norm", ref["ground_contact_norm"])
        rec.setdefault("footprint_norm_box", ref["footprint_norm_box"])
        rec["associated_slot_id"] = best_slot
        rec["association_score"] = round(best_score, 4) if best_slot is not None else 0.0
        if best_meta:
            rec["association_details"] = best_meta
        if best_slot is not None:
            associations[best_slot].append(rec)
        enriched_dets.append(rec)

    return associations, enriched_dets


def _segments_intersect(
    p1: Tuple[float, float],
    p2: Tuple[float, float],
    p3: Tuple[float, float],
    p4: Tuple[float, float],
) -> bool:
    """Return True if closed line segments p1-p2 and p3-p4 properly intersect."""
    def _orient(a: Tuple[float, float], b: Tuple[float, float], c: Tuple[float, float]) -> float:
        return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])

    def _on_seg(a: Tuple[float, float], b: Tuple[float, float], p: Tuple[float, float]) -> bool:
        return (
            min(a[0], b[0]) - 1e-9 <= p[0] <= max(a[0], b[0]) + 1e-9
            and min(a[1], b[1]) - 1e-9 <= p[1] <= max(a[1], b[1]) + 1e-9
        )

    o1 = _orient(p1, p2, p3)
    o2 = _orient(p1, p2, p4)
    o3 = _orient(p3, p4, p1)
    o4 = _orient(p3, p4, p2)

    if ((o1 > 1e-9 and o2 < -1e-9) or (o1 < -1e-9 and o2 > 1e-9)) and (
        (o3 > 1e-9 and o4 < -1e-9) or (o3 < -1e-9 and o4 > 1e-9)
    ):
        return True
    if abs(o1) <= 1e-9 and _on_seg(p1, p2, p3):
        return True
    if abs(o2) <= 1e-9 and _on_seg(p1, p2, p4):
        return True
    if abs(o3) <= 1e-9 and _on_seg(p3, p4, p1):
        return True
    if abs(o4) <= 1e-9 and _on_seg(p3, p4, p2):
        return True
    return False


def _is_self_intersecting(pts: List[Tuple[float, float]]) -> bool:
    n = len(pts)
    if n < 4:
        return False
    for i in range(n):
        a1, a2 = pts[i], pts[(i + 1) % n]
        for j in range(i + 1, n):
            if abs(i - j) <= 1 or (i == 0 and j == n - 1):
                continue
            b1, b2 = pts[j], pts[(j + 1) % n]
            if _segments_intersect(a1, a2, b1, b2):
                return True
    return False


def validate_frame_dimensions(
    frame_shape: Optional[Tuple[int, ...]],
    expected_frame_size: Optional[Tuple[int, int]] = None,
    allow_proportional_frame_scaling: bool = True,
) -> Tuple[bool, Optional[str]]:
    """Validate active frame dimensions against minimum usability and optional reference calibration size."""
    if not frame_shape or len(frame_shape) < 2:
        return False, "INVALID_FRAME_DIMENSIONS"
    h, w = frame_shape[0], frame_shape[1]
    if isinstance(h, bool) or isinstance(w, bool) or h <= 0 or w <= 0:
        return False, "INVALID_FRAME_DIMENSIONS"

    if expected_frame_size is not None:
        exp_w, exp_h = expected_frame_size
        if exp_w <= 0 or exp_h <= 0:
            return False, "INVALID_EXPECTED_FRAME_SIZE"
        if not allow_proportional_frame_scaling and (int(w) != int(exp_w) or int(h) != int(exp_h)):
            return False, f"FRAME_DIMENSIONS_MISMATCH: expected {exp_w}x{exp_h}, got {w}x{h}"
        expected_aspect = float(exp_w) / float(exp_h)
        actual_aspect = float(w) / float(h)
        if abs(actual_aspect - expected_aspect) / expected_aspect > MAX_ASPECT_RATIO_DRIFT:
            return False, f"FRAME_ASPECT_MISMATCH: expected {exp_w}x{exp_h}, got {w}x{h}"

    return True, None


def validate_polygon_coordinates(
    raw_polygon: Any,
    frame_shape: Optional[Tuple[int, ...]] = None,
    expected_frame_size: Optional[Tuple[int, int]] = None,
    allow_proportional_frame_scaling: bool = True,
) -> Tuple[bool, Optional[List[List[float]]], Optional[str]]:
    """
    Validate database polygon geometry strictly without repairing or clamping invalid records.
    Database convention: list of >=3 normalized [x, y] pairs with 0.0 <= x, y <= 1.0.
    """
    if not isinstance(raw_polygon, list) or len(raw_polygon) < 3:
        return False, None, "TOO_FEW_POLYGON_POINTS"

    parsed: List[List[float]] = []
    pts_tuples: List[Tuple[float, float]] = []
    for pt in raw_polygon:
        if not isinstance(pt, (list, tuple)) or len(pt) != 2:
            return False, None, "MALFORMED_POLYGON_POINT"
        rx, ry = pt[0], pt[1]
        if isinstance(rx, bool) or isinstance(ry, bool):
            return False, None, "INVALID_COORDINATE_TYPE"
        try:
            fx = float(rx)
            fy = float(ry)
        except (TypeError, ValueError):
            return False, None, "NON_NUMERIC_COORDINATE"
        if not (math.isfinite(fx) and math.isfinite(fy)):
            return False, None, "NON_FINITE_COORDINATE"
        if fx < 0.0 or fx > 1.0 or fy < 0.0 or fy > 1.0:
            return False, None, "OUT_OF_NORMALIZED_BOUNDS"
        parsed.append([fx, fy])
        pts_tuples.append((fx, fy))

    # Reject collapsed duplicate vertices
    if len(set(pts_tuples)) < 3:
        return False, None, "DEGENERATE_DUPLICATE_VERTICES"

    if _is_self_intersecting(pts_tuples):
        return False, None, "SELF_INTERSECTING_POLYGON"

    # Shoelace area in normalized [0, 1]^2 space
    area_sum = 0.0
    n = len(pts_tuples)
    for i in range(n):
        x1, y1 = pts_tuples[i]
        x2, y2 = pts_tuples[(i + 1) % n]
        area_sum += (x1 * y2) - (x2 * y1)
    norm_area = abs(area_sum) * 0.5
    if not math.isfinite(norm_area) or norm_area <= MIN_NORMALIZED_POLYGON_AREA:
        return False, None, "ZERO_OR_DEGENERATE_AREA"

    if frame_shape is not None:
        dims_ok, dims_reason = validate_frame_dimensions(
            frame_shape,
            expected_frame_size=expected_frame_size,
            allow_proportional_frame_scaling=allow_proportional_frame_scaling,
        )
        if not dims_ok:
            return False, None, dims_reason

        h, w = int(frame_shape[0]), int(frame_shape[1])
        pixel_poly = np.array([[int(round(x * w)), int(round(y * h))] for x, y in pts_tuples], dtype=np.int32)
        xs = pixel_poly[:, 0]
        ys = pixel_poly[:, 1]
        if int(xs.max() - xs.min()) < MIN_PIXEL_POLYGON_SPAN or int(ys.max() - ys.min()) < MIN_PIXEL_POLYGON_SPAN:
            return False, None, "POLYGON_COLLAPSED_IN_FRAME"
        pixel_area = float(cv2.contourArea(pixel_poly))
        if pixel_area < MIN_PIXEL_POLYGON_AREA:
            return False, None, "POLYGON_PIXEL_AREA_TOO_SMALL"

    return True, parsed, None


def compute_polygon_iou(
    poly_a_norm: List[List[float]],
    poly_b_norm: List[List[float]],
    grid_size: int = 256,
) -> float:
    """Compute normalized [0..1] polygon IoU via rasterized binary masks."""
    if not poly_a_norm or not poly_b_norm:
        return 0.0
    try:
        pts_a = np.array([[int(round(float(p[0]) * grid_size)), int(round(float(p[1]) * grid_size))] for p in poly_a_norm], dtype=np.int32)
        pts_b = np.array([[int(round(float(p[0]) * grid_size)), int(round(float(p[1]) * grid_size))] for p in poly_b_norm], dtype=np.int32)
    except (TypeError, ValueError, IndexError):
        return 0.0
    mask_a = np.zeros((grid_size + 1, grid_size + 1), dtype=np.uint8)
    mask_b = np.zeros((grid_size + 1, grid_size + 1), dtype=np.uint8)
    cv2.fillPoly(mask_a, [pts_a], 1)
    cv2.fillPoly(mask_b, [pts_b], 1)
    inter = int(np.count_nonzero((mask_a > 0) & (mask_b > 0)))
    if inter == 0:
        return 0.0
    union = int(np.count_nonzero((mask_a > 0) | (mask_b > 0)))
    return round(float(inter) / float(union), 4) if union > 0 else 0.0


def find_overlapping_polygons(
    labeled_polygons: List[Tuple[str, Any]],
    iou_threshold: float = 0.20,
) -> List[Dict[str, Any]]:
    """Return pairwise overlapping polygon entries where IoU >= iou_threshold."""
    overlaps: List[Dict[str, Any]] = []
    n = len(labeled_polygons)
    for i in range(n):
        id_a, poly_a = labeled_polygons[i]
        for j in range(i + 1, n):
            id_b, poly_b = labeled_polygons[j]
            iou = compute_polygon_iou(poly_a, poly_b)
            if iou >= iou_threshold:
                overlaps.append({
                    "bay_a": id_a,
                    "bay_b": id_b,
                    "iou": iou,
                })
    return overlaps


class MultiFrameSlotMatcher:
    def __init__(
        self,
        confirmation_threshold: int = 3,
        min_overlap_ratio: float = 0.30,
        min_confidence: float = 0.35,
        unknown_threshold: Optional[int] = None,
        expected_frame_size: Optional[Tuple[int, int]] = None,
        allow_proportional_frame_scaling: bool = True,
        use_tracked_association: bool = False,
        require_stationary_for_entry: bool = True,
        min_footprint_overlap: float = 0.18,
    ):
        self.confirmation_threshold = confirmation_threshold
        self.min_overlap_ratio = min_overlap_ratio
        self.min_confidence = min_confidence
        self.unknown_threshold = unknown_threshold
        self.expected_frame_size = expected_frame_size
        self.allow_proportional_frame_scaling = allow_proportional_frame_scaling
        self.use_tracked_association = use_tracked_association
        self.require_stationary_for_entry = require_stationary_for_entry
        self.min_footprint_overlap = float(min_footprint_overlap)

        # State tracking: {slot_code: {"history": [bool, ...], "current_state": "AVAILABLE", ...}}
        self.slot_states: Dict[str, Dict[str, Any]] = {}
        self.last_associations: Dict[str, List[Dict[str, Any]]] = {}
        self.last_enriched_detections: List[Dict[str, Any]] = []

    def reset_states(self) -> None:
        self.slot_states.clear()
        self.last_associations.clear()
        self.last_enriched_detections.clear()

    def register_slot(self, slot_code: str, initial_state: str = "AVAILABLE"):
        if slot_code not in self.slot_states:
            self.slot_states[slot_code] = {
                "history": [],
                "current_state": initial_state,
                "confidence": 1.0,
                "track_id": None,
                "uncertain_streak": 0,
                "last_uncertainty_reason": None,
                "has_reliable_observation": False,
            }

    @staticmethod
    def _is_detection_reliable(det: Dict[str, Any], min_confidence: float) -> bool:
        if det.get("reliable") is False or det.get("is_uncertain") is True:
            return False
        if det.get("detection_source") == "OPENCV_CONTOUR_FALLBACK":
            return False
        conf_val = is_valid_finite_confidence(det.get("confidence"))
        if conf_val is None:
            return False
        min_conf_val = is_valid_finite_confidence(min_confidence)
        if min_conf_val is None:
            return False
        return conf_val >= min_conf_val

    @staticmethod
    def _extract_finite_box(box: Any) -> Optional[Tuple[float, float, float, float]]:
        if not isinstance(box, (list, tuple)) or len(box) != 4:
            return None
        coords = []
        for coord in box:
            if isinstance(coord, bool):
                return None
            try:
                val = float(coord)
            except (TypeError, ValueError):
                return None
            if not math.isfinite(val):
                return None
            coords.append(val)
        return (coords[0], coords[1], coords[2], coords[3])

    @staticmethod
    def _partition_boxes(
        detections: Optional[List[Dict[str, Any]]],
        min_confidence: float,
    ) -> Tuple[List[Tuple[float, float, float, float, float, str]], List[Tuple[float, float, float, float, Optional[float], str]]]:
        reliable_boxes = []
        uncertain_boxes = []
        for d in detections or []:
            if not isinstance(d, dict):
                continue
            box_coords = MultiFrameSlotMatcher._extract_finite_box(d.get("box"))
            if box_coords is None:
                uncertain_boxes.append((0.0, 0.0, 0.0, 0.0, None, d.get("class", "unknown")))
                continue
            conf = d.get("confidence")
            v_class = d.get("class", "car")
            if MultiFrameSlotMatcher._is_detection_reliable(d, min_confidence):
                reliable_boxes.append((*box_coords, float(conf), v_class))
            else:
                uncertain_boxes.append((*box_coords, conf, v_class))
        return reliable_boxes, uncertain_boxes

    @staticmethod
    def _box_matches_polygon_roi(
        box_coords: Tuple[float, float, float, float],
        pixel_poly: np.ndarray,
        poly_roi_mask: np.ndarray,
        poly_bbox: Tuple[int, int, int, int],
        poly_area: float,
        frame_h: int,
        frame_w: int,
        min_overlap_ratio: float,
    ) -> bool:
        bx1, by1, bx2, by2 = box_coords
        if bx2 <= bx1 or by2 <= by1:
            return False
        pbx1, pby1, pbx2, pby2 = poly_bbox
        ix1 = max(pbx1, max(0, int(bx1)))
        iy1 = max(pby1, max(0, int(by1)))
        ix2 = min(pbx2, min(frame_w, int(bx2)))
        iy2 = min(pby2, min(frame_h, int(by2)))
        if ix2 <= ix1 or iy2 <= iy1:
            return False
        cx = (bx1 + bx2) / 2.0
        cy = (by1 + by2) / 2.0
        center_inside = cv2.pointPolygonTest(pixel_poly, (cx, cy), False) >= 0
        inter_px = int(np.count_nonzero(poly_roi_mask[iy1 - pby1:iy2 - pby1, ix1 - pbx1:ix2 - pbx1]))
        overlap_ratio = inter_px / poly_area
        return (center_inside and overlap_ratio >= 0.20) or (overlap_ratio >= min_overlap_ratio)

    @staticmethod
    def _box_matches_polygon(
        box_coords: Tuple[float, float, float, float],
        pixel_poly: np.ndarray,
        poly_mask: np.ndarray,
        poly_area: float,
        frame_h: int,
        frame_w: int,
        min_overlap_ratio: float,
    ) -> bool:
        bx1, by1, bx2, by2 = box_coords
        if bx2 <= bx1 or by2 <= by1:
            return False
        cx = (bx1 + bx2) / 2.0
        cy = (by1 + by2) / 2.0
        center_inside = cv2.pointPolygonTest(pixel_poly, (cx, cy), False) >= 0

        box_mask = np.zeros((frame_h, frame_w), dtype=np.uint8)
        cv2.rectangle(box_mask, (int(bx1), int(by1)), (int(bx2), int(by2)), 255, -1)
        intersection = cv2.bitwise_and(poly_mask, box_mask)
        overlap_ratio = cv2.countNonZero(intersection) / poly_area
        return (center_inside and overlap_ratio >= 0.20) or (overlap_ratio >= min_overlap_ratio)

    def _record_uncertainty(
        self,
        slot_code: str,
        reason: str,
        events: List[Dict[str, Any]],
        *,
        mapping: Optional[Dict[str, Any]] = None,
    ) -> None:
        state = self.slot_states[slot_code]
        state["uncertain_streak"] += 1
        state["last_uncertainty_reason"] = reason
        if (
            self.unknown_threshold is not None
            and state["uncertain_streak"] >= self.unknown_threshold
            and state["current_state"] != "UNKNOWN"
        ):
            previous_state = state["current_state"]
            state["current_state"] = "UNKNOWN"
            state["confidence"] = 0.0
            state["history"] = []
            ev = {
                "slot_code": slot_code,
                "occupancy_state": "UNKNOWN",
                "confidence": 0.0,
                "vehicle_class": "none",
                "previous_state": previous_state,
                "reason": reason,
            }
            if mapping:
                for key in ("slot_id", "mall_id", "floor_id", "camera_id", "camera_code"):
                    if mapping.get(key) is not None:
                        ev[key] = mapping[key]
            events.append(ev)

    def match_frame(
        self,
        frame_shape: Tuple[int, ...],
        slot_mappings: List[Dict[str, Any]],
        detections: Optional[List[Dict[str, Any]]] = None,
        *,
        detection_result: Optional[DetectionResult] = None,
        foreground_mask: Optional[np.ndarray] = None,
    ) -> List[Dict[str, Any]]:
        """
        Matches verified vehicle detections with configured parking slot polygons.
        - Validates active frame dimensions and polygon geometry before matching.
        - Recovers typed DetectionResult metadata carried on DetectionList outputs from detect_vehicles().
        - Never assumes an ordinary untagged empty list [] represents a verified empty scene.
        - Never promotes unverified OpenCV contour, non-finite, out-of-range, or low-confidence boxes into OCCUPIED.
        - Never interprets DETECTOR_FAILURE / INVALID_FRAME / UNCERTAIN / mapping mismatch as AVAILABLE.
        """
        events: List[Dict[str, Any]] = []
        self.last_associations = {}
        self.last_enriched_detections = []
        if not slot_mappings:
            return events

        dims_ok, dims_reason = validate_frame_dimensions(
            frame_shape,
            expected_frame_size=self.expected_frame_size,
            allow_proportional_frame_scaling=self.allow_proportional_frame_scaling,
        )
        if not dims_ok:
            for mapping in slot_mappings:
                slot_code = mapping["slot_code"]
                self.register_slot(slot_code)
                self._record_uncertainty(slot_code, dims_reason or "INVALID_FRAME_DIMENSIONS", events, mapping=mapping)
            return events

        h, w = int(frame_shape[0]), int(frame_shape[1])

        resolved_result = detection_result
        if resolved_result is None and isinstance(detections, DetectionList):
            resolved_result = detections.detection_result

        if resolved_result is not None:
            if resolved_result.status in UNCERTAIN_DETECTOR_STATUSES:
                unc_reason = resolved_result.reason or resolved_result.status
                for mapping in slot_mappings:
                    slot_code = mapping["slot_code"]
                    self.register_slot(slot_code)
                    self._record_uncertainty(slot_code, unc_reason, events, mapping=mapping)
                return events
            effective_detections = resolved_result.detections
            uncertain_candidates = resolved_result.uncertain_detections
            frame_has_reliable_observation = resolved_result.status in (STATUS_RELIABLE_DETECTIONS, STATUS_NO_VEHICLES)
        else:
            if detections is None:
                for mapping in slot_mappings:
                    slot_code = mapping["slot_code"]
                    self.register_slot(slot_code)
                    self._record_uncertainty(slot_code, "MISSING_DETECTIONS", events, mapping=mapping)
                return events
            if len(detections) == 0:
                for mapping in slot_mappings:
                    slot_code = mapping["slot_code"]
                    self.register_slot(slot_code)
                    self._record_uncertainty(slot_code, "UNTAGGED_EMPTY_DETECTIONS", events, mapping=mapping)
                return events
            effective_detections = detections
            uncertain_candidates = []
            frame_has_reliable_observation = True

        reliable_boxes, list_uncertain_boxes = self._partition_boxes(effective_detections, self.min_confidence)
        _, extra_uncertain_boxes = self._partition_boxes(uncertain_candidates, self.min_confidence)
        uncertain_boxes = list_uncertain_boxes + extra_uncertain_boxes

        if not frame_has_reliable_observation or (not reliable_boxes and uncertain_boxes):
            # Preserve already-OCCUPIED bays only when every uncertain candidate is a ByteTrack
            # confirmed stationary Stage-2 recovery matching an existing occupied bay.
            recovered_confirmed = [
                d for d in uncertain_candidates
                if d.get("track_confirmed") and d.get("track_recovered")
                and str(d.get("motion_state") or "STATIONARY").upper() != "MOVING"
            ]
            can_hold_recovered = (
                frame_has_reliable_observation
                and self.use_tracked_association
                and len(uncertain_candidates) > 0
                and len(recovered_confirmed) == len(uncertain_candidates)
            )
            if not can_hold_recovered:
                for mapping in slot_mappings:
                    slot_code = mapping["slot_code"]
                    self.register_slot(slot_code)
                    self._record_uncertainty(slot_code, "UNCERTAIN_DETECTION_ONLY", events, mapping=mapping)
                return events

        tracked_associations: Dict[str, List[Dict[str, Any]]] = {}
        recovered_associations: Dict[str, List[Dict[str, Any]]] = {}
        recovered_claimed_tids: set = set()
        if self.use_tracked_association:
            tracked_associations, enriched_dets = associate_vehicles_to_slots(
                (h, w),
                slot_mappings,
                effective_detections,
                min_confidence=self.min_confidence,
                min_footprint_overlap=self.min_footprint_overlap,
                foreground_mask=foreground_mask,
                expected_frame_size=self.expected_frame_size,
                allow_proportional_frame_scaling=self.allow_proportional_frame_scaling,
            )
            self.last_associations = tracked_associations
            self.last_enriched_detections = enriched_dets

            recovered_candidates = [
                dict(d, reliable=True, is_uncertain=False)
                for d in uncertain_candidates
                if d.get("track_confirmed")
                and d.get("track_recovered")
                and str(d.get("motion_state") or "STATIONARY").upper() != "MOVING"
            ]
            if recovered_candidates:
                recovered_associations, _ = associate_vehicles_to_slots(
                    (h, w),
                    slot_mappings,
                    recovered_candidates,
                    min_confidence=0.0,
                    min_footprint_overlap=self.min_footprint_overlap,
                    foreground_mask=foreground_mask,
                    expected_frame_size=self.expected_frame_size,
                    allow_proportional_frame_scaling=self.allow_proportional_frame_scaling,
                )
                for sc, rlist in recovered_associations.items():
                    if self.slot_states.get(sc, {}).get("current_state") == "OCCUPIED":
                        for rd in rlist:
                            if rd.get("track_id") is not None:
                                recovered_claimed_tids.add(rd.get("track_id"))

        # Filter out Stage-2 recovered confirmed detections already claimed by an OCCUPIED slot
        filtered_uncertain_candidates = [
            d for d in uncertain_candidates
            if not (d.get("track_id") in recovered_claimed_tids and recovered_claimed_tids)
        ]
        _, filtered_extra_uncertain_boxes = self._partition_boxes(filtered_uncertain_candidates, self.min_confidence)
        filtered_uncertain_boxes = list_uncertain_boxes + filtered_extra_uncertain_boxes

        compiled_slots = _get_compiled_slot_geometries(
            slot_mappings,
            h,
            w,
            expected_frame_size=self.expected_frame_size,
            allow_proportional_frame_scaling=self.allow_proportional_frame_scaling,
        )
        geom_by_slot = compiled_slots["by_slot"]
        invalid_reasons = compiled_slots["invalid_reasons"]

        for mapping in slot_mappings:
            slot_code = mapping["slot_code"]
            self.register_slot(slot_code)

            g_entry = geom_by_slot.get(slot_code)
            if g_entry is None:
                self._record_uncertainty(
                    slot_code,
                    invalid_reasons.get(slot_code, "INVALID_MAPPING_POLYGON"),
                    events,
                    mapping=mapping,
                )
                continue

            pixel_poly = g_entry["px_poly"]
            poly_area = g_entry["p_area"]
            pbx1, pby1, pbx2, pby2 = g_entry["bbox"]
            poly_roi_mask = g_entry["roi_mask"]

            state = self.slot_states[slot_code]
            current_state = state["current_state"]

            is_occupied_this_frame = False
            best_confidence = 0.0
            vehicle_class = "car"
            assoc_track_id: Optional[int] = None

            if self.use_tracked_association:
                matched_dets = tracked_associations.get(slot_code, [])
                if matched_dets:
                    top_det = max(matched_dets, key=lambda d: float(d.get("association_score", 0.0)))
                    motion = str(top_det.get("motion_state") or "STATIONARY").upper()
                    # A moving vehicle passing through/turning does not trigger OCCUPIED entry;
                    # an already-OCCUPIED bay stays occupied while its vehicle remains grounded inside.
                    if self.require_stationary_for_entry and motion == "MOVING" and current_state != "OCCUPIED":
                        is_occupied_this_frame = False
                    else:
                        is_occupied_this_frame = True
                        best_confidence = max(float(d.get("confidence") or 0.0) for d in matched_dets)
                        vehicle_class = str(top_det.get("class") or "car")
                        assoc_track_id = top_det.get("track_id")
                elif current_state == "OCCUPIED":
                    rec_dets = recovered_associations.get(slot_code, [])
                    if rec_dets:
                        top_rec = max(rec_dets, key=lambda d: float(d.get("association_score", 0.0)))
                        is_occupied_this_frame = True
                        best_confidence = max(float(top_rec.get("confidence") or 0.0), float(state.get("confidence") or 0.0) * 0.85)
                        vehicle_class = str(top_rec.get("class") or "car")
                        assoc_track_id = top_rec.get("track_id")
                if assoc_track_id is not None:
                    state["track_id"] = assoc_track_id
            else:
                for (bx1, by1, bx2, by2, conf, v_class) in reliable_boxes:
                    if self._box_matches_polygon_roi(
                        (bx1, by1, bx2, by2), pixel_poly, poly_roi_mask, (pbx1, pby1, pbx2, pby2), poly_area, h, w, self.min_overlap_ratio
                    ):
                        is_occupied_this_frame = True
                        best_confidence = max(best_confidence, conf)
                        vehicle_class = v_class
                        break

            if not is_occupied_this_frame and not (self.use_tracked_association and tracked_associations.get(slot_code)):
                slot_has_uncertain = any(
                    self._box_matches_polygon_roi(
                        (bx1, by1, bx2, by2), pixel_poly, poly_roi_mask, (pbx1, pby1, pbx2, pby2), poly_area, h, w, self.min_overlap_ratio
                    )
                    for (bx1, by1, bx2, by2, _, _) in filtered_uncertain_boxes
                )
                if slot_has_uncertain or (filtered_uncertain_boxes and not reliable_boxes):
                    self._record_uncertainty(slot_code, "AMBIGUOUS_SLOT_EVIDENCE", events, mapping=mapping)
                    continue

            state["uncertain_streak"] = 0
            state["last_uncertainty_reason"] = None
            state["has_reliable_observation"] = True

            history = state["history"]
            history.append(is_occupied_this_frame)
            if len(history) > self.confirmation_threshold:
                history.pop(0)

            if len(history) >= self.confirmation_threshold:
                if all(history) and current_state != "OCCUPIED":
                    state["current_state"] = "OCCUPIED"
                    state["confidence"] = best_confidence or 0.90
                    ev = {
                        "slot_code": slot_code,
                        "occupancy_state": "OCCUPIED",
                        "confidence": best_confidence or 0.90,
                        "vehicle_class": vehicle_class,
                        "previous_state": current_state,
                    }
                    if assoc_track_id is not None:
                        ev["track_id"] = assoc_track_id
                    for key in ("slot_id", "mall_id", "floor_id", "camera_id", "camera_code"):
                        if mapping.get(key) is not None:
                            ev[key] = mapping[key]
                    events.append(ev)
                elif not any(history) and current_state != "AVAILABLE":
                    state["current_state"] = "AVAILABLE"
                    state["confidence"] = 1.0
                    ev = {
                        "slot_code": slot_code,
                        "occupancy_state": "AVAILABLE",
                        "confidence": 1.0,
                        "vehicle_class": "none",
                        "previous_state": current_state,
                    }
                    for key in ("slot_id", "mall_id", "floor_id", "camera_id", "camera_code"):
                        if mapping.get(key) is not None:
                            ev[key] = mapping[key]
                    events.append(ev)

        return events
