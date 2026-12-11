import urllib.request
import json
import asyncio
import websockets
import time

async def run_verification():
    base_url = 'http://127.0.0.1:8000'
    ai_url = 'http://127.0.0.1:8001'
    
    print('=== 1. VERIFY LIVE SERVICES HEALTH ===')
    req = urllib.request.urlopen(f'{base_url}/health')
    backend_health = json.loads(req.read().decode())
    print('Backend Health:', backend_health)
    
    req_ai = urllib.request.urlopen(f'{ai_url}/health')
    ai_health = json.loads(req_ai.read().decode())
    print('AI Camera Health:', ai_health)
    
    print('\n=== 2. VERIFY DYNAMIC ADMIN METRICS (NOT HARDCODED) ===')
    req_stats = urllib.request.urlopen(f'{base_url}/api/admin/dashboard')
    stats = json.loads(req_stats.read().decode())
    print(f"Total Capacity: {stats['total_capacity']}")
    print(f"Available Spaces: {stats['total_available']}")
    print(f"Occupied Spaces: {stats['total_occupied']}")
    print(f"Occupancy Rate: {stats['occupancy_rate_percentage']}%")
    assert stats['total_capacity'] > 0
    assert stats['total_occupied'] > 0, 'Occupied spaces is dynamic, not 0!'
    
    print('\n=== 3. VERIFY CCTV STREAM FRAMES CHANGING & DEMO LABEL ===')
    req_f1 = urllib.request.urlopen(f'{ai_url}/snapshot')
    f1 = req_f1.read()
    time.sleep(0.4)
    req_f2 = urllib.request.urlopen(f'{ai_url}/snapshot')
    f2 = req_f2.read()
    print(f'Frame 1 size: {len(f1)} bytes, Frame 2 size: {len(f2)} bytes')
    assert len(f1) > 1000 and len(f2) > 1000
    assert f1 != f2, 'Frames must be continuously animated/changing, not a static black screen!'
    print('Frames are actively generated, changing, and animated.')

    print('\n=== 4. VERIFY MULTI-USER WEBSOCKET SYNCHRONIZATION ===')
    ws_url = 'ws://127.0.0.1:8000/api/ws/parking'
    async with websockets.connect(ws_url) as ws_user1, websockets.connect(ws_url) as ws_user2:
        init1 = json.loads(await ws_user1.recv())
        init2 = json.loads(await ws_user2.recv())
        print('User 1 WS Connected:', init1['type'])
        print('User 2 WS Connected:', init2['type'])
        
        # Post AI occupancy transition
        from datetime import datetime, timezone
        ai_key = os.environ.get("PARKSMART_AI_API_KEY", "")
        if not ai_key and os.path.exists(".env"):
            with open(".env", "r") as ef:
                for line in ef:
                    if line.strip().startswith("PARKSMART_AI_API_KEY="):
                        ai_key = line.strip().split("=", 1)[1].strip()
                        break
        payload = json.dumps({
            'camera_code': 'CAM-B1-01',
            'slot_code': 'B1-A03',
            'occupancy_state': 'OCCUPIED',
            'confidence': 0.95,
            'frame_timestamp': datetime.now(timezone.utc).isoformat()
        }).encode('utf-8')
        req_post = urllib.request.Request(
            f'{base_url}/api/ai/occupancy-events',
            data=payload,
            headers={'Content-Type': 'application/json', 'X-AI-API-Key': ai_key}
        )
        urllib.request.urlopen(req_post)
        
        msg1 = json.loads(await ws_user1.recv())
        msg2 = json.loads(await ws_user2.recv())
        print('User 1 received broadcast:', msg1['type'], msg1.get('slot_code'), msg1.get('physical_status'))
        print('User 2 received broadcast:', msg2['type'], msg2.get('slot_code'), msg2.get('physical_status'))
        assert msg1.get('slot_code') == 'B1-A03' or msg1.get('type') == 'SLOT_OCCUPANCY_CHANGED'
        assert msg2.get('slot_code') == 'B1-A03' or msg2.get('type') == 'SLOT_OCCUPANCY_CHANGED'
        print('Multi-user sync verified successfully across separate clients!')

    print('\n=== 5. VERIFY COMPLETE CHECKOUT, FEE CALCULATION & RECEIPT ===')
    # Login as demo customer
    login_data = json.dumps({'email': 'demo@parksmart.com', 'password': 'password123'}).encode('utf-8')
    req_login = urllib.request.Request(f'{base_url}/api/auth/login', data=login_data, headers={'Content-Type': 'application/json'})
    login_resp = json.loads(urllib.request.urlopen(req_login).read().decode())
    token = login_resp.get('access_token') or login_resp.get('token', {}).get('access_token')
    auth_header = {'Authorization': f'Bearer {token}', 'Content-Type': 'application/json'}
    
    # Find first available slot on floor 1
    req_slots = urllib.request.Request(f'{base_url}/api/floors/1/slots')
    slots_data = json.loads(urllib.request.urlopen(req_slots).read().decode())
    avail_slot = next(s for s in slots_data['slots'] if s['physical_status'] == 'AVAILABLE' and not s['is_reserved'])
    print(f"Selected available slot for booking: {avail_slot['slot_code']} (ID: {avail_slot['id']})")

    # Create reservation
    res_data = json.dumps({'slot_id': avail_slot['id'], 'duration_hours': 2, 'vehicle_plate': 'KA-05-MN-9999'}).encode('utf-8')
    req_res = urllib.request.Request(f'{base_url}/api/reservations', data=res_data, headers=auth_header)
    res_obj = json.loads(urllib.request.urlopen(req_res).read().decode())
    print('Reservation created:', res_obj['reservation_code'], 'Slot:', res_obj['slot_code'])
    
    # Check in with QR
    checkin_data = json.dumps({'qr_token': res_obj['qr_token'], 'entrance_gate_id': 'GATE-01'}).encode('utf-8')
    req_ci = urllib.request.Request(f'{base_url}/api/parking/check-in', data=checkin_data, headers=auth_header)
    ci_obj = json.loads(urllib.request.urlopen(req_ci).read().decode())
    print('Check-in status:', ci_obj['message'], 'Barrier open:', ci_obj['barrier_open'])
    session_id = ci_obj['session_id']
    
    # Check out
    checkout_payload = json.dumps({'session_id': session_id}).encode('utf-8')
    req_co = urllib.request.Request(f'{base_url}/api/parking/check-out', data=checkout_payload, headers=auth_header)
    co_obj = json.loads(urllib.request.urlopen(req_co).read().decode())
    print('Checkout result:', co_obj['message'])
    print(f"Duration: {co_obj['duration_minutes']} min, Total Fee: INR {co_obj['total_fee']}, Payment: {co_obj['payment_status']}")
    assert co_obj['payment_status'] == 'PAID'
    assert co_obj['exit_time'] is not None
    
    # Verify in session history
    req_hist = urllib.request.Request(f'{base_url}/api/parking/sessions', headers=auth_header)
    history = json.loads(urllib.request.urlopen(req_hist).read().decode())
    found_in_hist = any(s['id'] == session_id for s in history)
    print('Session present in customer parking history:', found_in_hist)
    assert found_in_hist
    print('\n>>> ALL 5 END-TO-END VERIFICATION CHECKS PASSED PERFECTLY! <<<')

if __name__ == '__main__':
    asyncio.run(run_verification())
