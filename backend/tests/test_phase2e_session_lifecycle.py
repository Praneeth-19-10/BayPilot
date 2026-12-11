import json
import uuid
from datetime import datetime, timezone, timedelta
from decimal import Decimal
import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.main import app
from backend.tests.conftest import TEST_DB
from backend.app.models.entities import (
    User, Mall, Floor, ParkingSlot, Reservation, ParkingSession,
    ReservationStatus, SessionStatus, PaymentStatus, Payment,
    Camera, CameraSlotMapping
)
from backend.app.core.security import create_access_token

client = TestClient(app)

@pytest.fixture
def db():
    engine = create_engine(f"sqlite:///{TEST_DB}", connect_args={"check_same_thread": False})
    TestingSession = sessionmaker(bind=engine)
    session = TestingSession()
    try:
        yield session
    finally:
        session.close()
        engine.dispose()

@pytest.fixture
def customer_token(db):
    user = db.query(User).filter(User.id == 3).first()
    return create_access_token(data={"sub": str(user.id), "role": user.role})

@pytest.fixture
def auth_headers(customer_token):
    return {"Authorization": f"Bearer {customer_token}"}

class TestPhase2ESessionLifecycle:

    def test_01_checkin_success_creates_active_session_and_populates_schedule(self, db, auth_headers):
        """Valid confirmed and paid reservation check-in creates active session with schedule."""
        slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 20, ParkingSlot.physical_status == "AVAILABLE").first()
        if not slot:
            slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 10).first()

        now = datetime.now(timezone.utc)
        res_code = f"RES-P2E-{uuid.uuid4().hex[:6].upper()}"
        qr_token = f"FP-P2E-{uuid.uuid4().hex[:8].upper()}"
        start_time = now - timedelta(minutes=5)
        end_time = now + timedelta(hours=2)

        res = Reservation(
            reservation_code=res_code,
            user_id=3,
            slot_id=slot.id,
            start_time=start_time.replace(tzinfo=None),
            end_time=end_time.replace(tzinfo=None),
            status=ReservationStatus.CONFIRMED.value,
            payment_status=PaymentStatus.PAID.value,
            qr_token=qr_token,
            total_amount=80.0
        )
        db.add(res)
        db.commit()
        db.refresh(res)

        try:
            response = client.post("/api/parking/check-in", json={
                "qr_token": qr_token,
                "gate_id": "MAIN_GATE_01"
            }, headers=auth_headers)

            assert response.status_code == 200, response.text
            data = response.json()
            assert data["success"] is True
            assert data["barrier_open"] is True
            assert "SOFTWARE SIMULATION ONLY" in data["disclaimer"]
            session_id = data["session_id"]

            # Verify in DB
            db.expire_all()
            session = db.query(ParkingSession).filter(ParkingSession.id == session_id).first()
            assert session is not None
            assert session.status == SessionStatus.ACTIVE.value
            assert session.scheduled_start_time is not None
            assert session.scheduled_end_time is not None
            assert session.reservation_id == res.id

            # Verify reservation transitioned to CHECKED_IN
            updated_res = db.query(Reservation).filter(Reservation.id == res.id).first()
            assert updated_res.status == ReservationStatus.CHECKED_IN.value

            # Verify slot transitioned to OCCUPIED
            updated_slot = db.query(ParkingSlot).filter(ParkingSlot.id == slot.id).first()
            assert updated_slot.physical_status == "OCCUPIED"
        finally:
            s = db.query(ParkingSession).filter(ParkingSession.reservation_id == res.id).first()
            if s and s.id != 20:
                db.delete(s)
            db.delete(res)
            db.commit()

    def test_02_duplicate_checkin_prevented(self, db, auth_headers):
        """Duplicate check-in with same FastPass token returns 400 Bad Request."""
        slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 20).first()
        now = datetime.now(timezone.utc)
        qr_token = f"FP-DUP-{uuid.uuid4().hex[:8].upper()}"

        res = Reservation(
            reservation_code=f"RES-DUP-{uuid.uuid4().hex[:6].upper()}",
            user_id=3,
            slot_id=slot.id,
            start_time=(now - timedelta(minutes=5)).replace(tzinfo=None),
            end_time=(now + timedelta(hours=2)).replace(tzinfo=None),
            status=ReservationStatus.CONFIRMED.value,
            payment_status=PaymentStatus.PAID.value,
            qr_token=qr_token,
            total_amount=80.0
        )
        db.add(res)
        db.commit()

        try:
            # First check-in succeeds
            res1 = client.post("/api/parking/check-in", json={"qr_token": qr_token}, headers=auth_headers)
            assert res1.status_code == 200

            # Second check-in strictly rejected
            res2 = client.post("/api/parking/check-in", json={"qr_token": qr_token}, headers=auth_headers)
            assert res2.status_code == 400
            assert "Duplicate scan" in res2.json()["detail"]
        finally:
            s = db.query(ParkingSession).filter(ParkingSession.reservation_id == res.id).first()
            if s and s.id != 20:
                db.delete(s)
            db.delete(res)
            db.commit()

    def test_03_checkin_unpaid_sentinel_token_rejected(self, db, auth_headers):
        """Unpaid bookings with UNPAID_ sentinel token return 403 Forbidden."""
        response = client.post("/api/parking/check-in", json={
            "qr_token": "UNPAID_FP_FAKE_TOKEN_123"
        }, headers=auth_headers)
        assert response.status_code == 403
        assert "Payment has not been completed" in response.json()["detail"]

    def test_04_checkin_maintenance_bay_rejected(self, db, auth_headers):
        """Attempted check-in for a bay under MAINTENANCE is rejected with 409 Conflict."""
        slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 20).first()
        prev_status = slot.physical_status
        prev_maint = getattr(slot, "is_maintenance", False)

        slot.physical_status = "MAINTENANCE"
        if hasattr(slot, "is_maintenance"):
            slot.is_maintenance = True
        db.commit()

        now = datetime.now(timezone.utc)
        qr_token = f"FP-MAINT-{uuid.uuid4().hex[:8].upper()}"
        res = Reservation(
            reservation_code=f"RES-MAINT-{uuid.uuid4().hex[:6].upper()}",
            user_id=3,
            slot_id=slot.id,
            start_time=(now - timedelta(minutes=5)).replace(tzinfo=None),
            end_time=(now + timedelta(hours=2)).replace(tzinfo=None),
            status=ReservationStatus.CONFIRMED.value,
            payment_status=PaymentStatus.PAID.value,
            qr_token=qr_token,
            total_amount=80.0
        )
        db.add(res)
        db.commit()

        try:
            response = client.post("/api/parking/check-in", json={"qr_token": qr_token}, headers=auth_headers)
            assert response.status_code == 409
            assert "maintenance" in response.json()["detail"].lower()
        finally:
            slot.physical_status = prev_status
            if hasattr(slot, "is_maintenance"):
                slot.is_maintenance = prev_maint
            db.delete(res)
            db.commit()

    def test_05_protected_fixtures_strictly_untouched(self, db, auth_headers):
        """A different customer (user_id=3) cannot check out Session #20 (owned by user_id=2)."""
        # Attempt checkout on Session #20 as non-owner (auth_headers -> user_id=3)
        res_checkout = client.post("/api/parking/check-out", json={"session_id": 20}, headers=auth_headers)
        assert res_checkout.status_code == 403
        assert "not authorized" in res_checkout.json()["detail"].lower()

        # Verify Session #20 is still ACTIVE in DB
        s20 = db.query(ParkingSession).filter(ParkingSession.id == 20).first()
        assert s20.status == SessionStatus.ACTIVE.value
        assert s20.reservation_id == 27

    def test_06_checkout_without_overstay_requires_no_additional_fee(self, db, auth_headers):
        """Checkout within booked schedule has 0 overstay penalty and payment_status PAID."""
        slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 20).first()
        now = datetime.now(timezone.utc)
        qr_token = f"FP-CHKO-{uuid.uuid4().hex[:8].upper()}"

        res = Reservation(
            reservation_code=f"RES-CHKO-{uuid.uuid4().hex[:6].upper()}",
            user_id=3,
            slot_id=slot.id,
            start_time=(now - timedelta(minutes=30)).replace(tzinfo=None),
            end_time=(now + timedelta(minutes=90)).replace(tzinfo=None),
            status=ReservationStatus.CONFIRMED.value,
            payment_status=PaymentStatus.PAID.value,
            qr_token=qr_token,
            total_amount=80.0
        )
        db.add(res)
        db.commit()

        # Check-in
        checkin_res = client.post("/api/parking/check-in", json={"qr_token": qr_token}, headers=auth_headers)
        assert checkin_res.status_code == 200
        session_id = checkin_res.json()["session_id"]

        try:
            # Checkout
            checkout_res = client.post("/api/parking/check-out", json={"session_id": session_id}, headers=auth_headers)
            assert checkout_res.status_code == 200
            data = checkout_res.json()
            assert data["success"] is True
            assert data["is_overstay"] is False
            assert float(data["overstay_penalty_fee"]) == 0.0
            assert data["total_fee"] == 80.0
            assert data["payment_status"] == "PAID"
            assert data["checkout_payment_status"] == "NOT_REQUIRED"
            assert data["exit_barrier_status"] == "SIMULATED_OPENED"

            # DB verification
            db.expire_all()
            session = db.query(ParkingSession).filter(ParkingSession.id == session_id).first()
            assert session.status == SessionStatus.COMPLETED.value
            assert session.checkout_payment_status == "NOT_REQUIRED"

            # Verify no fake Payment record was created for zero-penalty checkout
            payments = db.query(Payment).filter(Payment.session_id == session_id).all()
            assert len(payments) == 0
        finally:
            s = db.query(ParkingSession).filter(ParkingSession.id == session_id).first()
            if s and s.id != 20:
                db.delete(s)
            db.delete(res)
            db.commit()

    def test_07_checkout_with_overstay_shows_pending_simulation_notice(self, db, auth_headers):
        """Checkout past grace period bills overstay with PAYMENT PENDING simulation notice."""
        slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 20).first()
        now = datetime.now(timezone.utc)
        qr_token = f"FP-OVS-{uuid.uuid4().hex[:8].upper()}"

        # Booked valid window: starts 2h ago, ends 30m in future so check-in is valid
        res = Reservation(
            reservation_code=f"RES-OVS-{uuid.uuid4().hex[:6].upper()}",
            user_id=3,
            slot_id=slot.id,
            start_time=(now - timedelta(hours=2)).replace(tzinfo=None),
            end_time=(now + timedelta(minutes=30)).replace(tzinfo=None),
            status=ReservationStatus.CONFIRMED.value,
            payment_status=PaymentStatus.PAID.value,
            qr_token=qr_token,
            total_amount=80.0
        )
        db.add(res)
        db.commit()

        checkin_res = client.post("/api/parking/check-in", json={"qr_token": qr_token}, headers=auth_headers)
        assert checkin_res.status_code == 200
        session_id = checkin_res.json()["session_id"]

        try:
            # Simulate overdue session: scheduled end time was 35 minutes ago
            # Raw overstay: 35m. Grace period: 15m. Chargeable: 20m.
            # Intervals (15m): ceil(20/15) = 2 intervals.
            # Rate: ₹30/interval. Penalty = 2 * ₹30 = ₹60.00.
            db.expire_all()
            session = db.query(ParkingSession).filter(ParkingSession.id == session_id).first()
            overdue_end = (now - timedelta(minutes=35)).replace(tzinfo=None)
            session.scheduled_end_time = overdue_end
            res.end_time = overdue_end
            db.commit()

            checkout_res = client.post("/api/parking/check-out", json={"session_id": session_id}, headers=auth_headers)
            assert checkout_res.status_code == 200
            data = checkout_res.json()
            assert data["is_overstay"] is True
            assert float(data["overstay_penalty_fee"]) == 60.0
            assert data["total_fee"] == 140.0  # ₹80 pre-paid base + ₹60 penalty
            assert data["payment_status"] == "PENDING"
            assert data["checkout_payment_status"] == "PENDING"

            # DB verification
            db.expire_all()
            session = db.query(ParkingSession).filter(ParkingSession.id == session_id).first()
            assert session.status == SessionStatus.COMPLETED.value
            assert session.chargeable_overstay_minutes >= 20
            assert session.overstay_penalty_fee == Decimal("60.00")

            # Verify Payment record has status PENDING and the required simulation failure reason
            payment = db.query(Payment).filter(Payment.session_id == session_id).first()
            assert payment is not None
            assert payment.status == "PENDING"
            assert payment.amount == 60.0
            assert "PAYMENT PENDING — SOFTWARE SIMULATION ONLY" in payment.failure_reason
        finally:
            payments = db.query(Payment).filter(Payment.session_id == session_id).all()
            for p in payments:
                db.delete(p)
            s = db.query(ParkingSession).filter(ParkingSession.id == session_id).first()
            if s and s.id != 20:
                db.delete(s)
            db.delete(res)
            db.commit()

    def test_08_checkout_occupancy_reconciliation_camera_occupied_preserved(self, db, auth_headers):
        """Checkout does NOT force slot AVAILABLE if camera service still detects vehicle."""
        slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 20).first()
        prev_status = slot.physical_status
        slot.physical_status = "OCCUPIED"

        # Ensure slot has camera mapping with ONLINE camera
        cam = db.query(Camera).first()
        if cam:
            cam.status = "ONLINE"
            cam.last_heartbeat = datetime.now(timezone.utc)
        mapping = db.query(CameraSlotMapping).filter(CameraSlotMapping.slot_id == slot.id).first()
        created_mapping = False
        if not mapping and cam:
            mapping = CameraSlotMapping(
                camera_id=cam.id,
                slot_id=slot.id,
                polygon_coordinates=json.dumps([[0.1, 0.1], [0.2, 0.1], [0.2, 0.2], [0.1, 0.2]])
            )
            db.add(mapping)
            created_mapping = True
        db.commit()

        now = datetime.now(timezone.utc)
        qr_token = f"FP-CAM-{uuid.uuid4().hex[:8].upper()}"
        res = Reservation(
            reservation_code=f"RES-CAM-{uuid.uuid4().hex[:6].upper()}",
            user_id=3,
            slot_id=slot.id,
            start_time=(now - timedelta(minutes=10)).replace(tzinfo=None),
            end_time=(now + timedelta(hours=1)).replace(tzinfo=None),
            status=ReservationStatus.CONFIRMED.value,
            payment_status=PaymentStatus.PAID.value,
            qr_token=qr_token,
            total_amount=80.0
        )
        db.add(res)
        db.commit()

        checkin_res = client.post("/api/parking/check-in", json={"qr_token": qr_token}, headers=auth_headers)
        session_id = checkin_res.json()["session_id"]

        try:
            # Checkout
            checkout_res = client.post("/api/parking/check-out", json={"session_id": session_id}, headers=auth_headers)
            assert checkout_res.status_code == 200

            # Slot must remain OCCUPIED because camera detected vehicle
            db.expire_all()
            updated_slot = db.query(ParkingSlot).filter(ParkingSlot.id == slot.id).first()
            assert updated_slot.physical_status == "OCCUPIED"
        finally:
            s = db.query(ParkingSession).filter(ParkingSession.id == session_id).first()
            if s and s.id != 20:
                db.delete(s)
            if created_mapping and mapping:
                db.delete(mapping)
            db.delete(res)
            slot.physical_status = prev_status
            db.commit()

    def test_09_active_session_endpoint_returns_pricing_and_server_time(self, db, auth_headers):
        """GET /api/parking/sessions/active returns explicit server time and rate policies."""
        slot = db.query(ParkingSlot).filter(ParkingSlot.id >= 20).first()
        now = datetime.now(timezone.utc)
        qr_token = f"FP-ACT-{uuid.uuid4().hex[:8].upper()}"
        res = Reservation(
            reservation_code=f"RES-ACT-{uuid.uuid4().hex[:6].upper()}",
            user_id=3,
            slot_id=slot.id,
            start_time=(now - timedelta(minutes=15)).replace(tzinfo=None),
            end_time=(now + timedelta(minutes=45)).replace(tzinfo=None),
            status=ReservationStatus.CONFIRMED.value,
            payment_status=PaymentStatus.PAID.value,
            qr_token=qr_token,
            total_amount=80.0
        )
        db.add(res)
        db.commit()

        checkin_res = client.post("/api/parking/check-in", json={"qr_token": qr_token}, headers=auth_headers)
        session_id = checkin_res.json()["session_id"]

        try:
            active_res = client.get("/api/parking/sessions/active", headers=auth_headers)
            assert active_res.status_code == 200
            data = active_res.json()
            assert data is not None
            assert data["id"] == session_id
            assert data["grace_period_minutes"] == 15
            assert float(data["overstay_penalty_rate"]) == 30.0
            assert data["overstay_interval_minutes"] == 15
            assert "server_current_time" in data
            assert data["is_overstay"] is False
            assert float(data["overstay_penalty_fee"]) == 0.0
        finally:
            client.post("/api/parking/check-out", json={"session_id": session_id}, headers=auth_headers)
            s = db.query(ParkingSession).filter(ParkingSession.id == session_id).first()
            if s and s.id != 20:
                db.delete(s)
            db.delete(res)
            db.commit()
