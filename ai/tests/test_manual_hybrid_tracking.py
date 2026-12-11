"""
Focused AI tests for Phase 2 (Manual Tracking), Phase 3 (Hybrid Tracking),
Phase 4 (Automatic + Manual Bay Lifecycle), and Phase 5 (Multi-Vehicle Scenarios).
"""
from __future__ import annotations

from typing import Callable, List
import numpy as np
import pytest

from ai.detector import (
    DetectionResult,
    MODE_YOLO_ACTIVE,
    STATUS_NO_VEHICLES,
    STATUS_RELIABLE_DETECTIONS,
)
from ai.evaluation.occupancy_replay import (
    ReplayValidationError,
    TRACKING_MODE_AUTOMATIC,
    TRACKING_MODE_HYBRID,
    TRACKING_MODE_MANUAL,
    _manual_overrides_ai_detection,
    reconstruct_states_at_timestamp,
    run_occupancy_replay,
)
from ai.evaluation.tracking_eval import evaluate_replay_against_three_tasks
from ai.evaluation.video_replay import SyntheticVideoReplayer


BAY_A_POLY = [[0.10, 0.16], [0.35, 0.16], [0.35, 0.45], [0.10, 0.45]]
BAY_B_POLY = [[0.40, 0.16], [0.65, 0.16], [0.65, 0.45], [0.40, 0.45]]
BAY_C_POLY = [[0.70, 0.16], [0.95, 0.16], [0.95, 0.45], [0.70, 0.45]]


def _make_draft(video_sha: str, width: int = 800, height: int = 600) -> dict:
    return {
        "schema_version": "space_discovery_draft_v1",
        "job_id": "disc-mh-test-0001",
        "draft_id": "draft-mh-test-0001",
        "source_video_sha256": video_sha,
        "frame_dimensions": {"width": width, "height": height},
        "approved_bays": [
            {"candidate_id": "C-1", "draft_slot_id": "DRAFT-A01", "slot_code": "A01", "decision": "ACCEPTED", "active_polygon_norm": BAY_A_POLY},
            {"candidate_id": "C-2", "draft_slot_id": "DRAFT-B02", "slot_code": "B02", "decision": "ACCEPTED", "active_polygon_norm": BAY_B_POLY},
            {"candidate_id": "C-3", "draft_slot_id": "DRAFT-C03", "slot_code": "C03", "decision": "ACCEPTED", "active_polygon_norm": BAY_C_POLY},
        ],
    }


class _ScriptedDetector:
    def __init__(self, fn: Callable[[int, np.ndarray], DetectionResult]) -> None:
        self._fn = fn
        self._idx = 0
        self.active_mode = MODE_YOLO_ACTIVE
        self.model_name = "mock_yolov8n.pt"

    def detect_vehicles_with_status(self, frame: np.ndarray) -> DetectionResult:
        res = self._fn(self._idx, frame)
        self._idx += 1
        return res


def test_manual_tracking_keyframes_interpolation_and_exit():
    syn = SyntheticVideoReplayer(total_frames=20, fps=2.0, width=800, height=600)
    draft = _make_draft(syn.sha256)

    # t=0..10s at 2fps (dt=0.5s).
    # M-1: Car enters aisle at t=1.0s (no bay), interpolates smoothly to t=3.0s into B02, stays until exit at t=7.0s.
    # M-2: Motorcycle parked in C03 from t=2.0s onward (single keyframe).
    manual_tracks = [
        {
            "manual_track_id": "M-1",
            "vehicle_class": "car",
            "associated_space_id": "B02",
            "exit_timestamp_seconds": 7.0,
            "keyframes": [
                {"timestamp_seconds": 1.0, "norm_box": [0.10, 0.58, 0.30, 0.85], "associated_space_id": None},
                {"timestamp_seconds": 3.0, "norm_box": [0.43, 0.18, 0.62, 0.43], "associated_space_id": "DRAFT-B02"},
            ],
        },
        {
            "manual_track_id": "M-2",
            "vehicle_class": "motorcycle",
            "associated_space_id": "C03",
            "keyframes": [
                {"timestamp_seconds": 2.0, "norm_box": [0.75, 0.22, 0.90, 0.42], "associated_space_id": "DRAFT-C03"},
            ],
        },
    ]

    tl = run_occupancy_replay(
        synthetic_replayer=syn,
        draft_payload=draft,
        processing_fps=2.0,
        tracking_mode=TRACKING_MODE_MANUAL,
        manual_tracks=manual_tracks,
    )

    assert tl["tracking_mode"] == TRACKING_MODE_MANUAL
    assert tl["manual_track_count"] == 2

    # t=0.0s: no manual cars active yet -> all bays AVAILABLE
    s0 = reconstruct_states_at_timestamp(tl, 0.0)
    assert s0["states"]["DRAFT-A01"]["occupancy_state"] == "AVAILABLE"
    assert s0["states"]["DRAFT-B02"]["occupancy_state"] == "AVAILABLE"
    assert s0["states"]["DRAFT-C03"]["occupancy_state"] == "AVAILABLE"

    # t=2.0s: M-1 is midway linearly interpolated between [0.10,0.58,0.30,0.85] and [0.43,0.18,0.62,0.43], MOVING in aisle
    s2 = reconstruct_states_at_timestamp(tl, 2.0)
    m1_2 = next(v for v in s2["tracked_vehicles"] if v["manual_track_id"] == "M-1")
    assert m1_2["is_manual"] is True
    assert m1_2["track_source"] == "MANUAL"
    assert m1_2["interpolated"] is True
    assert m1_2["motion_state"] == "MOVING"
    assert abs(m1_2["norm_box"][0] - 0.265) < 1e-3
    assert s2["states"]["DRAFT-B02"]["occupancy_state"] == "AVAILABLE"
    assert s2["states"]["DRAFT-C03"]["occupancy_state"] == "OCCUPIED"
    assert s2["states"]["DRAFT-C03"]["associated_track_label"] == "M-2"

    # t=5.0s: M-1 is stationary in B02
    s5 = reconstruct_states_at_timestamp(tl, 5.0)
    assert s5["states"]["DRAFT-B02"]["occupancy_state"] == "OCCUPIED"
    assert s5["states"]["DRAFT-B02"]["associated_track_label"] == "M-1"
    assert s5["states"]["DRAFT-B02"]["associated_vehicle_class"] == "car"

    # t=7.5s: M-1 exited cleanly -> B02 back to AVAILABLE, M-2 remains OCCUPIED in C03
    s75 = reconstruct_states_at_timestamp(tl, 7.5)
    assert s75["states"]["DRAFT-B02"]["occupancy_state"] == "AVAILABLE"
    assert s75["states"]["DRAFT-C03"]["occupancy_state"] == "OCCUPIED"
    assert not any(v["manual_track_id"] == "M-1" for v in s75["tracked_vehicles"])


def test_hybrid_tracking_suppresses_overlapping_ai_while_preserving_other_ai_tracks():
    syn = SyntheticVideoReplayer(total_frames=12, fps=4.0, width=800, height=600)
    draft = _make_draft(syn.sha256)

    # AI detects:
    # - Truck parked in A01 cleanly (MUST be preserved as AI track T-1!)
    # - Missed/misclassified vehicle in B02 except frame 4..8 where AI briefly produces a noisy overlapping box on B02
    # Admin adds manual track M-1 in B02 covering full interval t=0.0..3.0s as a Bus.
    def _det(idx: int, frame: np.ndarray) -> DetectionResult:
        dets = [
            {
                "class": "truck",
                "confidence": 0.91,
                "reliable": True,
                "is_uncertain": False,
                "box": [104.0, 110.0, 256.0, 260.0],
                "norm_box": [0.13, 0.1833, 0.32, 0.4333],
            }
        ]
        if 4 <= idx <= 8:
            dets.append({
                "class": "car",
                "confidence": 0.72,
                "reliable": True,
                "is_uncertain": False,
                "box": [340.0, 115.0, 495.0, 255.0],
                "norm_box": [0.425, 0.1917, 0.6188, 0.425],
            })
        return DetectionResult(status=STATUS_RELIABLE_DETECTIONS, mode=MODE_YOLO_ACTIVE, detections=dets, frame_shape=frame.shape)

    manual_tracks = [
        {
            "manual_track_id": "M-1",
            "vehicle_class": "bus",
            "associated_space_id": "B02",
            "keyframes": [
                {"timestamp_seconds": 0.0, "norm_box": [0.42, 0.18, 0.62, 0.43], "associated_space_id": "DRAFT-B02"},
            ],
        }
    ]

    tl = run_occupancy_replay(
        synthetic_replayer=syn,
        draft_payload=draft,
        processing_fps=4.0,
        confirmation_threshold=3,
        detector=_ScriptedDetector(_det),
        tracking_mode=TRACKING_MODE_HYBRID,
        manual_tracks=manual_tracks,
    )

    assert tl["tracking_mode"] == TRACKING_MODE_HYBRID

    # At frame 6 (t=1.5s), AI box on B02 overlapped M-1 -> MUST be deduplicated so only M-1 + AI Truck T-1 appear!
    s15 = reconstruct_states_at_timestamp(tl, 1.5)
    vehicles = s15["tracked_vehicles"]
    assert len(vehicles) == 2
    labels = sorted(v["track_label"] for v in vehicles)
    assert labels == ["M-1", "T-1"]
    m_bus = next(v for v in vehicles if v["track_label"] == "M-1")
    assert m_bus["class"] == "bus"
    assert m_bus["track_source"] == "MANUAL"
    ai_truck = next(v for v in vehicles if v["track_label"] == "T-1")
    assert ai_truck["class"] == "truck"
    assert ai_truck["track_source"] == "AI"

    assert s15["states"]["DRAFT-A01"]["occupancy_state"] == "OCCUPIED"
    assert s15["states"]["DRAFT-B02"]["occupancy_state"] == "OCCUPIED"
    assert s15["states"]["DRAFT-B02"]["associated_track_label"] == "M-1"
    assert s15["states"]["DRAFT-B02"]["associated_vehicle_class"] == "bus"
    assert s15["states"]["DRAFT-C03"]["occupancy_state"] == "AVAILABLE"


def test_duplicate_manual_track_id_rejected():
    syn = SyntheticVideoReplayer(total_frames=6, fps=2.0, width=800, height=600)
    draft = _make_draft(syn.sha256)
    with pytest.raises(ReplayValidationError, match="Duplicate manual_track_id"):
        run_occupancy_replay(
            synthetic_replayer=syn,
            draft_payload=draft,
            tracking_mode=TRACKING_MODE_MANUAL,
            manual_tracks=[
                {"manual_track_id": "M-1", "vehicle_class": "car", "keyframes": [{"timestamp_seconds": 0.0, "norm_box": [0.1, 0.2, 0.3, 0.4]}]},
                {"manual_track_id": "M-1", "vehicle_class": "car", "keyframes": [{"timestamp_seconds": 1.0, "norm_box": [0.4, 0.2, 0.6, 0.4]}]},
            ],
        )


def test_multi_vehicle_simultaneous_park_exit_and_aisle_isolation():
    # Two cars enter simultaneously along aisle, pass neighboring A01, park into B02 and C03 cleanly;
    # meanwhile B02 exits while another car enters A01.
    syn = SyntheticVideoReplayer(total_frames=24, fps=4.0, width=800, height=600)
    draft = _make_draft(syn.sha256)

    def _car(bx: List[float], conf: float = 0.90):
        return {
            "class": "car",
            "confidence": conf,
            "reliable": True,
            "is_uncertain": False,
            "box": bx,
            "norm_box": [bx[0] / 800.0, bx[1] / 600.0, bx[2] / 800.0, bx[3] / 600.0],
        }

    def _det(idx: int, frame: np.ndarray) -> DetectionResult:
        dets = []
        # Vehicle 1: frames 2..5 in aisle passing under A01, frames 6..13 parked in B02, absent 14..23 (exits!)
        if 2 <= idx <= 5:
            x = 80.0 + (idx - 2) * 70.0
            dets.append(_car([x, 225.0, x + 160.0, 380.0]))
        elif 6 <= idx <= 13:
            dets.append(_car([340.0, 115.0, 500.0, 255.0]))
        # Vehicle 2: frames 4..7 in aisle under B02, frames 8..23 parked in C03
        if 4 <= idx <= 7:
            x = 240.0 + (idx - 4) * 90.0
            dets.append(_car([x, 230.0, x + 160.0, 385.0]))
        elif idx >= 8:
            dets.append(_car([580.0, 115.0, 740.0, 255.0]))
        # Vehicle 3: enters A01 at frames 14..23 simultaneous to Vehicle 1 exiting B02
        if idx >= 14:
            dets.append(_car([100.0, 115.0, 260.0, 255.0]))

        return DetectionResult(
            status=STATUS_RELIABLE_DETECTIONS if dets else STATUS_NO_VEHICLES,
            mode=MODE_YOLO_ACTIVE,
            detections=dets,
            frame_shape=frame.shape,
        )

    tl = run_occupancy_replay(
        synthetic_replayer=syn,
        draft_payload=draft,
        processing_fps=4.0,
        confirmation_threshold=3,
        detector=_ScriptedDetector(_det),
        tracking_mode=TRACKING_MODE_AUTOMATIC,
    )

    # Check A01 did NOT trigger false OCCUPIED while Vehicle 1 drove past it at t=0.5..1.25s
    s_aisle = reconstruct_states_at_timestamp(tl, 1.25)
    assert s_aisle["states"]["DRAFT-A01"]["occupancy_state"] == "AVAILABLE"

    # At t=3.25s (frame 13), B02 and C03 must BOTH be OCCUPIED with distinct track IDs, A01 still AVAILABLE
    s_both = reconstruct_states_at_timestamp(tl, 3.25)
    assert s_both["states"]["DRAFT-A01"]["occupancy_state"] == "AVAILABLE"
    assert s_both["states"]["DRAFT-B02"]["occupancy_state"] == "OCCUPIED"
    assert s_both["states"]["DRAFT-C03"]["occupancy_state"] == "OCCUPIED"
    assert s_both["states"]["DRAFT-B02"]["associated_track_id"] != s_both["states"]["DRAFT-C03"]["associated_track_id"]

    # At t=5.0s (frame 20), B02 has EXITED -> AVAILABLE, A01 is OCCUPIED by Vehicle 3, C03 still OCCUPIED
    s_swap = reconstruct_states_at_timestamp(tl, 5.0)
    assert s_swap["states"]["DRAFT-A01"]["occupancy_state"] == "OCCUPIED"
    assert s_swap["states"]["DRAFT-B02"]["occupancy_state"] == "AVAILABLE"
    assert s_swap["states"]["DRAFT-C03"]["occupancy_state"] == "OCCUPIED"


def test_manual_overrides_ai_detection_centroid_proximity_without_keyerror() -> None:
    """Manual detections emitted with 'class' (no 'vehicle_class') must match centroid proximity cleanly."""
    # IoU < 0.30 (manual box taller/narrower inside AI box) while centroids differ by < 0.055.
    ai_det = {
        "track_id": 29,
        "class": "car",
        "norm_box": [0.30, 0.25, 0.56, 0.45],
    }
    manual_det = {
        "manual_track_id": "M-1",
        "class": "car",
        "norm_box": [0.40, 0.22, 0.47, 0.48],
    }
    assert _manual_overrides_ai_detection(ai_det, [manual_det]) is True
    assert _manual_overrides_ai_detection({**ai_det, "class": "truck"}, [manual_det]) is False
