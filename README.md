# BayPilot — AI-Powered Smart Parking & Facility Management System

> **Codebase Name:** `ParkSmart` | **Mobile & Customer Brand:** **BayPilot**  
> An integrated multi-tier smart parking platform combining **Native Android (Kotlin + Jetpack Compose)**, a **React 19 Web Admin Console**, a **FastAPI Python Backend**, a **15-table SQLAlchemy / SQLite Database**, and an **AI Computer Vision Pipeline (YOLOv8n + Custom ByteTrack + Polygon Ground-Contact Matching)**.

---

## 1. Project Introduction & Problem Statement

Drivers in multi-floor shopping malls, university campuses, and commercial complexes waste substantial fuel and time searching for vacant bays because traditional counters show only total lot counts rather than exact slot availability. Meanwhile, retrofitting every single bay with ultrasonic or ground-loop hardware sensors is expensive, and naive CCTV detection scripts often trigger false "occupied" alerts whenever cars pass through driving aisles.

**BayPilot** solves this using existing camera views and software-authoritative workflows:
- Admins manually draw exact 4-corner quadrilateral parking bays over any video frame (**New Map**) or auto-detect clear painted bays (**CV Space Discovery**) in an isolated draft workspace.
- Computer vision detects road vehicles (`YOLOv8n`), maintains persistent vehicle tracking IDs across frames (`ByteTrack`), checks lower-chassis ground-contact footprints inside mapped bay polygons, and requires temporal confirmation so passing aisle traffic never falsely occupies a bay.
- Drivers view exact geometry-preserved bay maps on Android, reserve open bays with strict database write-lock double-booking prevention (`HTTP 409`), and complete check-in/out sessions with monotonic duration timing and fair grace-period overstay calculations.

---

## 2. Core Features

- **Manual Multi-Bay Mapping (`New Map`)**: Draw unlimited (`N × 4-corner`) quadrilateral bays directly over a selected video frame with Undo/Redo, zoom, corner editing, Bay ID assignment, and Standard/EV/Accessible typing (`AdminNewMapWorkspace.kt`).
- **CV Space Discovery (Draft-to-Publish)**: Classical OpenCV geometric discovery suggests painted bays while keeping all video/draft runs strictly isolated from live customer availability until an authorized admin approves and publishes.
- **Automatic, Manual & Hybrid Vehicle Tracking**:
  - **Automatic Mode**: `YOLOv8n` detection + 2-stage `ByteTrack` ID persistence + ground-contact footprint matching.
  - **Manual Mode**: Admin draws cyan bounding boxes (`M-1`, `M-2`), sets vehicle class and bay links, adds timestamp keyframes with linear interpolation, and marks vehicle exits.
  - **Hybrid Mode**: Combines AI and Manual tracks together while automatically suppressing overlapping duplicate AI detections (`IoU >= 0.30`).
- **Synchronized Video + BayMap Monitor**: Split-screen Android monitor synchronizing video playback (play/pause/scrub) with deterministic timestamp BayMap snapshots.
- **Interactive Customer BayMap & Conflict-Free Booking**:
  - Live WebSocket updates (`/ws/parking`, `/ws/admin`) paired with normalized `[0..1]` polygon rendering (`PreservedPolygonBayMap.kt`).
  - Clear semantic status colors: **Available** (Green), **Occupied** (Red with vehicle silhouette), **Reserved / Unknown** (Amber — fails closed when camera offline `>60s`), and **Maintenance** (Grey).
  - SQLite `BEGIN IMMEDIATE` write locks with 15-minute payment holds prevent concurrent double-bookings (`HTTP 409`).
- **Session Timer, 15-Min Grace & Admin Audit Trail**: Monotonic uptime tracking (`elapsedRealtime()`), decimal `1.5×` overstay penalty beyond 15 free grace minutes, and permanent audit logging for manual admin overrides.

---

## 3. System Architecture

```text
+-----------------------------------+        HTTP REST + JWT + WebSockets        +----------------------------------------+
|       CLIENT APPLICATIONS         | <========================================> |          FASTAPI BACKEND (Port 8000)   |
|  1. Native Android (BayPilot)     |     (USB ADB: adb reverse tcp:8000)        |  - 14 API Routers (Auth, Malls, Slots, |
|     - Kotlin + Jetpack Compose    |                                            |    Reservations, Parking, Space Disc.) |
|     - Navigation 3 (NavKey)       |                                            |  - SQLite Write Locks (No Double-Book) |
|     - Retrofit + OkHttp + WS      |                                            |  - WebSocket Sync (/ws/parking, /admin)|
|  2. Web Admin Console (13 Tabs)   |                                            +-------------------+--------------------+
|     - React 19 + Vite 8 + Tailwind|                                                                |
+-----------------------------------+                                                                | ThreadPool / Services
                                                                                                     v
+-----------------------------------+        SQLAlchemy 2 + Alembic              +----------------------------------------+
|    PERSISTENCE & SAFE SANDBOX     | <----------------------------------------> |      AI & COMPUTER VISION ENGINE (ai/)  |
|  - parksmart.db (15 ORM Tables)   |                                            |  - YOLOv8n Detector (car/moto/bus/trck)|
|  - Alembic Head: b74c19e83f21     |                                            |  - 2-Stage ByteTrack (Kalman + LAPJV)  |
|  - Isolated Video Draft Storage   |                                            |  - 5-Pt Ground Footprint + 3-Frame Rule|
+-----------------------------------+                                            +----------------------------------------+
```

---

## 4. Technology Stack

| Layer | Technologies |
|---|---|
| **Android Mobile** | Kotlin, Jetpack Compose, Material 3, Navigation 3, Retrofit, OkHttp, Kotlinx Serialization, Android SDK |
| **Web Frontend** | React 19, Vite 8, TypeScript, TanStack Query v5, React Router v7, Tailwind CSS, Recharts, Vitest |
| **Backend Server** | Python 3.12, FastAPI, Pydantic Settings, SQLAlchemy 2, Alembic, Uvicorn, WebSockets, `bcrypt`, `python-jose` (HS256 JWT) |
| **Database** | SQLite (WAL mode + `BEGIN IMMEDIATE` write locks) — PostgreSQL compatible via `DATABASE_URL` |
| **AI / Vision** | Ultralytics `YOLOv8n` (`yolov8n.pt`, CPU inference), OpenCV, NumPy, custom 2-stage ByteTrack |
| **Tooling & Testing** | Gradle (`gradlew.bat`), ADB (`adb reverse`), `pytest`, JUnit 4 + Robolectric, Vitest, Docker Compose |

---

## 5. Folder Structure

```text
Parksmart/
├── android/                       # Native Kotlin + Jetpack Compose Android app ("BayPilot")
│   └── app/src/main/kotlin/com/parksmart/app/
│       ├── MainActivity.kt        # App entry activity
│       ├── Navigation.kt          # Navigation 3 backstack + Customer/Admin role guards
│       ├── NavigationKeys.kt      # Typed @Serializable NavKey routes
│       ├── data/remote/           # NetworkClient, Retrofit ParkSmartApiService & AdminApiService, WebSockets
│       ├── ui/components/         # PreservedPolygonBayMap, BookingConfirmationSheet, VideoPlaybackSynchronizer
│       ├── ui/screens/            # HomeScreen, ParkingLayoutScreen, AdminPortalScreen, AdminNewMapWorkspace, etc.
│       └── ui/viewmodel/          # AdminViewModel, AuthViewModel, ParkingLayoutViewModel, BookingsViewModel, etc.
├── backend/                       # FastAPI server, services, ORM entities & migrations
│   ├── alembic/                   # Alembic schema migrations
│   ├── app/
│   │   ├── api/routes/            # 14 FastAPI route modules (auth, malls, slots, reservations, parking, space_discovery, ws, ...)
│   │   ├── core/                  # config.py, dependencies.py, security.py
│   │   ├── database/              # SQLAlchemy session & immediate_transaction locks
│   │   ├── models/entities.py     # 15 ORM database tables & enums
│   │   ├── schemas/schemas.py     # Pydantic request/response contracts
│   │   └── services/              # Reservation, availability, penalty, replay & space discovery services
│   ├── seed.py                    # Sample facility & slot seeding utility
│   └── tests/                     # FastAPI API & service pytest suites
├── ai/                            # Computer vision modules & evaluation harness
│   ├── detector.py                # YOLOVehicleDetector (filtered to car, motorcycle, bus, truck)
│   ├── tracker.py                 # ByteTrackVehicleTracker & 5-point tire ground-contact geometry
│   ├── polygon_matcher.py         # MultiFrameSlotMatcher & spatial polygon filtering
│   ├── camera_service.py          # Standalone camera loop / MJPEG stream integration
│   ├── evaluation/                # occupancy_replay.py (Auto/Manual/Hybrid), space_discovery.py, metrics & runner
│   └── tests/                     # AI & tracking pytest suites
├── frontend/                      # React 19 + Vite Web Console
├── scripts/                       # start_exhibition_demo.ps1 / .cmd & verification utilities
├── .env.example                   # Safe environment variable template (copy to .env locally)
├── BAYPILOT_COMPLETE_TECHNICAL_ANALYSIS.md
├── BayPilot_Complete_Beginner_Learning_Guide.pdf
└── EXHIBITION_DEMO_GUIDE.md
```

---

## 6. Setup & Running Locally (Windows Laptop + Android Phone)

### Prerequisites
- Python 3.10+ (repo uses Python 3.12 in local `.venv` / `venv`)
- Android Studio / Android SDK Platform Tools (`adb`) + USB Debugging enabled on Android device (tested on **OnePlus 12R**, Android 16)
- Node.js 18+ (only needed for running/building `frontend/`)

### Step 1: Configure Environment
Copy `.env.example` to `.env` in the repository root and set secure random values for `SECRET_KEY` and `PARKSMART_AI_API_KEY`. Never commit `.env` or `.db` files.

```powershell
Copy-Item .env.example .env
```

### Step 2: Install Backend & AI Dependencies
```powershell
python -m venv venv
.\venv\Scripts\python.exe -m pip install -r backend\requirements.txt
.\venv\Scripts\python.exe -m pip install -r ai\requirements.txt
```

> **YOLO Weights:** Place pretrained `yolov8n.pt` at `ai/models/yolov8n.pt` (excluded from Git via `.gitignore`).

### Step 3: Initialize Database (Isolated or Local Dev DB)
```powershell
.\venv\Scripts\alembic.exe upgrade head
.\venv\Scripts\python.exe backend\seed.py
```

### Step 4: Recommended Safe Exhibition Startup (Laptop + Connected Android via USB)
The repository includes `scripts/start_exhibition_demo.ps1`, which safely clones your baseline database into `%TEMP%\baypilot_exhibition_runtime\exhibition_demo.db` (never modifying your local baseline DB), checks `adb devices`, configures `adb reverse tcp:8000 tcp:8000`, and starts FastAPI on `http://127.0.0.1:8000`:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\start_exhibition_demo.ps1 -ResetDemoDb
```

Verify the backend health endpoint:
```powershell
Invoke-RestMethod http://127.0.0.1:8000/health
```

### Step 5: Build / Run Android App (`android/`)
```powershell
cd android
.\gradlew.bat assembleDebug
```
Install on your USB-connected Android device (or click **Run** in Android Studio). In debug builds, the app targets `http://127.0.0.1:8000/`, which routes cleanly over `adb reverse tcp:8000 tcp:8000`.

### Step 6: Web Admin Console (Optional, `frontend/`)
```powershell
cd frontend
npm install
npm run dev
```
Open `http://localhost:5173`.

---

## 7. Automated Testing

Run all automated suites locally:

```powershell
# Backend API & Service tests (pytest)
.\venv\Scripts\python.exe -m pytest backend\tests

# AI & Computer Vision tests (pytest)
.\venv\Scripts\python.exe -m pytest ai\tests

# Android JVM + Robolectric Unit Tests
cd android
.\gradlew.bat testDebugUnitTest

# Web Frontend tests (Vitest)
cd ..\frontend
npm test
```

Verified local counts observed on `2026-12-10`:
- **Android (`testDebugUnitTest`)**: 292 passed
- **AI & Computer Vision (`pytest`)**: 183 passed
- **Web Frontend (`vitest`)**: 17 passed
- **Backend (`pytest`)**: 397 passed + 1 concurrent lock stress test timed out after `15s` under simultaneous CPU suite load (passed `3/3` when executed standalone)

---

## 8. Documentation Included in Repository

- [`BAYPILOT_COMPLETE_TECHNICAL_ANALYSIS.md`](BAYPILOT_COMPLETE_TECHNICAL_ANALYSIS.md) — Source-verified engineering reference covering all modules, endpoints, schemas, and architecture.
- [`BayPilot_Complete_Beginner_Learning_Guide.pdf`](BayPilot_Complete_Beginner_Learning_Guide.pdf) (and editable `.html`) — 33-page beginner textbook with code walkthroughs, analogies, 7-day learning plan, and 52 viva Q&As.
- [`EXHIBITION_DEMO_GUIDE.md`](EXHIBITION_DEMO_GUIDE.md) — Safe physical demonstration guide.

---

## 9. Known Limitations & Simulated Boundaries

- **Simulated Hardware & Live Streams**: Physical boom barrier actuators and live multi-camera RTSP CCTV ingestion are software-simulated / demonstrated via uploaded video replay rather than wired to physical relays or live mall IP cameras.
- **Razorpay Live Checkout Disabled**: Razorpay integration code (`backend/app/api/routes/payments.py`) runs with `RAZORPAY_MODE=test` and blank keys in `.env.example` so demos do not process real charges.
- **CPU Inference Speed**: CPU-only `YOLOv8n` + replay runs at ~`2.05 FPS` on 720p synthetic entry footage (`100%` accuracy) and ~`5.71 FPS` on 360p low-resolution CCTV (`88.57%` precision, `96.27%` recall, `17` occlusion-induced brief flickers). GPU/ONNX acceleration is planned for real-time 25+ FPS streams.
- **Android QR Ticket Card**: Displays the confirmed booking pass token alongside a UI icon rather than generating a raw scannable 2D QR bitmap matrix.
- **VideoView Seeking**: `VideoView` scrubbing in monitoring can exhibit ~`0.5–1.0s` keyframe lag during rapid backward seeks while BayMap snapshots reconstruct deterministically.
