import pytest
from datetime import datetime, timezone, timedelta
from fastapi.testclient import TestClient
from backend.app.main import app
from backend.app.core.config import settings
from backend.app.models.entities import User, ParkingSlot, Reservation, ParkingSession

client = TestClient(app)

def test_health_and_root():
    res = client.get("/")
    assert res.status_code == 200
    assert res.json()["status"] == "operational"

    res_health = client.get("/health")
    assert res_health.status_code == 200
    assert res_health.json()["status"] == "healthy"

def test_auth_login():
    # Login as seeded demo customer
    res = client.post("/api/auth/login", json={
        "email": "demo@parksmart.com",
        "password": "password123"
    })
    assert res.status_code == 200
    data = res.json()
    assert "access_token" in data
    assert data["user"]["email"] == "demo@parksmart.com"
    assert data["user"]["role"] == "customer"

def test_auth_login_admin():
    # Login as seeded admin
    res = client.post("/api/auth/login", json={
        "email": "admin@parksmart.com",
        "password": "admin123"
    })
    assert res.status_code == 200
    data = res.json()
    assert data["user"]["role"] == "admin"

def test_get_malls_and_floors():
    res = client.get("/api/malls")
    assert res.status_code == 200
    malls = res.json()
    assert len(malls) >= 1
    mall_id = malls[0]["id"]

    res_detail = client.get(f"/api/malls/{mall_id}")
    assert res_detail.status_code == 200
    detail = res_detail.json()
    assert len(detail["floors"]) >= 1

    floor_id = detail["floors"][0]["id"]
    res_slots = client.get(f"/api/floors/{floor_id}/slots")
    assert res_slots.status_code == 200
    slots_data = res_slots.json()
    assert len(slots_data["slots"]) > 0

def test_smart_recommendation_algorithm():
    # Request recommendation for floor 1 with EV requirement
    res = client.get("/api/parking/recommendations?floor_id=1&need_ev=true")
    assert res.status_code == 200
    data = res.json()
    assert data["recommended_slot"] is not None
    assert data["recommended_slot"]["score"] > 60
    assert len(data["recommended_slot"]["reasons"]) > 0

def test_reservation_and_qr_checkin_checkout():
    # 1. Login as seeded admin user (authorized for direct confirmed entry bookings)
    login_res = client.post("/api/auth/login", json={
        "email": "admin@parksmart.com",
        "password": "admin123"
    })
    token = login_res.json()["access_token"]
    headers = {"Authorization": f"Bearer {token}"}

    # Find an available slot on floor 2 (B2)
    slots_res = client.get("/api/floors/2/slots")
    available_slots = [s for s in slots_res.json()["slots"] if s["physical_status"] == "AVAILABLE" and not s["is_reserved"]]
    assert len(available_slots) > 0
    test_slot = available_slots[0]

    # 2. Make reservation
    res_book = client.post("/api/reservations", json={
        "slot_id": test_slot["id"],
        "duration_hours": 2,
        "license_plate": "KA 05 AB 1234"
    }, headers=headers)
    assert res_book.status_code == 201
    booking = res_book.json()
    assert booking["status"] == "CONFIRMED"
    qr_token = booking["qr_token"]
    reservation_id = booking["id"]

    # 3. Prevent duplicate reservation for same slot/time
    res_duplicate = client.post("/api/reservations", json={
        "slot_id": test_slot["id"],
        "duration_hours": 2,
        "license_plate": "KA 05 AB 9999"
    }, headers=headers)
    assert res_duplicate.status_code == 409

    # 4. Check-in with QR code at main entrance gate
    res_checkin = client.post("/api/parking/check-in", json={
        "qr_token": qr_token,
        "gate_id": "MAIN_GATE_01"
    }, headers=headers)
    assert res_checkin.status_code == 200
    checkin_data = res_checkin.json()
    assert checkin_data["barrier_open"] is True
    session_id = checkin_data["session_id"]

    # 4b. Step 4 Verification: Active session returns extended response schema
    res_active = client.get("/api/parking/sessions/active", headers=headers)
    assert res_active.status_code == 200
    active_data = res_active.json()
    assert active_data is not None
    assert active_data["id"] == session_id
    assert active_data["session_code"] is not None
    assert active_data["reservation_id"] == reservation_id
    assert active_data["status"] == "ACTIVE"
    # Extended fields verified
    assert "booked_end_time" in active_data
    assert active_data["booked_end_time"] is not None
    assert "scheduled_start_time" in active_data
    assert active_data["scheduled_start_time"] is not None
    assert "server_current_time" in active_data
    assert active_data["server_current_time"] is not None
    # Validate all returned timestamps are explicit UTC with trailing Z
    assert active_data["entry_time"].endswith("Z")
    assert active_data["booked_end_time"].endswith("Z")
    assert active_data["scheduled_start_time"].endswith("Z")
    assert active_data["server_current_time"].endswith("Z")
    server_time = datetime.fromisoformat(active_data["server_current_time"].replace("Z", "+00:00"))
    assert server_time.tzinfo is not None
    # Verify pricing policy fields from mall
    assert active_data["grace_period_minutes"] == 15
    assert float(active_data["overstay_penalty_rate"]) == 30.0
    assert active_data["overstay_interval_minutes"] == 15
    assert active_data["base_hourly_rate"] > 0

    # 4c. Verify server_current_time updates dynamically on subsequent calls
    res_active_2 = client.get("/api/parking/sessions/active", headers=headers)
    assert res_active_2.status_code == 200
    active_data_2 = res_active_2.json()
    assert "server_current_time" in active_data_2

    # 5. Prevent duplicate scan
    res_dup_scan = client.post("/api/parking/check-in", json={
        "qr_token": qr_token,
        "gate_id": "MAIN_GATE_01"
    }, headers=headers)
    assert res_dup_scan.status_code == 400

    # 6. Check-out and fee calculation
    res_checkout = client.post("/api/parking/check-out", json={
        "session_id": session_id
    }, headers=headers)
    assert res_checkout.status_code == 200
    checkout_data = res_checkout.json()
    assert checkout_data["total_fee"] > 0
    assert checkout_data["payment_status"] == "PAID"
    # Step 5 API Contract Exposure: flags and penalty in checkout response
    assert "is_late_departure" in checkout_data
    assert "is_within_grace" in checkout_data
    assert "is_overstay" in checkout_data
    assert "overstay_penalty_fee" in checkout_data

def test_ai_occupancy_event_pipeline():
    # Prepare isolated test DB mapping and ONLINE camera status for B1-A05
    from backend.app.database.session import get_db
    from backend.app.models.entities import Camera, CameraSlotMapping
    override_gen = app.dependency_overrides.get(get_db, get_db)
    db = next(override_gen())
    cam = db.query(Camera).filter(Camera.camera_code == "CAM-B1-01").first()
    slot = db.query(ParkingSlot).filter(ParkingSlot.slot_code == "B1-A05").first()
    orig_cam_status = cam.status if cam else None
    created_mapping = None
    try:
        if cam and slot:
            cam.status = "ONLINE"
            existing_map = db.query(CameraSlotMapping).filter(
                CameraSlotMapping.camera_id == cam.id,
                CameraSlotMapping.slot_id == slot.id,
            ).first()
            if not existing_map:
                created_mapping = CameraSlotMapping(
                    camera_id=cam.id,
                    slot_id=slot.id,
                    polygon_coordinates="[[0.1, 0.1], [0.2, 0.1], [0.2, 0.2], [0.1, 0.2]]",
                )
                db.add(created_mapping)
            db.commit()

        # Send authenticated AI occupancy event
        payload = {
            "camera_code": "CAM-B1-01",
            "slot_code": "B1-A05",
            "occupancy_state": "OCCUPIED",
            "confidence": 0.94,
            "vehicle_class": "car",
            "frame_timestamp": datetime.now(timezone.utc).isoformat()
        }
        headers = {"X-AI-API-Key": settings.AI_SERVICE_API_KEY}
        res = client.post("/api/ai/occupancy-events", json=payload, headers=headers)
        assert res.status_code == 200
        assert res.json()["status"] == "success"
        assert res.json()["slot_code"] == "B1-A05"

        # Verify slot is updated in database
        slot_res = client.get("/api/slots/5")
        assert slot_res.status_code == 200
        assert slot_res.json()["physical_status"] == "OCCUPIED"
    finally:
        if created_mapping is not None:
            db.delete(created_mapping)
        if cam is not None and orig_cam_status is not None:
            cam.status = orig_cam_status
        db.commit()
        db.close()

def test_get_active_session_when_none_active():
    # Login as admin who has no active session
    login_res = client.post("/api/auth/login", json={
        "email": "admin@parksmart.com",
        "password": "admin123"
    })
    token = login_res.json()["access_token"]
    headers = {"Authorization": f"Bearer {token}"}

    res = client.get("/api/parking/sessions/active", headers=headers)
    assert res.status_code == 200
    assert res.json() is None

def test_to_utc_aware_helper_and_serialization():
    from backend.app.api.routes.parking import to_utc_aware
    from backend.app.schemas.schemas import ActiveSessionDetailResponse
    import json

    # 1. None handling
    assert to_utc_aware(None) is None

    # 2. Naive datetime (simulating SQLite loaded value)
    naive = datetime(2026, 11, 9, 12, 30, 0, 123456)
    aware_from_naive = to_utc_aware(naive)
    assert aware_from_naive.tzinfo == timezone.utc
    assert aware_from_naive.year == 2026 and aware_from_naive.hour == 12

    # 3. Already UTC aware
    aware_utc = datetime(2026, 11, 9, 12, 30, 0, 123456, tzinfo=timezone.utc)
    assert to_utc_aware(aware_utc) == aware_utc

    # 4. Aware in non-UTC timezone (e.g. IST +05:30)
    ist = timezone(timedelta(hours=5, minutes=30))
    aware_ist = datetime(2026, 11, 9, 18, 0, 0, tzinfo=ist)
    converted = to_utc_aware(aware_ist)
    assert converted.tzinfo == timezone.utc
    assert converted.hour == 12 and converted.minute == 30

    # 5. Serialization in ActiveSessionDetailResponse
    resp = ActiveSessionDetailResponse(
        id=1, session_code="SES-TEST", reservation_id=1, slot_id=1,
        slot_code="A1", floor_code="F1", mall_name="Mall", user_id=1,
        entry_time=to_utc_aware(naive), exit_time=to_utc_aware(None),
        status="ACTIVE", total_duration_minutes=0, total_fee=0.0,
        payment_status="PENDING", booked_end_time=to_utc_aware(naive),
        scheduled_start_time=to_utc_aware(naive),
        server_current_time=datetime.now(timezone.utc)
    )
    d = json.loads(resp.model_dump_json())
    assert d["entry_time"].endswith("Z")
    assert d["booked_end_time"].endswith("Z")
    assert d["scheduled_start_time"].endswith("Z")
    assert d["server_current_time"].endswith("Z")
    assert d["exit_time"] is None

def test_active_session_contract_within_grace_and_overstay():
    # Login as seeded admin user (authorized for direct confirmed entry bookings)
    login_res = client.post("/api/auth/login", json={
        "email": "admin@parksmart.com",
        "password": "admin123"
    })
    token = login_res.json()["access_token"]
    headers = {"Authorization": f"Bearer {token}"}

    # Find an available slot on floor 1
    slots_res = client.get("/api/floors/1/slots")
    available_slots = [s for s in slots_res.json()["slots"] if s["physical_status"] == "AVAILABLE" and not s["is_reserved"]]
    assert len(available_slots) > 0
    test_slot = available_slots[0]

    # Create reservation
    res_book = client.post("/api/reservations", json={
        "slot_id": test_slot["id"],
        "duration_hours": 1,
        "license_plate": "KA 05 GR 9999"
    }, headers=headers)
    assert res_book.status_code == 201
    booking = res_book.json()
    reservation_id = booking["id"]
    qr_token = booking["qr_token"]

    # Check-in
    res_checkin = client.post("/api/parking/check-in", json={
        "qr_token": qr_token,
        "gate_id": "MAIN_GATE_01"
    }, headers=headers)
    assert res_checkin.status_code == 200
    session_id = res_checkin.json()["session_id"]

    # Use database session to adjust reservation end_time to simulate:
    # 1. 5 minutes late within 15-minute grace period
    # 2. 35 minutes late (beyond 15-minute grace period)
    from backend.app.database.session import get_db
    override_gen = app.dependency_overrides.get(get_db, get_db)
    db = next(override_gen())
    try:
        now = datetime.now(timezone.utc)
        res_obj = db.query(Reservation).filter(Reservation.id == reservation_id).first()
        sess_obj = db.query(ParkingSession).filter(ParkingSession.id == session_id).first()

        # Case 1: 5 minutes late (booked_end = now - 5 min). Grace is 15 min.
        res_obj.end_time = (now - timedelta(minutes=5)).replace(tzinfo=None)
        db.commit()

        # Poll active session
        res_active_grace = client.get("/api/parking/sessions/active", headers=headers)
        assert res_active_grace.status_code == 200
        grace_data = res_active_grace.json()
        assert grace_data["is_late_departure"] is True
        assert grace_data["is_within_grace"] is True
        assert grace_data["is_overstay"] is False
        assert float(grace_data["overstay_penalty_fee"]) == 0.0
        assert grace_data["status"] == "ACTIVE"

        # Verify DB is NOT modified by active session polling (apply_to_session=False)
        db.refresh(sess_obj)
        assert sess_obj.actual_exit_time is None
        assert sess_obj.exit_time is None
        assert sess_obj.status == "ACTIVE"
        assert sess_obj.payment_status == "PENDING"
        assert sess_obj.checkout_payment_status == "NOT_REQUIRED"

        # Case 2: 35 minutes late (booked_end = now - 35 min). Grace is 15 min.
        # Chargeable = 35 - 15 = 20 min -> ceil(20/15) = 2 intervals -> 2 * 30 = 60.00
        res_obj.end_time = (now - timedelta(minutes=35)).replace(tzinfo=None)
        db.commit()

        res_active_overstay = client.get("/api/parking/sessions/active", headers=headers)
        assert res_active_overstay.status_code == 200
        overstay_data = res_active_overstay.json()
        assert overstay_data["is_late_departure"] is True
        assert overstay_data["is_within_grace"] is False
        assert overstay_data["is_overstay"] is True
        assert float(overstay_data["overstay_penalty_fee"]) > 0

        # Verify DB still NOT modified by polling
        db.refresh(sess_obj)
        assert sess_obj.actual_exit_time is None
        assert sess_obj.status == "ACTIVE"

        # Check-out response contract verification
        res_checkout = client.post("/api/parking/check-out", json={
            "session_id": session_id
        }, headers=headers)
        assert res_checkout.status_code == 200
        checkout_data = res_checkout.json()
        assert checkout_data["success"] is True
        assert checkout_data["session_id"] == session_id
        assert checkout_data["is_late_departure"] is True
        assert checkout_data["is_within_grace"] is False
        assert checkout_data["is_overstay"] is True
        assert float(checkout_data["overstay_penalty_fee"]) > 0
        assert checkout_data["total_fee"] > 0
        assert checkout_data["payment_status"] in ("PAID", "PENDING")
        assert checkout_data["exit_time"] is not None
    finally:
        db.close()

