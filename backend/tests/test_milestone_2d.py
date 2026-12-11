import pytest
from fastapi.testclient import TestClient
from datetime import datetime, timezone, timedelta
from backend.app.main import app
from backend.app.models.entities import User, Vehicle, Reservation, ParkingSession, Notification, SessionStatus, ReservationStatus
from backend.app.core.security import create_access_token
from backend.tests.conftest import TEST_DB
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

client = TestClient(app)

def get_isolated_db():
    engine = create_engine(f"sqlite:///{TEST_DB}", connect_args={"check_same_thread": False})
    SessionLocal = sessionmaker(bind=engine)
    return engine, SessionLocal()

def test_milestone_2d_auth_and_vehicles():
    engine, db_session = get_isolated_db()
    try:
        # Setup test users
        user_a = db_session.query(User).filter(User.email == "test_customer_m2d_a@example.com").first()
        if not user_a:
            user_a = User(
                email="test_customer_m2d_a@example.com",
                hashed_password="fakehashm2dtest",
                full_name="M2D Customer A",
                phone="9876543210",
                role="customer"
            )
            db_session.add(user_a)
            db_session.commit()
            db_session.refresh(user_a)

        user_b = db_session.query(User).filter(User.email == "test_customer_m2d_b@example.com").first()
        if not user_b:
            user_b = User(
                email="test_customer_m2d_b@example.com",
                hashed_password="fakehashm2dtest",
                full_name="M2D Customer B",
                phone="9876543211",
                role="customer"
            )
            db_session.add(user_b)
            db_session.commit()
            db_session.refresh(user_b)

        token_a = create_access_token(data={"sub": str(user_a.id), "role": user_a.role})
        headers_a = {"Authorization": f"Bearer {token_a}"}

        token_b = create_access_token(data={"sub": str(user_b.id), "role": user_b.role})
        headers_b = {"Authorization": f"Bearer {token_b}"}

        # 1. Update Profile (PUT /api/auth/me)
        res = client.put("/api/auth/me", headers=headers_a, json={
            "full_name": "Customer A Updated",
            "phone": "+91 98765 00000"
        })
        assert res.status_code == 200, res.text
        data = res.json()
        assert data["full_name"] == "Customer A Updated"
        assert data["phone"] == "+91 98765 00000"
        assert data["role"] == "customer"  # Role cannot be escalated

        # 2. Add Vehicle for User A
        res = client.post("/api/auth/vehicles", headers=headers_a, json={
            "license_plate": "KA-01-M2D-1234",
            "vehicle_type": "car",
            "make": "Hyundai",
            "model": "Ioniq 5",
            "color": "Matte Grey",
            "is_default": True
        })
        assert res.status_code == 201 or res.status_code == 200
        veh_a = res.json()
        veh_a_id = veh_a["id"]
        assert veh_a["license_plate"] == "KA-01-M2D-1234"
        assert veh_a["is_default"] is True

        # 3. Update Vehicle for User A (PUT /api/auth/vehicles/{id})
        res = client.put(f"/api/auth/vehicles/{veh_a_id}", headers=headers_a, json={
            "make": "Hyundai Electric",
            "model": "Ioniq 5 AWD",
            "color": "Cyber Grey",
            "vehicle_type": "ev",
            "is_default": True
        })
        assert res.status_code == 200, res.text
        updated_veh = res.json()
        assert updated_veh["make"] == "Hyundai Electric"
        assert updated_veh["vehicle_type"] == "ev"

        # User B cannot edit User A's vehicle
        res = client.put(f"/api/auth/vehicles/{veh_a_id}", headers=headers_b, json={
            "make": "Attacker Make"
        })
        assert res.status_code == 403

        # 4. In-use safety check: associate vehicle with active session
        # Create test active session
        active_session = ParkingSession(
            session_code="SES-M2D-TEST-01",
            slot_id=1,
            user_id=user_a.id,
            vehicle_id=veh_a_id,
            entry_time=datetime.now(timezone.utc),
            status=SessionStatus.ACTIVE.value
        )
        db_session.add(active_session)
        db_session.commit()

        # Attempt delete -> 409 Conflict
        res = client.delete(f"/api/auth/vehicles/{veh_a_id}", headers=headers_a)
        assert res.status_code == 409, res.text
        assert "active parking session" in res.json()["detail"]

        # Close session
        active_session.status = SessionStatus.COMPLETED.value
        db_session.commit()

        # Create active reservation for vehicle
        resv = Reservation(
            reservation_code="RES-M2D-TEST-01",
            user_id=user_a.id,
            slot_id=1,
            vehicle_id=veh_a_id,
            start_time=datetime.now(timezone.utc),
            end_time=datetime.now(timezone.utc) + timedelta(hours=2),
            status=ReservationStatus.CONFIRMED.value,
            qr_token="QR-M2D-TEST-01"
        )
        db_session.add(resv)
        db_session.commit()

        # Attempt delete -> 409 Conflict
        res = client.delete(f"/api/auth/vehicles/{veh_a_id}", headers=headers_a)
        assert res.status_code == 409, res.text
        assert "active reservation" in res.json()["detail"]

        # Cancel reservation
        resv.status = ReservationStatus.CANCELLED.value
        db_session.commit()

        # Now deletion must succeed
        res = client.delete(f"/api/auth/vehicles/{veh_a_id}", headers=headers_a)
        assert res.status_code == 200, res.text

        # Clean up test session & reservation
        db_session.delete(active_session)
        db_session.delete(resv)
        db_session.commit()
    finally:
        db_session.close()
        engine.dispose()


def test_milestone_2d_notifications():
    engine, db_session = get_isolated_db()
    try:
        user_a = db_session.query(User).filter(User.email == "test_customer_m2d_a@example.com").first()
        if not user_a:
            user_a = User(
                email="test_customer_m2d_a@example.com",
                hashed_password="fakehashm2dtest",
                full_name="M2D Customer A",
                phone="9876543210",
                role="customer"
            )
            db_session.add(user_a)
            db_session.commit()
            db_session.refresh(user_a)

        user_b = db_session.query(User).filter(User.email == "test_customer_m2d_b@example.com").first()
        if not user_b:
            user_b = User(
                email="test_customer_m2d_b@example.com",
                hashed_password="fakehashm2dtest",
                full_name="M2D Customer B",
                phone="9876543211",
                role="customer"
            )
            db_session.add(user_b)
            db_session.commit()
            db_session.refresh(user_b)

        token_a = create_access_token(data={"sub": str(user_a.id), "role": user_a.role})
        headers_a = {"Authorization": f"Bearer {token_a}"}

        token_b = create_access_token(data={"sub": str(user_b.id), "role": user_b.role})
        headers_b = {"Authorization": f"Bearer {token_b}"}

        # Clean up old test notifications for these users
        db_session.query(Notification).filter(Notification.user_id.in_([user_a.id, user_b.id])).delete(synchronize_session=False)
        db_session.commit()

        # Add notification for User A
        notif_a1 = Notification(
            user_id=user_a.id,
            title="Reservation Confirmed",
            message="Your slot B1-A01 is confirmed.",
            notification_type="reservation",
            is_read=False
        )
        notif_a2 = Notification(
            user_id=user_a.id,
            title="Grace Period Ending",
            message="5 minutes remaining before overstay applies.",
            notification_type="alert",
            is_read=False
        )
        # Add notification for User B
        notif_b1 = Notification(
            user_id=user_b.id,
            title="User B Notification",
            message="Private to user B.",
            notification_type="system",
            is_read=False
        )
        db_session.add_all([notif_a1, notif_a2, notif_b1])
        db_session.commit()

        # Fetch User A notifications
        res = client.get("/api/notifications", headers=headers_a)
        assert res.status_code == 200
        items_a = res.json()
        assert len(items_a) == 2
        assert all(item["user_id"] == user_a.id for item in items_a)
        assert not any(item["title"] == "User B Notification" for item in items_a)

        # Mark single notification as read
        res = client.patch(f"/api/notifications/{notif_a1.id}/read", headers=headers_a, json={"is_read": True})
        assert res.status_code == 200
        assert res.json()["is_read"] is True

        # User B cannot mark User A's notification as read
        res = client.patch(f"/api/notifications/{notif_a2.id}/read", headers=headers_b, json={"is_read": True})
        assert res.status_code == 404

        # Mark all read for User A
        res = client.patch("/api/notifications/read-all", headers=headers_a)
        assert res.status_code == 200
        assert res.json()["success"] is True

        # Verify all User A are read
        res = client.get("/api/notifications", headers=headers_a)
        items_a_after = res.json()
        assert all(item["is_read"] is True for item in items_a_after)

        # Verify User B's notification remains unread
        res = client.get("/api/notifications", headers=headers_b)
        items_b = res.json()
        assert len(items_b) == 1
        assert items_b[0]["is_read"] is False

        # Clean up test notifications & users
        db_session.query(Notification).filter(Notification.user_id.in_([user_a.id, user_b.id])).delete(synchronize_session=False)
        db_session.delete(user_a)
        db_session.delete(user_b)
        db_session.commit()
    finally:
        db_session.close()
        engine.dispose()
