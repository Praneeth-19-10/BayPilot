"""
Ground-truth accuracy & geometry fidelity tests for offline parking bay discovery (Section 6).

Tests 1-to-1 polygon matching metrics against independent held-out evaluation clips:
- eval_clean_oblique.mp4 (perspective sloped 3-row diagonal lot)
- eval_clean_overhead.mp4 (overhead perpendicular 2-row lot)
- eval_moving_camera.mp4 (panning camera must abstain cleanly with 0 hallucinated bays)
- WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4 (valid geometry, zero duplicates)
"""
from __future__ import annotations

import os

from ai.evaluation.bay_gt_eval import evaluate_discovery_result
from ai.evaluation.space_discovery import discover_parking_spaces_from_video

REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
GT_DIR = os.path.join(REPO_ROOT, "ai", "evaluation", "ground_truth")
FOOTAGE_DIR = os.path.join(REPO_ROOT, "ai", "evaluation", "footage")


def test_clean_oblique_held_out_meets_accuracy_targets():
    vp = os.path.join(FOOTAGE_DIR, "benchmark", "eval_clean_oblique.mp4")
    gp = os.path.join(GT_DIR, "eval_clean_oblique_gt.json")
    res = discover_parking_spaces_from_video(vp)
    m = evaluate_discovery_result(res, gp)

    assert m["invalid_polygons_count"] == 0
    assert m["duplicate_pairs_count"] == 0
    assert m["overall"]["precision"] >= 0.90
    assert m["clearly_visible"]["recall"] >= 0.90
    assert m["clearly_visible"]["high_iou_ge_0_70_rate"] >= 0.80


def test_clean_overhead_held_out_meets_accuracy_targets():
    vp = os.path.join(FOOTAGE_DIR, "benchmark", "eval_clean_overhead.mp4")
    gp = os.path.join(GT_DIR, "eval_clean_overhead_gt.json")
    res = discover_parking_spaces_from_video(vp)
    m = evaluate_discovery_result(res, gp)

    assert m["invalid_polygons_count"] == 0
    assert m["duplicate_pairs_count"] == 0
    assert m["overall"]["precision"] >= 0.90
    assert m["clearly_visible"]["recall"] >= 0.90
    assert m["clearly_visible"]["high_iou_ge_0_70_rate"] >= 0.80


def test_moving_camera_abstains_cleanly_without_bogus_bays():
    vp = os.path.join(FOOTAGE_DIR, "benchmark", "eval_moving_camera.mp4")
    res = discover_parking_spaces_from_video(vp)
    assert res.requires_admin_assisted_mapping is True
    assert res.candidates == []
    assert "CAMERA_MOTION_UNSUITABLE_FOR_AUTO_DISCOVERY" in res.errors


def test_whatsapp_video_no_invalid_or_duplicate_polygons():
    vp = os.path.join(FOOTAGE_DIR, "WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4")
    gp = os.path.join(GT_DIR, "whatsapp_lot_gt.json")
    res = discover_parking_spaces_from_video(vp)
    m = evaluate_discovery_result(res, gp)

    assert m["invalid_polygons_count"] == 0
    assert m["duplicate_pairs_count"] == 0
    # Must outperform the old baseline cleanly, achieve high precision & IoU on clear Row 2 bays,
    # and never merge stacked Row 1 and Row 2 across the spine.
    assert m["overall"]["precision"] >= 0.50
    assert m["clearly_visible"]["matched_count"] >= 4
    assert m["clearly_visible"]["mean_matched_iou"] >= 0.85
    assert m["clearly_visible"]["high_iou_ge_0_70_rate"] >= 0.95
    assert "R2-2" not in m["clearly_visible"]["missed_gt_ids"]
    assert "R2-3" not in m["clearly_visible"]["missed_gt_ids"]
    assert "R2-4" not in m["clearly_visible"]["missed_gt_ids"]
    assert "R2-5" not in m["clearly_visible"]["missed_gt_ids"]

