"""
Focused offline AI occupancy replay test suite covering draft polygon filtering,
checksum/geometry validation, UNKNOWN initialization, MultiFrameSlotMatcher transitions,
detector failure/uncertainty safety, passing vehicle isolation, determinism,
backward seeking, and zero production DB/camera mapping access.
"""
from __future__ import annotations

import os
from typing import Any, Callable, Dict, List, Optional

import cv2
import numpy as np
import pytest

from ai.detector import (
    DetectionResult,
    MODE_YOLO_ACTIVE,
    STATUS_DETECTOR_FAILURE,
    STATUS_INVALID_FRAME,
    STATUS_NO_VEHICLES,
    STATUS_RELIABLE_DETECTIONS,
    STATUS_UNCERTAIN,
)
from ai.evaluation.occupancy_replay import (
    ReplayValidationError,
    extract_approved_draft_mappings,
    reconstruct_states_at_timestamp,
    run_occupancy_replay,
)
from ai.evaluation.video_replay import SyntheticVideoReplayer


def _make_draft_payload(
    *,
    video_sha: str,
    width: int = 400,
    height: int = 300,
    approved_bays: List[Dict[str, Any]],
    rejected_entries: Optional[List[Dict[str, Any]]] = None,
    pending_entries: Optional[List[Dict[str, Any]]] = None,
    job_id: str = "disc-1111222233334444",
) -> Dict[str, Any]:
    return {
        "schema_version": "space_discovery_draft_v1",
        "draft_id": f"draft-{job_id}",
        "job_id": job_id,
        "is_production_mapping": False,
        "creates_production_slots": False,
        "source_video_sha256": video_sha,
        "frame_dimensions": {"width": width, "height": height},
        "approved_bays": approved_bays,
        "rejected_entries": rejected_entries or [],
        "pending_entries": pending_entries or [],
    }


def _bay_entry(
    draft_slot_id: str,
    candidate_id: str,
    poly_norm: List[List[float]],
    *,
    decision: str = "ACCEPTED",
    corrected_poly: List[List[float]] = None,
) -> Dict[str, Any]:
    return {
        "candidate_id": candidate_id,
        "draft_slot_id": draft_slot_id,
        "decision": decision,
        "original_polygon_norm": poly_norm,
        "corrected_polygon_norm": corrected_poly,
        "active_polygon_norm": corrected_poly if corrected_poly is not None else poly_norm,
        "geometry_validation": {"valid": True, "reason": None},
    }


class _ScriptedDetector:
    """Deterministic frame-indexed detector returning explicit DetectionResult states."""

    def __init__(self, script_fn: Callable[[int, np.ndarray], DetectionResult]):
        self.script_fn = script_fn
        self.active_mode = MODE_YOLO_ACTIVE
        self.model_name = "scripted_mock_yolov8n.pt"
        self.call_idx = 0

    def detect_vehicles_with_status(self, frame: np.ndarray) -> DetectionResult:
        res = self.script_fn(self.call_idx, frame)
        self.call_idx += 1
        return res


def _reliable_car_det(box_px: List[float], conf: float = 0.88, frame_w: int = 400, frame_h: int = 300) -> Dict[str, Any]:
    x1, y1, x2, y2 = box_px
    return {
        "class": "car",
        "class_id": 2,
        "confidence": conf,
        "confidence_calibrated": True,
        "detection_source": "YOLO",
        "detection_mode": MODE_YOLO_ACTIVE,
        "reliable": True,
        "is_uncertain": False,
        "box": [float(x1), float(y1), float(x2), float(y2)],
        "norm_box": [x1 / frame_w, y1 / frame_h, x2 / frame_w, y2 / frame_h],
        "center": [(x1 + x2) / (2 * frame_w), (y1 + y2) / (2 * frame_h)],
    }


BAY_1_POLY = [[0.10, 0.15], [0.35, 0.15], [0.35, 0.45], [0.10, 0.45]]  # px: 40..140, 45..135 on 400x300
BAY_2_POLY = [[0.55, 0.15], [0.80, 0.15], [0.80, 0.45], [0.55, 0.45]]  # px: 220..320, 45..135 on 400x300
CORRECTED_BAY_1_POLY = [[0.12, 0.18], [0.36, 0.18], [0.36, 0.48], [0.12, 0.48]]


class TestOccupancyReplayEngine:
    def test_01_to_03_uses_approved_only_and_excludes_needs_review_and_rejected(self):
        syn = SyntheticVideoReplayer(total_frames=4, fps=10.0, width=400, height=300)
        draft = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[_bay_entry("DRAFT-A01", "CANDIDATE-001", BAY_1_POLY, decision="ACCEPTED")],
            pending_entries=[_bay_entry("DRAFT-A99", "CANDIDATE-002", BAY_2_POLY, decision="NEEDS_REVIEW")],
            rejected_entries=[_bay_entry("DRAFT-A98", "CANDIDATE-003", BAY_2_POLY, decision="REJECTED")],
        )
        # Even if someone tampered and put NEEDS_REVIEW inside approved_bays, validation rejects it cleanly
        mappings = extract_approved_draft_mappings(draft, frame_shape=(300, 400), expected_video_sha256=syn.sha256)
        assert [m["draft_space_id"] for m in mappings] == ["DRAFT-A01"]

        tampered = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[
                _bay_entry("DRAFT-A01", "CANDIDATE-001", BAY_1_POLY, decision="ACCEPTED"),
                _bay_entry("DRAFT-A02", "CANDIDATE-002", BAY_2_POLY, decision="NEEDS_REVIEW"),
            ],
        )
        with pytest.raises(ReplayValidationError):
            extract_approved_draft_mappings(tampered, frame_shape=(300, 400))

        tampered_rej = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[_bay_entry("DRAFT-A01", "CANDIDATE-003", BAY_2_POLY, decision="REJECTED")],
        )
        with pytest.raises(ReplayValidationError):
            extract_approved_draft_mappings(tampered_rej, frame_shape=(300, 400))

    def test_04_corrected_polygons_override_original_proposed_geometry(self):
        syn = SyntheticVideoReplayer(total_frames=5, fps=10.0, width=400, height=300)
        # Original proposed polygon kept stale in original_polygon_norm, admin moved bay right to BAY_2_POLY
        draft = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[
                _bay_entry(
                    "DRAFT-A01",
                    "CANDIDATE-001",
                    BAY_1_POLY,
                    decision="CORRECTED_AND_ACCEPTED",
                    corrected_poly=CORRECTED_BAY_1_POLY,
                )
            ],
        )
        mappings = extract_approved_draft_mappings(draft, frame_shape=(300, 400), expected_video_sha256=syn.sha256)
        assert mappings[0]["polygon"] == CORRECTED_BAY_1_POLY

    def test_05_invalid_geometry_prevents_replay(self):
        syn = SyntheticVideoReplayer(total_frames=4, fps=10.0, width=400, height=300)
        bowtie = [[0.1, 0.1], [0.4, 0.4], [0.4, 0.1], [0.1, 0.4]]
        draft = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[_bay_entry("DRAFT-A01", "CANDIDATE-001", bowtie)],
        )
        with pytest.raises(ReplayValidationError, match="SELF_INTERSECTING_POLYGON"):
            run_occupancy_replay(synthetic_replayer=syn, draft_payload=draft)

    def test_06_invalid_video_or_checksum_mismatch_prevents_replay(self, tmp_path):
        syn = SyntheticVideoReplayer(total_frames=4, fps=10.0, width=400, height=300)
        draft = _make_draft_payload(
            video_sha="DEADBEEF" * 8,
            approved_bays=[_bay_entry("DRAFT-A01", "CANDIDATE-001", BAY_1_POLY)],
        )
        with pytest.raises(ReplayValidationError, match="checksum mismatch"):
            run_occupancy_replay(synthetic_replayer=syn, draft_payload=draft)

        # Missing / invalid file on disk
        bad_file = tmp_path / "missing.mp4"
        with pytest.raises(FileNotFoundError):
            run_occupancy_replay(video_path=str(bad_file), draft_payload=draft)

    def test_07_and_08_initial_state_unknown_and_valid_empty_confirms_available(self):
        syn = SyntheticVideoReplayer(total_frames=4, fps=10.0, width=400, height=300)
        draft = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[_bay_entry("DRAFT-A01", "CANDIDATE-001", BAY_1_POLY)],
        )
        det = _ScriptedDetector(
            lambda _i, f: DetectionResult(
                status=STATUS_NO_VEHICLES,
                mode=MODE_YOLO_ACTIVE,
                detections=[],
                frame_shape=f.shape,
            )
        )
        res = run_occupancy_replay(
            synthetic_replayer=syn,
            draft_payload=draft,
            confirmation_threshold=3,
            detector=det,
        )
        assert res["initial_states"]["DRAFT-A01"]["occupancy_state"] == "UNKNOWN"
        # Frames 0 and 1 must still be UNKNOWN (< 3 confirmations)
        assert res["snapshots"][0]["states"]["DRAFT-A01"]["occupancy_state"] == "UNKNOWN"
        assert res["snapshots"][1]["states"]["DRAFT-A01"]["occupancy_state"] == "UNKNOWN"
        # Frame 2 (3rd reliable empty frame) confirms UNKNOWN -> AVAILABLE
        assert res["snapshots"][2]["states"]["DRAFT-A01"]["occupancy_state"] == "AVAILABLE"
        assert len(res["transitions"]) == 1
        assert res["transitions"][0]["previous_state"] == "UNKNOWN"
        assert res["transitions"][0]["new_state"] == "AVAILABLE"

    def test_09_and_10_vehicle_inside_bay_occupies_while_aisle_passing_vehicle_does_not(self):
        # 12 frames: frames 0..3 empty -> AVAILABLE; frames 4..7 car inside BAY_1 + car passing in bottom aisle;
        # frames 8..11 only aisle car remains while BAY_1 & BAY_2 are empty.
        syn = SyntheticVideoReplayer(total_frames=12, fps=10.0, width=400, height=300)
        draft = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[
                _bay_entry("DRAFT-A01", "CANDIDATE-001", BAY_1_POLY),
                _bay_entry("DRAFT-A02", "CANDIDATE-002", BAY_2_POLY),
            ],
        )

        def _script(idx: int, frame: np.ndarray) -> DetectionResult:
            # Passing aisle car down at y=200..270 (completely below BAY_1 & BAY_2 y=45..135)
            aisle_car = _reliable_car_det([40 + idx * 15, 200, 120 + idx * 15, 270], conf=0.91)
            dets = [aisle_car]
            if 4 <= idx <= 7:
                # Car parked cleanly inside BAY_1 (40..140, 45..135)
                dets.append(_reliable_car_det([48, 50, 132, 130], conf=0.87))
            return DetectionResult(
                status=STATUS_RELIABLE_DETECTIONS,
                mode=MODE_YOLO_ACTIVE,
                detections=dets,
                frame_shape=frame.shape,
            )

        res = run_occupancy_replay(
            synthetic_replayer=syn,
            draft_payload=draft,
            confirmation_threshold=3,
            detector=_ScriptedDetector(_script),
        )
        # DRAFT-A02 had passing aisle car near it the whole time -> must NEVER become OCCUPIED
        a02_transitions = [t for t in res["transitions"] if t["draft_space_id"] == "DRAFT-A02"]
        assert [t["new_state"] for t in a02_transitions] == ["AVAILABLE"]

        # DRAFT-A01 transitioned UNKNOWN -> AVAILABLE -> OCCUPIED -> AVAILABLE
        a01_transitions = [t for t in res["transitions"] if t["draft_space_id"] == "DRAFT-A01"]
        assert [(t["previous_state"], t["new_state"]) for t in a01_transitions] == [
            ("UNKNOWN", "AVAILABLE"),
            ("AVAILABLE", "OCCUPIED"),
            ("OCCUPIED", "AVAILABLE"),
        ]
        occ_ev = a01_transitions[1]
        assert occ_ev["confidence"] == 0.87
        assert occ_ev["triggering_detection"]["class"] == "car"

    def test_11_and_12_uncertain_and_detector_failure_never_emit_false_available_or_occupied(self):
        syn = SyntheticVideoReplayer(total_frames=8, fps=10.0, width=400, height=300)
        draft = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[_bay_entry("DRAFT-A01", "CANDIDATE-001", BAY_1_POLY)],
        )

        # Alternate UNCERTAIN, INVALID_FRAME, and DETECTOR_FAILURE
        statuses = [STATUS_UNCERTAIN, STATUS_INVALID_FRAME, STATUS_DETECTOR_FAILURE]
        det = _ScriptedDetector(
            lambda idx, f: DetectionResult(
                status=statuses[idx % len(statuses)],
                mode=MODE_YOLO_ACTIVE,
                detections=[],
                uncertain_detections=[_reliable_car_det([45, 50, 135, 130], conf=0.20)] if idx % 3 == 0 else [],
                reason="SIMULATED_DEGRADATION",
                frame_shape=f.shape,
            )
        )
        res = run_occupancy_replay(
            synthetic_replayer=syn,
            draft_payload=draft,
            confirmation_threshold=3,
            unknown_threshold=3,
            detector=det,
        )
        assert res["transitions"] == []
        for snap in res["snapshots"]:
            assert snap["states"]["DRAFT-A01"]["occupancy_state"] == "UNKNOWN"

    def test_13_sustained_uncertainty_transitions_back_to_unknown(self):
        syn = SyntheticVideoReplayer(total_frames=10, fps=10.0, width=400, height=300)
        draft = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[_bay_entry("DRAFT-A01", "CANDIDATE-001", BAY_1_POLY)],
        )

        def _script(idx: int, f: np.ndarray) -> DetectionResult:
            if idx < 4:
                return DetectionResult(status=STATUS_NO_VEHICLES, mode=MODE_YOLO_ACTIVE, detections=[], frame_shape=f.shape)
            return DetectionResult(
                status=STATUS_DETECTOR_FAILURE,
                mode=MODE_YOLO_ACTIVE,
                detections=[],
                reason="MODEL_TIMEOUT",
                frame_shape=f.shape,
            )

        res = run_occupancy_replay(
            synthetic_replayer=syn,
            draft_payload=draft,
            confirmation_threshold=3,
            unknown_threshold=4,
            detector=_ScriptedDetector(_script),
        )
        assert [(t["previous_state"], t["new_state"]) for t in res["transitions"]] == [
            ("UNKNOWN", "AVAILABLE"),
            ("AVAILABLE", "UNKNOWN"),
        ]
        assert res["latest_snapshot"]["states"]["DRAFT-A01"]["occupancy_state"] == "UNKNOWN"
        assert res["latest_snapshot"]["states"]["DRAFT-A01"]["confidence"] is None

    def test_14_and_15_no_duplicate_transitions_and_deterministic_repeat_runs(self):
        syn = SyntheticVideoReplayer(total_frames=10, fps=10.0, width=400, height=300)
        draft = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[_bay_entry("DRAFT-A01", "CANDIDATE-001", BAY_1_POLY)],
        )

        def _make_det():
            return _ScriptedDetector(
                lambda idx, f: DetectionResult(
                    status=STATUS_RELIABLE_DETECTIONS,
                    mode=MODE_YOLO_ACTIVE,
                    detections=[_reliable_car_det([45, 50, 135, 130], conf=0.82)] if idx >= 4 else [],
                    frame_shape=f.shape,
                )
            )

        r1 = run_occupancy_replay(synthetic_replayer=syn, draft_payload=draft, confirmation_threshold=3, detector=_make_det())
        r2 = run_occupancy_replay(synthetic_replayer=syn, draft_payload=draft, confirmation_threshold=3, detector=_make_det())

        # Zero duplicate adjacent transitions
        assert [(t["previous_state"], t["new_state"]) for t in r1["transitions"]] == [
            ("UNKNOWN", "AVAILABLE"),
            ("AVAILABLE", "OCCUPIED"),
        ]
        assert r1["transitions"] == r2["transitions"]
        assert r1["snapshots"] == r2["snapshots"]

    def test_16_and_17_backward_seeking_and_multi_bay_isolation(self):
        syn = SyntheticVideoReplayer(total_frames=10, fps=10.0, width=400, height=300)
        draft = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[
                _bay_entry("DRAFT-A01", "CANDIDATE-001", BAY_1_POLY),
                _bay_entry("DRAFT-A02", "CANDIDATE-002", BAY_2_POLY),
            ],
        )

        # Frames 0..2: both empty -> t=0.2 both AVAILABLE
        # Frames 3..9: only BAY_2 occupied -> t=0.5 BAY_2 becomes OCCUPIED while BAY_1 stays AVAILABLE
        def _script(idx: int, f: np.ndarray) -> DetectionResult:
            dets = [_reliable_car_det([225, 50, 315, 130], conf=0.90)] if idx >= 3 else []
            return DetectionResult(
                status=STATUS_RELIABLE_DETECTIONS if dets else STATUS_NO_VEHICLES,
                mode=MODE_YOLO_ACTIVE,
                detections=dets,
                frame_shape=f.shape,
            )

        tl = run_occupancy_replay(
            synthetic_replayer=syn,
            draft_payload=draft,
            confirmation_threshold=3,
            detector=_ScriptedDetector(_script),
        )

        # Seek forward to 0.7s -> A01 AVAILABLE, A02 OCCUPIED
        at_late = reconstruct_states_at_timestamp(tl, 0.7)
        assert at_late["states"]["DRAFT-A01"]["occupancy_state"] == "AVAILABLE"
        assert at_late["states"]["DRAFT-A02"]["occupancy_state"] == "OCCUPIED"
        assert at_late["summary_counts"] == {"total_approved": 2, "available": 1, "occupied": 1, "unknown": 0}

        # Seek backward to 0.25s -> both AVAILABLE cleanly without stale OCCUPIED carryover
        at_mid = reconstruct_states_at_timestamp(tl, 0.25)
        assert at_mid["states"]["DRAFT-A01"]["occupancy_state"] == "AVAILABLE"
        assert at_mid["states"]["DRAFT-A02"]["occupancy_state"] == "AVAILABLE"

        # Seek back before frame 2 confirmation (0.05s) -> both UNKNOWN cleanly
        at_early = reconstruct_states_at_timestamp(tl, 0.05)
        assert at_early["states"]["DRAFT-A01"]["occupancy_state"] == "UNKNOWN"
        assert at_early["states"]["DRAFT-A02"]["occupancy_state"] == "UNKNOWN"

    def test_18_no_production_camera_mapping_loaded(self, monkeypatch):
        import sys
        # Ensure mapping_loader / database sessions are not invoked by occupancy_replay
        if "ai.mapping_loader" in sys.modules:
            monkeypatch.setattr(
                sys.modules["ai.mapping_loader"],
                "load_camera_mappings_from_db",
                lambda *a, **kw: (_ for _ in ()).throw(AssertionError("Production mapping loader must never run")),
                raising=False,
            )
        syn = SyntheticVideoReplayer(total_frames=4, fps=10.0, width=400, height=300)
        draft = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[_bay_entry("DRAFT-A01", "CANDIDATE-001", BAY_1_POLY)],
        )
        det = _ScriptedDetector(
            lambda _i, f: DetectionResult(status=STATUS_NO_VEHICLES, mode=MODE_YOLO_ACTIVE, detections=[], frame_shape=f.shape)
        )
        res = run_occupancy_replay(synthetic_replayer=syn, draft_payload=draft, detector=det)
        assert res["source_type"] == "UPLOADED_VIDEO_REPLAY"
        assert res["is_production_mapping"] is False

    def test_19_pending_confirmation_and_bay_type_metadata_propagated(self):
        syn = SyntheticVideoReplayer(total_frames=8, fps=10.0, width=400, height=300)
        draft = _make_draft_payload(
            video_sha=syn.sha256,
            approved_bays=[
                {
                    "draft_slot_id": "DRAFT-EV01",
                    "slot_code": "EV-01",
                    "bay_type": "ev",
                    "candidate_id": "MANUAL-EV1",
                    "decision": "MANUAL_ADDED",
                    "active_polygon_norm": BAY_1_POLY,
                }
            ],
        )

        def _script(idx: int, frame: np.ndarray) -> DetectionResult:
            if idx < 3:
                return DetectionResult(status=STATUS_NO_VEHICLES, mode=MODE_YOLO_ACTIVE, detections=[], frame_shape=frame.shape)
            return DetectionResult(
                status=STATUS_RELIABLE_DETECTIONS,
                mode=MODE_YOLO_ACTIVE,
                detections=[_reliable_car_det([48, 50, 132, 130], conf=0.90)],
                frame_shape=frame.shape,
            )

        res = run_occupancy_replay(
            synthetic_replayer=syn,
            draft_payload=draft,
            confirmation_threshold=3,
            detector=_ScriptedDetector(_script),
        )
        assert res["approved_spaces"][0]["slot_code"] == "EV-01"
        assert res["approved_spaces"][0]["bay_type"] == "ev"
        # Frame 3 has 1 inside detection (< threshold 3): must show pending confirmation while still AVAILABLE
        snap3_meta = res["snapshots"][3]["states"]["DRAFT-EV01"]
        assert snap3_meta["slot_code"] == "EV-01"
        assert snap3_meta["bay_type"] == "ev"
        assert snap3_meta["occupancy_state"] == "AVAILABLE"
        assert snap3_meta["pending_confirmation"] is True
        assert snap3_meta["pending_track_label"] is not None
        # Frame 5 (3rd inside detection): confirms OCCUPIED and clears pending_confirmation
        snap5_meta = res["snapshots"][5]["states"]["DRAFT-EV01"]
        assert snap5_meta["occupancy_state"] == "OCCUPIED"
        assert snap5_meta["pending_confirmation"] is False
