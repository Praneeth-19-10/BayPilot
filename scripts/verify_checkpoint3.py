"""
ParkSmart Milestone 2E — Phase 3: Checkpoint 3 Visual Verification
Automated screenshot generator for 15 visual artifacts (m2e_p3_cp3_01 to m2e_p3_cp3_15)
"""
import os
import time
import requests
from playwright.sync_api import sync_playwright

ARTIFACT_DIR = r"C:\Users\prane\.gemini\antigravity\brain\ead1b075-8520-494f-a1af-f97ae6654de9"
BASE_URL = "http://127.0.0.1:5173"
API_URL = "http://127.0.0.1:8000/api"


def get_tokens():
    r_admin = requests.post(f"{API_URL}/auth/login", json={"email": "admin@parksmart.com", "password": "admin123"})
    assert r_admin.status_code == 200, f"Admin login failed: {r_admin.text}"
    admin_token = r_admin.json().get("access_token")

    r_cust = requests.post(f"{API_URL}/auth/login", json={"email": "demo@parksmart.com", "password": "password123"})
    assert r_cust.status_code == 200, f"Customer login failed: {r_cust.text}"
    cust_token = r_cust.json().get("access_token")
    return admin_token, cust_token


def refresh_cameras():
    import sqlite3
    conn = sqlite3.connect('parksmart.db')
    c = conn.cursor()
    c.execute("UPDATE cameras SET status='ONLINE', last_heartbeat=datetime('now') WHERE camera_code IN ('CAM-B1-01', 'CAM-B1-02')")
    conn.commit()
    conn.close()


def main():
    os.makedirs(ARTIFACT_DIR, exist_ok=True)
    refresh_cameras()
    admin_token, cust_token = get_tokens()
    print("Tokens retrieved successfully.")

    with sync_playwright() as p:
        browser = p.chromium.launch(channel="chrome", headless=True)

        # -------------------------------------------------------------
        # Part A: Admin Scenarios (Screenshots 01 - 14)
        # -------------------------------------------------------------
        context_admin = browser.new_context(viewport={"width": 1600, "height": 1000})
        page = context_admin.new_page()

        # Inject admin token into localStorage
        page.goto(f"{BASE_URL}/")
        page.wait_for_timeout(500)
        page.evaluate(f"localStorage.setItem('parksmart_token', '{admin_token}');")

        # 1. Facility Dropdown Expanded
        print("\n--- Screenshot 01: Facility Dropdown Expanded ---")
        page.goto(f"{BASE_URL}/admin")
        page.wait_for_selector("text=Executive Overview", timeout=10000)
        page.wait_for_timeout(1000)

        # Click the FacilitySelector button in header
        selector_button = page.locator("button[aria-haspopup='listbox']")
        selector_button.click()
        page.wait_for_selector("text=Select Facility Context", timeout=5000)
        page.wait_for_timeout(500)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_01_facility_dropdown_expanded.png"))
        print("✓ Captured m2e_p3_cp3_01_facility_dropdown_expanded.png")

        # 2. All Facilities Selected
        print("\n--- Screenshot 02: All Facilities Selected ---")
        # Click All Facilities in dropdown
        page.locator("text=All Facilities (Bangalore Portfolio)").first.click()
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_02_all_facilities_selected.png"))
        print("✓ Captured m2e_p3_cp3_02_all_facilities_selected.png")

        # 3. Individual Mall Selected (Mall 1: Nexus Grand Mall)
        print("\n--- Screenshot 03: Individual Mall Selected ---")
        selector_button.click()
        page.wait_for_timeout(300)
        page.locator("text=Nexus Grand Mall & Commercial Towers").first.click()
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_03_individual_mall_selected.png"))
        print("✓ Captured m2e_p3_cp3_03_individual_mall_selected.png")

        # 4. Facility Comparison Cards (Multi-Mall View)
        print("\n--- Screenshot 04: Facility Comparison Cards ---")
        page.goto(f"{BASE_URL}/admin/malls?mall_id=1")
        page.wait_for_selector("text=Multi-Facility Enterprise Operations", timeout=10000)
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_04_facility_comparison_cards.png"))
        print("✓ Captured m2e_p3_cp3_04_facility_comparison_cards.png")

        # 5. Executive Overview Scoped to Mall 1
        print("\n--- Screenshot 05: Executive Overview Mall A ---")
        page.goto(f"{BASE_URL}/admin?mall_id=1")
        page.wait_for_selector("text=Facility Executive Overview", timeout=10000)
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_05_overview_mall_a.png"))
        print("✓ Captured m2e_p3_cp3_05_overview_mall_a.png")

        # 6. Executive Overview Scoped to Mall 2 (Empty Facility)
        print("\n--- Screenshot 06: Executive Overview Mall B (Empty Facility) ---")
        page.goto(f"{BASE_URL}/admin?mall_id=2")
        page.wait_for_selector("text=EMPTY FACILITY STATE", timeout=10000)
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_06_overview_mall_b.png"))
        print("✓ Captured m2e_p3_cp3_06_overview_mall_b.png")

        # 7. Aggregate Dashboard (Unscoped)
        print("\n--- Screenshot 07: Aggregate Dashboard ---")
        page.goto(f"{BASE_URL}/admin")
        page.wait_for_selector("text=Facility Executive Overview", timeout=10000)
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_07_aggregate_dashboard.png"))
        print("✓ Captured m2e_p3_cp3_07_aggregate_dashboard.png")

        # 8. Facility Floor Selector (Floor Bay Layout Scoped to Mall 1)
        print("\n--- Screenshot 08: Facility Floor Selector ---")
        page.goto(f"{BASE_URL}/admin/floors?mall_id=1")
        page.wait_for_selector("text=Floor Parking Bay Layout", timeout=10000)
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_08_facility_floor_selector.png"))
        print("✓ Captured m2e_p3_cp3_08_facility_floor_selector.png")

        # 9. Facility Camera Inventory (CCTV Scoped to Mall 1)
        print("\n--- Screenshot 09: Facility Camera Inventory ---")
        page.goto(f"{BASE_URL}/admin/cctv?mall_id=1")
        page.wait_for_selector("text=CCTV & AI Camera Control Centre", timeout=10000)
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_09_facility_camera_inventory.png"))
        print("✓ Captured m2e_p3_cp3_09_facility_camera_inventory.png")

        # 10. Facility Reservation Metrics
        print("\n--- Screenshot 10: Facility Reservation Metrics ---")
        page.goto(f"{BASE_URL}/admin/reservations?mall_id=1")
        page.wait_for_selector("text=Reservation Management Console", timeout=10000)
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_10_facility_reservation_metrics.png"))
        print("✓ Captured m2e_p3_cp3_10_facility_reservation_metrics.png")

        # 11. Browser Refresh Persistence
        print("\n--- Screenshot 11: Browser Refresh Persistence ---")
        page.goto(f"{BASE_URL}/admin/floors?mall_id=1")
        page.wait_for_timeout(1000)
        page.reload()
        page.wait_for_selector("text=Floor Parking Bay Layout", timeout=10000)
        page.wait_for_timeout(1000)
        assert "?mall_id=1" in page.url, f"Query parameter lost after reload: {page.url}"
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_11_browser_refresh_persistence.png"))
        print("✓ Captured m2e_p3_cp3_11_browser_refresh_persistence.png")

        # 12. Deep-Linked Facility Dashboard
        print("\n--- Screenshot 12: Deep-Linked Facility Dashboard ---")
        page.goto(f"{BASE_URL}/admin?mall_id=2")
        page.wait_for_selector("text=Orion Smart Commercial Plaza", timeout=10000)
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_12_deep_linked_facility_dashboard.png"))
        print("✓ Captured m2e_p3_cp3_12_deep_linked_facility_dashboard.png")

        # 13. Empty Facility State (Floor Layout for Mall 2)
        print("\n--- Screenshot 13: Empty Facility State ---")
        page.goto(f"{BASE_URL}/admin/floors?mall_id=2")
        page.wait_for_selector("text=No Parking Bays on This Floor", timeout=10000)
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_13_empty_facility_state.png"))
        print("✓ Captured m2e_p3_cp3_13_empty_facility_state.png")

        # 14. Invalid Facility Error State
        print("\n--- Screenshot 14: Invalid Facility Error State ---")
        page.goto(f"{BASE_URL}/admin?mall_id=9999")
        page.wait_for_selector("text=Facility #9999 Not Found", timeout=10000)
        page.wait_for_timeout(1000)
        page.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_14_invalid_facility_error.png"))
        print("✓ Captured m2e_p3_cp3_14_invalid_facility_error.png")

        context_admin.close()

        # -------------------------------------------------------------
        # Part B: Customer Access Denial (Screenshot 15)
        # -------------------------------------------------------------
        print("\n--- Screenshot 15: Customer Access Denial ---")
        context_cust = browser.new_context(viewport={"width": 1600, "height": 1000})
        page_cust = context_cust.new_page()

        page_cust.goto(f"{BASE_URL}/")
        page_cust.wait_for_timeout(500)
        page_cust.evaluate(f"localStorage.setItem('parksmart_token', '{cust_token}');")

        # Customer attempts to navigate to /admin?mall_id=1
        page_cust.goto(f"{BASE_URL}/admin?mall_id=1")
        page_cust.wait_for_selector("text=Access Denied", timeout=10000)
        page_cust.wait_for_timeout(600)
        page_cust.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_cp3_15_customer_access_denial.png"))
        print("✓ Captured m2e_p3_cp3_15_customer_access_denial.png")

        context_cust.close()
        browser.close()

    print("\n=======================================================")
    print("ALL 15 CHECKPOINT 3 VISUAL ARTIFACTS CAPTURED SUCCESSFULLY!")
    print("=======================================================")


if __name__ == "__main__":
    main()
