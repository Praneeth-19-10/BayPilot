"""
Unit tests for ParkSmart Overstay Penalty Calculation Service (Phase 2 - Step 5).

Tests boundary conditions, exact interval calculations, Decimal arithmetic precision,
UTC timezone normalization, mall policy inheritance, and session state persistence.
Specifically tests corrected response semantics for is_late_departure, is_within_grace, and is_overstay.
"""

from datetime import datetime, timezone, timedelta
from decimal import Decimal
import pytest

from backend.app.models.entities import ParkingSession, Mall, Floor, ParkingSlot, Reservation
from backend.app.services.penalty_service import (
    calculate_overstay_penalty,
    calculate_session_overstay,
    calculate_overstay,
    to_utc,
    PenaltyCalculationResult
)


class TestPenaltyServiceBoundaryConditions:
    """Tests all boundary conditions specified in MOBILE_INTEGRATION_PLAN.md Section 6 and Step 5 checklist."""

    def test_early_checkout(self):
        """Condition: actual_exit_time < booked_end_time -> All three flags False, zero fee."""
        booked_end = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)
        actual_exit = datetime(2026, 11, 9, 11, 45, 0, tzinfo=timezone.utc)

        result = calculate_overstay_penalty(
            booked_end_time=booked_end,
            actual_exit_time=actual_exit,
            grace_period_minutes=15,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("30.00")
        )

        assert result.is_late_departure is False
        assert result.is_within_grace is False
        assert result.is_overstay is False
        assert result.raw_overstay_seconds == 0
        assert result.overstay_raw_minutes == 0
        assert result.grace_period_applied_minutes == 0
        assert result.chargeable_overstay_seconds == 0
        assert result.chargeable_overstay_minutes == 0
        assert result.chargeable_intervals == 0
        assert result.overstay_penalty_fee == Decimal("0.00")
        assert result.requires_payment is False

    def test_ontime_checkout(self):
        """Condition: actual_exit_time == booked_end_time -> Delta = 0, all three flags False, zero fee."""
        booked_end = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)
        actual_exit = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)

        result = calculate_overstay_penalty(
            booked_end_time=booked_end,
            actual_exit_time=actual_exit,
            grace_period_minutes=15,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("30.00")
        )

        assert result.is_late_departure is False
        assert result.is_within_grace is False
        assert result.is_overstay is False
        assert result.raw_overstay_seconds == 0
        assert result.overstay_raw_minutes == 0
        assert result.grace_period_applied_minutes == 0
        assert result.chargeable_overstay_minutes == 0
        assert result.chargeable_intervals == 0
        assert result.overstay_penalty_fee == Decimal("0.00")
        assert result.requires_payment is False

    def test_five_minutes_late_within_fifteen_minute_grace(self):
        """Condition: 5 minutes late within 15-minute grace -> is_late_departure=True, is_within_grace=True, is_overstay=False."""
        booked_end = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)
        actual_exit = datetime(2026, 11, 9, 12, 5, 0, tzinfo=timezone.utc)

        result = calculate_overstay_penalty(
            booked_end_time=booked_end,
            actual_exit_time=actual_exit,
            grace_period_minutes=15,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("30.00")
        )

        assert result.is_late_departure is True
        assert result.is_within_grace is True
        assert result.is_overstay is False
        assert result.raw_overstay_seconds == 300
        assert result.overstay_raw_minutes == 5
        assert result.grace_period_applied_minutes == 5
        assert result.chargeable_overstay_seconds == 0
        assert result.chargeable_overstay_minutes == 0
        assert result.chargeable_intervals == 0
        assert result.overstay_penalty_fee == Decimal("0.00")
        assert result.requires_payment is False

    def test_within_grace_period(self):
        """Condition: 10 minutes late within 15-minute grace buffer -> is_late_departure=True, is_within_grace=True, is_overstay=False."""
        booked_end = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)
        actual_exit = datetime(2026, 11, 9, 12, 10, 0, tzinfo=timezone.utc)

        result = calculate_overstay_penalty(
            booked_end_time=booked_end,
            actual_exit_time=actual_exit,
            grace_period_minutes=15,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("30.00")
        )

        assert result.is_late_departure is True
        assert result.is_within_grace is True
        assert result.is_overstay is False
        assert result.raw_overstay_seconds == 600
        assert result.overstay_raw_minutes == 10
        assert result.grace_period_applied_minutes == 10
        assert result.chargeable_overstay_seconds == 0
        assert result.chargeable_overstay_minutes == 0
        assert result.chargeable_intervals == 0
        assert result.overstay_penalty_fee == Decimal("0.00")
        assert result.requires_payment is False

    def test_exact_grace_period_boundary(self):
        """Condition: exit exactly at grace period limit (raw == grace) -> is_late=True, is_within_grace=True, is_overstay=False, zero fee."""
        booked_end = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)
        # Exactly 15 minutes past booked end
        actual_exit = datetime(2026, 11, 9, 12, 15, 0, tzinfo=timezone.utc)

        result = calculate_overstay_penalty(
            booked_end_time=booked_end,
            actual_exit_time=actual_exit,
            grace_period_minutes=15,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("30.00")
        )

        assert result.is_late_departure is True
        assert result.is_within_grace is True
        assert result.is_overstay is False
        assert result.raw_overstay_seconds == 900
        assert result.overstay_raw_minutes == 15
        assert result.grace_period_applied_minutes == 15
        assert result.chargeable_overstay_seconds == 0
        assert result.chargeable_overstay_minutes == 0
        assert result.chargeable_intervals == 0
        assert result.overstay_penalty_fee == Decimal("0.00")
        assert result.requires_payment is False

    def test_one_second_past_grace_period(self):
        """
        Condition: exit 1 second past grace period limit.
        Grace = 15 min (900s), Exit = +901s.
        is_late_departure=True, is_within_grace=False, is_overstay=True.
        Chargeable = 1s -> ceil(1/900) = 1 started interval -> 1x rate.
        """
        booked_end = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)
        actual_exit = datetime(2026, 11, 9, 12, 15, 1, tzinfo=timezone.utc)

        result = calculate_overstay_penalty(
            booked_end_time=booked_end,
            actual_exit_time=actual_exit,
            grace_period_minutes=15,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("30.00")
        )

        assert result.is_late_departure is True
        assert result.is_within_grace is False
        assert result.is_overstay is True
        assert result.raw_overstay_seconds == 901
        assert result.overstay_raw_minutes == 16  # 901s rounds up to 16 min raw
        assert result.grace_period_applied_minutes == 15
        assert result.chargeable_overstay_seconds == 1
        assert result.chargeable_overstay_minutes == 1  # 1s rounds up to 1 min chargeable
        assert result.chargeable_intervals == 1
        assert result.overstay_penalty_fee == Decimal("30.00")
        assert result.requires_payment is True

    def test_prompt_and_plan_canonical_scenario(self):
        """
        Scenario from project requirements & Mobile Integration Plan Section 10 (T-09):
          booked_end: 12:00
          actual_exit: 12:35 (35 min raw)
          grace_period: 10 min
          overstay_interval: 15 min
          overstay_penalty_rate: 20.00
          Chargeable: 35 - 10 = 25 min -> ceil(25 / 15) = 2 intervals
          Penalty: 2 * 20.00 = 40.00
          Flags: is_late_departure=True, is_within_grace=False, is_overstay=True
        """
        booked_end = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)
        actual_exit = datetime(2026, 11, 9, 12, 35, 0, tzinfo=timezone.utc)

        result = calculate_overstay_penalty(
            booked_end_time=booked_end,
            actual_exit_time=actual_exit,
            grace_period_minutes=10,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("20.00")
        )

        assert result.is_late_departure is True
        assert result.is_within_grace is False
        assert result.is_overstay is True
        assert result.raw_overstay_seconds == 2100
        assert result.overstay_raw_minutes == 35
        assert result.grace_period_applied_minutes == 10
        assert result.chargeable_overstay_seconds == 1500
        assert result.chargeable_overstay_minutes == 25
        assert result.chargeable_intervals == 2
        assert result.overstay_penalty_fee == Decimal("40.00")
        assert result.requires_payment is True

    def test_exact_interval_boundary_and_second_interval(self):
        """
        Verify exact billing block transitions:
        Grace = 15 min, Interval = 15 min, Rate = 30.00
          +30 min raw -> +15 min chargeable (900s) -> exactly 1 interval -> 30.00
          +30 min 1s raw -> +15 min 1s chargeable (901s) -> 2 intervals -> 60.00
          +45 min raw -> +30 min chargeable (1800s) -> exactly 2 intervals -> 60.00
          +45 min 1s raw -> +30 min 1s chargeable (1801s) -> 3 intervals -> 90.00
        """
        booked_end = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)

        # 1. Exactly 1 interval completed
        exit_1_exact = datetime(2026, 11, 9, 12, 30, 0, tzinfo=timezone.utc)
        res1 = calculate_overstay_penalty(booked_end, exit_1_exact, 15, 15, Decimal("30.00"))
        assert res1.is_late_departure is True
        assert res1.is_within_grace is False
        assert res1.is_overstay is True
        assert res1.chargeable_overstay_minutes == 15
        assert res1.chargeable_intervals == 1
        assert res1.overstay_penalty_fee == Decimal("30.00")

        # 2. 1 second into second interval
        exit_2_start = datetime(2026, 11, 9, 12, 30, 1, tzinfo=timezone.utc)
        res2 = calculate_overstay_penalty(booked_end, exit_2_start, 15, 15, Decimal("30.00"))
        assert res2.is_late_departure is True
        assert res2.is_within_grace is False
        assert res2.is_overstay is True
        assert res2.chargeable_overstay_seconds == 901
        assert res2.chargeable_overstay_minutes == 16
        assert res2.chargeable_intervals == 2
        assert res2.overstay_penalty_fee == Decimal("60.00")

        # 3. Exactly 2 intervals completed
        exit_2_exact = datetime(2026, 11, 9, 12, 45, 0, tzinfo=timezone.utc)
        res3 = calculate_overstay_penalty(booked_end, exit_2_exact, 15, 15, Decimal("30.00"))
        assert res3.is_late_departure is True
        assert res3.is_within_grace is False
        assert res3.is_overstay is True
        assert res3.chargeable_overstay_minutes == 30
        assert res3.chargeable_intervals == 2
        assert res3.overstay_penalty_fee == Decimal("60.00")

        # 4. 1 second into third interval
        exit_3_start = datetime(2026, 11, 9, 12, 45, 1, tzinfo=timezone.utc)
        res4 = calculate_overstay_penalty(booked_end, exit_3_start, 15, 15, Decimal("30.00"))
        assert res4.is_late_departure is True
        assert res4.is_within_grace is False
        assert res4.is_overstay is True
        assert res4.chargeable_overstay_seconds == 1801
        assert res4.chargeable_intervals == 3
        assert res4.overstay_penalty_fee == Decimal("90.00")

    def test_missing_timestamps_unbooked_session(self):
        """Condition: booked_end_time is None (walk-in drive-up session). All flags False, zero penalty."""
        result = calculate_overstay_penalty(
            booked_end_time=None,
            actual_exit_time=datetime(2026, 11, 9, 15, 0, 0, tzinfo=timezone.utc),
            grace_period_minutes=15,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("30.00")
        )

        assert result.is_late_departure is False
        assert result.is_within_grace is False
        assert result.is_overstay is False
        assert result.raw_overstay_seconds == 0
        assert result.overstay_raw_minutes == 0
        assert result.grace_period_applied_minutes == 0
        assert result.chargeable_overstay_minutes == 0
        assert result.chargeable_intervals == 0
        assert result.overstay_penalty_fee == Decimal("0.00")
        assert result.requires_payment is False

    def test_decimal_precision_and_rounding(self):
        """Verify Decimal ROUND_HALF_UP rounding and avoidance of float floating-point errors."""
        booked_end = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)
        # 3 started intervals (Grace=10, Interval=15, Exit=+45min -> Chargeable=35min -> ceil(35/15) = 3)
        actual_exit = datetime(2026, 11, 9, 12, 45, 0, tzinfo=timezone.utc)

        # Rate with 2 decimal places: 33.33 * 3 = 99.99
        res = calculate_overstay_penalty(
            booked_end_time=booked_end,
            actual_exit_time=actual_exit,
            grace_period_minutes=10,
            overstay_interval_minutes=15,
            overstay_penalty_rate="33.33"
        )
        assert res.is_late_departure is True
        assert res.is_within_grace is False
        assert res.is_overstay is True
        assert res.chargeable_intervals == 3
        assert res.overstay_penalty_fee == Decimal("99.99")
        assert isinstance(res.overstay_penalty_fee, Decimal)

        # Fractional half-up round: 12.345 -> 12.35
        res_half_up = calculate_overstay_penalty(
            booked_end_time=booked_end,
            actual_exit_time=datetime(2026, 11, 9, 12, 11, 0, tzinfo=timezone.utc),  # 1 min overstay, 0 grace -> 1 interval
            grace_period_minutes=0,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("12.345")
        )
        assert res_half_up.chargeable_intervals == 1
        assert res_half_up.overstay_penalty_fee == Decimal("12.35")

    def test_validation_errors(self):
        """Verify that invalid policies (interval <= 0, negative grace, negative rate) raise ValueError."""
        booked_end = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)

        with pytest.raises(ValueError, match="Invalid overstay_interval_minutes"):
            calculate_overstay_penalty(booked_end, overstay_interval_minutes=0)

        with pytest.raises(ValueError, match="Invalid overstay_interval_minutes"):
            calculate_overstay_penalty(booked_end, overstay_interval_minutes=-5)

        with pytest.raises(ValueError, match="Invalid grace_period_minutes"):
            calculate_overstay_penalty(booked_end, grace_period_minutes=-1)

        with pytest.raises(ValueError, match="Invalid overstay_penalty_rate"):
            calculate_overstay_penalty(booked_end, overstay_penalty_rate=Decimal("-10.00"))


class TestTimezoneAndCompatibility:
    """Tests UTC timezone handling and data structure interfaces."""

    def test_to_utc_normalization(self):
        """Naive datetimes are assumed UTC; aware datetimes are converted to UTC."""
        naive = datetime(2026, 11, 9, 12, 0, 0)
        utc_naive = to_utc(naive)
        assert utc_naive.tzinfo == timezone.utc
        assert utc_naive.hour == 12

        # IST offset: UTC+5:30 -> 17:30 IST is 12:00 UTC
        ist_tz = timezone(timedelta(hours=5, minutes=30))
        ist_time = datetime(2026, 11, 9, 17, 30, 0, tzinfo=ist_tz)
        utc_from_ist = to_utc(ist_time)
        assert utc_from_ist.tzinfo == timezone.utc
        assert utc_from_ist.hour == 12

        assert to_utc(None) is None

    def test_timezone_delta_identical(self):
        """Confirm identical calculation delta when input is naive UTC vs aware UTC vs IST."""
        booked_utc = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)
        exit_utc = datetime(2026, 11, 9, 12, 35, 0, tzinfo=timezone.utc)

        # Same instant in IST (Asia/Kolkata UTC+5:30)
        ist = timezone(timedelta(hours=5, minutes=30))
        booked_ist = datetime(2026, 11, 9, 17, 30, 0, tzinfo=ist)
        exit_ist = datetime(2026, 11, 9, 18, 5, 0, tzinfo=ist)

        res_utc = calculate_overstay_penalty(booked_utc, exit_utc, 10, 15, 20)
        res_ist = calculate_overstay_penalty(booked_ist, exit_ist, 10, 15, 20)

        assert res_utc.overstay_penalty_fee == res_ist.overstay_penalty_fee == Decimal("40.00")
        assert res_utc.chargeable_intervals == res_ist.chargeable_intervals == 2
        assert res_utc.is_late_departure == res_ist.is_late_departure == True
        assert res_utc.is_within_grace == res_ist.is_within_grace == False
        assert res_utc.is_overstay == res_ist.is_overstay == True

    def test_result_properties_and_dict_access(self):
        """Verify convenience properties and dictionary compatibility."""
        booked = datetime(2026, 11, 9, 12, 0, 0, tzinfo=timezone.utc)
        exit_ts = datetime(2026, 11, 9, 12, 35, 0, tzinfo=timezone.utc)
        res = calculate_overstay_penalty(booked, exit_ts, 10, 15, 20)

        # Properties
        assert res.raw_overstay_minutes == 35
        assert res.grace_applied == 10
        assert res.chargeable_minutes == 25
        assert res.intervals == 2
        assert res.penalty_fee == Decimal("40.00")

        # Dict-like indexing
        assert res["penalty_fee"] == 40.0
        assert res["overstay_penalty_fee"] == "40.00"
        assert res["intervals"] == 2
        assert res["raw_overstay_minutes"] == 35
        assert res["is_late_departure"] is True
        assert res["is_within_grace"] is False
        assert res["is_overstay"] is True

        # Serialization to dict
        d = res.to_dict()
        assert d["is_late_departure"] is True
        assert d["is_within_grace"] is False
        assert d["is_overstay"] is True
        assert d["currency"] == "INR"
        assert d["requires_payment"] is True


class TestORMEntityIntegration:
    """Tests calculate_session_overstay and calculate_overstay with ORM models."""

    def test_session_overstay_with_mall_policy(self):
        """Session calculates overstay using Mall entity policy."""
        mall = Mall(
            name="Forum South Bangalore",
            grace_period_minutes=10,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("25.00"),
            currency="INR"
        )
        session = ParkingSession(
            session_code="SESS-TEST-01",
            scheduled_end_time=datetime(2026, 11, 9, 14, 0, 0, tzinfo=timezone.utc),
            checkout_payment_status="NOT_REQUIRED"
        )
        exit_time = datetime(2026, 11, 9, 14, 40, 0, tzinfo=timezone.utc)

        result = calculate_session_overstay(
            session=session,
            mall=mall,
            actual_exit_time=exit_time,
            apply_to_session=True
        )

        # 40 min raw - 10 min grace = 30 min chargeable -> ceil(30/15) = 2 intervals * 25 = 50.00
        assert result.is_late_departure is True
        assert result.is_within_grace is False
        assert result.is_overstay is True
        assert result.chargeable_intervals == 2
        assert result.overstay_penalty_fee == Decimal("50.00")

        # Verify applied fields on session entity
        assert session.overstay_raw_minutes == 40
        assert session.grace_period_applied_minutes == 10
        assert session.chargeable_overstay_minutes == 30
        assert session.overstay_penalty_fee == Decimal("50.00")
        assert session.checkout_payment_status == "PENDING"
        assert session.actual_exit_time == exit_time

    def test_session_ontime_preserves_not_required(self):
        """Early or on-time session keeps checkout_payment_status as NOT_REQUIRED."""
        mall = Mall(
            name="Orion Mall",
            grace_period_minutes=15,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("30.00")
        )
        session = ParkingSession(
            session_code="SESS-TEST-02",
            scheduled_end_time=datetime(2026, 11, 9, 16, 0, 0, tzinfo=timezone.utc),
            checkout_payment_status="NOT_REQUIRED"
        )
        exit_time = datetime(2026, 11, 9, 15, 50, 0, tzinfo=timezone.utc)

        result = calculate_overstay(
            session=session,
            mall=mall,
            actual_exit_time=exit_time,
            apply_to_session=True
        )

        assert result.is_late_departure is False
        assert result.is_within_grace is False
        assert result.is_overstay is False
        assert session.overstay_penalty_fee == Decimal("0.00")
        assert session.checkout_payment_status == "NOT_REQUIRED"

    def test_session_within_grace_preserves_not_required(self):
        """Session exiting within grace sets is_within_grace=True, is_overstay=False, checkout_payment_status=NOT_REQUIRED."""
        mall = Mall(
            name="Forum South Bangalore",
            grace_period_minutes=15,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("30.00")
        )
        session = ParkingSession(
            session_code="SESS-TEST-02B",
            scheduled_end_time=datetime(2026, 11, 9, 16, 0, 0, tzinfo=timezone.utc),
            checkout_payment_status="NOT_REQUIRED"
        )
        exit_time = datetime(2026, 11, 9, 16, 5, 0, tzinfo=timezone.utc)  # 5 min late (within 15 min grace)

        result = calculate_overstay(
            session=session,
            mall=mall,
            actual_exit_time=exit_time,
            apply_to_session=True
        )

        assert result.is_late_departure is True
        assert result.is_within_grace is True
        assert result.is_overstay is False
        assert result.requires_payment is False
        assert session.overstay_penalty_fee == Decimal("0.00")
        assert session.checkout_payment_status == "NOT_REQUIRED"

    def test_session_already_paid_status_is_preserved(self):
        """If session checkout_payment_status is already PAID, it is not overwritten to PENDING."""
        mall = Mall(
            grace_period_minutes=10,
            overstay_interval_minutes=15,
            overstay_penalty_rate=Decimal("20.00")
        )
        session = ParkingSession(
            session_code="SESS-TEST-03",
            scheduled_end_time=datetime(2026, 11, 9, 14, 0, 0, tzinfo=timezone.utc),
            checkout_payment_status="PAID"
        )
        exit_time = datetime(2026, 11, 9, 14, 35, 0, tzinfo=timezone.utc)

        calculate_session_overstay(
            session=session,
            mall=mall,
            actual_exit_time=exit_time,
            apply_to_session=True
        )

        assert session.overstay_penalty_fee == Decimal("40.00")
        assert session.checkout_payment_status == "PAID"  # Preserved
