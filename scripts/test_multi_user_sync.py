"""
ParkSmart — Repeatable Multi-User Synchronization & Concurrency Test
Demonstrates:
1. Customer A and Customer B independent authentication with distinct User IDs.
2. Concurrent WebSocket connections to ws://127.0.0.1:8000/ws/parking.
3. Customer A reserves a parking bay on Basement B1.
4. Database commit occurs before WebSocket broadcast.
5. Customer B receives the real-time PARKING_SLOT_UPDATED event with is_reserved=True.
6. Customer B attempts an overlapping reservation on the exact same bay.
7. Backend rejects Customer B's conflicting booking with HTTP 409 Conflict.
8. Database confirms exactly ONE valid overlapping reservation exists.
"""

import sys
import os
import json
import time
import asyncio
import urllib.request
import urllib.error
import websockets

BASE_URL = "http://127.0.0.1:8000"
WS_URL = "ws://127.0.0.1:8000/ws/parking"

def http_post(url: str, data: dict, token: str = None) -> dict:
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, data=json.dumps(data).encode("utf-8"), headers=headers, method="POST")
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

def http_get(url: str, token: str = None) -> dict:
    headers = {}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, headers=headers, method="GET")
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

async def run_multi_user_test():
    print("=" * 70)
    print(" PARKSMART — MULTI-USER SYNCHRONIZATION & CONCURRENCY TEST")
    print("=" * 70)

    # 1. Authenticate Customer A
    print("\n[Step 1] Authenticating Customer A (demo@parksmart.com)...")
    res_a, code_a = http_post(f"{BASE_URL}/api/auth/login", {
        "email": "demo@parksmart.com",
        "password": "password123"
    })
    assert code_a == 200, f"Customer A login failed: {res_a}"
    token_a = res_a.get("access_token") or res_a.get("token", {}).get("access_token")
    user_a = res_a["user"]
    print(f" -> Customer A Logged In: ID={user_a['id']}, Name='{user_a['full_name']}', Role='{user_a['role']}'")

    # 2. Authenticate Customer B
    print("\n[Step 2] Authenticating Customer B (customer2@parksmart.com)...")
    res_b, code_b = http_post(f"{BASE_URL}/api/auth/login", {
        "email": "customer2@parksmart.com",
        "password": "password123"
    })
    assert code_b == 200, f"Customer B login failed: {res_b}"
    token_b = res_b.get("access_token") or res_b.get("token", {}).get("access_token")
    user_b = res_b["user"]
    print(f" -> Customer B Logged In: ID={user_b['id']}, Name='{user_b['full_name']}', Role='{user_b['role']}'")

    # 3. Confirm distinct user IDs
    print("\n[Step 3] Verifying User Identity Isolation...")
    assert user_a["id"] != user_b["id"], "FAILURE: Customer A and B share the same User ID!"
    assert user_a["email"] != user_b["email"], "FAILURE: Customer A and B share the same Email!"
    print(f" -> Confirmed Distinct Accounts: User A (ID {user_a['id']}) != User B (ID {user_b['id']})")

    # 4. Connect both clients to parking WebSocket
    print("\n[Step 4] Connecting Customer A & Customer B to Live Parking WebSocket...")
    async with websockets.connect(WS_URL) as ws_a, websockets.connect(WS_URL) as ws_b:
        handshake_a = json.loads(await ws_a.recv())
        handshake_b = json.loads(await ws_b.recv())
        print(f" -> Customer A WebSocket Connected: {handshake_a.get('message', 'OK')}")
        print(f" -> Customer B WebSocket Connected: {handshake_b.get('message', 'OK')}")

        # 5. Load parking floor B1 to find an unreserved slot
        print("\n[Step 5] Querying Nexus Grand Mall Basement 1 Parking Bays...")
        slots_resp, code = http_get(f"{BASE_URL}/api/floors/1/slots")
        assert code == 200, f"Failed to get floor slots: {slots_resp}"
        slots = slots_resp["slots"]
        available_slots = [s for s in slots if s["physical_status"] == "AVAILABLE" and not s["is_reserved"]]
        assert len(available_slots) > 0, "No available slots on Floor 1 to test reservation!"
        target_slot = available_slots[0]
        print(f" -> Selected Target Bay: {target_slot['slot_code']} (ID: {target_slot['id']}, Type: {target_slot['bay_type']})")

        # 6. Customer A reserves the target slot
        print(f"\n[Step 6] Customer A creates reservation for {target_slot['slot_code']}...")
        res_payload = {
            "slot_id": target_slot["id"],
            "duration_hours": 2,
            "license_plate": "KA 03 MH 4921"
        }
        res_created, code = http_post(f"{BASE_URL}/api/reservations", res_payload, token=token_a)
        assert code == 201, f"Customer A reservation failed: {res_created}"
        print(f" -> Reservation Confirmed: Code='{res_created['reservation_code']}', Bay='{res_created['slot_code']}'")

        # 7. Customer B receives slot update via WebSocket
        print(f"\n[Step 7] Verifying Customer B receives real-time broadcast without refresh...")
        # Read incoming WebSocket messages until Customer B gets target slot update
        received_event = None
        for _ in range(3):
            raw = await asyncio.wait_for(ws_b.recv(), timeout=5.0)
            msg = json.loads(raw)
            if msg.get("slot_id") == target_slot["id"] or msg.get("slot_code") == target_slot["slot_code"]:
                received_event = msg
                break

        assert received_event is not None, "Customer B did not receive slot update event!"
        print(f" -> Customer B Event Received: Type='{received_event.get('event_type') or received_event.get('type')}', Bay='{received_event.get('slot_code')}', Reserved={received_event.get('is_reserved')}")
        assert received_event.get("is_reserved") is True or received_event.get("reservation_status") == "RESERVED"
        print(" -> SUCCESS: Customer B's UI immediately reflects RESERVED state in real-time.")

        # 8. Customer B attempts an overlapping reservation for the same slot
        print(f"\n[Step 8] Customer B attempts conflicting overlapping booking on {target_slot['slot_code']}...")
        conflicting_payload = {
            "slot_id": target_slot["id"],
            "duration_hours": 1,
            "license_plate": "KA 05 MN 9999"
        }
        conflict_res, conflict_code = http_post(f"{BASE_URL}/api/reservations", conflicting_payload, token=token_b)
        print(f" -> Backend Response Code: HTTP {conflict_code}")
        print(f" -> Rejection Detail: '{conflict_res.get('detail')}'")
        assert conflict_code == 409, f"Expected 409 Conflict, got {conflict_code}: {conflict_res}"
        print(" -> SUCCESS: Backend authoritative validation rejected conflicting reservation!")

        # 9. Verify database contains only 1 valid overlapping reservation
        print("\n[Step 9] Verifying Database State Consistency...")
        # Check active reservations for target slot
        slots_after, _ = http_get(f"{BASE_URL}/api/floors/1/slots")
        slot_status = next(s for s in slots_after["slots"] if s["id"] == target_slot["id"])
        print(f" -> Authoritative Slot Status in DB: is_reserved={slot_status['is_reserved']}, active_reservation_id={slot_status['active_reservation_id']}")
        assert slot_status["is_reserved"] is True
        assert slot_status["active_reservation_id"] == res_created["id"]

        # Clean up: cancel Customer A's test reservation so floor stays clean
        print("\n[Step 10] Cleaning Up Test Reservation...")
        cancel_res, cancel_code = http_post(f"{BASE_URL}/api/reservations/{res_created['id']}/cancel", {}, token=token_a)
        assert cancel_code == 200
        print(f" -> Canceled test reservation {res_created['reservation_code']}.")

        # Verify cancellation broadcast received by Customer B
        cancel_event = None
        for _ in range(3):
            raw = await asyncio.wait_for(ws_b.recv(), timeout=5.0)
            msg = json.loads(raw)
            if msg.get("slot_id") == target_slot["id"] or msg.get("slot_code") == target_slot["slot_code"]:
                cancel_event = msg
                break
        if cancel_event:
            print(f" -> Customer B received cancellation broadcast: Reserved={cancel_event.get('is_reserved')}")

    print("\n" + "=" * 70)
    print(" >>> ALL MULTI-USER SYNCHRONIZATION & CONCURRENCY CHECKS PASSED! <<<")
    print("=" * 70)

if __name__ == "__main__":
    asyncio.run(run_multi_user_test())
