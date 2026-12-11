from datetime import datetime
from typing import Optional
from fastapi import APIRouter, Depends, HTTPException, Query, status
from sqlalchemy.orm import Session
from backend.app.core.dependencies import get_optional_current_user
from backend.app.database.session import get_db
from backend.app.models.entities import ParkingSlot, Floor, User
from backend.app.schemas.schemas import (
    ParkingSlotResponse,
    FloorSlotsResponse,
    SlotAvailabilityResponse,
)
from backend.app.services.availability_service import (
    check_slot_interval_availability,
    compute_single_floor_availability,
    fetch_slot_polygons,
    get_floor_zones,
    get_slot_blocking_reservation,
    to_utc_naive,
)
from backend.app.services.occupancy_freshness_service import compute_effective_slot_states

router = APIRouter(prefix="", tags=["Parking Slots"])


@router.get("/api/floors/{floor_id}/slots", response_model=FloorSlotsResponse)
def get_slots_by_floor(
    floor_id: int,
    start_time: Optional[datetime] = Query(None, description="Optional ISO-8601 interval start"),
    end_time: Optional[datetime] = Query(None, description="Optional ISO-8601 interval end"),
    current_user: Optional[User] = Depends(get_optional_current_user),
    db: Session = Depends(get_db),
):
    floor = db.query(Floor).filter(Floor.id == floor_id).first()
    if not floor:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Floor not found")

    if (start_time is None) != (end_time is None):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Both start_time and end_time must be provided together.",
        )

    if start_time is not None and end_time is not None:
        s_naive = to_utc_naive(start_time)
        e_naive = to_utc_naive(end_time)
        if e_naive <= s_naive:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="end_time must be after start_time.",
            )

    user_id = current_user.id if current_user else None
    floor_sum, slot_responses = compute_single_floor_availability(
        db,
        floor,
        start_time=start_time,
        end_time=end_time,
        user_id=user_id,
    )
    zones = get_floor_zones(db, floor.id)
    return FloorSlotsResponse(floor=floor_sum, slots=slot_responses, zones=zones)


@router.get("/api/slots/{slot_id}/availability", response_model=SlotAvailabilityResponse)
def get_slot_availability_for_interval(
    slot_id: int,
    start_time: datetime = Query(..., description="ISO-8601 interval start"),
    end_time: datetime = Query(..., description="ISO-8601 interval end"),
    current_user: Optional[User] = Depends(get_optional_current_user),
    db: Session = Depends(get_db),
):
    slot = db.query(ParkingSlot).filter(ParkingSlot.id == slot_id).first()
    if not slot:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Slot not found")

    if to_utc_naive(end_time) <= to_utc_naive(start_time):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="end_time must be after start_time.",
        )

    return check_slot_interval_availability(
        db=db,
        slot=slot,
        window_start=start_time,
        window_end=end_time,
        user_id=current_user.id if current_user else None,
    )


@router.get("/api/slots/{slot_id}", response_model=ParkingSlotResponse)
def get_slot_by_id(slot_id: int, db: Session = Depends(get_db)):
    slot = db.query(ParkingSlot).filter(ParkingSlot.id == slot_id).first()
    if not slot:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Slot not found")

    res = get_slot_blocking_reservation(db, slot.id)
    polygons = fetch_slot_polygons(db, [slot.id])
    eff_states = compute_effective_slot_states(db, [slot])
    eff_status = eff_states.get(slot.id, {}).get("effective_physical_status", slot.physical_status)

    return ParkingSlotResponse(
        id=slot.id,
        floor_id=slot.floor_id,
        zone_id=slot.zone_id,
        slot_code=slot.slot_code,
        bay_type=slot.bay_type,
        physical_status=eff_status,
        is_reserved=res is not None,
        active_reservation_id=res.id if res else None,
        distance_to_entrance=slot.distance_to_entrance or 25.0,
        x_pos=slot.x_pos,
        y_pos=slot.y_pos,
        width=slot.width,
        height=slot.height,
        rotation=slot.rotation,
        is_active=slot.is_active,
        polygon_coordinates=polygons.get(slot.id),
    )
