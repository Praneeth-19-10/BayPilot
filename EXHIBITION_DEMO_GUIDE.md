# BayPilot Exhibition Demonstration Runbook

**Target Hardware:** OnePlus 12R (`CPH2585`, Android 16 / SDK 36) + Laptop Backend over USB/ADB  
**App Package:** `com.parksmart.app` (Debug APK USB profile: `android/app/build/outputs/apk/debug/app-debug.apk`)  
**APK Checksum (SHA-256):** `4650C533D23944CF8C1E6AB4F8F6D27AC83965A37FE1EAB0C7F6CFCD6C3B6A81` (`23,069,523` bytes)  
**Design System:** App-wide architectural platinum-slate (`#EAEEF3` canvas, `#FFFFFF` elevated cards, `#0B0F19` obsidian CTAs & ink, `#D6DEE7` hairline borders) with `#0F141E` reserved dark BayMap/Video framing and strict semantic bay colors (`Available`, `Occupied`, `Pending`, `Reserved`, `Unknown`, `Maintenance`).

---

## 1. Pre-Exhibition Hardware & USB Setup (2 Minutes)

1. Connect the **OnePlus 12R** to the laptop via USB-C cable (`File Transfer` / `MTP` mode).
2. Confirm USB Debugging is enabled on the phone (`Settings -> Developer options -> USB debugging`).
3. Verify connection from PowerShell in `C:\Users\prane\Downloads\Parksmart`:
   ```powershell
   adb devices -l
   ```
   Expected status: `<serial> device ... model:CPH2585` (not `unauthorized` or `offline`).
4. Start the isolated exhibition backend and ADB tunnel with **one command**:
   ```powershell
   .\scripts\start_exhibition_demo.cmd -ResetDemoDb
   ```
   What this script automatically does:
   - Clones `parksmart.db` into `%TEMP%\baypilot_exhibition_runtime\exhibition_demo.db` (leaves production `parksmart.db` untouched) and adds annex floor `L4`.
   - Configures `adb reverse tcp:8000 tcp:8000` so the Android app connects cleanly to `http://127.0.0.1:8000`.
   - Stages `gemini_car_entry_parking.mp4` and `WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4` in `/sdcard/Download/baypilot_demo/` and triggers Android MediaStore indexing.
   - Launches FastAPI (`uvicorn backend.app.main:app --host 127.0.0.1 --port 8000`) with YOLOv8n + ByteTrack enabled and Razorpay / RTSP / overstay monitor disabled.

5. Launch **BayPilot** on the phone.

---

## 2. Repeatable Exhibition Demo Script (~5 Minutes)

### Part A — Admin Manual 4-Corner Bay Mapping (`L4`, Authoritative Geometry)
1. On the Sign In screen, tap **`Admin (Ops)`** -> **`Authorize Driver`**.
2. In **`Dashboard`**, choose Facility **`Nexus Grand Mall`** and Floor **`L4 · Level 4 (AI Mapped Annex)`**.
3. Tap **`Select Parking Video from Device`** -> select **`gemini_car_entry_parking.mp4`**.
4. Tap **`Upload Video & Map Bays Manually`**:
   - The app uploads the video directly and opens **`Map Bays`** with **Draw 4-Corner** active at `0.0s` (or scrub Frame Selector & tap **`Load Frame`** to pick any unobstructed frame).
   - Tap 4 corners per parking stall (`L4-01`, `L4-02`, `L4-03`, `L4-04`); test **`Undo` / `Redo`**, **`Rotate -15°/+15°`**, live duplicate/overlap validation, and change Bay ID, Type (`Std` / `EV` / `ADA`), and Initial Status (`UNKN` / `AVAIL` / `MAINT`).
5. Tap **`Submit Mapping & Open Video + BayMap Monitor ->`**:
   - Saves authoritative versioned geometry (`mapping_version`) and automatically opens the **Monitor** tab and starts YOLOv8n + ByteTrack analysis.

### Part B — Synchronized Video + Live BayMap Monitor (`Monitor` Tab)
1. Show both synchronized panels on a single screen (**top/bottom** in portrait with draggable split divider, or **side-by-side** when rotated to landscape):
   - Scrub (`+1s` / slider) to **`~4.0s`** (vehicle moving in driving aisle): Video displays **`T-1 · car 91% [MOVE]`**; synchronized BayMap keeps all 4 bays **GREEN (`AVAILABLE`)** with zero aisle false positives.
   - Scrub to **`~9.0s`** (vehicle parked inside stall `12`/`13`): Video switches box green **`T-1 · car 91% -> A04 [PARK]`** while synchronized BayMap simultaneously turns that bay **RED (`OCCUPIED`)** with overhead **vehicle silhouette + `T-1` badge**.
   - Scrub backward (**`-1s` back to `4.0s`**) or tap **`Restart`**: both Video and BayMap reconstruct deterministically back to `AVAILABLE` without stale occupied state.
   - Optional showcase on `B3`: upload `WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4` via **`Optional: Upload & AI Auto-Discover Bays`** to demonstrate dense multi-vehicle tracking (`T-1..T-N`) isolated from live customer inventory.

### Part C — Explicit Publication & Live Inventory Sync (`L4`)
1. From **`Monitor`**, tap **`Publish Layout ->`** -> **`2. Approve`** -> **`3. Publish Live`**.
2. Switch to **`Floor & Cams`** -> select **`L4`** -> verify/set customer demo states (`L4-01` -> **`AVAIL`**, `L4-02` -> **`OCCUP`**, `L4-03` -> **`MAINT`**, `L4-04` -> **`UNKN`**).

### Part D — Customer Live Map, Booking & Double-Booking Prevention
1. Tap **Sign Out** -> tap **`Demo (Rahul)`** -> **`Authorize Driver`**.
2. Open **`Nexus Grand Mall`** -> tap **`L4 · 1 free`** -> **`Choose parking`**.
3. Tap `UNKNOWN` (`L4-06`), `OCCUPIED` (`L4-05`), and `MAINTENANCE` (`L4-07`) -> show that selection is blocked with a clear warning banner.
4. Tap green **`L4-04`**, pick **`2 hrs`**, tap **`Continue`** -> **`Confirm booking`** -> show confirmed hold code (`RES-...`).
5. Tap **`Go to My Bookings`** -> **`Holds`** to show the live reservation.
6. Sign Out (`Profile -> Sign Out`) -> sign in as **`Customer 2 (Priya)`** -> **`Nexus Grand Mall -> L4 -> Choose parking`**:
   - `L4-04` is now amber **`Reserved`**; tapping it blocks duplicate booking cleanly (enforced server-side with `HTTP 409 Conflict`).

---

## 3. Known Limitations & Recovery Tips
- **Offline Simulation Scope:** Live RTSP CCTV ingest, Razorpay real-money payments, and physical barrier actuators are intentionally disabled (`ENABLE_BACKGROUND_OVERSTAY_MONITOR=false`).
- **Unseen Diagonal Perspectives:** `gemini_car_entry_parking.mp4` shows an oblique aisle shot where auto-discovery detects sparse/edge lines only; Admin `+ Add Bay` manual mapping handles this cleanly in under 60 seconds.
- **If USB Disconnects Mid-Demo:** Reconnect USB and run `adb reverse tcp:8000 tcp:8000` (backend keeps running cleanly).
- **Quick Reset Between Booth Visitors:** Stop uvicorn (`Ctrl+C`) and re-run `.\scripts\start_exhibition_demo.cmd -ResetDemoDb`.
