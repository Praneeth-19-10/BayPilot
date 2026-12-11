"""
ParkSmart Overstay Penalty Calculation Service (Phase 2 - Step 5)

Authoritative backend engine that calculates parking session overstay penalties
based exclusively on backend UTC timestamps and mall-specific configuration policies.
Never references or debits original booking fees.

Mathematical Model (MOBILE_INTEGRATION_PLAN.md Section 6.2):
  Δ_raw = T_exit - T_end (seconds)
  M_chargeable = max(0, Δ_raw - G_seconds)
  N_intervals = ceil(M_chargeable / I_seconds) if M_chargeable > 0 else 0
  Penalty = N_intervals * Rate (quantized with ROUND_HALF_UP)
"""

import logging
import math
from dataclasses import dataclass, asdict
from datetime import datetime, timezone
from decimal import Decimal, ROUND_HALF_UP
from typing import Optional, Union, Dict, Any
from sqlalchemy.orm import Session

from backend.app.models.entities import ParkingSession, Mall, Reservation, ParkingSlot, Floor

logger = logging.getLogger("parksmart.penalty_service")


@dataclass(frozen=True)
class PenaltyCalculationResult:
    """Immutable calculation result representing the complete overstay breakdown."""
    is_late_departure: bool
    is_within_grace: bool
    is_overstay: bool  # True strictly when chargeable_overstay_seconds > 0
    raw_overstay_seconds: int
    overstay_raw_minutes: int
    grace_period_applied_minutes: int
    chargeable_overstay_seconds: int
    chargeable_overstay_minutes: int
    chargeable_intervals: int
    overstay_penalty_fee: Decimal
    currency: str
    requires_payment: bool
    grace_period_minutes: int
    overstay_interval_minutes: int
    overstay_penalty_rate: Decimal

    # Convenience alias properties matching various API and checklist notations
    @property
    def raw_overstay_minutes(self) -> int:
        return self.overstay_raw_minutes

    @property
    def grace_applied(self) -> int:
        return self.grace_period_applied_minutes

    @property
    def chargeable_minutes(self) -> int:
        return self.chargeable_overstay_minutes

    @property
    def intervals(self) -> int:
        return self.chargeable_intervals

    @property
    def penalty_fee(self) -> Decimal:
        return self.overstay_penalty_fee

    def __getitem__(self, key: str) -> Any:
        """Allow dict-like indexing for compatibility with dictionary expectations."""
        return self.to_dict()[key]

    def to_dict(self) -> Dict[str, Any]:
        """Convert result to dictionary suitable for JSON serialization and logging."""
        d = asdict(self)
        d["overstay_penalty_fee"] = str(self.overstay_penalty_fee)
        d["overstay_penalty_rate"] = str(self.overstay_penalty_rate)
        # Convenience alias keys per Mobile Integration Plan and Phase 2 Checklist
        d["raw_overstay_minutes"] = self.overstay_raw_minutes
        d["grace_applied"] = self.grace_period_applied_minutes
        d["chargeable_minutes"] = self.chargeable_overstay_minutes
        d["intervals"] = self.chargeable_intervals
        d["penalty_fee"] = float(self.overstay_penalty_fee)
        return d


def to_utc(dt: Optional[datetime]) -> Optional[datetime]:
    """Ensure datetime is UTC timezone-aware."""
    if dt is None:
        return None
    if dt.tzinfo is None:
        return dt.replace(tzinfo=timezone.utc)
    return dt.astimezone(timezone.utc)


def calculate_overstay_penalty(
    booked_end_time: Optional[datetime],
    actual_exit_time: Optional[datetime] = None,
    grace_period_minutes: int = 15,
    overstay_interval_minutes: int = 15,
    overstay_penalty_rate: Union[Decimal, float, str, int] = Decimal("30.00"),
    currency: str = "INR"
) -> PenaltyCalculationResult:
    """
    Calculate overstay penalty fee and duration breakdown.

    Parameters:
        booked_end_time: Scheduled reservation end time (UTC). If None, no penalty applies.
        actual_exit_time: Actual checkout/exit timestamp (UTC). Defaults to current server UTC time.
        grace_period_minutes: Mall-configured grace buffer in minutes (must be >= 0).
        overstay_interval_minutes: Mall-configured billing block in minutes (must be > 0).
        overstay_penalty_rate: Fee per started interval in configured currency (must be >= 0).
        currency: ISO 4217 currency code (default: INR).

    Returns:
        PenaltyCalculationResult with full breakdown and Decimal financial precision.

    Raises:
        ValueError: If interval <= 0, grace < 0, or rate < 0.
    """
    # 1. Configuration Validation
    if overstay_interval_minutes is None or overstay_interval_minutes <= 0:
        msg = f"Invalid overstay_interval_minutes: {overstay_interval_minutes}. Must be greater than 0."
        logger.error(f"CRITICAL CONFIGURATION ERROR: {msg}")
        raise ValueError(msg)

    if grace_period_minutes is None or grace_period_minutes < 0:
        msg = f"Invalid grace_period_minutes: {grace_period_minutes}. Cannot be negative."
        logger.error(f"CRITICAL CONFIGURATION ERROR: {msg}")
        raise ValueError(msg)

    rate_dec = Decimal(str(overstay_penalty_rate)).quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)
    if rate_dec < Decimal("0.00"):
        msg = f"Invalid overstay_penalty_rate: {rate_dec}. Cannot be negative."
        logger.error(f"CRITICAL CONFIGURATION ERROR: {msg}")
        raise ValueError(msg)

    # 2. Handle missing or unbooked sessions (walk-ins without end time)
    if booked_end_time is None:
        return PenaltyCalculationResult(
            is_late_departure=False,
            is_within_grace=False,
            is_overstay=False,
            raw_overstay_seconds=0,
            overstay_raw_minutes=0,
            grace_period_applied_minutes=0,
            chargeable_overstay_seconds=0,
            chargeable_overstay_minutes=0,
            chargeable_intervals=0,
            overstay_penalty_fee=Decimal("0.00"),
            currency=currency,
            requires_payment=False,
            grace_period_minutes=grace_period_minutes,
            overstay_interval_minutes=overstay_interval_minutes,
            overstay_penalty_rate=rate_dec,
        )

    # 3. Normalize timestamps to explicit UTC
    t_end = to_utc(booked_end_time)
    t_exit = to_utc(actual_exit_time) if actual_exit_time is not None else datetime.now(timezone.utc)

    # 4. Calculate raw delta in seconds
    delta_seconds = int((t_exit - t_end).total_seconds())

    # Case A: Exit on or before booked end time (Early checkout or exactly on time)
    if delta_seconds <= 0:
        return PenaltyCalculationResult(
            is_late_departure=False,
            is_within_grace=False,
            is_overstay=False,
            raw_overstay_seconds=0,
            overstay_raw_minutes=0,
            grace_period_applied_minutes=0,
            chargeable_overstay_seconds=0,
            chargeable_overstay_minutes=0,
            chargeable_intervals=0,
            overstay_penalty_fee=Decimal("0.00"),
            currency=currency,
            requires_payment=False,
            grace_period_minutes=grace_period_minutes,
            overstay_interval_minutes=overstay_interval_minutes,
            overstay_penalty_rate=rate_dec,
        )

    # Case B: Exit occurred after booked end time
    raw_seconds = delta_seconds
    raw_minutes = math.ceil(raw_seconds / 60)
    grace_seconds = grace_period_minutes * 60
    interval_seconds = overstay_interval_minutes * 60

    # Within grace period window (raw_seconds <= grace_seconds)
    if raw_seconds <= grace_seconds:
        grace_applied_minutes = raw_minutes
        return PenaltyCalculationResult(
            is_late_departure=True,
            is_within_grace=True,
            is_overstay=False,
            raw_overstay_seconds=raw_seconds,
            overstay_raw_minutes=raw_minutes,
            grace_period_applied_minutes=grace_applied_minutes,
            chargeable_overstay_seconds=0,
            chargeable_overstay_minutes=0,
            chargeable_intervals=0,
            overstay_penalty_fee=Decimal("0.00"),
            currency=currency,
            requires_payment=False,
            grace_period_minutes=grace_period_minutes,
            overstay_interval_minutes=overstay_interval_minutes,
            overstay_penalty_rate=rate_dec,
        )

    # Grace period exceeded: Calculate chargeable duration & intervals
    chargeable_seconds = raw_seconds - grace_seconds
    chargeable_minutes = math.ceil(chargeable_seconds / 60)
    grace_applied_minutes = grace_period_minutes

    # Each started interval is charged: ceil(chargeable_seconds / interval_seconds)
    intervals = (chargeable_seconds + interval_seconds - 1) // interval_seconds

    # Decimal arithmetic for penalty fee
    intervals_dec = Decimal(str(intervals))
    fee_raw = intervals_dec * rate_dec
    fee = fee_raw.quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)

    return PenaltyCalculationResult(
        is_late_departure=True,
        is_within_grace=False,
        is_overstay=True,
        raw_overstay_seconds=raw_seconds,
        overstay_raw_minutes=raw_minutes,
        grace_period_applied_minutes=grace_applied_minutes,
        chargeable_overstay_seconds=chargeable_seconds,
        chargeable_overstay_minutes=chargeable_minutes,
        chargeable_intervals=intervals,
        overstay_penalty_fee=fee,
        currency=currency,
        requires_payment=fee > Decimal("0.00"),
        grace_period_minutes=grace_period_minutes,
        overstay_interval_minutes=overstay_interval_minutes,
        overstay_penalty_rate=rate_dec,
    )


def calculate_session_overstay(
    session: ParkingSession,
    mall: Optional[Mall] = None,
    actual_exit_time: Optional[datetime] = None,
    apply_to_session: bool = False,
    db: Optional[Session] = None
) -> PenaltyCalculationResult:
    """
    Calculate overstay for a ParkingSession, resolving policies from the session's facility.

    Parameters:
        session: Active or completing ParkingSession.
        mall: Optional pre-loaded Mall entity. Resolved via slot hierarchy or db if None.
        actual_exit_time: Optional authoritative exit timestamp. Defaults to now (UTC).
        apply_to_session: If True, writes the calculated breakdown into session entity fields.
        db: Optional SQLAlchemy Session for fetching related mall/reservation if detached.

    Returns:
        PenaltyCalculationResult with full breakdown.
    """
    # 1. Resolve facility policies
    resolved_mall = mall
    if resolved_mall is None:
        if session.slot and session.slot.floor:
            resolved_mall = session.slot.floor.mall
        elif session.reservation and session.reservation.slot and session.reservation.slot.floor:
            resolved_mall = session.reservation.slot.floor.mall
        elif db is not None:
            if session.slot_id:
                slot = db.query(ParkingSlot).filter(ParkingSlot.id == session.slot_id).first()
                if slot and slot.floor:
                    resolved_mall = slot.floor.mall

    grace_period = 15
    interval_min = 15
    penalty_rate = Decimal("30.00")
    currency = "INR"

    if resolved_mall:
        if resolved_mall.grace_period_minutes is not None:
            grace_period = resolved_mall.grace_period_minutes
        if resolved_mall.overstay_interval_minutes is not None:
            interval_min = resolved_mall.overstay_interval_minutes
        if resolved_mall.overstay_penalty_rate is not None:
            penalty_rate = Decimal(str(resolved_mall.overstay_penalty_rate))
        if resolved_mall.currency:
            currency = resolved_mall.currency

    # 2. Resolve booked end time
    booked_end = None
    if session.reservation_id is not None and db is not None:
        res = db.query(Reservation).filter(Reservation.id == session.reservation_id).first()
        if res and res.end_time is not None:
            booked_end = res.end_time
    if booked_end is None and session.reservation is not None and session.reservation.end_time is not None:
        booked_end = session.reservation.end_time
    if booked_end is None and session.scheduled_end_time is not None:
        booked_end = session.scheduled_end_time

    # 3. Determine exit time
    exit_ts = actual_exit_time
    if exit_ts is None:
        if session.actual_exit_time is not None:
            exit_ts = session.actual_exit_time
        elif session.exit_time is not None:
            exit_ts = session.exit_time
        else:
            exit_ts = datetime.now(timezone.utc)

    # 4. Perform calculation
    result = calculate_overstay_penalty(
        booked_end_time=booked_end,
        actual_exit_time=exit_ts,
        grace_period_minutes=grace_period,
        overstay_interval_minutes=interval_min,
        overstay_penalty_rate=penalty_rate,
        currency=currency,
    )

    # 5. Store breakdown in ParkingSession if requested
    if apply_to_session:
        session.overstay_raw_minutes = result.overstay_raw_minutes
        session.grace_period_applied_minutes = result.grace_period_applied_minutes
        session.chargeable_overstay_minutes = result.chargeable_overstay_minutes
        session.overstay_penalty_fee = result.overstay_penalty_fee
        if session.actual_exit_time is None and actual_exit_time is not None:
            session.actual_exit_time = to_utc(actual_exit_time)
        if result.requires_payment:
            if session.checkout_payment_status != "PAID":
                session.checkout_payment_status = "PENDING"
        else:
            if session.checkout_payment_status != "PAID":
                session.checkout_payment_status = "NOT_REQUIRED"

    return result


def calculate_overstay(
    session: ParkingSession,
    mall: Optional[Mall] = None,
    actual_exit_time: Optional[datetime] = None,
    apply_to_session: bool = False,
    db: Optional[Session] = None
) -> PenaltyCalculationResult:
    """
    Alias for calculate_session_overstay.
    Provides direct compatibility with Phase 2 Checklist Step 5 specification.
    """
    return calculate_session_overstay(
        session=session,
        mall=mall,
        actual_exit_time=actual_exit_time,
        apply_to_session=apply_to_session,
        db=db
    )
