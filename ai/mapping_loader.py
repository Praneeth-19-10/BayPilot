import json
import logging
import os
import sqlite3
from dataclasses import dataclass, field
from typing import Any, Callable, Dict, List, Optional, Tuple

from sqlalchemy import create_engine
from sqlalchemy.orm import Session, sessionmaker

from ai.polygon_matcher import validate_polygon_coordinates
from backend.app.core.config import settings
from backend.app.models.entities import Camera, CameraSlotMapping, Floor, Mall, ParkingSlot

logger = logging.getLogger("parksmart.ai_mapping_loader")

MAPPING_STATUS_LOADED = "LOADED"
MAPPING_STATUS_NO_MAPPINGS = "NO_CAMERA_MAPPINGS"
MAPPING_STATUS_INVALID = "INVALID_MAPPINGS"
MAPPING_STATUS_CAMERA_NOT_FOUND = "CAMERA_NOT_FOUND"
MAPPING_STATUS_FACILITY_MISMATCH = "CAMERA_FACILITY_MISMATCH"
MAPPING_STATUS_LOAD_ERROR = "MAPPING_LOAD_ERROR"


@dataclass
class RejectedMappingRecord:
    mapping_id: Optional[int]
    camera_id: Optional[int]
    slot_id: Optional[int]
    slot_code: Optional[str]
    reason: str
    same_camera_valid_slot: bool = False


@dataclass
class MappingLoadResult:
    valid: bool
    status: str
    camera_id: Optional[int] = None
    camera_code: Optional[str] = None
    mall_id: Optional[int] = None
    floor_id: Optional[int] = None
    confidence_threshold: Optional[float] = None
    mappings: List[Dict[str, Any]] = field(default_factory=list)
    rejected_mappings: List[RejectedMappingRecord] = field(default_factory=list)
    reason: Optional[str] = None


def _default_readonly_session() -> Session:
    """
    Create a read-only database session using configured DATABASE_URL.
    Avoids write-mode SQLite pragmas when reading local sqlite databases.
    """
    db_url = settings.DATABASE_URL
    if db_url.startswith("sqlite:///"):
        raw_path = db_url[len("sqlite:///"):]
        abs_path = os.path.abspath(raw_path).replace("\\", "/")
        engine = create_engine(
            "sqlite://",
            creator=lambda: sqlite3.connect(f"file:{abs_path}?mode=ro", uri=True),
            connect_args={"check_same_thread": False},
        )
        LocalSession = sessionmaker(autocommit=False, autoflush=False, bind=engine)
        sess = LocalSession()
        sess._readonly_engine = engine  # type: ignore[attr-defined]
        return sess

    from backend.app.database.session import SessionLocal

    return SessionLocal()


def _close_session_cleanly(sess: Session) -> None:
    try:
        sess.close()
    finally:
        engine = getattr(sess, "_readonly_engine", None)
        if engine is not None:
            engine.dispose()


def _parse_polygon_json(raw_value: Any) -> Tuple[bool, Any, Optional[str]]:
    if isinstance(raw_value, list):
        return True, raw_value, None
    if not isinstance(raw_value, str) or not raw_value.strip():
        return False, None, "INVALID_POLYGON_JSON"
    try:
        parsed = json.loads(raw_value)
    except Exception:
        return False, None, "INVALID_POLYGON_JSON"
    if not isinstance(parsed, list):
        return False, None, "INVALID_POLYGON_JSON"
    return True, parsed, None


def load_validated_camera_mappings(
    camera_code: str,
    *,
    db_session: Optional[Session] = None,
    db_session_factory: Optional[Callable[[], Session]] = None,
    expected_mall_id: Optional[int] = None,
    expected_floor_id: Optional[int] = None,
    frame_shape: Optional[Tuple[int, ...]] = None,
    expected_frame_size: Optional[Tuple[int, int]] = None,
    allow_proportional_frame_scaling: bool = True,
) -> MappingLoadResult:
    """
    Resolve configured camera identity from database and validate all associated slot mappings,
    facility/floor boundaries, active states, duplicate protections, and polygon geometry.
    Never substitutes synthetic demo mappings or silently repairs invalid records.
    """
    cleaned_code = (camera_code or "").strip()
    if not cleaned_code:
        return MappingLoadResult(
            valid=False,
            status=MAPPING_STATUS_CAMERA_NOT_FOUND,
            reason="EMPTY_CAMERA_CODE",
        )

    owns_session = False
    sess = db_session
    if sess is None:
        owns_session = True
        try:
            sess = db_session_factory() if db_session_factory is not None else _default_readonly_session()
        except Exception as exc:
            logger.error("Failed to open database session for camera mapping load: %s", exc)
            return MappingLoadResult(
                valid=False,
                status=MAPPING_STATUS_LOAD_ERROR,
                camera_code=cleaned_code,
                reason=f"DB_SESSION_ERROR: {exc}",
            )

    try:
        camera = sess.query(Camera).filter(Camera.camera_code == cleaned_code).first()
        if not camera:
            return MappingLoadResult(
                valid=False,
                status=MAPPING_STATUS_CAMERA_NOT_FOUND,
                camera_code=cleaned_code,
                reason=f"Camera '{cleaned_code}' is not registered in database",
            )

        mall = sess.query(Mall).filter(Mall.id == camera.mall_id).first()
        floor = sess.query(Floor).filter(Floor.id == camera.floor_id).first()
        if not mall or not floor or floor.mall_id != mall.id or camera.mall_id != mall.id:
            return MappingLoadResult(
                valid=False,
                status=MAPPING_STATUS_FACILITY_MISMATCH,
                camera_id=camera.id,
                camera_code=camera.camera_code,
                mall_id=camera.mall_id,
                floor_id=camera.floor_id,
                reason="Camera mall/floor ownership is inconsistent",
            )

        if not mall.is_active or not floor.is_active:
            return MappingLoadResult(
                valid=False,
                status=MAPPING_STATUS_FACILITY_MISMATCH,
                camera_id=camera.id,
                camera_code=camera.camera_code,
                mall_id=camera.mall_id,
                floor_id=camera.floor_id,
                reason="Facility or floor for camera is inactive",
            )

        if expected_mall_id is not None and camera.mall_id != expected_mall_id:
            return MappingLoadResult(
                valid=False,
                status=MAPPING_STATUS_FACILITY_MISMATCH,
                camera_id=camera.id,
                camera_code=camera.camera_code,
                mall_id=camera.mall_id,
                floor_id=camera.floor_id,
                reason=f"CAMERA_MALL_MISMATCH: expected {expected_mall_id}, got {camera.mall_id}",
            )

        if expected_floor_id is not None and camera.floor_id != expected_floor_id:
            return MappingLoadResult(
                valid=False,
                status=MAPPING_STATUS_FACILITY_MISMATCH,
                camera_id=camera.id,
                camera_code=camera.camera_code,
                mall_id=camera.mall_id,
                floor_id=camera.floor_id,
                reason=f"CAMERA_FLOOR_MISMATCH: expected {expected_floor_id}, got {camera.floor_id}",
            )

        raw_mappings = (
            sess.query(CameraSlotMapping)
            .filter(CameraSlotMapping.camera_id == camera.id)
            .order_by(CameraSlotMapping.id.asc())
            .all()
        )
        if not raw_mappings:
            return MappingLoadResult(
                valid=False,
                status=MAPPING_STATUS_NO_MAPPINGS,
                camera_id=camera.id,
                camera_code=camera.camera_code,
                mall_id=camera.mall_id,
                floor_id=camera.floor_id,
                confidence_threshold=camera.confidence_threshold,
                reason=f"Camera '{camera.camera_code}' has zero configured CameraSlotMapping rows",
            )

        rejected: List[RejectedMappingRecord] = []
        candidates_by_slot_key: List[Dict[str, Any]] = []
        slot_id_counts: Dict[int, int] = {}
        slot_code_counts: Dict[str, int] = {}

        for m in raw_mappings:
            if m.camera_id != camera.id:
                rejected.append(
                    RejectedMappingRecord(m.id, m.camera_id, m.slot_id, None, "CAMERA_ID_MISMATCH")
                )
                continue

            slot = sess.query(ParkingSlot).filter(ParkingSlot.id == m.slot_id).first()
            if not slot:
                rejected.append(
                    RejectedMappingRecord(m.id, m.camera_id, m.slot_id, None, "SLOT_NOT_FOUND")
                )
                continue

            slot_floor = sess.query(Floor).filter(Floor.id == slot.floor_id).first()
            if not slot_floor or slot_floor.mall_id != camera.mall_id:
                rejected.append(
                    RejectedMappingRecord(m.id, m.camera_id, slot.id, slot.slot_code, "SLOT_MALL_MISMATCH")
                )
                continue

            if slot.floor_id != camera.floor_id:
                rejected.append(
                    RejectedMappingRecord(m.id, m.camera_id, slot.id, slot.slot_code, "SLOT_FLOOR_MISMATCH")
                )
                continue

            if not slot.is_active:
                rejected.append(
                    RejectedMappingRecord(m.id, m.camera_id, slot.id, slot.slot_code, "INACTIVE_SLOT")
                )
                continue

            slot_id_counts[slot.id] = slot_id_counts.get(slot.id, 0) + 1
            norm_code = slot.slot_code.strip().upper()
            slot_code_counts[norm_code] = slot_code_counts.get(norm_code, 0) + 1

            json_ok, raw_poly, json_reason = _parse_polygon_json(m.polygon_coordinates)
            if not json_ok:
                rejected.append(
                    RejectedMappingRecord(
                        m.id,
                        m.camera_id,
                        slot.id,
                        slot.slot_code,
                        json_reason or "INVALID_POLYGON_JSON",
                        same_camera_valid_slot=True,
                    )
                )
                continue

            geom_ok, parsed_poly, geom_reason = validate_polygon_coordinates(
                raw_poly,
                frame_shape=frame_shape,
                expected_frame_size=expected_frame_size,
                allow_proportional_frame_scaling=allow_proportional_frame_scaling,
            )
            if not geom_ok or parsed_poly is None:
                rejected.append(
                    RejectedMappingRecord(
                        m.id,
                        m.camera_id,
                        slot.id,
                        slot.slot_code,
                        geom_reason or "INVALID_POLYGON_GEOMETRY",
                        same_camera_valid_slot=True,
                    )
                )
                continue

            candidates_by_slot_key.append({
                "mapping_id": m.id,
                "camera_id": camera.id,
                "camera_code": camera.camera_code,
                "mall_id": camera.mall_id,
                "floor_id": camera.floor_id,
                "slot_id": slot.id,
                "slot_code": slot.slot_code,
                "polygon": parsed_poly,
                "source": "DATABASE",
            })

        # Fail closed on duplicate slot_id or duplicate slot_code mappings on this camera
        valid_mappings: List[Dict[str, Any]] = []
        for item in candidates_by_slot_key:
            sid = item["slot_id"]
            scode_norm = item["slot_code"].strip().upper()
            if slot_id_counts.get(sid, 0) > 1 or slot_code_counts.get(scode_norm, 0) > 1:
                rejected.append(
                    RejectedMappingRecord(
                        item["mapping_id"],
                        item["camera_id"],
                        sid,
                        item["slot_code"],
                        "DUPLICATE_SLOT_MAPPING",
                        same_camera_valid_slot=True,
                    )
                )
                continue
            valid_mappings.append(item)

        if not valid_mappings:
            return MappingLoadResult(
                valid=False,
                status=MAPPING_STATUS_INVALID,
                camera_id=camera.id,
                camera_code=camera.camera_code,
                mall_id=camera.mall_id,
                floor_id=camera.floor_id,
                confidence_threshold=camera.confidence_threshold,
                mappings=[],
                rejected_mappings=rejected,
                reason=rejected[0].reason if rejected else "NO_VALID_MAPPINGS",
            )

        return MappingLoadResult(
            valid=True,
            status=MAPPING_STATUS_LOADED,
            camera_id=camera.id,
            camera_code=camera.camera_code,
            mall_id=camera.mall_id,
            floor_id=camera.floor_id,
            confidence_threshold=camera.confidence_threshold,
            mappings=valid_mappings,
            rejected_mappings=rejected,
            reason=None if not rejected else f"PARTIAL_REJECTIONS:{len(rejected)}",
        )
    except Exception as exc:
        logger.error("Unexpected error loading mappings for camera '%s': %s", cleaned_code, exc)
        return MappingLoadResult(
            valid=False,
            status=MAPPING_STATUS_LOAD_ERROR,
            camera_code=cleaned_code,
            reason=f"DB_QUERY_ERROR: {exc}",
        )
    finally:
        if owns_session and sess is not None:
            _close_session_cleanly(sess)
