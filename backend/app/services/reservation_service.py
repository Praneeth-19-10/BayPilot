import uuid
from datetime import datetime, timedelta, timezone
from decimal import Decimal, ROUND_HALF_UP
from typing import Optional, List
from sqlalchemy.orm import Session
from sqlalchemy import and_, or_
from fastapi import HTTPException, status

from backend.app.core.config import settings
from backend.app.database.session import immediate_transaction
from backend.app.models.entities import (
    Reservation, ParkingSlot, Mall, Floor, Vehicle, User, ParkingSession,
    ReservationStatus, PhysicalStatus, SessionStatus, Notification, AuditLog
)
from backend.app.schemas.schemas import ReservationCreate, ReservationResponse
from backend.app.services.availability_service import to_utc_naive, to_utc_aware, session_blocks_interval
from backend.app.services.occupancy_freshness_service import (
    compute_effective_slot_states,
    persist_slot_freshness_expiry_if_needed,
)
from backend.app.services.qr_service import generate_secure_qr_token


def create_reservation(
    db: Session,
    user: User,
    data: ReservationCreate
) -> ReservationResponse:
    now_naive = datetime.now(timezone.utc).replace(tzinfo=None)
    start_time = to_utc_naive(data.start_time) if data.start_time is not None else now_naive

    if start_time < now_naive - timedelta(minutes=5):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Reservation start time cannot be in the past"
        )

    if start_time > now_naive + timedelta(days=settings.BOOKING_ADVANCE_DAYS_MAX):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Reservations cannot be scheduled more than {settings.BOOKING_ADVANCE_DAYS_MAX} days in advance"
        )

    if data.end_time is not None:
        end_time = to_utc_naive(data.end_time)
        if end_time <= start_time:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Reservation end time must be after start time"
            )
        total_seconds = (end_time - start_time).total_seconds()
        duration_minutes = int(round(total_seconds / 60.0))
        if abs(total_seconds - duration_minutes * 60.0) > 1.0:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Reservation interval must align to whole minutes"
            )
        if duration_minutes < settings.BOOKING_MIN_DURATION_MINUTES or duration_minutes > settings.BOOKING_MAX_DURATION_MINUTES:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"Reservation duration must be between {settings.BOOKING_MIN_DURATION_MINUTES // 60} and {settings.BOOKING_MAX_DURATION_MINUTES // 60} hours"
            )
        if duration_minutes % settings.BOOKING_DURATION_STEP_MINUTES != 0 and duration_minutes % 60 != 0:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"Reservation duration must align to {settings.BOOKING_DURATION_STEP_MINUTES}-minute increments"
            )
    else:
        if not isinstance(data.duration_hours, int) or data.duration_hours < 1 or data.duration_hours > 24:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Reservation duration must be an integer between 1 and 24 hours"
            )
        duration_minutes = data.duration_hours * 60
        end_time = start_time + timedelta(minutes=duration_minutes)

    is_admin = getattr(user, "role", "") == "admin"
    req_status = (getattr(data, "status", None) or "").upper()

    # CRITICAL SECURITY ENFORCEMENT:
    # For every non-admin customer request, force status="PENDING_PAYMENT" and payment_status="PENDING".
    # Completely ignore any client-supplied status, payment_status, or attempt to confirm unpaid bookings.
    if not is_admin:
        res_status = "PENDING_PAYMENT"
        res_payment_status = "PENDING"
    else:
        # Admins may explicitly request PENDING_PAYMENT or default to CONFIRMED
        if req_status in ("PENDING_PAYMENT", "PENDING"):
            res_status = "PENDING_PAYMENT"
            res_payment_status = "PENDING"
        else:
            res_status = ReservationStatus.CONFIRMED.value
            res_payment_status = "PAID"

    expired_slot_id: Optional[int] = None
    expired_slot_code: Optional[str] = None
    expired_reason: Optional[str] = None

    with immediate_transaction(db):
        # 1. Fetch slot with lock/verification
        slot = db.query(ParkingSlot).filter(ParkingSlot.id == data.slot_id).first()
        if not slot or not slot.is_active:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="Parking slot not found or inactive"
            )

        if slot.physical_status == PhysicalStatus.MAINTENANCE.value or getattr(slot, "is_maintenance", False):
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Slot is currently under maintenance and cannot be reserved"
            )

        eff_states = compute_effective_slot_states(db, [slot], now=now_naive)
        eff_info = eff_states.get(slot.id, {})
        eff_status = eff_info.get("effective_physical_status", slot.physical_status)

        if eff_status == PhysicalStatus.UNKNOWN.value:
            if eff_info.get("is_verification_expired"):
                expired_slot_id = slot.id
                expired_slot_code = slot.slot_code
                expired_reason = eff_info.get("expiry_reason")
            else:
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail=f"Bay {slot.slot_code} sensor status is UNKNOWN and cannot be reserved"
                )
        elif eff_status == PhysicalStatus.OCCUPIED.value:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail=f"Slot {slot.slot_code} is currently occupied and cannot be reserved"
            )

        if expired_slot_id is None:
            # Validate floor / mall relationship if requested
            floor = db.query(Floor).filter(Floor.id == slot.floor_id).first()
            if data.floor_id is not None:
                if data.floor_id != slot.floor_id:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail="Slot does not belong to specified floor"
                    )
            if data.mall_id is not None:
                if not floor or floor.mall_id != data.mall_id:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail="Slot does not belong to specified mall"
                    )

            # 2. Check for conflicting active parking sessions on the same slot
            active_sessions = db.query(ParkingSession).filter(
                ParkingSession.slot_id == slot.id,
                ParkingSession.status == SessionStatus.ACTIVE.value,
            ).all()
            for active_sess in active_sessions:
                if session_blocks_interval(active_sess, start_time, end_time, now_naive):
                    raise HTTPException(
                        status_code=status.HTTP_409_CONFLICT,
                        detail=f"Slot {slot.slot_code} currently has an active parking session overlapping this time slot."
                    )

            # 3. Check for overlapping active reservations or unexpired pending holds on the same slot
            hold_cutoff = now_naive - timedelta(minutes=settings.RESERVATION_PAYMENT_WINDOW_MINUTES)

            status_filter = [ReservationStatus.CONFIRMED.value, ReservationStatus.CHECKED_IN.value]
            if res_status in ("PENDING_PAYMENT", "PENDING"):
                status_clause = or_(
                    Reservation.status.in_(status_filter),
                    and_(
                        Reservation.status.in_(["PENDING_PAYMENT", ReservationStatus.PENDING.value]),
                        Reservation.created_at >= hold_cutoff
                    )
                )
            else:
                status_clause = Reservation.status.in_(status_filter)

            overlapping = db.query(Reservation).filter(
                Reservation.slot_id == slot.id,
                status_clause,
                Reservation.start_time < end_time,
                Reservation.end_time > start_time,
            ).first()

            if overlapping:
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail="This slot was just reserved by another customer. Please select another slot."
                )

            # 4. Handle vehicle association and strict ownership verification
            vehicle_id = data.vehicle_id
            vehicle_plate = data.license_plate
            if vehicle_id:
                v = db.query(Vehicle).filter(Vehicle.id == vehicle_id).first()
                if not v:
                    raise HTTPException(
                        status_code=status.HTTP_404_NOT_FOUND,
                        detail="Vehicle not found"
                    )
                if v.user_id != user.id:
                    raise HTTPException(
                        status_code=status.HTTP_403_FORBIDDEN,
                        detail="Vehicle does not belong to the authenticated user"
                    )
                vehicle_plate = v.license_plate
            elif data.license_plate:
                # Check if user already registered this plate
                existing_v = db.query(Vehicle).filter(
                    Vehicle.user_id == user.id,
                    Vehicle.license_plate == data.license_plate.upper().strip()
                ).first()
                if existing_v:
                    vehicle_id = existing_v.id
                    vehicle_plate = existing_v.license_plate
                else:
                    new_v = Vehicle(
                        user_id=user.id,
                        license_plate=data.license_plate.upper().strip(),
                        vehicle_type="car",
                        is_default=True
                    )
                    db.add(new_v)
                    db.flush()
                    vehicle_id = new_v.id
                    vehicle_plate = new_v.license_plate

            # 5. Calculate total estimated amount based on mall hourly rate using Decimal arithmetic
            mall = db.query(Mall).filter(Mall.id == floor.mall_id).first() if floor else None
            rate = mall.base_hourly_rate if mall else 40.0
            rate_dec = Decimal(str(rate))
            duration_hours_dec = Decimal(duration_minutes) / Decimal(60)
            estimated_amount_dec = (rate_dec * duration_hours_dec).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)
            estimated_amount = float(estimated_amount_dec)

            # 6. Generate unique reservation reference code & secure QR token
            reservation_code = f"RES-{uuid.uuid4().hex[:8].upper()}"

            if res_status in ("PENDING_PAYMENT", "PENDING"):
                res_qr_token = f"UNPAID_{uuid.uuid4()}"
                notif_title = "Reservation Pending Payment"
                notif_msg = f"Parking space {slot.slot_code} at {mall.name if mall else 'Mall'} is held. Complete payment to get your QR pass."
            else:
                res_qr_token = generate_secure_qr_token(reservation_code, user.id)
                notif_title = "Reservation Confirmed"
                notif_msg = f"Parking space {slot.slot_code} at {mall.name if mall else 'Mall'} is reserved. Entry QR ready."

            reservation = Reservation(
                reservation_code=reservation_code,
                user_id=user.id,
                slot_id=slot.id,
                vehicle_id=vehicle_id,
                start_time=start_time,
                end_time=end_time,
                status=res_status,
                payment_status=res_payment_status,
                qr_token=res_qr_token,
                total_amount=estimated_amount
            )
            db.add(reservation)

            # Add user notification
            notif = Notification(
                user_id=user.id,
                title=notif_title,
                message=notif_msg,
                notification_type="reservation"
            )
            db.add(notif)

            # Audit log
            audit = AuditLog(
                user_id=user.id,
                action="CREATE_RESERVATION",
                entity_type="Reservation",
                entity_id=reservation_code,
                details=f"Reserved slot {slot.slot_code} for {duration_minutes}m (status: {res_status})"
            )
            db.add(audit)

            db.flush()

    if expired_slot_id is not None:
        exp_slot = db.query(ParkingSlot).filter(ParkingSlot.id == expired_slot_id).first()
        if exp_slot:
            persist_slot_freshness_expiry_if_needed(db, exp_slot, now=now_naive)
        detail_msg = (
            f"Bay {expired_slot_code} manual verification has expired and reverted to UNKNOWN."
            if expired_reason == "MANUAL_VERIFICATION_EXPIRED"
            else f"Bay {expired_slot_code} sensor status is UNKNOWN and cannot be reserved"
        )
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail=detail_msg,
        )

    return ReservationResponse(
        id=reservation.id,
        reservation_code=reservation.reservation_code,
        user_id=reservation.user_id,
        slot_id=reservation.slot_id,
        slot_code=slot.slot_code,
        floor_code=floor.floor_code if floor else "B1",
        mall_name=mall.name if mall else "Mall Parking",
        vehicle_id=reservation.vehicle_id,
        vehicle_plate=vehicle_plate,
        start_time=to_utc_aware(reservation.start_time),
        end_time=to_utc_aware(reservation.end_time),
        status=reservation.status,
        payment_status=reservation.payment_status,
        qr_token=reservation.qr_token,
        total_amount=reservation.total_amount,
        created_at=to_utc_aware(reservation.created_at)
    )


def cancel_reservation(
    db: Session,
    user: User,
    reservation_id: int
) -> ReservationResponse:
    with immediate_transaction(db):
        reservation = db.query(Reservation).filter(Reservation.id == reservation_id).first()
        if not reservation:
            raise HTTPException(
                status_code=status.HTTP_404_NOT_FOUND,
                detail="Reservation not found"
            )

        # 1. Ensure owner or admin
        if reservation.user_id != user.id and getattr(user, "role", "") != "admin":
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="Not authorized to cancel this reservation"
            )

        # 2. Confirmed and paid reservations require an authorized refund workflow
        is_paid = (reservation.payment_status or "").upper() == "PAID"
        is_confirmed = reservation.status == ReservationStatus.CONFIRMED.value
        if is_confirmed and is_paid:
            raise HTTPException(
                status_code=status.HTTP_409_CONFLICT,
                detail="Confirmed and paid reservations cannot be cancelled through unpaid hold release. Please contact support or use the authorized refund workflow."
            )

        # 3. Check for associated payments in processing, success, or reconciliation states
        from backend.app.models.entities import Payment
        associated_payments = db.query(Payment).filter(Payment.reservation_id == reservation.id).all()
        for p in associated_payments:
            if p.status in ("SUCCESS", "REQUIRES_RECONCILIATION", "PAID_PENDING_RECONCILIATION", "INITIATING"):
                raise HTTPException(
                    status_code=status.HTTP_409_CONFLICT,
                    detail="This reservation has associated payment transactions requiring reconciliation or an authorized refund workflow."
                )

        # 4. Only allow cancellation of pending/eligible holds
        if reservation.status not in ("PENDING_PAYMENT", "PENDING"):
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail=f"Cannot cancel reservation in '{reservation.status}' state"
            )

        # 5. Recheck that the hold has not expired
        now = datetime.now(timezone.utc)
        hold_cutoff = now - timedelta(minutes=settings.RESERVATION_PAYMENT_WINDOW_MINUTES)
        res_created = reservation.created_at.replace(tzinfo=timezone.utc) if reservation.created_at.tzinfo is None else reservation.created_at
        if res_created < hold_cutoff:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="This parking hold has already expired and the slot has been released"
            )

        # 6. Apply cancellation atomically
        reservation.status = ReservationStatus.CANCELLED.value
        reservation.updated_at = now

        # Add notification
        notif = Notification(
            user_id=reservation.user_id,
            title="Reservation Cancelled",
            message=f"Reservation {reservation.reservation_code} has been successfully cancelled.",
            notification_type="reservation"
        )
        db.add(notif)

        # Audit log
        audit = AuditLog(
            user_id=user.id,
            action="CANCEL_RESERVATION",
            entity_type="Reservation",
            entity_id=reservation.reservation_code,
            details=f"Cancelled reservation hold {reservation.reservation_code} for slot {reservation.slot.slot_code if reservation.slot else 'N/A'}"
        )
        db.add(audit)

        db.flush()

        slot = reservation.slot
        floor = slot.floor if slot else None
        mall = floor.mall if floor else None

        response = ReservationResponse(
            id=reservation.id,
            reservation_code=reservation.reservation_code,
            user_id=reservation.user_id,
            slot_id=reservation.slot_id,
            slot_code=slot.slot_code if slot else "N/A",
            floor_code=floor.floor_code if floor else "N/A",
            mall_name=mall.name if mall else "Mall Parking",
            vehicle_id=reservation.vehicle_id,
            vehicle_plate=reservation.vehicle.license_plate if reservation.vehicle else None,
            start_time=to_utc_aware(reservation.start_time),
            end_time=to_utc_aware(reservation.end_time),
            status=reservation.status,
            payment_status=reservation.payment_status,
            qr_token=reservation.qr_token,
            total_amount=reservation.total_amount,
            created_at=to_utc_aware(reservation.created_at)
        )

    return response
