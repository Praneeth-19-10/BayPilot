"""
ParkSmart Milestone 2E — Phase 3: Checkpoint 3 Test Suite
Multi-Mall Management & Global Facility Scoping
20 Comprehensive Integration & Scoping Scenarios
"""
import pytest
from datetime import datetime, timezone
from fastapi.testclient import TestClient

from backend.app.main import app
from backend.app.models.entities import (
    Mall, Floor, ParkingSlot, Camera, ParkingSession, Reservation, Payment
)

client = TestClient(app)


def get_admin_headers():
    res = client.post("/api/auth/login", json={"email": "admin@parksmart.com", "password": "admin123"})
    assert res.status_code == 200, f"Admin login failed: {res.text}"
    token = res.json()["access_token"]
    return {"Authorization": f"Bearer {token}"}


def get_customer_headers():
    res = client.post("/api/auth/login", json={"email": "demo@parksmart.com", "password": "password123"})
    assert res.status_code == 200, f"Customer login failed: {res.text}"
    token = res.json()["access_token"]
    return {"Authorization": f"Bearer {token}"}


# --------------------------------------------------------------------------
# Scenario 1: Actual Mall Listing
# --------------------------------------------------------------------------
def test_01_actual_mall_listing():
    headers = get_admin_headers()
    res = client.get("/api/admin/malls", headers=headers)
    assert res.status_code == 200
    malls = res.json()
    assert len(malls) >= 2
    mall_names = [m["name"] for m in malls]
    assert "Nexus Grand Mall & Commercial Towers" in mall_names
    assert "Orion Smart Commercial Plaza" in mall_names

    # Check schema completeness
    m1 = next(m for m in malls if m["id"] == 1)
    assert m1["city"] == "Bangalore"
    assert "Koramangala" in m1["address"]
    assert m1["total_floors"] == 3
    assert m1["total_capacity"] == 54
    assert "status" in m1
    assert "base_hourly_rate" in m1
    assert "grace_period_minutes" in m1
    assert "overstay_penalty_rate" in m1


# --------------------------------------------------------------------------
# Scenario 2: Aggregate Facility Metrics (mall_id=None)
# --------------------------------------------------------------------------
def test_02_aggregate_facility_metrics():
    headers = get_admin_headers()
    res = client.get("/api/admin/dashboard", headers=headers)
    assert res.status_code == 200
    data = res.json()
    assert data["selected_mall_id"] is None
    assert data["selected_mall_name"] is None
    assert data["total_capacity"] == 54  # 54 + 0 = 54
    assert data["total_available"] == 33
    assert data["total_occupied"] == 18
    assert data["active_sessions"] >= 1
    assert data["active_reservations"] >= 1


# --------------------------------------------------------------------------
# Scenario 3: Individual Mall Metrics (Mall 1: Nexus Grand Mall)
# --------------------------------------------------------------------------
def test_03_individual_mall_metrics_mall1():
    headers = get_admin_headers()
    res = client.get("/api/admin/dashboard?mall_id=1", headers=headers)
    assert res.status_code == 200
    data = res.json()
    assert data["selected_mall_id"] == 1
    assert data["selected_mall_name"] == "Nexus Grand Mall & Commercial Towers"
    assert data["total_capacity"] == 54
    assert data["total_occupied"] == 18
    assert data["total_available"] == 33
    assert data["active_sessions"] >= 1
    assert data["total_cameras"] >= 2


# --------------------------------------------------------------------------
# Scenario 4: Individual Mall Metrics (Mall 2: Orion Smart Plaza - Genuine Empty Facility)
# --------------------------------------------------------------------------
def test_04_individual_mall_metrics_mall2_empty_facility():
    headers = get_admin_headers()
    res = client.get("/api/admin/dashboard?mall_id=2", headers=headers)
    assert res.status_code == 200
    data = res.json()
    assert data["selected_mall_id"] == 2
    assert data["selected_mall_name"] == "Orion Smart Commercial Plaza"
    assert data["total_capacity"] == 0
    assert data["total_occupied"] == 0
    assert data["total_available"] == 0
    assert data["total_maintenance"] == 0
    assert data["total_unknown"] == 0
    assert data["active_reservations"] == 0
    assert data["active_sessions"] == 0
    assert data["total_cameras"] == 0
    assert data["occupancy_rate_percentage"] == 0.0


# --------------------------------------------------------------------------
# Scenario 5: Facility Selector State Transitions
# --------------------------------------------------------------------------
def test_05_facility_selector_state_transitions():
    headers = get_admin_headers()
    # Unscoped
    r_all = client.get("/api/admin/dashboard", headers=headers).json()
    # Scoped to Mall 1
    r_m1 = client.get("/api/admin/dashboard?mall_id=1", headers=headers).json()
    # Scoped to Mall 2
    r_m2 = client.get("/api/admin/dashboard?mall_id=2", headers=headers).json()

    assert r_all["total_capacity"] == r_m1["total_capacity"] + r_m2["total_capacity"]
    assert r_all["total_occupied"] == r_m1["total_occupied"] + r_m2["total_occupied"]
    assert r_all["total_available"] == r_m1["total_available"] + r_m2["total_available"]


# --------------------------------------------------------------------------
# Scenario 6: Floor Data Filtering by Mall
# --------------------------------------------------------------------------
def test_06_floor_data_filtering():
    headers = get_admin_headers()
    # Mall 1 floors
    res1 = client.get("/api/admin/floors?mall_id=1", headers=headers)
    assert res1.status_code == 200
    floors1 = res1.json()
    assert len(floors1) == 3
    codes1 = [f["floor_code"] for f in floors1]
    assert "B1" in codes1 and "B2" in codes1 and "B3" in codes1
    for f in floors1:
        assert f["mall_id"] == 1

    # Mall 2 floors
    res2 = client.get("/api/admin/floors?mall_id=2", headers=headers)
    assert res2.status_code == 200
    floors2 = res2.json()
    assert len(floors2) == 2
    for f in floors2:
        assert f["mall_id"] == 2
        assert f["total_slots"] == 0


# --------------------------------------------------------------------------
# Scenario 7: Reservation Facility Filtering
# --------------------------------------------------------------------------
def test_07_reservation_facility_filtering():
    headers = get_admin_headers()
    # Mall 1 reservations
    res1 = client.get("/api/admin/reservations?mall_id=1", headers=headers)
    assert res1.status_code == 200
    reservations1 = res1.json()
    assert len(reservations1) >= 1
    for r in reservations1:
        assert r["mall_name"] == "Nexus Grand Mall & Commercial Towers"

    # Mall 2 reservations (must be 0)
    res2 = client.get("/api/admin/reservations?mall_id=2", headers=headers)
    assert res2.status_code == 200
    assert len(res2.json()) == 0


# --------------------------------------------------------------------------
# Scenario 8: Active Session Facility Filtering
# --------------------------------------------------------------------------
def test_08_active_session_facility_filtering():
    headers = get_admin_headers()
    # Mall 1 sessions
    res1 = client.get("/api/admin/sessions?mall_id=1", headers=headers)
    assert res1.status_code == 200
    sessions1 = res1.json()
    assert len(sessions1) >= 1
    for s in sessions1:
        assert s["mall_name"] == "Nexus Grand Mall & Commercial Towers"

    # Mall 2 sessions (must be 0)
    res2 = client.get("/api/admin/sessions?mall_id=2", headers=headers)
    assert res2.status_code == 200
    assert len(res2.json()) == 0


# --------------------------------------------------------------------------
# Scenario 9: Camera Facility Filtering
# --------------------------------------------------------------------------
def test_09_camera_facility_filtering():
    headers = get_admin_headers()
    # Mall 1 cameras
    res1 = client.get("/api/admin/cameras?mall_id=1", headers=headers)
    assert res1.status_code == 200
    cams1 = res1.json()
    assert len(cams1) >= 2
    for c in cams1:
        assert c["mall_id"] == 1

    # Mall 2 cameras (must be 0)
    res2 = client.get("/api/admin/cameras?mall_id=2", headers=headers)
    assert res2.status_code == 200
    assert len(res2.json()) == 0


# --------------------------------------------------------------------------
# Scenario 10: Financial Aggregation and Scoping
# --------------------------------------------------------------------------
def test_10_financial_aggregation_and_scoping():
    headers = get_admin_headers()
    # Mall 1 financials
    res1 = client.get("/api/admin/financials?mall_id=1", headers=headers)
    assert res1.status_code == 200
    fin1 = res1.json()
    assert "verified_collected_revenue" in fin1
    assert "prepaid_reservation_revenue" in fin1
    assert "outstanding_penalties" in fin1

    # Mall 2 financials (must have 0 for empty facility)
    res2 = client.get("/api/admin/financials?mall_id=2", headers=headers)
    assert res2.status_code == 200
    fin2 = res2.json()
    assert fin2["verified_collected_revenue"] == 0.0
    assert fin2["prepaid_reservation_revenue"] == 0.0
    assert fin2["outstanding_penalties"] == 0.0
    assert len(fin2["ledger_items"]) == 0


# --------------------------------------------------------------------------
# Scenario 11: Invalid Mall ID Returns HTTP 404
# --------------------------------------------------------------------------
def test_11_invalid_mall_id_returns_404():
    headers = get_admin_headers()
    endpoints = [
        "/api/admin/dashboard?mall_id=9999",
        "/api/admin/analytics?mall_id=9999",
        "/api/admin/floors?mall_id=9999",
        "/api/admin/slots?mall_id=9999",
        "/api/admin/sessions?mall_id=9999",
        "/api/admin/cameras?mall_id=9999",
        "/api/admin/financials?mall_id=9999",
        "/api/admin/alerts?mall_id=9999",
        "/api/admin/reservations?mall_id=9999",
        "/api/admin/malls/9999",
    ]
    for ep in endpoints:
        res = client.get(ep, headers=headers)
        assert res.status_code == 404, f"Endpoint {ep} did not return 404: {res.status_code}"
        assert "9999" in res.json()["detail"]


# --------------------------------------------------------------------------
# Scenario 12: Customer Access Rejection (HTTP 403 Forbidden)
# --------------------------------------------------------------------------
def test_12_customer_access_rejection_403():
    headers = get_customer_headers()
    endpoints = [
        "/api/admin/dashboard",
        "/api/admin/dashboard?mall_id=1",
        "/api/admin/analytics",
        "/api/admin/malls",
        "/api/admin/malls/1",
        "/api/admin/floors",
        "/api/admin/slots",
        "/api/admin/sessions",
        "/api/admin/cameras",
        "/api/admin/financials",
        "/api/admin/alerts",
        "/api/admin/gates",
        "/api/admin/reservations",
        "/api/admin/users",
        "/api/admin/system-health",
    ]
    for ep in endpoints:
        res = client.get(ep, headers=headers)
        assert res.status_code == 403, f"Endpoint {ep} did not return 403 for customer: {res.status_code}"


# --------------------------------------------------------------------------
# Scenario 13: Cross-Facility Data Isolation
# --------------------------------------------------------------------------
def test_13_cross_facility_data_isolation():
    headers = get_admin_headers()
    # Get slots for Mall 1
    m1_slots = client.get("/api/admin/slots?mall_id=1", headers=headers).json()
    m1_slot_codes = {s["slot_code"] for s in m1_slots}
    assert len(m1_slot_codes) > 0

    # Get slots for Mall 2
    m2_slots = client.get("/api/admin/slots?mall_id=2", headers=headers).json()
    m2_slot_codes = {s["slot_code"] for s in m2_slots}
    assert len(m2_slot_codes) == 0

    # Intersection must be completely empty
    assert len(m1_slot_codes.intersection(m2_slot_codes)) == 0


# --------------------------------------------------------------------------
# Scenario 14: Non-Integer or Malformed Mall ID Validation
# --------------------------------------------------------------------------
def test_14_malformed_mall_id_validation():
    headers = get_admin_headers()
    # Malformed non-integer string
    res = client.get("/api/admin/dashboard?mall_id=abc", headers=headers)
    assert res.status_code == 422  # Pydantic validation error


# --------------------------------------------------------------------------
# Scenario 15: Mall Detail Endpoint (GET /api/admin/malls/{mall_id})
# --------------------------------------------------------------------------
def test_15_mall_detail_endpoint():
    headers = get_admin_headers()
    res1 = client.get("/api/admin/malls/1", headers=headers)
    assert res1.status_code == 200
    m1 = res1.json()
    assert m1["id"] == 1
    assert m1["name"] == "Nexus Grand Mall & Commercial Towers"
    assert m1["total_capacity"] == 54
    assert m1["total_floors"] == 3
    assert m1["base_hourly_rate"] == 40.0
    assert m1["grace_period_minutes"] == 15
    assert m1["currency"] == "INR"

    res2 = client.get("/api/admin/malls/2", headers=headers)
    assert res2.status_code == 200
    m2 = res2.json()
    assert m2["id"] == 2
    assert m2["name"] == "Orion Smart Commercial Plaza"
    assert m2["total_capacity"] == 0
    assert m2["status"] == "EMPTY_FACILITY"


# --------------------------------------------------------------------------
# Scenario 16: Single Mall Detail 404
# --------------------------------------------------------------------------
def test_16_single_mall_detail_404():
    headers = get_admin_headers()
    res = client.get("/api/admin/malls/8888", headers=headers)
    assert res.status_code == 404
    assert "8888" in res.json()["detail"]


# --------------------------------------------------------------------------
# Scenario 17: Bookable Occupancy Formula Verification
# --------------------------------------------------------------------------
def test_17_bookable_occupancy_formula_verification():
    headers = get_admin_headers()
    res = client.get("/api/admin/dashboard?mall_id=1", headers=headers)
    assert res.status_code == 200
    d = res.json()
    cap = d["total_capacity"]
    occ = d["total_occupied"]
    maint = d["total_maintenance"]
    unk = d["total_unknown"]
    bookable = cap - maint - unk
    expected_pct = round((occ / bookable * 100), 1) if bookable > 0 else 0.0
    assert d["occupancy_rate_percentage"] == expected_pct
    assert d["total_available"] == max(0, cap - occ - maint - unk)


# --------------------------------------------------------------------------
# Scenario 18: Alerts Facility Scoping
# --------------------------------------------------------------------------
def test_18_alerts_facility_scoping():
    headers = get_admin_headers()
    res1 = client.get("/api/admin/alerts?mall_id=1", headers=headers)
    assert res1.status_code == 200
    alerts1 = res1.json()
    for a in alerts1:
        assert a.get("mall_id") == 1

    res2 = client.get("/api/admin/alerts?mall_id=2", headers=headers)
    assert res2.status_code == 200
    # Mall 2 has 0 cameras, 0 sessions, so 0 offline camera or overstay alerts
    alerts2 = res2.json()
    cam_or_sess_alerts2 = [a for a in alerts2 if a["category"] in ("CAMERA_OFFLINE", "OVERSTAY_ACTIVE")]
    assert len(cam_or_sess_alerts2) == 0


# --------------------------------------------------------------------------
# Scenario 19: Empty Facility Graceful Handling (Mall 2)
# --------------------------------------------------------------------------
def test_19_empty_facility_graceful_handling():
    headers = get_admin_headers()
    res = client.get("/api/admin/analytics?mall_id=2", headers=headers)
    assert res.status_code == 200
    data = res.json()
    assert data["stats"]["total_capacity"] == 0
    assert data["stats"]["occupancy_rate_percentage"] == 0.0
    # Floor breakdown should list floors with 0 total slots
    for fb in data["floor_breakdown"]:
        assert fb["total"] == 0
        assert fb["occupancy_rate"] == 0.0


# --------------------------------------------------------------------------
# Scenario 20: Financial Ledger Separation
# --------------------------------------------------------------------------
def test_20_financial_ledger_separation():
    headers = get_admin_headers()
    res = client.get("/api/admin/financials", headers=headers)
    assert res.status_code == 200
    data = res.json()
    # Verified collected must NOT include pending penalties
    assert "verified_collected_revenue" in data
    assert "outstanding_penalties" in data
    assert data["gateway_status"] == "PAUSED (ENABLE_RAZORPAY=false)"
    # Ensure ledger items are properly serialized
    for item in data["ledger_items"]:
        assert "payment_reference" in item
        assert "amount" in item
        assert "status" in item
