from datetime import datetime
import json
import logging
import math
import sys
import types

import cv2
import numpy as np
import pytest

import ai.camera_service as camera_service_module
from ai.camera_service import AICameraService, build_health_payload
from ai.demo_video_generator import ParkingFootageSimulator
from ai.detector import (
    DetectionList,
    DetectionResult,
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
    YOLOVehicleDetector,
)
from ai.polygon_matcher import MultiFrameSlotMatcher


@pytest.fixture(autouse=True)
def _restore_active_camera_service():
    prev = camera_service_module.ACTIVE_CAMERA_SERVICE
    try:
        yield
    finally:
        camera_service_module.ACTIVE_CAMERA_SERVICE = prev


class _TensorScalar:
    def __init__(self, val):
        self._val = val

    def item(self):
        return self._val


class _TensorRow:
    def __init__(self, vals):
        self._vals = vals

    def tolist(self):
        return list(self._vals)


class _FakeBox:
    def __init__(self, cls_id: int, conf: float, xyxy):
        self.cls = [_TensorScalar(cls_id)]
        self.conf = [_TensorScalar(conf)]
        self.xyxy = [_TensorRow(xyxy)]


class _FakeResult:
    def __init__(self, boxes):
        self.boxes = boxes


def _make_fake_ultralytics_module(factory):
    mod = types.ModuleType("ultralytics")
    mod.YOLO = factory
    return mod


def _stub_yolo_detector(tmp_path, monkeypatch, call_fn, *, confidence_threshold: float = 0.35):
    weights = tmp_path / "yolov8n.pt"
    weights.write_bytes(b"stub-weights")

    class _StubYOLO:
        def __init__(self, _path):
            pass

        def __call__(self, frame, conf=0.10, verbose=False):
            return call_fn(frame, conf=conf, verbose=verbose)

    monkeypatch.setitem(sys.modules, "ultralytics", _make_fake_ultralytics_module(_StubYOLO))
    return YOLOVehicleDetector(model_name=str(weights), confidence_threshold=confidence_threshold)


def test_footage_simulator_generation():
    sim = ParkingFootageSimulator(width=640, height=480)
    frame = sim.generate_frame()
    assert frame is not None
    assert frame.shape == (480, 640, 3)


def test_01_yolo_returns_one_or_more_verified_detections(tmp_path, monkeypatch):
    detector = _stub_yolo_detector(
        tmp_path,
        monkeypatch,
        lambda frame, conf=0.35, verbose=False: [_FakeResult([_FakeBox(2, 0.86, [70, 120, 140, 310])])],
    )
    opencv_called = False
    monkeypatch.setattr(detector, "_run_opencv_contour_fallback", lambda _f: (_ for _ in ()).throw(AssertionError("OpenCV must not run")))

    assert detector.get_detection_mode() == MODE_YOLO_ACTIVE
    frame = ParkingFootageSimulator(width=640, height=480).generate_frame()
    result = detector.detect_vehicles_with_status(frame)

    assert not opencv_called
    assert result.status == STATUS_RELIABLE_DETECTIONS
    assert result.mode == MODE_YOLO_ACTIVE
    assert len(result.detections) == 1
    det = result.detections[0]
    assert det["class"] == "car"
    assert det["confidence"] == 0.86
    assert det["reliable"] is True
    assert det["is_uncertain"] is False
    assert det["detection_source"] == "YOLO"

    legacy = detector.detect_vehicles(frame)
    assert isinstance(legacy, list)
    assert isinstance(legacy, DetectionList)
    assert len(legacy) == len(result.detections) == 1
    ts_result = datetime.fromisoformat(det["timestamp"])
    ts_legacy = datetime.fromisoformat(legacy[0]["timestamp"])
    assert ts_result.tzinfo is not None and ts_legacy.tzinfo is not None
    assert ts_legacy >= ts_result
    strip_ts = lambda items: [{k: v for k, v in d.items() if k != "timestamp"} for d in items]
    assert strip_ts(legacy) == strip_ts(result.detections)
    assert isinstance(legacy.detection_result, DetectionResult)
    assert legacy.detection_result.status == STATUS_RELIABLE_DETECTIONS


def test_02_yolo_empty_result_stays_empty_never_calls_opencv(tmp_path, monkeypatch):
    detector = _stub_yolo_detector(
        tmp_path,
        monkeypatch,
        lambda frame, conf=0.35, verbose=False: [_FakeResult([_FakeBox(0, 0.95, [10, 10, 80, 120])])],
    )
    monkeypatch.setattr(
        detector,
        "_run_opencv_contour_fallback",
        lambda _f: (_ for _ in ()).throw(AssertionError("OpenCV must not run on empty YOLO result")),
    )

    frame = ParkingFootageSimulator(width=640, height=480).generate_frame()
    result = detector.detect_vehicles_with_status(frame)
    assert result.status == STATUS_NO_VEHICLES
    assert result.mode == MODE_YOLO_ACTIVE
    assert result.detections == []
    assert result.uncertain_detections == []

    legacy = detector.detect_vehicles(frame)
    assert isinstance(legacy, list)
    assert legacy == []
    assert legacy.detection_result.status == STATUS_NO_VEHICLES


def test_03_yolo_initialization_failure_handled_explicitly(tmp_path, monkeypatch, caplog):
    weights = tmp_path / "corrupt.pt"
    weights.write_bytes(b"corrupt")
    monkeypatch.setitem(
        sys.modules,
        "ultralytics",
        _make_fake_ultralytics_module(lambda _p: (_ for _ in ()).throw(RuntimeError("Corrupted checkpoint"))),
    )

    with caplog.at_level(logging.WARNING):
        det_auto = YOLOVehicleDetector(model_name=str(weights), policy=POLICY_AUTO_FALLBACK)
    assert det_auto.get_detection_mode() == MODE_OPENCV_FALLBACK
    assert "Corrupted checkpoint" in (det_auto.initialization_error or "")
    assert "OPENCV_FALLBACK" in caplog.text

    det_strict = YOLOVehicleDetector(model_name=str(weights), policy=POLICY_YOLO_ONLY)
    assert det_strict.get_detection_mode() == MODE_UNAVAILABLE
    frame = np.zeros((240, 320, 3), dtype=np.uint8)
    strict_res = det_strict.detect_vehicles_with_status(frame)
    assert strict_res.status == STATUS_DETECTOR_FAILURE
    assert strict_res.detections == []
    assert "Corrupted checkpoint" in (strict_res.error or "")


def test_04_opencv_fallback_only_when_unavailable_and_never_claims_certainty(tmp_path):
    frame = ParkingFootageSimulator(width=640, height=480).generate_frame()
    detector = YOLOVehicleDetector(model_name=str(tmp_path / "missing.pt"), policy=POLICY_AUTO_FALLBACK)

    assert detector.get_detection_mode() == MODE_OPENCV_FALLBACK
    result = detector.detect_vehicles_with_status(frame)
    assert result.mode == MODE_OPENCV_FALLBACK
    assert result.status == STATUS_UNCERTAIN
    assert result.detections == []

    legacy = detector.detect_vehicles(frame)
    assert isinstance(legacy, list)
    assert legacy == []
    assert legacy.detection_result.status == STATUS_UNCERTAIN

    assert len(result.uncertain_detections) >= 1
    for cand in result.uncertain_detections:
        assert cand["class"] == "unverified_contour"
        assert cand["confidence"] is None
        assert cand["confidence_calibrated"] is False
        assert cand["reliable"] is False
        assert cand["is_uncertain"] is True
        assert cand["detection_source"] == "OPENCV_CONTOUR_FALLBACK"


@pytest.mark.parametrize(
    "bad_frame",
    [
        None,
        np.array([], dtype=np.uint8),
        np.zeros((16,), dtype=np.uint8),
        np.zeros((24, 24, 5), dtype=np.uint8),
        np.full((24, 24, 3), np.nan, dtype=np.float32),
    ],
)
def test_05_invalid_or_unreadable_frame_rejected_safely(bad_frame, tmp_path):
    detector = YOLOVehicleDetector(model_name=str(tmp_path / "missing.pt"))
    result = detector.detect_vehicles_with_status(bad_frame)
    assert result.status == STATUS_INVALID_FRAME
    assert result.detections == []
    assert result.error

    matcher = MultiFrameSlotMatcher(confirmation_threshold=3)
    mappings = [{"slot_code": "B1-A01", "polygon": [[0.10, 0.25], [0.22, 0.25], [0.22, 0.70], [0.10, 0.70]]}]
    matcher.register_slot("B1-A01", initial_state="OCCUPIED")
    assert matcher.match_frame((0, 0, 0), mappings, detection_result=result) == []
    assert matcher.slot_states["B1-A01"]["current_state"] == "OCCUPIED"


def test_06_low_confidence_detection_marked_uncertain_and_does_not_flip_bay(tmp_path, monkeypatch):
    detector = _stub_yolo_detector(
        tmp_path,
        monkeypatch,
        lambda frame, conf=0.10, verbose=False: [_FakeResult([_FakeBox(2, 0.21, [75, 130, 130, 310])])],
    )
    frame = np.zeros((480, 640, 3), dtype=np.uint8)
    result = detector.detect_vehicles_with_status(frame)
    assert result.status == STATUS_UNCERTAIN
    assert result.detections == []
    assert len(result.uncertain_detections) == 1

    mappings = [{"slot_code": "B1-A01", "polygon": [[0.10, 0.25], [0.22, 0.25], [0.22, 0.70], [0.10, 0.70]]}]
    matcher = MultiFrameSlotMatcher(confirmation_threshold=3)
    for _ in range(5):
        assert matcher.match_frame(frame.shape, mappings, detection_result=result) == []
        assert matcher.match_frame(frame.shape, mappings, result.uncertain_detections) == []
    assert matcher.slot_states["B1-A01"]["current_state"] == "AVAILABLE"


def test_07_legacy_detect_vehicles_preserves_status_and_blocks_false_transitions(tmp_path, monkeypatch):
    state = {"mode": "car"}

    def _call(frame, conf=0.10, verbose=False):
        if state["mode"] == "car":
            return [_FakeResult([_FakeBox(2, 0.90, [75, 130, 130, 310])])]
        if state["mode"] == "empty":
            return [_FakeResult([])]
        if state["mode"] == "fail":
            raise RuntimeError("GPU inference crash")
        return [_FakeResult([])]

    yolo_det = _stub_yolo_detector(tmp_path, monkeypatch, _call)
    fallback_det = YOLOVehicleDetector(model_name=str(tmp_path / "missing.pt"), policy=POLICY_AUTO_FALLBACK)
    mappings = [{"slot_code": "B1-A01", "polygon": [[0.10, 0.25], [0.22, 0.25], [0.22, 0.70], [0.10, 0.70]]}]
    frame = ParkingFootageSimulator(width=640, height=480).generate_frame()

    # 1 & 2. Legacy detect_vehicles -> match_frame recovers RELIABLE_DETECTIONS -> OCCUPIED
    matcher = MultiFrameSlotMatcher(confirmation_threshold=3, min_overlap_ratio=0.25)
    for _ in range(3):
        legacy_out = yolo_det.detect_vehicles(frame)
        assert isinstance(legacy_out, list) and isinstance(legacy_out, DetectionList)
        evs = matcher.match_frame(frame.shape, mappings, legacy_out)
    assert len(evs) == 1 and evs[0]["occupancy_state"] == "OCCUPIED"
    assert matcher.slot_states["B1-A01"]["current_state"] == "OCCUPIED"

    # 4. Legacy OPENCV_FALLBACK (UNCERTAIN) cannot cause AVAILABLE
    for _ in range(5):
        fb_list = fallback_det.detect_vehicles(frame)
        assert fb_list == [] and fb_list.detection_result.status == STATUS_UNCERTAIN
        assert matcher.match_frame(frame.shape, mappings, fb_list) == []
    assert matcher.slot_states["B1-A01"]["current_state"] == "OCCUPIED"

    # 5. Legacy DETECTOR_FAILURE cannot cause AVAILABLE
    state["mode"] = "fail"
    for _ in range(5):
        fail_list = yolo_det.detect_vehicles(frame)
        assert fail_list == [] and fail_list.detection_result.status == STATUS_DETECTOR_FAILURE
        assert matcher.match_frame(frame.shape, mappings, fail_list) == []
    assert matcher.slot_states["B1-A01"]["current_state"] == "OCCUPIED"

    # 6. Legacy INVALID_FRAME cannot cause AVAILABLE
    for _ in range(5):
        inv_list = yolo_det.detect_vehicles(None)
        assert inv_list == [] and inv_list.detection_result.status == STATUS_INVALID_FRAME
        assert matcher.match_frame((480, 640, 3), mappings, inv_list) == []
    assert matcher.slot_states["B1-A01"]["current_state"] == "OCCUPIED"

    # 3. Legacy NO_VEHICLES IS reliable and DOES transition OCCUPIED -> AVAILABLE
    state["mode"] = "empty"
    leave_evs = []
    for _ in range(3):
        empty_list = yolo_det.detect_vehicles(frame)
        assert empty_list == [] and empty_list.detection_result.status == STATUS_NO_VEHICLES
        leave_evs.extend(matcher.match_frame(frame.shape, mappings, empty_list))
    assert [e["occupancy_state"] for e in leave_evs] == ["AVAILABLE"]
    assert matcher.slot_states["B1-A01"]["current_state"] == "AVAILABLE"


def test_08_untagged_plain_empty_list_fails_safe_and_never_triggers_available():
    matcher = MultiFrameSlotMatcher(confirmation_threshold=3, unknown_threshold=None)
    mappings = [{"slot_code": "B1-A01", "polygon": [[0.10, 0.25], [0.22, 0.25], [0.22, 0.70], [0.10, 0.70]]}]
    matcher.register_slot("B1-A01", initial_state="OCCUPIED")

    for _ in range(6):
        plain_empty = []
        assert matcher.match_frame((480, 640, 3), mappings, plain_empty) == []

    assert matcher.slot_states["B1-A01"]["current_state"] == "OCCUPIED"
    assert matcher.slot_states["B1-A01"]["last_uncertainty_reason"] == "UNTAGGED_EMPTY_DETECTIONS"


@pytest.mark.parametrize("bad_conf", [float("nan"), float("inf"), float("-inf"), -0.05, 1.05, True])
def test_09_non_finite_and_out_of_range_confidence_rejected(bad_conf, tmp_path, monkeypatch):
    # 1. Detector quarantines invalid YOLO confidences as UNCERTAIN
    detector = _stub_yolo_detector(
        tmp_path,
        monkeypatch,
        lambda frame, conf=0.10, verbose=False: [_FakeResult([_FakeBox(2, bad_conf, [75, 130, 130, 310])])],
    )
    frame = np.zeros((480, 640, 3), dtype=np.uint8)
    res = detector.detect_vehicles_with_status(frame)
    assert res.status == STATUS_UNCERTAIN
    assert res.detections == []
    assert res.uncertain_detections[0]["confidence"] is None

    # 2. Matcher rejects invalid confidence in plain detections (no OCCUPIED and no AVAILABLE)
    mappings = [{"slot_code": "B1-A01", "polygon": [[0.10, 0.25], [0.22, 0.25], [0.22, 0.70], [0.10, 0.70]]}]
    matcher_avail = MultiFrameSlotMatcher(confirmation_threshold=3)
    matcher_occ = MultiFrameSlotMatcher(confirmation_threshold=3)
    matcher_occ.register_slot("B1-A01", initial_state="OCCUPIED")

    malformed = [{"box": [0.12 * 640, 0.30 * 480, 0.20 * 640, 0.65 * 480], "confidence": bad_conf, "class": "car"}]
    for _ in range(4):
        assert matcher_avail.match_frame(frame.shape, mappings, malformed) == []
        assert matcher_occ.match_frame(frame.shape, mappings, malformed) == []
    assert matcher_avail.slot_states["B1-A01"]["current_state"] == "AVAILABLE"
    assert matcher_occ.slot_states["B1-A01"]["current_state"] == "OCCUPIED"

    # 3. send_occupancy_event refuses non-finite/out-of-range confidence (never clamps NaN to 1.0!)
    posted = []
    monkeypatch.setattr(camera_service_module.requests, "post", lambda *a, **k: posted.append(k))
    svc = AICameraService(
        camera_code="CAM-TEST",
        source_type="DEMO",
        frame_cache_path=str(tmp_path / "cache.jpg"),
    )
    ok = svc.send_occupancy_event({
        "slot_code": "B1-A01",
        "occupancy_state": "OCCUPIED",
        "confidence": bad_conf,
        "vehicle_class": "car",
    })
    assert ok is False
    assert posted == []


@pytest.mark.parametrize("source_type,source_url", [("WEBCAM", "0"), ("RTSP", "rtsp://user:pass@10.0.0.5/stream1")])
def test_10_webcam_and_rtsp_capture_failures_never_use_simulator(source_type, source_url, tmp_path, monkeypatch):
    class _FailingOpenCap:
        def isOpened(self):
            return False

        def read(self):
            return False, None

        def release(self):
            pass

    monkeypatch.setattr(camera_service_module.cv2, "VideoCapture", lambda *_a, **_k: _FailingOpenCap())
    svc = AICameraService(
        camera_code="CAM-REAL-01",
        source_type=source_type,
        source_url=source_url,
        frame_cache_path=str(tmp_path / "cache.jpg"),
        auto_load_mappings=False,
    )
    sim_called = False
    monkeypatch.setattr(svc.simulator, "generate_frame", lambda: (_ for _ in ()).throw(AssertionError("Simulator must not run")))

    assert svc.latest_annotated_jpeg is None
    svc.init_capture()
    assert not sim_called
    assert svc.source_type == source_type
    assert svc.capture_status == "CAPTURE_OPEN_FAILED"
    assert svc.get_frame() is None

    # Transient read failure after open must also return None, never simulator
    class _ReadFailCap:
        def isOpened(self):
            return True

        def read(self):
            return False, None

        def release(self):
            pass

    svc.cap = _ReadFailCap()
    svc.capture_status = "ACTIVE"
    assert svc.get_frame() is None
    assert svc.capture_status == "READ_FAILED"


def test_11_video_file_eof_does_not_substitute_simulator(tmp_path, monkeypatch):
    vid_path = tmp_path / "sample_3frames.avi"
    writer = cv2.VideoWriter(str(vid_path), cv2.VideoWriter_fourcc(*"MJPG"), 10.0, (160, 120))
    assert writer.isOpened()
    for i in range(3):
        frame = np.full((120, 160, 3), 20 * (i + 1), dtype=np.uint8)
        writer.write(frame)
    writer.release()

    svc = AICameraService(
        camera_code="CAM-VID-01",
        source_type="VIDEO_FILE",
        source_url=str(vid_path),
        frame_cache_path=str(tmp_path / "cache.jpg"),
        auto_load_mappings=False,
    )
    monkeypatch.setattr(svc.simulator, "generate_frame", lambda: (_ for _ in ()).throw(AssertionError("Simulator must not run on VIDEO_FILE EOF")))
    svc.init_capture()
    assert svc.capture_status == "ACTIVE"

    try:
        for _ in range(3):
            fr = svc.get_frame()
            assert fr is not None
        assert svc.get_frame() is None
        assert svc.capture_status == "EOF"
    finally:
        if svc.cap is not None:
            svc.cap.release()


def test_12_explicit_demo_mode_uses_simulator(tmp_path):
    svc = AICameraService(
        camera_code="CAM-B1-01",
        source_type="DEMO",
        frame_cache_path=str(tmp_path / "cache.jpg"),
    )
    svc.init_capture()
    assert svc.source_type == "DEMO"
    assert svc.capture_status == "SIMULATED"
    frame = svc.get_frame()
    assert frame is not None and frame.shape == (480, 640, 3)


def test_13_repeated_capture_failures_produce_unknown_and_no_available(tmp_path, monkeypatch):
    published = []
    svc = AICameraService(
        camera_code="CAM-RTSP-01",
        source_type="RTSP",
        source_url="rtsp://127.0.0.1/none",
        frame_cache_path=str(tmp_path / "cache.jpg"),
        auto_load_mappings=False,
    )
    svc.slot_mappings = [
        {"slot_code": "R1-A01", "polygon": [[0.10, 0.25], [0.22, 0.25], [0.22, 0.70], [0.10, 0.70]]},
        {"slot_code": "R1-A02", "polygon": [[0.25, 0.25], [0.37, 0.25], [0.37, 0.70], [0.25, 0.70]]},
        {"slot_code": "R1-A03", "polygon": [[0.40, 0.25], [0.52, 0.25], [0.52, 0.70], [0.40, 0.70]]},
    ]
    svc.matcher = MultiFrameSlotMatcher(confirmation_threshold=3, unknown_threshold=3)
    svc.matcher.register_slot("R1-A01", initial_state="OCCUPIED")
    svc.matcher.register_slot("R1-A02", initial_state="OCCUPIED")
    svc.matcher.register_slot("R1-A03", initial_state="OCCUPIED")
    monkeypatch.setattr(svc, "send_occupancy_event", lambda ev: published.append(ev) or True)
    monkeypatch.setattr(svc, "get_frame", lambda: None)
    svc.capture_status = "READ_FAILED"

    for _ in range(2):
        svc.step_iteration()
    assert published == []

    svc.step_iteration()
    assert len(published) == 3
    for ev in published:
        assert ev["occupancy_state"] == "UNKNOWN"
        assert math.isfinite(ev["confidence"]) and ev["confidence"] == 0.0
    assert svc.detector.last_result.status == STATUS_INVALID_FRAME


def test_14_initial_and_uncertain_preview_never_shows_green_available(tmp_path, monkeypatch):
    svc = AICameraService(
        camera_code="CAM-B1-01",
        source_type="DEMO",
        frame_cache_path=str(tmp_path / "cache.jpg"),
    )
    svc.detector = YOLOVehicleDetector(model_name=str(tmp_path / "missing.pt"))
    monkeypatch.setattr(svc, "send_occupancy_event", lambda ev: True)

    # At boot before reliable observation, preview state must NOT be AVAILABLE (and badge uses amber, not green)
    frame = ParkingFootageSimulator(width=640, height=480).generate_frame()
    vis_boot = svc.annotate_frame(frame, [], svc.slot_mappings, detection_status=None)
    # First slot polygon label badge center: x ~ 0.10*640 + 20 = 84, y ~ 0.20*480 + 18 = 114
    badge_bgr = tuple(int(c) for c in vis_boot[114, 70])
    assert badge_bgr != (30, 130, 50)  # Never emerald green AVAILABLE badge
    for mapping in svc.slot_mappings:
        assert svc.get_preview_slot_state(mapping["slot_code"], detection_status=None) == "UNVERIFIED"

    # During first 7 uncertain frames (before UNKNOWN threshold=8), must stay UNVERIFIED, never AVAILABLE
    for _ in range(7):
        svc.step_iteration()
        for mapping in svc.slot_mappings:
            p_state = svc.get_preview_slot_state(mapping["slot_code"], detection_status=STATUS_UNCERTAIN)
            assert p_state == "UNVERIFIED"

    # Frame 8 transitions matcher to UNKNOWN
    svc.step_iteration()
    for mapping in svc.slot_mappings:
        assert svc.get_preview_slot_state(mapping["slot_code"], detection_status=STATUS_UNCERTAIN) == "UNKNOWN"


def test_15_health_payload_reports_actual_active_source_and_omits_secrets(tmp_path, monkeypatch):
    code, payload_none = build_health_payload(None)
    assert code == 503
    assert payload_none["status"] == "unavailable"

    monkeypatch.setattr(
        camera_service_module.cv2,
        "VideoCapture",
        lambda *_a, **_k: type("_BadCap", (), {"isOpened": lambda s: False, "release": lambda s: None})(),
    )
    secret_url = "rtsp://admin:super_secret_pw@192.168.1.50:554/ch1"
    svc = AICameraService(
        camera_code="CAM-G2-09",
        source_type="RTSP",
        source_url=secret_url,
        api_key="ai_secret_token",
        frame_cache_path=str(tmp_path / "cache.jpg"),
        auto_load_mappings=False,
    )
    svc.init_capture()

    code, payload = build_health_payload(svc)
    assert code == 200
    assert payload["camera_code"] == "CAM-G2-09"
    assert payload["source_type"] == "RTSP"
    assert payload["detection_mode"] == MODE_YOLO_ACTIVE
    assert payload["capture_status"] == "CAPTURE_OPEN_FAILED"
    assert payload["status"] == "degraded"
    serialized = json.dumps(payload)
    assert "super_secret_pw" not in serialized
    assert "ai_secret_token" not in serialized
    assert "rtsp://" not in serialized

    # Verify health reflects OPENCV_FALLBACK when BAYPILOT_YOLO_WEIGHTS points to missing file
    monkeypatch.setenv("BAYPILOT_YOLO_WEIGHTS", str(tmp_path / "missing_override.pt"))
    svc_fallback = AICameraService(
        camera_code="CAM-G2-10",
        source_type="DEMO",
        frame_cache_path=str(tmp_path / "cache_fb.jpg"),
    )
    code_fb, payload_fb = build_health_payload(svc_fallback)
    assert code_fb == 200
    assert payload_fb["detection_mode"] == MODE_OPENCV_FALLBACK
    assert payload_fb["status"] == "online"


def test_16_step_iteration_detector_failure_prevents_false_available(tmp_path, monkeypatch):
    state = {"fail": False}

    def _call(frame, conf=0.10, verbose=False):
        if state["fail"]:
            raise RuntimeError("YOLO tensor failure")
        return [_FakeResult([_FakeBox(2, 0.92, [0.11 * 640, 0.25 * 480, 0.21 * 640, 0.65 * 480])])]

    detector = _stub_yolo_detector(tmp_path, monkeypatch, _call)
    svc = AICameraService(
        camera_code="CAM-B1-01",
        source_type="DEMO",
        frame_cache_path=str(tmp_path / "cache.jpg"),
    )
    svc.detector = detector
    svc.matcher = MultiFrameSlotMatcher(confirmation_threshold=3, min_overlap_ratio=0.25, unknown_threshold=3)
    published = []
    monkeypatch.setattr(svc, "send_occupancy_event", lambda ev: published.append(ev) or True)

    # Confirm B1-A01 OCCUPIED over 3 reliable YOLO frames
    for _ in range(3):
        svc.step_iteration()
    occ_events = [e for e in published if e["slot_code"] == "B1-A01"]
    assert [e["occupancy_state"] for e in occ_events] == ["OCCUPIED"]

    # Inject detector runtime failure for 4 iterations -> B1-A01 must never become AVAILABLE
    published.clear()
    state["fail"] = True
    for _ in range(4):
        svc.step_iteration()

    b1_events = [e for e in published if e["slot_code"] == "B1-A01"]
    assert all(e["occupancy_state"] != "AVAILABLE" for e in b1_events)
    assert [e["occupancy_state"] for e in b1_events] == ["UNKNOWN"]
    assert svc.matcher.slot_states["B1-A01"]["current_state"] == "UNKNOWN"


def test_polygon_matcher_and_multiframe_verification():
    matcher = MultiFrameSlotMatcher(confirmation_threshold=3, min_overlap_ratio=0.25)
    mappings = [
        {"slot_code": "B1-A01", "polygon": [[0.10, 0.25], [0.22, 0.25], [0.22, 0.70], [0.10, 0.70]]}
    ]
    frame_shape = (480, 640, 3)

    mock_detection = [{
        "box": [0.12 * 640, 0.30 * 480, 0.20 * 640, 0.65 * 480],
        "confidence": 0.92,
        "class": "car",
    }]

    assert matcher.match_frame(frame_shape, mappings, mock_detection) == []
    assert matcher.match_frame(frame_shape, mappings, mock_detection) == []
    events3 = matcher.match_frame(frame_shape, mappings, mock_detection)
    assert len(events3) == 1
    assert events3[0]["slot_code"] == "B1-A01"
    assert events3[0]["occupancy_state"] == "OCCUPIED"

    empty_result = DetectionResult(status=STATUS_NO_VEHICLES, mode=MODE_YOLO_ACTIVE, detections=[])
    assert matcher.match_frame(frame_shape, mappings, detection_result=empty_result) == []
    assert matcher.match_frame(frame_shape, mappings, detection_result=empty_result) == []
    events_leave = matcher.match_frame(frame_shape, mappings, detection_result=empty_result)
    assert len(events_leave) == 1
    assert events_leave[0]["occupancy_state"] == "AVAILABLE"
