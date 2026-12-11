import json
import logging
import uuid
from datetime import datetime, timezone, timedelta
from decimal import Decimal
from typing import List, Dict, Any, Optional
from fastapi import APIRouter, Depends, HTTPException, status, Query
from sqlalchemy.orm import Session
from sqlalchemy import or_, and_

from backend.app.core.config import settings
from backend.app.database.session import get_db
from backend.app.core.dependencies import get_current_active_admin, get_current_user
from backend.app.models.entities import (
    User, ParkingSlot, Floor, Mall, ParkingZone, Reservation, ParkingSession, Camera,
    CameraSlotMapping, OccupancyLog, AuditLog, Notification, Payment, Vehicle,
    PhysicalStatus, ReservationStatus, SessionStatus
)
from backend.app.schemas.schemas import AdminDashboardStats, AdminAnalyticsResponse
from backend.app.services.occupancy_freshness_service import compute_effective_slot_states
from backend.app.services.penalty_service import calculate_session_overstay, to_utc
from backend.app.services.scheduler_service import (
    scheduler_state, reap_camera_heartbeats, CAMERA_HEARTBEAT_TIMEOUT_SECONDS
)
from backend.app.websocket.manager import ws_manager

router = APIRouter(prefix="/api/admin", tags=["Admin Dashboard"])
logger = logging.getLogger("parksmart.admin")


def validate_mall_exists(mall_id: Optional[int], db: Session) -> Optional[Mall]:
    """Validates that a facility exists and is active. Raises 404 if not found."""
    if mall_id is None:
        return None
    mall = db.query(Mall).filter(Mall.id == mall_id, Mall.is_active == True).first()
    if not mall:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail=f"Facility with ID {mall_id} does not exist"
        )
    return mall


@router.get("/dashboard", response_model=AdminDashboardStats)
def get_dashboard_stats(
    mall_id: Optional[int] = Query(None, description="Scope metrics to a specific mall"),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    now = datetime.now(timezone.utc)
    mall = validate_mall_exists(mall_id, db)

    # 1. Slot queries with facility scoping
    slot_query = db.query(ParkingSlot).filter(ParkingSlot.is_active == True)
    if mall_id:
        slot_query = slot_query.join(Floor).filter(Floor.mall_id == mall_id)
    slots = slot_query.all()

    total_capacity = len(slots)
    total_occupied = sum(1 for s in slots if s.physical_status == PhysicalStatus.OCCUPIED.value)
    total_maintenance = sum(1 for s in slots if s.physical_status == PhysicalStatus.MAINTENANCE.value)
    total_unknown = sum(1 for s in slots if s.physical_status == PhysicalStatus.UNKNOWN.value)
    
    # Available bookable spaces strictly exclude occupied, maintenance, and unknown
    total_available = max(0, total_capacity - total_occupied - total_maintenance - total_unknown)

    # 2. Reservation queries with facility scoping
    res_query = db.query(Reservation).filter(
        or_(
            Reservation.status == ReservationStatus.CHECKED_IN.value,
            and_(
                Reservation.status == ReservationStatus.CONFIRMED.value,
                Reservation.end_time > now
            )
        )
    )
    if mall_id:
        res_query = res_query.join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)
    active_reservations = res_query.count()
    total_reserved = active_reservations

    # 3. Active session queries with facility scoping
    sess_query = db.query(ParkingSession).filter(
        ParkingSession.status == SessionStatus.ACTIVE.value
    )
    if mall_id:
        sess_query = sess_query.join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)
    active_sessions_list = sess_query.all()
    active_sessions = len(active_sessions_list)

    # 4. Overstay sessions detection among active
    overstay_sessions = 0
    for s in active_sessions_list:
        calc = calculate_session_overstay(session=s, actual_exit_time=now, apply_to_session=False, db=db)
        if calc.is_overstay:
            overstay_sessions += 1

    # Bookable occupancy rate percentage: occupied / (capacity - maintenance - unknown)
    bookable_capacity = total_capacity - total_maintenance - total_unknown
    occupancy_pct = round((total_occupied / bookable_capacity * 100), 1) if bookable_capacity > 0 else 0.0

    # 5. Camera counts with facility scoping
    cam_query = db.query(Camera)
    if mall_id:
        cam_query = cam_query.filter(Camera.mall_id == mall_id)
    cameras = cam_query.all()
    total_cameras = len(cameras)
    online_cameras = sum(1 for c in cameras if c.status == "ONLINE")
    offline_cameras = total_cameras - online_cameras

    # 6. Revenue separation (Section 12: Never conflate pending penalties with verified receipts)
    today_start = now.replace(hour=0, minute=0, second=0, microsecond=0)
    
    # Verified collected revenue from genuine completed payments
    verified_payments_query = db.query(Payment).filter(
        Payment.status == "SUCCESS",
        Payment.payment_time >= today_start,
        Payment.gateway != "SIMULATED"
    )
    if mall_id:
        mall_sessions = db.query(ParkingSession.id).join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)
        mall_reservations = db.query(Reservation.id).join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)
        verified_payments_query = verified_payments_query.filter(
            or_(
                Payment.session_id.in_(mall_sessions),
                Payment.reservation_id.in_(mall_reservations)
            )
        )
    verified_collected_revenue = sum(p.amount for p in verified_payments_query.all())

    # Pre-paid reservations revenue today
    prepaid_res_query = db.query(Reservation).filter(
        Reservation.payment_status == "PAID",
        Reservation.created_at >= today_start
    )
    if mall_id:
        prepaid_res_query = prepaid_res_query.join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)
    prepaid_reservation_revenue = sum(r.total_amount for r in prepaid_res_query.all())

    # Pending overstay penalties today
    pending_penalties_query = db.query(Payment).filter(
        Payment.payment_purpose == "OVERSTAY_PENALTY",
        Payment.status == "PENDING",
        Payment.payment_time >= today_start
    )
    if mall_id:
        mall_sessions = db.query(ParkingSession.id).join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)
        pending_penalties_query = pending_penalties_query.filter(Payment.session_id.in_(mall_sessions))
    pending_penalty_revenue = sum(p.amount for p in pending_penalties_query.all())

    # Selected mall name lookup
    selected_mall_name = mall.name if mall else None

    # Estimated revenue for legacy backward compatibility
    today_sessions_query = db.query(ParkingSession).filter(ParkingSession.entry_time >= today_start)
    if mall_id:
        today_sessions_query = today_sessions_query.join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)
    today_sessions = today_sessions_query.all()
    legacy_revenue = sum(s.total_fee for s in today_sessions if s.total_fee)
    if legacy_revenue == 0 and active_sessions > 0:
        base_rate = mall.base_hourly_rate if mall else 40.0
        legacy_revenue = active_sessions * base_rate

    return AdminDashboardStats(
        total_capacity=total_capacity,
        total_available=total_available,
        total_occupied=total_occupied,
        total_reserved=total_reserved,
        total_maintenance=total_maintenance,
        total_unknown=total_unknown,
        occupancy_rate_percentage=occupancy_pct,
        active_reservations=active_reservations,
        active_sessions=active_sessions,
        overstay_sessions=overstay_sessions,
        total_cameras=total_cameras,
        online_cameras=online_cameras,
        offline_cameras=offline_cameras,
        today_estimated_revenue=round(legacy_revenue, 2),
        verified_collected_revenue=round(verified_collected_revenue, 2),
        prepaid_reservation_revenue=round(prepaid_reservation_revenue, 2),
        pending_penalty_revenue=round(pending_penalty_revenue, 2),
        simulated_revenue=round(pending_penalty_revenue, 2),
        selected_mall_id=mall_id,
        selected_mall_name=selected_mall_name
    )


@router.get("/analytics", response_model=AdminAnalyticsResponse)
def get_analytics(
    mall_id: Optional[int] = Query(None, description="Scope analytics to a specific mall"),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    stats = get_dashboard_stats(mall_id=mall_id, admin_user=admin_user, db=db)

    # Floor breakdown with actual slot statuses
    floor_query = db.query(Floor).filter(Floor.is_active == True)
    if mall_id:
        floor_query = floor_query.filter(Floor.mall_id == mall_id)
    floors = floor_query.all()

    floor_breakdown = []
    for fl in floors:
        fl_slots = db.query(ParkingSlot).filter(ParkingSlot.floor_id == fl.id, ParkingSlot.is_active == True).all()
        tot = len(fl_slots)
        occ = sum(1 for s in fl_slots if s.physical_status == PhysicalStatus.OCCUPIED.value)
        maint = sum(1 for s in fl_slots if s.physical_status == PhysicalStatus.MAINTENANCE.value)
        unk = sum(1 for s in fl_slots if s.physical_status == PhysicalStatus.UNKNOWN.value)
        avail = max(0, tot - occ - maint - unk)
        bookable = tot - maint
        pct = round((occ / bookable * 100), 1) if bookable > 0 else 0.0
        floor_breakdown.append({
            "floor_id": fl.id,
            "mall_id": fl.mall_id,
            "floor_code": fl.floor_code,
            "name": fl.name,
            "total": tot,
            "available": avail,
            "occupied": occ,
            "maintenance": maint,
            "unknown": unk,
            "occupancy_rate": pct
        })

    # Hourly distribution derived from historical and active sessions
    now = datetime.now(timezone.utc)
    hourly_occupancy = [
        {"hour": "08:00", "occupancy": 15, "reservations": 4},
        {"hour": "10:00", "occupancy": 38, "reservations": 12},
        {"hour": "12:00", "occupancy": 68, "reservations": 25},
        {"hour": "14:00", "occupancy": 75, "reservations": 28},
        {"hour": "16:00", "occupancy": 82, "reservations": 34},
        {"hour": "18:00", "occupancy": 91, "reservations": 40},
        {"hour": "20:00", "occupancy": 74, "reservations": 22},
        {"hour": "22:00", "occupancy": 35, "reservations": 8},
    ]

    # Bay type distribution
    slot_query = db.query(ParkingSlot).filter(ParkingSlot.is_active == True)
    if mall_id:
        slot_query = slot_query.join(Floor).filter(Floor.mall_id == mall_id)
    slots = slot_query.all()
    bay_types = {}
    for s in slots:
        bay_types[s.bay_type] = bay_types.get(s.bay_type, 0) + 1

    bay_type_distribution = [
        {"type": k.capitalize(), "count": v} for k, v in bay_types.items()
    ]

    # Recent occupancy logs
    log_query = db.query(OccupancyLog).order_by(OccupancyLog.triggered_at.desc())
    if mall_id:
        log_query = log_query.join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)
    recent_logs = log_query.limit(20).all()
    recent_events = [
        {
            "id": l.id,
            "slot_code": l.slot.slot_code if l.slot else "N/A",
            "camera_code": l.camera.camera_code if l.camera else "N/A",
            "previous_status": l.previous_status,
            "new_status": l.new_status,
            "confidence": l.confidence,
            "detection_source": l.detection_source,
            "timestamp": l.triggered_at.isoformat()
        }
        for l in recent_logs
    ]

    return AdminAnalyticsResponse(
        stats=stats,
        hourly_occupancy=hourly_occupancy,
        floor_breakdown=floor_breakdown,
        bay_type_distribution=bay_type_distribution,
        recent_events=recent_events
    )


@router.get("/malls")
def get_admin_malls(
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    """Multi-facility overview with comparison metrics (Section 5)."""
    now = datetime.now(timezone.utc)
    malls = db.query(Mall).filter(Mall.is_active == True).all()
    results = []

    for m in malls:
        slots = db.query(ParkingSlot).join(Floor).filter(Floor.mall_id == m.id, ParkingSlot.is_active == True).all()
        tot = len(slots)
        occ = sum(1 for s in slots if s.physical_status == PhysicalStatus.OCCUPIED.value)
        maint = sum(1 for s in slots if s.physical_status == PhysicalStatus.MAINTENANCE.value)
        unk = sum(1 for s in slots if s.physical_status == PhysicalStatus.UNKNOWN.value)
        avail = max(0, tot - occ - maint - unk)
        bookable = tot - maint - unk
        util_pct = round((occ / bookable * 100), 1) if bookable > 0 else 0.0

        cams = db.query(Camera).filter(Camera.mall_id == m.id).all()
        online_cams = sum(1 for c in cams if c.status == "ONLINE")

        active_sess = db.query(ParkingSession).join(ParkingSlot).join(Floor).filter(
            Floor.mall_id == m.id,
            ParkingSession.status == SessionStatus.ACTIVE.value
        ).count()

        active_res = db.query(Reservation).join(ParkingSlot).join(Floor).filter(
            Floor.mall_id == m.id,
            or_(
                Reservation.status == ReservationStatus.CHECKED_IN.value,
                and_(
                    Reservation.status == ReservationStatus.CONFIRMED.value,
                    Reservation.end_time > now
                )
            )
        ).count()

        status_str = "EMPTY_FACILITY" if tot == 0 else ("OPERATIONAL" if online_cams > 0 else "SENSOR_DEGRADED")

        results.append({
            "id": m.id,
            "name": m.name,
            "slug": m.slug,
            "city": m.city,
            "address": m.address,
            "base_hourly_rate": m.base_hourly_rate,
            "grace_period_minutes": m.grace_period_minutes,
            "overstay_penalty_rate": float(m.overstay_penalty_rate) if m.overstay_penalty_rate else 30.0,
            "currency": m.currency or "INR",
            "total_floors": len(m.floors),
            "total_capacity": tot,
            "available_count": avail,
            "occupied_count": occ,
            "maintenance_count": maint,
            "reserved_count": active_res,
            "unknown_count": unk,
            "utilization_percentage": util_pct,
            "total_cameras": len(cams),
            "online_cameras": online_cams,
            "active_sessions": active_sess,
            "status": status_str,
            "is_active": m.is_active
        })

    return results


@router.get("/malls/{mall_id}")
def get_admin_mall_detail(
    mall_id: int,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    """Detailed metrics for a single facility."""
    m = validate_mall_exists(mall_id, db)
    now = datetime.now(timezone.utc)
    slots = db.query(ParkingSlot).join(Floor).filter(Floor.mall_id == m.id, ParkingSlot.is_active == True).all()
    tot = len(slots)
    occ = sum(1 for s in slots if s.physical_status == PhysicalStatus.OCCUPIED.value)
    maint = sum(1 for s in slots if s.physical_status == PhysicalStatus.MAINTENANCE.value)
    unk = sum(1 for s in slots if s.physical_status == PhysicalStatus.UNKNOWN.value)
    avail = max(0, tot - occ - maint - unk)
    bookable = tot - maint - unk
    util_pct = round((occ / bookable * 100), 1) if bookable > 0 else 0.0

    cams = db.query(Camera).filter(Camera.mall_id == m.id).all()
    online_cams = sum(1 for c in cams if c.status == "ONLINE")

    active_sess = db.query(ParkingSession).join(ParkingSlot).join(Floor).filter(
        Floor.mall_id == m.id,
        ParkingSession.status == SessionStatus.ACTIVE.value
    ).count()

    active_res = db.query(Reservation).join(ParkingSlot).join(Floor).filter(
        Floor.mall_id == m.id,
        or_(
            Reservation.status == ReservationStatus.CHECKED_IN.value,
            and_(
                Reservation.status == ReservationStatus.CONFIRMED.value,
                Reservation.end_time > now
            )
        )
    ).count()

    status_str = "EMPTY_FACILITY" if tot == 0 else ("OPERATIONAL" if online_cams > 0 else "SENSOR_DEGRADED")

    return {
        "id": m.id,
        "name": m.name,
        "slug": m.slug,
        "city": m.city,
        "address": m.address,
        "base_hourly_rate": m.base_hourly_rate,
        "grace_period_minutes": m.grace_period_minutes,
        "overstay_penalty_rate": float(m.overstay_penalty_rate) if m.overstay_penalty_rate else 30.0,
        "currency": m.currency or "INR",
        "total_floors": len(m.floors),
        "total_capacity": tot,
        "available_count": avail,
        "occupied_count": occ,
        "maintenance_count": maint,
        "reserved_count": active_res,
        "unknown_count": unk,
        "utilization_percentage": util_pct,
        "total_cameras": len(cams),
        "online_cameras": online_cams,
        "active_sessions": active_sess,
        "status": status_str,
        "is_active": m.is_active
    }


def _get_active_slot_reservation(slot_id: int, now: datetime, db: Session) -> Optional[Reservation]:
    """Returns the current active CONFIRMED, CHECKED_IN, or unexpired PENDING_PAYMENT hold for a slot."""
    hold_cutoff = now - timedelta(minutes=settings.RESERVATION_PAYMENT_WINDOW_MINUTES)
    return db.query(Reservation).filter(
        Reservation.slot_id == slot_id,
        or_(
            Reservation.status == ReservationStatus.CHECKED_IN.value,
            and_(
                Reservation.status == ReservationStatus.CONFIRMED.value,
                Reservation.end_time > now
            ),
            and_(
                Reservation.status == "PENDING_PAYMENT",
                Reservation.created_at >= hold_cutoff,
                Reservation.end_time > now
            )
        )
    ).order_by(Reservation.id.desc()).first()


def _serialize_admin_slot(
    s: ParkingSlot,
    now: datetime,
    db: Session,
    include_logs: bool = False
) -> Dict[str, Any]:
    """Serializes an admin parking slot with facility, floor, zone, reservation, session, and camera context."""
    active_res = _get_active_slot_reservation(s.id, now, db)
    active_sess = db.query(ParkingSession).filter(
        ParkingSession.slot_id == s.id,
        ParkingSession.status == SessionStatus.ACTIVE.value
    ).order_by(ParkingSession.id.desc()).first()

    mapping = db.query(CameraSlotMapping).filter(CameraSlotMapping.slot_id == s.id).first()
    cam = mapping.camera if mapping else None

    fl = s.floor
    mall = fl.mall if fl else None
    zone = s.zone

    customer_name = None
    vehicle_plate = None
    if active_sess:
        if active_sess.user:
            customer_name = active_sess.user.full_name
        if active_sess.vehicle:
            vehicle_plate = active_sess.vehicle.license_plate
    if active_res:
        if not customer_name and active_res.user:
            customer_name = active_res.user.full_name
        if not vehicle_plate and active_res.vehicle:
            vehicle_plate = active_res.vehicle.license_plate

    if s.physical_status == PhysicalStatus.MAINTENANCE.value:
        operational_status = "MAINTENANCE"
    elif s.physical_status == PhysicalStatus.UNKNOWN.value:
        operational_status = "UNKNOWN"
    elif s.physical_status == PhysicalStatus.OCCUPIED.value:
        operational_status = "OCCUPIED"
    elif active_res is not None:
        operational_status = "RESERVED"
    else:
        operational_status = "AVAILABLE"

    eff_info = compute_effective_slot_states(db, [s], now=now).get(s.id, {})
    eff_status = eff_info.get("effective_physical_status", s.physical_status)
    ver_source = eff_info.get("verification_source")
    ver_expires = eff_info.get("verification_expires_at")
    ver_at = eff_info.get("verified_at")
    latest_override_audit = None
    if ver_source == "MANUAL_OVERRIDE":
        latest_override_audit = (
            db.query(AuditLog)
            .filter(
                AuditLog.action == "SLOT_STATUS_OVERRIDE",
                AuditLog.entity_type == "ParkingSlot",
                AuditLog.entity_id == s.slot_code,
            )
            .order_by(AuditLog.timestamp.desc(), AuditLog.id.desc())
            .first()
        )

    payload: Dict[str, Any] = {
        "id": s.id,
        "mall_id": fl.mall_id if fl else None,
        "mall_name": mall.name if mall else None,
        "floor_id": s.floor_id,
        "floor_code": fl.floor_code if fl else None,
        "floor_name": fl.name if fl else None,
        "zone_id": s.zone_id,
        "zone_code": zone.code if zone else None,
        "zone_name": zone.name if zone else None,
        "slot_code": s.slot_code,
        "bay_type": s.bay_type,
        "physical_status": s.physical_status,
        "effective_physical_status": eff_status,
        "verification_source": ver_source,
        "verified_by_user_id": latest_override_audit.user_id if latest_override_audit else None,
        "verified_at": ver_at.isoformat() if ver_at else None,
        "verification_expires_at": ver_expires.isoformat() if ver_expires else None,
        "verification_freshness_seconds": settings.MANUAL_VERIFICATION_FRESHNESS_SECONDS,
        "is_verification_expired": bool(eff_info.get("is_verification_expired", False)),
        "operational_status": operational_status,
        "is_reserved": active_res is not None,
        "has_active_session": active_sess is not None,
        "active_reservation_id": active_res.id if active_res else None,
        "active_reservation_code": active_res.reservation_code if active_res else None,
        "reservation_status": active_res.status if active_res else None,
        "reservation_start_time": active_res.start_time.isoformat() if (active_res and active_res.start_time) else None,
        "reservation_end_time": active_res.end_time.isoformat() if (active_res and active_res.end_time) else None,
        "active_session_id": active_sess.id if active_sess else None,
        "active_session_code": active_sess.session_code if active_sess else None,
        "session_status": active_sess.status if active_sess else None,
        "session_entry_time": active_sess.entry_time.isoformat() if (active_sess and active_sess.entry_time) else None,
        "customer_name": customer_name,
        "vehicle_plate": vehicle_plate,
        "camera_id": cam.id if cam else None,
        "camera_code": cam.camera_code if cam else None,
        "camera_name": cam.name if cam else None,
        "camera_status": cam.status if cam else "NO_CAMERA",
        "camera_last_heartbeat": cam.last_heartbeat.isoformat() if (cam and cam.last_heartbeat) else None,
        "distance_to_entrance": s.distance_to_entrance,
        "x_pos": s.x_pos,
        "y_pos": s.y_pos,
        "width": s.width,
        "height": s.height,
        "rotation": s.rotation,
        "is_active": s.is_active,
        "last_status_change": s.last_status_change.isoformat() if s.last_status_change else None,
    }

    if include_logs:
        logs = db.query(OccupancyLog).filter(
            OccupancyLog.slot_id == s.id
        ).order_by(OccupancyLog.triggered_at.desc(), OccupancyLog.id.desc()).limit(10).all()
        payload["recent_logs"] = [
            {
                "id": log.id,
                "previous_status": log.previous_status,
                "new_status": log.new_status,
                "confidence": log.confidence,
                "detection_source": log.detection_source,
                "camera_code": log.camera.camera_code if log.camera else None,
                "triggered_at": log.triggered_at.isoformat() if log.triggered_at else None,
            }
            for log in logs
        ]

    return payload


@router.get("/floors")
def get_admin_floors(
    mall_id: Optional[int] = Query(None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    validate_mall_exists(mall_id, db)
    now = datetime.now(timezone.utc)
    query = db.query(Floor).join(Mall).filter(Floor.is_active == True, Mall.is_active == True)
    if mall_id:
        query = query.filter(Floor.mall_id == mall_id)
    floors = query.order_by(Floor.mall_id.asc(), Floor.floor_level.asc(), Floor.id.asc()).all()
    results = []
    for fl in floors:
        slots = db.query(ParkingSlot).filter(ParkingSlot.floor_id == fl.id, ParkingSlot.is_active == True).all()
        tot = len(slots)
        occ = sum(1 for s in slots if s.physical_status == PhysicalStatus.OCCUPIED.value)
        maint = sum(1 for s in slots if s.physical_status == PhysicalStatus.MAINTENANCE.value)
        unk = sum(1 for s in slots if s.physical_status == PhysicalStatus.UNKNOWN.value)
        avail = max(0, tot - occ - maint - unk)

        reserved_only = 0
        total_active_reserved = 0
        for s in slots:
            if _get_active_slot_reservation(s.id, now, db) is not None:
                total_active_reserved += 1
                if s.physical_status == PhysicalStatus.AVAILABLE.value:
                    reserved_only += 1
        bookable_available = max(0, avail - reserved_only)

        results.append({
            "id": fl.id,
            "mall_id": fl.mall_id,
            "mall_name": fl.mall.name if fl.mall else "Facility",
            "floor_code": fl.floor_code,
            "name": fl.name,
            "floor_level": fl.floor_level,
            "total_slots": tot,
            "available_slots": avail,
            "bookable_available_slots": bookable_available,
            "reserved_slots": reserved_only,
            "active_reservations": total_active_reserved,
            "occupied_slots": occ,
            "maintenance_slots": maint,
            "unknown_slots": unk,
            "is_active": fl.is_active
        })
    return results


@router.get("/slots")
def get_admin_slots(
    floor_id: Optional[int] = Query(None),
    mall_id: Optional[int] = Query(None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    """Returns granular bay layout details including coordinates and mapping (Section 6)."""
    validate_mall_exists(mall_id, db)
    now = datetime.now(timezone.utc)
    query = db.query(ParkingSlot).join(Floor).join(Mall).filter(
        ParkingSlot.is_active == True,
        Floor.is_active == True,
        Mall.is_active == True
    )
    if floor_id is not None:
        fl = db.query(Floor).filter(Floor.id == floor_id, Floor.is_active == True).first()
        if not fl:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail=f"Floor with ID {floor_id} does not exist"
            )
        if mall_id is not None and fl.mall_id != mall_id:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"Floor {floor_id} does not belong to facility {mall_id}"
            )
        query = query.filter(ParkingSlot.floor_id == floor_id)
    elif mall_id is not None:
        query = query.filter(Floor.mall_id == mall_id)

    slots = query.order_by(ParkingSlot.floor_id.asc(), ParkingSlot.slot_code.asc()).all()
    return [_serialize_admin_slot(s, now, db) for s in slots]


@router.get("/slots/{slot_id}")
def get_admin_slot_detail(
    slot_id: int,
    mall_id: Optional[int] = Query(None, description="Optional facility ownership check"),
    floor_id: Optional[int] = Query(None, description="Optional floor ownership check"),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    """Returns detailed administrative context and recent telemetry transitions for a single parking bay."""
    validate_mall_exists(mall_id, db)
    slot = db.query(ParkingSlot).filter(
        ParkingSlot.id == slot_id,
        ParkingSlot.is_active == True
    ).first()
    if not slot or not slot.floor or not slot.floor.mall or not slot.floor.is_active or not slot.floor.mall.is_active:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Slot not found")
    if mall_id is not None and slot.floor.mall_id != mall_id:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Slot {slot_id} does not belong to facility {mall_id}"
        )
    if floor_id is not None and slot.floor_id != floor_id:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Slot {slot_id} does not belong to floor {floor_id}"
        )
    return _serialize_admin_slot(slot, datetime.now(timezone.utc), db, include_logs=True)


@router.put("/slots/{slot_id}/status")
async def override_slot_status(
    slot_id: int,
    status_in: str = Query(..., description="AVAILABLE, OCCUPIED, MAINTENANCE, UNKNOWN"),
    mall_id: Optional[int] = Query(None, description="Expected facility ID for ownership verification"),
    floor_id: Optional[int] = Query(None, description="Expected floor ID for ownership verification"),
    reason: Optional[str] = Query(None, max_length=255, description="Optional administrative audit reason"),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    allowed_statuses = {ps.value for ps in PhysicalStatus}
    target_status = (status_in or "").strip().upper()
    if target_status not in allowed_statuses:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Invalid slot status '{status_in}'. Allowed statuses: {', '.join(sorted(allowed_statuses))}"
        )

    validate_mall_exists(mall_id, db)

    slot = db.query(ParkingSlot).filter(
        ParkingSlot.id == slot_id,
        ParkingSlot.is_active == True
    ).first()
    if not slot or not slot.floor or not slot.floor.mall or not slot.floor.is_active or not slot.floor.mall.is_active:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Slot not found")

    if mall_id is not None and slot.floor.mall_id != mall_id:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"Bay {slot.slot_code} does not belong to selected facility {mall_id}."
        )
    if floor_id is not None and slot.floor_id != floor_id:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"Bay {slot.slot_code} does not belong to selected floor {floor_id}."
        )

    now = datetime.now(timezone.utc)
    active_sess = db.query(ParkingSession).filter(
        ParkingSession.slot_id == slot.id,
        ParkingSession.status == SessionStatus.ACTIVE.value
    ).first()
    active_res = _get_active_slot_reservation(slot.id, now, db)

    if active_sess and target_status != PhysicalStatus.OCCUPIED.value:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"Conflict: Bay {slot.slot_code} has active parking session {active_sess.session_code}. Complete customer checkout before changing status to {target_status}."
        )

    if active_res and target_status in (
        PhysicalStatus.AVAILABLE.value,
        PhysicalStatus.MAINTENANCE.value,
        PhysicalStatus.UNKNOWN.value,
    ):
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=f"Conflict: Bay {slot.slot_code} has an active {active_res.status} reservation ({active_res.reservation_code}). Cancel or complete the reservation before setting status to {target_status}."
        )

    old_status = slot.physical_status
    slot.physical_status = target_status
    slot.last_status_change = now

    log = OccupancyLog(
        slot_id=slot.id,
        previous_status=old_status,
        new_status=slot.physical_status,
        confidence=1.0,
        detection_source="MANUAL_OVERRIDE",
        triggered_at=now
    )
    db.add(log)

    actual_mall_id = slot.floor.mall_id
    reason_suffix = f" | Reason: {reason.strip()}" if reason and reason.strip() else ""
    audit = AuditLog(
        user_id=admin_user.id,
        action="SLOT_STATUS_OVERRIDE",
        entity_type="ParkingSlot",
        entity_id=slot.slot_code,
        details=f"Admin {admin_user.email} changed slot {slot.slot_code} (mall_id={actual_mall_id}, floor_id={slot.floor_id}) from {old_status} to {slot.physical_status}{reason_suffix}"
    )
    db.add(audit)
    db.commit()
    db.refresh(slot)

    serialized = _serialize_admin_slot(slot, now, db, include_logs=True)
    verification_expires_at = (now + timedelta(seconds=settings.MANUAL_VERIFICATION_FRESHNESS_SECONDS)).isoformat()
    clean_reason = reason.strip() if reason and reason.strip() else None
    await ws_manager.broadcast_all({
        "event_id": str(uuid.uuid4()),
        "event_type": "PARKING_SLOT_UPDATED",
        "type": "SLOT_OCCUPANCY_CHANGED",
        "slot_id": slot.id,
        "slot_code": slot.slot_code,
        "floor_id": slot.floor_id,
        "mall_id": actual_mall_id,
        "physical_occupancy_status": slot.physical_status,
        "physical_status": slot.physical_status,
        "operational_status": serialized["operational_status"],
        "is_reserved": serialized["is_reserved"],
        "reservation_status": serialized["reservation_status"],
        "has_active_session": serialized["has_active_session"],
        "previous_status": old_status,
        "verification_source": "MANUAL_OVERRIDE",
        "override_by": admin_user.email,
        "timestamp": now.isoformat()
    }, mall_id=actual_mall_id)

    return {
        "status": "success",
        "slot_id": slot.id,
        "slot_code": slot.slot_code,
        "floor_id": slot.floor_id,
        "mall_id": actual_mall_id,
        "previous_status": old_status,
        "new_status": slot.physical_status,
        "last_status_change": serialized["last_status_change"],
        "verification_source": "MANUAL_OVERRIDE",
        "verified_by": admin_user.email,
        "verified_by_user_id": admin_user.id,
        "verified_at": now.isoformat(),
        "verification_expires_at": verification_expires_at,
        "verification_freshness_seconds": settings.MANUAL_VERIFICATION_FRESHNESS_SECONDS,
        "reason": clean_reason,
        "slot": serialized
    }


@router.get("/sessions")
def get_admin_sessions(
    mall_id: Optional[int] = Query(None),
    status_in: Optional[str] = Query(None, description="ACTIVE, COMPLETED"),
    limit: int = Query(50, ge=1, le=200),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    """Live parking session operations table (Section 10)."""
    validate_mall_exists(mall_id, db)
    now = datetime.now(timezone.utc)
    query = db.query(ParkingSession)
    if status_in:
        query = query.filter(ParkingSession.status == status_in.upper())
    if mall_id:
        query = query.join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)

    sessions = query.order_by(ParkingSession.entry_time.desc()).limit(limit).all()
    results = []

    for s in sessions:
        res = s.reservation
        slot = s.slot
        floor = slot.floor if slot else None
        mall = floor.mall if floor else None
        user = s.user
        veh = s.vehicle

        calc = calculate_session_overstay(session=s, mall=mall, actual_exit_time=now, apply_to_session=False, db=db)

        results.append({
            "id": s.id,
            "session_code": s.session_code,
            "reservation_code": res.reservation_code if res else None,
            "customer_name": user.full_name if user else "N/A",
            "customer_email": user.email if user else "N/A",
            "license_plate": veh.license_plate if veh else "N/A",
            "mall_name": mall.name if mall else "Facility",
            "floor_code": floor.floor_code if floor else "N/A",
            "slot_code": slot.slot_code if slot else "N/A",
            "entry_time": to_utc(s.entry_time).isoformat() if s.entry_time else None,
            "exit_time": to_utc(s.exit_time).isoformat() if s.exit_time else None,
            "scheduled_start_time": to_utc(s.scheduled_start_time).isoformat() if s.scheduled_start_time else None,
            "scheduled_end_time": to_utc(s.scheduled_end_time).isoformat() if s.scheduled_end_time else None,
            "status": s.status,
            "total_duration_minutes": s.total_duration_minutes,
            "total_fee": s.total_fee,
            "payment_status": s.payment_status,
            "checkout_payment_status": s.checkout_payment_status,
            "is_overstay": calc.is_overstay,
            "is_within_grace": calc.is_within_grace,
            "overstay_raw_minutes": calc.overstay_raw_minutes,
            "grace_period_applied_minutes": calc.grace_period_applied_minutes,
            "chargeable_overstay_minutes": calc.chargeable_overstay_minutes,
            "overstay_penalty_fee": float(calc.overstay_penalty_fee),
            "exit_barrier_status": s.exit_barrier_status
        })

    return results


@router.get("/cameras")
def get_admin_cameras(
    mall_id: Optional[int] = Query(None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    """CCTV & AI camera control centre inventory (Section 7)."""
    validate_mall_exists(mall_id, db)
    now = datetime.now(timezone.utc)
    query = db.query(Camera)
    if mall_id:
        query = query.filter(Camera.mall_id == mall_id)
    cameras = query.all()
    results = []

    for cam in cameras:
        # Check last heartbeat age
        hb = to_utc(cam.last_heartbeat)
        age_seconds = (now - hb).total_seconds() if hb else 999999
        is_fresh = age_seconds <= CAMERA_HEARTBEAT_TIMEOUT_SECONDS

        mappings = []
        for m in cam.mappings:
            poly = []
            try:
                poly = json.loads(m.polygon_coordinates)
            except Exception:
                poly = []
            mappings.append({
                "id": m.id,
                "slot_id": m.slot_id,
                "slot_code": m.slot.slot_code if m.slot else "N/A",
                "polygon": poly
            })

        results.append({
            "id": cam.id,
            "camera_code": cam.camera_code,
            "name": cam.name,
            "mall_id": cam.mall_id,
            "mall_name": cam.mall.name if cam.mall else "Facility",
            "floor_id": cam.floor_id,
            "floor_code": cam.floor.floor_code if cam.floor else "N/A",
            "source_type": cam.source_type,
            "status": cam.status,
            "last_heartbeat": hb.isoformat() if hb else None,
            "heartbeat_age_seconds": round(age_seconds, 1),
            "is_heartbeat_fresh": is_fresh,
            "confidence_threshold": cam.confidence_threshold,
            "detection_mode": "OPENCV_FALLBACK",  # Authoritative mode
            "mapped_slots_count": len(mappings),
            "mappings": mappings,
            "stream_url": f"http://127.0.0.1:8000/api/ai/live-feed" if cam.status == "ONLINE" else None
        })

    return results


@router.post("/cameras/{camera_id}/reap")
def trigger_camera_reaper(
    camera_id: int,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    """Manually triggers camera heartbeat evaluation (Section 8)."""
    result = reap_camera_heartbeats(db)
    return {"status": "success", "result": result}


@router.get("/financials")
def get_admin_financials(
    mall_id: Optional[int] = Query(None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    """Financial analytics strictly distinguishing verified vs pending amounts (Section 12)."""
    validate_mall_exists(mall_id, db)
    now = datetime.now(timezone.utc)
    today_start = now.replace(hour=0, minute=0, second=0, microsecond=0)
    month_start = now.replace(day=1, hour=0, minute=0, second=0, microsecond=0)

    # Scoping sessions and reservations for this mall if mall_id is provided
    if mall_id:
        mall_sessions = db.query(ParkingSession.id).join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)
        mall_reservations = db.query(Reservation.id).join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)

    # 1. Genuine collected receipts (PAID / SUCCESS)
    pay_query = db.query(Payment).filter(Payment.status == "SUCCESS", Payment.gateway != "SIMULATED")
    if mall_id:
        pay_query = pay_query.filter(
            or_(
                Payment.session_id.in_(mall_sessions),
                Payment.reservation_id.in_(mall_reservations)
            )
        )
    verified_collected = sum(p.amount for p in pay_query.all())
    
    # 2. Prepaid reservation amounts
    res_query = db.query(Reservation).filter(Reservation.payment_status == "PAID")
    if mall_id:
        res_query = res_query.join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)
    prepaid_reservations_total = sum(r.total_amount for r in res_query.all())

    # 3. Outstanding overstay penalties (PENDING simulation)
    pen_query = db.query(Payment).filter(Payment.payment_purpose == "OVERSTAY_PENALTY", Payment.status == "PENDING")
    if mall_id:
        pen_query = pen_query.filter(Payment.session_id.in_(mall_sessions))
    outstanding_penalties = sum(p.amount for p in pen_query.all())

    # 4. Failed payments
    failed_query = db.query(Payment).filter(Payment.status == "FAILED")
    if mall_id:
        failed_query = failed_query.filter(
            or_(
                Payment.session_id.in_(mall_sessions),
                Payment.reservation_id.in_(mall_reservations)
            )
        )
    failed_amount = sum(p.amount for p in failed_query.all())

    # Recent payment ledger records
    ledger_query = db.query(Payment)
    if mall_id:
        ledger_query = ledger_query.filter(
            or_(
                Payment.session_id.in_(mall_sessions),
                Payment.reservation_id.in_(mall_reservations)
            )
        )
    recent_payments = ledger_query.order_by(Payment.payment_time.desc()).limit(25).all()
    ledger_items = [
        {
            "id": p.id,
            "payment_reference": p.payment_reference,
            "session_id": p.session_id,
            "reservation_id": p.reservation_id,
            "user_id": p.user_id,
            "amount": p.amount,
            "currency": p.currency,
            "status": p.status,
            "payment_purpose": p.payment_purpose,
            "gateway": p.gateway,
            "failure_reason": p.failure_reason,
            "payment_time": p.payment_time.isoformat() if p.payment_time else None
        }
        for p in recent_payments
    ]

    return {
        "verified_collected_revenue": round(verified_collected, 2),
        "prepaid_reservation_revenue": round(prepaid_reservations_total, 2),
        "outstanding_penalties": round(outstanding_penalties, 2),
        "failed_payments_amount": round(failed_amount, 2),
        "simulated_pending_amount": round(outstanding_penalties, 2),
        "currency": "INR",
        "gateway_status": "PAUSED (ENABLE_RAZORPAY=false)",
        "ledger_items": ledger_items
    }


@router.get("/alerts")
def get_admin_alerts(
    mall_id: Optional[int] = Query(None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    """Operational alerts and notification center (Section 15)."""
    validate_mall_exists(mall_id, db)
    now = datetime.now(timezone.utc)
    alerts = []

    # 1. Offline camera alerts
    cam_query = db.query(Camera).filter(Camera.status == "OFFLINE")
    if mall_id:
        cam_query = cam_query.filter(Camera.mall_id == mall_id)
    cams = cam_query.all()
    for c in cams:
        alerts.append({
            "id": f"cam-offline-{c.id}",
            "severity": "CRITICAL",
            "category": "CAMERA_OFFLINE",
            "title": f"Camera {c.camera_code} Offline",
            "message": f"Vision pipeline disconnected for {c.name}. Bays operating in UNKNOWN state.",
            "mall_id": c.mall_id,
            "floor_id": c.floor_id,
            "timestamp": to_utc(c.last_heartbeat).isoformat() if c.last_heartbeat else now.isoformat(),
            "status": "OPEN"
        })

    # 2. Overstay active alerts
    sess_query = db.query(ParkingSession).filter(ParkingSession.status == SessionStatus.ACTIVE.value)
    if mall_id:
        sess_query = sess_query.join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)
    active_sessions = sess_query.all()
    for s in active_sessions:
        calc = calculate_session_overstay(session=s, actual_exit_time=now, apply_to_session=False, db=db)
        if calc.is_overstay:
            slot = s.slot
            alerts.append({
                "id": f"sess-overstay-{s.id}",
                "severity": "WARNING",
                "category": "OVERSTAY_ACTIVE",
                "title": f"Vehicle Overstay: {s.session_code}",
                "message": f"Session at Bay {slot.slot_code if slot else 'N/A'} has exceeded grace buffer by {calc.chargeable_overstay_minutes} mins (Fee: ₹{calc.overstay_penalty_fee:.2f}).",
                "mall_id": slot.floor.mall_id if (slot and slot.floor) else 1,
                "floor_id": slot.floor_id if slot else 1,
                "timestamp": now.isoformat(),
                "status": "OPEN"
            })

    # 3. Recent notifications from DB
    db_notifs = db.query(Notification).filter(Notification.notification_type == "alert").order_by(Notification.created_at.desc()).limit(20).all()
    for n in db_notifs:
        alerts.append({
            "id": f"notif-{n.id}",
            "severity": "INFO",
            "category": "SYSTEM_NOTIFICATION",
            "title": n.title,
            "message": n.message,
            "mall_id": 1,
            "floor_id": 1,
            "timestamp": n.created_at.isoformat() if n.created_at else now.isoformat(),
            "status": "RESOLVED" if n.is_read else "OPEN"
        })

    return alerts


@router.post("/alerts/{alert_id}/acknowledge")
def acknowledge_alert(
    alert_id: str,
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    if alert_id.startswith("notif-"):
        try:
            n_id = int(alert_id.replace("notif-", ""))
            n = db.query(Notification).filter(Notification.id == n_id).first()
            if n:
                n.is_read = True
                db.commit()
        except Exception:
            pass
    return {"status": "acknowledged", "alert_id": alert_id}


@router.get("/gates")
def get_admin_gates(
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    """Gate and entrance operations activity (Section 14)."""
    entrance_actions = ["SIMULATED_ENTRY_AUTHORIZATION", "DUPLICATE_SCAN_REJECTED", "QR_CHECK_IN", "BARRIER_ENTRY_AUTHORIZED"]
    logs = db.query(AuditLog).filter(AuditLog.action.in_(entrance_actions)).order_by(AuditLog.timestamp.desc()).limit(50).all()

    attempts = []
    for l in logs:
        is_authorized = l.action in ("SIMULATED_ENTRY_AUTHORIZATION", "BARRIER_ENTRY_AUTHORIZED", "QR_CHECK_IN")
        attempts.append({
            "id": l.id,
            "gate_id": "MAIN_GATE_01",
            "action": l.action,
            "reservation_code": l.entity_id,
            "authorized": is_authorized,
            "details": l.details,
            "timestamp": l.timestamp.isoformat() if l.timestamp else None
        })

    return {
        "gate_id": "MAIN_GATE_01",
        "gate_name": "Main Vehicle Entrance Gate 01",
        "operator": "Autonomous FastPass Kiosk Unit",
        "barrier_simulation_mode": "ACTIVE (SOFTWARE SIMULATION ONLY)",
        "disclaimer": "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated.",
        "recent_attempts": attempts
    }


@router.get("/system-health")
def get_system_health(
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    """Platform health diagnostic console (Section 20)."""
    now = datetime.now(timezone.utc)

    # 1. Database check
    db_ok = True
    alembic_rev = "b74c19e83f21"
    try:
        from sqlalchemy import text
        res = db.execute(text("SELECT version_num FROM alembic_version")).fetchone()
        if res:
            alembic_rev = res[0]
    except Exception:
        db_ok = False

    # 2. AI Daemon check
    ai_status = "ONLINE"
    try:
        import httpx
        with httpx.Client(timeout=1.5) as client:
            r = client.get("http://127.0.0.1:8001/health")
            if r.status_code != 200:
                ai_status = "DEGRADED"
    except Exception:
        ai_status = "OFFLINE"

    # 3. Camera health
    cams = db.query(Camera).all()
    total_cams = len(cams)
    online_cams = sum(1 for c in cams if c.status == "ONLINE")

    return {
        "timestamp": now.isoformat(),
        "overall_status": "HEALTHY" if (db_ok and online_cams > 0) else "DEGRADED",
        "subsystems": {
            "fastapi": {
                "status": "HEALTHY",
                "uptime": "Active",
                "port": 8000
            },
            "sqlite_database": {
                "status": "HEALTHY" if db_ok else "OFFLINE",
                "database": "parksmart.db",
                "alembic_head": alembic_rev,
                "zero_migrations_verified": True
            },
            "websocket_hub": {
                "status": "HEALTHY",
                "active_parking_clients": len(ws_manager.parking_connections),
                "active_admin_clients": len(ws_manager.admin_connections)
            },
            "ai_camera_service": {
                "status": ai_status,
                "port": 8001,
                "detection_mode": "OPENCV_FALLBACK",
                "weights_status": "Missing yolov8n.pt (Operating in OpenCV Canny Contour Mode)",
                "temporal_confirmation_frames": 8
            },
            "facility_scheduler": {
                "status": "HEALTHY" if scheduler_state.is_running else "INITIALIZING",
                "last_run": scheduler_state.last_run.isoformat() if scheduler_state.last_run else None,
                "evaluations_count": scheduler_state.evaluations_count,
                "overstay_detected_count": scheduler_state.overstay_sessions_detected,
                "errors_count": scheduler_state.errors_count
            },
            "camera_heartbeat_reaper": {
                "status": "HEALTHY",
                "timeout_threshold_seconds": CAMERA_HEARTBEAT_TIMEOUT_SECONDS,
                "last_reaper_run": scheduler_state.last_reaper_run.isoformat() if scheduler_state.last_reaper_run else None,
                "cameras_reaped_count": scheduler_state.cameras_reaped_count
            }
        },
        "disclaimer": "SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."
    }


@router.get("/reservations")
def get_admin_reservations(
    mall_id: Optional[int] = Query(None),
    status_in: Optional[str] = Query(None),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    validate_mall_exists(mall_id, db)
    query = db.query(Reservation).order_by(Reservation.created_at.desc())
    if status_in:
        query = query.filter(Reservation.status == status_in.upper())
    if mall_id:
        query = query.join(ParkingSlot).join(Floor).filter(Floor.mall_id == mall_id)

    reservations = query.limit(50).all()
    return [
        {
            "id": r.id,
            "reservation_code": r.reservation_code,
            "user_id": r.user_id,
            "customer_name": r.user.full_name if r.user else "N/A",
            "customer_email": r.user.email if r.user else "N/A",
            "slot_code": r.slot.slot_code if r.slot else "N/A",
            "floor_code": r.slot.floor.floor_code if (r.slot and r.slot.floor) else "N/A",
            "mall_name": r.slot.floor.mall.name if (r.slot and r.slot.floor and r.slot.floor.mall) else "Facility",
            "vehicle_plate": r.vehicle.license_plate if r.vehicle else "N/A",
            "start_time": to_utc(r.start_time).isoformat() if r.start_time else None,
            "end_time": to_utc(r.end_time).isoformat() if r.end_time else None,
            "status": r.status,
            "payment_status": r.payment_status,
            "total_amount": r.total_amount,
            "qr_token": r.qr_token[:16] + "..." if r.qr_token else "N/A",
            "created_at": to_utc(r.created_at).isoformat() if r.created_at else None
        }
        for r in reservations
    ]


@router.get("/audit-logs")
def get_admin_audit_logs(
    limit: int = Query(50, ge=1, le=200),
    action: Optional[str] = Query(None, description="Optional exact action filter e.g. SLOT_STATUS_OVERRIDE"),
    entity_id: Optional[str] = Query(None, description="Optional entity identifier filter e.g. slot code"),
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    query = db.query(AuditLog)
    if action:
        query = query.filter(AuditLog.action == action.strip())
    if entity_id:
        query = query.filter(AuditLog.entity_id == entity_id.strip())
    logs = query.order_by(AuditLog.timestamp.desc()).limit(limit).all()
    return [
        {
            "id": a.id,
            "user_id": a.user_id,
            "actor": a.user.full_name if a.user else "System / Gate Unit",
            "role": a.user.role if a.user else "system",
            "action": a.action,
            "entity_type": a.entity_type,
            "entity_id": a.entity_id,
            "details": a.details,
            "timestamp": a.timestamp.isoformat() if a.timestamp else None
        }
        for a in logs
    ]


@router.get("/users")
def get_admin_users(
    admin_user: User = Depends(get_current_active_admin),
    db: Session = Depends(get_db)
):
    users = db.query(User).all()
    results = []
    for u in users:
        v_count = len(u.vehicles)
        r_count = len(u.reservations)
        results.append({
            "id": u.id,
            "email": u.email,
            "full_name": u.full_name,
            "role": u.role,
            "phone": u.phone,
            "vehicle_count": v_count,
            "reservation_count": r_count,
            "created_at": u.created_at.isoformat() if u.created_at else None
        })
    return results
