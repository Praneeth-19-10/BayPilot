"""
Comprehensive Visual Validation & Diagnostic Evidence Generator for BayPilot.

Produces all 10 standardized high-resolution PNG diagnostics, per-bay comparison tables,
quantitative 1-to-1 evaluation summaries, and transparent Markdown reports without
modifying production databases or mutating AI discovery thresholds.

Consistent color palette (BGR in OpenCV):
  - Green  (60, 215, 70)   : Matched / correctly detected bays
  - Red    (50, 55, 240)   : False-positive detections
  - Orange (0, 165, 255)   : Missed / uncertain ground-truth bays
  - Blue   (245, 165, 35)  : Reference ground-truth boundaries
"""
from __future__ import annotations

import csv
import json
import os
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional, Sequence, Tuple

import cv2
import numpy as np

from ai.evaluation.bay_gt_eval import compute_polygon_iou_px, evaluate_predictions_against_gt
from ai.evaluation.space_discovery import (
    DiscoveryConfig,
    DiscoveryResult,
    STATUS_NEEDS_REVIEW,
    STATUS_PROPOSED,
    STATUS_REJECTED,
    _detect_static_vehicle_boxes,
    discover_parking_spaces_from_video,
)
from ai.evaluation.video_replay import probe_video


COLOR_GREEN = (70, 215, 60)
COLOR_RED = (50, 55, 240)
COLOR_ORANGE = (0, 165, 255)
COLOR_BLUE = (245, 165, 35)
COLOR_BLUE_DIM = (205, 125, 35)
COLOR_CYAN = (235, 210, 40)
COLOR_WHITE = (245, 245, 245)
COLOR_BG_DARK = (24, 24, 28)


def _upscale_min_width(img: np.ndarray, min_width: int = 1092) -> Tuple[np.ndarray, float]:
    h, w = img.shape[:2]
    if w >= min_width:
        return img.copy(), 1.0
    scale = float(max(2, int(np.ceil(min_width / max(1, w)))))
    out = cv2.resize(img, (int(round(w * scale)), int(round(h * scale))), interpolation=cv2.INTER_CUBIC)
    return out, scale


def _draw_poly_filled(
    img: np.ndarray,
    poly_px: Sequence[Sequence[float]],
    color: Tuple[int, int, int],
    *,
    scale: float = 1.0,
    alpha: float = 0.20,
    thickness: int = 3,
    label: Optional[str] = None,
    sublabel: Optional[str] = None,
) -> None:
    pts = np.round(np.array(poly_px, dtype=np.float32) * scale).astype(np.int32)
    if len(pts) < 3:
        return
    if alpha > 0.0:
        overlay = img.copy()
        cv2.fillPoly(overlay, [pts], color)
        cv2.addWeighted(overlay, alpha, img, 1.0 - alpha, 0, img)
    cv2.polylines(img, [pts], True, color, thickness, cv2.LINE_AA)

    cx = int(np.mean(pts[:, 0]))
    cy = int(np.mean(pts[:, 1]))
    if label:
        _put_pill_text(img, label, (cx, cy - (7 if sublabel else 0)), color, scale_font=0.45)
    if sublabel:
        _put_pill_text(img, sublabel, (cx, cy + 12), COLOR_WHITE, scale_font=0.38)


def _put_pill_text(
    img: np.ndarray,
    text: str,
    center_xy: Tuple[int, int],
    text_color: Tuple[int, int, int],
    scale_font: float = 0.45,
) -> None:
    (tw, th), _ = cv2.getTextSize(text, cv2.FONT_HERSHEY_SIMPLEX, scale_font, 1)
    h, w = img.shape[:2]
    x = max(4, min(w - tw - 8, center_xy[0] - tw // 2))
    y = max(th + 6, min(h - 6, center_xy[1] + th // 2))
    cv2.rectangle(img, (x - 4, y - th - 4), (x + tw + 4, y + 4), COLOR_BG_DARK, -1)
    cv2.rectangle(img, (x - 4, y - th - 4), (x + tw + 4, y + 4), text_color, 1)
    cv2.putText(img, text, (x, y), cv2.FONT_HERSHEY_SIMPLEX, scale_font, text_color, 1, cv2.LINE_AA)


def _add_header_bar(img: np.ndarray, title: str, subtitle: str) -> np.ndarray:
    h, w = img.shape[:2]
    bar_h = 54
    out = np.zeros((h + bar_h, w, 3), dtype=np.uint8)
    out[:bar_h, :] = COLOR_BG_DARK
    out[bar_h:, :] = img
    cv2.line(out, (0, bar_h - 1), (w, bar_h - 1), (70, 70, 80), 1)
    cv2.putText(out, title, (14, 23), cv2.FONT_HERSHEY_SIMPLEX, 0.62, COLOR_WHITE, 1, cv2.LINE_AA)
    cv2.putText(out, subtitle, (14, 44), cv2.FONT_HERSHEY_SIMPLEX, 0.46, (185, 190, 200), 1, cv2.LINE_AA)
    return out


def generate_video_visual_diagnostics(
    video_path: str,
    gt_json_path: str,
    output_dir: str,
    *,
    config: Optional[DiscoveryConfig] = None,
) -> Dict[str, Any]:
    """
    Run offline discovery, perform strict 1-to-1 matching against verified GT,
    and write all 10 high-res visual PNGs plus per-bay comparison tables.
    """
    os.makedirs(output_dir, exist_ok=True)
    props = probe_video(video_path)
    res: DiscoveryResult = discover_parking_spaces_from_video(video_path, config=config)

    with open(gt_json_path, "r", encoding="utf-8") as f:
        gt_doc = json.load(f)

    # Scale GT polygons to discovery working dimensions cleanly
    gt_w = float(gt_doc.get("frame_width") or res.frame_width)
    gt_h = float(gt_doc.get("frame_height") or res.frame_height)
    sx = float(res.frame_width) / max(1.0, gt_w)
    sy = float(res.frame_height) / max(1.0, gt_h)

    gt_bays_scaled: List[Dict[str, Any]] = []
    for g in gt_doc.get("bays", []):
        pts_px = [[p[0] * sx, p[1] * sy] for p in g["polygon_px"]]
        gt_bays_scaled.append({
            **g,
            "polygon_px": pts_px,
        })

    preds = [c.to_dict() for c in res.candidates]
    eval_metrics = evaluate_predictions_against_gt(
        preds,
        gt_bays_scaled,
        res.frame_width,
        res.frame_height,
    )

    base_bgr = res.median_frame.copy() if res.median_frame is not None else np.zeros((res.frame_height, res.frame_width, 3), dtype=np.uint8)
    work_h, work_w = base_bgr.shape[:2]

    # 1) 01_original_frame.png
    img1, sc = _upscale_min_width(base_bgr)
    img1 = _add_header_bar(
        img1,
        f"01. Original Representative Frame - {os.path.basename(video_path)}",
        f"Source {props.width}x{props.height} @ {props.fps:.2f}fps ({props.total_frames} frames) | Motion: {res.suitability.get('motion_classification')} | Sampled: {res.sampled_frames_count}",
    )
    cv2.imwrite(os.path.join(output_dir, "01_original_frame.png"), img1)

    # 2) 02_preprocessed_frame.png (CLAHE L-normalized luminance + magenta overlay suppression visualization)
    lab = cv2.cvtColor(base_bgr, cv2.COLOR_BGR2LAB)
    L, A, B = cv2.split(lab)
    L_norm = cv2.createCLAHE(clipLimit=res.config.clahe_clip_limit, tileGridSize=(8, 8)).apply(L)
    chroma = np.sqrt((A.astype(np.float32) - 128.0) ** 2 + (B.astype(np.float32) - 128.0) ** 2)
    suppressed = chroma > res.config.max_overlay_chroma
    prep_bgr = cv2.cvtColor(L_norm, cv2.COLOR_GRAY2BGR)
    prep_bgr[suppressed] = (170, 50, 190)  # show suppressed chroma text/graphics cleanly
    img2, _ = _upscale_min_width(prep_bgr)
    img2 = _add_header_bar(
        img2,
        "02. Preprocessed Frame (CLAHE Luminance + Chroma Overlay Suppression)",
        "Magenta regions show high-chroma UI text/badges suppressed before line extraction",
    )
    cv2.imwrite(os.path.join(output_dir, "02_preprocessed_frame.png"), img2)

    # 3) 03_parking_line_detection.png
    line_vis = base_bgr.copy()
    if res.temporal_line_mask is not None:
        mask_idx = res.temporal_line_mask > 0
        line_vis[mask_idx] = (0, 225, 255)
    img3, sc = _upscale_min_width(line_vis)
    for sp in res.spine_segments:
        cv2.line(img3, (int(sp.x1 * sc), int(sp.y1 * sc)), (int(sp.x2 * sc), int(sp.y2 * sc)), COLOR_BLUE, 3, cv2.LINE_AA)
    for dg in res.diagonal_segments:
        cv2.line(img3, (int(dg.x1 * sc), int(dg.y1 * sc)), (int(dg.x2 * sc), int(dg.y2 * sc)), COLOR_GREEN, 2, cv2.LINE_AA)
    img3 = _add_header_bar(
        img3,
        "03. Parking-Line Detection & Grouping",
        f"Yellow=temporal paint mask | Green=grouped divider rails ({len(res.diagonal_segments)}) | Blue=row spines ({len(res.spine_segments)})",
    )
    cv2.imwrite(os.path.join(output_dir, "03_parking_line_detection.png"), img3)

    # 4) 04_vehicle_suppression_mask.png
    vboxes, vcore = _detect_static_vehicle_boxes(base_bgr, enabled=res.config.enable_yolo_suppression)
    veh_vis = base_bgr.copy()
    if np.any(vcore):
        overlay_m = veh_vis.copy()
        overlay_m[vcore > 0] = (190, 90, 210)
        cv2.addWeighted(overlay_m, 0.45, veh_vis, 0.55, 0, veh_vis)
    img4, sc = _upscale_min_width(veh_vis)
    for bx1, by1, bx2, by2 in vboxes:
        cv2.rectangle(img4, (int(bx1 * sc), int(by1 * sc)), (int(bx2 * sc), int(by2 * sc)), COLOR_ORANGE, 2)
    img4 = _add_header_bar(
        img4,
        "04. YOLOv8n Vehicle Suppression Mask",
        f"Orange=detected static vehicles ({len(vboxes)}) | Violet=inscribed ellipse chassis suppression (never creates bays)",
    )
    cv2.imwrite(os.path.join(output_dir, "04_vehicle_suppression_mask.png"), img4)

    # 5) 05_ai_generated_bays.png
    img5, sc = _upscale_min_width(base_bgr)
    for c in res.candidates:
        col = COLOR_GREEN if c.status == STATUS_PROPOSED else (COLOR_ORANGE if c.status == STATUS_NEEDS_REVIEW else COLOR_RED)
        _draw_poly_filled(
            img5, c.polygon_px, col, scale=sc, alpha=0.18,
            label=c.candidate_id.replace("CANDIDATE-", "C"),
            sublabel=f"{c.status[:4]} {c.proposal_score:.2f}",
        )
    img5 = _add_header_bar(
        img5,
        "05. AI-Generated Candidate Bays",
        f"Green=PROPOSED ({len(res.proposed_candidates)}) | Orange=NEEDS_REVIEW ({len(res.needs_review_candidates)}) | Red=REJECTED ({len(res.rejected_candidates)})",
    )
    cv2.imwrite(os.path.join(output_dir, "05_ai_generated_bays.png"), img5)

    # 6) 06_ground_truth_overlay.png (Consistent Blue)
    img6, sc = _upscale_min_width(base_bgr)
    for g in gt_bays_scaled:
        is_clr = g.get("visibility") == "CLEARLY_VISIBLE"
        _draw_poly_filled(
            img6, g["polygon_px"],
            COLOR_BLUE if is_clr else COLOR_BLUE_DIM,
            scale=sc,
            alpha=0.22 if is_clr else 0.10,
            thickness=3 if is_clr else 2,
            label=g["gt_id"],
            sublabel="CLEAR" if is_clr else "OCC",
        )
    img6 = _add_header_bar(
        img6,
        "06. Reference Ground-Truth Overlay (Blue)",
        f"Bright Blue=CLEARLY_VISIBLE ({eval_metrics['clearly_visible']['gt_count']}) | Dark Blue=PARTIALLY_OCCLUDED ({eval_metrics['partially_occluded']['gt_count']})",
    )
    cv2.imwrite(os.path.join(output_dir, "06_ground_truth_overlay.png"), img6)

    # Build match / FP / missed lookup sets
    matched_by_pred: Dict[str, Dict[str, Any]] = {m["pred_id"]: m for m in eval_metrics["matches"]}
    matched_by_gt: Dict[str, Dict[str, Any]] = {m["gt_id"]: m for m in eval_metrics["matches"]}
    fp_id_set = set(eval_metrics["overall"]["false_positive_ids"])
    cand_by_id = {c.candidate_id: c for c in res.candidates}
    gt_by_id = {g["gt_id"]: g for g in gt_bays_scaled}

    # 7) 07_matched_predictions.png (Green AI matched + Blue GT)
    img7, sc = _upscale_min_width(base_bgr)
    for m in eval_metrics["matches"]:
        g = gt_by_id[m["gt_id"]]
        c = cand_by_id[m["pred_id"]]
        _draw_poly_filled(img7, g["polygon_px"], COLOR_BLUE, scale=sc, alpha=0.08, thickness=2)
        _draw_poly_filled(
            img7, c.polygon_px, COLOR_GREEN, scale=sc, alpha=0.22, thickness=3,
            label=f"{m['gt_id']}",
            sublabel=f"IoU {m['iou']:.2f}",
        )
    img7 = _add_header_bar(
        img7,
        "07. Matched Predictions (Green=AI Predicted, Blue=Reference GT)",
        f"Matched: {len(eval_metrics['matches'])}/{len(gt_bays_scaled)} | Clear Precision: {eval_metrics['clearly_visible']['precision_excluding_occluded_hits']:.4f} | Mean Clear IoU: {eval_metrics['clearly_visible']['mean_matched_iou']:.4f}",
    )
    cv2.imwrite(os.path.join(output_dir, "07_matched_predictions.png"), img7)

    # 8) 08_false_positives.png (Red unmatched predictions)
    img8, sc = _upscale_min_width(base_bgr)
    for pid in eval_metrics["overall"]["false_positive_ids"]:
        c = cand_by_id.get(pid)
        if c is None:
            continue
        reason = "LOW_IOU"
        if "PARTIALLY_OCCLUDED_INTERIOR" in c.review_reasons:
            reason = "OCCLUDED_SHIFT"
        _draw_poly_filled(
            img8, c.polygon_px, COLOR_RED, scale=sc, alpha=0.28, thickness=3,
            label=c.candidate_id.replace("CANDIDATE-", "FP-C"),
            sublabel=reason,
        )
    img8 = _add_header_bar(
        img8,
        "08. False-Positive Polygons (Red)",
        f"Unmatched active predictions (IoU < 0.50 with GT): {len(fp_id_set)}",
    )
    cv2.imwrite(os.path.join(output_dir, "08_false_positives.png"), img8)

    # 9) 09_missed_spaces.png (Orange missed GT bays)
    img9, sc = _upscale_min_width(base_bgr)
    for gid in eval_metrics["overall"]["missed_gt_ids"]:
        g = gt_by_id.get(gid)
        if g is None:
            continue
        vis_tag = "CLEAR-MISS" if g.get("visibility") == "CLEARLY_VISIBLE" else "OCC-MISS"
        _draw_poly_filled(
            img9, g["polygon_px"], COLOR_ORANGE, scale=sc, alpha=0.26, thickness=3,
            label=gid,
            sublabel=vis_tag,
        )
    img9 = _add_header_bar(
        img9,
        "09. Missed Ground-Truth Spaces (Orange)",
        f"Missed total: {eval_metrics['overall']['missed_count']} (Clear missed: {eval_metrics['clearly_visible']['missed_count']}, Occluded missed: {eval_metrics['partially_occluded']['missed_count']})",
    )
    cv2.imwrite(os.path.join(output_dir, "09_missed_spaces.png"), img9)

    # 10) 10_final_accepted_mapping.png
    img10, sc = _upscale_min_width(base_bgr)
    for c in res.candidates:
        if c.status == STATUS_REJECTED:
            continue
        col = COLOR_GREEN if c.status == STATUS_PROPOSED else COLOR_ORANGE
        _draw_poly_filled(
            img10, c.polygon_px, col, scale=sc, alpha=0.22, thickness=3,
            label=c.candidate_id.replace("CANDIDATE-", "B"),
            sublabel="OK" if c.status == STATUS_PROPOSED else "REVIEW",
        )
    assisted_txt = (
        "MANUAL MAPPING REQUIRED (Camera motion / zero reliable auto bays)"
        if res.requires_admin_assisted_mapping
        else f"Proposed={len(res.proposed_candidates)}, Review={len(res.needs_review_candidates)}, Overall Prec={eval_metrics['overall']['precision']:.4f}"
    )
    img10 = _add_header_bar(img10, "10. Final Accepted / Review-Ready Layout", assisted_txt)
    cv2.imwrite(os.path.join(output_dir, "10_final_accepted_mapping.png"), img10)

    # Build complete per-bay comparison rows
    per_bay_rows: List[Dict[str, Any]] = []
    for g in gt_bays_scaled:
        gid = g["gt_id"]
        m = matched_by_gt.get(gid)
        if m is not None:
            c = cand_by_id[m["pred_id"]]
            per_bay_rows.append({
                "gt_id": gid,
                "visibility": g.get("visibility", "CLEARLY_VISIBLE"),
                "outcome": "MATCHED",
                "matched_pred_id": m["pred_id"],
                "pred_status": m["pred_status"],
                "proposal_score": round(c.proposal_score, 4),
                "iou": m["iou"],
            })
        else:
            # Find best IoU prediction even if below 0.50 match threshold for failure diagnosis
            best_iou = 0.0
            best_cid = None
            for c in res.candidates:
                if c.status == STATUS_REJECTED:
                    continue
                cand_px = [[p[0] * work_w, p[1] * work_h] for p in c.polygon_norm]
                iou = compute_polygon_iou_px(cand_px, g["polygon_px"], work_w, work_h)
                if iou > best_iou:
                    best_iou = iou
                    best_cid = c.candidate_id
            per_bay_rows.append({
                "gt_id": gid,
                "visibility": g.get("visibility", "CLEARLY_VISIBLE"),
                "outcome": "MISSED",
                "matched_pred_id": best_cid,
                "pred_status": cand_by_id[best_cid].status if best_cid else None,
                "proposal_score": round(cand_by_id[best_cid].proposal_score, 4) if best_cid else None,
                "iou": round(best_iou, 4),
            })

    # Write per-bay comparison JSON + CSV
    with open(os.path.join(output_dir, "per_bay_comparison.json"), "w", encoding="utf-8") as f:
        json.dump(per_bay_rows, f, indent=2)
    with open(os.path.join(output_dir, "per_bay_comparison.csv"), "w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=["gt_id", "visibility", "outcome", "matched_pred_id", "pred_status", "proposal_score", "iou"])
        writer.writeheader()
        writer.writerows(per_bay_rows)

    return {
        "video_file": os.path.basename(video_path),
        "video_metadata": {
            "width": props.width,
            "height": props.height,
            "fps": round(props.fps, 3),
            "total_frames": props.total_frames,
            "duration_seconds": round(props.duration_seconds, 2),
            "sha256": props.sha256,
        },
        "motion_classification": res.suitability.get("motion_classification"),
        "sampled_frames_count": res.sampled_frames_count,
        "sampled_timestamps": res.sampled_timestamps,
        "requires_admin_assisted_mapping": res.requires_admin_assisted_mapping,
        "evaluation": eval_metrics,
        "per_bay_comparison": per_bay_rows,
        "output_dir": output_dir,
        "images": [f"{i:02d}_{name}.png" for i, name in [
            (1, "original_frame"),
            (2, "preprocessed_frame"),
            (3, "parking_line_detection"),
            (4, "vehicle_suppression_mask"),
            (5, "ai_generated_bays"),
            (6, "ground_truth_overlay"),
            (7, "matched_predictions"),
            (8, "false_positives"),
            (9, "missed_spaces"),
            (10, "final_accepted_mapping"),
        ]],
    }
