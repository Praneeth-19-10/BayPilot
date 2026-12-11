"""
ParkSmart — Strict Role Authorization & Security Test
Validates:
1. Unauthenticated requests receive HTTP 401 Unauthorized.
2. Authenticated Customer requests to ANY admin endpoint receive HTTP 403 Forbidden.
3. Authenticated Admin requests to admin endpoints succeed with HTTP 200 OK.
"""

import json
import urllib.request
import urllib.error

BASE_URL = "http://127.0.0.1:8000"

def request_endpoint(method: str, path: str, token: str = None, data: dict = None):
    url = f"{BASE_URL}{path}"
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    body = json.dumps(data).encode("utf-8") if data else None
    req = urllib.request.Request(url, data=body, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req) as resp:
            return json.loads(resp.read().decode("utf-8")), resp.status
    except urllib.error.HTTPError as e:
        err_body = e.read().decode("utf-8")
        try:
            parsed = json.loads(err_body)
        except Exception:
            parsed = {"detail": err_body}
        return parsed, e.code

def run_role_auth_test():
    print("=" * 70)
    print(" PARKSMART — STRICT ADMIN / CUSTOMER ROLE AUTHORIZATION TEST")
    print("=" * 70)

    # 1. Login Customer
    cust_resp, code = request_endpoint("POST", "/api/auth/login", data={"email": "demo@parksmart.com", "password": "password123"})
    assert code == 200
    cust_token = cust_resp.get("access_token") or cust_resp.get("token", {}).get("access_token")
    print(f"[Auth] Logged in as Customer: {cust_resp['user']['email']} (Role: {cust_resp['user']['role']})")

    # 2. Login Admin
    admin_resp, code = request_endpoint("POST", "/api/auth/login", data={"email": "admin@parksmart.com", "password": "admin123"})
    assert code == 200
    admin_token = admin_resp.get("access_token") or admin_resp.get("token", {}).get("access_token")
    print(f"[Auth] Logged in as Administrator: {admin_resp['user']['email']} (Role: {admin_resp['user']['role']})")

    # 3. Test Unauthenticated Requests -> Must be 401
    print("\n--- Testing Unauthenticated Access (Must return 401) ---")
    admin_paths = [
        ("GET", "/api/admin/dashboard"),
        ("GET", "/api/admin/analytics"),
        ("GET", "/api/admin/reservations"),
        ("GET", "/api/admin/audit-logs"),
        ("GET", "/api/admin/users"),
        ("GET", "/api/cameras"),
        ("PUT", "/api/admin/slots/1/status?status_in=AVAILABLE")
    ]
    for method, path in admin_paths:
        res, status_code = request_endpoint(method, path, token=None)
        print(f" -> [No Token] {method} {path} => HTTP {status_code} (detail: '{res.get('detail')}')")
        assert status_code == 401, f"Expected 401, got {status_code}"

    # 4. Test Customer Requests to Admin Endpoints -> Must be 403 Forbidden
    print("\n--- Testing Customer Access to Admin Endpoints (Must return 403) ---")
    for method, path in admin_paths:
        res, status_code = request_endpoint(method, path, token=cust_token)
        print(f" -> [Customer Token] {method} {path} => HTTP {status_code} (detail: '{res.get('detail')}')")
        assert status_code == 403, f"Expected 403 Forbidden for customer, got {status_code}"

    # 5. Test Admin Requests to Admin Endpoints -> Must be 200 OK
    print("\n--- Testing Administrator Access to Admin Endpoints (Must return 200) ---")
    for method, path in admin_paths:
        res, status_code = request_endpoint(method, path, token=admin_token)
        print(f" -> [Admin Token] {method} {path} => HTTP {status_code}")
        assert status_code == 200, f"Expected 200 for admin, got {status_code}: {res}"

    print("\n" + "=" * 70)
    print(" >>> ALL STRICT ROLE AUTHORIZATION CHECKS PASSED PERFECTLY! <<<")
    print("=" * 70)

if __name__ == "__main__":
    run_role_auth_test()
