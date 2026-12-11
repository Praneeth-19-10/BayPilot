"""
Deterministic regression tests for P0, P1, and P2 offline evaluation fixes.

Uses small hand-calculated in-memory fixtures and temporary files only.
Never modifies parksmart.db, never connects to live cameras or backend,
and never uses YOLO outputs as ground truth.
"""
from __future__ import annotations

import hashlib
import json
import os
from unittest.mock import patch

import cv2
import numpy as np
import pytest

from ai.detector import (
    DetectionResult,
    STATUS_DETECTOR_FAILURE,
    STATUS_INVALID_FRAME,
    STATUS_NO_VEHICLES,
    STATUS_UNCERTAIN,
    YOLOVehicleDetector,
)
from ai.evaluation.annotation import (
    AnnotationValidationError,
    GTAnnotationManifest,
    GTFrameAnnotation,
    GTPolygon,
    GTTransitionAnnotation,
    GTVehicleBox,
    MANIFEST_SCHEMA_VERSION,
    load_manifest,
    validate_manifest,
)
from ai.evaluation.eval_camera import EvalPolygonConfigError
from ai.evaluation.metrics import (
    OccupancyFrameResult,
    compute_default_transition_tolerance_seconds,
    compute_detection_metrics,
    compute_occupancy_metrics,
    match_frame_detections,
    validate_transition_tolerance_seconds,
)
from ai.evaluation.reporting import run_and_save
from ai.evaluation.runner import EvalConfig, run_evaluation
from ai.evaluation.video_replay import SyntheticVideoReplayer, probe_video


def _base_manifest(
    *,
    slots=("A01",),
    fps=10.0,
    width=640,
    height=480,
    frame_annotations=None,
    transitions=None,
    uncertain_intervals=None,
    video_sha256=None,
) -> GTAnnotationManifest:
    return GTAnnotationManifest(
        schema_version=MANIFEST_SCHEMA_VERSION,
        video_filename="fixture.mp4",
        video_sha256=video_sha256,
        evaluation_camera_id="EVAL-REG-CAM",
        frame_width=width,
        frame_height=height,
        fps=fps,
        is_synthetic=True,
        annotated_slots=list(slots),
        polygons=[
            GTPolygon(sc, [[0.10, 0.20], [0.40, 0.20], [0.40, 0.70], [0.10, 0.70]], source="MANUAL")
            for sc in slots
        ],
        frame_annotations=frame_annotations if frame_annotations is not None else [],
        transitions=transitions if transitions is not None else [],
        uncertain_intervals=uncertain_intervals if uncertain_intervals is not None else [],
    )


def _ofr(
    frame_index: int,
    slot_code: str,
    gt_state: str,
    pred_state: str,
    *,
    is_occluded: bool = False,
    is_det_uncertain: bool = False,
    is_unannotated_gt: bool = False,
    in_uncertain_interval: bool = False,
    timestamp_seconds: float | None = None,
    frame_duration_seconds: float | None = None,
) -> OccupancyFrameResult:
    return OccupancyFrameResult(
        frame_index=frame_index,
        slot_code=slot_code,
        gt_state=gt_state,
        predicted_state=pred_state,
        is_occluded=is_occluded,
        matched=(not is_unannotated_gt and not is_occluded and pred_state == gt_state),
        is_uncertain_gt=(is_occluded or in_uncertain_interval or gt_state in ("UNKNOWN", "OCCLUDED")),
        is_detector_uncertain=is_det_uncertain,
        timestamp_seconds=timestamp_seconds,
        frame_duration_seconds=frame_duration_seconds,
        in_uncertain_interval=in_uncertain_interval,
        is_unannotated_gt=is_unannotated_gt,
    )


# ===========================================================================
# 1-9: P0 Occupancy Confusion Matrix, Denominators & Uncertainty Separation
# ===========================================================================

class TestOccupancyConfusionMatrixAndUncertainty:
    def test_01_occupied_occupied_confusion_counts(self):
        manifest = _base_manifest()
        obs = [_ofr(0, "A01", "OCCUPIED", "OCCUPIED"), _ofr(1, "A01", "OCCUPIED", "OCCUPIED")]
        om = compute_occupancy_metrics(obs, manifest, [])
        assert om.occupied_tp == 2
        assert om.occupied_fp == 0
        assert om.occupied_fn == 0
        assert om.occupied_tn == 0
        assert om.available_tn == 2
        assert om.available_fn == 0
        assert om.available_fp == 0
        assert om.available_tp == 0
        assert om.occupied_precision == 1.0
        assert om.occupied_recall == 1.0
        assert om.occupied_f1 == 1.0
        # Zero denominator for AVAILABLE -> None, never 0 or 1.0
        assert om.available_precision is None
        assert om.available_recall is None
        assert om.available_f1 is None

    def test_02_available_available_confusion_counts(self):
        manifest = _base_manifest()
        obs = [_ofr(0, "A01", "AVAILABLE", "AVAILABLE"), _ofr(1, "A01", "AVAILABLE", "AVAILABLE")]
        om = compute_occupancy_metrics(obs, manifest, [])
        assert om.available_tp == 2
        assert om.available_fp == 0
        assert om.available_fn == 0
        assert om.available_tn == 0
        assert om.occupied_tn == 2
        assert om.occupied_fp == 0
        assert om.occupied_precision is None
        assert om.occupied_recall is None
        assert om.available_precision == 1.0
        assert om.available_recall == 1.0
        assert om.available_f1 == 1.0

    def test_03_occupied_predicted_available_confusion(self):
        manifest = _base_manifest()
        obs = [_ofr(0, "A01", "OCCUPIED", "AVAILABLE")]
        om = compute_occupancy_metrics(obs, manifest, [])
        assert om.occupied_fn == 1
        assert om.available_fp == 1
        assert om.occupied_tp == 0 and om.occupied_fp == 0 and om.occupied_tn == 0
        assert om.available_tp == 0 and om.available_fn == 0 and om.available_tn == 0

    def test_04_available_predicted_occupied_confusion(self):
        manifest = _base_manifest()
        obs = [_ofr(0, "A01", "AVAILABLE", "OCCUPIED")]
        om = compute_occupancy_metrics(obs, manifest, [])
        assert om.occupied_fp == 1
        assert om.available_fn == 1
        assert om.occupied_tp == 0 and om.occupied_fn == 0 and om.occupied_tn == 0
        assert om.available_tp == 0 and om.available_fp == 0 and om.available_tn == 0

    def test_04b_hand_calculated_mixed_matrix_precision_recall_f1(self):
        # 2x (OCC,OCC), 1x (OCC,AVAIL), 3x (AVAIL,AVAIL), 1x (AVAIL,OCC) => 7 evaluable
        manifest = _base_manifest()
        obs = [
            _ofr(0, "A01", "OCCUPIED", "OCCUPIED"),
            _ofr(1, "A01", "OCCUPIED", "OCCUPIED"),
            _ofr(2, "A01", "OCCUPIED", "AVAILABLE"),
            _ofr(3, "A01", "AVAILABLE", "AVAILABLE"),
            _ofr(4, "A01", "AVAILABLE", "AVAILABLE"),
            _ofr(5, "A01", "AVAILABLE", "AVAILABLE"),
            _ofr(6, "A01", "AVAILABLE", "OCCUPIED"),
        ]
        om = compute_occupancy_metrics(obs, manifest, [])
        assert om.total_evaluated_frames == 7
        assert (om.occupied_tp, om.occupied_fp, om.occupied_fn, om.occupied_tn) == (2, 1, 1, 3)
        assert (om.available_tp, om.available_fp, om.available_fn, om.available_tn) == (3, 1, 1, 2)
        assert abs(om.occupied_precision - 2 / 3) < 1e-9
        assert abs(om.occupied_recall - 2 / 3) < 1e-9
        assert abs(om.occupied_f1 - 2 / 3) < 1e-9
        assert abs(om.available_precision - 3 / 4) < 1e-9
        assert abs(om.available_recall - 3 / 4) < 1e-9
        assert abs(om.available_f1 - 3 / 4) < 1e-9

    def test_05_unknown_excluded_from_class_confusion_matrices(self):
        manifest = _base_manifest()
        obs = [
            _ofr(0, "A01", "AVAILABLE", "AVAILABLE"),
            _ofr(1, "A01", "OCCUPIED", "OCCUPIED"),
            _ofr(2, "A01", "AVAILABLE", "UNKNOWN", is_det_uncertain=True),
            _ofr(3, "A01", "OCCUPIED", "UNKNOWN", is_det_uncertain=True),
        ]
        om = compute_occupancy_metrics(obs, manifest, [])
        assert om.total_evaluated_frames == 4
        assert om.unknown_frames == 2
        assert (om.occupied_tp, om.occupied_fp, om.occupied_fn, om.occupied_tn) == (1, 0, 0, 1)
        assert (om.available_tp, om.available_fp, om.available_fn, om.available_tn) == (1, 0, 0, 1)
        assert om.occupied_precision == 1.0 and om.available_precision == 1.0

    def test_06_unannotated_observations_excluded_from_denominators(self):
        manifest = _base_manifest()
        obs = [
            _ofr(0, "A01", "AVAILABLE", "AVAILABLE"),
            _ofr(1, "A01", "UNKNOWN", "AVAILABLE", is_unannotated_gt=True),
            _ofr(2, "A01", "UNKNOWN", "OCCUPIED", is_unannotated_gt=True),
        ]
        om = compute_occupancy_metrics(obs, manifest, [])
        assert om.total_observations == 3
        assert om.unannotated_observations == 2
        assert om.total_evaluated_frames == 1
        assert om.available_tp == 1 and om.occupied_fp == 0

    def test_07_occluded_observations_consistently_excluded(self):
        manifest = _base_manifest()
        obs = [
            _ofr(0, "A01", "OCCUPIED", "OCCUPIED"),
            _ofr(1, "A01", "OCCUPIED", "AVAILABLE", is_occluded=True),  # from occluded_slots
            _ofr(2, "A01", "OCCLUDED", "OCCUPIED", is_occluded=False),  # from bay_states="OCCLUDED" alone
        ]
        om = compute_occupancy_metrics(obs, manifest, [])
        assert om.occluded_frames_skipped == 2
        assert om.total_evaluated_frames == 1
        assert om.occupied_tp == 1 and om.occupied_fn == 0

    def test_08_gt_uncertain_intervals_applied_correctly(self):
        manifest = _base_manifest(
            uncertain_intervals=[{"slot_code": "A01", "start_frame": 1, "end_frame": 2, "reason": "manoeuvre"}]
        )
        obs = [
            _ofr(0, "A01", "AVAILABLE", "AVAILABLE"),
            _ofr(1, "A01", "OCCUPIED", "AVAILABLE"),  # inside uncertain_intervals -> excluded from FN!
            _ofr(2, "A01", "OCCUPIED", "UNKNOWN", is_det_uncertain=True),  # inside uncertain_intervals -> GT uncertain, not pred unknown
            _ofr(3, "A01", "OCCUPIED", "OCCUPIED"),
        ]
        om = compute_occupancy_metrics(obs, manifest, [])
        assert om.gt_uncertain_observations == 2
        assert om.unknown_frames == 0
        assert om.total_evaluated_frames == 2
        assert om.occupied_fn == 0 and om.occupied_tp == 1 and om.available_tp == 1

    def test_09_unknown_duration_calculated_correctly(self):
        manifest = _base_manifest()
        # Case A: explicit frame_duration_seconds (0.2s per sampled frame, 3 UNKNOWN frames = 0.6s)
        obs_dur = [
            _ofr(0, "A01", "AVAILABLE", "AVAILABLE", timestamp_seconds=0.0, frame_duration_seconds=0.2),
            _ofr(1, "A01", "AVAILABLE", "UNKNOWN", is_det_uncertain=True, timestamp_seconds=0.2, frame_duration_seconds=0.2),
            _ofr(2, "A01", "AVAILABLE", "UNKNOWN", is_det_uncertain=True, timestamp_seconds=0.4, frame_duration_seconds=0.2),
            _ofr(3, "A01", "OCCUPIED", "UNKNOWN", is_det_uncertain=True, timestamp_seconds=0.6, frame_duration_seconds=0.2),
        ]
        om_dur = compute_occupancy_metrics(obs_dur, manifest, [])
        assert om_dur.unknown_frames == 3
        assert abs(om_dur.unknown_duration_seconds - 0.6) < 1e-9

        # Case B: timestamps without frame_duration_seconds (0.5s step inferred)
        obs_ts = [
            _ofr(0, "A01", "AVAILABLE", "UNKNOWN", is_det_uncertain=True, timestamp_seconds=0.0),
            _ofr(1, "A01", "AVAILABLE", "UNKNOWN", is_det_uncertain=True, timestamp_seconds=0.5),
            _ofr(2, "A01", "AVAILABLE", "AVAILABLE", timestamp_seconds=1.0),
        ]
        om_ts = compute_occupancy_metrics(obs_ts, manifest, [])
        assert abs(om_ts.unknown_duration_seconds - 1.0) < 1e-9

        # Case C: zero unknown -> 0.0
        om_zero = compute_occupancy_metrics([_ofr(0, "A01", "AVAILABLE", "AVAILABLE")], manifest, [])
        assert om_zero.unknown_duration_seconds == 0.0


# ===========================================================================
# 10-12: P1 Detection Class Matching & Partial Bounding-Box Annotations
# ===========================================================================

class TestDetectionClassMatchingAndPartialAnnotations:
    def test_10_class_mismatch_detected_not_counted_as_class_tp(self):
        manifest = _base_manifest(frame_annotations=[
            GTFrameAnnotation(
                frame_index=0,
                timestamp_seconds=0.0,
                boxes_annotated=True,
                bay_states={"A01": "OCCUPIED"},
                vehicle_boxes={"A01": [GTVehicleBox(100, 100, 220, 220, vehicle_class="car")]},
            )
        ])
        fm = match_frame_detections(
            0,
            [{"box": [100, 100, 220, 220], "confidence": 0.91, "class": "motorcycle"}],
            manifest.frame_annotations[0],
        )
        dm = compute_detection_metrics([fm], manifest)
        assert fm.class_mismatch_count == 1
        assert fm.class_mismatches[0]["gt_class"] == "car"
        assert fm.class_mismatches[0]["pred_class"] == "motorcycle"
        # Class-aware counts reject wrong class
        assert dm.class_tp == 0 and dm.class_fp == 1 and dm.class_fn == 1
        assert dm.class_precision == 0.0 and dm.class_recall == 0.0 and dm.class_f1 == 0.0
        # Localization sees correct location
        assert dm.localization_tp == 1 and dm.localization_fp == 0 and dm.localization_fn == 0
        assert dm.localization_precision == 1.0 and dm.localization_recall == 1.0
        assert dm.classification_accuracy == 0.0

    def test_11_mixed_localization_vs_classification_metrics(self):
        manifest = _base_manifest(
            slots=("A01", "A02"),
            frame_annotations=[
                GTFrameAnnotation(
                    frame_index=0,
                    timestamp_seconds=0.0,
                    boxes_annotated=True,
                    bay_states={"A01": "OCCUPIED", "A02": "OCCUPIED"},
                    vehicle_boxes={
                        "A01": [GTVehicleBox(50, 50, 150, 150, vehicle_class="car")],
                        "A02": [GTVehicleBox(250, 50, 350, 150, vehicle_class="car")],
                    },
                )
            ],
        )
        preds = [
            {"box": [50, 50, 150, 150], "confidence": 0.9, "class": "car"},
            {"box": [250, 50, 350, 150], "confidence": 0.85, "class": "truck"},
        ]
        fm = match_frame_detections(0, preds, manifest.frame_annotations[0])
        dm = compute_detection_metrics([fm], manifest)
        # Localization: 2/2
        assert dm.localization_precision == 1.0 and dm.localization_recall == 1.0 and dm.localization_f1 == 1.0
        # Class-aware: 1 car matched, 1 truck FP, 1 car FN -> P=0.5, R=0.5, F1=0.5
        assert dm.class_tp == 1 and dm.class_fp == 1 and dm.class_fn == 1
        assert dm.class_precision == 0.5 and dm.class_recall == 0.5 and dm.class_f1 == 0.5
        assert dm.classification_accuracy == 0.5

    def test_12_partial_bounding_box_annotation_and_failure_separation(self):
        fa0_occ_only = GTFrameAnnotation(0, 0.0, {"A01": "OCCUPIED"}, vehicle_boxes={}, boxes_annotated=False)
        fa1_legacy_empty = GTFrameAnnotation(1, 0.1, {"A01": "OCCUPIED"}, vehicle_boxes={}, boxes_annotated=None)
        fa2_true_empty = GTFrameAnnotation(2, 0.2, {"A01": "AVAILABLE"}, vehicle_boxes={}, boxes_annotated=True)
        fa3_boxed = GTFrameAnnotation(
            3, 0.3, {"A01": "OCCUPIED"},
            vehicle_boxes={"A01": [GTVehicleBox(50, 50, 150, 150, "car")]},
            boxes_annotated=True,
        )
        fa4_boxed_crash = GTFrameAnnotation(
            4, 0.4, {"A01": "OCCUPIED"},
            vehicle_boxes={"A01": [GTVehicleBox(50, 50, 150, 150, "car")]},
            boxes_annotated=True,
        )
        manifest = _base_manifest(frame_annotations=[fa0_occ_only, fa1_legacy_empty, fa2_true_empty, fa3_boxed, fa4_boxed_crash])
        car_pred = [{"box": [50, 50, 150, 150], "confidence": 0.9, "class": "car"}]

        fms = [
            match_frame_detections(0, car_pred, fa0_occ_only),  # skipped: boxes_annotated=False
            match_frame_detections(1, car_pred, fa1_legacy_empty),  # skipped: None + empty boxes
            match_frame_detections(2, [], fa2_true_empty),  # evaluated: true empty, 0 preds
            match_frame_detections(3, car_pred, fa3_boxed),  # evaluated: 1 TP
            match_frame_detections(4, [], fa4_boxed_crash, detection_status=STATUS_DETECTOR_FAILURE),  # excluded crash!
        ]
        dm = compute_detection_metrics(fms, manifest)
        assert dm.bounding_box_gt_available is True
        assert dm.frames_with_gt_boxes == 2  # frames 2 and 3
        assert dm.frames_without_gt_boxes == 2  # frames 0 and 1
        assert dm.frames_excluded_detector_failure == 1  # frame 4
        assert dm.total_tp == 1 and dm.total_fp == 0 and dm.total_fn == 0
        assert dm.precision == 1.0 and dm.recall == 1.0

        # Also verify explicit boxes_annotated=True with empty GT penalizes an extra prediction as FP
        fm_fp = match_frame_detections(2, car_pred, fa2_true_empty)
        assert fm_fp.fp == 1


# ===========================================================================
# 13-18: P0 One-to-One ENTRY/EXIT Transition Matching & Configurable Tolerance
# ===========================================================================

class TestTransitionMatchingPolicy:
    def test_13_duplicate_entry_counted_once_with_duplicate_and_false_flags(self):
        manifest = _base_manifest(
            transitions=[GTTransitionAnnotation("A01", "ENTRY", 20, 2.0, "AVAILABLE", "OCCUPIED")]
        )
        preds = [
            {"slot_code": "A01", "occupancy_state": "OCCUPIED", "frame_index": 23, "frame_timestamp_seconds": 2.3},
            {"slot_code": "A01", "occupancy_state": "OCCUPIED", "frame_index": 30, "frame_timestamp_seconds": 3.0},
        ]
        om = compute_occupancy_metrics([], manifest, preds, max_transition_delay_seconds=3.0)
        assert om.correct_entry_transitions == 1
        assert om.duplicate_transitions == 1
        assert om.false_entry_transitions == 1
        assert om.missed_entry_transitions == 0
        assert len(om.entry_delays_seconds) == 1
        assert abs(om.entry_delays_seconds[0] - 0.3) < 1e-9

    def test_14_duplicate_exit_counted_once(self):
        manifest = _base_manifest(
            transitions=[GTTransitionAnnotation("A01", "EXIT", 50, 5.0, "OCCUPIED", "AVAILABLE")]
        )
        preds = [
            {"slot_code": "A01", "occupancy_state": "AVAILABLE", "frame_index": 52, "frame_timestamp_seconds": 5.2},
            {"slot_code": "A01", "occupancy_state": "AVAILABLE", "frame_index": 58, "frame_timestamp_seconds": 5.8},
        ]
        om = compute_occupancy_metrics([], manifest, preds, max_transition_delay_seconds=3.0)
        assert om.correct_exit_transitions == 1
        assert om.duplicate_transitions == 1
        assert om.false_exit_transitions == 1
        assert om.missed_exit_transitions == 0

    def test_15_missing_entry_counted(self):
        manifest = _base_manifest(
            transitions=[GTTransitionAnnotation("A01", "ENTRY", 20, 2.0, "AVAILABLE", "OCCUPIED")]
        )
        om = compute_occupancy_metrics([], manifest, [], max_transition_delay_seconds=3.0)
        assert om.correct_entry_transitions == 0
        assert om.missed_entry_transitions == 1
        assert om.missed_transitions == 1

    def test_16_missing_exit_counted(self):
        manifest = _base_manifest(
            transitions=[
                GTTransitionAnnotation("A01", "ENTRY", 20, 2.0, "AVAILABLE", "OCCUPIED"),
                GTTransitionAnnotation("A01", "EXIT", 50, 5.0, "OCCUPIED", "AVAILABLE"),
            ]
        )
        preds = [{"slot_code": "A01", "occupancy_state": "OCCUPIED", "frame_index": 22, "frame_timestamp_seconds": 2.2}]
        om = compute_occupancy_metrics([], manifest, preds, max_transition_delay_seconds=3.0)
        assert om.correct_entry_transitions == 1
        assert om.correct_exit_transitions == 0
        assert om.missed_entry_transitions == 0
        assert om.missed_exit_transitions == 1

    def test_17_extreme_delayed_transition_rejected(self):
        manifest = _base_manifest(
            transitions=[GTTransitionAnnotation("A01", "ENTRY", 20, 2.0, "AVAILABLE", "OCCUPIED")]
        )
        preds = [{"slot_code": "A01", "occupancy_state": "OCCUPIED", "frame_index": 1200, "frame_timestamp_seconds": 120.0}]
        om = compute_occupancy_metrics([], manifest, preds, max_transition_delay_seconds=3.0)
        assert om.correct_entry_transitions == 0
        assert om.false_entry_transitions == 1
        assert om.missed_entry_transitions == 1
        assert om.entry_delays_seconds == []

    def test_18_boundary_transition_tolerance_and_policy_formula(self):
        # Default policy: max(3.0, 2 * 3 * 1 / 10) = 3.0; for low sampling max(3.0, 2 * 3 * 5 / 2) = 15.0
        assert compute_default_transition_tolerance_seconds(3, 1, 10.0) == 3.0
        assert compute_default_transition_tolerance_seconds(3, 5, 2.0) == 15.0
        with pytest.raises(ValueError):
            validate_transition_tolerance_seconds(-0.5)

        manifest = _base_manifest(
            transitions=[GTTransitionAnnotation("A01", "ENTRY", 100, 10.0, "AVAILABLE", "OCCUPIED")]
        )
        # Exactly on inclusive boundary: |13.0 - 10.0| == 3.0 <= 3.0 -> matches
        om_in = compute_occupancy_metrics(
            [], manifest,
            [{"slot_code": "A01", "occupancy_state": "OCCUPIED", "frame_index": 130, "frame_timestamp_seconds": 13.0}],
            max_transition_delay_seconds=3.0,
        )
        assert om_in.correct_entry_transitions == 1

        # Just outside boundary: |13.001 - 10.0| == 3.001 > 3.0 -> rejected
        om_out = compute_occupancy_metrics(
            [], manifest,
            [{"slot_code": "A01", "occupancy_state": "OCCUPIED", "frame_index": 131, "frame_timestamp_seconds": 13.001}],
            max_transition_delay_seconds=3.0,
        )
        assert om_out.correct_entry_transitions == 0
        assert om_out.false_entry_transitions == 1 and om_out.missed_entry_transitions == 1


# ===========================================================================
# 19-22: P1 Annotation Manifest Validation Hardening
# ===========================================================================

class TestAnnotationValidationHardening:
    def test_19_negative_non_finite_and_non_monotonic_timestamps_rejected(self):
        m1 = _base_manifest(frame_annotations=[GTFrameAnnotation(0, -0.5, {"A01": "AVAILABLE"})])
        assert any("timestamp_seconds" in e for e in validate_manifest(m1))

        m2 = _base_manifest(frame_annotations=[GTFrameAnnotation(0, float("nan"), {"A01": "AVAILABLE"})])
        assert any("timestamp_seconds" in e for e in validate_manifest(m2))

        m3 = _base_manifest(
            frame_annotations=[
                GTFrameAnnotation(0, 0.0, {"A01": "AVAILABLE"}),
                GTFrameAnnotation(20, 2.0, {"A01": "AVAILABLE"}),
                GTFrameAnnotation(30, 1.5, {"A01": "OCCUPIED"}),  # backwards timestamp
            ]
        )
        assert any("non-monotonic" in e for e in validate_manifest(m3))

        m4 = _base_manifest(
            transitions=[GTTransitionAnnotation("A01", "ENTRY", 5, float("inf"), "AVAILABLE", "OCCUPIED")]
        )
        assert any("timestamp_seconds" in e for e in validate_manifest(m4))

    def test_20_invalid_bounding_box_coordinates_rejected(self):
        # Inverted box
        m1 = _base_manifest(frame_annotations=[
            GTFrameAnnotation(0, 0.0, {"A01": "OCCUPIED"}, {"A01": [GTVehicleBox(200, 100, 100, 200, "car")]})
        ])
        assert any("inverted" in e for e in validate_manifest(m1))

        # Out-of-frame box (exceeds 640x480)
        m2 = _base_manifest(frame_annotations=[
            GTFrameAnnotation(0, 0.0, {"A01": "OCCUPIED"}, {"A01": [GTVehicleBox(100, 100, 700, 200, "car")]})
        ])
        assert any("exceeds declared frame bounds" in e for e in validate_manifest(m2))

        # Non-finite box
        m3 = _base_manifest(frame_annotations=[
            GTFrameAnnotation(0, 0.0, {"A01": "OCCUPIED"}, {"A01": [GTVehicleBox(float("nan"), 10, 50, 50, "car")]})
        ])
        assert any("non-finite" in e for e in validate_manifest(m3))

    def test_21_invalid_uncertain_intervals_rejected(self):
        m1 = _base_manifest(uncertain_intervals=[{"slot_code": "A01", "start_frame": 20, "end_frame": 10}])
        assert any("precedes start_frame" in e for e in validate_manifest(m1))

        m2 = _base_manifest(uncertain_intervals=[{"slot_code": "A01", "start_frame": -1, "end_frame": 5}])
        assert any("start_frame" in e for e in validate_manifest(m2))

        m3 = _base_manifest(uncertain_intervals=[{"slot_code": "UNKNOWN-SLOT", "start_frame": 0, "end_frame": 5}])
        assert any("not in annotated_slots" in e for e in validate_manifest(m3))

    def test_22_contradictory_annotations_rejected(self):
        # AVAILABLE marked occluded
        m1 = _base_manifest(frame_annotations=[
            GTFrameAnnotation(0, 0.0, {"A01": "AVAILABLE"}, occluded_slots=["A01"])
        ])
        assert any("contradiction" in e.lower() for e in validate_manifest(m1))

        # AVAILABLE with vehicle_boxes assigned to that bay
        m2 = _base_manifest(frame_annotations=[
            GTFrameAnnotation(0, 0.0, {"A01": "AVAILABLE"}, {"A01": [GTVehicleBox(100, 100, 200, 200, "car")]})
        ])
        assert any("contradiction" in e.lower() for e in validate_manifest(m2))

        # Invalid ENTRY/EXIT transition polarity & self-transition
        m3 = _base_manifest(transitions=[
            GTTransitionAnnotation("A01", "ENTRY", 10, 1.0, "AVAILABLE", "AVAILABLE"),
            GTTransitionAnnotation("A01", "EXIT", 20, 2.0, "AVAILABLE", "OCCUPIED"),
        ])
        errs3 = validate_manifest(m3)
        assert any("impossible transition" in e for e in errs3)
        assert any("EXIT transition" in e for e in errs3)

        # Duplicate annotated_slots
        m4 = _base_manifest(slots=("A01", "A01"))
        assert any("duplicate slot identifier" in e for e in validate_manifest(m4))


# ===========================================================================
# 23-25: P1/P2 Video Verification, Fail-Closed Geometry, Safety & Reporting
# ===========================================================================

class TestRunnerVerificationSafetyAndReporting:
    def test_23_video_metadata_mismatch_and_invalid_fps_rejected(self, tmp_path):
        syn = SyntheticVideoReplayer(total_frames=20, fps=10.0, width=640, height=480)
        poly_specs = [{"slot_code": "A01", "polygon": [[0.1, 0.2], [0.4, 0.2], [0.4, 0.7], [0.1, 0.7]]}]

        # Wrong dimensions in manifest
        m_dim = _base_manifest(width=1280, height=720, fps=10.0)
        with pytest.raises(ValueError, match="dimensions mismatch"):
            run_evaluation(EvalConfig(synthetic_replayer=syn, polygon_specs=poly_specs, manifest=m_dim))

        # Wrong FPS in manifest
        m_fps = _base_manifest(width=640, height=480, fps=30.0)
        with pytest.raises(ValueError, match="FPS mismatch"):
            run_evaluation(EvalConfig(synthetic_replayer=syn, polygon_specs=poly_specs, manifest=m_fps))

        # Wrong SHA-256 in manifest
        m_sha = _base_manifest(width=640, height=480, fps=10.0, video_sha256="A" * 64)
        with pytest.raises(ValueError, match="video_sha256 mismatch"):
            run_evaluation(EvalConfig(synthetic_replayer=syn, polygon_specs=poly_specs, manifest=m_sha))

        # Frame index exceeding total_frames
        m_oob = _base_manifest(
            width=640, height=480, fps=10.0,
            frame_annotations=[GTFrameAnnotation(25, 2.5, {"A01": "AVAILABLE"})],
        )
        with pytest.raises(AnnotationValidationError, match="exceeds video total_frames"):
            run_evaluation(EvalConfig(synthetic_replayer=syn, polygon_specs=poly_specs, manifest=m_oob))

        # Invalid fps=0 reported by OpenCV VideoCapture must fail loudly (no silent 25.0 fallback)
        fake_mp4 = tmp_path / "zero_fps.mp4"
        fake_mp4.write_bytes(b"\x00" * 64)
        mock_cap = patch("cv2.VideoCapture").start()
        try:
            inst = mock_cap.return_value
            inst.isOpened.return_value = True
            inst.get.side_effect = lambda prop: {
                cv2.CAP_PROP_FRAME_WIDTH: 640,
                cv2.CAP_PROP_FRAME_HEIGHT: 480,
                cv2.CAP_PROP_FPS: 0.0,
                cv2.CAP_PROP_FRAME_COUNT: 10,
                cv2.CAP_PROP_FOURCC: 0,
            }.get(prop, 0)
            with pytest.raises(ValueError, match="Invalid or missing video FPS"):
                probe_video(str(fake_mp4))
        finally:
            patch.stopall()

    def test_24_polygon_geometry_mismatch_fails_closed(self):
        syn = SyntheticVideoReplayer(total_frames=10, fps=10.0, width=640, height=480)
        # Aspect ratio mismatch vs expected 1280x720 must fail closed (EvalPolygonConfigError)
        with pytest.raises(EvalPolygonConfigError):
            run_evaluation(EvalConfig(
                synthetic_replayer=syn,
                expected_frame_size=(1280, 720),
                polygon_specs=[{"slot_code": "A01", "polygon": [[0.1, 0.2], [0.4, 0.2], [0.4, 0.7], [0.1, 0.7]]}],
            ))

        # Annotated slot missing a valid polygon mapping must fail closed
        manifest = _base_manifest(slots=("A01", "A02"))
        with pytest.raises(EvalPolygonConfigError, match="missing valid polygon"):
            run_evaluation(EvalConfig(
                synthetic_replayer=syn,
                polygon_specs=[{"slot_code": "A01", "polygon": [[0.1, 0.2], [0.4, 0.2], [0.4, 0.7], [0.1, 0.7]]}],
                manifest=manifest,
            ))

    def test_25_cached_available_does_not_cause_false_safety_violation_and_reports_metadata(self, tmp_path):
        # Frames 0..2 establish AVAILABLE cleanly; frames 3..5 experience DETECTOR_FAILURE with unknown_threshold=None
        syn = SyntheticVideoReplayer(total_frames=6, fps=6.0, width=640, height=480)
        poly_specs = [{"slot_code": "A01", "polygon": [[0.1, 0.2], [0.4, 0.2], [0.4, 0.7], [0.1, 0.7]]}]
        manifest = _base_manifest(
            width=640, height=480, fps=6.0,
            frame_annotations=[GTFrameAnnotation(i, round(i / 6.0, 6), {"A01": "AVAILABLE"}) for i in range(6)],
        )

        seq = [
            DetectionResult(status=STATUS_NO_VEHICLES, mode="YOLO_ACTIVE"),
            DetectionResult(status=STATUS_NO_VEHICLES, mode="YOLO_ACTIVE"),
            DetectionResult(status=STATUS_NO_VEHICLES, mode="YOLO_ACTIVE"),
            DetectionResult(status=STATUS_DETECTOR_FAILURE, mode="YOLO_ACTIVE", reason="SIM_CRASH"),
            DetectionResult(status=STATUS_INVALID_FRAME, mode="YOLO_ACTIVE", reason="SIM_BAD_FRAME"),
            DetectionResult(status=STATUS_UNCERTAIN, mode="YOLO_ACTIVE", reason="LOW_CONF"),
        ]
        call_idx = [0]

        def _fake_detect(self, frame):
            r = seq[min(call_idx[0], len(seq) - 1)]
            call_idx[0] += 1
            return r

        with patch.object(YOLOVehicleDetector, "detect_vehicles_with_status", _fake_detect):
            result = run_evaluation(EvalConfig(
                synthetic_replayer=syn,
                polygon_specs=poly_specs,
                manifest=manifest,
                confirmation_threshold=3,
                unknown_threshold=None,
                results_dir=str(tmp_path),
                run_label="safety_and_metadata_test",
            ))

        # No false SAFETY_VIOLATION despite cached state == AVAILABLE when detector failed on frames 3..5
        assert result.errors == []
        om = result.occupancy_metrics
        assert om is not None
        assert om.false_available_on_detector_failure == 0
        assert om.false_occupied_on_uncertain == 0
        assert om.available_tp == 3
        assert om.unknown_frames == 3
        assert om.total_evaluated_frames == 6

        # P2 Reporting verification
        paths = run_and_save(result, str(tmp_path))
        with open(paths["json"], "r", encoding="utf-8") as fh:
            j = json.load(fh)
        assert j["model"]["model_name"] == "yolov8n.pt"
        assert len(j["model"]["model_sha256"]) == 64
        assert j["detector_config"]["iou_threshold"] == 0.5
        assert j["detector_config"]["max_transition_delay_seconds"] == 3.0
        assert len(j["polygon_definitions"]) == 1
        assert j["annotation_schema_version"] == "1.0"
        assert j["detection_metrics"]["precision"] is None  # never 0 when unavailable

        with open(paths["markdown"], "r", encoding="utf-8") as fh:
            md = fh.read()
        assert "yolov8n.pt" in md
        assert j["model"]["model_sha256"] in md
        assert "N/A" in md

    def test_example_manifest_file_passes_hardened_validation(self):
        example_path = os.path.join(
            os.path.dirname(__file__), "..", "evaluation", "example_manifest.json"
        )
        manifest = load_manifest(example_path)
        assert manifest.schema_version == "1.0"
        assert len(manifest.annotated_slots) == 2
