import asyncio
import logging
import math
from datetime import datetime, timezone, timedelta
from decimal import Decimal
from typing import Dict, Any, Optional, List
from sqlalchemy.orm import Session

from backend.app.core.config import settings
from backend.app.database.session import SessionLocal
from backend.app.models.entities import (
    Camera, CameraSlotMapping, ParkingSlot, Reservation, ParkingSession,
    Notification, AuditLog, PhysicalStatus, SessionStatus, ReservationStatus, Mall
)
from backend.app.services.occupancy_freshness_service import (
    expire_stale_manual_verifications,
    resolve_system_admin_user_id,
    to_utc_naive,
    transition_camera_slots_to_unknown,
)
from backend.app.services.penalty_service import calculate_session_overstay, to_utc
from backend.app.websocket.manager import ws_manager

logger = logging.getLogger("parksmart.scheduler")

CAMERA_HEARTBEAT_TIMEOUT_SECONDS = settings.CAMERA_HEARTBEAT_TIMEOUT_SECONDS
SCHEDULER_INTERVAL_SECONDS = 15

class FacilitySchedulerState:
    def __init__(self):
        self.is_running = False
        self.last_run: Optional[datetime] = None
        self.last_reaper_run: Optional[datetime] = None
        self.evaluations_count: int = 0
        self.cameras_reaped_count: int = 0
        self.overstay_sessions_detected: int = 0
        self.errors_count: int = 0
        self.last_error: Optional[str] = None
        self._sent_milestones: Dict[str, set] = {}  # session_code -> set of milestones

scheduler_state = FacilitySchedulerState()


def reap_camera_heartbeats(db: Session) -> Dict[str, Any]:
    """
    Checks camera heartbeats and transitions stale cameras (>60s) to OFFLINE.
    Expires stale unconfirmed MANUAL_OVERRIDE verifications beyond MANUAL_VERIFICATION_FRESHNESS_SECONDS.
    Preserves MAINTENANCE bays and active sessions, transitioning untrusted bays to UNKNOWN.
    """
    now = datetime.now(timezone.utc)
    now_naive = to_utc_naive(now) or now.replace(tzinfo=None)
    timeout_sec = settings.CAMERA_HEARTBEAT_TIMEOUT_SECONDS
    cutoff = now_naive - timedelta(seconds=timeout_sec)

    reaped_cameras = []
    recovered_cameras = []
    transitioned_unknown_slots: List[Dict[str, Any]] = []
    sys_uid = resolve_system_admin_user_id(db)

    # 1. Identify stale online cameras (compare naive UTC reliably against SQLite timestamps)
    online_cameras = db.query(Camera).filter(Camera.status == "ONLINE").all()
    stale_cameras = [
        c for c in online_cameras
        if c.last_heartbeat is not None and to_utc_naive(c.last_heartbeat) < cutoff
    ]

    for cam in stale_cameras:
        cam.status = "OFFLINE"
        reaped_cameras.append(cam.camera_code)
        scheduler_state.cameras_reaped_count += 1

        if sys_uid is not None:
            db.add(AuditLog(
                user_id=sys_uid,
                action="CAMERA_HEARTBEAT_TIMEOUT",
                entity_type="Camera",
                entity_id=cam.camera_code,
                details=f"Camera {cam.camera_code} missed heartbeats for >{timeout_sec}s. Status set to OFFLINE."
            ))
            db.add(Notification(
                user_id=sys_uid,
                title="Camera Offline Warning",
                message=f"Vision sensor {cam.camera_code} (Mall #{cam.mall_id}, Floor #{cam.floor_id}) has timed out. Monitored bays classified UNKNOWN.",
                notification_type="alert"
            ))

        # Protect mapped bays: if bay is not MAINTENANCE and has no active reservation/session, mark UNKNOWN
        transitioned = transition_camera_slots_to_unknown(
            db, cam, now=now_naive, source_tag="CAMERA_HEARTBEAT_TIMEOUT"
        )
        transitioned_unknown_slots.extend(transitioned)

    # 2. Check for recovered cameras that are marked OFFLINE but received a fresh heartbeat
    offline_cameras = db.query(Camera).filter(Camera.status == "OFFLINE").all()
    online_again = [
        c for c in offline_cameras
        if c.last_heartbeat is not None and to_utc_naive(c.last_heartbeat) >= cutoff
    ]

    for cam in online_again:
        cam.status = "ONLINE"
        recovered_cameras.append(cam.camera_code)

        if sys_uid is not None:
            db.add(AuditLog(
                user_id=sys_uid,
                action="CAMERA_RECOVERED",
                entity_type="Camera",
                entity_id=cam.camera_code,
                details=f"Camera {cam.camera_code} recovered and is reporting fresh heartbeats. Status set to ONLINE."
            ))
            db.add(Notification(
                user_id=sys_uid,
                title="Camera Reconnected",
                message=f"Vision sensor {cam.camera_code} has recovered and resumed live streaming.",
                notification_type="alert"
            ))

    # 3. Expire stale manual verifications back to UNKNOWN if unconfirmed beyond TTL
    expired_manual = expire_stale_manual_verifications(db, now=now_naive)
    transitioned_unknown_slots.extend(expired_manual)

    if reaped_cameras or recovered_cameras or expired_manual:
        db.commit()

    return {
        "reaped": reaped_cameras,
        "recovered": recovered_cameras,
        "expired_manual_verifications": expired_manual,
        "transitioned_unknown_slots": transitioned_unknown_slots,
        "evaluated_at": now.isoformat()
    }


def monitor_active_overstays(db: Session) -> Dict[str, Any]:
    """
    Evaluates all active parking sessions independently of mobile client activity.
    Identifies approaching expiry, grace period, and overstay transitions.
    Deduplicates notifications across process restarts.
    """
    now = datetime.now(timezone.utc)
    active_sessions = db.query(ParkingSession).filter(
        ParkingSession.status == SessionStatus.ACTIVE.value
    ).all()

    overstay_count = 0
    grace_count = 0
    expiring_soon_count = 0

    for s in active_sessions:
        res = s.reservation
        slot = s.slot
        floor = slot.floor if slot else None
        mall = floor.mall if floor else None

        # Calculate live overstay
        calc = calculate_session_overstay(
            session=s,
            mall=mall,
            actual_exit_time=now,
            apply_to_session=True,
            db=db
        )

        milestones = scheduler_state._sent_milestones.setdefault(s.session_code, set())

        # 1. Approaching Expiry Check (within 10 minutes of scheduled end)
        sched_end = to_utc(s.scheduled_end_time or (res.end_time if res else None))
        if sched_end and now < sched_end:
            mins_left = (sched_end - now).total_seconds() / 60.0
            if mins_left <= 10.0 and "EXPIRING_SOON" not in milestones:
                milestones.add("EXPIRING_SOON")
                expiring_soon_count += 1
                notif = Notification(
                    user_id=s.user_id,
                    title="Parking Window Expiring Soon",
                    message=f"Your scheduled parking at {mall.name if mall else 'Facility'} (Bay {slot.slot_code if slot else 'N/A'}) ends in {math.ceil(mins_left)} mins. Prepare to depart.",
                    notification_type="session"
                )
                db.add(notif)

        # 2. Grace Period Transition
        if calc.is_within_grace:
            grace_count += 1
            if "GRACE_PERIOD_ACTIVE" not in milestones:
                milestones.add("GRACE_PERIOD_ACTIVE")
                grace_mins_left = max(0, calc.grace_period_minutes - calc.overstay_raw_minutes)
                notif = Notification(
                    user_id=s.user_id,
                    title="Grace Period Active",
                    message=f"Your scheduled booking has ended. You have a {calc.grace_period_minutes}-minute grace buffer ({grace_mins_left} min remaining) to depart without penalty.",
                    notification_type="session"
                )
                db.add(notif)

        # 3. Overstay Active
        if calc.is_overstay and calc.overstay_penalty_fee > Decimal("0.00"):
            overstay_count += 1
            scheduler_state.overstay_sessions_detected += 1
            if "OVERSTAY_ALERT" not in milestones:
                milestones.add("OVERSTAY_ALERT")
                notif = Notification(
                    user_id=s.user_id,
                    title="Overstay Fee Notice",
                    message=f"Grace period has expired for session {s.session_code}. Overstay fee is being calculated at ₹{calc.overstay_penalty_rate:.2f} per {calc.overstay_interval_minutes} mins.",
                    notification_type="penalty"
                )
                db.add(notif)

    db.commit()

    return {
        "active_evaluated": len(active_sessions),
        "overstay_count": overstay_count,
        "grace_count": grace_count,
        "expiring_soon_count": expiring_soon_count,
        "evaluated_at": now.isoformat()
    }


async def run_scheduler_iteration(db: Session) -> Dict[str, Any]:
    """Execute one iteration of camera heartbeat reaping and, when enabled, overstay monitoring."""
    reaper_res = reap_camera_heartbeats(db)
    scheduler_state.last_reaper_run = datetime.now(timezone.utc)
    if reaper_res["reaped"] or reaper_res["recovered"] or reaper_res.get("expired_manual_verifications"):
        logger.info(
            "Camera/Freshness Reaper Event: Reaped=%s, Recovered=%s, ExpiredManual=%s",
            reaper_res["reaped"],
            reaper_res["recovered"],
            len(reaper_res.get("expired_manual_verifications") or []),
        )
        await ws_manager.broadcast_admin_update({
            "event_type": "CAMERA_HEALTH_TELEMETRY",
            "type": "CAMERA_HEALTH_TELEMETRY",
            "reaped": reaper_res["reaped"],
            "recovered": reaper_res["recovered"],
            "expired_manual_count": len(reaper_res.get("expired_manual_verifications") or []),
            "timestamp": reaper_res["evaluated_at"]
        }, scope_type="GLOBAL_SYSTEM")
        for item in reaper_res.get("transitioned_unknown_slots") or []:
            await ws_manager.broadcast_all({
                "event_type": "PARKING_SLOT_UPDATED",
                "type": "SLOT_OCCUPANCY_CHANGED",
                "slot_id": item["slot_id"],
                "slot_code": item["slot_code"],
                "floor_id": item["floor_id"],
                "mall_id": item.get("mall_id"),
                "physical_status": PhysicalStatus.UNKNOWN.value,
                "physical_occupancy_status": PhysicalStatus.UNKNOWN.value,
                "previous_status": item.get("previous_status"),
                "timestamp": reaper_res["evaluated_at"],
            }, mall_id=item.get("mall_id"))

    overstay_res = None
    if settings.ENABLE_BACKGROUND_OVERSTAY_MONITOR:
        overstay_res = monitor_active_overstays(db)
        scheduler_state.last_run = datetime.now(timezone.utc)
        scheduler_state.evaluations_count += 1

        if overstay_res["overstay_count"] > 0:
            await ws_manager.broadcast_admin_update({
                "event_type": "OVERSTAY_MONITOR_UPDATE",
                "type": "OVERSTAY_MONITOR_UPDATE",
                "active_count": overstay_res["active_evaluated"],
                "overstay_count": overstay_res["overstay_count"],
                "timestamp": overstay_res["evaluated_at"]
            }, scope_type="GLOBAL_SYSTEM")

    return {"reaper": reaper_res, "overstay": overstay_res}


async def scheduler_background_loop():
    """Continuous background loop executing camera reaper and overstay monitor."""
    logger.info("Starting ParkSmart background facility scheduler loop...")
    scheduler_state.is_running = True

    while scheduler_state.is_running:
        try:
            db = SessionLocal()
            try:
                await run_scheduler_iteration(db)
            finally:
                db.close()
        except Exception as e:
            scheduler_state.errors_count += 1
            scheduler_state.last_error = str(e)
            logger.error(f"Error in scheduler background loop: {e}", exc_info=True)

        await asyncio.sleep(SCHEDULER_INTERVAL_SECONDS)
