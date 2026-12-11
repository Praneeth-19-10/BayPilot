"""
Focused tests for Milestone: Automatic Vehicle Tracking & Parking-Space
Occupancy Association.

Covers:
  1. Multi-class YOLO detection (`car`, `motorcycle`, `bus`, `truck`) + duplicate NMS + tracking IDs.
  2. ByteTrack 2-stage low-confidence track recovery with zero ID switches.
  3. Reference ground-contact + lower-footprint + 1-to-1 primary-bay assignment rejecting
     bare 2D bounding-box aisle overlaps.
  4. Full 10-step empty -> entry -> aisle transit -> stop -> OCCUPIED -> exit -> AVAILABLE sequence.
  5. End-to-end evaluation on Gemini car-entry & parking video (`gemini_car_entry_parking.mp4`)
     against independent GT (`gemini_car_entry_parking_gt.json`).
  6. Forward/backward timeline seeking carrying `tracked_vehicles` & `associated_slot_id` without leakage.
"""
from __future__ import annotations

import json
import os
import sqlite3
import tempfile
from typing import Any, Callable, List

import numpy as np
import pytest

from ai.detector import (
    DetectionResult,
    MODE_YOLO_ACTIVE,
    STATUS_NO_VEHICLES,
    STATUS_RELIABLE_DETECTIONS,
    VEHICLE_CLASS_IDS,
    YOLOVehicleDetector,
)
from ai.evaluation.occupancy_replay import reconstruct_states_at_timestamp, run_occupancy_replay
from ai.evaluation.tracking_eval import evaluate_replay_against_three_tasks
from ai.evaluation.video_replay import SyntheticVideoReplayer, probe_video
from ai.polygon_matcher import MultiFrameSlotMatcher, associate_vehicles_to_slots
from ai.tracker import ByteTrackVehicleTracker


class _FakeBox:
    def __init__(self, cls_id: int, conf: float, xyxy: List[float]) -> None:
        self.cls = [np.array([cls_id], dtype=np.float32)]
        self.conf = [np.array([conf], dtype=np.float32)]
        self.xyxy = [np.array(xyxy, dtype=np.float32)]


class _FakeResult:
    def __init__(self, boxes: List[_FakeBox]) -> None:
        self.boxes = boxes


class _StubModel:
    names = {0: "person", 2: "car", 3: "motorcycle", 5: "bus", 7: "truck"}

    def __init__(self, fn: Callable[[np.ndarray, float], List[_FakeResult]]) -> None:
        self._fn = fn

    def __call__(self, frame: np.ndarray, conf: float = 0.10, verbose: bool = False, **kwargs: Any) -> List[_FakeResult]:
        return self._fn(frame, conf)


def _stub_detector(tmp_path, monkeypatch, call_fn: Callable[[np.ndarray, float], List[_FakeResult]], conf_thresh: float = 0.35) -> YOLOVehicleDetector:
    weights = tmp_path / "yolov8n.pt"
    weights.write_bytes(b"stub-weights")
    import ultralytics
    monkeypatch.setattr(ultralytics, "YOLO", lambda path: _StubModel(call_fn))
    return YOLOVehicleDetector(model_name=str(weights), confidence_threshold=conf_thresh, low_confidence_floor=0.10)


class _ScriptedDetector:
    def __init__(self, fn: Callable[[int, np.ndarray], DetectionResult]) -> None:
        self._fn = fn
        self._idx = 0

    def detect_vehicles_with_status(self, frame: np.ndarray) -> DetectionResult:
        res = self._fn(self._idx, frame)
        self._idx += 1
        return res


def test_01_detector_supports_all_4_classes_deduplicates_and_assigns_persistent_track_ids(tmp_path, monkeypatch):
    assert set(VEHICLE_CLASS_IDS.values()) == {"car", "motorcycle", "bus", "truck"}
    call_count = {"i": 0}

    def _call(frame: np.ndarray, conf: float):
        i = call_count["i"]
        call_count["i"] += 1
        dx = i * 4.0
        # Car + duplicate truck box overlapping >0.8 IoU (must collapse to higher-conf car!),
        # plus separate motorcycle and bus.
        return [_FakeResult([
            _FakeBox(2, 0.91, [100.0 + dx, 120.0, 220.0 + dx, 220.0]),
            _FakeBox(7, 0.48, [103.0 + dx, 122.0, 218.0 + dx, 218.0]),  # duplicate overlapping class
            _FakeBox(3, 0.77, [300.0, 140.0, 355.0, 220.0]),
            _FakeBox(5, 0.85, [420.0, 100.0, 620.0, 260.0]),
        ])]

    det = _stub_detector(tmp_path, monkeypatch, _call)
    frame = np.zeros((480, 640, 3), dtype=np.uint8)

    first_ids = []
    for fidx in range(6):
        res = det.track_vehicles_with_status(frame, frame_index=fidx, timestamp_seconds=fidx / 6.0, reset=(fidx == 0))
        assert res.status == STATUS_RELIABLE_DETECTIONS
        # Duplicate overlapping car/truck box must be suppressed -> exactly 3 physical vehicles
        assert len(res.detections) == 3
        classes = {d["class"] for d in res.detections}
        assert classes == {"car", "motorcycle", "bus"}
        for d in res.detections:
            assert d["track_id"] is not None
            assert len(d["ground_contact_norm"]) == 2
            assert len(d["footprint_norm_box"]) == 4
            assert "timestamp" in d and "video_timestamp_seconds" in d
        if fidx == 0:
            first_ids = sorted(d["track_id"] for d in res.detections)
        else:
            assert sorted(d["track_id"] for d in res.detections) == first_ids

    summary = det.get_tracking_summary()
    # Repeated 6 frames of 3 vehicles MUST report 3 unique confirmed vehicles, never 18
    assert summary["unique_confirmed_vehicles"] == 3


def test_02_bytetrack_stage2_recovers_occluded_low_conf_vehicle_without_id_switch():
    tracker = ByteTrackVehicleTracker(high_conf_threshold=0.35, low_conf_floor=0.10, new_track_thresh=0.35)
    tids = []
    for fidx in range(8):
        # Frames 3 and 4 dip into uncertain low-confidence range (0.20)
        is_dip = fidx in (3, 4)
        det_item = {
            "class": "car",
            "confidence": 0.20 if is_dip else 0.88,
            "box": [200.0, 160.0, 340.0, 260.0],
            "norm_box": [200.0 / 640.0, 160.0 / 480.0, 340.0 / 640.0, 260.0 / 480.0],
            "reliable": not is_dip,
            "is_uncertain": is_dip,
        }
        dr = DetectionResult(
            status=STATUS_RELIABLE_DETECTIONS if not is_dip else STATUS_NO_VEHICLES,
            mode=MODE_YOLO_ACTIVE,
            detections=[] if is_dip else [det_item],
            uncertain_detections=[det_item] if is_dip else [],
            frame_shape=(480, 640, 3),
        )
        out = tracker.update(frame_index=fidx, timestamp_seconds=fidx / 6.0, frame_shape=(480, 640, 3), detection_result=dr)
        active = out["tracked_detections"] if not is_dip else out["tracked_uncertain"]
        assert len(active) == 1
        tids.append(active[0]["track_id"])

    assert len(set(tids)) == 1
    assert tracker.summarize_tracks()["unique_confirmed_vehicles"] == 1


def test_03_oblique_aisle_upper_box_touch_does_not_mark_bay_occupied():
    # Two adjacent bays in upper half (y=0.18..0.46)
    mappings = [
        {"slot_code": "B1-01", "polygon": [[0.10, 0.18], [0.35, 0.18], [0.35, 0.46], [0.10, 0.46]]},
        {"slot_code": "B1-02", "polygon": [[0.40, 0.18], [0.65, 0.18], [0.65, 0.46], [0.40, 0.46]]},
    ]
    # Car driving in foreground aisle: tall oblique box [160, 220, 360, 400] at 800x600
    # Top of bbox overlaps BAY B1-01 (y1=0.367 < 0.46), BUT ground-contact y80 = 364/600 = 0.607 (aisle!)
    aisle_det = {
        "class": "car",
        "confidence": 0.93,
        "reliable": True,
        "is_uncertain": False,
        "box": [160.0, 220.0, 360.0, 400.0],
        "norm_box": [0.20, 0.3667, 0.45, 0.6667],
        "track_id": 1,
        "track_label": "T-1",
        "motion_state": "MOVING",
    }

    assoc, enriched = associate_vehicles_to_slots((600, 800), mappings, [aisle_det], min_confidence=0.35)
    assert assoc["B1-01"] == []
    assert assoc["B1-02"] == []
    assert enriched[0]["associated_slot_id"] is None

    matcher = MultiFrameSlotMatcher(confirmation_threshold=2, use_tracked_association=True)
    dr = DetectionResult(status=STATUS_RELIABLE_DETECTIONS, mode=MODE_YOLO_ACTIVE, detections=[aisle_det], frame_shape=(600, 800, 3))
    for _ in range(5):
        matcher.match_frame((600, 800, 3), mappings, detection_result=dr)
    assert matcher.slot_states["B1-01"]["current_state"] == "AVAILABLE"
    assert matcher.slot_states["B1-02"]["current_state"] == "AVAILABLE"


def test_04_complete_10_step_entry_aisle_park_stop_and_exit_sequence():
    bay_a = [[0.10, 0.16], [0.35, 0.16], [0.35, 0.45], [0.10, 0.45]]
    bay_b = [[0.40, 0.16], [0.65, 0.16], [0.65, 0.45], [0.40, 0.45]]
    syn = SyntheticVideoReplayer(total_frames=24, fps=6.0, width=800, height=600)
    draft = {
        "job_id": "disc-seq10",
        "draft_id": "draft-seq10",
        "source_video_sha256": syn.sha256,
        "frame_dimensions": {"width": 800, "height": 600},
        "approved_bays": [
            {"candidate_id": "C-1", "draft_slot_id": "DRAFT-A01", "decision": "ACCEPTED", "active_polygon_norm": bay_a},
            {"candidate_id": "C-2", "draft_slot_id": "DRAFT-B02", "decision": "ACCEPTED", "active_polygon_norm": bay_b},
        ],
    }

    def _box(idx: int):
        if 4 <= idx <= 8:
            x1 = 60 + (idx - 4) * 65
            return [float(x1), 210.0, float(x1 + 160), 380.0]
        if idx == 9:
            return [330.0, 175.0, 490.0, 325.0]
        if idx == 10:
            return [340.0, 145.0, 500.0, 290.0]
        if 11 <= idx <= 16:
            return [340.0, 120.0, 500.0, 260.0]
        return None

    def _script(idx: int, frame: np.ndarray) -> DetectionResult:
        b = _box(idx)
        if b is None:
            return DetectionResult(status=STATUS_NO_VEHICLES, mode=MODE_YOLO_ACTIVE, detections=[], frame_shape=frame.shape)
        det = {
            "class": "car",
            "confidence": 0.94,
            "reliable": True,
            "is_uncertain": False,
            "box": b,
            "norm_box": [b[0] / 800.0, b[1] / 600.0, b[2] / 800.0, b[3] / 600.0],
        }
        return DetectionResult(status=STATUS_RELIABLE_DETECTIONS, mode=MODE_YOLO_ACTIVE, detections=[det], frame_shape=frame.shape)

    tl = run_occupancy_replay(
        synthetic_replayer=syn,
        draft_payload=draft,
        processing_fps=6.0,
        confirmation_threshold=3,
        unknown_threshold=3,
        detector=_ScriptedDetector(_script),
    )

    assert tl["tracking_summary"]["unique_confirmed_vehicles"] == 1
    assert tl["tracking_summary"]["total_tracks_created"] == 1

    # DRAFT-A01 must never become OCCUPIED
    a_events = [t for t in tl["transitions"] if t["draft_space_id"] == "DRAFT-A01"]
    assert [(e["previous_state"], e["new_state"]) for e in a_events] == [("UNKNOWN", "AVAILABLE")]

    # DRAFT-B02 transitions UNKNOWN -> AVAILABLE -> OCCUPIED (parked T-1) -> AVAILABLE (after exit)
    b_events = [t for t in tl["transitions"] if t["draft_space_id"] == "DRAFT-B02"]
    assert [(e["previous_state"], e["new_state"]) for e in b_events] == [
        ("UNKNOWN", "AVAILABLE"),
        ("AVAILABLE", "OCCUPIED"),
        ("OCCUPIED", "AVAILABLE"),
    ]
    assert b_events[1]["track_label"] == "T-1"
    assert b_events[1]["frame_index"] >= 13  # confirmed only after stopping inside bay

    # Forward/backward seek preserves tracked_vehicles & associated_slot_id without leakage
    parked_snap = reconstruct_states_at_timestamp(tl, 16 / 6.0)
    assert parked_snap["states"]["DRAFT-B02"]["occupancy_state"] == "OCCUPIED"
    assert len(parked_snap["tracked_vehicles"]) == 1
    assert parked_snap["tracked_vehicles"][0]["associated_slot_id"] == "DRAFT-B02"
    assert parked_snap["tracked_vehicles"][0]["track_label"] == "T-1"

    empty_seek = reconstruct_states_at_timestamp(tl, 0.0)
    assert empty_seek["states"]["DRAFT-B02"]["occupancy_state"] == "UNKNOWN"
    assert empty_seek["tracked_vehicles"] == []


def test_05_gemini_video_tracking_and_association_end_to_end():
    vp = os.path.join("ai", "evaluation", "footage", "gemini_car_entry_parking.mp4")
    gt_path = os.path.join("ai", "evaluation", "ground_truth", "gemini_car_entry_parking_gt.json")
    assert os.path.isfile(vp) and os.path.isfile(gt_path)

    with open(gt_path, encoding="utf-8") as f:
        gt = json.load(f)
    props = probe_video(vp)
    draft = {
        "job_id": "disc-gemini-pytest",
        "draft_id": "draft-gemini-pytest",
        "source_video_sha256": props.sha256,
        "frame_dimensions": {"width": props.width, "height": props.height},
        "approved_bays": [
            {
                "candidate_id": f"CAND-{i + 1:03d}",
                "draft_slot_id": b["slot_code"],
                "decision": "ACCEPTED",
                "active_polygon_norm": b["polygon_norm"],
            }
            for i, b in enumerate(gt["bays"])
        ],
    }

    tl = run_occupancy_replay(
        video_path=vp,
        draft_payload=draft,
        processing_fps=6.0,
        confidence_threshold=0.25,
        confirmation_threshold=3,
        unknown_threshold=3,
    )
    res = evaluate_replay_against_three_tasks(
        dataset_name="gemini_car_entry_parking",
        domain_category="GENERATIVE_VIDEO",
        timeline=tl,
        gt_manifest=gt,
    )

    assert res.passed is True
    assert res.task_c_tracking_association["gt_unique_vehicles"] == 1
    assert res.task_c_tracking_association["pred_unique_vehicles"] == 1
    assert res.task_c_tracking_association["id_switches"] == 0
    assert res.task_c_tracking_association["aisle_false_associations"] == 0
    assert res.task_c_tracking_association["spurious_aisle_occupied_bays"] == []
    assert res.task_c_tracking_association["false_occupied_transitions"] == 0
    assert res.task_c_tracking_association["false_available_transitions"] == 0
    assert tl["latest_snapshot"]["summary_counts"]["occupied"] == 1
    assert tl["latest_snapshot"]["states"]["DRAFT-F12"]["occupancy_state"] == "OCCUPIED"
    assert tl["latest_snapshot"]["states"]["DRAFT-F12"]["associated_track_label"] == "T-1"
    snap = tl["latest_snapshot"]
    assert snap["frame_index"] >= 0
    assert snap["detection_count"] >= 1
    assert snap["active_track_count"] >= 1
    assert snap["lost_track_count"] == 0
    assert snap["tracker_status"] == "TRACKING"
    assert snap["detector_mode"] == MODE_YOLO_ACTIVE


def test_bytetrack_moving_vehicle_recovery_without_id_split():
    """Fast moving vehicle with brief missed frame recovers the exact same persistent track_id."""
    tracker = ByteTrackVehicleTracker(high_conf_threshold=0.35, low_conf_floor=0.10, match_iou_threshold=0.25)
    shape = (360, 640, 3)

    # Frame 0..2: car moves laterally across aisle with 1 dropped frame at idx=1
    f0 = DetectionResult(
        status=STATUS_RELIABLE_DETECTIONS,
        mode=MODE_YOLO_ACTIVE,
        detections=[{
            "class": "car", "confidence": 0.90, "reliable": True, "is_uncertain": False,
            "box": [60.0, 140.0, 140.0, 200.0],
            "norm_box": [60/640, 140/360, 140/640, 200/360],
        }],
        frame_shape=shape,
    )
    out0 = tracker.update(frame_index=0, timestamp_seconds=0.0, frame_shape=shape, detection_result=f0)
    tid0 = out0["tracked_detections"][0]["track_id"]

    # Frame 1: temporary occlusion miss
    f1 = DetectionResult(status=STATUS_NO_VEHICLES, mode=MODE_YOLO_ACTIVE, detections=[], frame_shape=shape)
    out1 = tracker.update(frame_index=1, timestamp_seconds=0.2, frame_shape=shape, detection_result=f1)
    assert out1["lost_track_count"] == 1
    assert out1["tracker_status"] == "RECOVERING"

    # Frame 2: car reappears slightly ahead cleanly inside size/center proximity gate
    f2 = DetectionResult(
        status=STATUS_RELIABLE_DETECTIONS,
        mode=MODE_YOLO_ACTIVE,
        detections=[{
            "class": "car", "confidence": 0.88, "reliable": True, "is_uncertain": False,
            "box": [128.0, 140.0, 208.0, 200.0],
            "norm_box": [128/640, 140/360, 208/640, 200/360],
        }],
        frame_shape=shape,
    )
    out2 = tracker.update(frame_index=2, timestamp_seconds=0.4, frame_shape=shape, detection_result=f2)
    assert len(out2["tracked_detections"]) == 1
    assert out2["tracked_detections"][0]["track_id"] == tid0
    assert out2["recovered_tracks_count"] >= 1
    assert out2["lost_track_count"] == 0
    assert tracker.summarize_tracks()["total_tracks_created"] == 1
