"""
Deterministic offline video replay for BayPilot evaluation.

Reads MP4/AVI files frame-by-frame with configurable sampling rate and frame size.
Timestamps are derived from frame index and FPS only — never from wall clock.
Repeated playback with identical parameters produces identical frame sequences and timestamps.
No live camera activation. No backend communication.
"""
from __future__ import annotations

import hashlib
import math
import os
from dataclasses import dataclass, field
from typing import Generator, List, Optional, Tuple

import cv2
import numpy as np


SUPPORTED_EXTENSIONS = frozenset({".mp4", ".avi", ".mov", ".m4v", ".mkv"})


@dataclass(frozen=True)
class VideoProperties:
    """Immutable read-only metadata extracted from a video file before replay."""
    path: str
    sha256: str
    width: int
    height: int
    fps: float
    total_frames: int
    duration_seconds: float
    codec: str
    rotation_degrees: int = 0
    is_vfr: bool = False
    container: str = "MP4"
    effective_fps: float = 0.0
    corrupt_frames_skipped: int = 0


@dataclass
class ReplayFrame:
    """A single decoded frame with deterministic replay metadata."""
    frame_index: int          # 0-based index in the original video
    sampled_index: int        # 0-based index among sampled frames
    timestamp_seconds: float  # frame_index / fps — deterministic, not wall clock
    timestamp_ms: float       # timestamp_seconds * 1000
    frame: np.ndarray         # decoded BGR uint8 frame, possibly resized
    original_size: Tuple[int, int]   # (width, height) before any resize
    output_size: Tuple[int, int]     # (width, height) of frame in this object


def _sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest().upper()


def _normalize_rotation_deg(angle: float) -> int:
    if not math.isfinite(angle):
        return 0
    rounded = int(round(angle / 90.0)) * 90
    return rounded % 360


def _parse_isobmff_rotation_degrees(path: str) -> int:
    """
    Lightweight pure-Python parser inspecting MP4/MOV/M4V track header (`tkhd`) display
    matrix to extract integer rotation metadata (0, 90, 180, 270) cleanly.
    """
    import struct

    try:
        file_size = os.path.getsize(path)
        if file_size > 256 * 1024 * 1024:
            # Skip full scan on huge files unless moov is near start; inspect first/last 2MB
            return 0
        with open(path, "rb") as fh:
            data = fh.read(min(file_size, 8 * 1024 * 1024))
    except Exception:
        return 0

    def _scan_tkhd(buf: bytes, start: int, end: int) -> int:
        pos = start
        while pos + 8 <= end:
            size = struct.unpack(">I", buf[pos:pos + 4])[0]
            box_type = buf[pos + 4:pos + 8]
            hdr = 8
            if size == 1 and pos + 16 <= end:
                size = struct.unpack(">Q", buf[pos + 8:pos + 16])[0]
                hdr = 16
            elif size == 0:
                size = end - pos
            if size < hdr or pos + size > end:
                break
            body_start = pos + hdr
            body_end = pos + size
            if box_type in (b"moov", b"trak"):
                rot = _scan_tkhd(buf, body_start, body_end)
                if rot != 0:
                    return rot
            elif box_type == b"tkhd" and body_start + 76 <= body_end:
                version = buf[body_start]
                mat_off = body_start + (40 if version == 0 else 52)
                if mat_off + 36 <= body_end:
                    a, b, _, c, d, _ = struct.unpack(">6i", buf[mat_off:mat_off + 24])
                    # Matrix fixed-point 16.16
                    fa, fb = a / 65536.0, b / 65536.0
                    fc, fd = c / 65536.0, d / 65536.0
                    if abs(fa) > 0.1 or abs(fb) > 0.1 or abs(fc) > 0.1 or abs(fd) > 0.1:
                        ang = math.degrees(math.atan2(fb, fa))
                        rot = _normalize_rotation_deg(-ang)
                        if rot in (90, 180, 270):
                            return rot
            pos += size
        return 0

    return _scan_tkhd(data, 0, len(data))


def _apply_rotation_if_needed(
    frame: np.ndarray,
    *,
    rotation_degrees: int,
    coded_w: int,
    coded_h: int,
    auto_oriented: bool,
    cv_ori_meta: float = 0.0,
) -> np.ndarray:
    """Apply integer 90/180/270 rotation only if OpenCV did not already auto-orient."""
    if frame is None or rotation_degrees == 0:
        return frame
    fh, fw = frame.shape[:2]
    if auto_oriented:
        # When OpenCV itself reports ORIENTATION_META with ORIENTATION_AUTO=1, OpenCV
        # already rotated both decoded frames AND CAP_PROP_FRAME_WIDTH/HEIGHT!
        if _normalize_rotation_deg(cv_ori_meta) != 0:
            return frame
        if rotation_degrees in (90, 270) and coded_w != coded_h and fw == coded_h and fh == coded_w:
            return frame
        if rotation_degrees in (90, 270) and ((fw != coded_w) or (fh != coded_h)):
            return frame
        if rotation_degrees == 180 and (fw != coded_w or fh != coded_h):
            return frame
    if rotation_degrees == 90:
        return cv2.rotate(frame, cv2.ROTATE_90_CLOCKWISE)
    if rotation_degrees == 180:
        return cv2.rotate(frame, cv2.ROTATE_180)
    if rotation_degrees == 270:
        return cv2.rotate(frame, cv2.ROTATE_90_COUNTERCLOCKWISE)
    return frame


def _format_codec_label(fourcc_int: int) -> str:
    if fourcc_int <= 0:
        return "unknown"
    chars = []
    for i in range(4):
        ch = (fourcc_int >> (8 * i)) & 0xFF
        if 32 <= ch <= 126:
            chars.append(chr(ch))
    raw = "".join(chars).strip()
    return raw if raw else "unknown"


def probe_video(path: str) -> VideoProperties:
    """
    Open a video file, inspect container/codec/FPS/rotation/VFR metadata, compute
    SHA-256, and decode initial frame checks without modifying the source file.
    Raises FileNotFoundError, ValueError on unsupported format or unreadable file.
    """
    abs_path = os.path.abspath(path)
    if not os.path.isfile(abs_path):
        raise FileNotFoundError(f"Video file not found: {abs_path!r}")

    ext = os.path.splitext(abs_path)[1].lower()
    if ext not in SUPPORTED_EXTENSIONS:
        raise ValueError(
            f"Unsupported video extension {ext!r}. Supported: {sorted(SUPPORTED_EXTENSIONS)}"
        )

    if os.path.getsize(abs_path) == 0:
        raise ValueError(f"Video file is empty (0 bytes): {abs_path!r}")

    sha256 = _sha256_file(abs_path)

    cap = cv2.VideoCapture(abs_path)
    if not cap.isOpened():
        raise ValueError(f"OpenCV could not open video file: {abs_path!r}")

    try:
        coded_w = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
        coded_h = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
        fps = float(cap.get(cv2.CAP_PROP_FPS))
        total_frames = int(cap.get(cv2.CAP_PROP_FRAME_COUNT))
        fourcc_int = int(cap.get(cv2.CAP_PROP_FOURCC))
        codec = _format_codec_label(fourcc_int)
        ori_meta = float(cap.get(cv2.CAP_PROP_ORIENTATION_META))
        auto_oriented = bool(cap.get(cv2.CAP_PROP_ORIENTATION_AUTO) >= 0.5)
        rotation_degrees = _normalize_rotation_deg(ori_meta)
        if rotation_degrees == 0 and ext in (".mp4", ".mov", ".m4v"):
            rotation_degrees = _parse_isobmff_rotation_degrees(abs_path)

        # Decode up to first 12 frames to confirm decodability, upright dims, and VFR deltas
        first_valid_frame: Optional[np.ndarray] = None
        pos_ms_list: List[float] = []
        corrupt_initial = 0
        decode_attempted = False
        probe_limit = min(max(total_frames, 12), 16) if total_frames >= 0 else 16
        for _ in range(probe_limit):
            read_res = cap.read()
            if not isinstance(read_res, tuple) or len(read_res) != 2:
                break
            decode_attempted = True
            ok, raw_f = read_res
            if not ok or raw_f is None or getattr(raw_f, "size", 0) == 0:
                if total_frames > 0 and len(pos_ms_list) >= total_frames:
                    break
                corrupt_initial += 1
                if corrupt_initial >= 5:
                    break
                continue
            f_oriented = _apply_rotation_if_needed(
                raw_f,
                rotation_degrees=rotation_degrees,
                coded_w=coded_w,
                coded_h=coded_h,
                auto_oriented=auto_oriented,
                cv_ori_meta=ori_meta,
            )
            if first_valid_frame is None:
                first_valid_frame = f_oriented
            pos_ms = float(cap.get(cv2.CAP_PROP_POS_MSEC))
            if math.isfinite(pos_ms) and pos_ms >= 0.0:
                pos_ms_list.append(pos_ms)
    finally:
        cap.release()

    # Detect VFR vs CFR and repair missing FPS when monotonic timestamps exist
    is_vfr = False
    eff_fps = fps if (math.isfinite(fps) and 0.1 <= fps <= 240.0) else 0.0
    if len(pos_ms_list) >= 3:
        deltas = [pos_ms_list[i + 1] - pos_ms_list[i] for i in range(len(pos_ms_list) - 1)]
        pos_deltas = [d for d in deltas if d > 0.5]
        if len(pos_deltas) >= 2:
            mean_d = sum(pos_deltas) / len(pos_deltas)
            max_dev = max(abs(d - mean_d) for d in pos_deltas)
            if mean_d > 0 and (max_dev / mean_d) > 0.18:
                is_vfr = True
            if eff_fps <= 0.0 and mean_d > 0.0:
                eff_fps = round(1000.0 / mean_d, 4)

    if eff_fps <= 0.0 or not math.isfinite(eff_fps):
        raise ValueError(
            f"Invalid or missing video FPS ({fps!r}) in {abs_path!r}; "
            "cannot perform deterministic timestamped evaluation without valid FPS metadata."
        )

    if first_valid_frame is None:
        if decode_attempted or coded_w <= 0 or coded_h <= 0:
            raise ValueError(
                f"Video contains no decodable frames (corrupted or unsupported codec {codec!r}) in {abs_path!r}"
            )
        disp_w, disp_h = (coded_h, coded_w) if rotation_degrees in (90, 270) else (coded_w, coded_h)
    else:
        disp_h, disp_w = first_valid_frame.shape[:2]

    if disp_w <= 0 or disp_h <= 0:
        raise ValueError(f"Invalid decoded video dimensions ({disp_w}x{disp_h}) in {abs_path!r}")

    final_total = total_frames if total_frames > 0 else max(len(pos_ms_list), 1)
    duration = final_total / eff_fps if final_total > 0 else 0.0
    if is_vfr and len(pos_ms_list) >= 2 and total_frames > 0 and total_frames <= len(pos_ms_list):
        duration = max(duration, (pos_ms_list[-1] - pos_ms_list[0]) / 1000.0)

    container_map = {
        ".mp4": "MP4",
        ".mov": "MOV",
        ".m4v": "M4V",
        ".avi": "AVI",
        ".mkv": "MKV",
    }

    return VideoProperties(
        path=abs_path,
        sha256=sha256,
        width=disp_w,
        height=disp_h,
        fps=eff_fps,
        total_frames=final_total,
        duration_seconds=duration,
        codec=codec,
        rotation_degrees=rotation_degrees,
        is_vfr=is_vfr,
        container=container_map.get(ext, ext.lstrip(".").upper()),
        effective_fps=eff_fps,
        corrupt_frames_skipped=corrupt_initial,
    )


class VideoReplayer:
    """
    Deterministic frame-by-frame video replay for offline evaluation.

    Parameters
    ----------
    path : str
        Absolute or relative path to an MP4 or AVI video file.
    sample_every_n_frames : int
        Sample one frame every N frames (1 = every frame, 2 = every other, etc.).
        Must be >= 1.
    output_size : Optional[Tuple[int, int]]
        If set, resize decoded frames to (width, height) before yielding.
        None keeps original resolution.
    expected_sha256 : Optional[str]
        When provided, verify file SHA-256 matches before replaying.
        Raises ValueError on mismatch (protects against accidental file substitution).
    """

    def __init__(
        self,
        path: str,
        sample_every_n_frames: int = 1,
        output_size: Optional[Tuple[int, int]] = None,
        expected_sha256: Optional[str] = None,
    ):
        if sample_every_n_frames < 1:
            raise ValueError(f"sample_every_n_frames must be >= 1, got {sample_every_n_frames}")

        self.properties = probe_video(path)
        self.sample_every_n_frames = sample_every_n_frames
        self.output_size = output_size

        if expected_sha256 is not None:
            expected = expected_sha256.upper().strip()
            actual = self.properties.sha256
            if actual != expected:
                raise ValueError(
                    f"Video SHA-256 mismatch for {path!r}: "
                    f"expected {expected!r}, got {actual!r}"
                )

    @property
    def sampled_frame_count(self) -> int:
        """Number of frames that will be yielded during replay."""
        total = self.properties.total_frames
        n = self.sample_every_n_frames
        return (total + n - 1) // n

    def replay(self) -> Generator[ReplayFrame, None, None]:
        """
        Yield decoded frames deterministically.
        Each call to replay() produces identical frames and timestamps
        for identical (path, sample_every_n_frames, output_size) parameters.
        """
        cap = cv2.VideoCapture(self.properties.path)
        if not cap.isOpened():
            raise ValueError(f"Cannot open video for replay: {self.properties.path!r}")

        fps = self.properties.fps if self.properties.fps > 0 else 25.0
        coded_w = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
        coded_h = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
        ori_meta = float(cap.get(cv2.CAP_PROP_ORIENTATION_META))
        auto_oriented = bool(cap.get(cv2.CAP_PROP_ORIENTATION_AUTO) >= 0.5)
        rotation_degrees = self.properties.rotation_degrees
        orig_w = self.properties.width
        orig_h = self.properties.height
        frame_index = 0
        sampled_index = 0
        consecutive_bad = 0
        last_ts_sec = -1.0

        use_fast_grab = (
            self.sample_every_n_frames > 1
            and not self.properties.is_vfr
            and callable(getattr(cap, "grab", None))
            and callable(getattr(cap, "retrieve", None))
        )

        try:
            while True:
                is_sampled_frame = (frame_index % self.sample_every_n_frames == 0)
                if use_fast_grab and not is_sampled_frame:
                    grabbed = cap.grab()
                    if not grabbed:
                        consecutive_bad += 1
                        if self.properties.total_frames > 0 and (frame_index + 1) < self.properties.total_frames and consecutive_bad <= 5:
                            frame_index += 1
                            continue
                        break
                    consecutive_bad = 0
                    last_ts_sec = max(last_ts_sec, frame_index / fps)
                    frame_index += 1
                    continue

                if use_fast_grab:
                    grabbed = cap.grab()
                    ok, raw_frame = cap.retrieve() if grabbed else (False, None)
                else:
                    ok, raw_frame = cap.read()

                if not ok or raw_frame is None or getattr(raw_frame, "size", 0) == 0:
                    consecutive_bad += 1
                    # Skip isolated corrupted mid-stream frames within EOF window, break cleanly on EOF
                    if self.properties.total_frames > 0 and (frame_index + 1) < self.properties.total_frames and consecutive_bad <= 5:
                        frame_index += 1
                        continue
                    break
                consecutive_bad = 0

                pos_ms = float(cap.get(cv2.CAP_PROP_POS_MSEC))
                if self.properties.is_vfr and math.isfinite(pos_ms) and pos_ms >= 0.0:
                    ts_sec = pos_ms / 1000.0
                    if ts_sec <= last_ts_sec:
                        ts_sec = frame_index / fps
                else:
                    ts_sec = frame_index / fps
                last_ts_sec = max(last_ts_sec, ts_sec)

                if is_sampled_frame:
                    frame = _apply_rotation_if_needed(
                        raw_frame,
                        rotation_degrees=rotation_degrees,
                        coded_w=coded_w,
                        coded_h=coded_h,
                        auto_oriented=auto_oriented,
                        cv_ori_meta=ori_meta,
                    )
                    out_frame = frame
                    actual_w, actual_h = frame.shape[1], frame.shape[0]

                    if self.output_size is not None:
                        tgt_w, tgt_h = self.output_size
                        if tgt_w > 0 and tgt_h > 0:
                            out_frame = cv2.resize(frame, (tgt_w, tgt_h), interpolation=cv2.INTER_LINEAR)
                            actual_w, actual_h = tgt_w, tgt_h

                    yield ReplayFrame(
                        frame_index=frame_index,
                        sampled_index=sampled_index,
                        timestamp_seconds=round(ts_sec, 6),
                        timestamp_ms=round(ts_sec * 1000.0, 3),
                        frame=out_frame,
                        original_size=(orig_w, orig_h),
                        output_size=(actual_w, actual_h),
                    )
                    sampled_index += 1

                frame_index += 1
        finally:
            cap.release()

    def replay_frames(self) -> List[ReplayFrame]:
        """Collect all sampled frames into a list (loads entire video into memory)."""
        return list(self.replay())


class SyntheticVideoReplayer:
    """
    Deterministic synthetic video replayer using NumPy-generated frames.
    Used when no real video footage is available.
    Produces controlled BGR uint8 frames with deterministic per-frame patterns.

    Parameters
    ----------
    total_frames : int
    fps : float
    width : int
    height : int
    sample_every_n_frames : int
    """

    def __init__(
        self,
        total_frames: int = 90,
        fps: float = 10.0,
        width: int = 640,
        height: int = 480,
        sample_every_n_frames: int = 1,
    ):
        if total_frames <= 0:
            raise ValueError(f"total_frames must be > 0, got {total_frames}")
        if not math.isfinite(fps) or fps <= 0:
            raise ValueError(f"fps must be positive finite number, got {fps}")
        if width <= 0 or height <= 0:
            raise ValueError(f"width and height must be > 0, got {width}x{height}")
        if sample_every_n_frames < 1:
            raise ValueError(f"sample_every_n_frames must be >= 1, got {sample_every_n_frames}")

        self.total_frames = total_frames
        self.fps = fps
        self.width = width
        self.height = height
        self.sample_every_n_frames = sample_every_n_frames

        # Build a fake sha256 from parameters for manifest consistency
        param_str = f"synthetic:{total_frames}:{fps}:{width}:{height}"
        self.sha256 = hashlib.sha256(param_str.encode()).hexdigest().upper()

    @property
    def sampled_frame_count(self) -> int:
        return (self.total_frames + self.sample_every_n_frames - 1) // self.sample_every_n_frames

    def _make_frame(self, frame_index: int) -> np.ndarray:
        """
        Generate a deterministic synthetic BGR frame.
        Odd-indexed frames have a coloured rectangle to simulate vehicle presence.
        """
        rng = np.random.default_rng(seed=frame_index)
        frame = np.full((self.height, self.width, 3), 60, dtype=np.uint8)
        # Stable lane markings
        cv2.rectangle(frame, (0, self.height // 2), (self.width, self.height // 2 + 4), (200, 200, 200), -1)
        # Deterministic "vehicle" rectangle present on frames where frame_index // 10 is odd
        if (frame_index // 10) % 2 == 1:
            vx = int(self.width * 0.3)
            vy = int(self.height * 0.25)
            vw = int(self.width * 0.2)
            vh = int(self.height * 0.3)
            # Vehicle body color varies deterministically
            color = tuple(int(c) for c in rng.integers(100, 220, size=3).tolist())
            cv2.rectangle(frame, (vx, vy), (vx + vw, vy + vh), color, -1)
        return frame

    def replay(self) -> Generator[ReplayFrame, None, None]:
        sampled_index = 0
        for frame_index in range(self.total_frames):
            if frame_index % self.sample_every_n_frames == 0:
                ts_sec = frame_index / self.fps
                frame = self._make_frame(frame_index)
                yield ReplayFrame(
                    frame_index=frame_index,
                    sampled_index=sampled_index,
                    timestamp_seconds=round(ts_sec, 6),
                    timestamp_ms=round(ts_sec * 1000.0, 3),
                    frame=frame,
                    original_size=(self.width, self.height),
                    output_size=(self.width, self.height),
                )
                sampled_index += 1

    def replay_frames(self) -> List[ReplayFrame]:
        return list(self.replay())
