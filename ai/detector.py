import logging
import math
import os
import threading
from dataclasses import dataclass, field
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional, Tuple

import cv2
import numpy as np

logger = logging.getLogger("parksmart.ai_detector")
_YOLO_MODEL_CACHE_LOCK = threading.RLock()
_YOLO_MODEL_CACHE: Dict[Tuple[str, int, int, int], Tuple[Any, Dict[int, str]]] = {}

VEHICLE_CLASS_IDS = {
    2: "car",
    3: "motorcycle",
    5: "bus",
    7: "truck",
}

ENV_YOLO_WEIGHTS = "BAYPILOT_YOLO_WEIGHTS"
AI_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.abspath(os.path.join(AI_DIR, ".."))
DEFAULT_YOLO_WEIGHTS_PATH = os.path.join(AI_DIR, "models", "yolov8n.pt")

MODE_YOLO_ACTIVE = "YOLO_ACTIVE"
MODE_OPENCV_FALLBACK = "OPENCV_FALLBACK"
MODE_UNAVAILABLE = "UNAVAILABLE"

POLICY_AUTO_FALLBACK = "AUTO_FALLBACK"
POLICY_YOLO_ONLY = "YOLO_ONLY"

STATUS_RELIABLE_DETECTIONS = "RELIABLE_DETECTIONS"
STATUS_NO_VEHICLES = "NO_VEHICLES"
STATUS_UNCERTAIN = "UNCERTAIN"
STATUS_INVALID_FRAME = "INVALID_FRAME"
STATUS_DETECTOR_FAILURE = "DETECTOR_FAILURE"


@dataclass
class DetectionResult:
    """Explicit detection outcome distinguishing reliable, empty, uncertain, and failed frames."""

    status: str
    mode: str
    detections: List[Dict[str, Any]] = field(default_factory=list)
    uncertain_detections: List[Dict[str, Any]] = field(default_factory=list)
    reason: Optional[str] = None
    error: Optional[str] = None
    frame_shape: Optional[Tuple[int, ...]] = None

    @property
    def is_reliable(self) -> bool:
        return self.status in (STATUS_RELIABLE_DETECTIONS, STATUS_NO_VEHICLES)

    @property
    def has_authoritative_result(self) -> bool:
        return self.is_reliable


class DetectionList(list):
    """List subclass preserving typed DetectionResult metadata across legacy list consumers."""

    def __init__(self, iterable=(), detection_result: Optional[DetectionResult] = None):
        super().__init__(iterable)
        self.detection_result = detection_result


def is_valid_finite_confidence(conf: Any) -> Optional[float]:
    """Validate finite numeric confidence within [0.0, 1.0]; never clamp invalid values."""
    if conf is None or isinstance(conf, bool):
        return None
    try:
        val = float(conf)
    except (TypeError, ValueError):
        return None
    if not math.isfinite(val) or val < 0.0 or val > 1.0:
        return None
    return val


def _is_valid_box_coords(xyxy: Any) -> Optional[Tuple[float, float, float, float]]:
    if not isinstance(xyxy, (list, tuple)) or len(xyxy) != 4:
        return None
    vals: List[float] = []
    for v in xyxy:
        if isinstance(v, bool):
            return None
        try:
            fv = float(v)
        except (TypeError, ValueError):
            return None
        if not math.isfinite(fv):
            return None
        vals.append(fv)
    x1, y1, x2, y2 = vals
    if x2 <= x1 or y2 <= y1:
        return None
    return (x1, y1, x2, y2)


def resolve_yolo_weights_path(model_name: Optional[str] = None) -> Tuple[str, str]:
    """
    Resolve local YOLO weights path independently of current working directory.
    Order when model_name is omitted:
      1. BAYPILOT_YOLO_WEIGHTS environment variable (if set and non-empty).
      2. Bundled/provisioned local default ai/models/yolov8n.pt.
    Never returns bare remote asset stems that could trigger runtime downloads.
    """
    if model_name is not None and str(model_name).strip():
        candidate = str(model_name).strip()
        if os.path.isabs(candidate):
            return candidate, "explicit_arg"
        if os.path.exists(candidate):
            return os.path.abspath(candidate), "explicit_arg"
        repo_rel = os.path.abspath(os.path.join(REPO_ROOT, candidate))
        if os.path.exists(repo_rel):
            return repo_rel, "explicit_arg"
        return os.path.abspath(candidate), "explicit_arg"

    env_override = os.environ.get(ENV_YOLO_WEIGHTS, "").strip()
    if env_override:
        if os.path.isabs(env_override):
            return env_override, f"env:{ENV_YOLO_WEIGHTS}"
        if os.path.exists(env_override):
            return os.path.abspath(env_override), f"env:{ENV_YOLO_WEIGHTS}"
        repo_rel = os.path.abspath(os.path.join(REPO_ROOT, env_override))
        if os.path.exists(repo_rel):
            return repo_rel, f"env:{ENV_YOLO_WEIGHTS}"
        return repo_rel, f"env:{ENV_YOLO_WEIGHTS}"

    return DEFAULT_YOLO_WEIGHTS_PATH, "default_provisioned"


class YOLOVehicleDetector:
    def __init__(
        self,
        model_name: Optional[str] = None,
        confidence_threshold: float = 0.35,
        policy: str = POLICY_AUTO_FALLBACK,
        low_confidence_floor: float = 0.10,
        default_imgsz: int = 640,
    ):
        self.confidence_threshold = float(confidence_threshold)
        self.low_confidence_floor = max(0.01, min(float(low_confidence_floor), self.confidence_threshold))
        self.default_imgsz = max(320, int(default_imgsz))
        self.model_name, self.weights_source = resolve_yolo_weights_path(model_name)
        self.policy = policy if policy in (POLICY_AUTO_FALLBACK, POLICY_YOLO_ONLY) else POLICY_AUTO_FALLBACK
        self.model = None
        self.model_labels: Dict[int, str] = {}
        self.verified_vehicle_class_ids: Dict[int, str] = dict(VEHICLE_CLASS_IDS)
        self.active_mode = MODE_OPENCV_FALLBACK if self.policy == POLICY_AUTO_FALLBACK else MODE_UNAVAILABLE
        self.initialization_error: Optional[str] = None
        self.last_result: Optional[DetectionResult] = None
        self._tracker: Optional[Any] = None
        self._load_model()

    def get_detection_mode(self) -> str:
        """Returns the current active detection mode: 'YOLO_ACTIVE', 'OPENCV_FALLBACK', or 'UNAVAILABLE'."""
        return self.active_mode

    def _verify_model_vehicle_labels(self, loaded_model: Any) -> Dict[int, str]:
        raw_names = getattr(loaded_model, "names", None)
        if raw_names is None:
            return dict(VEHICLE_CLASS_IDS)

        if isinstance(raw_names, list):
            normalized = {idx: str(label).strip().lower() for idx, label in enumerate(raw_names)}
        elif isinstance(raw_names, dict):
            normalized = {int(k): str(v).strip().lower() for k, v in raw_names.items()}
        else:
            raise ValueError(f"Unsupported model.names container type: {type(raw_names).__name__}")

        verified: Dict[int, str] = {}
        mismatches: List[str] = []
        for cid, expected_label in VEHICLE_CLASS_IDS.items():
            actual = normalized.get(cid)
            if actual == expected_label:
                verified[cid] = expected_label
            else:
                mismatches.append(f"id={cid} expected={expected_label!r} got={actual!r}")

        if mismatches:
            raise ValueError(
                "Loaded YOLO model vehicle class labels do not match expected COCO schema: "
                + "; ".join(mismatches)
            )
        return normalized

    def _set_load_failure(self, err_msg: str) -> None:
        self.model = None
        self.initialization_error = err_msg
        if self.policy == POLICY_AUTO_FALLBACK:
            self.active_mode = MODE_OPENCV_FALLBACK
            logger.warning(
                "%s (source=%s). Active Detection Mode: %s (heuristic contours cannot authorize OCCUPIED/AVAILABLE).",
                err_msg,
                self.weights_source,
                self.active_mode,
            )
        else:
            self.active_mode = MODE_UNAVAILABLE
            logger.error(
                "%s (source=%s) under policy %s. Active Detection Mode: %s.",
                err_msg,
                self.weights_source,
                self.policy,
                self.active_mode,
            )

    def _load_model(self):
        self.initialization_error = None
        self.model_labels = {}
        try:
            abs_path = os.path.abspath(self.model_name)
            if not os.path.isfile(abs_path):
                self._set_load_failure(f"Model weights file '{abs_path}' not found locally")
                return
            if os.path.getsize(abs_path) <= 0:
                self._set_load_failure(f"Model weights file '{abs_path}' is empty (0 bytes)")
                return

            from ultralytics import YOLO

            st = os.stat(abs_path)
            cache_key = (abs_path, int(st.st_size), int(st.st_mtime_ns), id(YOLO))
            with _YOLO_MODEL_CACHE_LOCK:
                cached = _YOLO_MODEL_CACHE.get(cache_key)
            if cached is not None:
                loaded, labels = cached
                logger.info("Reusing cached local Ultralytics model (%s): %s", self.weights_source, abs_path)
            else:
                logger.info("Loading local Ultralytics weights (%s): %s", self.weights_source, abs_path)
                loaded = YOLO(abs_path)
                labels = self._verify_model_vehicle_labels(loaded)
                with _YOLO_MODEL_CACHE_LOCK:
                    _YOLO_MODEL_CACHE[cache_key] = (loaded, labels)

            self.model = loaded
            self.model_labels = labels
            self.verified_vehicle_class_ids = {
                cid: label for cid, label in VEHICLE_CLASS_IDS.items()
            }
            self.active_mode = MODE_YOLO_ACTIVE
            logger.info(
                "YOLO model initialized successfully. Active Detection Mode: %s (vehicle_classes=%s)",
                self.active_mode,
                self.verified_vehicle_class_ids,
            )
        except Exception as exc:
            self._set_load_failure(f"YOLO initialization failed for '{self.model_name}': {exc}")

    @staticmethod
    def _validate_frame(frame: Any) -> Tuple[bool, Optional[str]]:
        if frame is None:
            return False, "Frame is None"
        if not isinstance(frame, np.ndarray):
            return False, f"Frame must be numpy.ndarray, got {type(frame).__name__}"
        if frame.size == 0:
            return False, "Frame array is empty"
        if frame.ndim not in (2, 3):
            return False, f"Frame must be 2D or 3D array, got ndim={frame.ndim}"
        h, w = frame.shape[:2]
        if h <= 0 or w <= 0:
            return False, f"Invalid frame spatial dimensions: {h}x{w}"
        if frame.ndim == 3 and frame.shape[2] not in (1, 3, 4):
            return False, f"Unsupported channel count: {frame.shape[2]}"
        if not np.issubdtype(frame.dtype, np.number):
            return False, f"Unsupported frame dtype: {frame.dtype}"
        if np.issubdtype(frame.dtype, np.floating) and not np.isfinite(frame).all():
            return False, "Frame contains non-finite values"
        return True, None

    @staticmethod
    def _ensure_bgr_uint8(frame: np.ndarray) -> np.ndarray:
        if frame.dtype != np.uint8:
            clipped = np.clip(frame, 0, 255).astype(np.uint8)
        else:
            clipped = frame
        if clipped.ndim == 2:
            return cv2.cvtColor(clipped, cv2.COLOR_GRAY2BGR)
        if clipped.shape[2] == 1:
            return cv2.cvtColor(clipped[:, :, 0], cv2.COLOR_GRAY2BGR)
        if clipped.shape[2] == 4:
            return cv2.cvtColor(clipped, cv2.COLOR_BGRA2BGR)
        return clipped

    def _run_opencv_contour_fallback(self, frame: np.ndarray) -> List[Dict[str, Any]]:
        """
        Heuristic Canny-contour candidate extraction for degraded OPENCV_FALLBACK mode only.
        Never claims verified vehicle classification or calibrated confidence scores.
        """
        bgr = self._ensure_bgr_uint8(frame)
        h, w = bgr.shape[:2]
        gray = cv2.cvtColor(bgr, cv2.COLOR_BGR2GRAY)
        blurred = cv2.GaussianBlur(gray, (5, 5), 0)
        edges = cv2.Canny(blurred, 40, 140)
        contours, _ = cv2.findContours(edges, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)

        candidates: List[Dict[str, Any]] = []
        now_iso = datetime.now(timezone.utc).isoformat()
        for cnt in contours:
            area = cv2.contourArea(cnt)
            if area > 1000:
                bx, by, bw, bh = cv2.boundingRect(cnt)
                aspect_ratio = float(bw) / max(bh, 1)
                if 0.3 <= aspect_ratio <= 3.0 and bw > 30 and bh > 30:
                    candidates.append({
                        "class": "unverified_contour",
                        "confidence": None,
                        "confidence_calibrated": False,
                        "detection_source": "OPENCV_CONTOUR_FALLBACK",
                        "detection_mode": MODE_OPENCV_FALLBACK,
                        "reliable": False,
                        "is_uncertain": True,
                        "uncertainty_reason": "HEURISTIC_CONTOUR_WITHOUT_CLASSIFIER",
                        "contour_area": round(float(area), 1),
                        "box": [float(bx), float(by), float(bx + bw), float(by + bh)],
                        "norm_box": [bx / w, by / h, (bx + bw) / w, (by + bh) / h],
                        "center": [(bx + bw / 2.0) / w, (by + bh / 2.0) / h],
                        "timestamp": now_iso,
                    })
        return candidates

    def detect_vehicles_with_status(self, frame: np.ndarray, *, imgsz: Optional[int] = None) -> DetectionResult:
        """
        Inspect frame using the configured detection mode policy and return an explicit DetectionResult.
        - YOLO_ACTIVE: returns YOLO detections strictly; empty YOLO results stay empty (never runs OpenCV).
        - OPENCV_FALLBACK: runs only when YOLO is unavailable/failed under AUTO_FALLBACK policy and always
          marks results UNCERTAIN rather than inventing vehicle classification certainty.
        - INVALID_FRAME / DETECTOR_FAILURE: explicitly flagged and never disguised as empty bays.
        """
        is_valid, frame_err = self._validate_frame(frame)
        if not is_valid:
            result = DetectionResult(
                status=STATUS_INVALID_FRAME,
                mode=self.active_mode,
                detections=[],
                uncertain_detections=[],
                reason="INVALID_OR_UNREADABLE_FRAME",
                error=frame_err,
            )
            self.last_result = result
            return result

        h, w = frame.shape[:2]

        if self.active_mode == MODE_YOLO_ACTIVE and self.model is not None:
            try:
                bgr_input = self._ensure_bgr_uint8(frame)
                probe_conf = min(self.low_confidence_floor, self.confidence_threshold)
                eff_imgsz = int(imgsz) if imgsz is not None else self.default_imgsz
                if eff_imgsz != 640:
                    results = self.model(bgr_input, conf=probe_conf, imgsz=eff_imgsz, verbose=False)
                else:
                    results = self.model(bgr_input, conf=probe_conf, verbose=False)
            except Exception as exc:
                logger.error("YOLO inference error: %s", exc)
                result = DetectionResult(
                    status=STATUS_DETECTOR_FAILURE,
                    mode=self.active_mode,
                    detections=[],
                    uncertain_detections=[],
                    reason="YOLO_INFERENCE_ERROR",
                    error=str(exc),
                    frame_shape=frame.shape,
                )
                self.last_result = result
                return result

            reliable_detections: List[Dict[str, Any]] = []
            uncertain_detections: List[Dict[str, Any]] = []
            now_iso = datetime.now(timezone.utc).isoformat()

            for r in results or []:
                boxes = getattr(r, "boxes", None) or []
                for box in boxes:
                    cls_id = int(box.cls[0].item())
                    raw_conf = box.conf[0].item()
                    if cls_id not in self.verified_vehicle_class_ids:
                        continue

                    coords = _is_valid_box_coords(box.xyxy[0].tolist())
                    if coords is None:
                        uncertain_detections.append({
                            "class": self.verified_vehicle_class_ids[cls_id],
                            "confidence": None,
                            "confidence_calibrated": False,
                            "detection_source": "YOLO",
                            "detection_mode": MODE_YOLO_ACTIVE,
                            "reliable": False,
                            "is_uncertain": True,
                            "uncertainty_reason": "INVALID_BOUNDING_BOX",
                            "box": [0.0, 0.0, 0.0, 0.0],
                            "timestamp": now_iso,
                        })
                        continue

                    x1, y1, x2, y2 = coords
                    conf_val = is_valid_finite_confidence(raw_conf)
                    if conf_val is None:
                        uncertain_detections.append({
                            "class": self.verified_vehicle_class_ids[cls_id],
                            "confidence": None,
                            "confidence_calibrated": False,
                            "detection_source": "YOLO",
                            "detection_mode": MODE_YOLO_ACTIVE,
                            "reliable": False,
                            "is_uncertain": True,
                            "uncertainty_reason": "INVALID_CONFIDENCE_VALUE",
                            "box": [x1, y1, x2, y2],
                            "norm_box": [x1 / w, y1 / h, x2 / w, y2 / h],
                            "center": [(x1 + x2) / (2.0 * w), (y1 + y2) / (2.0 * h)],
                            "timestamp": now_iso,
                        })
                        continue

                    bw = max(1e-6, x2 - x1)
                    bh = max(1e-6, y2 - y1)
                    gx = (x1 + x2) * 0.5
                    gy = y1 + 0.80 * bh
                    base_det = {
                        "class": self.verified_vehicle_class_ids[cls_id],
                        "class_id": cls_id,
                        "confidence": conf_val,
                        "confidence_calibrated": True,
                        "detection_source": "YOLO",
                        "detection_mode": MODE_YOLO_ACTIVE,
                        "box": [x1, y1, x2, y2],
                        "norm_box": [x1 / w, y1 / h, x2 / w, y2 / h],
                        "center": [(x1 + x2) / (2.0 * w), (y1 + y2) / (2.0 * h)],
                        "ground_contact": [round(gx, 2), round(gy, 2)],
                        "ground_contact_norm": [round(gx / w, 4), round(gy / h, 4)],
                        "footprint_norm_box": [
                            round((x1 + 0.10 * bw) / w, 4),
                            round((y1 + 0.62 * bh) / h, 4),
                            round((x2 - 0.10 * bw) / w, 4),
                            round((y1 + 0.94 * bh) / h, 4),
                        ],
                        "track_id": None,
                        "timestamp": now_iso,
                    }

                    if conf_val >= self.confidence_threshold:
                        base_det["reliable"] = True
                        base_det["is_uncertain"] = False
                        reliable_detections.append(base_det)
                    elif conf_val >= self.low_confidence_floor:
                        base_det["reliable"] = False
                        base_det["is_uncertain"] = True
                        base_det["uncertainty_reason"] = "LOW_CONFIDENCE"
                        uncertain_detections.append(base_det)

            reliable_detections = self._deduplicate_detections(reliable_detections, iou_threshold=0.55)
            uncertain_detections = self._deduplicate_detections(uncertain_detections, iou_threshold=0.55)

            if reliable_detections:
                result = DetectionResult(
                    status=STATUS_RELIABLE_DETECTIONS,
                    mode=MODE_YOLO_ACTIVE,
                    detections=reliable_detections,
                    uncertain_detections=uncertain_detections,
                    reason="YOLO_VERIFIED_DETECTIONS",
                    frame_shape=frame.shape,
                )
            elif uncertain_detections:
                result = DetectionResult(
                    status=STATUS_UNCERTAIN,
                    mode=MODE_YOLO_ACTIVE,
                    detections=[],
                    uncertain_detections=uncertain_detections,
                    reason="LOW_CONFIDENCE_DETECTIONS",
                    frame_shape=frame.shape,
                )
            else:
                # Never fall back to OpenCV when YOLO succeeded with zero vehicles.
                result = DetectionResult(
                    status=STATUS_NO_VEHICLES,
                    mode=MODE_YOLO_ACTIVE,
                    detections=[],
                    uncertain_detections=[],
                    reason="YOLO_NO_VEHICLES_DETECTED",
                    frame_shape=frame.shape,
                )

            self.last_result = result
            return result

        if self.active_mode == MODE_OPENCV_FALLBACK and self.policy == POLICY_AUTO_FALLBACK:
            try:
                contour_candidates = self._run_opencv_contour_fallback(frame)
            except Exception as exc:
                logger.error("OpenCV fallback processing error: %s", exc)
                result = DetectionResult(
                    status=STATUS_DETECTOR_FAILURE,
                    mode=self.active_mode,
                    detections=[],
                    uncertain_detections=[],
                    reason="OPENCV_FALLBACK_ERROR",
                    error=str(exc),
                    frame_shape=frame.shape,
                )
                self.last_result = result
                return result

            result = DetectionResult(
                status=STATUS_UNCERTAIN,
                mode=MODE_OPENCV_FALLBACK,
                detections=[],
                uncertain_detections=contour_candidates,
                reason="OPENCV_FALLBACK_UNVERIFIED_CONTOURS",
                frame_shape=frame.shape,
            )
            self.last_result = result
            return result

        result = DetectionResult(
            status=STATUS_DETECTOR_FAILURE,
            mode=self.active_mode,
            detections=[],
            uncertain_detections=[],
            reason="YOLO_MODEL_UNAVAILABLE",
            error=self.initialization_error or "YOLO detector is unavailable",
            frame_shape=frame.shape,
        )
        self.last_result = result
        return result

    @staticmethod
    def _deduplicate_detections(
        items: List[Dict[str, Any]],
        *,
        iou_threshold: float = 0.65,
    ) -> List[Dict[str, Any]]:
        """Suppress class-agnostic overlapping duplicate boxes for the same physical vehicle."""
        if len(items) <= 1:
            return items
        sorted_items = sorted(items, key=lambda d: float(d.get("confidence") or 0.0), reverse=True)
        kept: List[Dict[str, Any]] = []
        for cand in sorted_items:
            cx1, cy1, cx2, cy2 = cand["box"]
            c_area = max(0.0, cx2 - cx1) * max(0.0, cy2 - cy1)
            duplicate = False
            for prev in kept:
                px1, py1, px2, py2 = prev["box"]
                ix1 = max(cx1, px1)
                iy1 = max(cy1, py1)
                ix2 = min(cx2, px2)
                iy2 = min(cy2, py2)
                inter = max(0.0, ix2 - ix1) * max(0.0, iy2 - iy1)
                if inter <= 0.0:
                    continue
                p_area = max(0.0, px2 - px1) * max(0.0, py2 - py1)
                union = c_area + p_area - inter
                if union > 0.0 and (inter / union) >= iou_threshold:
                    duplicate = True
                    break
            if not duplicate:
                kept.append(cand)
        return kept

    def track_vehicles_with_status(
        self,
        frame: np.ndarray,
        *,
        frame_index: int = 0,
        timestamp_seconds: float = 0.0,
        imgsz: Optional[int] = None,
        reset: bool = False,
    ) -> DetectionResult:
        """
        Detect vehicles and associate persistent multi-object tracking IDs using ByteTrack.
        Repeated detections across frames keep their persistent `track_id` without
        inflating unique tracked vehicle counts.
        """
        from ai.tracker import ByteTrackVehicleTracker

        if reset or self._tracker is None:
            self._tracker = ByteTrackVehicleTracker(
                high_conf_threshold=self.confidence_threshold,
                low_conf_floor=self.low_confidence_floor,
                new_track_thresh=self.confidence_threshold,
            )

        raw = self.detect_vehicles_with_status(frame, imgsz=imgsz)
        if not raw.frame_shape or len(raw.frame_shape) < 2:
            self._tracker.update(
                frame_index=frame_index,
                timestamp_seconds=timestamp_seconds,
                frame_shape=(0, 0),
                detection_result=raw,
            )
            return raw

        tracked = self._tracker.update(
            frame_index=frame_index,
            timestamp_seconds=timestamp_seconds,
            frame_shape=raw.frame_shape,
            detection_result=raw,
        )
        out = DetectionResult(
            status=raw.status,
            mode=raw.mode,
            detections=tracked["tracked_detections"],
            uncertain_detections=tracked["tracked_uncertain"] if tracked["tracked_uncertain"] else raw.uncertain_detections,
            reason=raw.reason,
            error=raw.error,
            frame_shape=raw.frame_shape,
        )
        self.last_result = out
        return out

    def get_tracking_summary(self) -> Dict[str, Any]:
        """Return unique tracked vehicle counts and per-track lifespan metadata."""
        if self._tracker is None:
            return {
                "tracker_algorithm": "BYTETRACK_KALMAN_2STAGE",
                "total_tracks_created": 0,
                "unique_confirmed_vehicles": 0,
                "tracks": [],
            }
        return self._tracker.summarize_tracks()

    def detect_vehicles(self, frame: np.ndarray) -> List[Dict[str, Any]]:
        """
        Backward-compatible list accessor returning verified reliable vehicle detections wrapped in
        DetectionList so typed DetectionResult metadata survives legacy list passing.
        """
        result = self.detect_vehicles_with_status(frame)
        return DetectionList(result.detections, detection_result=result)
