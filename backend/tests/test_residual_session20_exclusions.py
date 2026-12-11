"""
BayPilot Regression Tests for Removal of Residual Session #20 Exclusions.

Verifies against isolated temporary SQLite databases:
  1. Valid active overstay-eligible ParkingSession id=20 is processed identically
     by monitor_active_overstays(db).
  2. Valid active overstay-eligible session with another ID (e.g. id=21) follows
     the exact same scheduler rules.
  3. Completed, within-grace, or non-overstay sessions remain excluded by
     legitimate business rules.
  4. Admin overstay alerts endpoint (GET /api/admin/alerts) reports eligible
     overstay sessions regardless of id=20.
  5. Configuration-driven protection (ENABLE_BACKGROUND_OVERSTAY_MONITOR=False
     in local .env vs True default in Settings) protects local baseline DB
     fixtures during background scheduler iterations without hardcoded ID checks,
     while normal enabled mode processes all active sessions.
"""

import asyncio
import os
import tempfile
import uuid
from datetime import datetime, timedelta, timezone
from decimal import Decimal
from unittest.mock import AsyncMock, patch

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.core.config import Settings, settings
from backend.app.core.security import create_access_token, get_password_hash
from backend.app.database.session import get_db
from backend.app.main import app
from backend.app.models.entities import (
    Base,
    BayType,
    Floor,
    Mall,
    Notification,
    ParkingSession,
    ParkingSlot,
    PaymentStatus,
    PhysicalStatus,
    Reservation,
    ReservationStatus,
    SessionStatus,
    User,
    UserRole,
    Vehicle,
)
from backend.app.services.scheduler_service import (
    monitor_active_overstays,
    run_scheduler_iteration,
    scheduler_state,
)
from backend.app.websocket.manager import ws_manager


@pytest.fixture
def isolated_overstay_env():
    """Creates a clean per-test isolated SQLite DB and restores global overrides & scheduler state."""
    temp_dir = tempfile.mkdtemp()
    temp_db_path = os.path.join(temp_dir, "test_residual_session20.db")
    engine = create_engine(
        f"sqlite:///{temp_db_path}",
        connect_args={"check_same_thread": False},
    )
    TestingSessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
    Base.metadata.create_all(bind=engine)

    db = TestingSessionLocal()
    admin = User(
        id=1,
        email="admin@example.com",
        hashed_password=get_password_hash("AdminPass123!"),
        full_name="Admin User",
        role=UserRole.ADMIN.value,
    )
    cust = User(
        id=2,
        email="driver@example.com",
        hashed_password=get_password_hash("CustPass123!"),
        full_name="Driver User",
        role=UserRole.CUSTOMER.value,
    )
    db.add_all([admin, cust])
    db.flush()

    vehicle = Vehicle(
        id=1,
        user_id=cust.id,
        license_plate="KA05ZZ2020",
        vehicle_type="car",
        is_default=True,
    )
    mall = Mall(
        id=1,
        name="Isolation Mall",
        slug="isolation-mall",
        address="Brigade Rd",
        city="Bengaluru",
        base_hourly_rate=40.0,
        grace_period_minutes=15,
        overstay_penalty_rate=Decimal("30.00"),
        overstay_interval_minutes=15,
        is_active=True,
    )
    db.add_all([vehicle, mall])
    db.flush()

    floor = Floor(
        id=1,
        mall_id=mall.id,
        floor_code="B1",
        name="Basement 1",
        floor_level=1,
        total_slots=5,
        is_active=True,
    )
    db.add(floor)
    db.flush()

    slots = [
        ParkingSlot(
            id=i,
            floor_id=floor.id,
            slot_code=f"B1-ISO-{i:02d}",
            bay_type=BayType.STANDARD.value,
            physical_status=PhysicalStatus.OCCUPIED.value,
            is_active=True,
        )
        for i in range(1, 6)
    ]
    db.add_all(slots)
    db.commit()
    db.close()

    original_override = app.dependency_overrides.get(get_db)
    saved_milestones = {k: set(v) for k, v in scheduler_state._sent_milestones.items()}
    saved_evals = scheduler_state.evaluations_count
    saved_detected = scheduler_state.overstay_sessions_detected
    saved_last_run = scheduler_state.last_run
    scheduler_state._sent_milestones.clear()

    def override_get_db():
        s = TestingSessionLocal()
        try:
            yield s
        finally:
            s.close()

    app.dependency_overrides[get_db] = override_get_db
    client = TestClient(app)

    yield TestingSessionLocal, client

    scheduler_state._sent_milestones = saved_milestones
    scheduler_state.evaluations_count = saved_evals
    scheduler_state.overstay_sessions_detected = saved_detected
    scheduler_state.last_run = saved_last_run

    if original_override is not None:
        app.dependency_overrides[get_db] = original_override
    else:
        app.dependency_overrides.pop(get_db, None)

    Base.metadata.drop_all(bind=engine)
    engine.dispose()
    try:
        os.remove(temp_db_path)
        os.rmdir(temp_dir)
    except Exception:
        pass


def _seed_session(
    db,
    session_id: int,
    reservation_id: int,
    slot_id: int,
    end_offset_minutes: int,
    status: str = SessionStatus.ACTIVE.value,
):
    """Helper to insert a reservation + parking session at a controlled scheduled end offset."""
    now = datetime.now(timezone.utc)
    sched_start = (now - timedelta(hours=3)).replace(tzinfo=None)
    sched_end = (now + timedelta(minutes=end_offset_minutes)).replace(tzinfo=None)

    res = Reservation(
        id=reservation_id,
        reservation_code=f"RES-ISO-{reservation_id:04d}",
        qr_token=f"FP-ISO-{uuid.uuid4().hex[:8].upper()}",
        user_id=2,
        slot_id=slot_id,
        vehicle_id=1,
        start_time=sched_start,
        end_time=sched_end,
        status=ReservationStatus.CHECKED_IN.value if status == SessionStatus.ACTIVE.value else ReservationStatus.COMPLETED.value,
        payment_status=PaymentStatus.PAID.value,
        total_amount=80.0,
    )
    sess = ParkingSession(
        id=session_id,
        session_code=f"SES-ISO-{session_id:04d}",
        reservation_id=reservation_id,
        slot_id=slot_id,
        user_id=2,
        vehicle_id=1,
        entry_time=sched_start,
        scheduled_start_time=sched_start,
        scheduled_end_time=sched_end,
        status=status,
        payment_status=PaymentStatus.PENDING.value,
    )
    db.add_all([res, sess])
    db.commit()
    return sess


def test_scheduler_processes_session_id_20_and_other_ids_identically(isolated_overstay_env):
    """Overstay-eligible session id=20 and another id=21 receive identical penalty/notification processing."""
    SessionFactory, _ = isolated_overstay_env
    db = SessionFactory()
    try:
        # Both sessions ended 35 minutes ago (15m grace + 20m chargeable = 2 intervals -> Rs. 60.00)
        _seed_session(db, session_id=20, reservation_id=27, slot_id=1, end_offset_minutes=-35)
        _seed_session(db, session_id=21, reservation_id=28, slot_id=2, end_offset_minutes=-35)

        summary = monitor_active_overstays(db)
        assert summary["active_evaluated"] == 2
        assert summary["overstay_count"] == 2

        db.expire_all()
        s20 = db.query(ParkingSession).filter(ParkingSession.id == 20).first()
        s21 = db.query(ParkingSession).filter(ParkingSession.id == 21).first()

        assert s20.overstay_penalty_fee == Decimal("60.00")
        assert s21.overstay_penalty_fee == Decimal("60.00")
        assert s20.chargeable_overstay_minutes == s21.chargeable_overstay_minutes >= 20

        overstay_notifs = (
            db.query(Notification)
            .filter(Notification.title == "Overstay Fee Notice")
            .all()
        )
        assert len(overstay_notifs) == 2
        msgs = "\n".join(n.message for n in overstay_notifs)
        assert "SES-ISO-0020" in msgs
        assert "SES-ISO-0021" in msgs
    finally:
        db.close()


def test_scheduler_excludes_completed_within_grace_and_non_overstay_sessions(isolated_overstay_env):
    """Legitimate business eligibility rules still exclude completed, within-grace, and future-end sessions."""
    SessionFactory, _ = isolated_overstay_env
    db = SessionFactory()
    try:
        # 1. Eligible active overstay id=20 (35m past end)
        _seed_session(db, session_id=20, reservation_id=27, slot_id=1, end_offset_minutes=-35)
        # 2. Active within 15m grace period (5m past end -> no overstay fee)
        _seed_session(db, session_id=22, reservation_id=29, slot_id=2, end_offset_minutes=-5)
        # 3. Active within scheduled booking (45m remaining -> no overstay or grace)
        _seed_session(db, session_id=23, reservation_id=30, slot_id=3, end_offset_minutes=45)
        # 4. Already completed overdue session (status=COMPLETED -> skipped by ACTIVE filter)
        _seed_session(
            db,
            session_id=24,
            reservation_id=31,
            slot_id=4,
            end_offset_minutes=-90,
            status=SessionStatus.COMPLETED.value,
        )

        summary = monitor_active_overstays(db)
        assert summary["active_evaluated"] == 3
        assert summary["overstay_count"] == 1
        assert summary["grace_count"] == 1
        assert summary["expiring_soon_count"] == 0

        db.expire_all()
        s20 = db.query(ParkingSession).filter(ParkingSession.id == 20).first()
        s22 = db.query(ParkingSession).filter(ParkingSession.id == 22).first()
        s23 = db.query(ParkingSession).filter(ParkingSession.id == 23).first()
        s24 = db.query(ParkingSession).filter(ParkingSession.id == 24).first()

        assert s20.overstay_penalty_fee == Decimal("60.00")
        assert s22.overstay_penalty_fee == Decimal("0.00")
        assert s23.overstay_penalty_fee == Decimal("0.00")
        assert s24.overstay_penalty_fee == Decimal("0.00")
        assert db.query(Notification).filter(Notification.title == "Overstay Fee Notice").count() == 1
        assert db.query(Notification).filter(Notification.title == "Grace Period Active").count() == 1
    finally:
        db.close()


def test_admin_alerts_reports_overstay_session_id_20_consistently(isolated_overstay_env):
    """GET /api/admin/alerts does not suppress active overstay alerts for id=20."""
    SessionFactory, client = isolated_overstay_env
    db = SessionFactory()
    try:
        _seed_session(db, session_id=20, reservation_id=27, slot_id=1, end_offset_minutes=-35)
        _seed_session(db, session_id=21, reservation_id=28, slot_id=2, end_offset_minutes=-35)
        _seed_session(db, session_id=22, reservation_id=29, slot_id=3, end_offset_minutes=30)
        _seed_session(
            db,
            session_id=23,
            reservation_id=30,
            slot_id=4,
            end_offset_minutes=-60,
            status=SessionStatus.COMPLETED.value,
        )
    finally:
        db.close()

    admin_token = create_access_token(data={"sub": "1", "role": "admin"})
    res = client.get(
        "/api/admin/alerts?mall_id=1",
        headers={"Authorization": f"Bearer {admin_token}"},
    )
    assert res.status_code == 200, res.text
    overstay_ids = {
        item["id"] for item in res.json() if item["category"] == "OVERSTAY_ACTIVE"
    }
    assert "sess-overstay-20" in overstay_ids
    assert "sess-overstay-21" in overstay_ids
    assert "sess-overstay-22" not in overstay_ids
    assert "sess-overstay-23" not in overstay_ids


def test_env_configuration_protects_local_fixture_without_hardcoded_ids(
    isolated_overstay_env, monkeypatch
):
    """Local config disables background overstay mutation while enabled config runs uniformly."""
    # 1. Verify production Settings default keeps scheduler monitor enabled,
    # while local .env sets ENABLE_BACKGROUND_OVERSTAY_MONITOR=false.
    assert Settings.model_fields["ENABLE_BACKGROUND_OVERSTAY_MONITOR"].default is True
    local_settings = Settings(_env_file=".env")
    assert local_settings.ENABLE_BACKGROUND_OVERSTAY_MONITOR is False

    SessionFactory, _ = isolated_overstay_env
    db = SessionFactory()
    try:
        _seed_session(db, session_id=20, reservation_id=27, slot_id=1, end_offset_minutes=-35)

        # 2. With ENABLE_BACKGROUND_OVERSTAY_MONITOR=False (local fixture protection):
        monkeypatch.setattr(settings, "ENABLE_BACKGROUND_OVERSTAY_MONITOR", False)
        with patch.object(ws_manager, "broadcast_admin_update", new_callable=AsyncMock) as mock_ws:
            iter_disabled = asyncio.run(run_scheduler_iteration(db))
        assert iter_disabled["overstay"] is None
        mock_ws.assert_not_called()

        db.expire_all()
        s20_protected = db.query(ParkingSession).filter(ParkingSession.id == 20).first()
        assert s20_protected.overstay_penalty_fee == Decimal("0.00")
        assert s20_protected.overstay_raw_minutes == 0
        assert db.query(Notification).count() == 0

        # 3. With ENABLE_BACKGROUND_OVERSTAY_MONITOR=True (enabled environments):
        monkeypatch.setattr(settings, "ENABLE_BACKGROUND_OVERSTAY_MONITOR", True)
        with patch.object(ws_manager, "broadcast_admin_update", new_callable=AsyncMock) as mock_ws:
            iter_enabled = asyncio.run(run_scheduler_iteration(db))
        assert iter_enabled["overstay"] is not None
        assert iter_enabled["overstay"]["overstay_count"] == 1
        mock_ws.assert_called_once()

        db.expire_all()
        s20_evaluated = db.query(ParkingSession).filter(ParkingSession.id == 20).first()
        assert s20_evaluated.overstay_penalty_fee == Decimal("60.00")
        assert db.query(Notification).filter(Notification.title == "Overstay Fee Notice").count() == 1
    finally:
        db.close()
