import copy
import json
import logging
import os
import sys
import threading
import time
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Callable, Dict, List, Optional, Tuple

import cv2
import numpy as np
import requests
from sqlalchemy.orm import Session

sys.path.insert(0, os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))

from ai.demo_video_generator import ParkingFootageSimulator
from ai.detector import (
    DetectionResult,
    STATUS_INVALID_FRAME,
    STATUS_NO_VEHICLES,
    STATUS_RELIABLE_DETECTIONS,
    YOLOVehicleDetector,
    is_valid_finite_confidence,
)
from ai.mapping_loader import (
    MAPPING_STATUS_LOADED,
    MappingLoadResult,
    load_validated_camera_mappings,
)
from ai.polygon_matcher import MultiFrameSlotMatcher

logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s")
logger = logging.getLogger("parksmart.ai_service")

# Global reference for HTTP streaming handler
ACTIVE_CAMERA_SERVICE = None

SUPPORTED_SOURCE_TYPES = frozenset({"DEMO", "WEBCAM", "RTSP", "VIDEO_FILE"})

# Dedicated synthetic mappings permitted ONLY for explicit DEMO simulator source_type.
# Real camera sources (WEBCAM, RTSP, VIDEO_FILE) never fall back to these coordinates.
DEMO_SIMULATOR_MAPPINGS: List[Dict[str, Any]] = [
    {"slot_code": "B1-A01", "polygon": [[0.10, 0.20], [0.22, 0.20], [0.22, 0.68], [0.10, 0.68]], "source": "DEMO_SIMULATOR"},
    {"slot_code": "B1-A02", "polygon": [[0.25, 0.20], [0.37, 0.20], [0.37, 0.68], [0.25, 0.68]], "source": "DEMO_SIMULATOR"},
    {"slot_code": "B1-A03", "polygon": [[0.40, 0.20], [0.52, 0.20], [0.52, 0.68], [0.40, 0.68]], "source": "DEMO_SIMULATOR"},
]


def build_health_payload(service: Optional["AICameraService"]) -> Tuple[int, Dict[str, Any]]:
    """Build sanitized camera service health payload without leaking secrets or RTSP URLs."""
    if service is None:
        return 503, {
            "status": "unavailable",
            "camera_code": None,
            "source_type": None,
            "detection_mode": None,
            "capture_status": "UNAVAILABLE",
            "mapping_status": "UNAVAILABLE",
            "mapped_slots_count": 0,
            "rejected_mappings_count": 0,
            "frame_count": 0,
        }

    capture_status = service.capture_status
    is_capture_ok = capture_status in ("ACTIVE", "SIMULATED")
    is_mapping_ok = (service.source_type == "DEMO") or (
        service.mapping_status == MAPPING_STATUS_LOADED and len(service.slot_mappings) > 0
    )
    overall = "online" if (is_capture_ok and is_mapping_ok) else "degraded"
    last_status = service.detector.last_result.status if service.detector.last_result else None

    return 200, {
        "status": overall,
        "camera_code": service.camera_code,
        "mall_id": service.active_mall_id,
        "floor_id": service.active_floor_id,
        "source_type": service.source_type,
        "detection_mode": service.detector.get_detection_mode(),
        "capture_status": capture_status,
        "mapping_status": service.mapping_status,
        "mapped_slots_count": len(service.slot_mappings),
        "rejected_mappings_count": len(service.rejected_mappings),
        "frame_count": service.frame_counter,
        "last_detection_status": last_status,
    }


class VideoStreamHandler(BaseHTTPRequestHandler):
    def do_GET(self):
        global ACTIVE_CAMERA_SERVICE
        if self.path == "/video_feed":
            self.send_response(200)
            self.send_header("Content-Type", "multipart/x-mixed-replace; boundary=frame")
            self.send_header("Cache-Control", "no-cache, private")
            self.send_header("Access-Control-Allow-Origin", "*")
            self.end_headers()
            try:
                while True:
                    if ACTIVE_CAMERA_SERVICE and ACTIVE_CAMERA_SERVICE.latest_annotated_jpeg:
                        frame_bytes = ACTIVE_CAMERA_SERVICE.latest_annotated_jpeg
                        self.wfile.write(b"--frame\r\n")
                        self.send_header("Content-Type", "image/jpeg")
                        self.send_header("Content-Length", str(len(frame_bytes)))
                        self.end_headers()
                        self.wfile.write(frame_bytes)
                        self.wfile.write(b"\r\n")
                    time.sleep(0.08)  # ~12 fps
            except (BrokenPipeError, ConnectionResetError, Exception):
                pass
        elif self.path == "/snapshot":
            if ACTIVE_CAMERA_SERVICE and ACTIVE_CAMERA_SERVICE.latest_annotated_jpeg:
                self.send_response(200)
                self.send_header("Content-Type", "image/jpeg")
                self.send_header("Access-Control-Allow-Origin", "*")
                self.send_header("Cache-Control", "no-cache")
                self.end_headers()
                self.wfile.write(ACTIVE_CAMERA_SERVICE.latest_annotated_jpeg)
            else:
                self.send_response(404)
                self.end_headers()
        elif self.path == "/health":
            status_code, payload = build_health_payload(ACTIVE_CAMERA_SERVICE)
            self.send_response(status_code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Access-Control-Allow-Origin", "*")
            self.end_headers()
            self.wfile.write(json.dumps(payload).encode("utf-8"))
        else:
            self.send_response(404)
            self.end_headers()

    def log_message(self, format, *args):
        return


class AICameraService:
    def __init__(
        self,
        camera_code: str = "CAM-B1-01",
        source_type: str = "DEMO",
        source_url: str = "",
        backend_url: str = "http://127.0.0.1:8000",
        api_key: str = "",
        stream_port: int = 8001,
        frame_cache_path: Optional[str] = None,
        db_session_factory: Optional[Callable[[], Session]] = None,
        expected_mall_id: Optional[int] = None,
        expected_floor_id: Optional[int] = None,
        expected_frame_size: Optional[Tuple[int, int]] = None,
        allow_proportional_frame_scaling: bool = True,
        auto_load_mappings: bool = True,
        mapping_refresh_interval_seconds: Optional[float] = None,
    ):
        global ACTIVE_CAMERA_SERVICE
        self.camera_code = camera_code
        self.source_type = (source_type or "").strip().upper()
        self.source_url = source_url
        self.backend_url = backend_url
        self.api_key = api_key
        self.stream_port = stream_port
        self.frame_cache_path = frame_cache_path or os.path.join(os.path.dirname(__file__), "latest_frame.jpg")
        self.db_session_factory = db_session_factory
        self.expected_mall_id = expected_mall_id
        self.expected_floor_id = expected_floor_id
        self.expected_frame_size = expected_frame_size
        self.allow_proportional_frame_scaling = allow_proportional_frame_scaling
        self.mapping_refresh_interval_seconds = mapping_refresh_interval_seconds
        self._last_mapping_reload_monotonic: float = 0.0

        self.detector = YOLOVehicleDetector(confidence_threshold=0.35)
        logger.info(f"AI Detector initialized in {self.detector.get_detection_mode()} mode")
        self.matcher = MultiFrameSlotMatcher(
            confirmation_threshold=8,
            min_overlap_ratio=0.35,
            unknown_threshold=8,
            expected_frame_size=expected_frame_size,
            allow_proportional_frame_scaling=allow_proportional_frame_scaling,
        )
        self.simulator = ParkingFootageSimulator()
        self.cap = None
        self.running = False
        self.frame_counter = 0
        self.capture_status = "SIMULATED" if self.source_type == "DEMO" else "INITIALIZING"
        if self.source_type not in SUPPORTED_SOURCE_TYPES:
            self.capture_status = "UNSUPPORTED_SOURCE"

        self.active_camera_id: Optional[int] = None
        self.active_mall_id: Optional[int] = expected_mall_id
        self.active_floor_id: Optional[int] = expected_floor_id
        self._active_mapping_signature: Optional[Tuple[Any, ...]] = None
        self.slot_mappings: List[Dict[str, Any]] = []
        self.rejected_mappings: List[Any] = []
        self.mapping_status: str = "UNLOADED"
        self.mapping_error: Optional[str] = None

        self.latest_annotated_jpeg = None
        ACTIVE_CAMERA_SERVICE = self
        self.http_server = None

        if self.source_type == "DEMO":
            self._configure_demo_mappings()
            initial_frame = self.simulator.generate_frame()
            initial_preview = self.annotate_frame(
                initial_frame,
                [],
                self.slot_mappings,
                detection_status=None,
            )
            _, init_jpeg = cv2.imencode(".jpg", initial_preview, [cv2.IMWRITE_JPEG_QUALITY, 85])
            self.latest_annotated_jpeg = init_jpeg.tobytes()
        elif auto_load_mappings:
            self.reload_mappings()

    def _configure_demo_mappings(self) -> None:
        self.slot_mappings = copy.deepcopy(DEMO_SIMULATOR_MAPPINGS)
        self.rejected_mappings = []
        self.mapping_status = "DEMO_SIMULATOR"
        self.mapping_error = None
        self.active_camera_id = None
        self._active_mapping_signature = ("DEMO", tuple((m["slot_code"], json.dumps(m["polygon"])) for m in self.slot_mappings))
        self.matcher.reset_states()
        for mapping in self.slot_mappings:
            self.matcher.register_slot(mapping["slot_code"], initial_state="AVAILABLE")

    def _mapping_signature(self, result: MappingLoadResult) -> Tuple[Any, ...]:
        return (
            result.camera_id,
            result.camera_code,
            result.mall_id,
            result.floor_id,
            tuple(
                (m.get("mapping_id"), m.get("slot_id"), m.get("slot_code"), json.dumps(m.get("polygon")))
                for m in result.mappings
            ),
        )

    def reload_mappings(self) -> Optional[MappingLoadResult]:
        """
        Reload validated mappings for the configured camera.
        Explicit DEMO mode uses dedicated simulator geometry; real sources strictly use database mappings
        and reset matcher state whenever camera/facility/floor/polygons change.
        """
        self._last_mapping_reload_monotonic = time.monotonic()

        if self.source_type == "DEMO":
            self._configure_demo_mappings()
            return None

        load_res = load_validated_camera_mappings(
            self.camera_code,
            db_session_factory=self.db_session_factory,
            expected_mall_id=self.expected_mall_id,
            expected_floor_id=self.expected_floor_id,
            expected_frame_size=self.expected_frame_size,
            allow_proportional_frame_scaling=self.allow_proportional_frame_scaling,
        )

        self.rejected_mappings = list(load_res.rejected_mappings)
        self.mapping_status = load_res.status
        self.mapping_error = load_res.reason
        self.active_camera_id = load_res.camera_id
        self.active_mall_id = load_res.mall_id if load_res.mall_id is not None else self.expected_mall_id
        self.active_floor_id = load_res.floor_id if load_res.floor_id is not None else self.expected_floor_id

        if not load_res.valid or not load_res.mappings:
            logger.warning(
                "Camera '%s' has no valid database mappings (status=%s, reason=%s). Failing safe without synthetic fallback.",
                self.camera_code,
                load_res.status,
                load_res.reason,
            )
            self.slot_mappings = []
            self._active_mapping_signature = None
            self.matcher.reset_states()
            for rej in load_res.rejected_mappings:
                if rej.same_camera_valid_slot and rej.slot_code:
                    self.matcher.register_slot(rej.slot_code, initial_state="UNKNOWN")
                    self.matcher.slot_states[rej.slot_code]["last_uncertainty_reason"] = rej.reason
            return load_res

        new_sig = self._mapping_signature(load_res)
        if new_sig != self._active_mapping_signature:
            logger.info(
                "Applying %d validated DB mappings for camera '%s' (mall=%s, floor=%s).",
                len(load_res.mappings),
                load_res.camera_code,
                load_res.mall_id,
                load_res.floor_id,
            )
            self.matcher.reset_states()
            self.slot_mappings = list(load_res.mappings)
            self._active_mapping_signature = new_sig
            for mapping in self.slot_mappings:
                self.matcher.register_slot(mapping["slot_code"], initial_state="AVAILABLE")
            for rej in load_res.rejected_mappings:
                if rej.same_camera_valid_slot and rej.slot_code and rej.slot_code not in self.matcher.slot_states:
                    self.matcher.register_slot(rej.slot_code, initial_state="UNKNOWN")
                    self.matcher.slot_states[rej.slot_code]["last_uncertainty_reason"] = rej.reason

        return load_res

    def switch_camera(
        self,
        camera_code: str,
        *,
        expected_mall_id: Optional[int] = None,
        expected_floor_id: Optional[int] = None,
        source_type: Optional[str] = None,
        source_url: Optional[str] = None,
    ) -> Optional[MappingLoadResult]:
        """Switch camera assignment and purge all prior mappings, matcher states, and cached preview frames."""
        if self.cap is not None and self.cap.isOpened():
            self.cap.release()
        self.cap = None
        self.matcher.reset_states()
        self.slot_mappings = []
        self.rejected_mappings = []
        self._active_mapping_signature = None
        self.latest_annotated_jpeg = None

        self.camera_code = camera_code
        self.expected_mall_id = expected_mall_id
        self.expected_floor_id = expected_floor_id
        if source_type is not None:
            self.source_type = (source_type or "").strip().upper()
        if source_url is not None:
            self.source_url = source_url

        if self.source_type == "DEMO":
            self.capture_status = "SIMULATED"
        elif self.source_type in SUPPORTED_SOURCE_TYPES:
            self.capture_status = "INITIALIZING"
        else:
            self.capture_status = "UNSUPPORTED_SOURCE"

        return self.reload_mappings()

    def start_streaming_server(self):
        try:
            self.http_server = ThreadingHTTPServer(("0.0.0.0", self.stream_port), VideoStreamHandler)
            server_thread = threading.Thread(target=self.http_server.serve_forever, daemon=True)
            server_thread.start()
            logger.info(f"Multi-Threaded MJPEG Video Stream online at http://127.0.0.1:{self.stream_port}/video_feed")
        except Exception as e:
            logger.warning(f"Could not bind streaming server to port {self.stream_port}: {e}")

    def init_capture(self):
        if self.source_type == "DEMO":
            self.capture_status = "SIMULATED"
            return

        if self.source_type == "WEBCAM":
            try:
                cam_idx = int(self.source_url) if self.source_url.isdigit() else 0
                self.cap = cv2.VideoCapture(cam_idx)
                if not self.cap or not self.cap.isOpened():
                    logger.error(f"Webcam {cam_idx} could not be opened. Failing closed without simulator fallback.")
                    self.cap = None
                    self.capture_status = "CAPTURE_OPEN_FAILED"
                else:
                    self.capture_status = "ACTIVE"
            except Exception as e:
                logger.error(f"Webcam initialization error: {e}. Failing closed without simulator fallback.")
                self.cap = None
                self.capture_status = "CAPTURE_OPEN_FAILED"
            return

        if self.source_type in ("RTSP", "VIDEO_FILE"):
            if not self.source_url:
                logger.error(f"{self.source_type} source_url is empty. Failing closed without simulator fallback.")
                self.cap = None
                self.capture_status = "CAPTURE_OPEN_FAILED"
                return
            try:
                self.cap = cv2.VideoCapture(self.source_url)
                if not self.cap or not self.cap.isOpened():
                    logger.error(f"Stream {self.source_type} could not be opened. Failing closed without simulator fallback.")
                    self.cap = None
                    self.capture_status = "CAPTURE_OPEN_FAILED"
                else:
                    self.capture_status = "ACTIVE"
            except Exception as e:
                logger.error(f"{self.source_type} initialization error: {e}. Failing closed without simulator fallback.")
                self.cap = None
                self.capture_status = "CAPTURE_OPEN_FAILED"
            return

        logger.error(f"Unsupported source_type '{self.source_type}'. Failing closed.")
        self.cap = None
        self.capture_status = "UNSUPPORTED_SOURCE"

    def get_frame(self) -> Optional[np.ndarray]:
        if self.source_type == "DEMO":
            self.capture_status = "SIMULATED"
            return self.simulator.generate_frame()

        if self.source_type in ("WEBCAM", "RTSP", "VIDEO_FILE"):
            if not self.cap or not self.cap.isOpened():
                if self.capture_status not in ("CAPTURE_OPEN_FAILED", "EOF"):
                    self.capture_status = "UNAVAILABLE"
                return None

            ret, frame = self.cap.read()
            if ret and frame is not None:
                self.capture_status = "ACTIVE"
                return frame

            self.capture_status = "EOF" if self.source_type == "VIDEO_FILE" else "READ_FAILED"
            logger.warning(f"{self.source_type} frame capture failed (status={self.capture_status}).")
            return None

        self.capture_status = "UNSUPPORTED_SOURCE"
        return None

    def send_occupancy_event(self, event_data: Dict[str, Any]) -> bool:
        conf_val = is_valid_finite_confidence(event_data.get("confidence"))
        if conf_val is None:
            logger.warning(
                "Refusing to publish occupancy event with invalid/non-finite confidence: %r",
                event_data.get("confidence"),
            )
            return False

        payload: Dict[str, Any] = {
            "camera_code": event_data.get("camera_code") or self.camera_code,
            "slot_code": event_data["slot_code"],
            "occupancy_state": event_data["occupancy_state"],
            "confidence": conf_val,
            "vehicle_class": event_data.get("vehicle_class", "car"),
            "frame_timestamp": datetime.now(timezone.utc).isoformat(),
        }
        mall_id = event_data.get("mall_id") if event_data.get("mall_id") is not None else self.active_mall_id
        floor_id = event_data.get("floor_id") if event_data.get("floor_id") is not None else self.active_floor_id
        if mall_id is not None:
            payload["mall_id"] = mall_id
        if floor_id is not None:
            payload["floor_id"] = floor_id

        headers = {
            "Content-Type": "application/json",
            "X-AI-API-Key": self.api_key,
        }
        try:
            url = f"{self.backend_url}/api/ai/occupancy-events"
            resp = requests.post(url, json=payload, headers=headers, timeout=2.0)
            if resp.status_code == 200:
                data = resp.json()
                if data.get("status") == "success":
                    logger.info(f"Published verified event: {event_data['slot_code']} -> {event_data['occupancy_state']}")
                elif data.get("status") == "rejected":
                    logger.info(f"Event ignored/rejected by backend: {event_data['slot_code']} reason={data.get('reason')}")
                return True
            if resp.status_code == 422:
                logger.warning(f"Occupancy event rejected (validation error 422): {resp.text}")
            elif resp.status_code == 401:
                logger.error("AI service authentication failed (401 Unauthorized). Check PARKSMART_AI_API_KEY.")
        except Exception as e:
            logger.warning(f"Error publishing occupancy event: {e}")
        return False

    def get_preview_slot_state(self, slot_code: str, detection_status: Optional[str] = None) -> str:
        """Compute non-authoritative preview label without mutating authoritative slot state."""
        state_info = self.matcher.slot_states.get(slot_code, {})
        current_state = state_info.get("current_state", "UNKNOWN")
        has_reliable = bool(state_info.get("has_reliable_observation", False))
        reliable_frame = detection_status in (STATUS_RELIABLE_DETECTIONS, STATUS_NO_VEHICLES)

        if current_state == "UNKNOWN":
            return "UNKNOWN"
        if not has_reliable or (detection_status is not None and not reliable_frame and current_state == "AVAILABLE"):
            return "UNVERIFIED"
        return current_state

    def annotate_frame(
        self,
        frame: np.ndarray,
        detections: List[Dict[str, Any]],
        slot_mappings: List[Dict[str, Any]],
        detection_status: Optional[str] = None,
    ) -> np.ndarray:
        vis = frame.copy()
        h, w = vis.shape[:2]

        # 1. Overlay parking slot polygons
        for m in slot_mappings:
            code = m["slot_code"]
            pts = np.array([[int(round(p[0] * w)), int(round(p[1] * h))] for p in m["polygon"]], dtype=np.int32)
            display_state = self.get_preview_slot_state(code, detection_status)

            # Green only for verified AVAILABLE, Red for OCCUPIED, Amber for UNKNOWN/UNVERIFIED
            if display_state == "OCCUPIED":
                fill_color = (40, 40, 220)   # Red
                poly_color = (50, 50, 240)
                badge_bg = (30, 30, 180)
            elif display_state in ("UNKNOWN", "UNVERIFIED"):
                fill_color = (0, 165, 255)   # Amber
                poly_color = (0, 190, 255)
                badge_bg = (0, 120, 200)
            else:
                fill_color = (40, 180, 80)   # Emerald green
                poly_color = (50, 210, 90)
                badge_bg = (30, 130, 50)

            overlay = vis.copy()
            cv2.fillPoly(overlay, [pts], fill_color)
            cv2.addWeighted(overlay, 0.24, vis, 0.76, 0, vis)
            cv2.polylines(vis, [pts], True, poly_color, 2)

            label_x = int(pts[0][0]) + 6
            label_y = int(pts[0][1]) + 25
            cv2.rectangle(vis, (label_x - 3, label_y - 14), (label_x + 115, label_y + 4), badge_bg, -1)
            cv2.putText(
                vis,
                f"{code}: {display_state}",
                (label_x, label_y),
                cv2.FONT_HERSHEY_SIMPLEX,
                0.38,
                (255, 255, 255),
                1,
            )

        if not slot_mappings and self.source_type != "DEMO":
            cv2.rectangle(vis, (8, 8), (w - 8, 36), (0, 120, 200), -1)
            cv2.putText(
                vis,
                f"{self.camera_code}: {self.mapping_status} (UNKNOWN)",
                (14, 26),
                cv2.FONT_HERSHEY_SIMPLEX,
                0.45,
                (255, 255, 255),
                1,
            )

        # 2. Draw detections while distinguishing verified vs uncertain/invalid candidates
        for det in detections:
            x1, y1, x2, y2 = [int(v) for v in det["box"]]
            conf_val = is_valid_finite_confidence(det.get("confidence"))
            cls_name = det.get("class", "car")
            is_uncertain = bool(det.get("is_uncertain") or det.get("reliable") is False or conf_val is None)

            if is_uncertain:
                box_color = (0, 165, 255)  # Amber for unverified/uncertain candidates
                label = "UNVERIFIED" if conf_val is None else f"UNCERTAIN {int(conf_val * 100)}%"
            else:
                box_color = (255, 210, 0)  # Cyan for verified detections
                label = f"{cls_name.upper()} {int(conf_val * 100)}%"

            cv2.rectangle(vis, (x1, y1), (x2, y2), box_color, 2)
            cv2.rectangle(vis, (x1, max(0, y1 - 18)), (x1 + 110, y1), box_color, -1)
            cv2.putText(
                vis,
                label,
                (x1 + 3, max(12, y1 - 4)),
                cv2.FONT_HERSHEY_SIMPLEX,
                0.40,
                (10, 20, 30),
                1,
            )

        return vis

    def step_iteration(self):
        if (
            self.source_type != "DEMO"
            and self.mapping_refresh_interval_seconds is not None
            and self.mapping_refresh_interval_seconds > 0
            and (time.monotonic() - self._last_mapping_reload_monotonic) >= self.mapping_refresh_interval_seconds
        ):
            self.reload_mappings()

        frame = self.get_frame()
        self.frame_counter += 1
        if frame is None:
            result = DetectionResult(
                status=STATUS_INVALID_FRAME,
                mode=self.detector.get_detection_mode(),
                detections=[],
                uncertain_detections=[],
                reason=f"CAPTURE_{self.capture_status}",
                error=f"Frame capture failed ({self.capture_status})",
            )
            self.detector.last_result = result
            events = self.matcher.match_frame((0, 0, 0), self.slot_mappings, detection_result=result)
            for ev in events:
                self.send_occupancy_event(ev)
            return

        result = self.detector.detect_vehicles_with_status(frame)
        events = self.matcher.match_frame(frame.shape, self.slot_mappings, detection_result=result)

        for ev in events:
            self.send_occupancy_event(ev)

        vis_detections = result.detections + result.uncertain_detections
        annotated = self.annotate_frame(
            frame,
            vis_detections,
            self.slot_mappings,
            detection_status=result.status,
        )
        _, jpeg = cv2.imencode(".jpg", annotated, [cv2.IMWRITE_JPEG_QUALITY, 80])
        self.latest_annotated_jpeg = jpeg.tobytes()

        # Also write to local cache file for near-real-time CCTV snapshot serving via FastAPI proxy
        try:
            with open(self.frame_cache_path, "wb") as f:
                f.write(self.latest_annotated_jpeg)
        except Exception:
            pass

    def run_loop(self):
        self.running = True
        self.init_capture()
        if self.source_type != "DEMO":
            self.reload_mappings()
        self.start_streaming_server()
        logger.info(f"AI Camera Service running for {self.camera_code}")

        try:
            while self.running:
                self.step_iteration()
                time.sleep(0.08)  # ~12 FPS
        except KeyboardInterrupt:
            logger.info("Stopping camera service...")
        finally:
            if self.cap and self.cap.isOpened():
                self.cap.release()
            self.running = False


if __name__ == "__main__":
    ai_api_key = os.environ.get("PARKSMART_AI_API_KEY", "")
    if not ai_api_key:
        env_path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", ".env")
        if os.path.exists(env_path):
            with open(env_path, "r") as f:
                for line in f:
                    line = line.strip()
                    if line.startswith("PARKSMART_AI_API_KEY=") and not line.startswith("#"):
                        ai_api_key = line.split("=", 1)[1].strip()
                        break
    if not ai_api_key:
        logger.error(
            "FATAL: PARKSMART_AI_API_KEY environment variable is not set. "
            "Set it in the .env file or export it. AI Camera Service cannot start."
        )
        sys.exit(1)
    logger.info("AI Camera Service API key loaded from environment configuration.")
    service = AICameraService(api_key=ai_api_key)
    service.run_loop()
