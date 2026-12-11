"""
Focused regression tests for Phase 4 optimizations & Phase 5 expanded tracking metrics:
  1. Vectorized ByteTrack cost matrix matches scalar `_associate_cost` identically.
  2. Tight-ROI polygon matching matches full-frame mask matching identically.
  3. CLEAR MOTA & IDF1 compute exact scores when GT boxes exist and stay `None` when unannotated.
  4. Multi-vehicle 8-scenario sequence (enter, aisle, dual park, stationary, obstacle occlusion recovery, exit) passes.
  5. Provisioned YOLOVehicleDetector cache reuses model cleanly without bypassing test monkeypatches.
"""
from __future__ import annotations

import os
import sys
import types

import cv2
import numpy as np

from ai.detector import YOLOVehicleDetector
from ai.evaluation.tracking_benchmark import _run_synthetic_multi_vehicle_occlusion_check
from ai.evaluation.tracking_eval import evaluate_replay_against_three_tasks
from ai.polygon_matcher import MultiFrameSlotMatcher, _get_compiled_slot_geometries, extract_vehicle_foreground_mask
from ai.tracker import ByteTrackVehicleTracker, _TrackState


def test_01_vectorized_bytetrack_cost_matrix_matches_scalar_reference():
    t1 = _TrackState(
        track_id=1,
        norm_box=(0.10, 0.20, 0.30, 0.45),
        confidence=0.90,
        vehicle_class="car",
        first_seen_frame=0,
        first_seen_timestamp=0.0,
        last_seen_frame=1,
        last_seen_timestamp=0.2,
        motion_state="STATIONARY",
    )
    t2 = _TrackState(
        track_id=2,
        norm_box=(0.50, 0.30, 0.72, 0.55),
        confidence=0.85,
        vehicle_class="truck",
        first_seen_frame=0,
        first_seen_timestamp=0.0,
        last_seen_frame=1,
        last_seen_timestamp=0.2,
        lost_frames=2,
        motion_state="MOVING",
    )
    t1.predict(0.2)
    t2.predict(0.2)

    dets = [
        ({}, (0.105, 0.205, 0.302, 0.452), 0.91, "car"),
        ({}, (0.56, 0.31, 0.78, 0.56), 0.80, "bus"),
        ({}, (0.85, 0.80, 0.96, 0.94), 0.75, "motorcycle"),
    ]
    limit = 0.90
    mat = ByteTrackVehicleTracker._compute_cost_matrix_vectorized([t1, t2], dets, limit)
    for r, tr in enumerate([t1, t2]):
        for c, (_, nb, _, cls) in enumerate(dets):
            raw = ByteTrackVehicleTracker._associate_cost(tr, nb, det_class=cls)
            expected = raw if raw <= limit else 9.9
            assert abs(float(mat[r, c]) - expected) < 1e-9


def test_02_roi_polygon_matcher_equals_full_frame_mask_and_absdiff_fg():
    h, w = 240, 320
    poly_norm = [[0.20, 0.25], [0.50, 0.25], [0.50, 0.65], [0.20, 0.65]]
    slots = [{"slot_code": "B1", "polygon": poly_norm}]
    compiled = _get_compiled_slot_geometries(slots, h, w)
    g = compiled["by_slot"]["B1"]

    full_mask = np.zeros((h, w), dtype=np.uint8)
    cv2.fillPoly(full_mask, [g["px_poly"]], 255)

    for box in [(70.0, 65.0, 150.0, 150.0), (0.0, 0.0, 40.0, 40.0), (90.0, 70.0, 175.0, 170.0)]:
        ref = MultiFrameSlotMatcher._box_matches_polygon(box, g["px_poly"], full_mask, g["p_area"], h, w, 0.30)
        fast = MultiFrameSlotMatcher._box_matches_polygon_roi(box, g["px_poly"], g["roi_mask"], g["bbox"], g["p_area"], h, w, 0.30)
        assert fast == ref

    bg = np.full((h, w, 3), 80, dtype=np.uint8)
    fg = bg.copy()
    fg[60:140, 80:170] = (200, 190, 180)
    mask = extract_vehicle_foreground_mask(fg, bg)
    assert mask is not None and int(np.count_nonzero(mask)) > 1000


def test_03_mota_idf1_computed_strictly_when_gt_boxes_present_and_none_otherwise():
    timeline = {
        "video": {"width": 100, "height": 100, "fps": 10.0, "sample_every_n_frames": 1},
        "approved_spaces": [{"draft_space_id": "DRAFT-A01", "polygon_norm": [[0.1, 0.1], [0.5, 0.1], [0.5, 0.5], [0.1, 0.5]]}],
        "snapshots": [
            {
                "frame_index": 0,
                "timestamp_seconds": 0.0,
                "tracked_vehicles": [{"track_id": 7, "norm_box": [0.15, 0.15, 0.45, 0.45], "associated_slot_id": "DRAFT-A01", "motion_state": "STATIONARY"}],
                "states": {"DRAFT-A01": {"occupancy_state": "OCCUPIED"}},
            },
            {
                "frame_index": 1,
                "timestamp_seconds": 0.1,
                "tracked_vehicles": [{"track_id": 7, "norm_box": [0.15, 0.15, 0.45, 0.45], "associated_slot_id": "DRAFT-A01", "motion_state": "STATIONARY"}],
                "states": {"DRAFT-A01": {"occupancy_state": "OCCUPIED"}},
            },
        ],
        "transitions": [],
        "tracking_summary": {"unique_confirmed_vehicles": 1, "total_tracks_created": 1},
    }
    gt_unannotated = {
        "gt_unique_vehicles": 1,
        "frames": [{"frame_index": 0, "boxes_annotated": False, "bay_states": {"DRAFT-A01": "OCCUPIED"}}],
    }
    res_none = evaluate_replay_against_three_tasks(
        dataset_name="unannotated", domain_category="REAL_CCTV", timeline=timeline, gt_manifest=gt_unannotated
    )
    assert res_none.task_c_tracking_association["mota"] is None
    assert res_none.task_c_tracking_association["idf1"] is None

    gt_annotated = {
        "gt_unique_vehicles": 1,
        "frames": [
            {"frame_index": 0, "boxes_annotated": True, "vehicles": [{"gt_track_id": "G1", "box_px": [15, 15, 45, 45], "expected_bay_id": "DRAFT-A01"}]},
            {"frame_index": 1, "boxes_annotated": True, "vehicles": [{"gt_track_id": "G1", "box_px": [15, 15, 45, 45], "expected_bay_id": "DRAFT-A01"}]},
        ],
    }
    res_full = evaluate_replay_against_three_tasks(
        dataset_name="annotated", domain_category="SYNTHETIC_BENCHMARK", timeline=timeline, gt_manifest=gt_annotated
    )
    assert res_full.task_c_tracking_association["mota"] == 1.0
    assert res_full.task_c_tracking_association["idf1"] == 1.0


def test_04_synthetic_8_scenario_multi_vehicle_occlusion_passes():
    out = _run_synthetic_multi_vehicle_occlusion_check()
    ev = out["evaluation"]
    assert ev["passed"] is True
    tc = ev["task_c_tracking_association"]
    assert tc["id_switches"] == 0
    assert tc["track_fragmentations"] == 0
    assert tc["false_occupied_transitions"] == 0
    assert tc["false_available_transitions"] == 0
    assert tc["mota"] == 1.0
    assert tc["idf1"] == 1.0


def test_05_yolo_model_cache_reuses_same_class_and_respects_monkeypatch(tmp_path, monkeypatch):
    d1 = YOLOVehicleDetector()
    d2 = YOLOVehicleDetector()
    assert d1.model is d2.model

    fake_w = tmp_path / "stub_w.pt"
    fake_w.write_bytes(b"abc")

    class _MockYOLO:
        names = {2: "car", 3: "motorcycle", 5: "bus", 7: "truck"}

        def __init__(self, _p):
            pass

    mod = types.ModuleType("ultralytics")
    mod.YOLO = _MockYOLO
    monkeypatch.setitem(sys.modules, "ultralytics", mod)
    d3 = YOLOVehicleDetector(model_name=str(fake_w))
    assert d3.model is not d1.model
