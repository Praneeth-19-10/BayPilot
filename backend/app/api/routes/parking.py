from datetime import datetime, timezone
from decimal import Decimal
from typing import List, Optional
from fastapi import APIRouter, Depends, HTTPException, status
from sqlalchemy.orm import Session
from backend.app.database.session import get_db
from backend.app.core.dependencies import get_current_user
from backend.app.models.entities import User, Reservation, ParkingSession, SessionStatus
from backend.app.schemas.schemas import (
    CheckInRequest, CheckInResponse, CheckOutRequest, CheckOutResponse,
    ParkingSessionResponse, ActiveSessionDetailResponse,
    EntranceValidationRequest, EntranceValidationResponse
)
from backend.app.services.parking_service import (
    validate_qr_and_check_in, process_check_out, validate_entrance_qr
)
from backend.app.services.penalty_service import calculate_session_overstay
from backend.app.websocket.manager import ws_manager

router = APIRouter(prefix="/api/parking", tags=["Parking Operations"])

def to_utc_aware(dt: Optional[datetime]) -> Optional[datetime]:
    """Ensure datetime has timezone.utc tzinfo attached so serializers produce explicit UTC timestamps (with trailing Z)."""
    if dt is None:
        return None
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)

@router.post("/validate-entrance-qr", response_model=EntranceValidationResponse)
async def validate_entrance(
    request: EntranceValidationRequest,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    import uuid
    result = validate_entrance_qr(db=db, request=request, user_id=current_user.id)

    mall_id = None
    if result.reservation_code:
        res = db.query(Reservation).filter(Reservation.reservation_code == result.reservation_code).first()
        if res and res.slot and res.slot.floor:
            mall_id = res.slot.floor.mall_id

    # Broadcast simulated barrier event over WebSockets for live entrance / kiosk displays
    await ws_manager.broadcast_all({
        "event_id": str(uuid.uuid4()),
        "event_type": "SIMULATED_BARRIER_EVENT",
        "type": "SIMULATED_ENTRY_AUTHORIZATION",
        "decision": result.decision,
        "authorized": result.authorized,
        "barrier_action": result.barrier_action,
        "gate_id": request.gate_id or "MAIN_GATE_01",
        "reservation_code": result.reservation_code,
        "slot_code": result.slot_code,
        "floor_code": result.floor_code,
        "mall_id": mall_id,
        "mall_name": result.mall_name,
        "vehicle_plate": result.vehicle_plate,
        "timestamp": result.server_timestamp.isoformat(),
        "disclaimer": result.disclaimer
    }, mall_id=mall_id)

    return result

@router.post("/check-in", response_model=CheckInResponse)
async def check_in(
    request: CheckInRequest,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    import uuid
    result = validate_qr_and_check_in(db=db, request=request, user_id=current_user.id)
    
    session_obj = db.query(ParkingSession).filter(ParkingSession.id == result.session_id).first()
    mall_id = session_obj.slot.floor.mall_id if (session_obj and session_obj.slot and session_obj.slot.floor) else None

    # Broadcast check-in event
    await ws_manager.broadcast_all({
        "event_id": str(uuid.uuid4()),
        "event_type": "PARKING_SESSION_STARTED",
        "type": "CHECK_IN_SUCCESS",
        "session_id": result.session_id,
        "session_code": result.session_code,
        "slot_code": result.slot_code,
        "floor_code": result.floor_code,
        "mall_id": mall_id,
        "barrier_open": True,
        "timestamp": result.entry_time.isoformat()
    }, mall_id=mall_id)

    return result

@router.post("/check-out", response_model=CheckOutResponse)
async def check_out(
    request: CheckOutRequest,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    import uuid
    result = process_check_out(db=db, request=request, user_id=current_user.id)

    session_obj = db.query(ParkingSession).filter(ParkingSession.id == result.session_id).first()
    mall_id = session_obj.slot.floor.mall_id if (session_obj and session_obj.slot and session_obj.slot.floor) else None

    # Broadcast check-out event
    await ws_manager.broadcast_all({
        "event_id": str(uuid.uuid4()),
        "event_type": "PARKING_SESSION_COMPLETED",
        "type": "CHECK_OUT_SUCCESS",
        "session_id": result.session_id,
        "session_code": result.session_code,
        "mall_id": mall_id,
        "duration_minutes": result.duration_minutes,
        "total_fee": result.total_fee,
        "overstay_penalty_fee": str(result.overstay_penalty_fee),
        "payment_status": result.payment_status,
        "timestamp": result.exit_time.isoformat()
    }, mall_id=mall_id)

    return result

@router.post("/sessions/{session_id}/checkout", response_model=CheckOutResponse)
async def check_out_by_session_id(
    session_id: int,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    import uuid
    request = CheckOutRequest(session_id=session_id)
    result = process_check_out(db=db, request=request, user_id=current_user.id)

    session_obj = db.query(ParkingSession).filter(ParkingSession.id == result.session_id).first()
    mall_id = session_obj.slot.floor.mall_id if (session_obj and session_obj.slot and session_obj.slot.floor) else None

    await ws_manager.broadcast_all({
        "event_id": str(uuid.uuid4()),
        "event_type": "PARKING_SESSION_COMPLETED",
        "type": "CHECK_OUT_SUCCESS",
        "session_id": result.session_id,
        "session_code": result.session_code,
        "mall_id": mall_id,
        "duration_minutes": result.duration_minutes,
        "total_fee": result.total_fee,
        "overstay_penalty_fee": str(result.overstay_penalty_fee),
        "payment_status": result.payment_status,
        "timestamp": result.exit_time.isoformat()
    }, mall_id=mall_id)

    return result

@router.get("/sessions", response_model=List[ParkingSessionResponse])
def get_user_sessions(
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    sessions = db.query(ParkingSession).filter(
        ParkingSession.user_id == current_user.id
    ).order_by(ParkingSession.entry_time.desc()).all()

    results = []
    for s in sessions:
        slot = s.slot
        floor = slot.floor if slot else None
        mall = floor.mall if floor else None
        veh = s.vehicle or (s.reservation.vehicle if s.reservation else None)
        results.append(
            ParkingSessionResponse(
                id=s.id,
                session_code=s.session_code,
                reservation_id=s.reservation_id,
                slot_id=s.slot_id,
                slot_code=slot.slot_code if slot else "N/A",
                floor_code=floor.floor_code if floor else "N/A",
                mall_name=mall.name if mall else "Mall Parking",
                user_id=s.user_id,
                entry_time=s.entry_time,
                exit_time=s.exit_time,
                status=s.status,
                total_duration_minutes=s.total_duration_minutes,
                total_fee=s.total_fee,
                payment_status=s.payment_status,
                vehicle_plate=veh.license_plate if veh else None
            )
        )
    return results

@router.get("/sessions/active", response_model=Optional[ActiveSessionDetailResponse])
def get_active_session(
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    s = db.query(ParkingSession).filter(
        ParkingSession.user_id == current_user.id,
        ParkingSession.status == SessionStatus.ACTIVE.value
    ).first()

    if not s:
        return None

    slot = s.slot
    floor = slot.floor if slot else None
    mall = floor.mall if floor else None
    res = (db.query(Reservation).filter(Reservation.id == s.reservation_id).first() if s.reservation_id else None) or s.reservation

    # Derive scheduled timing from reservation (with fallback to session)
    booked_end = (res.end_time if res and res.end_time else None) or s.scheduled_end_time
    sched_start = (res.start_time if res and res.start_time else None) or s.scheduled_start_time

    # Retrieve facility pricing policies (with safe defaults)
    grace_period = mall.grace_period_minutes if (mall and mall.grace_period_minutes is not None) else 15
    penalty_rate = mall.overstay_penalty_rate if (mall and mall.overstay_penalty_rate is not None) else Decimal("30.00")
    interval_min = mall.overstay_interval_minutes if (mall and mall.overstay_interval_minutes is not None) else 15
    base_rate = float(mall.base_hourly_rate) if (mall and mall.base_hourly_rate is not None) else 40.0

    # Live overstay and grace evaluation at authoritative server UTC time (apply_to_session=False, no DB mutation)
    server_now = datetime.now(timezone.utc)
    penalty_calc = calculate_session_overstay(
        session=s,
        mall=mall,
        actual_exit_time=server_now,
        apply_to_session=False,
        db=db
    )

    veh = s.vehicle or (res.vehicle if res else None)

    return ActiveSessionDetailResponse(
        id=s.id,
        session_code=s.session_code,
        reservation_id=s.reservation_id,
        slot_id=s.slot_id,
        slot_code=slot.slot_code if slot else "N/A",
        floor_code=floor.floor_code if floor else "N/A",
        mall_name=mall.name if mall else "Mall Parking",
        user_id=s.user_id,
        entry_time=to_utc_aware(s.entry_time),
        exit_time=to_utc_aware(s.exit_time),
        status=s.status,
        total_duration_minutes=s.total_duration_minutes,
        total_fee=s.total_fee,
        payment_status=s.payment_status,
        vehicle_plate=veh.license_plate if veh else None,
        # Step 4 Extended Fields (normalized to explicit UTC)
        booked_end_time=to_utc_aware(booked_end),
        scheduled_start_time=to_utc_aware(sched_start),
        server_current_time=server_now,
        grace_period_minutes=grace_period,
        overstay_penalty_rate=penalty_rate,
        overstay_interval_minutes=interval_min,
        base_hourly_rate=base_rate,
        # Step 5 API Contract Exposure: Dynamic Overstay & Grace Status (No DB side-effects)
        is_late_departure=penalty_calc.is_late_departure,
        is_within_grace=penalty_calc.is_within_grace,
        is_overstay=penalty_calc.is_overstay,
        overstay_raw_minutes=penalty_calc.overstay_raw_minutes,
        grace_period_applied_minutes=penalty_calc.grace_period_applied_minutes,
        chargeable_overstay_minutes=penalty_calc.chargeable_overstay_minutes,
        overstay_penalty_fee=penalty_calc.overstay_penalty_fee,
        checkout_payment_status=s.checkout_payment_status,
        exit_barrier_status=s.exit_barrier_status,
        actual_exit_time=to_utc_aware(s.actual_exit_time)
    )
