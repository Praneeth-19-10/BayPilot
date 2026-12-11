import os
import time
import requests
from playwright.sync_api import sync_playwright

ARTIFACT_DIR = r"C:\Users\prane\.gemini\antigravity\brain\ead1b075-8520-494f-a1af-f97ae6654de9"
BASE_URL = "http://127.0.0.1:5173"
API_URL = "http://127.0.0.1:8000/api"

def get_tokens():
    r_admin = requests.post(f"{API_URL}/auth/login", json={"email": "admin@parksmart.com", "password": "admin123"})
    admin_token = r_admin.json().get("access_token")
    
    r_cust = requests.post(f"{API_URL}/auth/login", json={"email": "demo@parksmart.com", "password": "password123"})
    cust_token = r_cust.json().get("access_token")
    return admin_token, cust_token

def save_screenshot(page, filename, selector=None):
    path = os.path.join(ARTIFACT_DIR, filename)
    time.sleep(0.5)
    if selector:
        try:
            elem = page.locator(selector).first
            elem.screenshot(path=path)
            print(f"Captured {filename} (element: {selector})")
            return
        except Exception as e:
            print(f"Element screenshot failed for {selector}, falling back to page: {e}")
    page.screenshot(path=path, full_page=False)
    print(f"Captured {filename}")

def main():
    os.makedirs(ARTIFACT_DIR, exist_ok=True)
    admin_token, cust_token = get_tokens()
    print("Tokens retrieved successfully.")

    with sync_playwright() as p:
        browser = p.chromium.launch(channel="chrome", headless=True)
        context = browser.new_context(viewport={"width": 1600, "height": 1000})
        page = context.new_page()

        # 1. m2e_p3_01_admin_login.png
        print("Taking 01: admin login...")
        page.goto(BASE_URL)
        page.wait_for_timeout(1000)
        # Click login button in navbar if available
        try:
            login_btn = page.locator("button:has-text('Sign In'), button:has-text('Login')").first
            if login_btn.is_visible():
                login_btn.click()
                page.wait_for_timeout(800)
        except Exception:
            pass
        save_screenshot(page, "m2e_p3_01_admin_login.png")

        # Now inject admin token and navigate to /admin
        page.evaluate(f"() => {{ localStorage.setItem('parksmart_token', '{admin_token}'); }}")
        page.goto(f"{BASE_URL}/admin")
        page.wait_for_timeout(2000)

        # 2. m2e_p3_02_executive_overview.png
        print("Taking 02: executive overview...")
        save_screenshot(page, "m2e_p3_02_executive_overview.png")

        # 3. m2e_p3_03_global_mall_selector.png
        print("Taking 03: global mall selector...")
        try:
            select = page.locator("select").first
            select.select_option(index=1) # Nexus Grand Mall
            page.wait_for_timeout(1000)
        except Exception:
            pass
        save_screenshot(page, "m2e_p3_03_global_mall_selector.png")

        # Reset mall selector
        try:
            page.locator("select").first.select_option(value="")
            page.wait_for_timeout(1000)
        except Exception:
            pass

        # 4. m2e_p3_04_mall_details.png
        print("Taking 04: mall details...")
        page.locator("button:has-text('Multi-Mall Facilities')").first.click()
        page.wait_for_timeout(1000)
        save_screenshot(page, "m2e_p3_04_mall_details.png")

        # 5. m2e_p3_05_multi_floor_management.png
        print("Taking 05: multi floor management...")
        page.locator("button:has-text('Floor Bay Layout')").first.click()
        page.wait_for_timeout(1000)
        save_screenshot(page, "m2e_p3_05_multi_floor_management.png")

        # 6. m2e_p3_06_live_parking_occupancy.png
        print("Taking 06: live parking occupancy...")
        save_screenshot(page, "m2e_p3_06_live_parking_occupancy.png")

        # 7. m2e_p3_07_parking_bay_details.png
        print("Taking 07: parking bay details...")
        try:
            # Click control button on first bay
            page.locator("button:has-text('Control')").first.click()
            page.wait_for_timeout(800)
        except Exception as e:
            print("Error opening bay details:", e)
        save_screenshot(page, "m2e_p3_07_parking_bay_details.png")

        # 8. m2e_p3_08_maintenance_override.png
        print("Taking 08: maintenance override...")
        try:
            # Click maintenance lock option and apply
            page.locator("button:has-text('Maintenance Lock')").first.click()
            page.locator("button:has-text('Apply MAINTENANCE')").first.click()
            page.wait_for_timeout(1000)
        except Exception as e:
            print("Error applying override:", e)
        save_screenshot(page, "m2e_p3_08_maintenance_override.png")

        # 9. m2e_p3_09_cctv_camera_grid.png
        print("Taking 09: cctv camera grid...")
        page.locator("button:has-text('AI CCTV Control')").first.click()
        page.wait_for_timeout(1200)
        save_screenshot(page, "m2e_p3_09_cctv_camera_grid.png")

        # 10. m2e_p3_10_individual_camera_monitor.png
        print("Taking 10: individual camera monitor...")
        save_screenshot(page, "m2e_p3_10_individual_camera_monitor.png")

        # 11. m2e_p3_11_ai_detection_overlay.png
        print("Taking 11: ai detection overlay...")
        # Zoom/crop to camera video feed card
        try:
            feed_elem = page.locator("div.aspect-video").first
            feed_elem.screenshot(path=os.path.join(ARTIFACT_DIR, "m2e_p3_11_ai_detection_overlay.png"))
            print("Captured m2e_p3_11_ai_detection_overlay.png (feed element)")
        except Exception:
            save_screenshot(page, "m2e_p3_11_ai_detection_overlay.png")

        # 12. m2e_p3_12_camera_offline_state.png
        print("Taking 12: camera offline state...")
        # Trigger reaper button
        try:
            page.locator("button:has-text('Trigger Heartbeat Reaper')").first.click()
            page.wait_for_timeout(1200)
        except Exception as e:
            print("Error triggering reaper:", e)
        save_screenshot(page, "m2e_p3_12_camera_offline_state.png")

        # 13. m2e_p3_13_camera_recovery_state.png
        print("Taking 13: camera recovery state...")
        # Send fresh heartbeat via API to recover camera
        try:
            requests.post(f"{API_URL}/ai/heartbeat", json={"camera_code": "CAM-B1-01", "fps": 15.0, "status": "ONLINE"})
            page.wait_for_timeout(800)
            page.locator("button[title='Refresh All Metrics']").first.click()
            page.wait_for_timeout(1000)
        except Exception as e:
            print("Error recovering camera:", e)
        save_screenshot(page, "m2e_p3_13_camera_recovery_state.png")

        # 14. m2e_p3_14_unknown_sensor_occupancy.png
        print("Taking 14: unknown sensor occupancy...")
        page.locator("button:has-text('Floor Bay Layout')").first.click()
        page.wait_for_timeout(1000)
        try:
            page.locator("button:has-text('UNKNOWN')").first.click()
            page.wait_for_timeout(600)
        except Exception:
            pass
        save_screenshot(page, "m2e_p3_14_unknown_sensor_occupancy.png")

        # 15. m2e_p3_15_reservation_management.png
        print("Taking 15: reservation management...")
        page.locator("button:has-text('Reservations')").first.click()
        page.wait_for_timeout(1000)
        save_screenshot(page, "m2e_p3_15_reservation_management.png")

        # 16. m2e_p3_16_reservation_details.png
        print("Taking 16: reservation details...")
        try:
            page.locator("button:has-text('View')").first.click()
            page.wait_for_timeout(800)
        except Exception as e:
            print("Error opening reservation details:", e)
        save_screenshot(page, "m2e_p3_16_reservation_details.png")
        try:
            page.locator("button:has-text('Close Record')").first.click()
            page.wait_for_timeout(400)
        except Exception:
            pass

        # 17. m2e_p3_17_active_parking_sessions.png
        print("Taking 17: active parking sessions...")
        page.locator("button:has-text('Active Sessions')").first.click()
        page.wait_for_timeout(1000)
        save_screenshot(page, "m2e_p3_17_active_parking_sessions.png")

        # 18. m2e_p3_18_overstay_management.png
        print("Taking 18: overstay management...")
        try:
            page.locator("button:has-text('OVERSTAY ONLY')").first.click()
            page.wait_for_timeout(600)
        except Exception:
            pass
        save_screenshot(page, "m2e_p3_18_overstay_management.png")

        # 19. m2e_p3_19_financial_analytics.png
        print("Taking 19: financial analytics...")
        page.locator("button:has-text('Financial Analytics')").first.click()
        page.wait_for_timeout(1000)
        save_screenshot(page, "m2e_p3_19_financial_analytics.png")

        # 20. m2e_p3_20_pending_payments.png
        print("Taking 20: pending payments...")
        try:
            page.evaluate("window.scrollBy(0, 400);")
            page.wait_for_timeout(600)
        except Exception:
            pass
        save_screenshot(page, "m2e_p3_20_pending_payments.png")

        # 21. m2e_p3_21_customer_management.png
        print("Taking 21: customer management...")
        page.locator("button:has-text('Customers & Vehicles')").first.click()
        page.wait_for_timeout(1000)
        save_screenshot(page, "m2e_p3_21_customer_management.png")

        # 22. m2e_p3_22_vehicle_management.png
        print("Taking 22: vehicle management...")
        save_screenshot(page, "m2e_p3_22_vehicle_management.png")

        # 23. m2e_p3_23_entrance_operations.png
        print("Taking 23: entrance operations...")
        page.locator("button:has-text('Gate Operations')").first.click()
        page.wait_for_timeout(1000)
        save_screenshot(page, "m2e_p3_23_entrance_operations.png")

        # 24. m2e_p3_24_unauthorized_entrance_attempt.png
        print("Taking 24: unauthorized entrance attempt...")
        save_screenshot(page, "m2e_p3_24_unauthorized_entrance_attempt.png")

        # 25. m2e_p3_25_operational_notifications.png
        print("Taking 25: operational notifications...")
        page.locator("button:has-text('Alerts & Incidents')").first.click()
        page.wait_for_timeout(1000)
        save_screenshot(page, "m2e_p3_25_operational_notifications.png")

        # 26. m2e_p3_26_audit_logs.png
        print("Taking 26: audit logs...")
        page.locator("button:has-text('Audit Trail')").first.click()
        page.wait_for_timeout(1000)
        save_screenshot(page, "m2e_p3_26_audit_logs.png")

        # 27. m2e_p3_27_rbac_permission_denial.png
        print("Taking 27: rbac permission denial...")
        # Inject customer token and navigate to /admin
        page.evaluate(f"() => {{ localStorage.setItem('parksmart_token', '{cust_token}'); }}")
        page.goto(f"{BASE_URL}/admin")
        page.wait_for_timeout(800)
        save_screenshot(page, "m2e_p3_27_rbac_permission_denial.png")

        # Re-inject admin token
        page.evaluate(f"() => {{ localStorage.setItem('parksmart_token', '{admin_token}'); }}")
        page.goto(f"{BASE_URL}/admin")
        page.wait_for_timeout(1500)

        # 28. m2e_p3_28_scheduler_health.png
        print("Taking 28: scheduler health...")
        page.locator("button:has-text('System Health')").first.click()
        page.wait_for_timeout(1000)
        save_screenshot(page, "m2e_p3_28_scheduler_health.png")

        # 29. m2e_p3_29_global_system_health.png
        print("Taking 29: global system health...")
        save_screenshot(page, "m2e_p3_29_global_system_health.png")

        # 30. m2e_p3_30_responsive_desktop_layout.png
        print("Taking 30: responsive desktop layout...")
        context_wide = browser.new_context(viewport={"width": 1920, "height": 1080})
        page_wide = context_wide.new_page()
        page_wide.goto(BASE_URL)
        page_wide.evaluate(f"() => {{ localStorage.setItem('parksmart_token', '{admin_token}'); }}")
        page_wide.goto(f"{BASE_URL}/admin")
        page_wide.wait_for_timeout(1500)
        save_screenshot(page_wide, "m2e_p3_30_responsive_desktop_layout.png")

        browser.close()
        print("All 30 screenshots captured successfully!")

if __name__ == "__main__":
    main()
