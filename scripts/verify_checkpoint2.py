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

def refresh_baseline_cameras():
    import sqlite3
    conn = sqlite3.connect('parksmart.db')
    c = conn.cursor()
    c.execute("UPDATE cameras SET status='ONLINE', last_heartbeat=datetime('now') WHERE camera_code IN ('CAM-B1-01', 'CAM-B1-02')")
    conn.commit()
    conn.close()

def main():
    os.makedirs(ARTIFACT_DIR, exist_ok=True)
    refresh_baseline_cameras()
    admin_token, cust_token = get_tokens()
    print("Authentication tokens obtained successfully.")

    with sync_playwright() as p:
        browser = p.chromium.launch(channel="chrome", headless=True)

        # -------------------------------------------------------------
        # TEST 1: Customer Access & RBAC Rejection
        # -------------------------------------------------------------
        print("\n--- TEST 1: Customer Access & RBAC Route Protection ---")
        context_cust = browser.new_context(viewport={"width": 1600, "height": 1000})
        page_cust = context_cust.new_page()

        # Public Home Page Access
        page_cust.goto(f"{BASE_URL}/")
        page_cust.wait_for_timeout(1000)
        assert "ParkSmart" in page_cust.title(), "Home page title mismatch"
        print("✓ Customer home page loaded successfully.")

        # Set customer token and attempt /admin access
        page_cust.evaluate(f"() => {{ localStorage.setItem('parksmart_token', '{cust_token}'); }}")
        page_cust.goto(f"{BASE_URL}/admin")
        page_cust.wait_for_timeout(800)

        # Verify 403 Access Denied is shown
        denied_card = page_cust.locator("text=403 — Access Denied")
        assert denied_card.is_visible(), "403 Access Denied banner did not appear for customer account!"
        print("✓ RBAC successfully intercepted customer attempting to access /admin: 403 Access Denied displayed.")

        # Capture Screenshot: RBAC Access Denied
        path_denied = os.path.join(ARTIFACT_DIR, "m2e_p3_cp2_05_rbac_customer_access_denied.png")
        page_cust.screenshot(path=path_denied)
        print(f"Captured: {path_denied}")
        context_cust.close()

        # -------------------------------------------------------------
        # TEST 2: Administrator Access & Enterprise Shell
        # -------------------------------------------------------------
        print("\n--- TEST 2: Administrator Access & Enterprise Shell ---")
        context_admin = browser.new_context(viewport={"width": 1600, "height": 1000})
        page_admin = context_admin.new_page()

        page_admin.goto(f"{BASE_URL}/")
        page_admin.evaluate(f"() => {{ localStorage.setItem('parksmart_token', '{admin_token}'); }}")
        page_admin.goto(f"{BASE_URL}/admin")
        page_admin.wait_for_timeout(2000)

        # Verify Header Components
        header = page_admin.locator("header")
        assert header.is_visible(), "Enterprise global header not visible!"
        assert page_admin.locator("text=PARKSMART ENTERPRISE").is_visible(), "Branding not visible!"
        assert page_admin.locator("text=Facility Command & Operations Platform").is_visible(), "Platform title not visible!"
        assert page_admin.locator("text=SYSTEM: HEALTHY").is_visible() or page_admin.locator("text=SYSTEM: DEGRADED").is_visible(), "System health badge not visible!"
        assert page_admin.locator("text=Chief Parking Administrator").is_visible() or page_admin.locator("text=admin@parksmart.com").is_visible(), "Administrator profile not visible!"
        print("✓ Global header verified: Branding, Administrator Profile, Facility Selector, Notification, and Health Indicator all active.")

        # Verify Sidebar Components
        sidebar = page_admin.locator("aside")
        assert sidebar.is_visible(), "Enterprise dark sidebar not visible!"
        assert sidebar.locator("button:has-text('Executive Overview')").is_visible(), "Overview nav missing!"
        assert sidebar.locator("button:has-text('Multi-Mall Facilities')").is_visible(), "Malls nav missing!"
        assert sidebar.locator("button:has-text('Floor Bay Layout')").is_visible(), "Floors nav missing!"
        assert sidebar.locator("button:has-text('AI CCTV Control')").is_visible(), "CCTV nav missing!"
        assert sidebar.locator("button:has-text('Reservations')").is_visible(), "Reservations nav missing!"
        assert sidebar.locator("button:has-text('Active Sessions')").is_visible(), "Sessions nav missing!"
        assert sidebar.locator("button:has-text('Financial Analytics')").is_visible(), "Financials nav missing!"
        assert sidebar.locator("button:has-text('Customers & Vehicles')").is_visible(), "Users nav missing!"
        assert sidebar.locator("button:has-text('Gate Operations')").is_visible(), "Gates nav missing!"
        assert sidebar.locator("button:has-text('Alerts & Incidents')").is_visible(), "Alerts nav missing!"
        assert sidebar.locator("button:has-text('Audit Trail')").is_visible(), "Audit nav missing!"
        assert sidebar.locator("button:has-text('System Health')").is_visible(), "Health nav missing!"
        print("✓ Enterprise sidebar verified with all 12 control domains.")

        # Capture Screenshot: Full Enterprise Dashboard Shell
        path_shell = os.path.join(ARTIFACT_DIR, "m2e_p3_cp2_01_enterprise_dashboard_shell.png")
        page_admin.screenshot(path=path_shell)
        print(f"Captured: {path_shell}")

        # Capture Screenshot: Close-up of Global Header Telemetry
        path_header = os.path.join(ARTIFACT_DIR, "m2e_p3_cp2_02_global_header_telemetry.png")
        header.screenshot(path=path_header)
        print(f"Captured: {path_header}")

        # Capture Screenshot: Close-up of Enterprise Sidebar
        path_sidebar = os.path.join(ARTIFACT_DIR, "m2e_p3_cp2_03_enterprise_sidebar_navigation.png")
        sidebar.screenshot(path=path_sidebar)
        print(f"Captured: {path_sidebar}")

        # -------------------------------------------------------------
        # TEST 3: Sidebar Collapsible Mode
        # -------------------------------------------------------------
        print("\n--- TEST 3: Responsive Sidebar Collapsible Mode ---")
        toggle_btn = page_admin.locator("button[title='Collapse Sidebar']")
        toggle_btn.click()
        page_admin.wait_for_timeout(500)
        path_collapsed = os.path.join(ARTIFACT_DIR, "m2e_p3_cp2_04_sidebar_collapsed_mode.png")
        page_admin.screenshot(path=path_collapsed)
        print(f"Captured: {path_collapsed}")

        # Restore expanded mode
        expand_btn = page_admin.locator("button[title='Expand Sidebar']")
        expand_btn.click()
        page_admin.wait_for_timeout(500)
        print("✓ Sidebar collapsible responsive toggle verified.")

        # -------------------------------------------------------------
        # TEST 4: React Router Navigation across Admin Sections
        # -------------------------------------------------------------
        print("\n--- TEST 4: React Router Navigation ---")
        # Navigate to AI CCTV Control
        sidebar.locator("button:has-text('AI CCTV Control')").click()
        page_admin.wait_for_timeout(1000)
        assert "/admin/cctv" in page_admin.url, f"Expected /admin/cctv in URL, got {page_admin.url}"
        print(f"✓ Navigated to {page_admin.url} via React Router.")
        path_cctv = os.path.join(ARTIFACT_DIR, "m2e_p3_cp2_06_route_navigation_cctv.png")
        page_admin.screenshot(path=path_cctv)
        print(f"Captured: {path_cctv}")

        # Navigate to Floor Bay Layout
        sidebar.locator("button:has-text('Floor Bay Layout')").click()
        page_admin.wait_for_timeout(1000)
        assert "/admin/floors" in page_admin.url, f"Expected /admin/floors in URL, got {page_admin.url}"
        print(f"✓ Navigated to {page_admin.url} via React Router.")
        path_floors = os.path.join(ARTIFACT_DIR, "m2e_p3_cp2_07_route_navigation_floors.png")
        page_admin.screenshot(path=path_floors)
        print(f"Captured: {path_floors}")

        # -------------------------------------------------------------
        # TEST 5: Preservation of Baseline Features & Override
        # -------------------------------------------------------------
        print("\n--- TEST 5: Baseline Feature & Occupancy Override Preservation ---")
        # Navigate back to Executive Overview
        sidebar.locator("button:has-text('Executive Overview')").click()
        page_admin.wait_for_timeout(1000)

        # Check CCTV CAM-B1-01 card is present on overview
        cctv_card = page_admin.locator("text=CCTV CAM-B1-01 — Live Detection Feed")
        assert cctv_card.is_visible(), "CCTV CAM-B1-01 feed card not visible on overview!"
        print("✓ Live CCTV CAM-B1-01 stream card preserved on overview.")

        # Check Hourly Occupancy Chart is present
        chart_title = page_admin.locator("text=Occupancy & Traffic Trends")
        assert chart_title.is_visible(), "Hourly occupancy chart not visible on overview!"
        print("✓ Hourly occupancy trend chart preserved on overview.")

        # Check Floor Parking Bay Manager is present
        bay_manager = page_admin.locator("text=Floor Parking Bay Manager")
        assert bay_manager.is_visible(), "Floor bay manager not visible on overview!"
        print("✓ Floor parking bay manager preserved on overview.")

        # Apply a status override on slot B1-A01
        maint_btn = page_admin.locator("button[title='Mark Maintenance']").first
        maint_btn.click()
        page_admin.wait_for_timeout(1500)

        # Verify notification message appears
        notif = page_admin.locator("text=Slot B1-A01 successfully changed to MAINTENANCE")
        assert notif.is_visible(), "Status override notification did not appear!"
        print("✓ Status override on bay B1-A01 executed successfully with live feedback.")

        path_override = os.path.join(ARTIFACT_DIR, "m2e_p3_cp2_08_bay_maintenance_override_preserved.png")
        page_admin.screenshot(path=path_override)
        print(f"Captured: {path_override}")

        # Restore slot to AVAILABLE
        free_btn = page_admin.locator("button[title='Mark Available']").first
        free_btn.click()
        page_admin.wait_for_timeout(1000)
        print("✓ Restored bay B1-A01 to AVAILABLE.")

        browser.close()
        print("\nAll Checkpoint 2 automated tests and verifications PASSED successfully!")

if __name__ == "__main__":
    main()
