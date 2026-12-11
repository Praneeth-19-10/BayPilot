"""
Deterministic multi-object vehicle tracker implementing two-stage ByteTrack
data association with Kalman motion prediction and ground-contact kinematics.

Key design properties:
- Purely consumes structured YOLOVehicleDetector outputs (`DetectionResult`
  reliable + low-confidence detections) so both live video runs and offline/mock
  unit tests execute identically without triggering network downloads.
- Uses `lap.lapjv` when installed, with a deterministic pure-NumPy assignment
  fallback so environments without C extensions stay functional.
- Maintains a time-aware lost-track buffer (`track_buffer_seconds`) and stationary
  anchor matching so parked vehicles experiencing brief confidence dips retain
  their persistent tracking ID instead of fragmenting across IDs.
- Emits ground-contact reference coordinates, lower-chassis footprint boxes,
  and smoothed motion states (`INITIALIZING`, `MOVING`, `STATIONARY`) for
  vehicle-to-bay occupancy association.
"""
from __future__ import annotations

import math
from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional, Sequence, Tuple

import cv2
import numpy as np

from ai.detector import (
    DetectionResult,
    STATUS_DETECTOR_FAILURE,
    STATUS_INVALID_FRAME,
    is_valid_finite_confidence,
)


GROUND_CONTACT_Y_FRACTION = 0.80
FOOTPRINT_Y_MIN_FRACTION = 0.62
FOOTPRINT_Y_MAX_FRACTION = 0.94
FOOTPRINT_X_INSET_FRACTION = 0.10


def compute_vehicle_reference_geometry(
    box: Sequence[float],
    frame_w: int,
    frame_h: int,
) -> Dict[str, Any]:
    """Compute road-plane ground-contact point and lower-chassis footprint from a bbox."""
    x1, y1, x2, y2 = float(box[0]), float(box[1]), float(box[2]), float(box[3])
    bw = max(1e-6, x2 - x1)
    bh = max(1e-6, y2 - y1)
    fw = max(1, int(frame_w))
    fh = max(1, int(frame_h))

    gx = (x1 + x2) * 0.5
    gy = y1 + GROUND_CONTACT_Y_FRACTION * bh

    fp_x1 = x1 + FOOTPRINT_X_INSET_FRACTION * bw
    fp_x2 = x2 - FOOTPRINT_X_INSET_FRACTION * bw
    fp_y1 = y1 + FOOTPRINT_Y_MIN_FRACTION * bh
    fp_y2 = y1 + FOOTPRINT_Y_MAX_FRACTION * bh

    # 5-point probe distributed across lower chassis / wheel contact zone
    pts_px = [
        [gx, gy],
        [x1 + 0.30 * bw, y1 + 0.74 * bh],
        [x1 + 0.70 * bw, y1 + 0.74 * bh],
        [x1 + 0.32 * bw, y1 + 0.88 * bh],
        [x1 + 0.68 * bw, y1 + 0.88 * bh],
    ]
    pts_norm = [[round(px / fw, 4), round(py / fh, 4)] for px, py in pts_px]

    return {
        "ground_contact": [round(gx, 2), round(gy, 2)],
        "ground_contact_norm": [round(gx / fw, 4), round(gy / fh, 4)],
        "footprint_box": [round(fp_x1, 2), round(fp_y1, 2), round(fp_x2, 2), round(fp_y2, 2)],
        "footprint_norm_box": [
            round(fp_x1 / fw, 4),
            round(fp_y1 / fh, 4),
            round(fp_x2 / fw, 4),
            round(fp_y2 / fh, 4),
        ],
        "footprint_points_norm": pts_norm,
    }


def _box_iou_xyxy(a: Tuple[float, float, float, float], b: Tuple[float, float, float, float]) -> float:
    ix1 = max(a[0], b[0])
    iy1 = max(a[1], b[1])
    ix2 = min(a[2], b[2])
    iy2 = min(a[3], b[3])
    iw = max(0.0, ix2 - ix1)
    ih = max(0.0, iy2 - iy1)
    inter = iw * ih
    if inter <= 0.0:
        return 0.0
    area_a = max(0.0, a[2] - a[0]) * max(0.0, a[3] - a[1])
    area_b = max(0.0, b[2] - b[0]) * max(0.0, b[3] - b[1])
    union = area_a + area_b - inter
    return inter / union if union > 0.0 else 0.0


def _solve_linear_assignment(
    cost_matrix: np.ndarray,
    cost_limit: float,
) -> Tuple[List[Tuple[int, int]], List[int], List[int]]:
    """
    Minimum-cost bipartite matching under `cost_limit`.
    Uses `lap.lapjv` if installed; otherwise uses deterministic exact greedy fallback.
    """
    n_rows, n_cols = cost_matrix.shape
    if n_rows == 0 or n_cols == 0:
        return [], list(range(n_rows)), list(range(n_cols))

    matches: List[Tuple[int, int]] = []
    matched_r = set()
    matched_c = set()

    try:
        import lap

        _, x, _ = lap.lapjv(cost_matrix, extend_cost=True, cost_limit=float(cost_limit))
        for r_idx, c_idx in enumerate(x):
            if c_idx >= 0 and cost_matrix[r_idx, c_idx] <= cost_limit:
                matches.append((r_idx, int(c_idx)))
                matched_r.add(r_idx)
                matched_c.add(int(c_idx))
    except Exception:
        # Deterministic sorted-edge greedy assignment fallback when lap is absent
        pairs = []
        for r_idx in range(n_rows):
            for c_idx in range(n_cols):
                c = float(cost_matrix[r_idx, c_idx])
                if c <= cost_limit:
                    pairs.append((c, r_idx, c_idx))
        pairs.sort(key=lambda item: (item[0], item[1], item[2]))
        for _, r_idx, c_idx in pairs:
            if r_idx not in matched_r and c_idx not in matched_c:
                matches.append((r_idx, c_idx))
                matched_r.add(r_idx)
                matched_c.add(c_idx)

    unmatched_rows = [r for r in range(n_rows) if r not in matched_r]
    unmatched_cols = [c for c in range(n_cols) if c not in matched_c]
    return matches, unmatched_rows, unmatched_cols


@dataclass
class _TrackState:
    track_id: int
    norm_box: Tuple[float, float, float, float]
    confidence: float
    vehicle_class: str
    first_seen_frame: int
    first_seen_timestamp: float
    last_seen_frame: int
    last_seen_timestamp: float
    hits: int = 1
    reliable_hits: int = 0
    lost_frames: int = 0
    confirmed: bool = False
    is_active_this_frame: bool = True
    last_detection_reliable: bool = True
    class_counts: Dict[str, int] = field(default_factory=dict)
    history: List[Tuple[float, float, float, Tuple[float, float, float, float]]] = field(default_factory=list)
    kf: Any = None
    speed_norm_per_sec: float = 0.0
    displacement_window_norm: float = 0.0
    motion_state: str = "INITIALIZING"
    predicted_norm_box: Tuple[float, float, float, float] = (0.0, 0.0, 0.0, 0.0)

    def __post_init__(self) -> None:
        self.class_counts[self.vehicle_class] = self.class_counts.get(self.vehicle_class, 0) + 1
        cx = (self.norm_box[0] + self.norm_box[2]) * 0.5
        cy = (self.norm_box[1] + self.norm_box[3]) * 0.5
        bw = max(1e-4, self.norm_box[2] - self.norm_box[0])
        bh = max(1e-4, self.norm_box[3] - self.norm_box[1])

        # Constant-velocity 2D Kalman filter over normalized (cx, cy, w, h, vx, vy, vw, vh)
        kf = cv2.KalmanFilter(8, 4)
        kf.transitionMatrix = np.eye(8, dtype=np.float32)
        kf.measurementMatrix = np.zeros((4, 8), dtype=np.float32)
        for i in range(4):
            kf.measurementMatrix[i, i] = 1.0
        kf.processNoiseCov = np.diag([1e-4, 1e-4, 1e-4, 1e-4, 5e-4, 5e-4, 2e-4, 2e-4]).astype(np.float32)
        kf.measurementNoiseCov = np.diag([2e-4, 2e-4, 4e-4, 4e-4]).astype(np.float32)
        kf.errorCovPost = np.eye(8, dtype=np.float32) * 1e-2
        kf.statePost = np.array([[cx], [cy], [bw], [bh], [0.0], [0.0], [0.0], [0.0]], dtype=np.float32)
        self.kf = kf
        self.predicted_norm_box = self.norm_box

    def predict(self, dt: float) -> Tuple[float, float, float, float]:
        step = max(1.0 / 60.0, min(1.0, float(dt) if dt > 0 else 1.0 / 12.0))
        self.kf.transitionMatrix = np.eye(8, dtype=np.float32)
        for i in range(4):
            self.kf.transitionMatrix[i, i + 4] = float(step)
        pred = self.kf.predict()
        cx, cy, bw, bh = float(pred[0, 0]), float(pred[1, 0]), max(1e-4, float(pred[2, 0])), max(1e-4, float(pred[3, 0]))
        x1 = max(0.0, min(1.0, cx - bw * 0.5))
        y1 = max(0.0, min(1.0, cy - bh * 0.5))
        x2 = max(x1 + 1e-4, min(1.0, cx + bw * 0.5))
        y2 = max(y1 + 1e-4, min(1.0, cy + bh * 0.5))
        self.predicted_norm_box = (x1, y1, x2, y2)
        return self.predicted_norm_box

    def update(
        self,
        *,
        norm_box: Tuple[float, float, float, float],
        confidence: float,
        vehicle_class: str,
        frame_index: int,
        timestamp_seconds: float,
        reliable: bool,
        min_hits_to_confirm: int,
        motion_window_seconds: float,
        moving_speed_threshold: float,
        stationary_radius_norm: float,
    ) -> None:
        self.norm_box = norm_box
        self.confidence = confidence
        self.class_counts[vehicle_class] = self.class_counts.get(vehicle_class, 0) + (2 if reliable else 1)
        # Majority-voted dominant class prevents 1-frame car/truck label flip
        self.vehicle_class = max(self.class_counts.items(), key=lambda kv: (kv[1], kv[0]))[0]

        cx = (norm_box[0] + norm_box[2]) * 0.5
        cy = (norm_box[1] + norm_box[3]) * 0.5
        bw = max(1e-4, norm_box[2] - norm_box[0])
        bh = max(1e-4, norm_box[3] - norm_box[1])
        meas = np.array([[cx], [cy], [bw], [bh]], dtype=np.float32)
        self.kf.correct(meas)

        gx = cx
        gy = norm_box[1] + GROUND_CONTACT_Y_FRACTION * bh
        self.history.append((float(timestamp_seconds), gx, gy, norm_box))
        # Prune history outside rolling motion window (keeping at least 2 points)
        cutoff = float(timestamp_seconds) - max(0.3, float(motion_window_seconds))
        while len(self.history) > 2 and self.history[0][0] < cutoff:
            self.history.pop(0)

        self.hits += 1
        if reliable:
            self.reliable_hits += 1
        self.lost_frames = 0
        self.last_seen_frame = int(frame_index)
        self.last_seen_timestamp = float(timestamp_seconds)
        self.is_active_this_frame = True
        self.last_detection_reliable = reliable
        if self.reliable_hits >= min_hits_to_confirm or (self.hits >= min_hits_to_confirm and reliable):
            self.confirmed = True

        self._update_kinematics(moving_speed_threshold, stationary_radius_norm)

    def _update_kinematics(self, moving_speed_threshold: float, stationary_radius_norm: float) -> None:
        if len(self.history) < 2:
            self.speed_norm_per_sec = 0.0
            self.displacement_window_norm = 0.0
            self.motion_state = "INITIALIZING"
            return

        t1, gx1, gy1, _ = self.history[-1]
        # Measure recent speed over trailing sub-window (~0.45s) so a decelerating vehicle
        # transitions cleanly from MOVING to STATIONARY as soon as it comes to rest.
        anchor = self.history[0]
        for sample in reversed(self.history[:-1]):
            anchor = sample
            if (t1 - sample[0]) >= 0.30:
                break
        t0, gx0, gy0, _ = anchor
        dt_span = max(1e-3, t1 - t0)
        net_disp = math.hypot(gx1 - gx0, gy1 - gy0)
        recent_pts = [pt for pt in self.history if pt[0] >= t0 - 1e-6]
        xs = [pt[1] for pt in recent_pts]
        ys = [pt[2] for pt in recent_pts]
        span_diag = math.hypot(max(xs) - min(xs), max(ys) - min(ys))

        inst_speed = net_disp / dt_span
        if self.hits <= 2:
            self.speed_norm_per_sec = round(inst_speed, 5)
        else:
            # Bias heavily toward instantaneous speed so stopping isn't delayed by old motion
            self.speed_norm_per_sec = round(0.80 * inst_speed + 0.20 * self.speed_norm_per_sec, 5)
        self.displacement_window_norm = round(max(net_disp, span_diag), 5)

        if self.speed_norm_per_sec > moving_speed_threshold and self.displacement_window_norm > stationary_radius_norm:
            self.motion_state = "MOVING"
        else:
            self.motion_state = "STATIONARY"


class ByteTrackVehicleTracker:
    """
    Two-stage ByteTrack tracker for vehicles (`car`, `motorcycle`, `bus`, `truck`).

    Features:
    - Stage 1 associates reliable high-confidence detections with active + lost tracks.
    - Stage 2 recovers temporarily occluded/dimmed tracks from YOLO low-confidence
      candidates without inflating confidence or marking uncertainty as reliable.
    - Stationary spatial anchor IoU blends with Kalman prediction so stationary parked
      vehicles do not fragment into new IDs across low-FPS or occluded frames.
    """

    def __init__(
        self,
        *,
        high_conf_threshold: float = 0.35,
        low_conf_floor: float = 0.10,
        new_track_thresh: float = 0.30,
        match_iou_threshold: float = 0.25,
        low_match_iou_threshold: float = 0.20,
        track_buffer_seconds: float = 5.0,
        min_track_buffer_frames: int = 8,
        min_hits_to_confirm: int = 2,
        motion_window_seconds: float = 1.0,
        moving_speed_threshold: float = 0.025,
        stationary_radius_norm: float = 0.018,
    ) -> None:
        self.high_conf_threshold = float(high_conf_threshold)
        self.low_conf_floor = float(low_conf_floor)
        self.new_track_thresh = float(new_track_thresh)
        self.match_iou_threshold = float(match_iou_threshold)
        self.low_match_iou_threshold = float(low_match_iou_threshold)
        self.track_buffer_seconds = float(track_buffer_seconds)
        self.min_track_buffer_frames = int(min_track_buffer_frames)
        self.min_hits_to_confirm = int(min_hits_to_confirm)
        self.motion_window_seconds = float(motion_window_seconds)
        self.moving_speed_threshold = float(moving_speed_threshold)
        self.stationary_radius_norm = float(stationary_radius_norm)

        self._next_track_id = 1
        self._tracks: List[_TrackState] = []
        self._completed_tracks: List[_TrackState] = []
        self._last_timestamp: Optional[float] = None
        self.id_switches: int = 0
        self.recovered_tracks_count: int = 0
        self.last_stage2_recovered: int = 0

    def reset(self) -> None:
        self._next_track_id = 1
        self._tracks.clear()
        self._completed_tracks.clear()
        self._last_timestamp = None
        self.id_switches = 0
        self.recovered_tracks_count = 0
        self.last_stage2_recovered = 0

    @staticmethod
    def _extract_norm_box(det: Dict[str, Any], frame_w: int, frame_h: int) -> Optional[Tuple[float, float, float, float]]:
        nbox = det.get("norm_box")
        if isinstance(nbox, (list, tuple)) and len(nbox) == 4:
            try:
                vals = tuple(float(v) for v in nbox)
                if all(math.isfinite(v) for v in vals) and vals[2] > vals[0] and vals[3] > vals[1]:
                    return (
                        max(0.0, min(1.0, vals[0])),
                        max(0.0, min(1.0, vals[1])),
                        max(0.0, min(1.0, vals[2])),
                        max(0.0, min(1.0, vals[3])),
                    )
            except (TypeError, ValueError):
                pass
        box = det.get("box")
        if isinstance(box, (list, tuple)) and len(box) == 4 and frame_w > 0 and frame_h > 0:
            try:
                vals = [float(v) for v in box]
                if all(math.isfinite(v) for v in vals) and vals[2] > vals[0] and vals[3] > vals[1]:
                    return (
                        max(0.0, min(1.0, vals[0] / frame_w)),
                        max(0.0, min(1.0, vals[1] / frame_h)),
                        max(0.0, min(1.0, vals[2] / frame_w)),
                        max(0.0, min(1.0, vals[3] / frame_h)),
                    )
            except (TypeError, ValueError):
                pass
        return None

    @staticmethod
    def _associate_cost(
        track: _TrackState,
        det_box: Tuple[float, float, float, float],
        det_class: Optional[str] = None,
    ) -> float:
        # Blend Kalman predicted box with last observed box so accelerating/turning moving vehicles
        # or temporarily lagged detections still match without spawning duplicate IDs.
        iou_pred = _box_iou_xyxy(track.predicted_norm_box, det_box)
        iou_last = _box_iou_xyxy(track.norm_box, det_box)
        best_iou = max(iou_pred, iou_last * (0.92 if track.motion_state == "MOVING" else 1.0))

        t_w = max(1e-4, track.norm_box[2] - track.norm_box[0])
        t_h = max(1e-4, track.norm_box[3] - track.norm_box[1])
        d_w = max(1e-4, det_box[2] - det_box[0])
        d_h = max(1e-4, det_box[3] - det_box[1])
        t_area = t_w * t_h
        d_area = d_w * d_h
        area_ratio = max(t_area, d_area) / max(1e-8, min(t_area, d_area))

        iou_cost = (1.0 - best_iou) if best_iou > 0.0 else 9.9
        if best_iou >= 0.15 and area_ratio <= 3.5:
            return iou_cost

        # Size-consistent normalized center-distance gate for fast moving / low-FPS / lost tracks
        tx = (track.predicted_norm_box[0] + track.predicted_norm_box[2]) * 0.5
        ty = (track.predicted_norm_box[1] + track.predicted_norm_box[3]) * 0.5
        lx = (track.norm_box[0] + track.norm_box[2]) * 0.5
        ly = (track.norm_box[1] + track.norm_box[3]) * 0.5
        dx = (det_box[0] + det_box[2]) * 0.5
        dy = (det_box[1] + det_box[3]) * 0.5

        mean_diag = 0.5 * (math.hypot(t_w, t_h) + math.hypot(d_w, d_h))
        dist = min(math.hypot(dx - tx, dy - ty), math.hypot(dx - lx, dy - ly))
        max_gate = max(0.055, mean_diag * (1.25 if (track.motion_state == "MOVING" or track.lost_frames > 0) else 0.70))
        same_family = det_class is None or det_class == track.vehicle_class or {det_class, track.vehicle_class}.issubset({"car", "truck", "bus"})
        if same_family and area_ratio <= 2.6 and dist <= max_gate:
            # Map proximity within [0.68, 0.90] so strong IoU overlaps (<0.75) always win first while
            # moving/lost vehicles recover cleanly before spawning redundant new track IDs.
            prox_cost = 0.68 + 0.22 * (dist / max_gate)
            return min(iou_cost, prox_cost)

        return min(iou_cost, 1.0 + dist)

    @staticmethod
    def _compute_cost_matrix_vectorized(
        tracks: List[_TrackState],
        det_items: List[Tuple[Dict[str, Any], Tuple[float, float, float, float], float, str]],
        cost_limit: float,
    ) -> np.ndarray:
        """
        Compute the exact `(len(tracks), len(det_items))` ByteTrack assignment cost matrix
        using vectorized NumPy array operations matching `_associate_cost` identically.
        """
        n_t = len(tracks)
        n_d = len(det_items)
        cost = np.full((n_t, n_d), 9.9, dtype=np.float64)
        if n_t == 0 or n_d == 0:
            return cost

        t_pred = np.array([t.predicted_norm_box for t in tracks], dtype=np.float64)  # (T, 4)
        t_last = np.array([t.norm_box for t in tracks], dtype=np.float64)            # (T, 4)
        d_arr = np.array([item[1] for item in det_items], dtype=np.float64)          # (D, 4)

        def _iou_mat(a: np.ndarray, b: np.ndarray) -> np.ndarray:
            ix1 = np.maximum(a[:, None, 0], b[None, :, 0])
            iy1 = np.maximum(a[:, None, 1], b[None, :, 1])
            ix2 = np.minimum(a[:, None, 2], b[None, :, 2])
            iy2 = np.minimum(a[:, None, 3], b[None, :, 3])
            inter = np.maximum(0.0, ix2 - ix1) * np.maximum(0.0, iy2 - iy1)
            area_a = np.maximum(0.0, a[:, 2] - a[:, 0]) * np.maximum(0.0, a[:, 3] - a[:, 1])
            area_b = np.maximum(0.0, b[:, 2] - b[:, 0]) * np.maximum(0.0, b[:, 3] - b[:, 1])
            union = area_a[:, None] + area_b[None, :] - inter
            return np.where(union > 0.0, inter / np.maximum(1e-12, union), 0.0)

        iou_pred = _iou_mat(t_pred, d_arr)
        iou_last = _iou_mat(t_last, d_arr)
        moving_scale = np.array(
            [0.92 if t.motion_state == "MOVING" else 1.0 for t in tracks], dtype=np.float64
        )[:, None]
        best_iou = np.maximum(iou_pred, iou_last * moving_scale)

        t_w = np.maximum(1e-4, t_last[:, 2] - t_last[:, 0])[:, None]
        t_h = np.maximum(1e-4, t_last[:, 3] - t_last[:, 1])[:, None]
        d_w = np.maximum(1e-4, d_arr[:, 2] - d_arr[:, 0])[None, :]
        d_h = np.maximum(1e-4, d_arr[:, 3] - d_arr[:, 1])[None, :]
        t_area = t_w * t_h
        d_area = d_w * d_h
        area_ratio = np.maximum(t_area, d_area) / np.maximum(1e-8, np.minimum(t_area, d_area))

        iou_cost = np.where(best_iou > 0.0, 1.0 - best_iou, 9.9)
        strong_iou_mask = (best_iou >= 0.15) & (area_ratio <= 3.5)

        tx = ((t_pred[:, 0] + t_pred[:, 2]) * 0.5)[:, None]
        ty = ((t_pred[:, 1] + t_pred[:, 3]) * 0.5)[:, None]
        lx = ((t_last[:, 0] + t_last[:, 2]) * 0.5)[:, None]
        ly = ((t_last[:, 1] + t_last[:, 3]) * 0.5)[:, None]
        dx = ((d_arr[:, 0] + d_arr[:, 2]) * 0.5)[None, :]
        dy = ((d_arr[:, 1] + d_arr[:, 3]) * 0.5)[None, :]

        mean_diag = 0.5 * (np.hypot(t_w, t_h) + np.hypot(d_w, d_h))
        dist = np.minimum(np.hypot(dx - tx, dy - ty), np.hypot(dx - lx, dy - ly))
        gate_mult = np.array(
            [1.25 if (t.motion_state == "MOVING" or t.lost_frames > 0) else 0.70 for t in tracks],
            dtype=np.float64,
        )[:, None]
        max_gate = np.maximum(0.055, mean_diag * gate_mult)

        family_set = {"car", "truck", "bus"}
        same_family = np.zeros((n_t, n_d), dtype=bool)
        for ti, tr in enumerate(tracks):
            tc = tr.vehicle_class
            tc_in_fam = tc in family_set
            for di, (_, _, _, dc) in enumerate(det_items):
                same_family[ti, di] = (dc is None) or (dc == tc) or (tc_in_fam and dc in family_set)

        prox_gate_mask = (~strong_iou_mask) & same_family & (area_ratio <= 2.6) & (dist <= max_gate)
        prox_cost = 0.68 + 0.22 * (dist / np.maximum(1e-9, max_gate))
        raw_cost = np.where(
            strong_iou_mask,
            iou_cost,
            np.where(prox_gate_mask, np.minimum(iou_cost, prox_cost), np.minimum(iou_cost, 1.0 + dist)),
        )
        return np.where(raw_cost <= cost_limit, raw_cost, 9.9)

    def _build_track_record(
        self,
        det: Dict[str, Any],
        track: _TrackState,
        frame_w: int,
        frame_h: int,
        timestamp_seconds: float,
    ) -> Dict[str, Any]:
        nb = track.norm_box
        box_px = [
            round(nb[0] * frame_w, 2),
            round(nb[1] * frame_h, 2),
            round(nb[2] * frame_w, 2),
            round(nb[3] * frame_h, 2),
        ]
        ref_geom = compute_vehicle_reference_geometry(box_px, frame_w, frame_h)
        rec = dict(det)
        rec.update({
            "track_id": track.track_id,
            "track_label": f"T-{track.track_id}",
            "track_confirmed": track.confirmed,
            "track_hits": track.hits,
            "class": track.vehicle_class,
            "video_timestamp_seconds": round(float(timestamp_seconds), 4),
            "norm_box": [round(v, 4) for v in nb],
            "box": box_px,
            "speed_norm_per_sec": track.speed_norm_per_sec,
            "displacement_window_norm": track.displacement_window_norm,
            "motion_state": track.motion_state,
            **ref_geom,
        })
        return rec

    def update(
        self,
        *,
        frame_index: int,
        timestamp_seconds: float,
        frame_shape: Tuple[int, ...],
        detection_result: DetectionResult,
    ) -> Dict[str, Any]:
        """
        Advance tracker state by one frame and return enriched tracked detections.
        On `STATUS_INVALID_FRAME` or `STATUS_DETECTOR_FAILURE`, predicts tracks forward
        without emitting false detections or polluting track confirmations.
        """
        h = int(frame_shape[0]) if len(frame_shape) >= 2 else 0
        w = int(frame_shape[1]) if len(frame_shape) >= 2 else 0
        ts = float(timestamp_seconds)
        dt = (ts - self._last_timestamp) if self._last_timestamp is not None else 0.0
        self._last_timestamp = ts

        for tr in self._tracks:
            tr.is_active_this_frame = False
            tr.predict(dt)

        if detection_result.status in (STATUS_INVALID_FRAME, STATUS_DETECTOR_FAILURE) or h <= 0 or w <= 0:
            self._retire_expired_tracks(frame_index, ts)
            lost_cnt = len([t for t in self._tracks if t.lost_frames > 0])
            return {
                "tracked_detections": [],
                "tracked_uncertain": [],
                "active_track_count": len([t for t in self._tracks if t.lost_frames == 0]),
                "lost_track_count": lost_cnt,
                "recovered_tracks_count": self.recovered_tracks_count,
                "tracker_status": "DEGRADED",
                "confirmed_unique_tracks": self.unique_confirmed_track_count,
            }

        high_items: List[Tuple[Dict[str, Any], Tuple[float, float, float, float], float, str]] = []
        for d in detection_result.detections:
            nb = self._extract_norm_box(d, w, h)
            conf = is_valid_finite_confidence(d.get("confidence"))
            if nb is None or conf is None or d.get("detection_source") == "OPENCV_CONTOUR_FALLBACK":
                continue
            high_items.append((d, nb, conf, str(d.get("class") or "car")))

        low_items: List[Tuple[Dict[str, Any], Tuple[float, float, float, float], float, str]] = []
        for d in detection_result.uncertain_detections:
            if d.get("detection_source") == "OPENCV_CONTOUR_FALLBACK":
                continue
            nb = self._extract_norm_box(d, w, h)
            conf = is_valid_finite_confidence(d.get("confidence"))
            if nb is None or conf is None or conf < self.low_conf_floor:
                continue
            low_items.append((d, nb, conf, str(d.get("class") or "car")))

        # Stage 1: Match active/lost tracks against high-confidence reliable detections
        matched_tracks_idx = set()
        tracked_detections: List[Dict[str, Any]] = []
        unmatched_high_idx = list(range(len(high_items)))
        stage1_limit = max(0.90, 1.0 - self.match_iou_threshold)

        if self._tracks and high_items:
            cost1 = self._compute_cost_matrix_vectorized(self._tracks, high_items, stage1_limit)
            matches1, unmatched_tracks1, unmatched_high_idx = _solve_linear_assignment(
                cost1, cost_limit=stage1_limit + 1e-6
            )
            for ti, di in matches1:
                tr = self._tracks[ti]
                orig_d, nb, conf, vcls = high_items[di]
                if tr.lost_frames > 0:
                    self.recovered_tracks_count += 1
                tr.update(
                    norm_box=nb,
                    confidence=conf,
                    vehicle_class=vcls,
                    frame_index=frame_index,
                    timestamp_seconds=ts,
                    reliable=True,
                    min_hits_to_confirm=self.min_hits_to_confirm,
                    motion_window_seconds=self.motion_window_seconds,
                    moving_speed_threshold=self.moving_speed_threshold,
                    stationary_radius_norm=self.stationary_radius_norm,
                )
                matched_tracks_idx.add(ti)
                tracked_detections.append(self._build_track_record(orig_d, tr, w, h, ts))
        else:
            unmatched_tracks1 = list(range(len(self._tracks)))

        # Stage 2 (ByteTrack): Match remaining tracks against low-confidence detections
        tracked_uncertain: List[Dict[str, Any]] = []
        self.last_stage2_recovered = 0
        stage2_limit = max(0.90, 1.0 - self.low_match_iou_threshold)
        if unmatched_tracks1 and low_items:
            unmatched_tr_objs = [self._tracks[ti] for ti in unmatched_tracks1]
            cost2 = self._compute_cost_matrix_vectorized(unmatched_tr_objs, low_items, stage2_limit)
            matches2, still_unmatched_u, _ = _solve_linear_assignment(
                cost2, cost_limit=stage2_limit + 1e-6
            )
            still_unmatched = [unmatched_tracks1[ui] for ui in still_unmatched_u]
            for ui, li in matches2:
                ti = unmatched_tracks1[ui]
                tr = self._tracks[ti]
                orig_d, nb, conf, vcls = low_items[li]
                if tr.lost_frames > 0:
                    self.recovered_tracks_count += 1
                self.last_stage2_recovered += 1
                tr.update(
                    norm_box=nb,
                    confidence=conf,
                    vehicle_class=vcls,
                    frame_index=frame_index,
                    timestamp_seconds=ts,
                    reliable=False,
                    min_hits_to_confirm=self.min_hits_to_confirm,
                    motion_window_seconds=self.motion_window_seconds,
                    moving_speed_threshold=self.moving_speed_threshold,
                    stationary_radius_norm=self.stationary_radius_norm,
                )
                matched_tracks_idx.add(ti)
                rec = self._build_track_record(orig_d, tr, w, h, ts)
                rec["track_recovered"] = True
                tracked_uncertain.append(rec)
        else:
            still_unmatched = unmatched_tracks1

        for ti in still_unmatched:
            self._tracks[ti].lost_frames += 1

        # Initialize new tracks for remaining high-confidence detections
        for di in unmatched_high_idx:
            orig_d, nb, conf, vcls = high_items[di]
            if conf < self.new_track_thresh:
                continue
            new_tr = _TrackState(
                track_id=self._next_track_id,
                norm_box=nb,
                confidence=conf,
                vehicle_class=vcls,
                first_seen_frame=frame_index,
                first_seen_timestamp=ts,
                last_seen_frame=frame_index,
                last_seen_timestamp=ts,
                hits=1,
                reliable_hits=1,
                lost_frames=0,
                confirmed=(self.min_hits_to_confirm <= 1),
                is_active_this_frame=True,
                last_detection_reliable=True,
            )
            self._next_track_id += 1
            self._tracks.append(new_tr)
            tracked_detections.append(self._build_track_record(orig_d, new_tr, w, h, ts))

        self._retire_expired_tracks(frame_index, ts)

        active_cnt = len([t for t in self._tracks if t.lost_frames == 0])
        lost_cnt = len([t for t in self._tracks if t.lost_frames > 0])
        tracker_status = (
            "RECOVERING"
            if (lost_cnt > 0 or self.last_stage2_recovered > 0)
            else ("TRACKING" if active_cnt > 0 else "IDLE")
        )

        return {
            "tracked_detections": tracked_detections,
            "tracked_uncertain": tracked_uncertain,
            "active_track_count": active_cnt,
            "lost_track_count": lost_cnt,
            "recovered_tracks_count": self.recovered_tracks_count,
            "tracker_status": tracker_status,
            "confirmed_unique_tracks": self.unique_confirmed_track_count,
        }

    def _retire_expired_tracks(self, frame_index: int, ts: float) -> None:
        keep: List[_TrackState] = []
        for tr in self._tracks:
            age_sec = ts - tr.last_seen_timestamp
            if tr.lost_frames == 0 or (age_sec <= self.track_buffer_seconds and tr.lost_frames <= max(self.min_track_buffer_frames, 30)):
                keep.append(tr)
            else:
                self._completed_tracks.append(tr)
        self._tracks = keep

    @property
    def unique_confirmed_track_count(self) -> int:
        all_t = self._completed_tracks + self._tracks
        return sum(1 for t in all_t if t.confirmed)

    def summarize_tracks(self) -> Dict[str, Any]:
        """Return unique vehicle track summary without double-counting frames."""
        all_t = sorted(self._completed_tracks + self._tracks, key=lambda t: t.track_id)
        confirmed = [t for t in all_t if t.confirmed]
        return {
            "tracker_algorithm": "BYTETRACK_KALMAN_2STAGE",
            "total_tracks_created": len(all_t),
            "unique_confirmed_vehicles": len(confirmed),
            "id_switches": self.id_switches,
            "recovered_tracks_count": self.recovered_tracks_count,
            "tracks": [
                {
                    "track_id": t.track_id,
                    "track_label": f"T-{t.track_id}",
                    "vehicle_class": t.vehicle_class,
                    "confirmed": t.confirmed,
                    "hits": t.hits,
                    "reliable_hits": t.reliable_hits,
                    "first_seen_frame": t.first_seen_frame,
                    "first_seen_timestamp": round(t.first_seen_timestamp, 3),
                    "last_seen_frame": t.last_seen_frame,
                    "last_seen_timestamp": round(t.last_seen_timestamp, 3),
                    "final_motion_state": t.motion_state,
                    "final_speed_norm_per_sec": t.speed_norm_per_sec,
                }
                for t in confirmed
            ],
        }
