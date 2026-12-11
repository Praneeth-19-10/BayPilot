import os
import asyncio
import uuid
from datetime import datetime, timezone
from fastapi import APIRouter, Depends, HTTPException, status, Response
from fastapi.responses import StreamingResponse
from sqlalchemy.orm import Session
from backend.app.database.session import get_db
from backend.app.core.dependencies import verify_ai_service_key
from backend.app.models.entities import (
    OccupancyLog, PhysicalStatus, Reservation, ReservationStatus,
    ParkingSession, SessionStatus
)
from backend.app.schemas.schemas import OccupancyEventSchema, OccupancyBatchEventSchema
from backend.app.services.ai_ingestion_service import (
    resolve_and_authorize_camera_slot,
    validate_confidence,
    validate_frame_timestamp,
    validate_occupancy_state,
)
from backend.app.websocket.manager import ws_manager

router = APIRouter(prefix="/api/ai", tags=["AI Computer Vision Events"])

LATEST_FRAME_PATH = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", "..", "..", "ai", "latest_frame.jpg"))

@router.post("/occupancy-events")
async def process_occupancy_event(
    event: OccupancyEventSchema,
    authorized: bool = Depends(verify_ai_service_key),
    db: Session = Depends(get_db)
):
    now = datetime.now(timezone.utc)

    # 1. Timestamp freshness/skew, explicit state, and finite confidence bounds
    validate_frame_timestamp(event.frame_timestamp, now)
    new_status = validate_occupancy_state(event.occupancy_state)
    confidence_val = validate_confidence(event.confidence)

    # 2. Authorize registered/active camera, mall/floor ownership, active slot, and CameraSlotMapping
    camera, floor, mall, slot, _mapping = resolve_and_authorize_camera_slot(
        db,
        camera_code=event.camera_code,
        slot_code=event.slot_code,
        specified_mall_id=event.mall_id,
        specified_floor_id=event.floor_id,
    )

    old_status = slot.physical_status

    # 3. Administrative Maintenance Protection
    # Camera events must never overwrite an administrative MAINTENANCE lock.
    if old_status == PhysicalStatus.MAINTENANCE.value:
        return {
            "status": "rejected",
            "reason": "ADMIN_MAINTENANCE_LOCK",
            "message": f"Slot {slot.slot_code} is under administrative MAINTENANCE. Camera occupancy events are rejected to protect maintenance lock.",
            "slot_code": slot.slot_code,
            "physical_status": slot.physical_status,
            "changed": False
        }

    # 4. Active Reservation and Active Session Protection
    # Camera AVAILABLE observations must never clear a bay with an active customer reservation or session.
    if new_status == PhysicalStatus.AVAILABLE.value:
        active_res = db.query(Reservation).filter(
            Reservation.slot_id == slot.id,
            Reservation.status.in_([ReservationStatus.CONFIRMED.value, ReservationStatus.CHECKED_IN.value]),
            Reservation.end_time > now
        ).first()
        if active_res:
            return {
                "status": "rejected",
                "reason": "ACTIVE_RESERVATION_PROTECTION",
                "message": f"Slot {slot.slot_code} has active reservation #{active_res.id} ({active_res.status}). Camera AVAILABLE event rejected.",
                "slot_code": slot.slot_code,
                "physical_status": slot.physical_status,
                "changed": False
            }

        active_session = db.query(ParkingSession).filter(
            ParkingSession.slot_id == slot.id,
            ParkingSession.status == SessionStatus.ACTIVE.value
        ).first()
        if active_session:
            return {
                "status": "rejected",
                "reason": "ACTIVE_SESSION_PROTECTION",
                "message": f"Slot {slot.slot_code} has active parking session #{active_session.id} ({active_session.session_code}). Camera AVAILABLE event rejected.",
                "slot_code": slot.slot_code,
                "physical_status": slot.physical_status,
                "changed": False
            }

    # 5. Apply validated change atomically (commit-before-broadcast ordering)
    status_changed = (old_status != new_status)
    camera.last_heartbeat = now

    if status_changed:
        slot.physical_status = new_status
        slot.last_status_change = now

        log = OccupancyLog(
            slot_id=slot.id,
            camera_id=camera.id,
            previous_status=old_status,
            new_status=new_status,
            confidence=confidence_val,
            detection_source="AI_YOLO",
            triggered_at=now
        )
        db.add(log)
        try:
            db.commit()
        except Exception:
            db.rollback()
            raise

        # Check active reservation status for broadcast metadata
        active_res = db.query(Reservation).filter(
            Reservation.slot_id == slot.id,
            Reservation.status.in_([ReservationStatus.CONFIRMED.value, ReservationStatus.CHECKED_IN.value]),
            Reservation.end_time > now
        ).first()

        broadcast_data = {
            "event_id": str(uuid.uuid4()),
            "event_type": "PARKING_SLOT_UPDATED",
            "type": "SLOT_OCCUPANCY_CHANGED",
            "slot_id": slot.id,
            "slot_code": slot.slot_code,
            "floor_id": floor.id,
            "mall_id": mall.id,
            "physical_occupancy_status": new_status,
            "physical_status": new_status,
            "previous_status": old_status,
            "reservation_status": "RESERVED" if active_res else "AVAILABLE",
            "is_reserved": active_res is not None,
            "camera_code": camera.camera_code,
            "confidence": confidence_val,
            "timestamp": now.isoformat()
        }
        await ws_manager.broadcast_all(broadcast_data, mall_id=mall.id)
    else:
        try:
            db.commit()
        except Exception:
            db.rollback()
            raise

    return {
        "status": "success",
        "slot_code": slot.slot_code,
        "physical_status": slot.physical_status,
        "changed": status_changed
    }

@router.post("/batch-events")
async def process_batch_events(
    batch: OccupancyBatchEventSchema,
    authorized: bool = Depends(verify_ai_service_key),
    db: Session = Depends(get_db)
):
    results = []
    for ev in batch.events:
        if ev.camera_code.strip() != batch.camera_code.strip():
            results.append({
                "status": "rejected",
                "slot_code": ev.slot_code,
                "detail": {
                    "status": "rejected",
                    "reason": "CAMERA_BATCH_MISMATCH",
                    "message": f"Event camera_code '{ev.camera_code}' does not match batch camera_code '{batch.camera_code}'",
                }
            })
            continue
        try:
            res = await process_occupancy_event(ev, authorized=authorized, db=db)
            results.append(res)
        except HTTPException as e:
            db.rollback()
            results.append({
                "status": "rejected",
                "slot_code": ev.slot_code,
                "detail": e.detail
            })
    return {"processed": len(results), "events": results}

@router.get("/detections")
def get_recent_detections(limit: int = 20, db: Session = Depends(get_db)):
    logs = db.query(OccupancyLog).order_by(OccupancyLog.triggered_at.desc()).limit(limit).all()
    return [
        {
            "id": l.id,
            "slot_code": l.slot.slot_code if l.slot else "N/A",
            "camera_code": l.camera.camera_code if l.camera else "N/A",
            "previous_status": l.previous_status,
            "new_status": l.new_status,
            "confidence": l.confidence,
            "detection_source": l.detection_source,
            "triggered_at": l.triggered_at.isoformat()
        }
        for l in logs
    ]

@router.get("/live-snapshot")
def get_live_cctv_snapshot():
    """Returns the most recent annotated frame snapshot from the AI vision service"""
    if os.path.exists(LATEST_FRAME_PATH):
        try:
            with open(LATEST_FRAME_PATH, "rb") as f:
                content = f.read()
            return Response(content=content, media_type="image/jpeg", headers={"Cache-Control": "no-cache"})
        except Exception:
            pass
    raise HTTPException(status_code=404, detail="No frame captured yet")

async def mjpeg_frame_generator():
    """Generates an MJPEG boundary stream from the cached annotated frames"""
    while True:
        if os.path.exists(LATEST_FRAME_PATH):
            try:
                with open(LATEST_FRAME_PATH, "rb") as f:
                    frame = f.read()
                yield (b'--frame\r\n'
                       b'Content-Type: image/jpeg\r\n\r\n' + frame + b'\r\n')
            except Exception:
                pass
        await asyncio.sleep(0.08)

@router.get("/live-feed")
async def get_live_cctv_feed():
    """Streams live MJPEG video from the AI vision service through FastAPI"""
    return StreamingResponse(
        mjpeg_frame_generator(),
        media_type="multipart/x-mixed-replace; boundary=frame",
        headers={"Cache-Control": "no-cache, private"}
    )
