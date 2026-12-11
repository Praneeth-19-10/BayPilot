import json
from datetime import datetime, timedelta, timezone
from decimal import Decimal, ROUND_HALF_UP
from typing import Dict, Iterable, List, Optional, Set, Tuple
from sqlalchemy import and_, or_
from sqlalchemy.orm import Session

from backend.app.core.config import settings
from backend.app.models.entities import (
    CameraSlotMapping,
    Floor,
    Mall,
    ParkingSession,
    ParkingSlot,
    ParkingZone,
    PhysicalStatus,
    Reservation,
    ReservationStatus,
    SessionStatus,
)
from backend.app.schemas.schemas import (
    BookingPolicyResponse,
    FloorSummary,
    ParkingSlotResponse,
    ParkingZoneResponse,
    SlotAvailabilityResponse,
    SlotTimeWindow,
)
from backend.app.services.occupancy_freshness_service import compute_effective_slot_states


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


def build_booking_policy(mall: Mall) -> BookingPolicyResponse:
    """Return authoritative booking schedule and pricing rules for a mall."""
    return BookingPolicyResponse(
        mall_id=mall.id,
        base_hourly_rate=mall.base_hourly_rate,
        currency=getattr(mall, "currency", "INR"),
        interval_minutes=settings.BOOKING_TIME_SLOT_INTERVAL_MINUTES,
        min_duration_minutes=settings.BOOKING_MIN_DURATION_MINUTES,
        max_duration_minutes=settings.BOOKING_MAX_DURATION_MINUTES,
        duration_step_minutes=settings.BOOKING_DURATION_STEP_MINUTES,
        advance_booking_days=settings.BOOKING_ADVANCE_DAYS_MAX,
        is_24_hours=settings.BOOKING_IS_24_HOURS,
        opening_time=settings.BOOKING_OPENING_TIME,
        closing_time=settings.BOOKING_CLOSING_TIME,
        timezone=settings.BOOKING_TIMEZONE,
    )


def active_reservation_clause(now: Optional[datetime] = None):
    """
    Shared SQLAlchemy filter identifying reservations and pending payment holds
    that currently block customer bay bookability.

    Expired CONFIRMED reservations (end_time <= now) and expired PENDING_PAYMENT holds
    (created_at < hold_cutoff or end_time <= now) are excluded so they never reduce
    customer-facing availability.
    """
    ref_now = to_utc_naive(now) or datetime.now(timezone.utc).replace(tzinfo=None)
    hold_cutoff = ref_now - timedelta(minutes=settings.RESERVATION_PAYMENT_WINDOW_MINUTES)
    return or_(
        Reservation.status == ReservationStatus.CHECKED_IN.value,
        and_(
            Reservation.status == ReservationStatus.CONFIRMED.value,
            Reservation.end_time > ref_now,
        ),
        and_(
            Reservation.status.in_(["PENDING_PAYMENT", ReservationStatus.PENDING.value]),
            Reservation.created_at >= hold_cutoff,
            Reservation.end_time > ref_now,
        ),
    )


def interval_blocking_reservation_clause(
    window_start: datetime,
    window_end: datetime,
    now: Optional[datetime] = None,
):
    """
    SQLAlchemy filter matching reservations or unexpired holds that overlap [window_start, window_end).
    Adjacent intervals (e.g. 10:00-12:00 and 12:00-14:00) do not overlap.
    """
    ref_now = to_utc_naive(now) or datetime.now(timezone.utc).replace(tzinfo=None)
    start_naive = to_utc_naive(window_start)
    end_naive = to_utc_naive(window_end)
    hold_cutoff = ref_now - timedelta(minutes=settings.RESERVATION_PAYMENT_WINDOW_MINUTES)

    active_status_clause = or_(
        Reservation.status.in_([ReservationStatus.CONFIRMED.value, ReservationStatus.CHECKED_IN.value]),
        and_(
            Reservation.status.in_(["PENDING_PAYMENT", ReservationStatus.PENDING.value]),
            Reservation.created_at >= hold_cutoff,
        ),
    )
    return and_(
        active_status_clause,
        Reservation.start_time < end_naive,
        Reservation.end_time > start_naive,
    )


def session_blocks_interval(
    session: ParkingSession,
    window_start_naive: datetime,
    window_end_naive: datetime,
    now_naive: datetime,
) -> bool:
    """Determine whether an ACTIVE parking session conflicts with the requested time interval."""
    sess_start = to_utc_naive(session.entry_time) or now_naive
    sess_end = to_utc_naive(session.scheduled_end_time) or (max(sess_start, now_naive) + timedelta(hours=2))
    effective_end = max(sess_end, now_naive + timedelta(minutes=15))
    return sess_start < window_end_naive and effective_end > window_start_naive


def _fetch_blocking_state_by_slot(
    db: Session,
    slot_ids: List[int],
    now: Optional[datetime] = None,
    window_start: Optional[datetime] = None,
    window_end: Optional[datetime] = None,
) -> Tuple[Dict[int, List[Reservation]], Set[int]]:
    """Batch-fetch blocking reservations and active sessions for a set of slot IDs."""
    if not slot_ids:
        return {}, set()

    ref_now = to_utc_naive(now) or datetime.now(timezone.utc).replace(tzinfo=None)

    if window_start is not None and window_end is not None:
        w_start = to_utc_naive(window_start)
        w_end = to_utc_naive(window_end)
        res_clause = interval_blocking_reservation_clause(w_start, w_end, now=ref_now)
    else:
        w_start = None
        w_end = None
        res_clause = active_reservation_clause(ref_now)

    active_reservations = (
        db.query(Reservation)
        .filter(
            Reservation.slot_id.in_(slot_ids),
            res_clause,
        )
        .order_by(Reservation.start_time.asc())
        .all()
    )
    res_by_slot: Dict[int, List[Reservation]] = {}
    for r in active_reservations:
        res_by_slot.setdefault(r.slot_id, []).append(r)

    active_sessions = (
        db.query(ParkingSession)
        .filter(
            ParkingSession.slot_id.in_(slot_ids),
            ParkingSession.status == SessionStatus.ACTIVE.value,
        )
        .all()
    )
    active_session_slot_ids: Set[int] = set()
    for sess in active_sessions:
        if w_start is not None and w_end is not None:
            if session_blocks_interval(sess, w_start, w_end, ref_now):
                active_session_slot_ids.add(sess.slot_id)
        else:
            active_session_slot_ids.add(sess.slot_id)

    return res_by_slot, active_session_slot_ids


def _is_slot_maintenance(slot: ParkingSlot) -> bool:
    return (
        slot.physical_status == PhysicalStatus.MAINTENANCE.value
        or bool(getattr(slot, "is_maintenance", False))
    )


def _resolved_status(
    slot: ParkingSlot,
    effective_states: Optional[Dict[int, Dict[str, object]]] = None,
) -> str:
    if effective_states and slot.id in effective_states:
        return str(effective_states[slot.id].get("effective_physical_status", slot.physical_status))
    return PhysicalStatus.MAINTENANCE.value if _is_slot_maintenance(slot) else slot.physical_status


def is_slot_bookable(
    slot: ParkingSlot,
    res_by_slot: Dict[int, List[Reservation]],
    active_session_slot_ids: Set[int],
    effective_states: Optional[Dict[int, Dict[str, object]]] = None,
) -> bool:
    """
    Authoritative single-bay bookability predicate aligned with reservation creation
    and customer floor-layout state rules.
    Excludes OCCUPIED, MAINTENANCE, UNKNOWN, expired/offline verification, inactive, active sessions, and unexpired reservations/holds.
    """
    if not slot.is_active:
        return False
    if _is_slot_maintenance(slot):
        return False
    if _resolved_status(slot, effective_states) != PhysicalStatus.AVAILABLE.value:
        return False
    if res_by_slot.get(slot.id):
        return False
    if slot.id in active_session_slot_ids:
        return False
    return True


def build_floor_summary(
    floor: Floor,
    slots: List[ParkingSlot],
    res_by_slot: Dict[int, List[Reservation]],
    active_session_slot_ids: Set[int],
    effective_states: Optional[Dict[int, Dict[str, object]]] = None,
) -> FloorSummary:
    total = len(slots)
    occupied = 0
    maintenance = 0
    reserved = 0
    available = 0

    for s in slots:
        eff_status = _resolved_status(s, effective_states)
        if _is_slot_maintenance(s):
            maintenance += 1
        elif eff_status == PhysicalStatus.OCCUPIED.value:
            occupied += 1
        elif eff_status == PhysicalStatus.UNKNOWN.value:
            # Sensor offline/uncertain/expired: neither occupied/maintenance nor bookable
            pass
        elif res_by_slot.get(s.id) or s.id in active_session_slot_ids:
            reserved += 1
        elif s.is_active and eff_status == PhysicalStatus.AVAILABLE.value:
            available += 1

    return FloorSummary(
        id=floor.id,
        floor_code=floor.floor_code,
        name=floor.name,
        floor_level=floor.floor_level,
        total_slots=total,
        available_slots=available,
        occupied_slots=occupied,
        reserved_slots=reserved,
        maintenance_slots=maintenance,
        ev_slots=floor.ev_slots,
        accessible_slots=floor.accessible_slots,
        is_active=floor.is_active,
    )


def compute_mall_capacity_and_availability(
    db: Session,
    mall_ids: Iterable[int],
    now: Optional[datetime] = None,
) -> Dict[int, Tuple[int, int]]:
    """
    Batch-computes (total_capacity, available_count) for multiple malls using
    only active floors & active slots and the shared bookable-bay definition (no N+1).
    """
    mall_id_list = list(mall_ids)
    counts: Dict[int, Tuple[int, int]] = {mid: (0, 0) for mid in mall_id_list}
    if not mall_id_list:
        return counts

    rows = (
        db.query(Floor.mall_id, ParkingSlot)
        .join(Floor, ParkingSlot.floor_id == Floor.id)
        .filter(
            Floor.mall_id.in_(mall_id_list),
            Floor.is_active == True,
            ParkingSlot.is_active == True,
        )
        .all()
    )
    if not rows:
        return counts

    all_slots = [slot for _, slot in rows]
    slot_ids = [slot.id for slot in all_slots]
    effective_states = compute_effective_slot_states(db, all_slots, now=now)
    res_by_slot, active_session_slot_ids = _fetch_blocking_state_by_slot(db, slot_ids, now=now)

    totals: Dict[int, int] = {mid: 0 for mid in mall_id_list}
    avails: Dict[int, int] = {mid: 0 for mid in mall_id_list}
    for mid, slot in rows:
        totals[mid] = totals.get(mid, 0) + 1
        if is_slot_bookable(slot, res_by_slot, active_session_slot_ids, effective_states=effective_states):
            avails[mid] = avails.get(mid, 0) + 1

    return {mid: (totals[mid], avails[mid]) for mid in mall_id_list}


def compute_floor_summaries_for_mall(
    db: Session,
    mall_id: int,
    now: Optional[datetime] = None,
) -> List[FloorSummary]:
    """Batch-computes consistent FloorSummary items for all active floors of a mall (no N+1)."""
    floors = (
        db.query(Floor)
        .filter(Floor.mall_id == mall_id, Floor.is_active == True)
        .order_by(Floor.floor_level)
        .all()
    )
    if not floors:
        return []

    floor_ids = [f.id for f in floors]
    slots = (
        db.query(ParkingSlot)
        .filter(ParkingSlot.floor_id.in_(floor_ids), ParkingSlot.is_active == True)
        .order_by(ParkingSlot.slot_code)
        .all()
    )
    slot_ids = [s.id for s in slots]
    effective_states = compute_effective_slot_states(db, slots, now=now)
    res_by_slot, active_session_slot_ids = _fetch_blocking_state_by_slot(db, slot_ids, now=now)

    slots_by_floor: Dict[int, List[ParkingSlot]] = {fid: [] for fid in floor_ids}
    for s in slots:
        slots_by_floor.setdefault(s.floor_id, []).append(s)

    return [
        build_floor_summary(
            fl,
            slots_by_floor.get(fl.id, []),
            res_by_slot,
            active_session_slot_ids,
            effective_states=effective_states,
        )
        for fl in floors
    ]


def _serialize_reserved_windows(
    reservations: List[Reservation],
    user_id: Optional[int],
) -> List[SlotTimeWindow]:
    windows: List[SlotTimeWindow] = []
    for r in reservations:
        is_own = user_id is not None and r.user_id == user_id
        windows.append(
            SlotTimeWindow(
                start_time=to_utc_aware(r.start_time),
                end_time=to_utc_aware(r.end_time),
                is_own_booking=is_own,
                reservation_code=r.reservation_code if is_own else None,
            )
        )
    return windows


def get_floor_zones(db: Session, floor_id: int) -> List[ParkingZoneResponse]:
    zones = (
        db.query(ParkingZone)
        .filter(ParkingZone.floor_id == floor_id)
        .order_by(ParkingZone.id.asc())
        .all()
    )
    return [ParkingZoneResponse.model_validate(z) for z in zones]


def fetch_slot_polygons(db: Session, slot_ids: Iterable[int]) -> Dict[int, List[List[float]]]:
    """Load latest valid normalized camera polygons keyed by slot_id without N+1 queries."""
    id_list = [int(sid) for sid in slot_ids]
    if not id_list:
        return {}
    rows = (
        db.query(CameraSlotMapping)
        .filter(CameraSlotMapping.slot_id.in_(id_list))
        .order_by(CameraSlotMapping.id.desc())
        .all()
    )
    polygons: Dict[int, List[List[float]]] = {}
    for row in rows:
        if row.slot_id in polygons or not row.polygon_coordinates:
            continue
        try:
            parsed = json.loads(row.polygon_coordinates)
        except (TypeError, ValueError):
            continue
        if isinstance(parsed, list) and len(parsed) >= 3:
            pts: List[List[float]] = []
            valid = True
            for p in parsed:
                if isinstance(p, (list, tuple)) and len(p) >= 2:
                    pts.append([float(p[0]), float(p[1])])
                else:
                    valid = False
                    break
            if valid:
                polygons[row.slot_id] = pts
    return polygons


def compute_single_floor_availability(
    db: Session,
    floor: Floor,
    now: Optional[datetime] = None,
    start_time: Optional[datetime] = None,
    end_time: Optional[datetime] = None,
    user_id: Optional[int] = None,
) -> Tuple[FloorSummary, List[ParkingSlotResponse]]:
    """Computes FloorSummary and enriched ParkingSlotResponse list from the exact same dataset."""
    slots = (
        db.query(ParkingSlot)
        .filter(ParkingSlot.floor_id == floor.id, ParkingSlot.is_active == True)
        .order_by(ParkingSlot.slot_code)
        .all()
    )
    slot_ids = [s.id for s in slots]
    polygons_by_slot = fetch_slot_polygons(db, slot_ids)
    effective_states = compute_effective_slot_states(db, slots, now=now)
    res_by_slot, active_session_slot_ids = _fetch_blocking_state_by_slot(
        db,
        slot_ids,
        now=now,
        window_start=start_time,
        window_end=end_time,
    )

    floor_summary = build_floor_summary(
        floor,
        slots,
        res_by_slot,
        active_session_slot_ids,
        effective_states=effective_states,
    )

    slot_responses: List[ParkingSlotResponse] = []
    for slot in slots:
        slot_res_list = res_by_slot.get(slot.id, [])
        first_res = slot_res_list[0] if slot_res_list else None
        has_blocking_booking = bool(slot_res_list) or (slot.id in active_session_slot_ids)
        eff_status = _resolved_status(slot, effective_states)
        slot_responses.append(
            ParkingSlotResponse(
                id=slot.id,
                floor_id=slot.floor_id,
                zone_id=slot.zone_id,
                slot_code=slot.slot_code,
                bay_type=slot.bay_type,
                physical_status=eff_status,
                is_reserved=has_blocking_booking,
                active_reservation_id=first_res.id if first_res else None,
                reserved_windows=_serialize_reserved_windows(slot_res_list, user_id),
                distance_to_entrance=slot.distance_to_entrance or 25.0,
                x_pos=slot.x_pos,
                y_pos=slot.y_pos,
                width=slot.width,
                height=slot.height,
                rotation=slot.rotation,
                is_active=slot.is_active,
                polygon_coordinates=polygons_by_slot.get(slot.id),
            )
        )

    return floor_summary, slot_responses


def check_slot_interval_availability(
    db: Session,
    slot: ParkingSlot,
    window_start: datetime,
    window_end: datetime,
    user_id: Optional[int] = None,
    now: Optional[datetime] = None,
) -> SlotAvailabilityResponse:
    """Authoritative server check for a single parking slot over a requested time interval."""
    ref_now = to_utc_naive(now) or datetime.now(timezone.utc).replace(tzinfo=None)
    w_start = to_utc_naive(window_start)
    w_end = to_utc_naive(window_end)

    floor = db.query(Floor).filter(Floor.id == slot.floor_id).first()
    mall = db.query(Mall).filter(Mall.id == floor.mall_id).first() if floor else None
    hourly_rate = mall.base_hourly_rate if mall else 40.0
    currency = getattr(mall, "currency", "INR") if mall else "INR"

    duration_minutes = max(0, int(round((w_end - w_start).total_seconds() / 60.0)))
    estimated_amount = float(
        (Decimal(str(hourly_rate)) * Decimal(duration_minutes) / Decimal(60)).quantize(
            Decimal("0.01"), rounding=ROUND_HALF_UP
        )
    )

    # Fetch nearby day-wide blocking reservations so UI timeline can render busy bands on this slot
    day_start = w_start - timedelta(hours=12)
    day_end = w_end + timedelta(hours=12)
    day_res = (
        db.query(Reservation)
        .filter(
            Reservation.slot_id == slot.id,
            interval_blocking_reservation_clause(day_start, day_end, now=ref_now),
        )
        .order_by(Reservation.start_time.asc())
        .all()
    )
    overlapping_res = [r for r in day_res if to_utc_naive(r.start_time) < w_end and to_utc_naive(r.end_time) > w_start]

    res_by_slot, active_session_slot_ids = _fetch_blocking_state_by_slot(
        db,
        [slot.id],
        now=ref_now,
        window_start=w_start,
        window_end=w_end,
    )
    has_session_block = slot.id in active_session_slot_ids

    effective_states = compute_effective_slot_states(db, [slot], now=ref_now)
    eff_status = _resolved_status(slot, effective_states)
    expiry_reason = effective_states.get(slot.id, {}).get("expiry_reason")

    reason: Optional[str] = None
    available = True
    if not slot.is_active:
        available = False
        reason = "Parking bay is inactive."
    elif _is_slot_maintenance(slot):
        available = False
        reason = "Parking bay is currently under maintenance."
    elif eff_status == PhysicalStatus.UNKNOWN.value:
        available = False
        if expiry_reason == "MANUAL_VERIFICATION_EXPIRED":
            reason = "Manual verification for this parking bay has expired and it cannot be booked."
        else:
            reason = "Parking bay sensor is offline (UNKNOWN) and cannot be booked."
    elif eff_status == PhysicalStatus.OCCUPIED.value:
        available = False
        reason = "Parking bay is currently occupied and cannot be booked."
    elif has_session_block:
        available = False
        reason = "Parking bay has an active session overlapping this time slot."
    elif overlapping_res or res_by_slot.get(slot.id):
        available = False
        reason = "This bay is already reserved for an overlapping time window."
    elif w_start < ref_now - timedelta(minutes=5):
        available = False
        reason = "Requested start time is in the past."
    elif duration_minutes < settings.BOOKING_MIN_DURATION_MINUTES or duration_minutes > settings.BOOKING_MAX_DURATION_MINUTES:
        available = False
        reason = f"Duration must be between {settings.BOOKING_MIN_DURATION_MINUTES // 60} and {settings.BOOKING_MAX_DURATION_MINUTES // 60} hours."

    return SlotAvailabilityResponse(
        slot_id=slot.id,
        slot_code=slot.slot_code,
        floor_id=slot.floor_id,
        mall_id=mall.id if mall else 0,
        physical_status=eff_status,
        is_available_for_interval=available,
        reason=reason,
        start_time=to_utc_aware(w_start),
        end_time=to_utc_aware(w_end),
        duration_minutes=duration_minutes,
        hourly_rate=hourly_rate,
        estimated_amount=estimated_amount,
        currency=currency,
        conflicting_intervals_count=len(overlapping_res) + (1 if has_session_block else 0),
        reserved_windows=_serialize_reserved_windows(day_res, user_id),
    )


def get_slot_blocking_reservation(
    db: Session,
    slot_id: int,
    now: Optional[datetime] = None,
) -> Optional[Reservation]:
    """Returns the currently blocking active reservation/unexpired hold for a single slot."""
    return (
        db.query(Reservation)
        .filter(
            Reservation.slot_id == slot_id,
            active_reservation_clause(now),
        )
        .first()
    )
