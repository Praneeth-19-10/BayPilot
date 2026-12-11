import math
from datetime import datetime, timezone
from typing import Any, Optional, Tuple

from fastapi import HTTPException, status
from sqlalchemy.orm import Session

from backend.app.core.config import settings
from backend.app.models.entities import (
    Camera,
    CameraSlotMapping,
    CameraStatus,
    Floor,
    Mall,
    ParkingSlot,
    PhysicalStatus,
)

SUPPORTED_AI_OCCUPANCY_STATES = frozenset({
    PhysicalStatus.AVAILABLE.value,
    PhysicalStatus.OCCUPIED.value,
    PhysicalStatus.UNKNOWN.value,
})


def _reject(status_code: int, reason: str, message: str, **extra: Any) -> HTTPException:
    detail: dict[str, Any] = {
        "status": "rejected",
        "reason": reason,
        "message": message,
    }
    detail.update(extra)
    return HTTPException(status_code=status_code, detail=detail)


def validate_frame_timestamp(frame_timestamp: Optional[datetime], now: datetime) -> datetime:
    """Validate frame timestamp presence, timezone awareness, freshness, and future skew."""
    if frame_timestamp is None:
        raise _reject(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "MISSING_TIMESTAMP",
            "frame_timestamp is required for occupancy events",
        )

    if frame_timestamp.tzinfo is None:
        raise _reject(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "NAIVE_TIMESTAMP",
            "frame_timestamp must be timezone-aware (UTC format recommended)",
        )

    ts_utc = frame_timestamp.astimezone(timezone.utc)
    age_seconds = (now - ts_utc).total_seconds()

    if age_seconds > settings.AI_EVENT_MAX_AGE_SECONDS:
        raise _reject(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "STALE_TIMESTAMP",
            f"Frame timestamp is {age_seconds:.2f}s old, exceeding maximum permitted age of {settings.AI_EVENT_MAX_AGE_SECONDS}s",
            age_seconds=round(age_seconds, 2),
            max_age_seconds=settings.AI_EVENT_MAX_AGE_SECONDS,
        )

    if age_seconds < -settings.AI_EVENT_FUTURE_TOLERANCE_SECONDS:
        raise _reject(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "FUTURE_TIMESTAMP",
            f"Frame timestamp is {-age_seconds:.2f}s in the future, exceeding tolerance of {settings.AI_EVENT_FUTURE_TOLERANCE_SECONDS}s",
            skew_seconds=round(-age_seconds, 2),
            future_tolerance_seconds=settings.AI_EVENT_FUTURE_TOLERANCE_SECONDS,
        )

    return ts_utc


def validate_confidence(confidence: Any) -> float:
    """Ensure confidence is numeric (not bool), finite, and within [0.0, 1.0]."""
    if isinstance(confidence, bool) or not isinstance(confidence, (int, float)):
        raise _reject(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "INVALID_CONFIDENCE",
            "Confidence must be a finite numeric value between 0.0 and 1.0",
        )
    val = float(confidence)
    if not math.isfinite(val) or val < 0.0 or val > 1.0:
        raise _reject(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "INVALID_CONFIDENCE",
            "Confidence must be finite and within [0.0, 1.0]",
        )
    return val


def validate_occupancy_state(occupancy_state: Any) -> str:
    """Accept only explicit camera occupancy states (AVAILABLE, OCCUPIED, UNKNOWN)."""
    if not isinstance(occupancy_state, str):
        raise _reject(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "INVALID_OCCUPANCY_STATE",
            "occupancy_state must be one of AVAILABLE, OCCUPIED, UNKNOWN",
        )
    normalized = occupancy_state.strip().upper()
    if normalized not in SUPPORTED_AI_OCCUPANCY_STATES:
        raise _reject(
            status.HTTP_422_UNPROCESSABLE_ENTITY,
            "INVALID_OCCUPANCY_STATE",
            f"Unsupported occupancy_state '{occupancy_state}'. Supported states: AVAILABLE, OCCUPIED, UNKNOWN",
        )
    return normalized


def resolve_and_authorize_camera_slot(
    db: Session,
    *,
    camera_code: str,
    slot_code: str,
    specified_mall_id: Optional[int] = None,
    specified_floor_id: Optional[int] = None,
) -> Tuple[Camera, Floor, Mall, ParkingSlot, CameraSlotMapping]:
    """
    Validate camera registration/eligibility, facility/floor ownership, active flags,
    and database-backed CameraSlotMapping without relying on global slot_code uniqueness.
    """
    cam_code = camera_code.strip()
    target_slot_code = slot_code.strip()

    camera = db.query(Camera).filter(Camera.camera_code == cam_code).first()
    if not camera:
        raise _reject(
            status.HTTP_404_NOT_FOUND,
            "UNKNOWN_CAMERA",
            f"Camera '{cam_code}' is not registered",
        )

    if (camera.status or "").strip().upper() != CameraStatus.ONLINE.value:
        raise _reject(
            status.HTTP_403_FORBIDDEN,
            "INACTIVE_CAMERA",
            f"Camera '{cam_code}' is {camera.status} and not eligible to ingest occupancy events",
        )

    floor = db.query(Floor).filter(Floor.id == camera.floor_id).first()
    mall = db.query(Mall).filter(Mall.id == camera.mall_id).first()
    if not floor or not mall or floor.mall_id != mall.id or camera.mall_id != mall.id or camera.floor_id != floor.id:
        raise _reject(
            status.HTTP_403_FORBIDDEN,
            "CAMERA_FACILITY_MISMATCH",
            f"Camera '{cam_code}' has inconsistent mall/floor ownership configuration",
        )

    if not mall.is_active or not floor.is_active:
        raise _reject(
            status.HTTP_403_FORBIDDEN,
            "INACTIVE_FACILITY_OR_FLOOR",
            f"Facility or floor for camera '{cam_code}' is inactive",
        )

    if specified_mall_id is not None and camera.mall_id != specified_mall_id:
        raise _reject(
            status.HTTP_403_FORBIDDEN,
            "CAMERA_MALL_MISMATCH",
            f"Camera '{cam_code}' belongs to mall {camera.mall_id}, not mall {specified_mall_id}",
        )

    if specified_floor_id is not None and camera.floor_id != specified_floor_id:
        raise _reject(
            status.HTTP_403_FORBIDDEN,
            "CAMERA_FLOOR_MISMATCH",
            f"Camera '{cam_code}' belongs to floor {camera.floor_id}, not floor {specified_floor_id}",
        )

    # Resolve target slot strictly through verified CameraSlotMapping for this camera
    mapped_pairs = (
        db.query(CameraSlotMapping, ParkingSlot)
        .join(ParkingSlot, CameraSlotMapping.slot_id == ParkingSlot.id)
        .filter(
            CameraSlotMapping.camera_id == camera.id,
            ParkingSlot.slot_code == target_slot_code,
        )
        .all()
    )

    if not mapped_pairs:
        same_floor_unmapped = (
            db.query(ParkingSlot)
            .filter(
                ParkingSlot.floor_id == camera.floor_id,
                ParkingSlot.slot_code == target_slot_code,
            )
            .first()
        )
        if same_floor_unmapped:
            raise _reject(
                status.HTTP_403_FORBIDDEN,
                "UNMAPPED_SLOT",
                f"Slot '{target_slot_code}' on floor {camera.floor_id} is not mapped to camera '{cam_code}'",
            )

        other_slot = (
            db.query(ParkingSlot, Floor)
            .join(Floor, ParkingSlot.floor_id == Floor.id)
            .filter(ParkingSlot.slot_code == target_slot_code)
            .first()
        )
        if other_slot:
            candidate_slot, candidate_floor = other_slot
            if candidate_floor.mall_id != camera.mall_id:
                raise _reject(
                    status.HTTP_403_FORBIDDEN,
                    "SLOT_MALL_MISMATCH",
                    f"Slot '{target_slot_code}' does not belong to camera '{cam_code}' mall {camera.mall_id}",
                )
            raise _reject(
                status.HTTP_403_FORBIDDEN,
                "SLOT_FLOOR_MISMATCH",
                f"Slot '{target_slot_code}' belongs to floor {candidate_slot.floor_id}, not camera floor {camera.floor_id}",
            )

        raise _reject(
            status.HTTP_404_NOT_FOUND,
            "SLOT_NOT_FOUND",
            f"Slot '{target_slot_code}' not found for camera '{cam_code}'",
        )

    # Prefer exact camera floor match if multiple corrupted mappings ever shared a code
    on_floor_pairs = [(m, s) for (m, s) in mapped_pairs if s.floor_id == camera.floor_id]
    mapping, slot = on_floor_pairs[0] if on_floor_pairs else mapped_pairs[0]

    slot_floor = db.query(Floor).filter(Floor.id == slot.floor_id).first()
    if not slot_floor or slot_floor.mall_id != camera.mall_id:
        raise _reject(
            status.HTTP_403_FORBIDDEN,
            "SLOT_MALL_MISMATCH",
            f"Mapped slot '{slot.slot_code}' belongs to another mall",
        )

    if slot.floor_id != camera.floor_id:
        raise _reject(
            status.HTTP_403_FORBIDDEN,
            "SLOT_FLOOR_MISMATCH",
            f"Mapped slot '{slot.slot_code}' belongs to floor {slot.floor_id}, not camera floor {camera.floor_id}",
        )

    if not slot.is_active:
        raise _reject(
            status.HTTP_403_FORBIDDEN,
            "INACTIVE_SLOT",
            f"Slot '{slot.slot_code}' is inactive and cannot receive AI occupancy updates",
        )

    return camera, floor, mall, slot, mapping
