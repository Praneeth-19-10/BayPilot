import uuid
import math
from datetime import datetime, timezone, timedelta
from decimal import Decimal
from typing import Optional
from sqlalchemy.orm import Session
from fastapi import HTTPException, status

from backend.app.database.session import immediate_transaction
from backend.app.models.entities import (
    User, UserRole, Reservation, ParkingSession, ParkingSlot, Floor, Mall,
    Vehicle, CameraSlotMapping,
    ReservationStatus, SessionStatus, PaymentStatus, Payment,
    Notification, AuditLog
)
from backend.app.schemas.schemas import (
    CheckInRequest, CheckInResponse, CheckOutRequest, CheckOutResponse,
    EntranceValidationRequest, EntranceValidationResponse
)
from backend.app.services.penalty_service import calculate_session_overstay

def to_utc_aware(dt: Optional[datetime]) -> Optional[datetime]:
    if dt is None:
        return None
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)

def _require_authenticated_user(db: Session, user_id: Optional[int], action: str) -> tuple[User, bool]:
    """Fail-closed identity check shared across validation, check-in, and check-out."""
    if user_id is None:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail=f"Authentication required to {action}."
        )
    user = db.query(User).filter(User.id == user_id).first()
    if not user:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Authenticated user account not found."
        )
    is_admin = getattr(user, "role", "") == UserRole.ADMIN.value
    return user, is_admin

def validate_entrance_qr(
    db: Session,
    request: EntranceValidationRequest,
    user_id: Optional[int] = None
) -> EntranceValidationResponse:
    _, is_admin = _require_authenticated_user(db, user_id, "validate entrance QR")
    now = datetime.now(timezone.utc)
    qr_token = (request.qr_token or "").strip()
    gate_id = request.gate_id or "MAIN_GATE_01"

    def deny(decision: str, reason: str, res: Optional[Reservation] = None) -> EntranceValidationResponse:
        slot = res.slot if res else None
        floor = slot.floor if slot else None
        mall = floor.mall if floor else None
        veh = res.vehicle if res else None
        return EntranceValidationResponse(
            decision=decision,
            authorized=False,
            barrier_action="KEEP_CLOSED",
            reason=reason,
            reservation_code=res.reservation_code if res else None,
            slot_code=slot.slot_code if slot else None,
            floor_code=floor.floor_code if floor else None,
            mall_name=mall.name if mall else None,
            vehicle_plate=veh.license_plate if veh else None,
            customer_name=res.user.full_name if (res and res.user) else None,
            valid_from=to_utc_aware(res.start_time) if res else None,
            valid_until=to_utc_aware(res.end_time) if res else None,
            server_timestamp=now
        )

    if not qr_token:
        return deny("INVALID_QR", "No QR token provided in request.")

    # 1. Lookup reservation and enforce ownership before exposing any details or rejecting by state
    reservation = db.query(Reservation).filter(Reservation.qr_token == qr_token).first()
    if reservation is not None and not is_admin and reservation.user_id != user_id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="You are not authorized to validate this FastPass reservation."
        )

    if qr_token.startswith("UNPAID_"):
        return deny("PENDING_PAYMENT", "FastPass denied: Payment has not been completed. FastPass QR is withheld until payment.", reservation)

    if not reservation:
        return deny("INVALID_QR", "Invalid FastPass QR. No reservation found on backend.")

    # 2. Check stored sentinel prefix
    if (reservation.qr_token or "").startswith("UNPAID_"):
        return deny("PENDING_PAYMENT", "FastPass denied: Reservation payment has not been completed.", reservation)

    # 3. Status checks
    status_val = (reservation.status or "").upper()
    if status_val == ReservationStatus.CANCELLED.value:
        return deny("RESERVATION_CANCELLED", f"FastPass denied: Reservation {reservation.reservation_code} was cancelled.", reservation)

    if status_val == ReservationStatus.EXPIRED.value:
        return deny("RESERVATION_EXPIRED", f"FastPass denied: Reservation {reservation.reservation_code} has expired.", reservation)

    if status_val in ("PENDING_PAYMENT", "PENDING"):
        return deny("PENDING_PAYMENT", "FastPass denied: Reservation is pending payment confirmation.", reservation)

    if status_val == ReservationStatus.CHECKED_IN.value:
        return deny("DUPLICATE_SCAN", "FastPass denied: Vehicle has already checked in with this booking. Duplicate entrance prohibited.", reservation)

    if status_val != ReservationStatus.CONFIRMED.value:
        return deny("BOOKING_NOT_CONFIRMED", f"FastPass denied: Reservation status is '{status_val}'. Only confirmed bookings are eligible.", reservation)

    # 4. Payment status check
    payment_val = (reservation.payment_status or "").upper()
    if payment_val != "PAID":
        return deny("PENDING_PAYMENT", f"FastPass denied: Payment status is '{payment_val}'. FastPass entry requires verified payment.", reservation)

    # 5. Facility match check
    slot = reservation.slot
    floor = slot.floor if slot else None
    mall = floor.mall if floor else None
    if request.mall_id is not None and mall and mall.id != request.mall_id:
        return deny("WRONG_FACILITY", f"FastPass denied: Reservation is for facility '{mall.name}', not the requested facility.", reservation)

    # 6. Validity window check
    res_start = reservation.start_time.replace(tzinfo=timezone.utc) if reservation.start_time.tzinfo is None else reservation.start_time
    res_end = reservation.end_time.replace(tzinfo=timezone.utc) if reservation.end_time.tzinfo is None else reservation.end_time

    # Entrance window opens 30 minutes before reserved start_time
    earliest_entry = res_start - timedelta(minutes=30)
    if now < earliest_entry:
        earliest_str = earliest_entry.strftime("%H:%M UTC")
        return deny("NOT_YET_VALID", f"FastPass is not yet active. Entry opens 30 minutes before your booked start time ({earliest_str}).", reservation)

    if now > res_end:
        return deny("EXPIRED_VALIDITY_WINDOW", f"FastPass validity window expired at {res_end.strftime('%H:%M UTC')}. Please make a new reservation.", reservation)

    # 7. Duplicate scan / replay protection via AuditLog
    with immediate_transaction(db):
        previous_auth = db.query(AuditLog).filter(
            AuditLog.action.in_(["SIMULATED_ENTRY_AUTHORIZATION", "BARRIER_ENTRY_AUTHORIZED"]),
            AuditLog.entity_type == "Reservation",
            AuditLog.entity_id == reservation.reservation_code
        ).first()

        if previous_auth:
            dup_log = AuditLog(
                user_id=reservation.user_id,
                action="DUPLICATE_SCAN_REJECTED",
                entity_type="Reservation",
                entity_id=reservation.reservation_code,
                details=f"Duplicate entrance scan rejected at {gate_id} at {now.isoformat()}"
            )
            db.add(dup_log)
            return deny("DUPLICATE_SCAN", "Duplicate scan detected. This FastPass has already been consumed for gate entry.", reservation)

        # 8. Record atomic authorization audit log
        auth_log = AuditLog(
            user_id=reservation.user_id,
            action="SIMULATED_ENTRY_AUTHORIZATION",
            entity_type="Reservation",
            entity_id=reservation.reservation_code,
            details=f"Gate {gate_id}: Authorized FastPass entry simulation for bay {slot.slot_code if slot else 'N/A'}"
        )
        db.add(auth_log)

        # 9. Customer notification
        notif = Notification(
            user_id=reservation.user_id,
            title="FastPass Entry Authorized",
            message=f"FastPass for {mall.name if mall else 'Facility'} (Bay {slot.slot_code if slot else 'N/A'}) was authorized at entrance {gate_id}.",
            notification_type="reservation"
        )
        db.add(notif)
        db.flush()

    veh = reservation.vehicle
    return EntranceValidationResponse(
        decision="AUTHORIZED",
        authorized=True,
        barrier_action="OPEN",
        reason="FastPass validated successfully. Barrier opening simulation authorized.",
        reservation_code=reservation.reservation_code,
        slot_code=slot.slot_code if slot else None,
        floor_code=floor.floor_code if floor else None,
        mall_name=mall.name if mall else None,
        vehicle_plate=veh.license_plate if veh else None,
        customer_name=reservation.user.full_name if reservation.user else "Valued Customer",
        valid_from=to_utc_aware(reservation.start_time),
        valid_until=to_utc_aware(reservation.end_time),
        server_timestamp=now
    )

def validate_qr_and_check_in(
    db: Session,
    request: CheckInRequest,
    user_id: Optional[int] = None
) -> CheckInResponse:
    _, is_admin = _require_authenticated_user(db, user_id, "check in")
    now = datetime.now(timezone.utc)
    qr_token = request.qr_token.strip()

    # 1. Lookup reservation and enforce ownership before status/payment/state checks
    reservation = db.query(Reservation).filter(Reservation.qr_token == qr_token).first() if qr_token else None

    if reservation is not None:
        if not is_admin and reservation.user_id != user_id:
            raise HTTPException(
                status_code=status.HTTP_403_FORBIDDEN,
                detail="You are not authorized to check in for this reservation."
            )

    # Reject if supplied token has the UNPAID_ sentinel prefix
    if qr_token.startswith("UNPAID_"):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Entry denied: Payment has not been completed for this booking."
        )

    if not reservation:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="Invalid QR Code. No reservation found."
        )

    # Reject if stored token has the UNPAID_ sentinel prefix
    if (reservation.qr_token or "").startswith("UNPAID_"):
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Entry denied: Reservation payment has not been completed."
        )

    # 2. Require reservation status is exactly CONFIRMED
    if reservation.status != ReservationStatus.CONFIRMED.value:
        if reservation.status == ReservationStatus.CHECKED_IN.value:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail="Duplicate scan: Customer has already checked in with this QR code"
            )
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Entry denied: Reservation status is {reservation.status}. Only confirmed bookings can check in."
        )

    # 3. Require reservation payment_status is exactly PAID
    if (reservation.payment_status or "").upper() != "PAID":
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail=f"Entry denied: Payment status is {reservation.payment_status}. Only paid bookings can check in."
        )

    # 4. Time window check (allow check-in up to 30 mins before reservation start time)
    earliest_allowed = reservation.start_time.replace(tzinfo=timezone.utc) if reservation.start_time.tzinfo is None else reservation.start_time
    if now < earliest_allowed and (earliest_allowed - now).total_seconds() > 1800:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="Too early for check-in. Entry opens 30 minutes before your reserved start time."
        )

    # Validity window expiry check
    res_end = reservation.end_time.replace(tzinfo=timezone.utc) if reservation.end_time.tzinfo is None else reservation.end_time
    if now > res_end:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="FastPass validity window has expired. Please make a new reservation."
        )

    slot = reservation.slot
    floor = slot.floor if slot else None
    mall = floor.mall if floor else None

    # 5. Check slot maintenance restrictions (respect Phase 2C.1 maintenance lock)
    if slot and (getattr(slot, "is_maintenance", False) or slot.physical_status == "MAINTENANCE"):
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Parking bay is currently under administrative maintenance."
        )

    # 6. Check if slot already has an active session
    active_slot_session = db.query(ParkingSession).filter(
        ParkingSession.slot_id == reservation.slot_id,
        ParkingSession.status == SessionStatus.ACTIVE.value
    ).first()
    if active_slot_session:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Parking bay is currently in use by an active session."
        )

    # 7. Check if this reservation already has an active session
    existing_res_session = db.query(ParkingSession).filter(
        ParkingSession.reservation_id == reservation.id,
        ParkingSession.status == SessionStatus.ACTIVE.value
    ).first()
    if existing_res_session:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="An active parking session already exists for this reservation."
        )

    with immediate_transaction(db):
        # 8. Mark reservation CHECKED_IN
        reservation.status = ReservationStatus.CHECKED_IN.value
        reservation.updated_at = now

        if slot:
            slot.physical_status = "OCCUPIED"
            slot.last_status_change = now

        # Vehicle fallback
        vehicle_id = reservation.vehicle_id
        if not vehicle_id:
            user_veh = db.query(Vehicle).filter(Vehicle.user_id == reservation.user_id).first()
            if user_veh:
                vehicle_id = user_veh.id

        # 9. Create active parking session
        session_code = f"SES-{uuid.uuid4().hex[:8].upper()}"
        new_session = ParkingSession(
            session_code=session_code,
            reservation_id=reservation.id,
            slot_id=reservation.slot_id,
            user_id=reservation.user_id,
            vehicle_id=vehicle_id,
            entry_time=now,
            scheduled_start_time=reservation.start_time,
            scheduled_end_time=reservation.end_time,
            status=SessionStatus.ACTIVE.value,
            payment_status=PaymentStatus.PENDING.value,
            total_duration_minutes=0,
            total_fee=0.0,
            overstay_raw_minutes=0,
            grace_period_applied_minutes=0,
            chargeable_overstay_minutes=0,
            overstay_penalty_fee=Decimal("0.00"),
            checkout_payment_status="NOT_REQUIRED",
            exit_barrier_status="LOCKED"
        )
        db.add(new_session)

        # Notification for entry
        notif = Notification(
            user_id=reservation.user_id,
            title="Welcome to Mall Parking",
            message=f"Virtual gate access authorized for assigned bay {slot.slot_code if slot else 'N/A'} on floor {floor.floor_code if floor else 'N/A'}. (Software simulation).",
            notification_type="session"
        )
        db.add(notif)

        # Audit log
        audit = AuditLog(
            user_id=reservation.user_id,
            action="QR_CHECK_IN",
            entity_type="ParkingSession",
            entity_id=session_code,
            details=f"Gate: {request.gate_id or 'MAIN_GATE_01'}, Slot: {slot.slot_code if slot else 'N/A'}"
        )
        db.add(audit)
        db.flush()

    return CheckInResponse(
        success=True,
        message=f"Check-in verified. Virtual gate access authorized for bay {slot.slot_code if slot else 'N/A'}. No physical barrier hardware was activated.",
        barrier_open=True,
        session_id=new_session.id,
        session_code=new_session.session_code,
        slot_code=slot.slot_code if slot else "N/A",
        floor_code=floor.floor_code if floor else "B1",
        mall_name=mall.name if mall else "Mall Parking",
        entry_time=now,
        disclaimer="SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."
    )


def process_check_out(
    db: Session,
    request: CheckOutRequest,
    user_id: Optional[int] = None
) -> CheckOutResponse:
    _, is_admin = _require_authenticated_user(db, user_id, "check out")
    now = datetime.now(timezone.utc)

    # Find active session; enforce ALL supplied identifiers consistently so combinations cannot bypass ownership
    query = db.query(ParkingSession).filter(ParkingSession.status == SessionStatus.ACTIVE.value)
    has_identifier = any([
        request.session_id is not None,
        bool(request.session_code),
        bool(request.slot_code),
    ])
    if request.session_id is not None:
        query = query.filter(ParkingSession.id == request.session_id)
    if request.session_code:
        query = query.filter(ParkingSession.session_code == request.session_code)
    if request.slot_code:
        query = query.join(ParkingSlot).filter(ParkingSlot.slot_code == request.slot_code)
    if not has_identifier:
        # Find latest active session for this authenticated user
        query = query.filter(ParkingSession.user_id == user_id)

    session = query.first()
    if not session:
        raise HTTPException(
            status_code=status.HTTP_404_NOT_FOUND,
            detail="No active parking session found matching criteria"
        )

    # Fail-closed customer ownership verification
    if not is_admin and session.user_id != user_id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="You are not authorized to check out this parking session."
        )

    with immediate_transaction(db):
        slot = session.slot
        floor = slot.floor if slot else None
        mall = floor.mall if floor else None

        # Calculate duration
        entry_time = session.entry_time.replace(tzinfo=timezone.utc) if session.entry_time.tzinfo is None else session.entry_time
        duration_seconds = max(0, int((now - entry_time).total_seconds()))
        duration_minutes = max(1, int(math.ceil(duration_seconds / 60)))
        duration_hours = max(1, int(math.ceil(duration_minutes / 60)))

        # Overstay penalty calculation breakdown (authoritative Decimal precision)
        penalty_result = calculate_session_overstay(
            session=session,
            mall=mall,
            actual_exit_time=now,
            apply_to_session=True,
            db=db
        )

        # Determine base fee and checkout totals
        is_reservation_session = session.reservation_id is not None
        reservation = None
        if is_reservation_session:
            reservation = db.query(Reservation).filter(Reservation.id == session.reservation_id).first()

        if reservation:
            # Base fee was already pre-paid during reservation booking
            base_fee = float(reservation.total_amount)
            overstay_fee = float(penalty_result.overstay_penalty_fee)
            total_fee = round(base_fee + overstay_fee, 2)
        else:
            # Walk-in session without pre-paid reservation
            hourly_rate = mall.base_hourly_rate if mall else 40.0
            base_fee = round(duration_hours * hourly_rate, 2)
            overstay_fee = float(penalty_result.overstay_penalty_fee)
            total_fee = round(base_fee + overstay_fee, 2)

        session.exit_time = now
        session.actual_exit_time = now
        session.status = SessionStatus.COMPLETED.value
        session.total_duration_minutes = duration_minutes
        session.total_fee = total_fee
        session.exit_barrier_status = "SIMULATED_OPENED"

        # Payment status handling per Section 7 & 18 (No fake PAID records)
        if penalty_result.is_overstay and penalty_result.overstay_penalty_fee > Decimal("0.00"):
            session.checkout_payment_status = "PENDING"
            tx_ref = f"PEN-{uuid.uuid4().hex[:10].upper()}"
            payment_record = Payment(
                session_id=session.id,
                reservation_id=session.reservation_id,
                user_id=session.user_id,
                amount=overstay_fee,
                currency=mall.currency if mall else "INR",
                payment_method="UPI / Card (Simulation Pending)",
                transaction_reference=tx_ref,
                payment_reference=tx_ref,
                payment_purpose="OVERSTAY_PENALTY",
                gateway="SIMULATED",
                status="PENDING",
                failure_reason="PAYMENT PENDING — SOFTWARE SIMULATION ONLY",
                payment_time=now
            )
            db.add(payment_record)
        else:
            session.checkout_payment_status = "NOT_REQUIRED"
            session.payment_status = PaymentStatus.PAID.value

        # Update associated reservation if present
        if reservation:
            reservation.status = ReservationStatus.COMPLETED.value
            reservation.updated_at = now

        # SECTION 8: Parking Bay Release & Occupancy Reconciliation
        if slot:
            # 1. Never overwrite administrative MAINTENANCE status
            if getattr(slot, "is_maintenance", False) or slot.physical_status == "MAINTENANCE":
                pass  # Strictly preserve MAINTENANCE!
            else:
                # 2. Check camera mappings covering this bay
                mappings = db.query(CameraSlotMapping).filter(CameraSlotMapping.slot_id == slot.id).all()
                has_mapped_camera = bool(mappings)
                any_camera_online = any(m.camera and m.camera.status == "ONLINE" for m in mappings)
                camera_reports_occupied = any_camera_online and slot.physical_status == "OCCUPIED"

                if camera_reports_occupied:
                    # Physical vehicle is still detected in the bay by online camera
                    slot.physical_status = "OCCUPIED"
                elif has_mapped_camera and not any_camera_online:
                    # Mapped camera is offline: never fabricate AVAILABLE when camera cannot verify vacancy
                    slot.physical_status = "UNKNOWN"
                    slot.last_status_change = now
                else:
                    # Live camera reports clear or unmapped bay released -> AVAILABLE (Reservation rows represent bookings)
                    slot.physical_status = "AVAILABLE"
                    slot.last_status_change = now

        # Notification
        notif_msg = (
            f"Parking session completed. Duration: {duration_minutes} min, Total: ₹{total_fee:.2f}."
            if not penalty_result.is_overstay
            else f"Parking session completed. Overstay penalty: ₹{overstay_fee:.2f} (PAYMENT PENDING — SOFTWARE SIMULATION ONLY)."
        )
        notif = Notification(
            user_id=session.user_id,
            title="Parking Session Completed",
            message=notif_msg,
            notification_type="session"
        )
        db.add(notif)

        # Audit log
        audit = AuditLog(
            user_id=session.user_id,
            action="SESSION_CHECK_OUT",
            entity_type="ParkingSession",
            entity_id=session.session_code,
            details=f"Duration: {duration_minutes}m, Total: ₹{total_fee:.2f}, Overstay: ₹{overstay_fee:.2f}"
        )
        db.add(audit)
        db.flush()

    return CheckOutResponse(
        success=True,
        message="Session completed successfully. Exit boom barrier authorized to open (Simulation).",
        session_id=session.id,
        duration_minutes=duration_minutes,
        total_fee=total_fee,
        payment_status="PENDING" if (penalty_result.is_overstay and penalty_result.overstay_penalty_fee > Decimal("0.00")) else "PAID",
        exit_time=now,
        is_late_departure=penalty_result.is_late_departure,
        is_within_grace=penalty_result.is_within_grace,
        is_overstay=penalty_result.is_overstay,
        overstay_penalty_fee=penalty_result.overstay_penalty_fee,
        session_code=session.session_code,
        slot_code=slot.slot_code if slot else "N/A",
        base_fee=base_fee,
        checkout_payment_status=session.checkout_payment_status,
        exit_barrier_status=session.exit_barrier_status,
        disclaimer="SOFTWARE SIMULATION ONLY — No physical boom barrier or on-site hardware has been activated."
    )
