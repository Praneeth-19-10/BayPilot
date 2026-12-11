import os
import sys
import types

import numpy as np
import pytest

from ai.camera_service import AICameraService
from ai.demo_video_generator import ParkingFootageSimulator
from ai.detector import (
    DEFAULT_YOLO_WEIGHTS_PATH,
    DetectionList,
    DetectionResult,
    ENV_YOLO_WEIGHTS,
    MODE_OPENCV_FALLBACK,
    MODE_UNAVAILABLE,
    MODE_YOLO_ACTIVE,
    POLICY_AUTO_FALLBACK,
    POLICY_YOLO_ONLY,
    STATUS_DETECTOR_FAILURE,
    STATUS_INVALID_FRAME,
    STATUS_NO_VEHICLES,
    STATUS_RELIABLE_DETECTIONS,
    STATUS_UNCERTAIN,
    VEHICLE_CLASS_IDS,
    YOLOVehicleDetector,
)
from ai.polygon_matcher import MultiFrameSlotMatcher


def test_01_provisioned_yolov8n_loads_from_any_cwd_and_supports_override(tmp_path, monkeypatch):
    assert os.path.isfile(DEFAULT_YOLO_WEIGHTS_PATH)

    # Change CWD to isolated temp folder to prove loading is CWD-independent
    monkeypatch.chdir(tmp_path)
    monkeypatch.delenv(ENV_YOLO_WEIGHTS, raising=False)

    detector = YOLOVehicleDetector()
    assert detector.get_detection_mode() == MODE_YOLO_ACTIVE
    assert detector.weights_source == "default_provisioned"
    assert detector.model_name == DEFAULT_YOLO_WEIGHTS_PATH
    assert detector.initialization_error is None

    # BAYPILOT_YOLO_WEIGHTS override pointing to provisioned file via repo-relative path works from any CWD
    monkeypatch.setenv(ENV_YOLO_WEIGHTS, "ai/models/yolov8n.pt")
    detector_env = YOLOVehicleDetector()
    assert detector_env.get_detection_mode() == MODE_YOLO_ACTIVE
    assert detector_env.weights_source == f"env:{ENV_YOLO_WEIGHTS}"


def test_02_provisioned_model_exposes_expected_vehicle_class_ids_and_rejects_mismatched_schema(tmp_path, monkeypatch):
    detector = YOLOVehicleDetector()
    assert detector.get_detection_mode() == MODE_YOLO_ACTIVE
    for cid, label in VEHICLE_CLASS_IDS.items():
        assert detector.model_labels[cid] == label

    # Model with wrong class schema must fail verification cleanly instead of mislabeling classes
    fake_weights = tmp_path / "wrong_labels.pt"
    fake_weights.write_bytes(b"stub")

    class _WrongLabelModel:
        def __init__(self, _p):
            self.names = {0: "apple", 1: "banana", 2: "orange"}

    mod = types.ModuleType("ultralytics")
    mod.YOLO = _WrongLabelModel
    monkeypatch.setitem(sys.modules, "ultralytics", mod)

    bad_det = YOLOVehicleDetector(model_name=str(fake_weights), policy=POLICY_YOLO_ONLY)
    assert bad_det.get_detection_mode() == MODE_UNAVAILABLE
    assert "do not match expected COCO schema" in (bad_det.initialization_error or "")


def test_03_to_07_real_yolo_inference_blank_empty_and_controlled_formats(tmp_path, monkeypatch):
    # Test real provisioned YOLOv8n model inference across supported frame formats and empty scene
    detector = YOLOVehicleDetector(confidence_threshold=0.35)
    assert detector.get_detection_mode() == MODE_YOLO_ACTIVE

    # Disallow any fallback into OpenCV contour extraction during real YOLO execution
    monkeypatch.setattr(
        detector,
        "_run_opencv_contour_fallback",
        lambda _f: (_ for _ in ()).throw(AssertionError("OpenCV fallback must never execute when YOLO is active")),
    )

    # 3 & 7. Blank 480x640 BGR frame -> accepts format, returns NO_VEHICLES cleanly
    blank_bgr = np.zeros((480, 640, 3), dtype=np.uint8)
    blank_res = detector.detect_vehicles_with_status(blank_bgr)
    assert blank_res.status == STATUS_NO_VEHICLES
    assert blank_res.mode == MODE_YOLO_ACTIVE
    assert blank_res.detections == []
    assert blank_res.uncertain_detections == []

    # Accepts grayscale (2D) and BGRA (4-channel) frames safely
    gray_res = detector.detect_vehicles_with_status(np.zeros((240, 320), dtype=np.uint8))
    assert gray_res.status == STATUS_NO_VEHICLES
    bgra_res = detector.detect_vehicles_with_status(np.zeros((240, 320, 4), dtype=np.uint8))
    assert bgra_res.status == STATUS_NO_VEHICLES

    # Controlled simulator frame (pipeline smoke test only; never accuracy benchmark)
    sim_frame = ParkingFootageSimulator(width=640, height=480).generate_frame()
    sim_res = detector.detect_vehicles_with_status(sim_frame)
    assert sim_res.status in (STATUS_RELIABLE_DETECTIONS, STATUS_NO_VEHICLES, STATUS_UNCERTAIN)
    for det in sim_res.detections + sim_res.uncertain_detections:
        x1, y1, x2, y2 = det["box"]
        assert all(np.isfinite([x1, y1, x2, y2]))
        assert x2 > x1 and y2 > y1
        if det["confidence"] is not None:
            assert 0.0 <= det["confidence"] <= 1.0
        assert det["class"] in set(VEHICLE_CLASS_IDS.values())

    # Smoke test on attached audit frame copy if present locally in scratch (never accuracy ground truth)
    audit_frame_path = os.path.join(
        os.path.expanduser("~"),
        ".gemini",
        "antigravity",
        "brain",
        "ead1b075-8520-494f-a1af-f97ae6654de9",
        "scratch",
        "video_audit_frames",
        "frame_1335_44.54s.png",
    )
    if os.path.isfile(audit_frame_path):
        import cv2

        vframe = cv2.imread(audit_frame_path)
        vres = detector.detect_vehicles_with_status(vframe)
        assert vres.status == STATUS_RELIABLE_DETECTIONS
        assert len(vres.detections) >= 1
        for det in vres.detections:
            x1, y1, x2, y2 = det["box"]
            assert x2 > x1 and y2 > y1
            assert 0.35 <= det["confidence"] <= 1.0
            assert det["class"] in set(VEHICLE_CLASS_IDS.values())


def test_04_to_06_malformed_boxes_original_confidence_and_non_vehicle_filtering(tmp_path, monkeypatch):
    weights = tmp_path / "stub.pt"
    weights.write_bytes(b"stub")

    class _Box:
        def __init__(self, cid, conf, xyxy):
            self.cls = [type("_S", (), {"item": lambda s: cid})()]
            self.conf = [type("_S", (), {"item": lambda s: conf})()]
            self.xyxy = [type("_R", (), {"tolist": lambda s: list(xyxy)})()]

    class _Model:
        names = {0: "person", 2: "car", 3: "motorcycle", 5: "bus", 7: "truck", 9: "traffic light"}

        def __init__(self, _p):
            pass

        def __call__(self, frame, conf=0.10, verbose=False):
            return [
                type(
                    "_Res",
                    (),
                    {
                        "boxes": [
                            _Box(0, 0.99, [10, 10, 50, 90]),                      # person -> filtered out
                            _Box(9, 0.92, [20, 20, 40, 60]),                      # traffic light -> filtered out
                            _Box(2, 0.74321, [60, 100, 160, 260]),                # valid car -> exact confidence preserved
                            _Box(7, 0.81234, [200, 200, 190, 250]),               # inverted box x2 < x1 -> quarantined
                            _Box(3, 0.85, [float("nan"), 10, 50, 50]),            # non-finite box -> quarantined
                        ]
                    },
                )()
            ]

    mod = types.ModuleType("ultralytics")
    mod.YOLO = _Model
    monkeypatch.setitem(sys.modules, "ultralytics", mod)

    det = YOLOVehicleDetector(model_name=str(weights), confidence_threshold=0.35)
    res = det.detect_vehicles_with_status(np.zeros((480, 640, 3), dtype=np.uint8))

    assert res.status == STATUS_RELIABLE_DETECTIONS
    assert len(res.detections) == 1
    assert res.detections[0]["class"] == "car"
    assert res.detections[0]["class_id"] == 2
    assert res.detections[0]["confidence"] == 0.74321  # exact precision preserved
    assert len(res.uncertain_detections) == 2
    assert all(u["uncertainty_reason"] == "INVALID_BOUNDING_BOX" for u in res.uncertain_detections)


def test_08_and_09_real_yolo_invalid_frame_and_runtime_exception(tmp_path, monkeypatch):
    detector = YOLOVehicleDetector(confidence_threshold=0.35)
    assert detector.get_detection_mode() == MODE_YOLO_ACTIVE

    # 8. Invalid image produces INVALID_FRAME
    inv = detector.detect_vehicles_with_status(np.array([], dtype=np.uint8))
    assert inv.status == STATUS_INVALID_FRAME
    assert inv.detections == []

    # 9. Runtime exception during inference produces DETECTOR_FAILURE (never NO_VEHICLES / OpenCV)
    monkeypatch.setattr(
        detector,
        "_run_opencv_contour_fallback",
        lambda _f: (_ for _ in ()).throw(AssertionError("OpenCV must not execute on YOLO failure")),
    )
    monkeypatch.setattr(detector, "model", lambda *_a, **_k: (_ for _ in ()).throw(RuntimeError("CPU inference abort")))

    fail = detector.detect_vehicles_with_status(np.zeros((480, 640, 3), dtype=np.uint8))
    assert fail.status == STATUS_DETECTOR_FAILURE
    assert fail.detections == []
    assert "CPU inference abort" in (fail.error or "")


def test_10_missing_empty_and_corrupted_weights_never_download(tmp_path, monkeypatch, caplog):
    # Guard against any runtime call into network asset downloader
    import ultralytics.utils.downloads as dl

    monkeypatch.setattr(
        dl,
        "attempt_download_asset",
        lambda *_a, **_k: (_ for _ in ()).throw(AssertionError("Runtime weight download is forbidden")),
    )

    # Case A: Missing override path
    missing_env = str(tmp_path / "absent_yolov8n.pt")
    monkeypatch.setenv(ENV_YOLO_WEIGHTS, missing_env)
    with caplog.at_level("WARNING"):
        d_missing = YOLOVehicleDetector()
    assert d_missing.get_detection_mode() == MODE_OPENCV_FALLBACK
    assert "not found locally" in (d_missing.initialization_error or "")

    # Case B: 0-byte empty weights file
    zero_pt = tmp_path / "empty.pt"
    zero_pt.write_bytes(b"")
    d_zero = YOLOVehicleDetector(model_name=str(zero_pt), policy=POLICY_YOLO_ONLY)
    assert d_zero.get_detection_mode() == MODE_UNAVAILABLE
    assert "empty (0 bytes)" in (d_zero.initialization_error or "")

    # Case C: Corrupted non-empty weights file with .pt suffix
    corrupt_pt = tmp_path / "corrupt_weights.pt"
    corrupt_pt.write_bytes(b"not-a-valid-pytorch-archive-payload")
    d_corrupt = YOLOVehicleDetector(model_name=str(corrupt_pt), policy=POLICY_AUTO_FALLBACK)
    assert d_corrupt.get_detection_mode() == MODE_OPENCV_FALLBACK
    assert d_corrupt.initialization_error


def test_11_real_yolo_detection_list_and_matcher_integration_and_camera_service(tmp_path, monkeypatch):
    detector = YOLOVehicleDetector(confidence_threshold=0.35)
    assert detector.get_detection_mode() == MODE_YOLO_ACTIVE

    # Blank frame via legacy detect_vehicles -> DetectionList carrying NO_VEHICLES -> transitions occupied -> AVAILABLE
    matcher = MultiFrameSlotMatcher(confirmation_threshold=2, unknown_threshold=2)
    mappings = [{"slot_code": "G1-S01", "polygon": [[0.10, 0.25], [0.30, 0.25], [0.30, 0.70], [0.10, 0.70]]}]
    matcher.register_slot("G1-S01", initial_state="OCCUPIED")

    blank = np.zeros((480, 640, 3), dtype=np.uint8)
    leg1 = detector.detect_vehicles(blank)
    assert isinstance(leg1, list) and isinstance(leg1, DetectionList)
    assert leg1.detection_result.status == STATUS_NO_VEHICLES
    assert matcher.match_frame(blank.shape, mappings, leg1) == []

    leg2 = detector.detect_vehicles(blank)
    evs = matcher.match_frame(blank.shape, mappings, leg2)
    assert [e["occupancy_state"] for e in evs] == ["AVAILABLE"]

    # AICameraService boots in YOLO_ACTIVE mode using default provisioned weights
    svc = AICameraService(
        camera_code="CAM-B1-01",
        source_type="DEMO",
        frame_cache_path=str(tmp_path / "cache.jpg"),
    )
    assert svc.detector.get_detection_mode() == MODE_YOLO_ACTIVE
    monkeypatch.setattr(svc, "send_occupancy_event", lambda _ev: True)
    svc.step_iteration()
    assert svc.detector.last_result is not None
    assert svc.detector.last_result.mode == MODE_YOLO_ACTIVE
