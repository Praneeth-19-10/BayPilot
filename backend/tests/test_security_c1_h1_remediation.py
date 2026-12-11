"""
BayPilot Backend Security Remediation Tests (C-1 & H-1).
Covers:
  - C-1: Public POST /api/auth/register always creates a CUSTOMER account
         and never grants admin/elevated privileges from client-supplied fields.
  - H-1: Mandatory JWT authentication + strict session/reservation ownership
         for POST /api/parking/validate-entrance-qr, POST /api/parking/check-in,
         POST /api/parking/check-out, and POST /api/parking/sessions/{id}/checkout.
Uses a standalone isolated temporary SQLite database.
"""

import os
import tempfile
import uuid
from datetime import datetime, timedelta, timezone
from unittest.mock import AsyncMock, patch

import pytest
from fastapi import HTTPException
from fastapi.testclient import TestClient
from jose import jwt
from sqlalchemy import create_engine
from sqlalchemy.orm import sessionmaker

from backend.app.core.config import settings
from backend.app.core.security import create_access_token, get_password_hash
from backend.app.database.session import get_db
from backend.app.main import app
from backend.app.models.entities import (
    AuditLog,
    BayType,
    Floor,
    Mall,
    Notification,
    ParkingSession,
    ParkingSlot,
    Payment,
    PaymentStatus,
    PhysicalStatus,
    Reservation,
    ReservationStatus,
    SessionStatus,
    User,
    UserRole,
    Vehicle,
)
from backend.app.schemas.schemas import (
    CheckInRequest,
    CheckOutRequest,
    EntranceValidationRequest,
)
from backend.app.services.parking_service import (
    process_check_out,
    validate_entrance_qr,
    validate_qr_and_check_in,
)
from backend.app.websocket.manager import ws_manager


@pytest.fixture(scope="module")
def security_db_env():
    """Isolated temporary SQLite database for C-1 and H-1 security tests."""
    temp_dir = tempfile.mkdtemp()
    temp_db_path = os.path.join(temp_dir, "test_security_c1_h1.db")
    engine = create_engine(
        f"sqlite:///{temp_db_path}",
        connect_args={"check_same_thread": False},
    )
    TestingSessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)

    from backend.app.models.entities import Base

    Base.metadata.create_all(bind=engine)
    db = TestingSessionLocal()

    admin_user = User(
        id=1,
        email="legit.admin@parksmart.com",
        hashed_password=get_password_hash("AdminPass123!"),
        full_name="Legitimate Admin",
        role=UserRole.ADMIN.value,
    )
    cust_a = User(
        id=2,
        email="customera@example.com",
        hashed_password=get_password_hash("CustPass123!"),
        full_name="Customer Alpha",
        role=UserRole.CUSTOMER.value,
    )
    cust_b = User(
        id=3,
        email="customerb@example.com",
        hashed_password=get_password_hash("CustPass123!"),
        full_name="Customer Beta",
        role=UserRole.CUSTOMER.value,
    )
    db.add_all([admin_user, cust_a, cust_b])
    db.flush()

    veh_a = Vehicle(
        id=1,
        user_id=cust_a.id,
        license_plate="KA01AA1111",
        vehicle_type="car",
        is_default=True,
    )
    veh_b = Vehicle(
        id=2,
        user_id=cust_b.id,
        license_plate="KA02BB2222",
        vehicle_type="car",
        is_default=True,
    )
    db.add_all([veh_a, veh_b])

    mall = Mall(
        id=1,
        name="Security Test Mall",
        slug="security-test-mall",
        address="MG Road",
        city="Bengaluru",
        base_hourly_rate=50.0,
        is_active=True,
    )
    db.add(mall)
    db.flush()

    floor = Floor(
        id=1,
        mall_id=mall.id,
        floor_code="B1",
        name="Basement 1",
        floor_level=1,
        total_slots=10,
        is_active=True,
    )
    db.add(floor)
    db.flush()

    slots = [
        ParkingSlot(
            id=i,
            floor_id=floor.id,
            slot_code=f"B1-SEC-{i:02d}",
            bay_type=BayType.STANDARD.value,
            physical_status=PhysicalStatus.AVAILABLE.value,
            is_active=True,
        )
        for i in range(1, 7)
    ]
    db.add_all(slots)
    db.commit()
    db.close()

    yield TestingSessionLocal

    Base.metadata.drop_all(bind=engine)
    engine.dispose()
    try:
        os.remove(temp_db_path)
        os.rmdir(temp_dir)
    except Exception:
        pass


@pytest.fixture
def sec_client(security_db_env):
    original_override = app.dependency_overrides.get(get_db)

    def override_get_db():
        db = security_db_env()
        try:
            yield db
        finally:
            db.close()

    app.dependency_overrides[get_db] = override_get_db
    client = TestClient(app)
    yield client
    if original_override is not None:
        app.dependency_overrides[get_db] = original_override
    else:
        app.dependency_overrides.pop(get_db, None)


def _auth_header(user_id: int, role: str = "customer") -> dict:
    tok = create_access_token(data={"sub": str(user_id), "role": role})
    return {"Authorization": f"Bearer {tok}"}


def _create_confirmed_paid_reservation(
    db,
    user_id: int,
    slot_id: int,
    vehicle_id: int,
    qr_prefix: str = "FP-SEC",
):
    now = datetime.now(timezone.utc)
    res_code = f"RES-{uuid.uuid4().hex[:8].upper()}"
    qr_token = f"{qr_prefix}-{uuid.uuid4().hex[:10].upper()}"
    res = Reservation(
        reservation_code=res_code,
        qr_token=qr_token,
        user_id=user_id,
        slot_id=slot_id,
        vehicle_id=vehicle_id,
        start_time=(now - timedelta(minutes=10)).replace(tzinfo=None),
        end_time=(now + timedelta(hours=2)).replace(tzinfo=None),
        status=ReservationStatus.CONFIRMED.value,
        payment_status=PaymentStatus.PAID.value,
        total_amount=100.0,
    )
    db.add(res)
    db.commit()
    db.refresh(res)
    return res


# ==============================================================================
# C-1: PUBLIC REGISTRATION PRIVILEGE ESCALATION REGRESSION TESTS
# ==============================================================================


class TestC1RegistrationPrivilegeEscalation:
    def test_register_without_role_creates_customer(self, sec_client, security_db_env):
        email = f"cust.norole.{uuid.uuid4().hex[:6]}@example.com"
        res = sec_client.post(
            "/api/auth/register",
            json={
                "email": email,
                "password": "Password123!",
                "full_name": "Default Customer",
                "phone": "+919000000001",
            },
        )
        assert res.status_code == 201, res.text
        data = res.json()
        assert data["user"]["role"] == "customer"

        claims = jwt.decode(
            data["access_token"], settings.SECRET_KEY, algorithms=[settings.ALGORITHM]
        )
        assert claims["role"] == "customer"

        admin_res = sec_client.get(
            "/api/admin/dashboard",
            headers={"Authorization": f"Bearer {data['access_token']}"},
        )
        assert admin_res.status_code == 403

    def test_register_with_admin_role_cannot_create_admin(self, sec_client, security_db_env):
        email = f"escalate.admin.{uuid.uuid4().hex[:6]}@parksmart.admin"
        res = sec_client.post(
            "/api/auth/register",
            json={
                "email": email,
                "password": "Password123!",
                "full_name": "Attempted Admin",
                "role": "admin",
            },
        )
        assert res.status_code == 201, res.text
        data = res.json()
        assert data["user"]["role"] == "customer"

        claims = jwt.decode(
            data["access_token"], settings.SECRET_KEY, algorithms=[settings.ALGORITHM]
        )
        assert claims["role"] == "customer"

        db = security_db_env()
        try:
            user_row = db.query(User).filter(User.email == email.lower()).first()
            assert user_row is not None
            assert user_row.role == UserRole.CUSTOMER.value
        finally:
            db.close()

        admin_res = sec_client.get(
            "/api/admin/dashboard",
            headers={"Authorization": f"Bearer {data['access_token']}"},
        )
        assert admin_res.status_code == 403

    @pytest.mark.parametrize(
        "submitted_role",
        ["ADMIN", "operator", "superadmin", "staff", "moderator", "manager"],
    )
    def test_register_with_other_elevated_roles_forces_customer(
        self, sec_client, submitted_role
    ):
        email = f"escalate.{submitted_role.lower()}.{uuid.uuid4().hex[:6]}@example.com"
        res = sec_client.post(
            "/api/auth/register",
            json={
                "email": email,
                "password": "Password123!",
                "full_name": f"Attempted {submitted_role}",
                "role": submitted_role,
            },
        )
        assert res.status_code == 201, res.text
        data = res.json()
        assert data["user"]["role"] == "customer"

        claims = jwt.decode(
            data["access_token"], settings.SECRET_KEY, algorithms=[settings.ALGORITHM]
        )
        assert claims["role"] == "customer"

        admin_res = sec_client.get(
            "/api/admin/dashboard",
            headers={"Authorization": f"Bearer {data['access_token']}"},
        )
        assert admin_res.status_code == 403

    def test_existing_legitimate_admin_login_and_authorization_preserved(self, sec_client):
        login_res = sec_client.post(
            "/api/auth/login",
            json={
                "email": "legit.admin@parksmart.com",
                "password": "AdminPass123!",
            },
        )
        assert login_res.status_code == 200, login_res.text
        data = login_res.json()
        assert data["user"]["role"] == "admin"

        dash_res = sec_client.get(
            "/api/admin/dashboard",
            headers={"Authorization": f"Bearer {data['access_token']}"},
        )
        assert dash_res.status_code == 200, dash_res.text


# ==============================================================================
# H-1: AUTHENTICATION ENFORCEMENT (MISSING / INVALID / EXPIRED TOKENS)
# ==============================================================================


class TestH1ParkingAuthenticationRequired:
    @pytest.mark.parametrize(
        "path,payload",
        [
            ("/api/parking/validate-entrance-qr", {"qr_token": "FP-ANY", "gate_id": "G1"}),
            ("/api/parking/check-in", {"qr_token": "FP-ANY", "gate_id": "G1"}),
            ("/api/parking/check-out", {"session_id": 1}),
            ("/api/parking/sessions/1/checkout", {}),
        ],
    )
    def test_missing_token_returns_401(self, sec_client, path, payload):
        res = sec_client.post(path, json=payload)
        assert res.status_code == 401

    @pytest.mark.parametrize(
        "path,payload",
        [
            ("/api/parking/validate-entrance-qr", {"qr_token": "FP-ANY", "gate_id": "G1"}),
            ("/api/parking/check-in", {"qr_token": "FP-ANY", "gate_id": "G1"}),
            ("/api/parking/check-out", {"session_id": 1}),
            ("/api/parking/sessions/1/checkout", {}),
        ],
    )
    def test_invalid_signature_or_malformed_token_returns_401(self, sec_client, path, payload):
        for bad_token in [
            "not-a-jwt-token",
            jwt.encode({"sub": "2", "role": "customer"}, "wrong-secret", algorithm=settings.ALGORITHM),
            create_access_token(data={"sub": "non-numeric-id", "role": "customer"}),
        ]:
            res = sec_client.post(
                path,
                json=payload,
                headers={"Authorization": f"Bearer {bad_token}"},
            )
            assert res.status_code == 401

    @pytest.mark.parametrize(
        "path,payload",
        [
            ("/api/parking/validate-entrance-qr", {"qr_token": "FP-ANY", "gate_id": "G1"}),
            ("/api/parking/check-in", {"qr_token": "FP-ANY", "gate_id": "G1"}),
            ("/api/parking/check-out", {"session_id": 1}),
            ("/api/parking/sessions/1/checkout", {}),
        ],
    )
    def test_expired_token_returns_401(self, sec_client, path, payload):
        expired = create_access_token(
            data={"sub": "2", "role": "customer"},
            expires_delta=timedelta(minutes=-5),
        )
        res = sec_client.post(
            path,
            json=payload,
            headers={"Authorization": f"Bearer {expired}"},
        )
        assert res.status_code == 401

    def test_service_layer_fail_closed_when_user_id_none_or_unknown(self, security_db_env):
        db = security_db_env()
        try:
            res_b = _create_confirmed_paid_reservation(db, user_id=3, slot_id=1, vehicle_id=2)
            with pytest.raises(HTTPException) as e1:
                validate_entrance_qr(db, EntranceValidationRequest(qr_token=res_b.qr_token), user_id=None)
            assert e1.value.status_code == 401

            with pytest.raises(HTTPException) as e2:
                validate_qr_and_check_in(db, CheckInRequest(qr_token=res_b.qr_token), user_id=None)
            assert e2.value.status_code == 401

            with pytest.raises(HTTPException) as e3:
                process_check_out(db, CheckOutRequest(slot_code="B1-SEC-01"), user_id=None)
            assert e3.value.status_code == 401

            with pytest.raises(HTTPException) as e4:
                validate_qr_and_check_in(db, CheckInRequest(qr_token=res_b.qr_token), user_id=999999)
            assert e4.value.status_code == 401

            # Confirm reservation remains untouched
            db.expire_all()
            refreshed = db.query(Reservation).filter(Reservation.id == res_b.id).first()
            assert refreshed.status == ReservationStatus.CONFIRMED.value
        finally:
            db.query(Reservation).filter(Reservation.slot_id == 1).delete()
            db.commit()
            db.close()


# ==============================================================================
# H-1: CROSS-USER OWNERSHIP & ZERO STATE MUTATION / INFO LEAK TESTS
# ==============================================================================


class TestH1CrossUserOwnershipIsolation:
    def test_customer_a_cannot_validate_customer_b_qr_or_consume_token_or_leak_pii(
        self, sec_client, security_db_env
    ):
        db = security_db_env()
        try:
            res_b = _create_confirmed_paid_reservation(db, user_id=3, slot_id=2, vehicle_id=2)
            qr_b = res_b.qr_token
            res_code_b = res_b.reservation_code

            with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock) as mock_ws:
                unauth_res = sec_client.post(
                    "/api/parking/validate-entrance-qr",
                    json={"qr_token": qr_b, "gate_id": "MAIN_GATE_01"},
                    headers=_auth_header(2),  # Customer A
                )
                assert unauth_res.status_code == 403
                mock_ws.assert_not_called()

            body_text = unauth_res.text
            assert "Customer Beta" not in body_text
            assert "KA02BB2222" not in body_text
            assert res_code_b not in body_text
            assert "B1-SEC-02" not in body_text

            # Verify zero AuditLog or Notification written for Customer B's reservation
            db.expire_all()
            assert (
                db.query(AuditLog)
                .filter(AuditLog.entity_id == res_code_b)
                .count()
                == 0
            )
            assert (
                db.query(Notification)
                .filter(Notification.user_id == 3, Notification.title == "FastPass Entry Authorized")
                .count()
                == 0
            )

            # Customer B (legitimate owner) CAN still validate — token was NOT consumed!
            with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock):
                owner_res = sec_client.post(
                    "/api/parking/validate-entrance-qr",
                    json={"qr_token": qr_b, "gate_id": "MAIN_GATE_01"},
                    headers=_auth_header(3),  # Customer B
                )
            assert owner_res.status_code == 200, owner_res.text
            owner_data = owner_res.json()
            assert owner_data["authorized"] is True
            assert owner_data["decision"] == "AUTHORIZED"
            assert owner_data["barrier_action"] == "OPEN"
            assert owner_data["customer_name"] == "Customer Beta"
            assert owner_data["vehicle_plate"] == "KA02BB2222"
            assert "SOFTWARE SIMULATION ONLY" in owner_data["disclaimer"]
        finally:
            db.query(Notification).filter(Notification.user_id == 3).delete()
            db.query(AuditLog).delete()
            db.query(Reservation).filter(Reservation.slot_id == 2).delete()
            db.commit()
            db.close()

    def test_customer_a_cannot_check_in_customer_b_reservation(self, sec_client, security_db_env):
        db = security_db_env()
        try:
            res_b = _create_confirmed_paid_reservation(db, user_id=3, slot_id=3, vehicle_id=2)

            with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock) as mock_ws:
                unauth_res = sec_client.post(
                    "/api/parking/check-in",
                    json={"qr_token": res_b.qr_token, "gate_id": "MAIN_GATE_01"},
                    headers=_auth_header(2),  # Customer A
                )
                assert unauth_res.status_code == 403
                mock_ws.assert_not_called()

            # Verify zero session, slot unchanged, reservation still CONFIRMED
            db.expire_all()
            assert db.query(ParkingSession).filter(ParkingSession.reservation_id == res_b.id).count() == 0
            assert db.query(Reservation).filter(Reservation.id == res_b.id).first().status == ReservationStatus.CONFIRMED.value
            assert db.query(ParkingSlot).filter(ParkingSlot.id == 3).first().physical_status == PhysicalStatus.AVAILABLE.value

            # Customer B CAN check in cleanly
            with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock):
                owner_res = sec_client.post(
                    "/api/parking/check-in",
                    json={"qr_token": res_b.qr_token, "gate_id": "MAIN_GATE_01"},
                    headers=_auth_header(3),
                )
            assert owner_res.status_code == 200, owner_res.text
            assert owner_res.json()["success"] is True
            assert "SOFTWARE SIMULATION ONLY" in owner_res.json()["disclaimer"]
        finally:
            db.query(Notification).delete()
            db.query(AuditLog).delete()
            db.query(ParkingSession).filter(ParkingSession.slot_id == 3).delete()
            db.query(Reservation).filter(Reservation.slot_id == 3).delete()
            slot = db.query(ParkingSlot).filter(ParkingSlot.id == 3).first()
            slot.physical_status = PhysicalStatus.AVAILABLE.value
            db.commit()
            db.close()

    def test_customer_a_cannot_check_out_customer_b_session_via_any_identifier_combo(
        self, sec_client, security_db_env
    ):
        db = security_db_env()
        try:
            res_a = _create_confirmed_paid_reservation(db, user_id=2, slot_id=4, vehicle_id=1, qr_prefix="FP-A")
            res_b = _create_confirmed_paid_reservation(db, user_id=3, slot_id=5, vehicle_id=2, qr_prefix="FP-B")

            with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock):
                ci_a = sec_client.post(
                    "/api/parking/check-in",
                    json={"qr_token": res_a.qr_token},
                    headers=_auth_header(2),
                )
                ci_b = sec_client.post(
                    "/api/parking/check-in",
                    json={"qr_token": res_b.qr_token},
                    headers=_auth_header(3),
                )
            assert ci_a.status_code == 200
            assert ci_b.status_code == 200
            sess_a_id = ci_a.json()["session_id"]
            sess_b_id = ci_b.json()["session_id"]
            sess_b_code = ci_b.json()["session_code"]
            slot_b_code = ci_b.json()["slot_code"]

            # Attempt 1: Customer A passes Customer B's session_id
            r1 = sec_client.post(
                "/api/parking/check-out",
                json={"session_id": sess_b_id},
                headers=_auth_header(2),
            )
            assert r1.status_code == 403

            # Attempt 2: Customer A passes Customer B's session_code
            r2 = sec_client.post(
                "/api/parking/check-out",
                json={"session_code": sess_b_code},
                headers=_auth_header(2),
            )
            assert r2.status_code == 403

            # Attempt 3: Customer A passes Customer B's slot_code
            r3 = sec_client.post(
                "/api/parking/check-out",
                json={"slot_code": slot_b_code},
                headers=_auth_header(2),
            )
            assert r3.status_code == 403

            # Attempt 4: Customer A passes mixed identifiers (own session_id + Customer B's slot_code, and vice versa)
            r4a = sec_client.post(
                "/api/parking/check-out",
                json={"session_id": sess_a_id, "slot_code": slot_b_code},
                headers=_auth_header(2),
            )
            assert r4a.status_code in (403, 404)

            r4b = sec_client.post(
                "/api/parking/check-out",
                json={"session_id": sess_b_id, "session_code": sess_b_code, "slot_code": slot_b_code},
                headers=_auth_header(2),
            )
            assert r4b.status_code == 403

            # Attempt 5: Alias endpoint /api/parking/sessions/{session_id}/checkout
            r5 = sec_client.post(
                f"/api/parking/sessions/{sess_b_id}/checkout",
                headers=_auth_header(2),
            )
            assert r5.status_code == 403

            # Verify Customer A's session AND Customer B's session are BOTH still untouched & ACTIVE
            db.expire_all()
            sess_a = db.query(ParkingSession).filter(ParkingSession.id == sess_a_id).first()
            sess_b = db.query(ParkingSession).filter(ParkingSession.id == sess_b_id).first()
            assert sess_a.status == SessionStatus.ACTIVE.value
            assert sess_b.status == SessionStatus.ACTIVE.value
            assert sess_b.exit_time is None
            assert db.query(ParkingSlot).filter(ParkingSlot.id == 5).first().physical_status == PhysicalStatus.OCCUPIED.value
            assert db.query(Payment).filter(Payment.session_id == sess_b_id).count() == 0

            # Customer B CAN check out their own session
            with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock):
                owner_co = sec_client.post(
                    "/api/parking/check-out",
                    json={"session_id": sess_b_id},
                    headers=_auth_header(3),
                )
            assert owner_co.status_code == 200, owner_co.text
            assert owner_co.json()["success"] is True
            assert "SOFTWARE SIMULATION ONLY" in owner_co.json()["disclaimer"]
        finally:
            db.query(Payment).delete()
            db.query(Notification).delete()
            db.query(AuditLog).delete()
            db.query(ParkingSession).delete()
            db.query(Reservation).delete()
            for sid in (4, 5):
                s = db.query(ParkingSlot).filter(ParkingSlot.id == sid).first()
                if s:
                    s.physical_status = PhysicalStatus.AVAILABLE.value
            db.commit()
            db.close()

    def test_legitimate_admin_can_assist_validation_checkin_and_checkout(
        self, sec_client, security_db_env
    ):
        db = security_db_env()
        try:
            res_b = _create_confirmed_paid_reservation(db, user_id=3, slot_id=6, vehicle_id=2, qr_prefix="FP-ADM")
            admin_hdr = _auth_header(1, role="admin")

            with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock):
                v = sec_client.post(
                    "/api/parking/validate-entrance-qr",
                    json={"qr_token": res_b.qr_token, "gate_id": "ADMIN_KIOSK"},
                    headers=admin_hdr,
                )
                assert v.status_code == 200, v.text
                assert v.json()["authorized"] is True

                ci = sec_client.post(
                    "/api/parking/check-in",
                    json={"qr_token": res_b.qr_token, "gate_id": "ADMIN_KIOSK"},
                    headers=admin_hdr,
                )
                assert ci.status_code == 200, ci.text
                sess_id = ci.json()["session_id"]

                co = sec_client.post(
                    "/api/parking/check-out",
                    json={"session_id": sess_id},
                    headers=admin_hdr,
                )
                assert co.status_code == 200, co.text
                assert co.json()["success"] is True
        finally:
            db.query(Payment).delete()
            db.query(Notification).delete()
            db.query(AuditLog).delete()
            db.query(ParkingSession).delete()
            db.query(Reservation).delete()
            s = db.query(ParkingSlot).filter(ParkingSlot.id == 6).first()
            if s:
                s.physical_status = PhysicalStatus.AVAILABLE.value
            db.commit()
            db.close()


# ==============================================================================
# NO HARDCODED FIXTURE-ID AUTHORIZATION RESTRICTIONS (IDs 20 & 27)
# ==============================================================================


class TestNoHardcodedFixtureIdRestrictions:
    def test_reservation_id_27_owner_allowed_and_business_or_ownership_rules_enforced(
        self, sec_client, security_db_env
    ):
        """Reservation with id=27 obeys identity, ownership, payment, and status rules (never blocked by ID)."""
        db = security_db_env()
        try:
            now = datetime.now(timezone.utc)
            res27_qr = f"FP-RES27-{uuid.uuid4().hex[:8].upper()}"
            res27 = Reservation(
                id=27,
                reservation_code="RES-TEST-0027",
                qr_token=f"UNPAID_{res27_qr}",
                user_id=3,  # Customer B
                slot_id=1,
                vehicle_id=2,
                start_time=(now - timedelta(minutes=10)).replace(tzinfo=None),
                end_time=(now + timedelta(hours=2)).replace(tzinfo=None),
                status="PENDING_PAYMENT",
                payment_status=PaymentStatus.PENDING.value,
                total_amount=100.0,
            )
            db.add(res27)
            db.commit()

            # 1. Unauthenticated caller -> 401
            unauth_res = sec_client.post(
                "/api/parking/check-in",
                json={"qr_token": res27.qr_token, "gate_id": "G1"},
            )
            assert unauth_res.status_code == 401

            # 2. Different customer (Customer A) -> 403 ownership error, state untouched
            other_res = sec_client.post(
                "/api/parking/check-in",
                json={"qr_token": res27.qr_token, "gate_id": "G1"},
                headers=_auth_header(2),
            )
            assert other_res.status_code == 403
            assert "not authorized" in other_res.json()["detail"].lower()

            # 3. Normal business payment-state rule still rejects UNPAID/PENDING_PAYMENT even for owner
            unpaid_owner = sec_client.post(
                "/api/parking/check-in",
                json={"qr_token": res27.qr_token, "gate_id": "G1"},
                headers=_auth_header(3),
            )
            assert unpaid_owner.status_code == 403
            assert "payment" in unpaid_owner.json()["detail"].lower()

            # Transition Reservation #27 to eligible CONFIRMED + PAID state
            res27.status = ReservationStatus.CONFIRMED.value
            res27.payment_status = PaymentStatus.PAID.value
            res27.qr_token = res27_qr
            db.commit()

            # 4. Different customer cannot validate or check in Reservation #27 (QR token not consumed)
            with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock) as mock_ws:
                other_val = sec_client.post(
                    "/api/parking/validate-entrance-qr",
                    json={"qr_token": res27_qr, "gate_id": "G1"},
                    headers=_auth_header(2),
                )
                assert other_val.status_code == 403
                other_ci = sec_client.post(
                    "/api/parking/check-in",
                    json={"qr_token": res27_qr, "gate_id": "G1"},
                    headers=_auth_header(2),
                )
                assert other_ci.status_code == 403
                mock_ws.assert_not_called()

            db.expire_all()
            assert db.query(Reservation).filter(Reservation.id == 27).first().status == ReservationStatus.CONFIRMED.value
            assert db.query(ParkingSession).filter(ParkingSession.reservation_id == 27).count() == 0

            # 5. Authenticated owner (Customer B) validates & checks in Reservation #27 successfully
            with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock):
                val_ok = sec_client.post(
                    "/api/parking/validate-entrance-qr",
                    json={"qr_token": res27_qr, "gate_id": "G1"},
                    headers=_auth_header(3),
                )
                assert val_ok.status_code == 200, val_ok.text
                assert val_ok.json()["authorized"] is True

                ci_ok = sec_client.post(
                    "/api/parking/check-in",
                    json={"qr_token": res27_qr, "gate_id": "G1"},
                    headers=_auth_header(3),
                )
                assert ci_ok.status_code == 200, ci_ok.text
                assert ci_ok.json()["success"] is True

            # 6. Normal duplicate check-in rule still applies after Reservation #27 is CHECKED_IN
            dup_ci = sec_client.post(
                "/api/parking/check-in",
                json={"qr_token": res27_qr, "gate_id": "G1"},
                headers=_auth_header(3),
            )
            assert dup_ci.status_code == 400
            assert "duplicate scan" in dup_ci.json()["detail"].lower()
        finally:
            db.query(Payment).delete()
            db.query(Notification).delete()
            db.query(AuditLog).delete()
            db.query(ParkingSession).filter(ParkingSession.reservation_id == 27).delete()
            db.query(Reservation).filter(Reservation.id == 27).delete()
            s = db.query(ParkingSlot).filter(ParkingSlot.id == 1).first()
            if s:
                s.physical_status = PhysicalStatus.AVAILABLE.value
            db.commit()
            db.close()

    def test_session_id_20_and_reservation_id_27_owner_checkout_allowed_and_others_rejected(
        self, sec_client, security_db_env
    ):
        """Active session id=20 (linked to reservation id=27) obeys auth/ownership/lifecycle, not hardcoded IDs."""
        db = security_db_env()
        try:
            now = datetime.now(timezone.utc)
            res27 = Reservation(
                id=27,
                reservation_code="RES-CHK-0027",
                qr_token=f"FP-CHK27-{uuid.uuid4().hex[:8].upper()}",
                user_id=3,  # Customer B
                slot_id=2,
                vehicle_id=2,
                start_time=(now - timedelta(minutes=20)).replace(tzinfo=None),
                end_time=(now + timedelta(hours=2)).replace(tzinfo=None),
                status=ReservationStatus.CHECKED_IN.value,
                payment_status=PaymentStatus.PAID.value,
                total_amount=100.0,
            )
            slot2 = db.query(ParkingSlot).filter(ParkingSlot.id == 2).first()
            slot2.physical_status = PhysicalStatus.OCCUPIED.value
            db.add(res27)
            db.flush()

            sess20 = ParkingSession(
                id=20,
                session_code="SES-TEST-0020",
                reservation_id=27,
                slot_id=2,
                user_id=3,  # Customer B
                vehicle_id=2,
                entry_time=(now - timedelta(minutes=20)).replace(tzinfo=None),
                scheduled_start_time=res27.start_time,
                scheduled_end_time=res27.end_time,
                status=SessionStatus.ACTIVE.value,
                payment_status=PaymentStatus.PENDING.value,
            )
            db.add(sess20)
            db.commit()

            # 1. Unauthenticated caller -> 401
            assert sec_client.post("/api/parking/check-out", json={"session_id": 20}).status_code == 401
            assert sec_client.post("/api/parking/sessions/20/checkout").status_code == 401

            # 2. Different customer (Customer A) -> 403 across all identifiers, zero mutation
            assert (
                sec_client.post(
                    "/api/parking/check-out",
                    json={"session_id": 20},
                    headers=_auth_header(2),
                ).status_code
                == 403
            )
            assert (
                sec_client.post(
                    "/api/parking/check-out",
                    json={"session_code": "SES-TEST-0020"},
                    headers=_auth_header(2),
                ).status_code
                == 403
            )
            assert (
                sec_client.post(
                    "/api/parking/check-out",
                    json={"slot_code": slot2.slot_code},
                    headers=_auth_header(2),
                ).status_code
                == 403
            )
            assert (
                sec_client.post(
                    "/api/parking/sessions/20/checkout",
                    headers=_auth_header(2),
                ).status_code
                == 403
            )

            db.expire_all()
            assert db.query(ParkingSession).filter(ParkingSession.id == 20).first().status == SessionStatus.ACTIVE.value
            assert db.query(Reservation).filter(Reservation.id == 27).first().status == ReservationStatus.CHECKED_IN.value

            # 3. Authenticated owner (Customer B) checks out Session #20 -> 200 OK
            with patch.object(ws_manager, "broadcast_all", new_callable=AsyncMock):
                co_ok = sec_client.post(
                    "/api/parking/check-out",
                    json={"session_id": 20},
                    headers=_auth_header(3),
                )
            assert co_ok.status_code == 200, co_ok.text
            data = co_ok.json()
            assert data["success"] is True
            assert data["session_id"] == 20
            assert "SOFTWARE SIMULATION ONLY" in data["disclaimer"]

            db.expire_all()
            assert db.query(ParkingSession).filter(ParkingSession.id == 20).first().status == SessionStatus.COMPLETED.value
            assert db.query(Reservation).filter(Reservation.id == 27).first().status == ReservationStatus.COMPLETED.value

            # 4. Normal lifecycle state rule: already-completed session #20 cannot check out twice
            co_again = sec_client.post(
                "/api/parking/check-out",
                json={"session_id": 20},
                headers=_auth_header(3),
            )
            assert co_again.status_code == 404
        finally:
            db.query(Payment).delete()
            db.query(Notification).delete()
            db.query(AuditLog).delete()
            db.query(ParkingSession).filter(ParkingSession.id == 20).delete()
            db.query(Reservation).filter(Reservation.id == 27).delete()
            s = db.query(ParkingSlot).filter(ParkingSlot.id == 2).first()
            if s:
                s.physical_status = PhysicalStatus.AVAILABLE.value
            db.commit()
            db.close()
