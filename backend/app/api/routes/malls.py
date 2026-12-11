from decimal import Decimal
from typing import List
from fastapi import APIRouter, Depends, HTTPException, status
from sqlalchemy.orm import Session
from backend.app.database.session import get_db
from backend.app.models.entities import Mall
from backend.app.schemas.schemas import MallResponse, MallDetailResponse, FloorSummary, BookingPolicyResponse
from backend.app.services.availability_service import (
    build_booking_policy,
    compute_floor_summaries_for_mall,
    compute_mall_capacity_and_availability,
)

router = APIRouter(prefix="/api/malls", tags=["Malls"])


@router.get("", response_model=List[MallResponse])
def get_all_malls(db: Session = Depends(get_db)):
    malls = db.query(Mall).filter(Mall.is_active == True).all()
    counts_by_mall = compute_mall_capacity_and_availability(db, [m.id for m in malls])

    results = []
    for mall in malls:
        total_slots, available_slots = counts_by_mall.get(mall.id, (0, 0))
        results.append(
            MallResponse(
                id=mall.id,
                name=mall.name,
                slug=mall.slug,
                address=mall.address,
                city=mall.city,
                latitude=mall.latitude,
                longitude=mall.longitude,
                image_url=mall.image_url,
                description=mall.description,
                total_floors=mall.total_floors,
                ev_charging_available=mall.ev_charging_available,
                accessible_parking_available=mall.accessible_parking_available,
                base_hourly_rate=mall.base_hourly_rate,
                contact_number=mall.contact_number,
                total_capacity=total_slots,
                available_count=available_slots,
                is_active=mall.is_active,
                grace_period_minutes=getattr(mall, "grace_period_minutes", 15),
                overstay_penalty_rate=getattr(mall, "overstay_penalty_rate", Decimal("30.00")),
                overstay_interval_minutes=getattr(mall, "overstay_interval_minutes", 15),
                currency=getattr(mall, "currency", "INR"),
                full_refund_cutoff_minutes=getattr(mall, "full_refund_cutoff_minutes", 60),
                partial_refund_cutoff_minutes=getattr(mall, "partial_refund_cutoff_minutes", 15),
                partial_refund_percentage=getattr(mall, "partial_refund_percentage", Decimal("50.00")),
            )
        )
    return results


@router.get("/{mall_id}", response_model=MallDetailResponse)
def get_mall_detail(mall_id: int, db: Session = Depends(get_db)):
    mall = db.query(Mall).filter(Mall.id == mall_id).first()
    if not mall:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Mall not found")

    floor_summaries = compute_floor_summaries_for_mall(db, mall.id)
    mall_total = sum(f.total_slots for f in floor_summaries)
    mall_available = sum(f.available_slots for f in floor_summaries)

    return MallDetailResponse(
        id=mall.id,
        name=mall.name,
        slug=mall.slug,
        address=mall.address,
        city=mall.city,
        latitude=mall.latitude,
        longitude=mall.longitude,
        image_url=mall.image_url,
        description=mall.description,
        total_floors=mall.total_floors,
        ev_charging_available=mall.ev_charging_available,
        accessible_parking_available=mall.accessible_parking_available,
        base_hourly_rate=mall.base_hourly_rate,
        contact_number=mall.contact_number,
        total_capacity=mall_total,
        available_count=mall_available,
        is_active=mall.is_active,
        grace_period_minutes=getattr(mall, "grace_period_minutes", 15),
        overstay_penalty_rate=getattr(mall, "overstay_penalty_rate", Decimal("30.00")),
        overstay_interval_minutes=getattr(mall, "overstay_interval_minutes", 15),
        currency=getattr(mall, "currency", "INR"),
        full_refund_cutoff_minutes=getattr(mall, "full_refund_cutoff_minutes", 60),
        partial_refund_cutoff_minutes=getattr(mall, "partial_refund_cutoff_minutes", 15),
        partial_refund_percentage=getattr(mall, "partial_refund_percentage", Decimal("50.00")),
        floors=floor_summaries,
        booking_policy=build_booking_policy(mall),
    )


@router.get("/{mall_id}/booking-policy", response_model=BookingPolicyResponse)
def get_mall_booking_policy(mall_id: int, db: Session = Depends(get_db)):
    mall = db.query(Mall).filter(Mall.id == mall_id).first()
    if not mall:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="Mall not found")
    return build_booking_policy(mall)


@router.get("/{mall_id}/floors", response_model=List[FloorSummary])
def get_mall_floors(mall_id: int, db: Session = Depends(get_db)):
    detail = get_mall_detail(mall_id, db)
    return detail.floors
