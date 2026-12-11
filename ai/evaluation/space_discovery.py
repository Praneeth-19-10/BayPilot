"""
Offline AI-assisted parking-space boundary discovery prototype for BayPilot.

Identifies candidate parking-bay quadrilaterals strictly from physical painted
parking-line geometry and multi-frame temporal pixel consistency using OpenCV
and NumPy. Never uses YOLO vehicle bounding boxes, never infers parking spaces
from vehicle absence alone, and never touches production database tables or
live cameras.

Outputs candidate spaces classified as PROPOSED, NEEDS_REVIEW, or REJECTED
under temporary IDs (CANDIDATE-001, CANDIDATE-002, ...).
"""
from __future__ import annotations

import copy
import hashlib
import json
import math
import os
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional, Sequence, Tuple

import cv2
import numpy as np

from ai.evaluation.video_replay import VideoReplayer, probe_video
from ai.polygon_matcher import validate_polygon_coordinates


STATUS_PROPOSED = "PROPOSED"
STATUS_NEEDS_REVIEW = "NEEDS_REVIEW"
STATUS_REJECTED = "REJECTED"

VISIBILITY_CLEAR = "CLEAR"
VISIBILITY_PARTIAL = "PARTIALLY_OCCLUDED"
VISIBILITY_LOW_CONTRAST = "LOW_CONTRAST"

QUALITY_STRONG = "STRONG"
QUALITY_MODERATE = "MODERATE"
QUALITY_INCOMPLETE = "INCOMPLETE"
QUALITY_AMBIGUOUS = "AMBIGUOUS"

SCORE_METHOD_DESCRIPTION = (
    "Heuristic geometric boundary score (NOT a calibrated probability): "
    "0.40 * mean_rail_line_support + 0.25 * temporal_stability + "
    "0.20 * pitch_and_angle_consistency + 0.15 * visibility_clarity"
)


@dataclass
class LineSegment:
    """Extracted linear pavement marking segment."""
    x1: float
    y1: float
    x2: float
    y2: float
    length: float
    angle_deg: float        # [0, 180)
    temporal_support: float # [0, 1] fraction of sampled frames supporting this segment
    kind: str = "diagonal"  # "diagonal" | "spine"
    group_id: Optional[str] = None

    def to_dict(self) -> Dict[str, Any]:
        return {
            "x1": round(self.x1, 2),
            "y1": round(self.y1, 2),
            "x2": round(self.x2, 2),
            "y2": round(self.y2, 2),
            "length": round(self.length, 2),
            "angle_deg": round(self.angle_deg, 2),
            "temporal_support": round(self.temporal_support, 3),
            "kind": self.kind,
            "group_id": self.group_id,
        }


@dataclass
class SpaceCandidate:
    """Discovered parking-bay boundary candidate."""
    candidate_id: str
    row_id: str
    polygon_norm: List[List[float]]
    polygon_px: List[List[int]]
    area_px: float
    area_norm: float
    geometry_valid: bool
    geometry_reason: Optional[str]
    visibility: str
    boundary_quality: str
    evidence_timestamps: List[float]
    proposal_score: float
    score_method: str
    status: str  # PROPOSED | NEEDS_REVIEW | REJECTED
    edge_support: Dict[str, float] = field(default_factory=dict)
    review_reasons: List[str] = field(default_factory=list)
    ai_occupancy_state: str = "UNKNOWN"
    detected_vehicle_class: Optional[str] = None
    detected_vehicle_confidence: Optional[float] = None

    def to_dict(self) -> Dict[str, Any]:
        return {
            "candidate_id": self.candidate_id,
            "row_id": self.row_id,
            "polygon_norm": self.polygon_norm,
            "polygon_px": self.polygon_px,
            "area_px": round(self.area_px, 2),
            "area_norm": round(self.area_norm, 6),
            "geometry_valid": self.geometry_valid,
            "geometry_reason": self.geometry_reason,
            "visibility": self.visibility,
            "boundary_quality": self.boundary_quality,
            "evidence_timestamps": self.evidence_timestamps,
            "proposal_score": round(self.proposal_score, 4),
            "score_method": self.score_method,
            "status": self.status,
            "edge_support": {k: round(v, 3) for k, v in self.edge_support.items()},
            "review_reasons": self.review_reasons,
            "ai_occupancy_state": self.ai_occupancy_state,
            "detected_vehicle_class": self.detected_vehicle_class,
            "detected_vehicle_confidence": self.detected_vehicle_confidence,
        }


@dataclass
class DiscoveryConfig:
    """Configurable parameters for offline parking-space boundary discovery."""
    sample_count: int = 12
    tophat_kernel_size: int = 9
    clahe_clip_limit: float = 2.5
    max_overlay_chroma: float = 26.0       # suppress colored HUD/box paint overlays
    line_threshold: int = 20
    temporal_min_support: float = 0.45     # pixel must persist across >=45% of frames
    min_hough_length_px: int = 20
    hough_threshold: int = 22
    max_hough_gap_px: int = 8
    collinear_angle_tol_deg: float = 8.0
    collinear_perp_tol_px: float = 8.0
    collinear_max_bridge_gap_px: float = 28.0
    min_merged_rail_length_px: float = 34.0
    top_banner_ignore_frac: float = 0.025  # suppress extreme top edge OSD margin
    min_candidate_area_norm: float = 0.0020
    max_candidate_area_norm: float = 0.120
    max_candidate_overlap_iou: float = 0.30
    min_proposed_rail_support: float = 0.32
    min_proposed_score: float = 0.52
    enable_yolo_suppression: bool = True


@dataclass
class DiscoveryResult:
    """Complete output of an offline parking-space discovery pass."""
    source_video: str
    video_sha256: Optional[str]
    frame_width: int
    frame_height: int
    sampled_frames_count: int
    sampled_timestamps: List[float]
    raw_line_segments_count: int
    diagonal_segments: List[LineSegment]
    spine_segments: List[LineSegment]
    row_summaries: List[Dict[str, Any]]
    candidates: List[SpaceCandidate]
    config: DiscoveryConfig
    median_frame: Optional[np.ndarray] = field(default=None, repr=False)
    tophat_map: Optional[np.ndarray] = field(default=None, repr=False)
    temporal_line_mask: Optional[np.ndarray] = field(default=None, repr=False)
    errors: List[str] = field(default_factory=list)
    suitability: Optional[Dict[str, Any]] = None
    requires_admin_assisted_mapping: bool = False

    @property
    def proposed_candidates(self) -> List[SpaceCandidate]:
        return [c for c in self.candidates if c.status == STATUS_PROPOSED]

    @property
    def needs_review_candidates(self) -> List[SpaceCandidate]:
        return [c for c in self.candidates if c.status == STATUS_NEEDS_REVIEW]

    @property
    def rejected_candidates(self) -> List[SpaceCandidate]:
        return [c for c in self.candidates if c.status == STATUS_REJECTED]

    def to_manifest_dict(self) -> Dict[str, Any]:
        return {
            "schema_version": "space_discovery_v1",
            "generated_utc": datetime.now(timezone.utc).isoformat(),
            "prototype_disclaimer": (
                "Offline AI-assisted boundary discovery prototype output. "
                "Proposal scores are heuristic geometric metrics, not calibrated probabilities. "
                "Requires administrator review before assigning production slot IDs."
            ),
            "source_video": os.path.basename(self.source_video),
            "video_sha256": self.video_sha256,
            "frame_dimensions": {"width": self.frame_width, "height": self.frame_height},
            "temporal_sampling": {
                "sampled_frames_count": self.sampled_frames_count,
                "timestamps_seconds": self.sampled_timestamps,
            },
            "suitability": self.suitability,
            "requires_admin_assisted_mapping": self.requires_admin_assisted_mapping,
            "summary": {
                "total_candidates": len(self.candidates),
                "proposed_count": len(self.proposed_candidates),
                "needs_review_count": len(self.needs_review_candidates),
                "rejected_count": len(self.rejected_candidates),
                "geometry_valid_count": sum(1 for c in self.candidates if c.geometry_valid),
                "raw_line_segments": self.raw_line_segments_count,
                "diagonal_rails_grouped": len(self.diagonal_segments),
                "spine_lines_detected": len(self.spine_segments),
            },
            "rows": self.row_summaries,
            "candidates": [c.to_dict() for c in self.candidates],
            "errors": self.errors,
        }


# ---------------------------------------------------------------------------
# Stage 1: Illumination/Overlay-Resilient Parking-Line Feature Extraction
# ---------------------------------------------------------------------------

def extract_white_line_response(
    bgr_frame: np.ndarray,
    config: DiscoveryConfig,
) -> Tuple[np.ndarray, np.ndarray]:
    """
    Extract narrow bright neutral-chroma painted pavement markings across
    both deep shadow and direct sunlight while suppressing colored overlays.
    Returns (tophat_u8, binary_mask_u8).
    """
    if bgr_frame is None or not isinstance(bgr_frame, np.ndarray) or bgr_frame.size == 0:
        raise ValueError("Invalid frame passed to extract_white_line_response")

    h, w = bgr_frame.shape[:2]
    lab = cv2.cvtColor(bgr_frame, cv2.COLOR_BGR2LAB)
    L, A, B = cv2.split(lab)

    # Reject saturated overlays (red counters/labels, green boxes) & vivid vehicles,
    # dilating chroma mask slightly so JPEG compression halos around text overlays are also muted.
    chroma = np.sqrt((A.astype(np.float32) - 128.0) ** 2 + (B.astype(np.float32) - 128.0) ** 2)
    high_chroma = (chroma > config.max_overlay_chroma).astype(np.uint8)
    if np.any(high_chroma):
        high_chroma = cv2.dilate(high_chroma, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (3, 3)), iterations=1)
    neutral_mask = (high_chroma == 0).astype(np.uint8)

    # Suppress top-banner text rows only where dense high-chroma banner overlays span horizontally
    ignore_y = int(round(h * config.top_banner_ignore_frac))
    top_band_check = int(round(h * 0.09))
    if top_band_check > ignore_y:
        row_chroma_frac = np.mean(high_chroma[:top_band_check, :], axis=1)
        if np.any(row_chroma_frac > 0.08):
            ignore_y = max(ignore_y, int(np.max(np.where(row_chroma_frac > 0.08)[0])) + 3)

    # Smooth fine 1px asphalt/sensor grain lightly before Top-Hat so CLAHE cannot amplify noise speckles
    L_smooth = cv2.GaussianBlur(L, (3, 3), 0.75)

    k = max(3, config.tophat_kernel_size | 1)
    kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (k, k))
    raw_bg = cv2.morphologyEx(L_smooth, cv2.MORPH_OPEN, kernel)
    raw_tophat = cv2.subtract(L_smooth, raw_bg)
    # Real paint must rise meaningfully above local background pavement (dark-shadow tolerant)
    min_raw_step = np.maximum(8.0, 0.14 * raw_bg.astype(np.float32))
    raw_paint_gate = (raw_tophat.astype(np.float32) >= min_raw_step).astype(np.uint8)

    clahe = cv2.createCLAHE(clipLimit=config.clahe_clip_limit, tileGridSize=(8, 8))
    L_norm = cv2.GaussianBlur(clahe.apply(L), (3, 3), 0.65)
    tophat = cv2.morphologyEx(L_norm, cv2.MORPH_TOPHAT, kernel)
    valid_mask = cv2.bitwise_and(neutral_mask, raw_paint_gate)
    tophat_clean = cv2.bitwise_and(tophat, tophat, mask=valid_mask)

    # Clear 2px edge rim so warpAffine BORDER_REPLICATE streaks never emit border lines
    tophat_clean[:2, :] = 0
    tophat_clean[-2:, :] = 0
    tophat_clean[:, :2] = 0
    tophat_clean[:, -2:] = 0

    if ignore_y > 0:
        tophat_clean[:ignore_y, :] = 0

    _, bin_mask = cv2.threshold(tophat_clean, config.line_threshold, 255, cv2.THRESH_BINARY)
    # Remove tiny isolated speckle blobs (< 10px) while keeping all genuine painted strokes
    num_lbls, lbl_map, stats, _ = cv2.connectedComponentsWithStats(bin_mask, connectivity=8)
    if num_lbls > 1:
        keep_lbl = (stats[:, cv2.CC_STAT_AREA] >= 10)
        keep_lbl[0] = False
        bin_mask = np.where(keep_lbl[lbl_map], 255, 0).astype(np.uint8)
        tophat_clean = cv2.bitwise_and(tophat_clean, tophat_clean, mask=(bin_mask > 0).astype(np.uint8))

    return tophat_clean, bin_mask


def compute_temporal_line_mask(
    frames: Sequence[np.ndarray],
    config: DiscoveryConfig,
) -> Tuple[np.ndarray, np.ndarray, np.ndarray, np.ndarray]:
    """
    Compute temporally consistent pavement line mask across multiple frames:
    - Median BGR image naturally eliminates moving aisle vehicles.
    - Pixel temporal support ratio retains persistent static painted lines
      while attenuating moving reflections and transient clutter.
    Returns (median_bgr, combined_tophat_u8, temporal_binary_mask_u8, support_float32).
    """
    if not frames:
        raise ValueError("At least one frame is required for temporal line analysis")

    base_shape = frames[0].shape[:2]
    for f in frames:
        if f is None or not isinstance(f, np.ndarray) or f.shape[:2] != base_shape or f.shape[0] < 32 or f.shape[1] < 32:
            raise ValueError("All temporal frames must share valid dimensions >= 32x32")

    stack = np.stack(frames, axis=0)
    median_bgr = np.median(stack, axis=0).astype(np.uint8)

    med_tophat, med_bin = extract_white_line_response(median_bgr, config)

    support_acc = np.zeros(base_shape, dtype=np.float32)
    dil_kernel = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (3, 3))
    for frame in frames:
        _, fbin = extract_white_line_response(frame, config)
        # Small 3x3 dilation allows 1px codec/compression jitter across frames
        fbin_dil = cv2.dilate(fbin, dil_kernel, iterations=1)
        support_acc += (fbin_dil > 0).astype(np.float32)

    support_ratio = support_acc / float(len(frames))
    stable_pixels = (support_ratio >= config.temporal_min_support) & (med_bin > 0)
    temporal_mask = np.where(stable_pixels, 255, 0).astype(np.uint8)
    return median_bgr, med_tophat, temporal_mask, support_ratio


# ---------------------------------------------------------------------------
# Stage 2: Line Segment Extraction, Collinear Merging & Row Clustering
# ---------------------------------------------------------------------------

def _seg_angle_deg(x1: float, y1: float, x2: float, y2: float) -> float:
    return (math.degrees(math.atan2(y2 - y1, x2 - x1)) + 180.0) % 180.0


def _sample_segment_support(support_map: np.ndarray, x1: float, y1: float, x2: float, y2: float) -> float:
    h, w = support_map.shape[:2]
    n_pts = max(8, int(math.hypot(x2 - x1, y2 - y1)))
    xs = np.clip(np.round(np.linspace(x1, x2, n_pts)).astype(int), 0, w - 1)
    ys = np.clip(np.round(np.linspace(y1, y2, n_pts)).astype(int), 0, h - 1)
    return float(np.mean(support_map[ys, xs]))


def _merge_collinear_segments(
    segments: List[LineSegment],
    *,
    angle_tol_deg: float,
    perp_tol_px: float,
    max_bridge_gap_px: float,
    support_map: np.ndarray,
) -> List[LineSegment]:
    """
    Merge fragmented collinear line pieces (e.g. diagonal dividers broken across a
    car bumper or spine line) into unified rails without bridging wide empty gaps.
    """
    if not segments:
        return []

    ordered = sorted(segments, key=lambda s: s.length, reverse=True)
    used = [False] * len(ordered)
    merged: List[LineSegment] = []

    for i, seed in enumerate(ordered):
        if used[i]:
            continue
        used[i] = True
        cluster = [seed]

        # Seed unit vector & midpoint
        rad = math.radians(seed.angle_deg)
        ux, uy = math.cos(rad), math.sin(rad)
        nx, ny = -uy, ux
        seed_mx = 0.5 * (seed.x1 + seed.x2)
        seed_my = 0.5 * (seed.y1 + seed.y2)

        # Iteratively grow collinear cluster
        changed = True
        while changed:
            changed = False
            # Compute current extent along u
            projs = [
                ((s.x1 - seed_mx) * ux + (s.y1 - seed_my) * uy, (s.x2 - seed_mx) * ux + (s.y2 - seed_my) * uy)
                for s in cluster
            ]
            t_min = min(min(a, b) for a, b in projs)
            t_max = max(max(a, b) for a, b in projs)

            for j, cand in enumerate(ordered):
                if used[j]:
                    continue
                d_ang = abs(cand.angle_deg - seed.angle_deg)
                d_ang = min(d_ang, 180.0 - d_ang)
                if d_ang > angle_tol_deg:
                    continue

                cmx = 0.5 * (cand.x1 + cand.x2)
                cmy = 0.5 * (cand.y1 + cand.y2)
                perp_dist = abs((cmx - seed_mx) * nx + (cmy - seed_my) * ny)
                if perp_dist > perp_tol_px:
                    continue

                ca = (cand.x1 - seed_mx) * ux + (cand.y1 - seed_my) * uy
                cb = (cand.x2 - seed_mx) * ux + (cand.y2 - seed_my) * uy
                c_lo, c_hi = min(ca, cb), max(ca, cb)
                gap = max(0.0, c_lo - t_max, t_min - c_hi)
                if gap <= max_bridge_gap_px:
                    cluster.append(cand)
                    used[j] = True
                    changed = True

        # Fit weighted endpoints along cluster direction
        pts = []
        weights = []
        for s in cluster:
            pts.append([s.x1, s.y1])
            pts.append([s.x2, s.y2])
            weights.extend([s.length, s.length])
        pts_arr = np.array(pts, dtype=np.float64)
        w_arr = np.array(weights, dtype=np.float64)
        mean_pt = np.average(pts_arr, axis=0, weights=w_arr)

        # Weighted PCA direction from segment vectors (consistent sign)
        vx_sum, vy_sum = 0.0, 0.0
        for s in cluster:
            dx, dy = s.x2 - s.x1, s.y2 - s.y1
            if dx * ux + dy * uy < 0:
                dx, dy = -dx, -dy
            vx_sum += dx
            vy_sum += dy
        norm_v = math.hypot(vx_sum, vy_sum) or 1.0
        dux, duy = vx_sum / norm_v, vy_sum / norm_v
        # Ensure consistent top-to-bottom orientation (duy >= 0 for diagonals)
        if duy < 0 or (abs(duy) < 1e-6 and dux < 0):
            dux, duy = -dux, -duy

        ts = (pts_arr[:, 0] - mean_pt[0]) * dux + (pts_arr[:, 1] - mean_pt[1]) * duy
        p_start = mean_pt + np.array([dux, duy]) * float(ts.min())
        p_end = mean_pt + np.array([dux, duy]) * float(ts.max())
        length = float(math.hypot(p_end[0] - p_start[0], p_end[1] - p_start[1]))
        ang = _seg_angle_deg(float(p_start[0]), float(p_start[1]), float(p_end[0]), float(p_end[1]))
        tsup = _sample_segment_support(support_map, p_start[0], p_start[1], p_end[0], p_end[1])

        merged.append(LineSegment(
            x1=float(p_start[0]), y1=float(p_start[1]),
            x2=float(p_end[0]), y2=float(p_end[1]),
            length=length, angle_deg=ang, temporal_support=tsup,
            kind=seed.kind,
        ))
    return merged


def _find_dominant_diagonal_families(diag_segs: List[LineSegment]) -> List[Tuple[float, List[LineSegment]]]:
    """Group diagonal rails by dominant orientation clusters (>= 3 rails, weighted by length)."""
    if not diag_segs:
        return []

    bins: Dict[int, List[LineSegment]] = {}
    for s in diag_segs:
        b = int(round(s.angle_deg / 12.0) * 12) % 180
        bins.setdefault(b, []).append(s)

    # Sort bins by total segment length, greedily merge neighbors within +-14 deg
    ranked = sorted(bins.items(), key=lambda kv: sum(s.length for s in kv[1]), reverse=True)
    families: List[Tuple[float, List[LineSegment]]] = []
    assigned: set = set()

    for b_angle, _ in ranked:
        if any(abs(b_angle - f_ang) <= 18.0 for f_ang, _ in families):
            continue
        fam_segs = []
        for idx, s in enumerate(diag_segs):
            if idx in assigned:
                continue
            d_ang = abs(s.angle_deg - b_angle)
            d_ang = min(d_ang, 180.0 - d_ang)
            if d_ang <= 15.0:
                fam_segs.append((idx, s))
        if len(fam_segs) >= 3:
            for idx, s in fam_segs:
                assigned.add(idx)
            segs_only = [s for _, s in fam_segs]
            mean_ang = sum(s.angle_deg * s.length for s in segs_only) / sum(s.length for s in segs_only)
            families.append((mean_ang, segs_only))

    return families


def _x_at_y(seg: LineSegment, y: float) -> float:
    dy = seg.y2 - seg.y1
    if abs(dy) < 1e-6:
        return 0.5 * (seg.x1 + seg.x2)
    t = (y - seg.y1) / dy
    return seg.x1 + t * (seg.x2 - seg.x1)


def _line_intersection(
    p1: Tuple[float, float], p2: Tuple[float, float],
    q1: Tuple[float, float], q2: Tuple[float, float],
) -> Optional[Tuple[float, float]]:
    """Return intersection point of infinite lines p1-p2 and q1-q2."""
    dx1, dy1 = p2[0] - p1[0], p2[1] - p1[1]
    dx2, dy2 = q2[0] - q1[0], q2[1] - q1[1]
    denom = dx1 * dy2 - dy1 * dx2
    if abs(denom) < 1e-8:
        return None
    t = ((q1[0] - p1[0]) * dy2 - (q1[1] - p1[1]) * dx2) / denom
    return (p1[0] + t * dx1, p1[1] + t * dy1)


def _edge_pixel_evidence(edge_map: np.ndarray, p1: Sequence[float], p2: Sequence[float], half_width: int = 3) -> float:
    """Measure fraction along segment p1->p2 where painted-line pixels appear within +-half_width px."""
    h, w = edge_map.shape[:2]
    dist = math.hypot(p2[0] - p1[0], p2[1] - p1[1])
    steps = max(10, int(round(dist)))
    hits = 0
    for k in range(steps):
        t = k / max(steps - 1, 1)
        x = int(round(p1[0] + t * (p2[0] - p1[0])))
        y = int(round(p1[1] + t * (p2[1] - p1[1])))
        x0, x1 = max(0, x - half_width), min(w, x + half_width + 1)
        y0, y1 = max(0, y - half_width), min(h, y + half_width + 1)
        if x1 > x0 and y1 > y0 and np.any(edge_map[y0:y1, x0:x1] > 0):
            hits += 1
    return hits / float(steps)


def _assess_interior_occlusion(median_bgr: np.ndarray, poly_px: np.ndarray) -> Tuple[str, float]:
    """
    Inspect interior texture variance/contrast inside candidate bay to distinguish
    clean painted asphalt from bays partially occluded by static parked vehicles
    or heavy overlays (purely pixel variance / chroma heuristic, NOT YOLO).
    Returns (visibility_label, clear_score_0_to_1).
    """
    h, w = median_bgr.shape[:2]
    mask = np.zeros((h, w), dtype=np.uint8)
    cv2.fillPoly(mask, [poly_px], 255)
    # Erode slightly to ignore white border lines themselves
    ero = cv2.erode(mask, np.ones((7, 7), dtype=np.uint8), iterations=1)
    idx = ero > 0
    if not np.any(idx):
        idx = mask > 0
    if not np.any(idx):
        return VISIBILITY_LOW_CONTRAST, 0.3

    gray = cv2.cvtColor(median_bgr, cv2.COLOR_BGR2GRAY)
    pixels = gray[idx].astype(np.float32)
    std_luma = float(np.std(pixels))
    mean_luma = float(np.mean(pixels))

    lab = cv2.cvtColor(median_bgr, cv2.COLOR_BGR2LAB)
    _, A, B = cv2.split(lab)
    chroma = np.sqrt((A[idx].astype(np.float32) - 128.0) ** 2 + (B[idx].astype(np.float32) - 128.0) ** 2)
    high_chroma_frac = float(np.mean(chroma > 22.0))

    # Empty pavement has lower texture variance than parked car windows/roofs
    if high_chroma_frac > 0.25 or std_luma > 34.0:
        return VISIBILITY_PARTIAL, 0.45
    if mean_luma < 32.0 or mean_luma > 224.0:
        return VISIBILITY_LOW_CONTRAST, 0.60
    return VISIBILITY_CLEAR, 1.0


def _polygon_iou_px(poly_a: Sequence[Sequence[float]], poly_b: Sequence[Sequence[float]], w: int, h: int) -> float:
    """Compute exact rasterized pixel IoU between two normalized polygons."""
    m1 = np.zeros((h, w), dtype=np.uint8)
    m2 = np.zeros((h, w), dtype=np.uint8)
    pa = np.array([[int(round(p[0] * w)), int(round(p[1] * h))] for p in poly_a], dtype=np.int32)
    pb = np.array([[int(round(p[0] * w)), int(round(p[1] * h))] for p in poly_b], dtype=np.int32)
    cv2.fillPoly(m1, [pa], 255)
    cv2.fillPoly(m2, [pb], 255)
    inter = int(np.count_nonzero((m1 > 0) & (m2 > 0)))
    if inter == 0:
        return 0.0
    union = int(np.count_nonzero((m1 > 0) | (m2 > 0)))
    return float(inter) / float(union) if union > 0 else 0.0


# ---------------------------------------------------------------------------
# Stage 2B: Vehicle-Interior Suppression & Perspective Geometry Helpers
# ---------------------------------------------------------------------------

_CACHED_VEHICLE_DETECTOR: Any = None
_VEHICLE_DETECTOR_INIT_ATTEMPTED = False


def _detect_static_vehicles_detailed(
    median_bgr: np.ndarray, enabled: bool = True
) -> Tuple[List[List[float]], np.ndarray, List[Dict[str, Any]], bool]:
    """
    Run local YOLOVehicleDetector on median composite frame to:
      1) suppress parked car interiors during line extraction, and
      2) retain verified vehicle detections for ground-contact bay occupancy initialization.
    Never creates or infers bay polygons from vehicle boxes.
    """
    global _CACHED_VEHICLE_DETECTOR, _VEHICLE_DETECTOR_INIT_ATTEMPTED
    h, w = median_bgr.shape[:2]
    interior_mask = np.zeros((h, w), dtype=np.uint8)
    if not enabled:
        return [], interior_mask, [], False

    if not _VEHICLE_DETECTOR_INIT_ATTEMPTED:
        _VEHICLE_DETECTOR_INIT_ATTEMPTED = True
        try:
            from ai.detector import MODE_YOLO_ACTIVE, YOLOVehicleDetector
            det = YOLOVehicleDetector(confidence_threshold=0.25)
            if det.get_detection_mode() == MODE_YOLO_ACTIVE:
                _CACHED_VEHICLE_DETECTOR = det
        except Exception:
            _CACHED_VEHICLE_DETECTOR = None

    if _CACHED_VEHICLE_DETECTOR is None:
        return [], interior_mask, [], False

    try:
        res = _CACHED_VEHICLE_DETECTOR.detect_vehicles_with_status(median_bgr, imgsz=640)
        boxes: List[List[float]] = []
        det_dicts: List[Dict[str, Any]] = []
        for det in res.detections:
            box = det.get("box")
            if not box or len(box) != 4:
                continue
            x1, y1, x2, y2 = [float(v) for v in box]
            boxes.append([x1, y1, x2, y2])
            det_dicts.append(dict(det))
            cx = int(round(0.5 * (x1 + x2)))
            cy = int(round(0.5 * (y1 + y2)))
            rx = max(2, int(round(0.44 * (x2 - x1))))
            ry = max(2, int(round(0.44 * (y2 - y1))))
            cv2.ellipse(interior_mask, (cx, cy), (rx, ry), 0.0, 0.0, 360.0, 255, -1)
        return boxes, interior_mask, det_dicts, res.is_reliable
    except Exception:
        return [], interior_mask, [], False


def _detect_static_vehicle_boxes(median_bgr: np.ndarray, enabled: bool = True) -> Tuple[List[List[float]], np.ndarray]:
    boxes, mask, _, _ = _detect_static_vehicles_detailed(median_bgr, enabled=enabled)
    return boxes, mask


def _segment_inside_boxes_fraction(
    p1: Tuple[float, float],
    p2: Tuple[float, float],
    boxes: Sequence[Sequence[float]],
) -> float:
    """Fraction of sample points along segment falling strictly inside detected vehicle boxes."""
    if not boxes:
        return 0.0
    dist = math.hypot(p2[0] - p1[0], p2[1] - p1[1])
    steps = max(8, int(round(dist / 2.0)))
    hits = 0
    for k in range(steps):
        t = k / max(1, steps - 1)
        x = p1[0] + t * (p2[0] - p1[0])
        y = p1[1] + t * (p2[1] - p1[1])
        for x1, y1, x2, y2 in boxes:
            # Slight 4% inset avoids penalisng ground paint right beside an outer bumper edge
            px = 0.04 * (x2 - x1)
            py = 0.04 * (y2 - y1)
            if (x1 + px) <= x <= (x2 - px) and (y1 + py) <= y <= (y2 - py):
                hits += 1
                break
    return hits / float(steps)


def _box_polygon_overlap_ratio(poly_px: Sequence[Sequence[float]], box: Sequence[float], w: int, h: int) -> float:
    """Compute fraction of candidate bay area overlapped by a detected stationary vehicle box."""
    x1, y1, x2, y2 = box
    px_arr = np.array(poly_px, dtype=np.float32)
    p_min_x, p_min_y = float(px_arr[:, 0].min()), float(px_arr[:, 1].min())
    p_max_x, p_max_y = float(px_arr[:, 0].max()), float(px_arr[:, 1].max())
    if x2 <= p_min_x or x1 >= p_max_x or y2 <= p_min_y or y1 >= p_max_y:
        return 0.0
    m_poly = np.zeros((h, w), dtype=np.uint8)
    m_box = np.zeros((h, w), dtype=np.uint8)
    cv2.fillPoly(m_poly, [np.round(px_arr).astype(np.int32)], 1)
    cv2.rectangle(m_box, (max(0, int(round(x1))), max(0, int(round(y1)))), (min(w, int(round(x2))), min(h, int(round(y2)))), 1, -1)
    poly_area = int(np.count_nonzero(m_poly))
    if poly_area <= 0:
        return 0.0
    inter = int(np.count_nonzero((m_poly > 0) & (m_box > 0)))
    return float(inter) / float(poly_area)


def _stabilize_slight_drift_frames(frames: Sequence[np.ndarray]) -> List[np.ndarray]:
    """Align frames under SLIGHT_DRIFT onto middle reference frame via RANSAC affine fit."""
    if len(frames) <= 1:
        return list(frames)
    anchor_idx = len(frames) // 2
    anchor = frames[anchor_idx]
    h, w = anchor.shape[:2]
    anchor_gray = cv2.cvtColor(anchor, cv2.COLOR_BGR2GRAY)
    pts0 = cv2.goodFeaturesToTrack(anchor_gray, maxCorners=220, qualityLevel=0.02, minDistance=10, blockSize=7)
    if pts0 is None or len(pts0) < 12:
        return list(frames)

    aligned: List[np.ndarray] = []
    for idx, frame in enumerate(frames):
        if idx == anchor_idx:
            aligned.append(frame)
            continue
        f_gray = cv2.cvtColor(frame, cv2.COLOR_BGR2GRAY)
        pts1, st, _ = cv2.calcOpticalFlowPyrLK(anchor_gray, f_gray, pts0, None, winSize=(17, 17), maxLevel=3)
        if st is None or pts1 is None:
            aligned.append(frame)
            continue
        good = st.reshape(-1) == 1
        if int(np.count_nonzero(good)) < 10:
            aligned.append(frame)
            continue
        M, _ = cv2.estimateAffinePartial2D(pts1[good], pts0[good], method=cv2.RANSAC, ransacReprojThreshold=3.0)
        if M is None:
            aligned.append(frame)
            continue
        warped = cv2.warpAffine(frame, M, (w, h), flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE)
        aligned.append(warped)
    return aligned


def _extract_raw_segments(
    tophat_clean: np.ndarray,
    temporal_mask_clean: np.ndarray,
    support_map: np.ndarray,
    cfg: DiscoveryConfig,
) -> List[Tuple[float, float, float, float]]:
    """Combine HoughLinesP on temporal mask and LSD on masked Top-Hat for crisp subpixel segments."""
    segments: List[Tuple[float, float, float, float]] = []
    hough_lines = cv2.HoughLinesP(
        temporal_mask_clean,
        rho=1,
        theta=np.pi / 180.0,
        threshold=max(12, int(round(cfg.hough_threshold * 0.85))),
        minLineLength=max(12, int(round(cfg.min_hough_length_px * 0.80))),
        maxLineGap=cfg.max_hough_gap_px,
    )
    if hough_lines is not None:
        for x1, y1, x2, y2 in hough_lines.reshape(-1, 4):
            fx1, fy1, fx2, fy2 = float(x1), float(y1), float(x2), float(y2)
            if _edge_pixel_evidence(temporal_mask_clean, (fx1, fy1), (fx2, fy2), half_width=2) >= 0.45:
                segments.append((fx1, fy1, fx2, fy2))

    # Add subpixel LSD segments constrained strictly to dilated stable pavement mask
    stable_roi = cv2.dilate(temporal_mask_clean, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (5, 5)), iterations=1)
    lsd_input = cv2.bitwise_and(tophat_clean, tophat_clean, mask=stable_roi)
    lsd = cv2.createLineSegmentDetector(0)
    lsd_lines, _, _, _ = lsd.detect(lsd_input)
    if lsd_lines is not None:
        # Allow slightly shorter crisp subpixel stubs (e.g., lines broken across text stamps)
        min_lsd_len = max(11.0, cfg.min_hough_length_px * 0.55)
        for line in lsd_lines.reshape(-1, 4):
            x1, y1, x2, y2 = [float(v) for v in line]
            if math.hypot(x2 - x1, y2 - y1) >= min_lsd_len:
                if (
                    _sample_segment_support(support_map, x1, y1, x2, y2) >= max(0.32, cfg.temporal_min_support - 0.12)
                    and _edge_pixel_evidence(temporal_mask_clean, (x1, y1), (x2, y2), half_width=2) >= 0.48
                ):
                    segments.append((x1, y1, x2, y2))
    return segments


def _split_dividers_at_spines(
    dividers: List[LineSegment],
    spines: List[LineSegment],
    min_piece_len: float = 16.0,
) -> List[LineSegment]:
    """
    When two back-to-back rows share a painted center spine, a continuous divider line
    often spans straight across both rows. Split it cleanly at intersecting spines so
    upper and lower rows remain separate.
    """
    if not dividers or not spines:
        return dividers

    out: List[LineSegment] = []
    for seg in dividers:
        split_ts: List[Tuple[float, Tuple[float, float]]] = []
        dx, dy = seg.x2 - seg.x1, seg.y2 - seg.y1
        seg_len_sq = dx * dx + dy * dy
        if seg_len_sq < 1e-6:
            continue
        for sp in spines:
            ang_diff = abs(seg.angle_deg - sp.angle_deg)
            ang_diff = min(ang_diff, 180.0 - ang_diff)
            if ang_diff < 25.0:
                continue
            inter = _line_intersection((seg.x1, seg.y1), (seg.x2, seg.y2), (sp.x1, sp.y1), (sp.x2, sp.y2))
            if inter is None:
                continue
            ix, iy = inter
            t_seg = ((ix - seg.x1) * dx + (iy - seg.y1) * dy) / seg_len_sq
            sp_dx, sp_dy = sp.x2 - sp.x1, sp.y2 - sp.y1
            sp_len_sq = sp_dx * sp_dx + sp_dy * sp_dy
            t_sp = ((ix - sp.x1) * sp_dx + (iy - sp.y1) * sp_dy) / max(1e-6, sp_len_sq)
            # Intersection must lie interior to divider (with min_piece_len on both sides)
            # and near spine horizontal extent (with 35px tolerance).
            dist_a = t_seg * seg.length
            dist_b = (1.0 - t_seg) * seg.length
            if min_piece_len <= dist_a and min_piece_len <= dist_b and -0.15 <= t_sp <= 1.15:
                split_ts.append((t_seg, (ix, iy)))

        if not split_ts:
            out.append(seg)
            continue

        split_ts.sort(key=lambda item: item[0])
        waypoints: List[Tuple[float, float]] = [(seg.x1, seg.y1)]
        for _, pt in split_ts:
            if math.hypot(pt[0] - waypoints[-1][0], pt[1] - waypoints[-1][1]) >= min_piece_len:
                waypoints.append(pt)
        if math.hypot(seg.x2 - waypoints[-1][0], seg.y2 - waypoints[-1][1]) < min_piece_len and len(waypoints) >= 2:
            waypoints[-1] = (seg.x2, seg.y2)
        else:
            waypoints.append((seg.x2, seg.y2))

        for k in range(len(waypoints) - 1):
            p1, p2 = waypoints[k], waypoints[k + 1]
            plen = math.hypot(p2[0] - p1[0], p2[1] - p1[1])
            if plen >= min_piece_len:
                fx1, fy1, fx2, fy2 = p1[0], p1[1], p2[0], p2[1]
                if fy2 < fy1 or (abs(fy2 - fy1) < 1e-6 and fx2 < fx1):
                    fx1, fy1, fx2, fy2 = fx2, fy2, fx1, fy1
                out.append(LineSegment(
                    x1=fx1, y1=fy1, x2=fx2, y2=fy2,
                    length=plen,
                    angle_deg=_seg_angle_deg(fx1, fy1, fx2, fy2),
                    temporal_support=seg.temporal_support,
                    kind=seg.kind,
                ))
    return out


def _spine_between_segments(s1: LineSegment, s2: LineSegment, spines: List[LineSegment], frame_w: int = 0) -> bool:
    """Return True if a major painted spine cuts transversely between s1 and s2 midpoints."""
    mx1, my1 = 0.5 * (s1.x1 + s1.x2), 0.5 * (s1.y1 + s1.y2)
    mx2, my2 = 0.5 * (s2.x1 + s2.x2), 0.5 * (s2.y1 + s2.y2)
    x_mid = 0.5 * (mx1 + mx2)
    ext_margin = max(60.0, 0.45 * frame_w) if frame_w > 0 else 40.0
    for sp in spines:
        sp_xmin, sp_xmax = min(sp.x1, sp.x2), max(sp.x1, sp.x2)
        # Extended check for continuous painted row spines spanning >= 25% of frame width
        margin = ext_margin if (frame_w > 0 and sp.length >= 0.25 * frame_w) else 25.0
        if not (sp_xmin - margin <= x_mid <= sp_xmax + margin):
            continue
        dx = sp.x2 - sp.x1
        if abs(dx) < 1e-6:
            continue
        ys_1 = sp.y1 + ((mx1 - sp.x1) / dx) * (sp.y2 - sp.y1)
        ys_2 = sp.y1 + ((mx2 - sp.x1) / dx) * (sp.y2 - sp.y1)
        if (my1 - ys_1) * (my2 - ys_2) < -49.0:
            return True
    return False


def _cluster_spatial_rows(
    dividers: List[LineSegment],
    spines: List[LineSegment],
    frame_w: int,
) -> List[Tuple[float, List[LineSegment]]]:
    """
    Group divider rails into coherent spatial parking rows via neighbor-chained compatibility:
    - allows gradual perspective angle fan-out across vanishing point,
    - allows tilted/sloped row elevations along x while separating rows split by aisles or spines.
    """
    if len(dividers) < 2:
        return []

    ordered = sorted(dividers, key=lambda s: 0.5 * (s.x1 + s.x2))
    n = len(ordered)
    adj: List[List[int]] = [[] for _ in range(n)]
    max_x_step = max(210.0, 0.38 * frame_w)

    for i in range(n):
        s1 = ordered[i]
        m1x, m1y = 0.5 * (s1.x1 + s1.x2), 0.5 * (s1.y1 + s1.y2)
        y1_lo, y1_hi = min(s1.y1, s1.y2), max(s1.y1, s1.y2)
        h1 = max(1.0, y1_hi - y1_lo)
        for j in range(i + 1, n):
            s2 = ordered[j]
            m2x, m2y = 0.5 * (s2.x1 + s2.x2), 0.5 * (s2.y1 + s2.y2)
            dx = m2x - m1x
            if dx > max_x_step:
                break
            d_ang = abs(s1.angle_deg - s2.angle_deg)
            d_ang = min(d_ang, 180.0 - d_ang)
            if d_ang > 16.0:
                continue
            y2_lo, y2_hi = min(s2.y1, s2.y2), max(s2.y1, s2.y2)
            h2 = max(1.0, y2_hi - y2_lo)
            min_h = min(h1, h2)
            max_h = max(h1, h2)
            # Slope-adjusted band overlap prevents vertically stacked rows from chaining diagonally across dx
            dy_tilt = 0.12 * dx + 6.0
            y_ov_tilted = max(0.0, min(y1_hi + dy_tilt, y2_hi) - max(y1_lo - dy_tilt, y2_lo))
            if y_ov_tilted < 0.38 * min_h or abs(m2y - m1y) > 0.14 * dx + 14.0:
                continue
            y_ov = max(0.0, min(y1_hi, y2_hi) - max(y1_lo, y2_lo))
            if min_h < 0.38 * max_h and y_ov < 0.35 * min_h:
                continue
            if _spine_between_segments(s1, s2, spines, frame_w=frame_w):
                continue
            adj[i].append(j)
            adj[j].append(i)

    visited = [False] * n
    rows: List[Tuple[float, List[LineSegment]]] = []
    for i in range(n):
        if visited[i]:
            continue
        comp_idx: List[int] = []
        stack = [i]
        visited[i] = True
        while stack:
            cur = stack.pop()
            comp_idx.append(cur)
            for nb in adj[cur]:
                if not visited[nb]:
                    visited[nb] = True
                    stack.append(nb)
        if len(comp_idx) >= 2:
            rsegs = [ordered[k] for k in comp_idx]
            mean_ang = sum(s.angle_deg * s.length for s in rsegs) / max(1e-6, sum(s.length for s in rsegs))
            rows.append((mean_ang, rsegs))

    rows.sort(key=lambda r: float(np.median([0.5 * (s.y1 + s.y2) for s in r[1]])))
    return rows


def _fit_robust_line_y(
    pts: List[Tuple[float, float]],
    weights: List[float],
    max_abs_slope: float = 0.42,
    fallback_slope: Optional[float] = None,
) -> Tuple[float, float]:
    """Iteratively reweighted least squares fit y = m*x + b resistant to outlier/shortened stubs."""
    xs = np.array([p[0] for p in pts], dtype=np.float64)
    ys = np.array([p[1] for p in pts], dtype=np.float64)
    ws = np.array([max(0.1, float(w)) for w in weights], dtype=np.float64)
    if len(pts) == 1:
        m = 0.0 if fallback_slope is None else float(np.clip(fallback_slope, -max_abs_slope, max_abs_slope))
        return m, float(ys[0] - m * xs[0])
    if len(pts) == 2 and abs(xs[1] - xs[0]) < 15.0:
        m = 0.0 if fallback_slope is None else float(np.clip(fallback_slope, -max_abs_slope, max_abs_slope))
        b = float(np.average(ys - m * xs, weights=ws))
        return m, b

    x_span = float(xs.max() - xs.min())
    if x_span < 25.0:
        m = 0.0 if fallback_slope is None else float(np.clip(fallback_slope, -max_abs_slope, max_abs_slope))
        b = float(np.average(ys - m * xs, weights=ws))
        return m, b

    cur_w = ws.copy()
    m, b = 0.0, float(np.average(ys, weights=cur_w))
    for _ in range(5):
        sw = float(np.sum(cur_w))
        if sw <= 1e-6:
            break
        xm = float(np.sum(cur_w * xs) / sw)
        ym = float(np.sum(cur_w * ys) / sw)
        denom = float(np.sum(cur_w * (xs - xm) ** 2))
        if denom > 1e-6:
            m = float(np.sum(cur_w * (xs - xm) * (ys - ym)) / denom)
            m = float(np.clip(m, -max_abs_slope, max_abs_slope))
        b = ym - m * xm
        res = np.abs(ys - (m * xs + b))
        cur_w = ws / np.maximum(1.0, res / 4.0)
    return m, b


def _fit_sloped_row_boundary(
    rails: List[LineSegment],
    spines: List[LineSegment],
    temporal_mask: np.ndarray,
    frame_w: int,
    *,
    is_top: bool,
    fallback_slope: Optional[float] = None,
) -> Tuple[Tuple[Tuple[float, float], Tuple[float, float]], float, bool]:
    """
    Determine sloped boundary line y = m*x + b for either row top or row bottom.
    Snaps to a matching painted spine if collinear, otherwise robust-fits full-depth rails.
    Returns ((0, b), (w, m*w+b), slope_m, matched_spine).
    """
    if is_top:
        end_pts = [(s.x1, s.y1) if s.y1 <= s.y2 else (s.x2, s.y2) for s in rails]
    else:
        end_pts = [(s.x2, s.y2) if s.y1 <= s.y2 else (s.x1, s.y1) for s in rails]

    # Check if an extracted painted spine lies along this row's end envelope
    best_sp: Optional[LineSegment] = None
    best_sp_score = -1.0
    for sp in spines:
        dx = sp.x2 - sp.x1
        if abs(dx) < 1e-6:
            continue
        m_sp = (sp.y2 - sp.y1) / dx
        b_sp = sp.y1 - m_sp * sp.x1
        dists = [abs(py - (m_sp * px + b_sp)) for px, py in end_pts]
        # Require spine to pass near the actual rail endpoints without slicing mid-bay
        inliers = sum(1 for d in dists if d <= 14.0)
        med_d = float(np.median(dists))
        if inliers >= max(2, len(end_pts) // 2) and med_d <= 14.0:
            sc = (
                _edge_pixel_evidence(temporal_mask, (sp.x1, sp.y1), (sp.x2, sp.y2), half_width=3)
                * max(0.1, sp.temporal_support)
                * sp.length
            )
            if sc > best_sp_score:
                best_sp_score = sc
                best_sp = sp

    if best_sp is not None:
        m_sp = (best_sp.y2 - best_sp.y1) / (best_sp.x2 - best_sp.x1)
        b_sp = best_sp.y1 - m_sp * best_sp.x1
        return ((0.0, b_sp), (float(frame_w), m_sp * frame_w + b_sp)), m_sp, True

    # Prefer full-depth rails so bumper-shortened stubs don't skew open mouth inward
    lengths = [s.length for s in rails]
    l_ref = float(np.percentile(lengths, 80)) if lengths else 0.0
    full_pairs = [(end_pts[i], lengths[i]) for i in range(len(rails)) if lengths[i] >= 0.72 * l_ref]
    if len(full_pairs) < 2:
        full_pairs = [(end_pts[i], lengths[i]) for i in range(len(rails))]

    m, b = _fit_robust_line_y(
        [p for p, _ in full_pairs],
        [w for _, w in full_pairs],
        fallback_slope=fallback_slope,
    )
    return ((0.0, b), (float(frame_w), m * frame_w + b)), m, False


# ---------------------------------------------------------------------------
# Stage 3: Main Discovery Algorithm
# ---------------------------------------------------------------------------

def _split_family_by_y_islands(segs: List[LineSegment], min_island_gap_px: float = 35.0) -> List[List[LineSegment]]:
    """
    Split an orientation family into disjoint vertical parking-island clusters
    so diagonal rails from lower rows never cross open driving aisles to merge
    with upper-row spines.
    """
    if not segs:
        return []
    ordered = sorted(segs, key=lambda s: 0.5 * (s.y1 + s.y2))
    islands: List[List[LineSegment]] = [[ordered[0]]]
    cur_y_max = max(ordered[0].y1, ordered[0].y2)
    for s in ordered[1:]:
        s_ymin = min(s.y1, s.y2)
        s_ymax = max(s.y1, s.y2)
        if s_ymin > cur_y_max + min_island_gap_px:
            islands.append([s])
            cur_y_max = s_ymax
        else:
            islands[-1].append(s)
            cur_y_max = max(cur_y_max, s_ymax)
    return islands


def _segment_actual_y_overlap(seg: LineSegment, y_lo: float, y_hi: float) -> float:
    """Fraction of target vertical span [y_lo, y_hi] actually covered by seg's endpoints."""
    sy_lo, sy_hi = min(seg.y1, seg.y2), max(seg.y1, seg.y2)
    span = max(1.0, y_hi - y_lo)
    ov = max(0.0, min(sy_hi, y_hi) - max(sy_lo, y_lo))
    return ov / span


def analyze_video_suitability(
    frames_with_timestamps: Sequence[Tuple[float, np.ndarray]],
) -> Dict[str, Any]:
    """
    Evaluate deterministic video suitability for automatic parking-space discovery:
    camera movement, scene cuts, blur, exposure (low-light / overexposure), contrast,
    strong shadows, resolution, and best contiguous segment / sharpest frame selection.
    """
    n_frames = len(frames_with_timestamps)
    first_ts, first_frame = frames_with_timestamps[0]
    src_h, src_w = first_frame.shape[:2]

    # Downscale to bounded width <= 480px for deterministic fast motion/quality analysis
    max_side = max(src_w, src_h)
    scale = min(1.0, 480.0 / float(max_side)) if max_side > 480 else 1.0
    small_grays: List[np.ndarray] = []
    small_hists: List[np.ndarray] = []
    frame_samples: List[Dict[str, Any]] = []

    for idx, (ts, frame) in enumerate(frames_with_timestamps):
        if scale < 1.0:
            sw = max(32, int(round(src_w * scale)))
            sh = max(32, int(round(src_h * scale)))
            small = cv2.resize(frame, (sw, sh), interpolation=cv2.INTER_AREA)
        else:
            small = frame
        gray = cv2.cvtColor(small, cv2.COLOR_BGR2GRAY)
        small_grays.append(gray)
        hist = cv2.calcHist([small], [0, 1], None, [16, 16], [0, 256, 0, 256])
        cv2.normalize(hist, hist)
        small_hists.append(hist)

        blur_var = float(cv2.Laplacian(gray, cv2.CV_64F).var())
        mean_luma = float(np.mean(gray))
        p5 = float(np.percentile(gray, 5))
        p95 = float(np.percentile(gray, 95))
        over_frac = float(np.mean(gray >= 245))
        under_frac = float(np.mean(gray <= 22))
        gh, gw = gray.shape[:2]
        quads = [
            float(np.mean(gray[: gh // 2, : gw // 2])),
            float(np.mean(gray[: gh // 2, gw // 2 :])),
            float(np.mean(gray[gh // 2 :, : gw // 2])),
            float(np.mean(gray[gh // 2 :, gw // 2 :])),
        ]
        quad_range = max(quads) - min(quads)

        frame_samples.append({
            "index": idx,
            "timestamp_seconds": round(float(ts), 3),
            "blur_laplacian_var": round(blur_var, 2),
            "mean_luminance": round(mean_luma, 2),
            "contrast_p5_p95": round(p95 - p5, 2),
            "overexposed_frac": round(over_frac, 4),
            "underexposed_frac": round(under_frac, 4),
            "shadow_quad_range": round(quad_range, 2),
        })

    # Optical flow + global pixel-change motion & scene-cut detection across pairs
    pair_shifts: List[float] = []
    pair_is_moving: List[bool] = []
    scene_cuts = 0

    for i in range(n_frames - 1):
        g0 = small_grays[i]
        g1 = small_grays[i + 1]
        frac_changed = float(np.mean(np.abs(g1.astype(np.int16) - g0.astype(np.int16)) > 18))
        hist_corr = float(cv2.compareHist(small_hists[i], small_hists[i + 1], cv2.HISTCMP_CORREL))

        shift_norm = 0.0
        diag = max(1.0, math.hypot(g0.shape[1], g0.shape[0]))
        pts0 = cv2.goodFeaturesToTrack(g0, maxCorners=120, qualityLevel=0.02, minDistance=8, blockSize=7)
        inlier_ratio = 1.0
        if pts0 is not None and len(pts0) >= 6:
            pts1, st, _ = cv2.calcOpticalFlowPyrLK(g0, g1, pts0, None, winSize=(15, 15), maxLevel=2)
            if st is not None and pts1 is not None:
                good_mask = st.reshape(-1) == 1
                inlier_ratio = float(np.mean(good_mask))
                if np.any(good_mask):
                    diffs = np.linalg.norm((pts1[good_mask] - pts0[good_mask]).reshape(-1, 2), axis=1)
                    shift_px = float(np.median(diffs))
                    shift_norm = shift_px / diag

        # Scene cut: large global frame content jump + low histogram/feature continuity
        is_cut = (frac_changed > 0.62 and hist_corr < 0.72 and inlier_ratio < 0.45) or hist_corr < 0.45
        if is_cut:
            scene_cuts += 1

        # Moving camera when background pixels shift alongside coherent median corner optical flow
        is_cam_move = bool(is_cut or (frac_changed >= 0.025 and shift_norm >= 0.015 and inlier_ratio >= 0.55))
        pair_shifts.append(shift_norm)
        pair_is_moving.append(is_cam_move)

    # Identify longest contiguous static segment [start..end]
    best_seg: List[int] = [0]
    if n_frames > 1:
        cur_seg: List[int] = [0]
        for i, mv in enumerate(pair_is_moving):
            if not mv:
                cur_seg.append(i + 1)
            else:
                if len(cur_seg) > len(best_seg):
                    best_seg = list(cur_seg)
                cur_seg = [i + 1]
        if len(cur_seg) > len(best_seg):
            best_seg = list(cur_seg)

    moving_pairs = sum(1 for m in pair_is_moving if m)
    src_diag = math.hypot(src_w, src_h)
    median_shift_px = float(np.median(pair_shifts) * src_diag) if pair_shifts else 0.0
    max_shift_px = float(max(pair_shifts) * src_diag) if pair_shifts else 0.0

    if scene_cuts > 0:
        motion_class = "SCENE_CUTS"
    elif moving_pairs > 0 and len(best_seg) < max(3, int(round(0.65 * n_frames))):
        motion_class = "MOVING_CAMERA"
    elif max_shift_px > 4.0 and moving_pairs > 0:
        motion_class = "SLIGHT_DRIFT"
    else:
        motion_class = "STATIC"

    # Pick sharpest well-exposed frame inside the stable segment (or globally if panning)
    candidate_indices = best_seg if len(best_seg) >= 2 else list(range(n_frames))
    best_idx = max(
        candidate_indices,
        key=lambda idx: frame_samples[idx]["blur_laplacian_var"] * max(0.2, min(1.0, frame_samples[idx]["contrast_p5_p95"] / 80.0)),
    )

    med_blur = float(np.median([s["blur_laplacian_var"] for s in frame_samples]))
    med_luma = float(np.median([s["mean_luminance"] for s in frame_samples]))
    med_contrast = float(np.median([s["contrast_p5_p95"] for s in frame_samples]))
    max_over = float(max(s["overexposed_frac"] for s in frame_samples))
    max_under = float(max(s["underexposed_frac"] for s in frame_samples))
    max_shadow = float(max(s["shadow_quad_range"] for s in frame_samples))

    quality_flags: List[str] = []
    limitations: List[str] = []
    recommendations: List[str] = []

    if motion_class == "SCENE_CUTS":
        quality_flags.append("SCENE_CHANGES")
        limitations.append("Multiple camera viewpoints or scene cuts detected across video frames.")
        recommendations.append("Select a single clean representative frame and verify/draw bay polygons manually.")
    elif motion_class == "MOVING_CAMERA":
        quality_flags.append("CAMERA_MOVEMENT")
        limitations.append("Camera motion detected across frames; coordinates are scoped to the cleanest reference view.")
        recommendations.append("Use the frame selector to pick your target camera angle and verify bay polygons manually.")
    elif motion_class == "SLIGHT_DRIFT":
        quality_flags.append("SLIGHT_CAMERA_DRIFT")
        recommendations.append("Review polygon corners carefully for slight camera shake.")

    if med_blur < 24.0:
        quality_flags.append("EXCESSIVE_BLUR")
        limitations.append(f"Low frame sharpness (Laplacian variance={med_blur:.1f}); edges may be soft.")
    if med_luma < 42.0 or max_under > 0.72:
        quality_flags.append("LOW_LIGHTING")
        limitations.append(f"Low-light footage (mean luma={med_luma:.1f}); painted lines may require manual outline.")
    if med_luma > 218.0 or max_over > 0.45:
        quality_flags.append("OVEREXPOSED")
        limitations.append("High glare/overexposure may wash out painted parking lines.")
    if med_contrast < 28.0:
        quality_flags.append("POOR_CONTRAST")
        limitations.append(f"Poor pavement-to-marking contrast ({med_contrast:.1f}); automatic detection may miss bays.")
    if max_shadow > 78.0:
        quality_flags.append("STRONG_SHADOWS")
    if min(src_w, src_h) < 200:
        quality_flags.append("LOW_RESOLUTION")
        limitations.append(f"Low video resolution ({src_w}x{src_h}) limits fine line precision.")
    if n_frames < 2:
        quality_flags.append("INSUFFICIENT_FRAMES")
        limitations.append("Very short clip provided; multi-frame temporal filtering limited.")

    blocking_for_auto = motion_class in ("MOVING_CAMERA", "SCENE_CUTS") or ("POOR_CONTRAST" in quality_flags and med_contrast < 16.0)

    return {
        "is_suitable_for_auto_discovery": not blocking_for_auto,
        "motion_classification": motion_class,
        "scene_cuts_detected": scene_cuts,
        "median_camera_shift_px": round(median_shift_px, 2),
        "max_camera_shift_px": round(max_shift_px, 2),
        "blur_laplacian_var": round(med_blur, 2),
        "mean_luminance": round(med_luma, 2),
        "contrast_p5_p95": round(med_contrast, 2),
        "overexposed_frac": round(max_over, 4),
        "underexposed_frac": round(max_under, 4),
        "shadow_quad_range": round(max_shadow, 2),
        "quality_flags": quality_flags,
        "limitations": limitations,
        "recommendations": recommendations,
        "best_frame_index": int(best_idx),
        "best_frame_timestamp_seconds": frame_samples[best_idx]["timestamp_seconds"],
        "stable_segment_indices": best_seg if len(best_seg) >= 3 else [int(best_idx)],
        "frame_quality_samples": frame_samples,
    }


def discover_parking_spaces_from_frames(
    frames_with_timestamps: Sequence[Tuple[float, np.ndarray]],
    *,
    source_label: str = "in_memory",
    video_sha256: Optional[str] = None,
    config: Optional[DiscoveryConfig] = None,
) -> DiscoveryResult:
    """
    Run offline geometry-based parking-space discovery on a list of (timestamp, BGR frame).
    Analyzes camera motion, blur, lighting, and contrast first so moving-camera or
    scene-cut footage never blinds/corrupts multi-frame spatial accumulation.
    Never uses YOLO vehicle detections or pre-calibrated production polygons.
    """
    cfg = copy.deepcopy(config) if config is not None else DiscoveryConfig()
    if not frames_with_timestamps:
        raise ValueError("No frames supplied for parking-space discovery")

    first_h, first_w = frames_with_timestamps[0][1].shape[:2]
    suitability = analyze_video_suitability(frames_with_timestamps)
    motion_class = suitability["motion_classification"]
    is_moving_or_cut = motion_class in ("MOVING_CAMERA", "SCENE_CUTS")

    if is_moving_or_cut:
        sel_indices = suitability["stable_segment_indices"]
        active_pairs = [frames_with_timestamps[i] for i in sel_indices]
    else:
        active_pairs = list(frames_with_timestamps)

    timestamps = [round(float(ts), 4) for ts, _ in active_pairs]
    raw_frames = [f for _, f in active_pairs]
    src_h, src_w = raw_frames[0].shape[:2]

    # Normalize working resolution cleanly so high-res (1080p/4K) and low-res inputs scale proportionally
    max_work_side = 960
    work_scale = min(1.0, float(max_work_side) / float(max(src_w, src_h))) if max(src_w, src_h) > max_work_side else 1.0
    if work_scale < 1.0:
        w = max(64, int(round(src_w * work_scale)))
        h = max(64, int(round(src_h * work_scale)))
        frames = [cv2.resize(f, (w, h), interpolation=cv2.INTER_AREA) for f in raw_frames]
    else:
        w, h = src_w, src_h
        frames = raw_frames

    # Stabilize minor handshake/drift before temporal accumulation
    if motion_class == "SLIGHT_DRIFT" and len(frames) >= 2:
        frames = _stabilize_slight_drift_frames(frames)

    # Do not fabricate unreliable bays from continuous panning/camera cuts without >=3 stationary frames
    if is_moving_or_cut and len(frames) < 3:
        median_bgr = frames[0]
        tophat_map, temporal_mask = extract_white_line_response(median_bgr, cfg)
        return DiscoveryResult(
            source_video=source_label,
            video_sha256=video_sha256,
            frame_width=w,
            frame_height=h,
            sampled_frames_count=len(frames),
            sampled_timestamps=timestamps,
            raw_line_segments_count=0,
            diagonal_segments=[],
            spine_segments=[],
            row_summaries=[],
            candidates=[],
            config=cfg,
            median_frame=median_bgr,
            tophat_map=tophat_map,
            temporal_line_mask=temporal_mask,
            errors=["CAMERA_MOTION_UNSUITABLE_FOR_AUTO_DISCOVERY"],
            suitability=suitability,
            requires_admin_assisted_mapping=True,
        )

    # Scale pixel-space thresholds only when resolution differs meaningfully from standard 200-420px minor side
    minor_side = min(w, h)
    if minor_side > 420:
        px_scale = min(float(minor_side) / 360.0, 2.2)
    elif minor_side < 180:
        px_scale = max(0.65, float(minor_side) / 240.0)
    else:
        px_scale = 1.0

    if abs(px_scale - 1.0) > 0.08:
        cfg.min_hough_length_px = max(12, int(round(cfg.min_hough_length_px * px_scale)))
        cfg.hough_threshold = max(14, int(round(cfg.hough_threshold * px_scale)))
        cfg.max_hough_gap_px = max(6, int(round(cfg.max_hough_gap_px * px_scale)))
        cfg.collinear_perp_tol_px = max(5.0, cfg.collinear_perp_tol_px * px_scale)
        cfg.collinear_max_bridge_gap_px = max(16.0, cfg.collinear_max_bridge_gap_px * px_scale)
        cfg.min_merged_rail_length_px = max(20.0, cfg.min_merged_rail_length_px * px_scale)
        cfg.tophat_kernel_size = max(9, int(round(cfg.tophat_kernel_size * px_scale)) | 1)

    # Widen area bounds slightly on portrait aspect ratios while retaining 560x360 landscape bounds
    if h > w:
        cfg.min_candidate_area_norm = min(cfg.min_candidate_area_norm, 0.0018)
        cfg.max_candidate_area_norm = max(cfg.max_candidate_area_norm, 0.075)

    median_bgr, tophat_map, temporal_mask, support_map = compute_temporal_line_mask(frames, cfg)

    # Detect parked vehicles strictly to suppress vehicle-body roof/hood clutter & attribute parked bays
    vehicle_boxes, vehicle_core_mask, static_vehicle_dets, static_yolo_reliable = _detect_static_vehicles_detailed(
        median_bgr, enabled=bool(cfg.enable_yolo_suppression)
    )
    if np.any(vehicle_core_mask):
        clean_keep = (vehicle_core_mask == 0).astype(np.uint8)
        tophat_clean = cv2.bitwise_and(tophat_map, tophat_map, mask=clean_keep)
        temporal_mask_clean = cv2.bitwise_and(temporal_mask, temporal_mask, mask=clean_keep)
    else:
        tophat_clean = tophat_map
        temporal_mask_clean = temporal_mask

    raw_segs_raw = _extract_raw_segments(tophat_clean, temporal_mask_clean, support_map, cfg)
    requires_assisted = is_moving_or_cut or (not suitability["is_suitable_for_auto_discovery"])

    if not raw_segs_raw:
        if "NO_PARKING_LINES" not in suitability["quality_flags"]:
            suitability["quality_flags"].append("NO_PARKING_LINES")
        suitability["limitations"].append("No consistent painted parking bay lines could be extracted automatically.")
        suitability["recommendations"].append("Add parking bay polygons manually over a representative video frame.")
        return DiscoveryResult(
            source_video=source_label,
            video_sha256=video_sha256,
            frame_width=w,
            frame_height=h,
            sampled_frames_count=len(frames),
            sampled_timestamps=timestamps,
            raw_line_segments_count=0,
            diagonal_segments=[],
            spine_segments=[],
            row_summaries=[],
            candidates=[],
            config=cfg,
            median_frame=median_bgr,
            tophat_map=tophat_map,
            temporal_line_mask=temporal_mask_clean,
            errors=["NO_PARKING_LINE_SEGMENTS_DETECTED"],
            suitability=suitability,
            requires_admin_assisted_mapping=True,
        )

    raw_diag: List[LineSegment] = []
    raw_spine: List[LineSegment] = []

    for x1, y1, x2, y2 in raw_segs_raw:
        fx1, fy1, fx2, fy2 = float(x1), float(y1), float(x2), float(y2)
        if fy2 < fy1 or (abs(fy2 - fy1) < 1e-6 and fx2 < fx1):
            fx1, fy1, fx2, fy2 = fx2, fy2, fx1, fy1
        length = math.hypot(fx2 - fx1, fy2 - fy1)
        ang = _seg_angle_deg(fx1, fy1, fx2, fy2)
        tsup = _sample_segment_support(support_map, fx1, fy1, fx2, fy2)
        box_frac = _segment_inside_boxes_fraction((fx1, fy1), (fx2, fy2), vehicle_boxes)

        # Painted pavement lines exist on asphalt between cars, not across car hoods/bumpers
        if ang <= 20.0 or ang >= 160.0:
            if box_frac <= 0.35:
                raw_spine.append(LineSegment(fx1, fy1, fx2, fy2, length, ang, tsup, kind="spine"))
        elif 20.0 < ang < 160.0:
            if box_frac <= 0.45:
                raw_diag.append(LineSegment(fx1, fy1, fx2, fy2, length, ang, tsup, kind="diagonal"))

    merged_spine = _merge_collinear_segments(
        raw_spine,
        angle_tol_deg=4.5,
        perp_tol_px=3.5,
        max_bridge_gap_px=max(48.0, 0.08 * w),
        support_map=support_map,
    )
    major_spines = [
        s for s in merged_spine
        if s.length >= max(55.0, 0.16 * w)
        and _edge_pixel_evidence(temporal_mask_clean, (s.x1, s.y1), (s.x2, s.y2), half_width=2) >= 0.45
        and _segment_inside_boxes_fraction((s.x1, s.y1), (s.x2, s.y2), vehicle_boxes) <= 0.35
    ]
    major_spines.sort(key=lambda s: 0.5 * (s.y1 + s.y2))

    merged_diag = _merge_collinear_segments(
        raw_diag,
        angle_tol_deg=cfg.collinear_angle_tol_deg,
        perp_tol_px=cfg.collinear_perp_tol_px,
        max_bridge_gap_px=cfg.collinear_max_bridge_gap_px,
        support_map=support_map,
    )
    split_diag = _split_dividers_at_spines(
        merged_diag,
        major_spines,
        min_piece_len=max(18.0, 0.58 * cfg.min_merged_rail_length_px),
    )
    long_diag = [
        s for s in split_diag
        if s.length >= max(20.0, 0.62 * cfg.min_merged_rail_length_px)
    ]

    rows = _cluster_spatial_rows(long_diag, major_spines, w)
    row_summaries: List[Dict[str, Any]] = []
    raw_candidates: List[SpaceCandidate] = []
    cand_counter = 0

    for row_idx, (row_ang, row_segs) in enumerate(rows):
        row_id = f"ROW-{row_idx + 1}"
        for s in row_segs:
            s.group_id = row_id

        # Check if a verified spine divides this cluster horizontally (safety backstop)
        y_med = float(np.median([0.5 * (s.y1 + s.y2) for s in row_segs]))
        row_sorted = sorted(row_segs, key=lambda s: _x_at_y(s, y_med))

        dedup_rails: List[LineSegment] = []
        min_rail_sep = max(16.0, 0.024 * w)
        for s in row_sorted:
            x_mid = _x_at_y(s, y_med)
            if dedup_rails and abs(x_mid - _x_at_y(dedup_rails[-1], y_med)) < min_rail_sep:
                score_new = s.length * max(0.1, s.temporal_support)
                score_old = dedup_rails[-1].length * max(0.1, dedup_rails[-1].temporal_support)
                if score_new > score_old:
                    dedup_rails[-1] = s
            else:
                dedup_rails.append(s)

        if len(dedup_rails) < 2:
            continue

        top_line, m_top, top_has_spine = _fit_sloped_row_boundary(
            dedup_rails, major_spines, temporal_mask_clean, w, is_top=True
        )
        bot_line, m_bot, bot_has_spine = _fit_sloped_row_boundary(
            dedup_rails,
            major_spines,
            temporal_mask_clean,
            w,
            is_top=False,
            fallback_slope=m_top if top_has_spine else None,
        )
        if bot_has_spine and not top_has_spine:
            top_line, m_top, _ = _fit_sloped_row_boundary(
                dedup_rails, major_spines, temporal_mask_clean, w, is_top=True, fallback_slope=m_bot
            )

        # Ensure top_line strictly above bot_line across row x-range
        x_row_mid = float(np.median([0.5 * (s.x1 + s.x2) for s in dedup_rails]))
        y_top_mid = top_line[0][1] + m_top * x_row_mid
        y_bot_mid = bot_line[0][1] + m_bot * x_row_mid
        if y_bot_mid - y_top_mid < 20.0:
            continue

        # Smooth local perspective pitch along row center line
        xs_mid = [
            _x_at_y(s, 0.5 * ((top_line[0][1] + m_top * (0.5 * (s.x1 + s.x2))) + (bot_line[0][1] + m_bot * (0.5 * (s.x1 + s.x2)))))
            for s in dedup_rails
        ]
        spacings = [xs_mid[k + 1] - xs_mid[k] for k in range(len(xs_mid) - 1)]
        valid_spacings = [sp for sp in spacings if 0.045 * w <= sp <= 0.24 * w]
        typical_pitch = float(np.median(valid_spacings)) if valid_spacings else max(42.0, 0.09 * w)

        # Optional linear pitch variation across perspective (clamped tightly to +-25% of median)
        pitch_m = 0.0
        pitch_b = typical_pitch
        if len(valid_spacings) >= 4:
            pair_centers: List[float] = []
            pair_gaps: List[float] = []
            for k, sp in enumerate(spacings):
                if 0.045 * w <= sp <= 0.24 * w:
                    pair_centers.append(0.5 * (xs_mid[k] + xs_mid[k + 1]))
                    pair_gaps.append(sp)
            if len(pair_centers) >= 4 and (max(pair_centers) - min(pair_centers)) > 0.25 * w:
                pm_cand, pb_cand = np.polyfit(np.array(pair_centers), np.array(pair_gaps), 1)
                if abs(pm_cand) <= 0.08:
                    pitch_m, pitch_b = float(pm_cand), float(pb_cand)

        def _local_pitch_at(x_pos: float) -> float:
            raw_p = pitch_m * x_pos + pitch_b
            return float(np.clip(raw_p, 0.78 * typical_pitch, 1.22 * typical_pitch))

        row_summaries.append({
            "row_id": row_id,
            "dominant_angle_deg": round(row_ang, 2),
            "rail_count": len(dedup_rails),
            "typical_bay_pitch_px": round(typical_pitch, 1),
            "top_slope": round(m_top, 4),
            "bot_slope": round(m_bot, 4),
            "y_band": [round(y_top_mid, 1), round(y_bot_mid, 1)],
        })

        spine_is_bot = bot_has_spine and not top_has_spine

        # Pair consecutive rails strictly when physically adjacent or single-missing-divider
        pair_list: List[Tuple[LineSegment, LineSegment, bool, bool]] = []
        for idx in range(len(dedup_rails) - 1):
            left_r = dedup_rails[idx]
            right_r = dedup_rails[idx + 1]
            x_left = xs_mid[idx]
            x_right = xs_mid[idx + 1]
            gap_px = x_right - x_left
            local_pitch = _local_pitch_at(0.5 * (x_left + x_right))

            if 0.55 * local_pitch <= gap_px <= 1.48 * local_pitch:
                pair_list.append((left_r, right_r, False, False))
            elif 1.65 * local_pitch <= gap_px <= 2.30 * local_pitch:
                # Only split a 2-bay gap at midpoint into NEEDS_REVIEW halves if outer boundaries
                # have real support AND painted spine/occlusion continuity justifies splitting
                mid_x = 0.5 * (x_left + x_right)
                mid_r = LineSegment(
                    x1=0.5 * (left_r.x1 + right_r.x1),
                    y1=0.5 * (left_r.y1 + right_r.y1),
                    x2=0.5 * (left_r.x2 + right_r.x2),
                    y2=0.5 * (left_r.y2 + right_r.y2),
                    length=0.0,
                    angle_deg=0.5 * (left_r.angle_deg + right_r.angle_deg),
                    temporal_support=0.0,
                    kind="diagonal_inferred",
                    group_id=row_id,
                )
                l_sup_chk = _sample_segment_support(support_map, left_r.x1, left_r.y1, left_r.x2, left_r.y2)
                r_sup_chk = _sample_segment_support(support_map, right_r.x1, right_r.y1, right_r.x2, right_r.y2)
                top_mid_y = top_line[0][1] + m_top * mid_x
                bot_mid_y = bot_line[0][1] + m_bot * mid_x
                spine_span_ok = (
                    top_has_spine
                    or bot_has_spine
                    or _edge_pixel_evidence(temporal_mask_clean, (x_left, top_mid_y), (x_right, top_mid_y), half_width=4) >= 0.35
                )
                if min(l_sup_chk, r_sup_chk) >= 0.35 and spine_span_ok and 0.0 <= mid_x <= w and 0.0 <= bot_mid_y <= h:
                    pair_list.append((left_r, mid_r, False, True))
                    pair_list.append((mid_r, right_r, True, False))

        for left_r, right_r, left_inf, right_inf in pair_list:
            tl = _line_intersection((left_r.x1, left_r.y1), (left_r.x2, left_r.y2), top_line[0], top_line[1])
            tr = _line_intersection((right_r.x1, right_r.y1), (right_r.x2, right_r.y2), top_line[0], top_line[1])
            br = _line_intersection((right_r.x1, right_r.y1), (right_r.x2, right_r.y2), bot_line[0], bot_line[1])
            bl = _line_intersection((left_r.x1, left_r.y1), (left_r.x2, left_r.y2), bot_line[0], bot_line[1])
            if not (tl and tr and br and bl):
                continue

            # Soft-clamp corners touching frame edge within <=4px rather than dropping valid edge bays
            clamped_pts: List[Tuple[float, float]] = []
            oob = False
            for px, py in (tl, tr, br, bl):
                if px < -4.0 or px > w + 4.0 or py < -4.0 or py > h + 4.0:
                    oob = True
                    break
                clamped_pts.append((float(np.clip(px, 0.0, float(w))), float(np.clip(py, 0.0, float(h)))))
            if oob:
                continue
            tl, tr, br, bl = clamped_pts

            poly_px_raw = [tl, tr, br, bl]
            poly_norm = [[round(pt[0] / w, 4), round(pt[1] / h, 4)] for pt in poly_px_raw]
            poly_px_int = [[int(round(pt[0])), int(round(pt[1]))] for pt in poly_px_raw]

            cand_counter += 1
            cand_id = f"CANDIDATE-{cand_counter:03d}"

            geom_ok, validated_norm, geom_reason = validate_polygon_coordinates(
                poly_norm,
                frame_shape=(h, w, 3),
                expected_frame_size=(w, h),
                allow_proportional_frame_scaling=False,
            )

            pts_arr = np.array(poly_px_int, dtype=np.int32)
            area_px = float(cv2.contourArea(pts_arr)) if geom_ok else 0.0
            area_norm = area_px / float(w * h) if geom_ok else 0.0

            left_sup = 0.0 if left_inf else _edge_pixel_evidence(temporal_mask_clean, tl, bl, half_width=4)
            right_sup = 0.0 if right_inf else _edge_pixel_evidence(temporal_mask_clean, tr, br, half_width=4)
            top_sup = _edge_pixel_evidence(temporal_mask_clean, tl, tr, half_width=4)
            bot_sup = _edge_pixel_evidence(temporal_mask_clean, bl, br, half_width=4)
            spine_sup = bot_sup if spine_is_bot else top_sup
            mean_rail_sup = 0.5 * (left_sup + right_sup)
            min_rail_sup = min(left_sup, right_sup)
            temp_sup = 0.5 * (
                (0.0 if left_inf else left_r.temporal_support)
                + (0.0 if right_inf else right_r.temporal_support)
            )

            gap_w = abs(0.5 * (tr[0] - tl[0] + br[0] - bl[0]))
            exp_pitch = _local_pitch_at(0.25 * (tl[0] + tr[0] + br[0] + bl[0]))
            pitch_err = abs(gap_w - exp_pitch) / max(exp_pitch, 1.0)
            pitch_score = max(0.0, 1.0 - min(1.0, pitch_err * 1.5))

            vis_label, vis_score = (
                _assess_interior_occlusion(median_bgr, pts_arr)
                if geom_ok else (VISIBILITY_LOW_CONTRAST, 0.0)
            )
            # Combine pixel heterogeneity check with YOLOv8n static vehicle overlap
            yolo_ov = max(
                (_box_polygon_overlap_ratio(poly_px_raw, vb, w, h) for vb in vehicle_boxes),
                default=0.0,
            ) if geom_ok and vehicle_boxes else 0.0
            if yolo_ov >= 0.22 and vis_label != VISIBILITY_PARTIAL:
                vis_label = VISIBILITY_PARTIAL
                vis_score = min(vis_score, 0.45)

            score = (
                0.40 * mean_rail_sup
                + 0.25 * temp_sup
                + 0.20 * pitch_score
                + 0.15 * vis_score
            )
            score = max(0.0, min(1.0, score))

            reasons: List[str] = []
            if not geom_ok:
                reasons.append(f"INVALID_GEOMETRY:{geom_reason}")
            if geom_ok and (area_norm < cfg.min_candidate_area_norm or area_norm > cfg.max_candidate_area_norm):
                reasons.append(f"AREA_OUT_OF_RANGE:{area_norm:.5f}")
            if left_inf or right_inf:
                reasons.append("INFERRED_INTERMEDIATE_DIVIDER")
            if min_rail_sup < cfg.min_proposed_rail_support:
                reasons.append(f"WEAK_RAIL_EVIDENCE:min={min_rail_sup:.2f}")
            if vis_label == VISIBILITY_PARTIAL:
                reasons.append("PARTIALLY_OCCLUDED_INTERIOR")

            top_w = abs(tr[0] - tl[0])
            bot_w = abs(br[0] - bl[0])
            min_edge_w = min(top_w, bot_w)
            side_h = max(math.hypot(bl[0] - tl[0], bl[1] - tl[1]), math.hypot(br[0] - tr[0], br[1] - tr[1]))
            # Ensure bay edges don't cross wildly or fold into skewed needles
            aspect_ratio = side_h / max(1.0, 0.5 * (top_w + bot_w))
            is_degenerate_quad = (
                min_edge_w < 0.025 * w
                or side_h > 0.65 * h
                or aspect_ratio < 0.45
                or aspect_ratio > 5.0
            )
            if is_degenerate_quad:
                reasons.append(f"DEGENERATE_QUAD_DIMENSIONS:w={min_edge_w:.1f},h={side_h:.1f}")
            if mean_rail_sup < 0.22:
                reasons.append(f"INSUFFICIENT_RAIL_SUPPORT:mean={mean_rail_sup:.2f}")
            if is_moving_or_cut:
                reasons.append(
                    "SCENE_CUT_DETECTED" if motion_class == "SCENE_CUTS" else "CAMERA_MOVEMENT_DETECTED"
                )

            if not geom_ok or area_norm < cfg.min_candidate_area_norm or area_norm > cfg.max_candidate_area_norm or mean_rail_sup < 0.22 or is_degenerate_quad:
                status = STATUS_REJECTED
                quality = QUALITY_AMBIGUOUS
            elif (
                is_moving_or_cut
                or left_inf
                or right_inf
                or min_rail_sup < cfg.min_proposed_rail_support
                or vis_label == VISIBILITY_PARTIAL
                or score < cfg.min_proposed_score
            ):
                status = STATUS_NEEDS_REVIEW
                quality = (
                    QUALITY_INCOMPLETE
                    if (left_inf or right_inf or min_rail_sup < cfg.min_proposed_rail_support)
                    else QUALITY_MODERATE
                )
            else:
                status = STATUS_PROPOSED
                quality = QUALITY_STRONG if mean_rail_sup >= 0.55 and vis_label == VISIBILITY_CLEAR else QUALITY_MODERATE

            raw_candidates.append(SpaceCandidate(
                candidate_id=cand_id,
                row_id=row_id,
                polygon_norm=validated_norm if validated_norm is not None else poly_norm,
                polygon_px=poly_px_int,
                area_px=area_px,
                area_norm=area_norm,
                geometry_valid=geom_ok,
                geometry_reason=geom_reason,
                visibility=vis_label,
                boundary_quality=quality,
                evidence_timestamps=timestamps,
                proposal_score=score,
                score_method=SCORE_METHOD_DESCRIPTION,
                status=status,
                edge_support={
                    "left_rail": left_sup,
                    "right_rail": right_sup,
                    "top_boundary": top_sup,
                    "bottom_boundary": bot_sup,
                    "spine_edge": spine_sup,
                },
                review_reasons=reasons,
            ))

    # Deduplicate / reject significantly overlapping candidates (keep higher score)
    sorted_by_score = sorted(
        raw_candidates,
        key=lambda c: (0 if c.status == STATUS_REJECTED else 1, c.proposal_score),
        reverse=True,
    )
    accepted_active: List[SpaceCandidate] = []
    for cand in sorted_by_score:
        if cand.status == STATUS_REJECTED or not cand.geometry_valid:
            continue
        overlapped_with: Optional[str] = None
        for kept in accepted_active:
            iou = _polygon_iou_px(cand.polygon_norm, kept.polygon_norm, w, h)
            if iou > cfg.max_candidate_overlap_iou:
                overlapped_with = f"{kept.candidate_id} (IoU={iou:.2f})"
                break
        if overlapped_with is not None:
            cand.status = STATUS_REJECTED
            cand.boundary_quality = QUALITY_AMBIGUOUS
            cand.review_reasons.append(f"OVERLAPS_HIGHER_SCORE_CANDIDATE:{overlapped_with}")
        else:
            accepted_active.append(cand)

    # Re-sort chronologically by top-to-bottom row then left-to-right and assign clean IDs
    raw_candidates.sort(
        key=lambda c: (
            round(min(p[1] for p in c.polygon_norm) / 0.08) * 0.08,
            min(p[0] for p in c.polygon_norm),
        )
    )
    for idx, c in enumerate(raw_candidates, start=1):
        c.candidate_id = f"CANDIDATE-{idx:03d}"

    # Associate verified stationary vehicles on the composite frame to detected bay polygons
    # without ever fabricating vehicles inside unobserved/empty bays.
    active_mappings = [
        {"slot_code": c.candidate_id, "polygon": c.polygon_norm}
        for c in raw_candidates
        if c.status != STATUS_REJECTED and c.geometry_valid
    ]
    if static_yolo_reliable and active_mappings:
        from ai.polygon_matcher import associate_vehicles_to_slots
        assoc_map, _ = associate_vehicles_to_slots(
            (h, w),
            active_mappings,
            static_vehicle_dets,
            min_confidence=0.25,
            min_footprint_overlap=0.14,
            expected_frame_size=(w, h),
            allow_proportional_frame_scaling=False,
        )
        for c in raw_candidates:
            if c.status == STATUS_REJECTED or not c.geometry_valid:
                c.ai_occupancy_state = "UNKNOWN"
                continue
            matched = assoc_map.get(c.candidate_id) or []
            if matched:
                top_v = max(matched, key=lambda d: float(d.get("confidence") or 0.0))
                c.ai_occupancy_state = "OCCUPIED"
                c.detected_vehicle_class = str(top_v.get("class") or "car")
                c.detected_vehicle_confidence = round(float(top_v.get("confidence") or 0.0), 4)
            elif c.visibility == VISIBILITY_CLEAR:
                c.ai_occupancy_state = "AVAILABLE"
            else:
                c.ai_occupancy_state = "UNKNOWN"

    return DiscoveryResult(
        source_video=source_label,
        video_sha256=video_sha256,
        frame_width=w,
        frame_height=h,
        sampled_frames_count=len(frames),
        sampled_timestamps=timestamps,
        raw_line_segments_count=len(raw_segs_raw),
        diagonal_segments=long_diag,
        spine_segments=major_spines,
        row_summaries=row_summaries,
        candidates=raw_candidates,
        config=cfg,
        median_frame=median_bgr,
        tophat_map=tophat_map,
        temporal_line_mask=temporal_mask_clean,
        suitability=suitability,
        requires_admin_assisted_mapping=bool(requires_assisted or not any(c.status != STATUS_REJECTED for c in raw_candidates)),
    )


def discover_parking_spaces_from_video(
    video_path: str,
    *,
    config: Optional[DiscoveryConfig] = None,
    expected_sha256: Optional[str] = None,
) -> DiscoveryResult:
    """
    Decode deterministic evenly spaced temporal frames from an offline video
    file using VideoReplayer and run parking-space boundary discovery.
    """
    cfg = config or DiscoveryConfig()
    props = probe_video(video_path)
    step = max(1, props.total_frames // max(1, cfg.sample_count))
    replayer = VideoReplayer(video_path, sample_every_n_frames=step, expected_sha256=expected_sha256)
    sampled = [(rf.timestamp_seconds, rf.frame) for rf in replayer.replay()][: max(1, cfg.sample_count)]
    return discover_parking_spaces_from_frames(
        sampled,
        source_label=props.path,
        video_sha256=props.sha256,
        config=cfg,
    )


# ---------------------------------------------------------------------------
# Stage 4: Administrator Review Simulation (No DB writes)
# ---------------------------------------------------------------------------

class AdminReviewSimulation:
    """
    Offline administrator review workflow simulation.
    Allows accepting, rejecting, or correcting candidate polygons with strict
    geometry validation while preserving immutable original discovery outputs.
    """

    def __init__(self, discovery_result: DiscoveryResult):
        self.discovery = discovery_result
        self.decisions: Dict[str, Dict[str, Any]] = {}
        self.audit_log: List[Dict[str, Any]] = []
        for c in discovery_result.candidates:
            self.decisions[c.candidate_id] = {
                "candidate_id": c.candidate_id,
                "original_status": c.status,
                "admin_action": (
                    "AUTO_REJECTED" if c.status == STATUS_REJECTED else "PENDING_REVIEW"
                ),
                "original_polygon_norm": copy.deepcopy(c.polygon_norm),
                "working_polygon_norm": copy.deepcopy(c.polygon_norm),
                "proposal_score": round(c.proposal_score, 4),
                "notes": None,
            }

    def accept(self, candidate_id: str, note: Optional[str] = None) -> None:
        item = self.decisions[candidate_id]
        ok, _, reason = validate_polygon_coordinates(
            item["working_polygon_norm"],
            frame_shape=(self.discovery.frame_height, self.discovery.frame_width, 3),
        )
        if not ok:
            raise ValueError(f"Cannot accept invalid geometry for {candidate_id}: {reason}")
        item["admin_action"] = "ACCEPTED"
        item["notes"] = note
        self.audit_log.append({"action": "ACCEPT", "candidate_id": candidate_id, "note": note})

    def reject(self, candidate_id: str, reason: str) -> None:
        item = self.decisions[candidate_id]
        item["admin_action"] = "REJECTED"
        item["notes"] = reason
        self.audit_log.append({"action": "REJECT", "candidate_id": candidate_id, "reason": reason})

    def correct_polygon(self, candidate_id: str, new_polygon_norm: List[List[float]], note: Optional[str] = None) -> None:
        ok, validated, reason = validate_polygon_coordinates(
            new_polygon_norm,
            frame_shape=(self.discovery.frame_height, self.discovery.frame_width, 3),
            expected_frame_size=(self.discovery.frame_width, self.discovery.frame_height),
            allow_proportional_frame_scaling=False,
        )
        if not ok or validated is None:
            raise ValueError(f"Corrected polygon rejected for {candidate_id}: {reason}")
        item = self.decisions[candidate_id]
        item["working_polygon_norm"] = validated
        item["admin_action"] = "CORRECTED_AND_ACCEPTED"
        item["notes"] = note
        # Original discovered geometry remains untouched in item["original_polygon_norm"]
        self.audit_log.append({"action": "CORRECT", "candidate_id": candidate_id, "note": note})

    def export_summary(self) -> Dict[str, Any]:
        counts: Dict[str, int] = {}
        for d in self.decisions.values():
            counts[d["admin_action"]] = counts.get(d["admin_action"], 0) + 1
        approved = [
            {
                "temp_candidate_id": d["candidate_id"],
                "polygon_norm": d["working_polygon_norm"],
                "action": d["admin_action"],
            }
            for d in self.decisions.values()
            if d["admin_action"] in ("ACCEPTED", "CORRECTED_AND_ACCEPTED")
        ]
        return {
            "source_video": os.path.basename(self.discovery.source_video),
            "counts": counts,
            "approved_count": len(approved),
            "approved_polygons": approved,
            "decisions": list(self.decisions.values()),
            "audit_log": self.audit_log,
        }


# ---------------------------------------------------------------------------
# Stage 5: Post-Discovery Reference Polygon Comparison (Strictly Post-Hoc)
# ---------------------------------------------------------------------------

def compare_with_reference_polygons(
    discovery_result: DiscoveryResult,
    reference_polygons: Sequence[Dict[str, Any]],
) -> List[Dict[str, Any]]:
    """
    Independently compare discovered candidates against manually calibrated
    reference polygons AFTER discovery completes (experimental sanity check only).
    """
    w = discovery_result.frame_width
    h = discovery_result.frame_height
    eligible = [c for c in discovery_result.candidates if c.geometry_valid and c.status != STATUS_REJECTED]

    comparisons: List[Dict[str, Any]] = []
    for ref in reference_polygons:
        ref_code = str(ref["slot_code"])
        ref_poly = ref["polygon"]
        ref_pts = np.array([[p[0] * w, p[1] * h] for p in ref_poly], dtype=np.float64)
        ref_centroid = np.mean(ref_pts, axis=0)

        best_cand: Optional[SpaceCandidate] = None
        best_iou = 0.0
        overlapping_cands: List[str] = []

        for c in eligible:
            iou = _polygon_iou_px(c.polygon_norm, ref_poly, w, h)
            if iou > 0.05:
                overlapping_cands.append(f"{c.candidate_id} (IoU={iou:.3f})")
            if iou > best_iou:
                best_iou = iou
                best_cand = c

        if best_cand is not None:
            cand_pts = np.array([[p[0] * w, p[1] * h] for p in best_cand.polygon_norm], dtype=np.float64)
            cand_centroid = np.mean(cand_pts, axis=0)
            centroid_disp_px = float(math.hypot(*(cand_centroid - ref_centroid)))
            # Pairwise nearest-vertex displacement
            vert_dists = [
                min(float(math.hypot(*(cp - rp))) for cp in cand_pts)
                for rp in ref_pts
            ]
            comparisons.append({
                "reference_slot_code": ref_code,
                "matched_candidate_id": best_cand.candidate_id,
                "matched_status": best_cand.status,
                "polygon_iou": round(best_iou, 4),
                "centroid_displacement_px": round(centroid_disp_px, 2),
                "mean_vertex_displacement_px": round(float(np.mean(vert_dists)), 2),
                "overlapping_candidates": overlapping_cands,
                "alignment_assessment": (
                    "GOOD_ALIGNMENT" if best_iou >= 0.65
                    else ("PARTIAL_ALIGNMENT" if best_iou >= 0.40 else "POOR_ALIGNMENT")
                ),
            })
        else:
            comparisons.append({
                "reference_slot_code": ref_code,
                "matched_candidate_id": None,
                "matched_status": None,
                "polygon_iou": 0.0,
                "centroid_displacement_px": None,
                "mean_vertex_displacement_px": None,
                "overlapping_candidates": overlapping_cands,
                "alignment_assessment": "MISSED_BY_DISCOVERY",
            })

    return comparisons


# ---------------------------------------------------------------------------
# Stage 6: Visual & Document Deliverable Writers
# ---------------------------------------------------------------------------

def save_discovery_deliverables(
    result: DiscoveryResult,
    output_dir: str,
    *,
    reference_comparison: Optional[List[Dict[str, Any]]] = None,
    admin_review: Optional[AdminReviewSimulation] = None,
) -> Dict[str, str]:
    """
    Render and write all 9 required deliverables under output_dir, preserving
    the exact original source frame resolution (e.g. 546x360) for visual frames.
    """
    os.makedirs(output_dir, exist_ok=True)
    h, w = result.frame_height, result.frame_width
    base_frame = result.median_frame if result.median_frame is not None else np.zeros((h, w, 3), dtype=np.uint8)
    paths: Dict[str, str] = {}

    # 1. Original representative frame (exact resolution preserved)
    p1 = os.path.join(output_dir, "01_original_representative_frame.png")
    cv2.imwrite(p1, base_frame)
    paths["original_frame"] = p1

    # 2. Parking-line detection visualization (top-hat + stable mask composite at 546x360)
    p2 = os.path.join(output_dir, "02_parking_line_detection.png")
    line_vis = cv2.cvtColor(result.tophat_map, cv2.COLOR_GRAY2BGR) if result.tophat_map is not None else base_frame.copy()
    if result.temporal_line_mask is not None:
        line_vis[result.temporal_line_mask > 0] = (0, 255, 255)
    cv2.imwrite(p2, line_vis)
    paths["line_detection"] = p2

    # 3. Line-segment grouping visualization (diagonals by family + horizontal spines)
    p3 = os.path.join(output_dir, "03_line_segment_grouping.png")
    grp_vis = base_frame.copy()
    fam_colors = {"FAM-1": (0, 255, 255), "FAM-2": (255, 220, 0)}
    for sp in result.spine_segments:
        cv2.line(grp_vis, (int(round(sp.x1)), int(round(sp.y1))), (int(round(sp.x2)), int(round(sp.y2))), (255, 100, 0), 2)
    for dg in result.diagonal_segments:
        col = fam_colors.get(dg.group_id or "", (0, 200, 120))
        cv2.line(grp_vis, (int(round(dg.x1)), int(round(dg.y1))), (int(round(dg.x2)), int(round(dg.y2))), col, 2)
    cv2.imwrite(p3, grp_vis)
    paths["line_grouping"] = p3

    # 4. Candidate polygon visualization (PROPOSED=green, NEEDS_REVIEW=amber, REJECTED omitted)
    p4 = os.path.join(output_dir, "04_candidate_polygons.png")
    poly_vis = base_frame.copy()
    for c in result.candidates:
        if c.status == STATUS_REJECTED:
            continue
        col = (0, 220, 80) if c.status == STATUS_PROPOSED else (0, 180, 255)
        pts = np.array(c.polygon_px, dtype=np.int32)
        cv2.polylines(poly_vis, [pts], True, col, 2)
    cv2.imwrite(p4, poly_vis)
    paths["candidate_polygons"] = p4

    # 5. Candidate IDs and heuristic proposal scores
    p5 = os.path.join(output_dir, "05_candidate_ids_and_scores.png")
    score_vis = poly_vis.copy()
    for s_idx, c in enumerate(result.candidates):
        if c.status == STATUS_REJECTED:
            continue
        pts = np.array(c.polygon_px, dtype=np.int32)
        cx = int(np.mean(pts[:, 0]))
        cy = int(np.mean(pts[:, 1])) + (-6 if s_idx % 2 == 0 else 6)
        short_id = c.candidate_id.replace("CANDIDATE-", "C")
        lbl = f"{short_id}:{c.proposal_score:.2f}"
        col = (0, 230, 80) if c.status == STATUS_PROPOSED else (0, 190, 255)
        cv2.rectangle(score_vis, (max(0, cx - 22), max(0, cy - 8)), (min(w - 1, cx + 22), min(h - 1, cy + 5)), (15, 15, 15), -1)
        cv2.putText(score_vis, lbl, (max(1, cx - 20), min(h - 3, cy + 2)), cv2.FONT_HERSHEY_SIMPLEX, 0.27, col, 1, cv2.LINE_AA)
    cv2.imwrite(p5, score_vis)
    paths["candidate_scores"] = p5

    # 6. Rejected & NEEDS_REVIEW candidates visualization
    p6 = os.path.join(output_dir, "06_rejected_and_review_candidates.png")
    rej_vis = base_frame.copy()
    for c in result.candidates:
        if c.status == STATUS_NEEDS_REVIEW:
            col = (0, 180, 255)
        elif c.status == STATUS_REJECTED:
            col = (40, 40, 240)
        else:
            continue
        pts = np.array(c.polygon_px, dtype=np.int32)
        cv2.polylines(rej_vis, [pts], True, col, 2)
        cx = int(np.mean(pts[:, 0]))
        cy = int(np.mean(pts[:, 1]))
        short_id = c.candidate_id.replace("CANDIDATE-", "C")
        tag = f"{short_id}:{'REV' if c.status == STATUS_NEEDS_REVIEW else 'REJ'}"
        cv2.putText(rej_vis, tag, (max(1, cx - 18), min(h - 3, cy)), cv2.FONT_HERSHEY_SIMPLEX, 0.28, col, 1, cv2.LINE_AA)
    cv2.imwrite(p6, rej_vis)
    paths["rejected_review"] = p6

    # 7. Final consolidated parking layout (admin-ready preview with counts HUD inside asphalt or crisp legend)
    p7 = os.path.join(output_dir, "07_final_consolidated_layout.png")
    cons_vis = base_frame.copy()
    for c in result.candidates:
        if c.status == STATUS_REJECTED:
            continue
        col = (0, 220, 80) if c.status == STATUS_PROPOSED else (0, 180, 255)
        pts = np.array(c.polygon_px, dtype=np.int32)
        overlay = cons_vis.copy()
        cv2.fillPoly(overlay, [pts], col)
        cv2.addWeighted(overlay, 0.22, cons_vis, 0.78, 0, cons_vis)
        cv2.polylines(cons_vis, [pts], True, col, 2)
        cx = int(np.mean(pts[:, 0]))
        cy = int(np.mean(pts[:, 1]))
        short_id = c.candidate_id.replace("CANDIDATE-", "C")
        cv2.putText(cons_vis, short_id, (max(1, cx - 10), min(h - 4, cy + 3)), cv2.FONT_HERSHEY_SIMPLEX, 0.30, (255, 255, 255), 1, cv2.LINE_AA)
    hud = cons_vis.copy()
    cv2.rectangle(hud, (0, h - 18), (w, h), (15, 15, 20), -1)
    cv2.addWeighted(hud, 0.80, cons_vis, 0.20, 0, cons_vis)
    hud_txt = (
        f"Space Discovery | PROPOSED={len(result.proposed_candidates)} "
        f"| NEEDS_REVIEW={len(result.needs_review_candidates)} "
        f"| REJECTED={len(result.rejected_candidates)} | Active={len(result.proposed_candidates) + len(result.needs_review_candidates)}"
    )
    cv2.putText(cons_vis, hud_txt, (6, h - 5), cv2.FONT_HERSHEY_SIMPLEX, 0.32, (255, 255, 255), 1, cv2.LINE_AA)
    cv2.imwrite(p7, cons_vis)
    paths["consolidated_layout"] = p7

    # 8. JSON candidate manifest (including admin simulation & reference comparison if supplied)
    p8 = os.path.join(output_dir, "08_candidate_manifest.json")
    manifest_payload = result.to_manifest_dict()
    if admin_review is not None:
        manifest_payload["admin_review_simulation"] = admin_review.export_summary()
    if reference_comparison is not None:
        manifest_payload["post_discovery_reference_comparison"] = reference_comparison
    with open(p8, "w", encoding="utf-8") as fh:
        json.dump(manifest_payload, fh, indent=2)
    paths["candidate_manifest_json"] = p8

    # 9. Markdown discovery report
    p9 = os.path.join(output_dir, "09_discovery_report.md")
    lines = [
        "# BayPilot AI Parking-Space Discovery Prototype Report",
        "",
        f"**Source video:** `{os.path.basename(result.source_video)}`  ",
        f"**Video SHA-256:** `{result.video_sha256 or 'N/A'}`  ",
        f"**Dimensions:** {w} × {h}  ",
        f"**Sampled temporal frames:** {result.sampled_frames_count}  ",
        "",
        "## Summary Counts",
        "",
        "| Metric | Count |",
        "| :--- | :---: |",
        f"| Total candidates generated | {len(result.candidates)} |",
        f"| Geometry-valid candidates | {sum(1 for c in result.candidates if c.geometry_valid)} |",
        f"| `PROPOSED` | {len(result.proposed_candidates)} |",
        f"| `NEEDS_REVIEW` | {len(result.needs_review_candidates)} |",
        f"| `REJECTED` | {len(result.rejected_candidates)} |",
        f"| Diagonal rails grouped | {len(result.diagonal_segments)} |",
        f"| Spine lines detected | {len(result.spine_segments)} |",
        "",
        "## Heuristic Score Definition",
        "",
        f"`{SCORE_METHOD_DESCRIPTION}`",
        "",
        "> Scores are heuristic geometric line-support indicators — NOT calibrated probabilities.",
        "",
        "## Discovered Candidates",
        "",
        "| ID | Row | Status | Valid | Area (norm) | Visibility | Quality | Heuristic Score | Notes |",
        "| :--- | :--- | :--- | :---: | :---: | :--- | :--- | :---: | :--- |",
    ]
    for c in result.candidates:
        lines.append(
            f"| `{c.candidate_id}` | `{c.row_id}` | **{c.status}** | {'Yes' if c.geometry_valid else 'No'} | "
            f"{c.area_norm:.4f} | {c.visibility} | {c.boundary_quality} | {c.proposal_score:.3f} | "
            f"{', '.join(c.review_reasons) if c.review_reasons else '—'} |"
        )
    if reference_comparison:
        lines += [
            "",
            "## Post-Discovery Reference Polygon Comparison (Experimental Sanity Check)",
            "",
            "| Reference | Matched Candidate | Status | Polygon IoU | Centroid Shift (px) | Mean Vertex Shift (px) | Assessment |",
            "| :--- | :--- | :--- | :---: | :---: | :---: | :--- |",
        ]
        for rc in reference_comparison:
            lines.append(
                f"| `{rc['reference_slot_code']}` | `{rc['matched_candidate_id'] or 'NONE'}` | {rc['matched_status'] or '—'} | "
                f"{rc['polygon_iou']:.4f} | {rc['centroid_displacement_px']} | {rc['mean_vertex_displacement_px']} | **{rc['alignment_assessment']}** |"
            )
    if admin_review is not None:
        adm = admin_review.export_summary()
        lines += [
            "",
            "## Administrator Review Simulation",
            "",
            f"- Action counts: `{adm['counts']}`",
            f"- Approved final polygons: `{adm['approved_count']}`",
        ]
    with open(p9, "w", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + "\n")
    paths["discovery_report_md"] = p9

    return paths
