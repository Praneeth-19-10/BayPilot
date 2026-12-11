"""
1-to-1 ground-truth polygon matching and quantitative metrics for parking bay discovery.

Computes exact Precision, Recall, Mean/Median IoU, IoU >= 0.70 rate, False Positives,
Missed Spaces (False Negatives), Duplicates, Invalid Polygons, and separates
CLEARLY_VISIBLE vs PARTIALLY_OCCLUDED ground-truth bays.
"""
from __future__ import annotations

import json
import math
import os
import statistics
from typing import Any, Dict, List, Optional, Sequence, Tuple

import cv2
import numpy as np

from ai.polygon_matcher import validate_polygon_coordinates


def compute_polygon_iou_px(
    poly_a: Sequence[Sequence[float]],
    poly_b: Sequence[Sequence[float]],
    width: int,
    height: int,
) -> float:
    if width <= 0 or height <= 0 or len(poly_a) < 3 or len(poly_b) < 3:
        return 0.0
    a_arr = np.round(np.asarray(poly_a, dtype=np.float32)).astype(np.int32)
    b_arr = np.round(np.asarray(poly_b, dtype=np.float32)).astype(np.int32)
    mask_a = np.zeros((height, width), dtype=np.uint8)
    mask_b = np.zeros((height, width), dtype=np.uint8)
    cv2.fillPoly(mask_a, [a_arr], 1)
    cv2.fillPoly(mask_b, [b_arr], 1)
    inter = int(np.count_nonzero((mask_a > 0) & (mask_b > 0)))
    if inter <= 0:
        return 0.0
    union = int(np.count_nonzero((mask_a > 0) | (mask_b > 0)))
    return float(inter / union) if union > 0 else 0.0


def evaluate_predictions_against_gt(
    predicted_polygons_norm_or_px: Sequence[Dict[str, Any]],
    gt_bays: Sequence[Dict[str, Any]],
    frame_width: int,
    frame_height: int,
    *,
    match_iou_threshold: float = 0.50,
    duplicate_iou_threshold: float = 0.35,
    high_iou_threshold: float = 0.70,
    exclude_statuses: Tuple[str, ...] = ("REJECTED",),
) -> Dict[str, Any]:
    """
    Evaluate predicted parking bay polygons with strict 1-to-1 greedy highest-IoU assignment.

    Expected prediction dicts:
      {"id": str, "status": str, "polygon_norm": [[x,y], ...]} or {"polygon_px": [[x,y], ...]}
    Expected GT dicts:
      {"gt_id": str, "visibility": "CLEARLY_VISIBLE"|"PARTIALLY_OCCLUDED", "polygon_px": [[x,y], ...]}
    """
    active_preds: List[Dict[str, Any]] = []
    invalid_polygons: List[Dict[str, Any]] = []

    for idx, pred in enumerate(predicted_polygons_norm_or_px):
        status = str(pred.get("status", "PROPOSED"))
        if status in exclude_statuses:
            continue
        pid = str(pred.get("candidate_id") or pred.get("id") or f"PRED-{idx+1}")
        poly_norm = pred.get("polygon_norm")
        poly_px = pred.get("polygon_px")
        if poly_px is not None and poly_norm is None:
            poly_norm = [[float(p[0]) / max(1, frame_width), float(p[1]) / max(1, frame_height)] for p in poly_px]
        if poly_norm is None:
            invalid_polygons.append({"id": pid, "reason": "MISSING_POLYGON"})
            continue

        valid, _, reason = validate_polygon_coordinates(poly_norm)
        if not valid:
            invalid_polygons.append({"id": pid, "reason": reason or "INVALID_GEOMETRY"})
            continue

        px_pts = [[float(p[0]) * frame_width, float(p[1]) * frame_height] for p in poly_norm]
        active_preds.append({
            "id": pid,
            "status": status,
            "polygon_px": px_pts,
            "polygon_norm": poly_norm,
        })

    # Detect duplicate / overlapping predicted polygons among active outputs
    duplicate_pairs: List[Dict[str, Any]] = []
    for i in range(len(active_preds)):
        for j in range(i + 1, len(active_preds)):
            p_iou = compute_polygon_iou_px(
                active_preds[i]["polygon_px"],
                active_preds[j]["polygon_px"],
                frame_width,
                frame_height,
            )
            if p_iou >= duplicate_iou_threshold:
                duplicate_pairs.append({
                    "pred_a": active_preds[i]["id"],
                    "pred_b": active_preds[j]["id"],
                    "iou": round(p_iou, 4),
                })

    # Build normalized GT list
    gt_items: List[Dict[str, Any]] = []
    for g in gt_bays:
        g_px = g.get("polygon_px")
        if g_px is None and g.get("polygon_norm") is not None:
            g_px = [[float(p[0]) * frame_width, float(p[1]) * frame_height] for p in g["polygon_norm"]]
        gt_items.append({
            "gt_id": str(g["gt_id"]),
            "visibility": str(g.get("visibility", "CLEARLY_VISIBLE")),
            "clipped": bool(g.get("clipped", False)),
            "polygon_px": g_px,
        })

    # Compute all pairwise IoUs and run greedy optimal 1-to-1 matching
    pair_scores: List[Tuple[float, int, int]] = []
    iou_matrix: Dict[Tuple[int, int], float] = {}
    for pi, pred in enumerate(active_preds):
        for gi, gt in enumerate(gt_items):
            iou = compute_polygon_iou_px(pred["polygon_px"], gt["polygon_px"], frame_width, frame_height)
            iou_matrix[(pi, gi)] = iou
            if iou >= match_iou_threshold:
                pair_scores.append((iou, pi, gi))

    pair_scores.sort(key=lambda item: item[0], reverse=True)
    matched_preds: Dict[int, Tuple[int, float]] = {}
    matched_gts: Dict[int, Tuple[int, float]] = {}

    for iou, pi, gi in pair_scores:
        if pi in matched_preds or gi in matched_gts:
            continue
        matched_preds[pi] = (gi, iou)
        matched_gts[gi] = (pi, iou)

    # Secondary overlapping hits (multiple predictions hitting the same GT bay)
    extra_gt_duplicates: List[Dict[str, Any]] = []
    for pi, pred in enumerate(active_preds):
        if pi in matched_preds:
            continue
        for gi, gt in enumerate(gt_items):
            iou = iou_matrix[(pi, gi)]
            if iou >= duplicate_iou_threshold:
                extra_gt_duplicates.append({
                    "pred_id": pred["id"],
                    "gt_id": gt["gt_id"],
                    "iou": round(iou, 4),
                })
                break

    def _summarize(subset_indices: List[int], label: str) -> Dict[str, Any]:
        sub_matches = [matched_gts[gi][1] for gi in subset_indices if gi in matched_gts]
        gt_count = len(subset_indices)
        tp = len(sub_matches)
        fn = gt_count - tp
        recall = (tp / gt_count) if gt_count > 0 else 0.0
        mean_iou = statistics.mean(sub_matches) if sub_matches else 0.0
        median_iou = statistics.median(sub_matches) if sub_matches else 0.0
        high_iou_frac = (sum(1 for v in sub_matches if v >= high_iou_threshold) / tp) if tp > 0 else 0.0
        missed_ids = [gt_items[gi]["gt_id"] for gi in subset_indices if gi not in matched_gts]
        return {
            "subset": label,
            "gt_count": gt_count,
            "matched_count": tp,
            "missed_count": fn,
            "recall": round(recall, 4),
            "mean_matched_iou": round(mean_iou, 4),
            "median_matched_iou": round(median_iou, 4),
            "high_iou_ge_0_70_rate": round(high_iou_frac, 4),
            "missed_gt_ids": missed_ids,
        }

    clear_idx = [i for i, g in enumerate(gt_items) if g["visibility"] == "CLEARLY_VISIBLE"]
    occ_idx = [i for i, g in enumerate(gt_items) if g["visibility"] != "CLEARLY_VISIBLE"]
    all_idx = list(range(len(gt_items)))

    tp_total = len(matched_preds)
    fp_total = len(active_preds) - tp_total
    precision = (tp_total / len(active_preds)) if active_preds else 0.0

    # Precision restricted to clear subset (counting unmatched FPs that don't hit occluded GT either)
    fp_ids = [active_preds[pi]["id"] for pi in range(len(active_preds)) if pi not in matched_preds]
    # Also compute clear-only precision (preds whose centroid doesn't overlap an occluded GT bay >= 0.25)
    occ_matched_or_touching = 0
    for pi in range(len(active_preds)):
        if pi in matched_preds:
            gi, _ = matched_preds[pi]
            if gi in occ_idx:
                occ_matched_or_touching += 1
        else:
            for gi in occ_idx:
                if iou_matrix[(pi, gi)] >= 0.25:
                    occ_matched_or_touching += 1
                    break
    clear_pred_denom = max(0, len(active_preds) - occ_matched_or_touching)
    clear_tp = sum(1 for gi in clear_idx if gi in matched_gts)
    clear_precision = (clear_tp / clear_pred_denom) if clear_pred_denom > 0 else (1.0 if clear_tp == 0 and len(active_preds) == 0 else 0.0)

    matches_detail = [
        {
            "pred_id": active_preds[pi]["id"],
            "pred_status": active_preds[pi]["status"],
            "gt_id": gt_items[gi]["gt_id"],
            "visibility": gt_items[gi]["visibility"],
            "iou": round(iou, 4),
        }
        for pi, (gi, iou) in sorted(matched_preds.items(), key=lambda x: x[1][1], reverse=True)
    ]

    return {
        "predictions_evaluated": len(active_preds),
        "invalid_polygons_count": len(invalid_polygons),
        "invalid_polygons": invalid_polygons,
        "duplicate_pairs_count": len(duplicate_pairs),
        "duplicate_pairs": duplicate_pairs,
        "extra_gt_duplicates_count": len(extra_gt_duplicates),
        "extra_gt_duplicates": extra_gt_duplicates,
        "overall": {
            **_summarize(all_idx, "ALL_GT_BAYS"),
            "precision": round(precision, 4),
            "false_positives_count": fp_total,
            "false_positive_ids": fp_ids,
        },
        "clearly_visible": {
            **_summarize(clear_idx, "CLEARLY_VISIBLE"),
            "precision_excluding_occluded_hits": round(clear_precision, 4),
        },
        "partially_occluded": _summarize(occ_idx, "PARTIALLY_OCCLUDED"),
        "matches": matches_detail,
    }


def evaluate_discovery_result(result: Any, gt_json_path: str) -> Dict[str, Any]:
    with open(gt_json_path, "r", encoding="utf-8") as f:
        gt_doc = json.load(f)
    preds = [c.to_dict() for c in result.candidates]
    return {
        "video": gt_doc.get("video_file"),
        "source_dimensions": [result.frame_width, result.frame_height],
        "requires_admin_assisted_mapping": result.requires_admin_assisted_mapping,
        "suitability": result.suitability,
        **evaluate_predictions_against_gt(
            preds,
            gt_doc["bays"],
            result.frame_width,
            result.frame_height,
        ),
    }
