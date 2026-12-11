from typing import List
from fastapi import APIRouter, Depends, HTTPException, status
from sqlalchemy.orm import Session
from backend.app.database.session import get_db
from backend.app.core.dependencies import get_current_user
from backend.app.models.entities import User, Reservation, ParkingSlot, Floor, Mall
from backend.app.schemas.schemas import ReservationCreate, ReservationResponse
from backend.app.services.availability_service import to_utc_aware
from backend.app.services.reservation_service import create_reservation, cancel_reservation
from backend.app.websocket.manager import ws_manager

router = APIRouter(prefix="/api/reservations", tags=["Reservations"])

@router.post("", response_model=ReservationResponse, status_code=status.HTTP_201_CREATED)
async def make_reservation(
    data: ReservationCreate,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    import uuid
    from datetime import datetime, timezone
    res = create_reservation(db=db, user=current_user, data=data)
    slot = db.query(ParkingSlot).filter(ParkingSlot.id == res.slot_id).first()
    mall_id = slot.floor.mall_id if (slot and slot.floor) else None
    
    # Broadcast authoritative slot reservation update over WebSockets
    await ws_manager.broadcast_all({
        "event_id": str(uuid.uuid4()),
        "event_type": "PARKING_SLOT_UPDATED",
        "type": "PARKING_SLOT_UPDATED",
        "legacy_type": "RESERVATION_CREATED",
        "slot_id": res.slot_id,
        "slot_code": res.slot_code,
        "floor_id": slot.floor_id if slot else None,
        "mall_id": mall_id,
        "physical_occupancy_status": slot.physical_status if slot else "AVAILABLE",
        "physical_status": slot.physical_status if slot else "AVAILABLE",
        "reservation_status": "RESERVED",
        "is_reserved": True,
        "reservation_id": res.id,
        "start_time": res.start_time.isoformat() if res.start_time else None,
        "end_time": res.end_time.isoformat() if res.end_time else None,
        "timestamp": datetime.now(timezone.utc).isoformat()
    }, mall_id=mall_id)

    return res

@router.get("", response_model=List[ReservationResponse])
def get_user_reservations(
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    reservations = db.query(Reservation).filter(
        Reservation.user_id == current_user.id
    ).order_by(Reservation.created_at.desc()).all()

    results = []
    for r in reservations:
        slot = r.slot
        floor = slot.floor if slot else None
        mall = floor.mall if floor else None
        results.append(
            ReservationResponse(
                id=r.id,
                reservation_code=r.reservation_code,
                user_id=r.user_id,
                slot_id=r.slot_id,
                slot_code=slot.slot_code if slot else "N/A",
                floor_code=floor.floor_code if floor else "N/A",
                mall_name=mall.name if mall else "Mall Parking",
                vehicle_id=r.vehicle_id,
                vehicle_plate=r.vehicle.license_plate if r.vehicle else None,
                start_time=to_utc_aware(r.start_time),
                end_time=to_utc_aware(r.end_time),
                status=r.status,
                payment_status=r.payment_status,
                qr_token=r.qr_token,
                total_amount=r.total_amount,
                created_at=to_utc_aware(r.created_at)
            )
        )
    return results

@router.get("/{reservation_id}", response_model=ReservationResponse)
def get_reservation_detail(
    reservation_id: int,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    r = db.query(Reservation).filter(Reservation.id == reservation_id).first()
    if not r:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Reservation not found")

    if r.user_id != current_user.id and current_user.role != "admin":
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Access denied")

    slot = r.slot
    floor = slot.floor if slot else None
    mall = floor.mall if floor else None

    return ReservationResponse(
        id=r.id,
        reservation_code=r.reservation_code,
        user_id=r.user_id,
        slot_id=r.slot_id,
        slot_code=slot.slot_code if slot else "N/A",
        floor_code=floor.floor_code if floor else "N/A",
        mall_name=mall.name if mall else "Mall Parking",
        vehicle_id=r.vehicle_id,
        vehicle_plate=r.vehicle.license_plate if r.vehicle else None,
        start_time=to_utc_aware(r.start_time),
        end_time=to_utc_aware(r.end_time),
        status=r.status,
        payment_status=r.payment_status,
        qr_token=r.qr_token,
        total_amount=r.total_amount,
        created_at=to_utc_aware(r.created_at)
    )

@router.post("/{reservation_id}/cancel", response_model=ReservationResponse)
async def cancel_user_reservation(
    reservation_id: int,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    res = cancel_reservation(db=db, user=current_user, reservation_id=reservation_id)
    
    # Broadcast authoritative slot update over WebSocket
    import uuid
    from datetime import datetime, timezone
    slot = db.query(ParkingSlot).filter(ParkingSlot.id == res.slot_id).first()
    mall_id = slot.floor.mall_id if (slot and slot.floor) else None
    await ws_manager.broadcast_all({
        "event_id": str(uuid.uuid4()),
        "event_type": "PARKING_SLOT_UPDATED",
        "type": "PARKING_SLOT_UPDATED",
        "legacy_type": "RESERVATION_CANCELLED",
        "slot_id": res.slot_id,
        "slot_code": res.slot_code,
        "floor_id": slot.floor_id if slot else None,
        "mall_id": mall_id,
        "physical_occupancy_status": slot.physical_status if slot else "AVAILABLE",
        "physical_status": slot.physical_status if slot else "AVAILABLE",
        "reservation_status": "AVAILABLE",
        "is_reserved": False,
        "reservation_id": res.id,
        "timestamp": datetime.now(timezone.utc).isoformat()
    }, mall_id=mall_id)

    return res

@router.get("/{reservation_id}/qr")
def get_reservation_qr_data(
    reservation_id: int,
    current_user: User = Depends(get_current_user),
    db: Session = Depends(get_db)
):
    r = db.query(Reservation).filter(Reservation.id == reservation_id).first()
    if not r:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Reservation not found")
    if r.user_id != current_user.id and current_user.role != "admin":
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Access denied")

    if r.status != "CONFIRMED" or (r.payment_status or "").upper() != "PAID" or (r.qr_token and r.qr_token.startswith("UNPAID_")):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="QR Pass is not available until payment is verified and booking is confirmed."
        )

    return {
        "reservation_code": r.reservation_code,
        "qr_token": r.qr_token,
        "status": r.status,
        "slot_code": r.slot.slot_code if r.slot else "N/A",
        "start_time": r.start_time.isoformat(),
        "end_time": r.end_time.isoformat()
    }
