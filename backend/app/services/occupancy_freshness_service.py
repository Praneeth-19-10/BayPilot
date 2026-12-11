from datetime import datetime, timedelta, timezone
from typing import Any, Dict, Iterable, List, Optional, Tuple

from sqlalchemy import and_, or_
from sqlalchemy.orm import Session

from backend.app.core.config import settings
from backend.app.models.entities import (
    AuditLog,
    Camera,
    CameraSlotMapping,
    CameraStatus,
    OccupancyLog,
    ParkingSession,
    ParkingSlot,
    PhysicalStatus,
    Reservation,
    ReservationStatus,
    SessionStatus,
    User,
)
def to_utc_naive(dt: Optional[datetime]) -> Optional[datetime]:
    """Normalize any naive (assumed UTC) or tz-aware datetime to naive UTC for SQLite queries/storage."""
    if dt is None:
        return None
    if dt.tzinfo is None:
        return dt
    return dt.astimezone(timezone.utc).replace(tzinfo=None)


def to_utc_aware(dt: Optional[datetime]) -> Optional[datetime]:
    """Attach explicit UTC tzinfo to a naive (UTC) datetime or convert aware datetime to UTC."""
    if dt is None:
        return None
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def _now_utc_naive(now: Optional[datetime] = None) -> datetime:
    return to_utc_naive(now) or datetime.now(timezone.utc).replace(tzinfo=None)


def resolve_system_admin_user_id(db: Session) -> Optional[int]:
    """Resolve a valid admin (or fallback first) user ID for system audit/alert entries."""
    uid = db.query(User.id).filter(User.role == "admin").order_by(User.id.asc()).scalar()
    if uid is not None:
        return int(uid)
    uid = db.query(User.id).order_by(User.id.asc()).scalar()
    return int(uid) if uid is not None else None


def slot_has_active_protection(db: Session, slot_id: int, now_naive: datetime) -> bool:
    """
    Returns True if the bay has an ACTIVE parking session or an active
    CONFIRMED / CHECKED_IN / unexpired PENDING_PAYMENT reservation that must be preserved.
    """
    has_active_sess = (
        db.query(ParkingSession.id)
        .filter(
            ParkingSession.slot_id == slot_id,
            ParkingSession.status == SessionStatus.ACTIVE.value,
        )
        .first()
    )
    if has_active_sess:
        return True

    hold_cutoff = now_naive - timedelta(minutes=settings.RESERVATION_PAYMENT_WINDOW_MINUTES)
    has_active_res = (
        db.query(Reservation.id)
        .filter(
            Reservation.slot_id == slot_id,
            or_(
                Reservation.status == ReservationStatus.CHECKED_IN.value,
                and_(
                    Reservation.status == ReservationStatus.CONFIRMED.value,
                    Reservation.end_time > now_naive,
                ),
                and_(
                    Reservation.status.in_(["PENDING_PAYMENT", ReservationStatus.PENDING.value]),
                    Reservation.created_at >= hold_cutoff,
                    Reservation.end_time > now_naive,
                ),
            ),
        )
        .first()
    )
    return has_active_res is not None


def _is_camera_live_and_fresh(camera: Camera, hb_cutoff: datetime) -> bool:
    if (camera.status or "").strip().upper() != CameraStatus.ONLINE.value:
        return False
    if camera.last_heartbeat is None:
        return True
    return to_utc_naive(camera.last_heartbeat) >= hb_cutoff


def _batch_latest_logs_by_slot(db: Session, slot_ids: List[int]) -> Dict[int, OccupancyLog]:
    if not slot_ids:
        return {}
    logs = (
        db.query(OccupancyLog)
        .filter(OccupancyLog.slot_id.in_(slot_ids))
        .order_by(OccupancyLog.triggered_at.desc(), OccupancyLog.id.desc())
        .all()
    )
    latest: Dict[int, OccupancyLog] = {}
    for row in logs:
        if row.slot_id not in latest:
            latest[row.slot_id] = row
    return latest


def _batch_cameras_by_slot(db: Session, slot_ids: List[int]) -> Dict[int, List[Camera]]:
    if not slot_ids:
        return {}
    rows = (
        db.query(CameraSlotMapping.slot_id, Camera)
        .join(Camera, CameraSlotMapping.camera_id == Camera.id)
        .filter(CameraSlotMapping.slot_id.in_(slot_ids))
        .all()
    )
    by_slot: Dict[int, List[Camera]] = {}
    for sid, cam in rows:
        by_slot.setdefault(sid, []).append(cam)
    return by_slot


def _batch_active_occupied_slot_ids(db: Session, slot_ids: List[int]) -> set[int]:
    """Slots with an ACTIVE session or CHECKED_IN reservation are verified occupied by check-in."""
    if not slot_ids:
        return set()
    active_sess = {
        row[0]
        for row in db.query(ParkingSession.slot_id)
        .filter(
            ParkingSession.slot_id.in_(slot_ids),
            ParkingSession.status == SessionStatus.ACTIVE.value,
        )
        .all()
    }
    checked_in = {
        row[0]
        for row in db.query(Reservation.slot_id)
        .filter(
            Reservation.slot_id.in_(slot_ids),
            Reservation.status == ReservationStatus.CHECKED_IN.value,
        )
        .all()
    }
    return active_sess | checked_in


def compute_effective_slot_states(
    db: Session,
    slots: Iterable[ParkingSlot],
    now: Optional[datetime] = None,
) -> Dict[int, Dict[str, Any]]:
    """
    Compute authoritative occupancy freshness and effective physical status per slot
    without mutating read-path transactions.

    Rules:
    - MAINTENANCE (or is_maintenance) never expires into UNKNOWN.
    - Active sessions / CHECKED_IN reservations remain OCCUPIED until checkout.
    - MANUAL_OVERRIDE stays trusted only for MANUAL_VERIFICATION_FRESHNESS_SECONDS
      unless superseded by a newer AI_YOLO observation.
    - Camera-mapped slots without a still-fresh MANUAL_OVERRIDE require at least one
      ONLINE camera with a fresh heartbeat (<= CAMERA_HEARTBEAT_TIMEOUT_SECONDS);
      otherwise effective status falls back cleanly to UNKNOWN (never assuming AVAILABLE).
    - Unmapped synthetic/legacy slots without MANUAL_OVERRIDE logs retain their stored status.
    """
    slot_list = list(slots)
    if not slot_list:
        return {}

    now_naive = _now_utc_naive(now)
    hb_cutoff = now_naive - timedelta(seconds=settings.CAMERA_HEARTBEAT_TIMEOUT_SECONDS)
    manual_ttl = timedelta(seconds=settings.MANUAL_VERIFICATION_FRESHNESS_SECONDS)

    slot_ids = [s.id for s in slot_list]
    latest_logs = _batch_latest_logs_by_slot(db, slot_ids)
    cameras_by_slot = _batch_cameras_by_slot(db, slot_ids)
    checked_in_slot_ids = _batch_active_occupied_slot_ids(db, slot_ids)

    states: Dict[int, Dict[str, Any]] = {}
    for slot in slot_list:
        raw_status = (slot.physical_status or PhysicalStatus.UNKNOWN.value).strip().upper()
        is_maint = raw_status == PhysicalStatus.MAINTENANCE.value or bool(getattr(slot, "is_maintenance", False))
        latest_log = latest_logs.get(slot.id)
        mapped_cams = cameras_by_slot.get(slot.id, [])
        has_live_camera = any(_is_camera_live_and_fresh(cam, hb_cutoff) for cam in mapped_cams)

        if is_maint:
            states[slot.id] = {
                "effective_physical_status": PhysicalStatus.MAINTENANCE.value,
                "verification_source": "ADMIN_MAINTENANCE",
                "verified_at": to_utc_aware(slot.last_status_change),
                "verification_expires_at": None,
                "is_verification_expired": False,
                "expiry_reason": None,
            }
            continue

        if slot.id in checked_in_slot_ids:
            states[slot.id] = {
                "effective_physical_status": raw_status,
                "verification_source": "ACTIVE_SESSION",
                "verified_at": to_utc_aware(slot.last_status_change),
                "verification_expires_at": None,
                "is_verification_expired": False,
                "expiry_reason": None,
            }
            continue

        if raw_status == PhysicalStatus.UNKNOWN.value:
            states[slot.id] = {
                "effective_physical_status": PhysicalStatus.UNKNOWN.value,
                "verification_source": latest_log.detection_source if latest_log else "UNKNOWN",
                "verified_at": to_utc_aware(latest_log.triggered_at if latest_log else slot.last_status_change),
                "verification_expires_at": None,
                "is_verification_expired": False,
                "expiry_reason": None,
            }
            continue

        log_source = (latest_log.detection_source or "").strip().upper() if latest_log else ""

        if log_source == "MANUAL_OVERRIDE" and mapped_cams:
            verified_at = to_utc_naive(latest_log.triggered_at) or to_utc_naive(slot.last_status_change) or now_naive
            expires_at = verified_at + manual_ttl
            if now_naive >= expires_at and not has_live_camera:
                states[slot.id] = {
                    "effective_physical_status": PhysicalStatus.UNKNOWN.value,
                    "verification_source": "MANUAL_OVERRIDE",
                    "verified_at": to_utc_aware(verified_at),
                    "verification_expires_at": to_utc_aware(expires_at),
                    "is_verification_expired": True,
                    "expiry_reason": "MANUAL_VERIFICATION_EXPIRED",
                }
            else:
                states[slot.id] = {
                    "effective_physical_status": raw_status,
                    "verification_source": "MANUAL_OVERRIDE",
                    "verified_at": to_utc_aware(verified_at),
                    "verification_expires_at": to_utc_aware(expires_at),
                    "is_verification_expired": False,
                    "expiry_reason": None,
                }
            continue

        # Legacy un-logged RESERVED value must never act as bookable/trusted
        if raw_status not in {
            PhysicalStatus.AVAILABLE.value,
            PhysicalStatus.OCCUPIED.value,
            PhysicalStatus.UNKNOWN.value,
            PhysicalStatus.MAINTENANCE.value,
        }:
            states[slot.id] = {
                "effective_physical_status": PhysicalStatus.UNKNOWN.value,
                "verification_source": log_source or "SYSTEM",
                "verified_at": to_utc_aware(slot.last_status_change),
                "verification_expires_at": None,
                "is_verification_expired": True,
                "expiry_reason": "UNSUPPORTED_PHYSICAL_STATUS",
            }
            continue

        # Camera-monitored slot without an active MANUAL_OVERRIDE requires a live fresh camera
        if mapped_cams and not has_live_camera:
            reason = (
                "CAMERA_OFFLINE"
                if all((c.status or "").strip().upper() != CameraStatus.ONLINE.value for c in mapped_cams)
                else "CAMERA_HEARTBEAT_TIMEOUT"
            )
            states[slot.id] = {
                "effective_physical_status": PhysicalStatus.UNKNOWN.value,
                "verification_source": log_source or "CAMERA_UNAVAILABLE",
                "verified_at": to_utc_aware(latest_log.triggered_at if latest_log else slot.last_status_change),
                "verification_expires_at": None,
                "is_verification_expired": True,
                "expiry_reason": reason,
            }
            continue

        states[slot.id] = {
            "effective_physical_status": raw_status,
            "verification_source": log_source or ("AI_YOLO" if mapped_cams else "SYSTEM"),
            "verified_at": to_utc_aware(latest_log.triggered_at if latest_log else slot.last_status_change),
            "verification_expires_at": None,
            "is_verification_expired": False,
            "expiry_reason": None,
        }

    return states


def persist_slot_freshness_expiry_if_needed(
    db: Session,
    slot: ParkingSlot,
    now: Optional[datetime] = None,
) -> Tuple[bool, Optional[str]]:
    """
    Inspect a single slot's freshness; if expired/untrusted without active protection,
    persist physical_status = UNKNOWN and return (is_expired, reason).
    """
    now_naive = _now_utc_naive(now)
    state_map = compute_effective_slot_states(db, [slot], now=now_naive)
    info = state_map.get(slot.id, {})
    eff = info.get("effective_physical_status", slot.physical_status)
    is_expired = bool(info.get("is_verification_expired"))
    reason = info.get("expiry_reason")

    if eff == PhysicalStatus.UNKNOWN.value and is_expired:
        old_status = slot.physical_status
        if old_status != PhysicalStatus.UNKNOWN.value and not slot_has_active_protection(db, slot.id, now_naive):
            slot.physical_status = PhysicalStatus.UNKNOWN.value
            slot.last_status_change = now_naive
            db.add(
                OccupancyLog(
                    slot_id=slot.id,
                    previous_status=old_status,
                    new_status=PhysicalStatus.UNKNOWN.value,
                    confidence=1.0,
                    detection_source="FRESHNESS_EXPIRY",
                    triggered_at=now_naive,
                )
            )
            db.commit()
            db.refresh(slot)
        return True, reason

    return False, None


def transition_camera_slots_to_unknown(
    db: Session,
    camera: Camera,
    now: Optional[datetime] = None,
    *,
    source_tag: str = "CAMERA_OFFLINE",
) -> List[Dict[str, Any]]:
    """
    When a camera goes OFFLINE, mark all mapped bays that lack another live camera,
    are not under MAINTENANCE, and have no active reservation/session as UNKNOWN.
    Never infers AVAILABLE from a disconnected or silent camera.
    """
    now_naive = _now_utc_naive(now)
    hb_cutoff = now_naive - timedelta(seconds=settings.CAMERA_HEARTBEAT_TIMEOUT_SECONDS)

    mappings = (
        db.query(CameraSlotMapping)
        .filter(CameraSlotMapping.camera_id == camera.id)
        .all()
    )
    if not mappings:
        return []

    slot_ids = [m.slot_id for m in mappings]
    cameras_by_slot = _batch_cameras_by_slot(db, slot_ids)
    transitioned: List[Dict[str, Any]] = []

    for mapping in mappings:
        slot = mapping.slot
        if not slot or not slot.is_active:
            continue
        if getattr(slot, "is_maintenance", False) or slot.physical_status == PhysicalStatus.MAINTENANCE.value:
            continue

        # If another mapped camera on this bay is still ONLINE and fresh, keep bay state
        other_live = any(
            c.id != camera.id and _is_camera_live_and_fresh(c, hb_cutoff)
            for c in cameras_by_slot.get(slot.id, [])
        )
        if other_live:
            continue

        if slot_has_active_protection(db, slot.id, now_naive):
            continue

        old_status = slot.physical_status
        if old_status != PhysicalStatus.UNKNOWN.value:
            slot.physical_status = PhysicalStatus.UNKNOWN.value
            slot.last_status_change = now_naive
            db.add(
                OccupancyLog(
                    slot_id=slot.id,
                    camera_id=camera.id,
                    previous_status=old_status,
                    new_status=PhysicalStatus.UNKNOWN.value,
                    confidence=1.0,
                    detection_source=source_tag,
                    triggered_at=now_naive,
                )
            )
            transitioned.append({
                "slot_id": slot.id,
                "slot_code": slot.slot_code,
                "floor_id": slot.floor_id,
                "mall_id": slot.floor.mall_id if slot.floor else camera.mall_id,
                "previous_status": old_status,
                "physical_status": PhysicalStatus.UNKNOWN.value,
            })

    return transitioned


def expire_stale_manual_verifications(
    db: Session,
    now: Optional[datetime] = None,
) -> List[Dict[str, Any]]:
    """
    Transition active bays back to UNKNOWN when their latest occupancy verification came
    from MANUAL_OVERRIDE, exceeded MANUAL_VERIFICATION_FRESHNESS_SECONDS without an active
    live camera AI update, and have no active protected reservation/session.
    """
    now_naive = _now_utc_naive(now)
    candidate_slots = (
        db.query(ParkingSlot)
        .filter(
            ParkingSlot.is_active == True,
            ParkingSlot.physical_status.notin_(
                [PhysicalStatus.MAINTENANCE.value, PhysicalStatus.UNKNOWN.value]
            ),
        )
        .all()
    )
    if not candidate_slots:
        return []

    states = compute_effective_slot_states(db, candidate_slots, now=now_naive)
    sys_uid = resolve_system_admin_user_id(db)
    expired_items: List[Dict[str, Any]] = []

    for slot in candidate_slots:
        info = states.get(slot.id)
        if not info:
            continue
        if info.get("verification_source") != "MANUAL_OVERRIDE" or not info.get("is_verification_expired"):
            continue
        if slot_has_active_protection(db, slot.id, now_naive):
            continue

        old_status = slot.physical_status
        slot.physical_status = PhysicalStatus.UNKNOWN.value
        slot.last_status_change = now_naive
        db.add(
            OccupancyLog(
                slot_id=slot.id,
                previous_status=old_status,
                new_status=PhysicalStatus.UNKNOWN.value,
                confidence=1.0,
                detection_source="FRESHNESS_EXPIRY",
                triggered_at=now_naive,
            )
        )
        if sys_uid is not None:
            db.add(
                AuditLog(
                    user_id=sys_uid,
                    action="MANUAL_VERIFICATION_EXPIRED",
                    entity_type="ParkingSlot",
                    entity_id=slot.slot_code,
                    details=(
                        f"Manual verification for bay {slot.slot_code} expired after "
                        f"{settings.MANUAL_VERIFICATION_FRESHNESS_SECONDS}s without live camera confirmation; "
                        f"reverted {old_status} -> UNKNOWN."
                    ),
                )
            )
        expired_items.append({
            "slot_id": slot.id,
            "slot_code": slot.slot_code,
            "floor_id": slot.floor_id,
            "mall_id": slot.floor.mall_id if slot.floor else None,
            "previous_status": old_status,
            "physical_status": PhysicalStatus.UNKNOWN.value,
        })

    return expired_items
