# BayPilot (ParkSmart) — Complete Technical Analysis & Engineering Knowledge Base

**Document Purpose:** Exhaustive, source-verified technical knowledge base of the **BayPilot (ParkSmart)** project in its current state as of `2026-12-10`, compiled strictly from direct inspection of source code, build manifests, database schemas, Alembic migrations, test suites, configuration files, deployment scripts, and recorded evaluation outputs in `C:\Users\prane\Downloads\Parksmart`.  
**Prepared For:** Downstream engineering report and presentation (PPT) preparation.  
**Verification Standard:** Every file path, class, function, library version, table column, route, test count, and metric below was directly observed in the repository or via read-only execution of test/inspection commands on `2026-12-10`. Unverified behaviors, broken scripts, disabled hardware/payment integrations, and documentation-vs-code contradictions are explicitly flagged.

---

## Table of Contents

1. [Complete Project Overview](#1-complete-project-overview)
2. [Technology Stack](#2-technology-stack)
3. [Architecture and System Design](#3-architecture-and-system-design)
4. [Algorithms and Methodologies](#4-algorithms-and-methodologies)
5. [Detailed Module Analysis](#5-detailed-module-analysis)
6. [Database and Data Management](#6-database-and-data-management)
7. [Frontend and Backend Implementation](#7-frontend-and-backend-implementation)
8. [AI and Machine Learning Implementation](#8-ai-and-machine-learning-implementation)
9. [Project Workflow](#9-project-workflow)
10. [Testing and Validation](#10-testing-and-validation)
11. [Security and Reliability](#11-security-and-reliability)
12. [Development Process and Technical Decisions](#12-development-process-and-technical-decisions)
13. [Hardware and Software Requirements](#13-hardware-and-software-requirements)
14. [Results, Applications and Limitations](#14-results-applications-and-limitations)
15. [Complete Technical Inventory](#15-complete-technical-inventory)
16. [Additional Relevant Information, Contradictions & Unresolved Questions](#16-additional-relevant-information-contradictions--unresolved-questions)
17. [Implementation Status Summary](#17-implementation-status-summary)
18. [Concise Executive Summary & Pre-Report Collection Checklist](#18-concise-executive-summary--pre-report-collection-checklist)

---

## 1. Complete Project Overview

### 1.1 Project Identity & Purpose
**BayPilot** (internally packaged as **ParkSmart**, Android `applicationId = "com.parksmart.app"`, display name `"BayPilot"` in `android/app/src/main/res/values/strings.xml`, backend `APP_NAME = "ParkSmart"`) is a full-stack, multi-facility AI-assisted smart parking management, bay mapping, video vehicle tracking, and time-slot reservation platform.

It combines:
- A **FastAPI + SQLAlchemy** authoritative REST and WebSocket backend (`backend/`).
- A **Python Computer Vision & Tracking Engine** powered by pretrained **YOLOv8n**, a custom **2-stage Kalman + Hungarian/greedy ByteTrack** tracker, **classical OpenCV/NumPy parking-bay discovery**, and **ground-contact polygon occupancy association** (`ai/`).
- A primary **native Android Kotlin + Jetpack Compose application** serving both Drivers/Customers and Facility Administrators (`android/`).
- A **React + TypeScript + Vite web application** (`frontend/`) featuring a 13-tab Enterprise Admin web dashboard alongside an earlier-generation customer web interface.

### 1.2 Problem Statement
Conventional commercial parking garages and mall lots suffer from four operational bottlenecks:
1. **Manual Bay Inventory Friction:** Drawing and calibrating parking space polygons manually for multi-camera facilities is slow and prone to perspective distortion across 16:9, 9:16, and oblique CCTV views.
2. **Aisle False Positives in Camera Occupancy:** Naive bounding-box-overlap detectors trigger false `OCCUPIED` events whenever cars drive past bays in an aisle or have roof overhang across angled bays.
3. **Reservation Race Conditions & Time-Window Drift:** Concurrent bookings, expired 15-minute payment holds, sensor/camera dropouts, and device wall-clock manipulation cause double-bookings or inaccurate overstay billing.
4. **Disconnected Monitoring vs. Booking Views:** Admin video analytics rarely connect cleanly to an exact geometry-preserving customer parking map.

### 1.3 Primary Objectives & Main Functionalities
1. **Parking Layout Mapping (AI Auto-Discovery + Unlimited 4-Corner Manual Mapping):**
   - Upload parking lot video (single-shot or chunked SHA-256 resumable upload), extract reference frames, and either run classical CV space discovery (`discover_parking_spaces_from_video`) or manually draw arbitrary *N* 4-corner quadrilateral bays (`AdminNewMapWorkspace.kt`) with overlap validation, undo/redo, draft isolation (`DRAFT-A*`), human review/approval, and atomic publication to production `ParkingSlot` + `CameraSlotMapping` rows.
2. **Multi-Mode Vehicle Detection, Tracking & Synchronized Video + BayMap Monitoring:**
   - Process uploaded video offline in three selectable modes (`AUTOMATIC`, `MANUAL`, `HYBRID`): detect `car`, `motorcycle`, `bus`, `truck` via `yolov8n.pt`, maintain persistent IDs via custom `ByteTrackVehicleTracker`, attach manual keyframe tracks (`M-1`, etc.) with linear interpolation and AI duplicate suppression, and synchronize video playback/seeking (`VideoSeekSynchronizer`) with exact normalized bay polygons (`PreservedPolygonBayMap.kt`), keeping historical replay isolated from live customer occupancy.
3. **Time-Slot Parking Search, Geometry-Preserving Customer Maps & Conflict-Free Reservations:**
   - Browse facilities and floors, evaluate vehicle-to-bay compatibility & recommendation scoring, inspect real-time occupancy over WebSockets (`/ws/parking`), check interval availability (`[start_time, end_time)`), place 15-minute `PENDING_PAYMENT` holds guarded by SQLite `BEGIN IMMEDIATE`, and verify double-booking prevention (`HTTP 409`).
4. **Gate Simulation, Monotonic Active Session Timing & Decimal Overstay Penalty Engine:**
   - Software-simulated entrance QR validation & check-in, reboot/clock-tamper-resistant active session timer (`SystemClock.elapsedRealtime()`), grace period + ceiling-interval `Decimal` overstay penalty computation, simulated checkout release, and admin manual bay override with mandatory audit logging.

### 1.4 Project Scope & Explicit Boundaries
- **In Scope & Implemented:** Local FastAPI + SQLite WAL (with PostgreSQL/Alembic DDL support), offline video Space Discovery & Occupancy Replay, live WebSocket bay broadcast, Android Customer & Admin portals, React Enterprise Admin console, isolated exhibition runner (`scripts/start_exhibition_demo.ps1`).
- **Explicitly Out of Scope / Software-Simulated / Paused:**
  - **Physical Boom Barriers & Optical Gate Scanners:** Replaced by software-simulated status (`exit_barrier_status = "SIMULATED_OPENED"`, `EntranceSimulationScreen.kt` disclaimers).
  - **Live Hardware RTSP CCTV Ingestion:** Disabled in exhibition workflows (`CAMERA_STATUS`/`DEMO` simulator exists; real RTSP stream is optional `source_type` not attached to live hardware in the workspace).
  - **Live Razorpay Checkout (`rzp_live_*`):** Intentionally paused in Android UI and demo launch (`Admin`/checkout surfaces label billing simulated or pending); backend Razorpay HTTP/webhook code exists and is verified via mocked unit tests.

### 1.5 What Makes BayPilot Technically Distinct
- **Strict Ground-Contact Footprint Association & Aisle Velocity Gating:** Evaluates lower-chassis footprints (`0.62–0.94 * bh`), 5-point wheel-contact probes, optional pixel foreground masks, and ground-contact velocity (`MOVING` vs. `STATIONARY`) before permitting bay entry transitions.
- **Deterministic Geometry Preservation Across Platforms:** Normalized `[0..1]` 4-corner polygon coordinates flow unchanged from OpenCV frame analysis/manual mapping -> backend JSON (`camera_slot_mappings.polygon_coordinates`) -> Android `SpatialParkingMap` / `PreservedPolygonBayMap` / React `SpaceDiscoveryCanvas`, enforcing consistent hit targets regardless of screen ratio.
- **Fail-Closed Sensor Freshness & Integrity Guards:** Offline cameras (`> 60s` heartbeat loss) or expired manual overrides (`> 900s`) degrade mapped bays to non-bookable `UNKNOWN`, preventing false green availability on stale sensors.

---

## 2. Technology Stack

| Layer | Technology / Library | Exact Observed Version | Purpose & Rationale | Where Used |
|---|---|---|---|---|
| **Backend Language** | Python | `3.12.5` (venv) / `3.10+` (`README`) | Unified runtime for REST APIs, ORM, and CV pipeline | `backend/`, `ai/`, `scripts/` |
| **Web API Framework** | FastAPI | `0.162.2` (`>=0.110.0`) | Async/sync REST routing, Pydantic validation, DI, OpenAPI | `backend/app/main.py`, `backend/app/api/routes/*` |
| **ASGI Server** | Uvicorn + `websockets` + `httptools` | `0.54.0` / `17.4` / `0.9.0` | High-throughput HTTP & native WebSocket serving | `scripts/start_exhibition_demo.ps1`, `backend/Dockerfile` |
| **Data Validation** | Pydantic & `pydantic-settings` | `2.14.3` / `2.16.2` | Strict schema serialization & `.env` configuration | `backend/app/schemas/schemas.py`, `backend/app/core/config.py` |
| **ORM & Migrations** | SQLAlchemy & Alembic | `2.1.8` / `1.20.1` | Relational ORM mapping, transaction control, schema migrations | `backend/app/models/entities.py`, `backend/alembic/` |
| **Database Engines** | SQLite 3 (WAL mode) & PostgreSQL driver (`psycopg2-binary`) | SQLite stdlib / `psycopg2-binary 2.9.13` / `postgres:16-alpine` (Compose) | Zero-setup local/exhibition DB (`parksmart.db`) + prod PostgreSQL readiness | `backend/app/database/session.py`, `docker-compose.yml` |
| **Security / Crypto** | `bcrypt`, `python-jose[cryptography]`, `cryptography`, `passlib` | `5.0.0`, `3.5.0`, `50.0.2`, `1.7.4` | Direct password hashing (`bcrypt`), HS256 JWT tokens (`python-jose`), HMAC-SHA256 | `backend/app/core/security.py`, `qr_service.py`, `payment_service.py` |
| **HTTP Clients (Python)** | `httpx`, `requests`, `python-multipart` | `0.28.1`, `2.34.2`, `0.0.33` | Razorpay REST client, FastAPI `TestClient`, multipart video uploads | `payment_service.py`, `ai/camera_service.py`, `space_discovery.py` |
| **AI / Deep Learning** | `ultralytics` + `torch` + `torchvision` (CPU) | `8.4.208`, `2.15.0` (CPU), `0.29.2` | Pretrained `yolov8n.pt` COCO object detection for 4 vehicle classes | `ai/detector.py`, `ai/evaluation/space_discovery.py` |
| **Computer Vision** | `opencv-python` / `opencv-python-headless` | `5.0.0.93` (`>=4.9.0`) | Video decode/seek, LAB chroma/Top-Hat/Hough/LSD/KLT flow, `KalmanFilter(8,4)`, `pointPolygonTest`, raster IoU | `ai/tracker.py`, `ai/polygon_matcher.py`, `ai/evaluation/*` |
| **Numerical / Matching** | `numpy`, `lap`, `pillow`, `matplotlib`, `psutil` | `2.5.4`, `0.5.14`, `13.0.0`, `3.11.2`, `7.2.2` | Vectorized IoU/cost matrices, Jonker-Volgenant optimal assignment (`lapjv`), diagnostics charts & RSS profiling | `ai/tracker.py`, `ai/evaluation/visual_diagnostics.py`, `metrics.py` |
| **Android Language & Build** | Kotlin, AGP, Gradle, JDK 17 | Kotlin `2.3.20`, AGP `9.0.1`, JDK `17` (`compileSdk 36`, `targetSdk 36`, `minSdk 24`) | Primary native mobile application targeting Android 7.0–16 | `android/build.gradle.kts`, `android/gradle/libs.versions.toml` |
| **Android UI & Navigation** | Jetpack Compose BOM, Material 3, Navigation 3 | Compose `2026.03.01`, Nav3 `1.0.1`, `activity-compose 1.13.0`, Lifecycle `2.10.0` | Declarative UI, custom Canvas maps, SharedTransition motion, type-safe backstack | `android/app/src/main/kotlin/com/parksmart/app/Navigation.kt`, `ui/*` |
| **Android Networking** | Retrofit, `converter-kotlinx-serialization`, OkHttp, Logging Interceptor | `2.11.0`, `1.7.3`, `4.12.0` | REST APIs, chunked/multipart upload, Bearer interceptor, `/ws/parking` WebSocket | `NetworkClient.kt`, `ParkSmartApiService.kt`, `AdminApiService.kt`, `ParkingWebSocketClient.kt` |
| **Android Storage & Async** | `androidx.security:security-crypto`, WorkManager | `1.1.0-alpha06`, `2.9.0` | Hardware-backed `EncryptedSharedPreferences` (`AES256_GCM`/`SIV`) + background hold reminders | `AuthTokenManager.kt`, `NotificationScheduler.kt`, `NotificationWorker.kt` |
| **Web Frontend Stack** | React, TypeScript, Vite, Tailwind CSS, React Router, TanStack Query, Framer Motion, Recharts, `qrcode.react`, `html5-qrcode` | React `^19.3.1`, TS `~7.0.2`, Vite `^8.3.6`, Tailwind `^3.4.17`, Router `^7.18.5`, Query `^5.107.1`, Framer `^14.10.1`, Recharts `^3.10.1`, QR `^4.2.0`/`^2.3.8` | Enterprise Admin Web Console + legacy customer portal (`darkMode`) | `frontend/package.json`, `frontend/src/*` |
| **Testing & Linting** | `pytest`, `pytest-asyncio`, JUnit 4, Robolectric, `kotlinx-coroutines-test`, `work-testing`, Vitest, React Testing Library, `oxlint`, Playwright | `pytest 9.2.0`, `pytest-asyncio 1.4.1.post1`, JUnit `4.13.2`, Robolectric `4.14.1`, Coroutines `1.10.2`, Vitest `5.1.2`, RTL `16.3.3`, `oxlint 1.90.0`, Playwright `1.65.2` | Automated regression verification across backend, AI, Android, and Web UI + headless PDF/screenshot automation | `backend/tests/`, `ai/tests/`, `android/app/src/test/`, `frontend/src/**/__tests__/`, `scripts/` |
| **DevOps & Tooling** | Docker / Docker Compose, Nginx, PowerShell, ADB, Chrome/Edge | `postgres:16-alpine`, `python:3.12-slim`, `node:20-alpine`, `nginx:alpine`, ADB `1.0.41` (`37.0.1`) | Container orchestration (with documented caveats), USB `adb reverse`, PDF report generation | `docker-compose.yml`, `Dockerfile`s, `scripts/start_exhibition_demo.ps1`, `generate_acceptance_pdf.py` |

*(Note: `nvidia-ml-py 13.615.71` and `polars 2.1.0` appear in `venv` `pip list` as transitive dependencies of `ultralytics`, while `scikit-learn`, `shapely`, `scipy`, and `razorpay` Python SDK are **not** installed or used.)*

---

## 3. Architecture and System Design

### 3.1 Overall System Architecture
BayPilot follows a modular **client-server + dual-path vision pipeline** architecture centered around a single FastAPI core (`backend/app/main.py`):

```mermaid
flowchart TD
    subgraph Clients["Client Applications"]
        AND["Native Android App (Kotlin + Jetpack Compose)<br/>Customer Portal + Admin Portal + New Map + Video Monitor"]
        WEB["React Web App (React 19 + Vite + TanStack Query)<br/>13-Tab Admin Console + Legacy Customer Web UI"]
    end

    subgraph Tunnel["Local Exhibition / Network Transport"]
        ADB["ADB Reverse USB Tunnel<br/>127.0.0.1:8000 -> Laptop:8000"]
        WS_P["WS /ws/parking & /api/ws/parking<br/>Sanitized Customer Telemetry"]
        WS_A["WS /ws/admin & /api/ws/admin<br/>JWT + mall_id Scoped Admin Stream"]
    end

    subgraph Backend["FastAPI Authoritative Backend (backend/app)"]
        API["14 REST Routers + WS Router<br/>Auth, Malls, Floors, Slots, Recommendations,<br/>Reservations, Parking, Payments, Cameras, AI, Admin, SpaceDiscovery"]
        SVC["Domain Services<br/>Availability, Freshness, Reservation, Penalty, Payment,<br/>Parking/QR, SpaceDiscoveryService, OccupancyReplayService"]
        SCHED["FacilitySchedulerState (15s Loop)<br/>Camera Heartbeat Reaper + Overstay Monitor + Manual Expiry"]
        WSM["ConnectionManager (ws_manager)"]
    end

    subgraph Vision["AI & Computer Vision Engine (ai/)"]
        SD["Space Discovery (classical CV)<br/>LAB Chroma, Top-Hat, Hough+LSD, Row Graph, IRLS, Pitch"]
        DET["YOLOVehicleDetector (yolov8n.pt)<br/>4 Classes + Dedup + Stage-2 Probe"]
        TRK["ByteTrackVehicleTracker<br/>8D Kalman + 2-Stage LAPJV/Greedy + Kinematics"]
        MAT["MultiFrameSlotMatcher<br/>Ground-Contact + 5-Pt Probe + FG Mask + Hysteresis"]
        CAM["AICameraService (Port 8001 MJPEG)<br/>DEMO Simulator / Camera Loop (Legacy ROI Mode)"]
    end

    subgraph Storage["Persistence & Artifacts"]
        DB[("SQLite WAL (parksmart.db / exhibition_demo.db)<br/>or PostgreSQL 16 (Alembic Head b74c19e83f21)")]
        FS["Isolated Job Storage<br/>backend/storage/space_discovery/ (or TEMP disc_store)<br/>video, frames, drafts JSON, manual_tracks.json, timeline.json"]
    end

    AND <-->|HTTPS / HTTP REST + Chunked Upload| ADB --> API
    WEB <-->|HTTP REST (hardcoded 127.0.0.1:8000)| API
    AND <-->|Bearer Auth WS| WS_P <--> WSM
    WEB <-->|Unauth WS| WS_P
    WEB <-->|JWT + In-Band AUTHENTICATE| WS_A <--> WSM

    API --> SVC
    SVC --> DB
    SVC --> WSM
    SCHED --> DB
    SCHED --> WSM

    SVC -->|ThreadPool (2 workers)| SD
    SVC -->|ThreadPool (1 worker): AUTOMATIC / MANUAL / HYBRID| DET --> TRK --> MAT
    SD --> FS
    MAT --> FS
    CAM -->|POST /api/ai/occupancy-events (X-AI-API-Key)| API
    CAM -.->|MJPEG /snapshot /video_feed| WEB
```

### 3.2 Component Architecture Breakdown
1. **Backend (`backend/app`):** Layered Clean-Service design: HTTP Routers (`api/routes/`) validate Pydantic DTOs (`schemas/schemas.py`) and delegate business logic + `immediate_transaction(db)` concurrency locks to domain services (`services/`), which query SQLAlchemy entities (`models/entities.py`) and emit filtered notifications through `ws_manager` (`websocket/manager.py`).
2. **Database (`parksmart.db` / PostgreSQL):** 15 domain ORM tables + `alembic_version`. SQLite operates with `isolation_level=None`, `PRAGMA journal_mode=WAL`, `PRAGMA busy_timeout=10000`, `PRAGMA synchronous=NORMAL`, `PRAGMA foreign_keys=ON`, and explicit `BEGIN IMMEDIATE` write serialization for conflict-free slot allocation and webhook idempotency.
3. **AI / CV Engine (`ai/`):** Cleanly decoupled into two operational paths:
   - **High-Precision Offline / Review Path (`space_discovery.py` + `occupancy_replay.py`):** Triggered asynchronously from `SpaceDiscoveryService` and `OccupancyReplayService`, storing videos, frames, drafts, `manual_tracks.json`, and `timeline.json` cleanly off the live booking database until explicit admin `publish`.
   - **Live Camera Daemon (`camera_service.py`, port `8001`):** Continuous loop polling video/webcam/RTSP/synthetic frames, running `YOLOVehicleDetector`, matching ROIs, posting signed `X-AI-API-Key` occupancy deltas to `POST /api/ai/occupancy-events`, and serving an MJPEG/JPEG preview feed. *(Note: Live `AICameraService` uses legacy `use_tracked_association=False`, unlike offline `occupancy_replay.py`.)*
4. **Native Android App (`android/`):** Single-Activity Compose MVVM + Repository architecture (`MainActivity` -> `Navigation` + `NavDisplay` over 15 `@Serializable` `NavKey` destinations). Uses `ViewModelFactory` singletons, `AuthTokenManager` (`EncryptedSharedPreferences`), `WebSocketSessionManager` lifecycle coupling, WorkManager notifications, monotonic `SessionClock`, and a centralized Midnight Graphite + Platinum + Ice Teal design/motion system (`Motion.kt`).
5. **React Web App (`frontend/`):** React 19 SPA with Vite 8, `AuthContext` (`localStorage`), TanStack Query v5 (`adminQueryKeys`), `AdminDashboardPage` (13 operational tabs), `useAdminWebSocket`, `useParkingWebSocket`, Recharts charts, SVG polygon editing (`SpaceDiscoveryCanvas`), and an older customer flow.

---

## 4. Algorithms and Methodologies

### 4.1 AI Detection, Tracking & Association Algorithms

#### 1. YOLOv8 Vehicle Detection, Two-Tier Partitioning & Class-Agnostic NMS Deduplication
- **Where Implemented:** `ai/detector.py` (`YOLOVehicleDetector`, `detect_vehicles_with_status`, `_deduplicate_detections`).
- **Working Principle:** Loads local `yolov8n.pt` once into a thread-safe `(abs_path, size, mtime, cls_id)` cache (`_YOLO_MODEL_CACHE`), validates frames for finite numeric arrays, converts `GRAY`/`BGRA` to 3-channel `BGR uint8`, and probes Ultralytics at `probe_conf = min(low_confidence_floor=0.10, confidence_threshold)` to retain weak occlusion hits for ByteTrack Stage 2. Filters COCO class IDs strictly to `{2: "car", 3: "motorcycle", 5: "bus", 7: "truck"}`. Sorts predictions by descending confidence and suppresses any box having `IoU >= 0.55` with a higher-confidence box regardless of class label.
- **Inputs / Outputs:** BGR `np.ndarray` frame -> `DetectionResult(detections, uncertain_detections, status, active_mode, raw_class_counts)`.
- **Why Selected & Tradeoffs:** Pretrained `yolov8n.pt` runs in ~83 ms CPU at `640` on 546×360 footage with zero training overhead. Limitation: un-fine-tuned COCO weights struggle slightly under extreme overhead compression or occlusion (20 FPs / 6 FNs on 7 annotated keyframes of WhatsApp CCTV).

#### 2. Custom Two-Stage Kalman + Optimal Assignment ByteTrack (`ByteTrackVehicleTracker`)
- **Where Implemented:** `ai/tracker.py` (`ByteTrackVehicleTracker`, `_TrackState`, `_compute_cost_matrix_vectorized`, `_solve_linear_assignment`).
- **Working Principle:**
  - **Motion Model:** Constant-velocity 8-state Kalman filter `(cx, cy, w, h, vx, vy, vw, vh)` with normalized `[0,1]` measurement `(cx, cy, w, h)` and clamped `dt ∈ [1/60, 1.0]s` step transition.
  - **Hybrid Similarity Cost:** Combines best IoU against predicted/last boxes (`1 - best_iou` when `best_iou >= 0.15` and `area_ratio <= 3.5`) with a same-family normalized centroid proximity fallback (`0.68 + 0.22 * dist / max_gate`) so rapid lateral motion with brief bounding-box jump does not drop track IDs.
  - **2-Stage Association:** Matches active & lost tracks first to high-confidence detections (`detections`), then matches remaining lost/unmatched tracks to low-confidence detections (`uncertain_detections >= 0.10`) using `lap.lapjv` Jonker-Volgenant linear assignment (or greedy sorted-cost fallback).
  - **Class Stabilization & Ground-Contact Kinematics:** Accumulates `+2`/`+1` class votes per track to avoid flickering between `car` and `truck`; measures trailing window (`>= 0.30s`, capped `1.0s`) ground-contact `(cx, y1 + 0.80*bh)` net displacement and span diagonal smoothed via EMA (`0.8*inst + 0.2*prev`), labeling `MOVING` iff `speed > 0.025 norm/s` and `max(net_disp, span_diag) > 0.018`.
- **Advantages & Limitations:** Recovers occluded vehicles smoothly without ID explosion (`0` ID switches on Gemini, `3` across `25` GT vehicles on low-res WhatsApp CCTV). Known quirk: `stage1_limit = max(0.90, 1.0 - match_iou_threshold)` clamps default thresholds to `0.90`, and `tracker.id_switches` counter stays `0` internally (evaluated offline in `tracking_eval.py`).

#### 3. Ground-Contact Footprint & Foreground-Mask 1-to-1 Bay Association (`MultiFrameSlotMatcher`)
- **Where Implemented:** `ai/polygon_matcher.py` (`compute_vehicle_reference_geometry`, `extract_vehicle_foreground_mask`, `associate_vehicles_to_slots`, `MultiFrameSlotMatcher.match_frame`).
- **Working Principle:** Instead of naive bounding-box overlap (which fails when tall vehicle roofs overhang adjacent oblique stalls), projects each vehicle into a lower-chassis ground footprint (`x ∈ [0.10, 0.90]*w`, `y ∈ [0.62, 0.94]*h`), a single ground-contact point `(cx, y1 + 0.80*bh)`, and 5 wheel-contact probes. When an empty reference frame (`STATUS_NO_VEHICLES`) is observed, computes `absdiff >= 22` + 3×3 elliptical morphological open/close to restrict footprint area to real foreground pixels. Claims at most **one** highest-scoring bay where `(gc_in OR pts_frac >= 0.40)` and `max(fp_overlap, poly_cov) >= 0.18`.
- **Temporal & Motion Hysteresis:** Requires `motion_state != "MOVING"` for an empty bay to enter `OCCUPIED` (`require_stationary_for_entry=True`), keeping aisle cruisers `AVAILABLE`, then requires `confirmation_threshold` (`3` replay / `8` live) consecutive identical boolean observations to commit transitions, and isolates `UNKNOWN`/low-conf frames in `uncertain_streak` (`unknown_threshold`).
- **Limitations:** Foreground mask stays inactive if a video clip starts and ends with every bay partly occupied (`empty_reference_bgr = None`), and low-res camera confidence drops on dark parked vehicles caused `17` false occupied / `16` false available flickers on `WhatsApp Video`.

#### 4. Manual Keyframe Interpolation & Hybrid AI Duplicate Suppression
- **Where Implemented:** `ai/evaluation/occupancy_replay.py` (`normalize_and_validate_manual_tracks`, `interpolate_manual_track_at_timestamp`, `_manual_overrides_ai_detection`).
- **Working Principle:** Linearly interpolates `[x1, y1, x2, y2]` coordinates between consecutive admin keyframes (`alpha = clamp((t - t0)/(t1 - t0), 0, 1)`), derives ground-contact speed (`MOVING` if `> 0.025`), switches `associated_space_id` at `alpha >= 0.90`, and terminates cleanly at `exit_timestamp_seconds`. In `HYBRID` mode, suppresses any AI detection matching `replaces_track_id == ai.track_id`, `IoU >= 0.30`, or same-class centroid distance `<= 0.055`, letting explicit manual bay assignments override occupancy (`confirmation_threshold=1` in `MANUAL` mode) while unrelated AI vehicles keep automatic tracking.

#### 5. Classical CV Parking Space Discovery (`discover_parking_spaces_from_video`)
- **Where Implemented:** `ai/evaluation/space_discovery.py` (`analyze_video_suitability`, `extract_white_line_response`, `compute_temporal_line_mask`, `_detect_static_vehicles_detailed`, `_merge_collinear_segments`, `_cluster_spatial_rows`, `_fit_sloped_row_boundary`).
- **Working Principle:** Pure OpenCV/NumPy multi-stage geometric pipeline (no sklearn/ML clustering):
  1. **Video Suitability & Alignment:** Computes Laplacian blur, luminance/exposure histograms, 16×16 BG correlation, and Shi-Tomasi + Lucas-Kanade optical flow (`calcOpticalFlowPyrLK`) + RANSAC partial affine (`estimateAffinePartial2D`) to distinguish `STATIC`, `SLIGHT_DRIFT` (warped to middle anchor), `SCENE_CUTS`, or `MOVING_CAMERA` (fail-closed abstention).
  2. **Illumination & Vehicle Suppression:** Extracts LAB `L` vs chroma `sqrt((A-128)^2 + (B-128)^2) > 26` masks to erase colored cars and top OSD text, applies local morphological Top-Hat (`9×9` ellipse) + CLAHE, takes the temporal median frame (`median_bgr`) to strip moving cars, and runs `YOLOVehicleDetector(conf=0.25)` on `median_bgr` to inscribe `0.44w × 0.44h` vehicle interior masks.
  3. **Line Extraction & Perspective Synthesis:** Extracts segments via both `HoughLinesP` and subpixel `LSD`, merges collinear segments via weighted PCA, splits dividers at horizontal spines, groups rows via DFS connected components on angle/vertical-overlap graphs, fits top/bottom row envelopes using 5-iteration IRLS (`_fit_robust_line_y`) and perspective pitch `m*x + b` via `np.polyfit`, splits double-width missing-divider gaps (`1.65..2.30 * pitch`) as `NEEDS_REVIEW`, intersects lines into normalized `[tl, tr, br, bl]` quadrilaterals, and ranks bays with linear `proposal_score = 0.40*rail + 0.25*temporal + 0.20*pitch + 0.15*visibility`.
- **Advantages & Limitations:** Achieves `100% P/R` (`0.91–0.96` IoU) on clean overhead/oblique lots without training data; drops to `35.5%` recall on heavily occluded low-res CCTV due to parked cars obscuring dividers (`24/31` GT bays partially occluded).

#### 6. Evaluation Metrics & Historical Snapshot Seek (`metrics.py`, `tracking_eval.py`, `bay_gt_eval.py`, `occupancy_replay.py`)
- **Detection/Tracking:** Greedy 1-to-1 IoU matching (`>=0.50` / `>=0.45`), `MOTA = 1 - (FN + FP + IDSW)/GT`, optimal linear-assignment `IDF1 = 2*IDTP/(|GT| + |Pred|)`, `track_consistency_ratio`, and rasterized bay polygon IoU.
- **Historical State Reconstruction:** Binary search (`bisect_right` on ordered `snapshots` + transition filtering `<= t`) reconstructs arbitrary backward/forward timeline seeks deterministically without state bleed.

---

### 4.2 Backend & Client Algorithms

#### 7. Interval-Aware Slot Availability & SQLite Immediate Concurrency Control
- **Where Implemented:** `backend/app/services/availability_service.py`, `reservation_service.py`, `backend/app/database/session.py` (`immediate_transaction`).
- **Working Principle:** Models reservations as half-open intervals `[start_time, end_time)` (`existing.start < req.end AND existing.end > req.start`), ignoring expired `CONFIRMED` bookings and `PENDING_PAYMENT`/`PENDING` holds older than `15` minutes, while extending `ACTIVE` sessions dynamically to `max(scheduled_end_time or entry+2h, now+15m)`. `create_reservation`, `validate_qr_and_check_in`, `process_check_out`, and `verify_payment` acquire SQLite `BEGIN IMMEDIATE` write locks so concurrent double-bookings cannot interleave check-then-insert (`HTTP 409 Conflict`).

#### 8. Multi-Factor Smart Bay Recommendation Scoring (`get_parking_recommendations`)
- **Where Implemented:** `backend/app/services/recommendation.py`.
- **Working Principle:** Filters eligible `is_slot_bookable` bays (`AVAILABLE` effective freshness status, active, non-maintenance, zero interval conflict) and computes deterministic score `S ∈ [0, 100]` starting from `60.0`:
  - `need_ev`: `+25` if `bay_type == "ev"` else `-30`; if `!need_ev` and EV bay: `-10`.
  - `need_accessible`: `+30` if `accessible` else `-25`; if `!need_accessible` and accessible bay: `-15`.
  - Entrance distance bonus: `+max(0.0, (60.0 - distance_to_entrance) * 0.25)` (up to `+15`).
  - Vehicle size fit: `motorcycle + compact` -> `+10`; `suv/truck + compact` -> `-20`.
  - Sorts by `(-score, distance_to_entrance)` and returns best match + up to 3 alternatives.

#### 9. Sensor Freshness & Fail-Closed Quarantine State Machine (`compute_effective_slot_states`)
- **Where Implemented:** `backend/app/services/occupancy_freshness_service.py`, `scheduler_service.py`.
- **Working Principle:** Priority order per bay: `MAINTENANCE` (sticky) -> `ACTIVE` Session / `CHECKED_IN` Reservation (`ACTIVE_SESSION`) -> raw `UNKNOWN` -> active `MANUAL_OVERRIDE` valid for `900s` if no live fresh camera -> live camera fresh check (`status == ONLINE` and `last_heartbeat >= now - 60s`) else degrades mapped slots to `UNKNOWN` (`CAMERA_OFFLINE` / `CAMERA_HEARTBEAT_TIMEOUT` / `MANUAL_VERIFICATION_EXPIRED`).

#### 10. Exact `Decimal` Grace & Ceiling-Interval Overstay Penalty Calculation (`calculate_overstay_penalty`)
- **Where Implemented:** `backend/app/services/penalty_service.py`.
- **Working Principle:** Uses `Decimal` arithmetic (`ROUND_HALF_UP`) to avoid float rounding drift: `Δ = exit - scheduled_end` (seconds). For `Δ <= 0`: `0.00`; for `0 < Δ <= grace_period_minutes * 60` (`15m`): `is_within_grace=True, fee=0.00`; above grace: `intervals = ceil((Δ - grace_sec) / (interval_minutes * 60))`, `fee = intervals * overstay_penalty_rate` (`₹30.00 / 15m` default).

#### 11. Android Coordinate Bounds Projection, Hit-Testing & Badge De-Overlapping
- **Where Implemented:** `android/.../ui/components/SpatialParkingMap.kt` (`projectSlotsToViewport`, `pointInNormalizedPolygon`), `TrackingLabelPlacement.kt` (`computeVehicleOverlayPlacements`), `TimeSlotBookingHelpers.kt`.
- **Working Principle:** Uniform aspect-preserving viewport fit projects normalized `[0..1]` backend polygons (or inferred aisle bands + rotated boxes) identically across Admin and Customer views; touch events invert scale/pan/offset and execute ray-casting `pointInNormalizedPolygon` for exact rotated quadrilateral taps. `computeVehicleOverlayPlacements` performs multi-candidate bounding-box placement (`top`, `bottom`, `inside-top`, `below`, `above`) with greedy collision checks across up to `31+` concurrent tracks so track badges (`T-10`..`T-31`, `M-1`) never clip or overlap.

#### 12. Monotonic Device Clock Anchoring (`SessionClock`) & Seek Frame Synchronization (`VideoSeekSynchronizer`)
- **Where Implemented:** `android/.../ui/viewmodel/ParkingSessionViewModel.kt`, `android/.../ui/components/VideoPlaybackSynchronizer.kt`.
- **Working Principle:** Anchors elapsed parking session display to `(serverTimeEpochMs - clockSnapshotMs)` + `SystemClock.elapsedRealtime()` so changing system wall clock cannot skew timers (freezing safely across reboot snapshots). `VideoSeekSynchronizer` switches Android `VideoView` underlying `MediaPlayer` to `SEEK_CLOSEST` (API 26+) and coalesces rapid scrubber drags via `setOnSeekCompleteListener` callbacks so video frame and BayMap historical timeline remain aligned.

---

## 5. Detailed Module Analysis

### 5.1 Backend Modules (`backend/app/`)

| Module Path | Purpose & Functionality | Key Symbols / Implementation | Dependencies | Status |
|---|---|---|---|---|
| `backend/app/main.py` | FastAPI app factory, permissive CORS middleware (`*`), router mounting (15 routers), startup recovery + 15s scheduler spawn | `app`, `root()`, `health_check()`, `run_startup_recovery()` | All route modules, `payment_service`, `scheduler_service` | **Implemented** (CORS `["*"]` + deprecated `on_event` warning) |
| `backend/app/core/config.py` | Centralized `pydantic-settings` config & prod secret validation | `Settings`, `validate_environment_and_secrets()`, `settings` | `.env`, `pydantic-settings` | **Implemented** (`SECRET_KEY` / `AI_SERVICE_API_KEY` not checked in prod validator) |
| `backend/app/core/security.py` | Direct `bcrypt` hashing (72B cap) & HS256 JWT mint/decode | `get_password_hash`, `verify_password`, `create_access_token`, `decode_access_token` | `bcrypt`, `python-jose` | **Implemented** |
| `backend/app/core/dependencies.py` | FastAPI auth, optional auth, admin RBAC, AI key `hmac.compare_digest` check | `get_current_user`, `get_optional_current_user`, `get_current_active_admin`, `verify_ai_service_key` | `security.py`, `User` | **Implemented** (`get_optional_current_user` lacks `try/except` on `int(sub)`) |
| `backend/app/database/session.py` | SQLite WAL + FK pragmas or PostgreSQL engine + explicit `BEGIN IMMEDIATE` context manager | `engine`, `SessionLocal`, `get_db()`, `immediate_transaction(db)` | SQLAlchemy, `config` | **Implemented** |
| `backend/app/database/base.py` & `models/entities.py` | 15 ORM models + 8 enums | `User`, `Mall`, `Floor`, `ParkingZone`, `ParkingSlot`, `Camera`, `CameraSlotMapping`, `Vehicle`, `Reservation`, `ParkingSession`, `Payment`, `PaymentWebhook`, `OccupancyLog`, `Notification`, `AuditLog` | `Base` | **Implemented** (`PaymentWebhook` omitted in `models/__init__.py`) |
| `backend/app/schemas/schemas.py` | Pydantic request/response contracts (including simulated barrier disclaimers) | `Token`, `BookingPolicyResponse`, `FloorSlotsResponse`, `SlotAvailabilityResponse`, `RecommendationResponse`, `ReservationResponse`, `ActiveSessionDetailResponse`, `PaymentInitiate/Verify`, `SpaceDiscovery*`, `OccupancyReplay*`, `ManualVehicleTrack*` | `pydantic` v2 | **Implemented** (uses class `Config` instead of `ConfigDict`) |
| `backend/app/websocket/manager.py` | Dual-channel WS fan-out (`/ws/parking` sanitized, `/ws/admin` `mall_id` scoped) | `ConnectionManager`, `ws_manager`, `AdminConnection`, `PUBLIC_PARKING_EVENT_KEYS` | `fastapi.WebSocket` | **Implemented** |
| `backend/app/services/ai_ingestion_service.py` | Validates live AI event timestamps/confidence/states and authorizes `CameraSlotMapping` | `validate_frame_timestamp`, `validate_confidence`, `validate_occupancy_state`, `resolve_and_authorize_camera_slot` | `Camera`, `ParkingSlot`, `CameraSlotMapping` | **Implemented** |
| `backend/app/services/occupancy_freshness_service.py` | Degrades stale manual overrides (`>900s`) and offline/timed-out cameras (`>60s`) to `UNKNOWN` | `compute_effective_slot_states`, `persist_slot_freshness_expiry_if_needed`, `transition_camera_slots_to_unknown`, `slot_has_active_protection` | `Camera`, `OccupancyLog`, `ParkingSession`, `Reservation` | **Implemented** |
| `backend/app/services/availability_service.py` | Half-open `[start, end)` overlap queries, 15m hold exclusion, active session end projection, batch floor counts | `interval_blocking_reservation_clause`, `session_blocks_interval`, `is_slot_bookable`, `check_slot_interval_availability`, `fetch_slot_polygons` | `occupancy_freshness_service` | **Implemented** |
| `backend/app/services/recommendation.py` | Deterministic 0–100 bay scoring (`EV`, `accessible`, entrance proximity, vehicle size) | `evaluate_slot_eligibility`, `get_parking_recommendations` | `availability_service`, `occupancy_freshness_service` | **Implemented** |
| `backend/app/services/reservation_service.py` | Atomic booking hold/confirm inside `immediate_transaction`, fee math, conflict check, hold cancel | `create_reservation`, `cancel_reservation` | `availability_service`, `immediate_transaction` | **Implemented** |
| `backend/app/services/qr_service.py` | Salted SHA-256 QR token generation (`PKSM-{code}-{16hex}`) | `generate_secure_qr_token` | `secrets`, `hashlib` | **Implemented** (DB lookup token, not JWT/HMAC) |
| `backend/app/services/parking_service.py` | Entrance QR validation (replay guard via `AuditLog`), check-in, checkout + penalty + slot release | `validate_entrance_qr`, `validate_qr_and_check_in`, `process_check_out` | `penalty_service`, `immediate_transaction` | **Implemented** (software barrier simulation only) |
| `backend/app/services/penalty_service.py` | `Decimal` `ROUND_HALF_UP` grace + overstay interval calculation | `PenaltyCalculationResult`, `calculate_overstay_penalty`, `calculate_session_overstay` | `Mall`, `ParkingSession` | **Implemented** |
| `backend/app/services/payment_service.py` | `httpx` Razorpay REST client, HMAC-SHA256 verification, webhook Cases A–F, startup recovery | `RazorpayService`, `razorpay_service`, `process_webhook_event`, `recover_pending_webhooks`, `recover_stuck_payment_attempts` | `httpx`, `Payment`, `PaymentWebhook` | **Implemented** (verified via mocks; paused in Android/demo) |
| `backend/app/services/scheduler_service.py` | 15s async background loop for camera heartbeat reaping & overstay alerts | `FacilitySchedulerState`, `reap_camera_heartbeats`, `monitor_active_overstays`, `scheduler_background_loop` | `freshness_service`, `penalty_service`, `ws_manager` | **Implemented** (`_sent_milestones` in-memory only) |
| `backend/app/services/space_discovery_service.py` | Isolated chunked/multipart upload, magic-byte/probe validation, 2-worker CV discovery, draft/approve/publish | `SpaceDiscoveryService`, `resolve_safe_storage_path`, `handle_video_upload`, `fork_manual_map_from_job`, `publish_draft` | `ai.evaluation.space_discovery`, `immediate_transaction` | **Implemented** |
| `backend/app/services/occupancy_replay_service.py` | 1-worker offline replay executor (`AUTOMATIC`/`MANUAL`/`HYBRID`), manual track JSON CRUD, timestamp snapshots | `OccupancyReplayService`, `save_manual_tracks`, `start_replay`, `get_replay_snapshot` | `ai.evaluation.occupancy_replay` | **Implemented** |
| `backend/seed.py` | CLI demo data seeder (`mall`, 3 floors, 21 slots, 2 cameras, 3 users, 1 reservation) | `seed_db()` | ORM models, `security.py` | **Broken** (syntax error at lines 79–83) |

### 5.2 AI & Computer Vision Modules (`ai/`)

| Module Path | Purpose & Functionality | Key Symbols / Implementation | Dependencies | Status |
|---|---|---|---|---|
| `ai/detector.py` | Thread-safe cached YOLOv8n inference, 4-class COCO filtering, IoU deduplication, OpenCV Canny fallback | `YOLOVehicleDetector`, `Detection`, `DetectionResult`, `resolve_yolo_weights_path` | `ultralytics`, `torch`, `cv2`, `numpy` | **Implemented** |
| `ai/tracker.py` | Custom 8D Kalman + 2-stage LAPJV/greedy ByteTrack with class voting and ground-contact kinematics | `ByteTrackVehicleTracker`, `_TrackState`, `TrackedDetection`, `_compute_cost_matrix_vectorized` | `cv2`, `numpy`, optional `lap` | **Implemented** (`id_switches` property unused; IoU threshold clamped `>=0.90`) |
| `ai/polygon_matcher.py` | Ground-contact point, lower-chassis footprint, 5-pt probe, FG `absdiff` mask, 1-to-1 scoring & temporal hysteresis | `MultiFrameSlotMatcher`, `associate_vehicles_to_slots`, `compute_vehicle_reference_geometry`, `extract_vehicle_foreground_mask` | `cv2`, `numpy`, `detector` | **Implemented** |
| `ai/mapping_loader.py` | Loads DB `CameraSlotMapping` polygons & enforces floor/mall integrity | `load_validated_camera_mappings`, `ValidatedCameraContext` | `backend.app.*`, `sqlalchemy` | **Implemented** |
| `ai/camera_service.py` | Continuous camera/simulator loop + HTTP MJPEG server (`:8001`) posting occupancy events | `AICameraService`, `ParkingFootageSimulator`, `CameraStreamHandler` | `detector`, `polygon_matcher`, `mapping_loader`, `requests` | **Implemented** (uses legacy `use_tracked_association=False`; `Dockerfile` omits `backend/`) |
| `ai/demo_video_generator.py` | Generates synthetic lot evaluation clips | `create_clean_overhead_video`, `create_clean_oblique_video`, `create_moving_camera_video` | `cv2`, `numpy` | **Implemented** |
| `ai/evaluation/video_replay.py` | Video integrity validation, ISOBMFF rotation parsing, VFR detection, deterministic `grab`/`retrieve` replay | `probe_video`, `VideoReplayer`, `VideoProperties` | `cv2`, `numpy` | **Implemented** |
| `ai/evaluation/space_discovery.py` | Classical CV parking-bay discovery (suitability/KLT, LAB chroma, Top-Hat, Hough+LSD, row graph, IRLS, pitch, quad synthesis, deliverable PNGs) | `discover_parking_spaces_from_video`, `analyze_video_suitability`, `extract_white_line_response`, `_cluster_spatial_rows`, `save_discovery_deliverables` | `cv2`, `numpy`, `detector`, `polygon_matcher` | **Implemented** |
| `ai/evaluation/occupancy_replay.py` | Offline multi-mode replay engine (`AUTOMATIC`/`MANUAL`/`HYBRID`), manual track interpolation & deduplication, snapshot seek | `run_occupancy_replay`, `normalize_and_validate_manual_tracks`, `interpolate_manual_track_at_timestamp`, `reconstruct_states_at_timestamp` | `video_replay`, `detector`, `tracker`, `polygon_matcher` | **Implemented** |
| `ai/evaluation/annotation.py` | Validates video GT manifests (`boxes_annotated`, occluded intervals, track IDs, transitions) | `load_annotation_manifest`, `AnnotationManifest` | Python stdlib `json` | **Implemented** |
| `ai/evaluation/metrics.py` | Symmetric occupancy confusion matrices, detection localization vs classification P/R/F1, chronological 1-to-1 transition matching | `compute_occupancy_metrics`, `compute_detection_metrics`, `evaluate_bay_predictions` | Python stdlib, `math` | **Implemented** |
| `ai/evaluation/tracking_eval.py` | Computes `MOTA`, optimal `IDF1`, ID switches, fragmentations, association P/R | `evaluate_replay_against_three_tasks`, `ThreeTaskEvaluation` | `tracker._solve_linear_assignment` | **Implemented** |
| `ai/evaluation/bay_gt_eval.py` | Rasterized polygon IoU evaluation partitioned into clearly visible vs partially occluded bays | `evaluate_predictions_against_gt`, `compute_polygon_iou` | `cv2`, `numpy` | **Implemented** |
| `ai/evaluation/tracking_benchmark.py` | End-to-end 3-task benchmark harness + CPU/RSS profiling + video/storyboard overlay renderer | `run_full_tracking_benchmark`, `_render_timeline_visuals` | `occupancy_replay`, `tracking_eval`, `bay_gt_eval`, `psutil` | **Implemented** |
| `ai/evaluation/visual_diagnostics.py` | Generates 10-stage high-res diagnostic PNG pipelines & per-bay CSV/JSON tables | `generate_video_visual_diagnostics`, `run_visual_validation_suite` | `space_discovery`, `bay_gt_eval`, `cv2` | **Implemented** |
| `ai/evaluation/runner.py`, `reporting.py`, `eval_camera.py` | Offline replay benchmark runner, markdown/CSV report generator, and CLI camera harness | `EvaluationRunner`, `generate_markdown_report`, `run_camera_evaluation` | `video_replay`, `metrics`, `polygon_matcher` | **Implemented** |

### 5.3 Android Modules (`android/app/src/main/kotlin/com/parksmart/app/`)
- **Entry & Navigation (`3 files`):** `MainActivity.kt` (edge-to-edge UI + API 33 `POST_NOTIFICATIONS` request), `NavigationKeys.kt` (`15` `@Serializable NavKey` routes), `Navigation.kt` (`SharedTransitionLayout`, `MainNavigation` Nav3 backstack, `enforceRoleBackStackGuard`, lifecycle WS bind, bottom bar).
- **Data, Network, Auth & WS (`16 files`):**
  - Local: `AuthTokenManager.kt` (`EncryptedSharedPreferences` AES256 + fallback prefs, `SessionLifecycleListener`).
  - Remote: `EndpointConfigValidator.kt`, `NetworkClient.kt` (standard 15/20/15s & streaming 30/120/180s OkHttp clients, 401 auto-logout interceptor, debug endpoint prefs), `ParkSmartApiService.kt` (25 endpoints), `AdminApiService.kt` (27 endpoints), `Dto.kt`, `AdminDto.kt`, `ParkingWebSocketClient.kt` (Bearer WS + 20s ping + exponential backoff), `WebSocketSessionManager.kt`.
  - Domain & Repos: `Models.kt`, `TimeSlotBookingHelpers.kt` (IST interval math + `computeFloorSpatialBounds`), `ParkSmartRepository.kt` (1,371 lines), `AdminRepository.kt` (518 lines).
  - Unused Template Remnants: `DataRepository.kt`, `MockDataRepository.kt` (isolated non-prod).
- **Notifications (`5 files`):** `NotificationHelper.kt`, `NotificationDeliveryEvaluator.kt`, `NotificationPreferences.kt`, `NotificationScheduler.kt`, `NotificationWorker.kt`.
- **Theme & Motion (`8 files`):** `Color.kt`, `Theme.kt`, `ParkingReferenceTokens.kt`, `Type.kt`, `Shape.kt`, `Spacing.kt`, `Elevation.kt`, `Motion.kt` (curves, springs, `rememberReducedMotionEnabled`, `rememberLifecycleActive`, `BayPilotOccupancyRing`, `BayPilotScanningOverlay`, `BayPilotQrLaserScanner`, route/tab choreography).
- **Reusable UI Components (`16 files`):** `SpatialParkingMap.kt`, `PreservedPolygonBayMap.kt`, `StructuredFacilityLayout.kt`, `TrackingLabelPlacement.kt`, `VideoPlaybackSynchronizer.kt`, `FloorSelector.kt`, `BookingConfirmationSheet.kt`, `ReservationSuccessScreen.kt`, `ParkSmartButtons.kt`, `ParkSmartCard.kt`, `ParkSmartTextField.kt`, `CommonComponents.kt`, `ParkSmartModals.kt`, `ParkSmartStates.kt`, `ParkSmartStatusBadge.kt`, `ParkSmartShowcasePreview.kt`.
- **ViewModels (`14 files`):** `ViewModelFactory.kt`, `SplashViewModel.kt`, `AuthViewModel.kt`, `HomeViewModel.kt`, `MallDetailViewModel.kt`, `ParkingLayoutViewModel.kt`, `BookingsViewModel.kt`, `ParkingSessionViewModel.kt` (`SessionClock`, `ActiveSessionSnapshotStore`), `EntranceSimulationViewModel.kt`, `ProfileViewModel.kt`, `VehicleViewModel.kt`, `NotificationViewModel.kt`, `PaymentHistoryViewModel.kt`, `AdminViewModel.kt` (2,420 lines). *(Plus unused `MainScreenViewModel.kt`.)*
- **Screens (`17 files`):** `SplashScreen.kt`, `AuthScreen.kt`, `HomeScreen.kt`, `MallDetailScreen.kt`, `ParkingLayoutScreen.kt`, `BookingsScreen.kt`, `ActiveSessionScreen.kt`, `CheckoutSummaryScreen.kt`, `EntranceSimulationScreen.kt`, `ProfileScreen.kt`, `VehicleManagementScreen.kt`, `NotificationScreen.kt`, `PaymentHistoryScreen.kt`, `SettingsScreen.kt`, `AdminRestrictedScreen.kt`, `AdminPortalScreen.kt` (3,961 lines), `AdminNewMapWorkspace.kt` (1,764 lines). *(Plus unused `ui/main/MainScreen.kt`.)*

### 5.4 Web Frontend Modules (`frontend/src/`)
- **Core (`6 files`):** `main.tsx`, `App.tsx`, `AuthContext.tsx`, `types/index.ts`, `types/spaceDiscovery.ts`, `utils/polygonGeometry.ts`.
- **Services & Hooks (`5 files`):** `services/api.ts` (REST client, hardcoded `127.0.0.1:8000/api`), `services/spaceDiscoveryApi.ts` (XHR single-shot upload + replay API), `services/adminQueryKeys.ts`, `hooks/useParkingWebSocket.ts` (unauth `/ws/parking`), `hooks/useAdminWebSocket.ts` (in-band auth `/ws/admin`).
- **Customer Web UI (`10 files` — earlier MVP):** `HomePage.tsx`, `MallDiscoveryPage.tsx`, `ReservationsPage.tsx`, `Navbar.tsx`, `AuthModal.tsx`, `ParkingMap.tsx`, `ReservationModal.tsx`, `QRAccessModal.tsx` (`QRCodeSVG`), `ActiveSessionWidget.tsx`.
- **Admin Web UI (`17 files` — active 13-tab console):** `AdminDashboardPage.tsx`, `AdminProtectedRoute.tsx`, `FacilitySelector.tsx`, `ExecutiveOverviewView.tsx`, `MultiMallView.tsx`, `FloorBayLayoutView.tsx`, `CCTVCameraCenterView.tsx`, `SpaceDiscoveryView.tsx`, `SpaceDiscoveryCanvas.tsx`, `OccupancyPlaybackPanel.tsx`, `ReservationManagementView.tsx`, `ActiveSessionsView.tsx`, `FinancialAnalyticsView.tsx`, `CustomerVehicleView.tsx`, `GateOperationsView.tsx`, `AlertsCenterView.tsx`, `AuditTrailView.tsx`, `SystemHealthView.tsx`.

---

## 6. Database and Data Management

### 6.1 Database Engine, Configuration & Active vs. Stale Files
- **Engine:** Primary runtime DB is **SQLite 3** (`DATABASE_URL = "sqlite:///./parksmart.db"`), configured in `backend/app/database/session.py` with `isolation_level=None`, `PRAGMA journal_mode=WAL`, `PRAGMA busy_timeout=10000`, `PRAGMA synchronous=NORMAL`, and `PRAGMA foreign_keys=ON`. PostgreSQL (`psycopg2-binary 2.9.13` / `postgres:16-alpine`) is configured in `docker-compose.yml` and supported conditionally in `session.py`.
- **CRITICAL File Path Quirk:**
  - **Active Populated Production Baseline:** `C:\Users\prane\Downloads\Parksmart\parksmart.db` (`4,030,464` bytes, SHA-256 `D00231A094ED01D927F1FD7D8441D43366E674D84226A9E38B308EF20E65B749`, Alembic `b74c19e83f21`).
  - **Empty Trap File:** `C:\Users\prane\Downloads\Parksmart\backend\parksmart.db` (`0` bytes, `0` tables). Starting Uvicorn with working directory `backend/` instead of repo root opens the 0-byte file!
  - **Isolated Exhibition Runtime DB:** Cloned via `sqlite3.Connection.backup()` to `%TEMP%\baypilot_exhibition_runtime\exhibition_demo.db` by `scripts/start_exhibition_demo.ps1`, plus synthetic annex floor `L4`.

### 6.2 Observed Production `parksmart.db` Table Inventory & Row Counts
Verified read-only on `2026-12-10` (`file:parksmart.db?mode=ro`):

| Table Name | ORM Class (`entities.py`) | Live Row Count | Primary Purpose |
|---|---|---:|---|
| `alembic_version` | *(Alembic system)* | 1 | Active schema head: `b74c19e83f21` |
| `users` | `User` | 14 | Customer and admin accounts (`bcrypt` hashes) |
| `malls` | `Mall` | 2 | Multi-facility configs, pricing, overstay & refund rules |
| `floors` | `Floor` | 5 | Mall floor metadata & cached slot counts |
| `parking_zones` | `ParkingZone` | 2 | Optional zone groupings (`standard`/`ev`/etc.) |
| `parking_slots` | `ParkingSlot` | 54 | Authoritative parking bays (`physical_status`, spatial rect) |
| `cameras` | `Camera` | 2 | Camera metadata, heartbeat timestamps, confidence thresholds |
| `camera_slot_mappings` | `CameraSlotMapping` | 3 | Normalized bay polygon JSON linked `(camera_id, slot_id)` |
| `vehicles` | `Vehicle` | 22 | Customer-owned vehicles & plates |
| `reservations` | `Reservation` | 28 | Time-window bookings, holds, QR tokens, refund/payment status |
| `parking_sessions` | `ParkingSession` | 23 | Physical entry/exit records & accrued overstay penalties |
| `payments` | `Payment` | 59 | Prepaid reservation + checkout + simulated penalty ledger |
| `payment_webhooks` | `PaymentWebhook` | 48 | Razorpay webhook event idempotency & retry log |
| `occupancy_logs` | `OccupancyLog` | 24,976 | Historical `AI_YOLO` & `MANUAL_OVERRIDE` state transitions |
| `notifications` | `Notification` | 171 | User alerts & in-app notifications |
| `audit_logs` | `AuditLog` | 430 | Security/admin override, gate validation, & webhook audit trail |

### 6.3 Entity-Relationship Diagram

```mermaid
erDiagram
    users ||--o{ vehicles : owns
    users ||--o{ reservations : makes
    users ||--o{ parking_sessions : occupies
    users ||--o{ payments : pays
    users ||--o{ notifications : receives
    users ||--o{ audit_logs : triggers

    malls ||--o{ floors : contains
    malls ||--o{ cameras : houses

    floors ||--o{ parking_zones : groups
    floors ||--o{ parking_slots : has
    floors ||--o{ cameras : monitors

    parking_zones ||--o{ parking_slots : assigns

    parking_slots ||--o{ camera_slot_mappings : mapped_by
    parking_slots ||--o{ reservations : booked_for
    parking_slots ||--o{ parking_sessions : occupied_in
    parking_slots ||--o{ occupancy_logs : history

    cameras ||--o{ camera_slot_mappings : defines
    cameras ||--o{ occupancy_logs : detects

    vehicles ||--o{ reservations : used_in
    vehicles ||--o{ parking_sessions : parked_in

    reservations ||--o{ parking_sessions : fulfills
    reservations ||--o{ payments : settled_by
    parking_sessions ||--o{ payments : charged_in
```

### 6.4 Key Fields, Constraints & Migration History
- **Unique & Composite Constraints:**
  - `floors`: `UniqueConstraint("mall_id", "floor_code", name="uq_mall_floor_code")`.
  - `parking_slots`: `UniqueConstraint("floor_id", "slot_code", name="uq_floor_slot_code")`.
  - `camera_slot_mappings`: `UniqueConstraint("camera_id", "slot_id", name="uq_camera_slot")`.
  - `reservations`: Composite index `idx_reservation_slot_time (slot_id, start_time, end_time, status)`; unique `reservation_code`, `qr_token`; **partial unique index** (`WHERE gateway_order_id IS NOT NULL`) added in Alembic `b74c19e83f21`.
  - `payment_webhooks`: PK `event_id`.
- **Alembic Migration Trail (`backend/alembic/versions/`):**
  1. `f66049408ad0_initial_tables.py` (14 tables; `payments.session_id` `NOT NULL UNIQUE`).
  2. `3a1b4c7d9e2f_add_mall_pricing_policy.py` (7 non-null `malls` pricing/overstay/refund policy columns with `Numeric(10,2)` / `Numeric(5,2)`).
  3. `b74c19e83f21_payment_session_reservation_phase2.py` (`HEAD`): SQLite `batch_alter_table(..., recreate='always')` dropping `uq_payments_session_id`, making `payments.session_id` nullable, adding `reservation_id`, `payment_reference`, `payment_purpose`, `gateway*`, `metadata`; adding reservation payment/refund columns; adding 9 overstay/barrier columns to `parking_sessions`; creating `payment_webhooks`.
- **Schema vs. ORM Discrepancies:**
  1. Alembic `b74c19e83f21` dropped `uq_payments_session_id` without creating `ix_payments_session_id` even though `entities.py` defines `index=True` on `Payment.session_id`.
  2. `reservations.gateway_order_id` is a partial unique index in Alembic (`WHERE gateway_order_id IS NOT NULL`) vs. full `unique=True` in ORM `entities.py`.
  3. `main.py` never runs `Base.metadata.create_all()`; deploying on an empty DB requires `alembic upgrade head`.

---

## 7. Frontend and Backend Implementation

### 7.1 Complete Backend REST & WebSocket API Reference (78 Endpoints Across 14 Routers + Main)

| Prefix / Router | Endpoint & Method | Auth Requirement | Handler / Purpose |
|---|---|---|---|
| `/` (`main.py`) | `GET /`, `GET /health` | Public | Root metadata & health probe |
| `/api/auth` | `POST /register` (201), `POST /login` | Public | Customer-only registration, JWT issuance (`UserResponse` / `Token`) |
| `/api/auth` | `GET /me`, `PUT /me`, `GET/POST /vehicles`, `PUT/DELETE /vehicles/{id}` | JWT (`get_current_user`) | Profile CRUD + idempotent vehicle plate management (409 if active session/res) |
| `/api/malls` | `GET /`, `GET /{mall_id}`, `GET /{mall_id}/booking-policy`, `GET /{mall_id}/floors` | Public | Live facility summaries, floor breakdowns, & booking policy |
| `/api/floors` | `GET /{floor_id}` | Public | Single floor effective availability (`compute_single_floor_availability`) |
| `""` (`slots.py`) | `GET /api/floors/{floor_id}/slots`, `GET /api/slots/{slot_id}/availability`, `GET /api/slots/{slot_id}` | Optional JWT / Public | Polygons, time-window reserved markers (`is_own_booking`), interval availability |
| `/api/parking` | `GET /recommendations` | Public | Top scored bay + alternatives (`get_parking_recommendations`) |
| `/api/reservations` | `POST /` (201), `GET /`, `GET /{id}`, `POST /{id}/cancel`, `GET /{id}/qr` | JWT + Owner/Admin | Hold booking, list/detail, hold cancel, paid-only QR retrieval (403 unpaid) |
| `/api/parking` | `POST /validate-entrance-qr`, `POST /check-in`, `POST /check-out`, `POST /sessions/{id}/checkout`, `GET /sessions`, `GET /sessions/active` | JWT + Owner/Admin | Entrance replay-protected QR verification, check-in/out, active session & overstay fee |
| `/api/payments` | `POST /initiate`, `POST /verify`, `GET /history` | JWT + Owner | Order creation, HMAC capture verify, unified payment ledger |
| `/api/payments` | `POST /webhook` | `X-Razorpay-Signature` HMAC | Idempotent payment webhook state transitions |
| `/api/payments` | `POST /recovery/webhooks`, `POST /recovery/stuck-payments` | **NONE** *(Gap)* | Pending webhook retry & stuck order reconciliation |
| `/api/notifications` | `GET /`, `PATCH /{id}/read`, `PATCH /read-all` | JWT + Owner | Alert center inbox & bulk read marker |
| `/api/cameras` | `GET /`, `GET /{id}`, `POST /` (201), `PUT /{id}`, `POST /{id}/mappings` | Admin JWT | Camera CRUD, offline quarantine trigger, polygon mapping registration |
| `/api/ai` | `POST /occupancy-events`, `POST /batch-events` | `X-AI-API-Key` | Real-time AI slot updates protected from maintenance/sessions/stale frames |
| `/api/ai` | `GET /detections`, `GET /live-snapshot`, `GET /live-feed` | **Public** *(Gap)* | Recent `OccupancyLog` items, JPEG snapshot, MJPEG stream (`ai/latest_frame.jpg`) |
| `/api/admin` | `GET /dashboard`, `/analytics`, `/malls`, `/malls/{id}`, `/floors`, `/slots`, `/slots/{id}`, `PUT /slots/{id}/status`, `GET /sessions`, `/cameras`, `POST /cameras/{id}/reap`, `GET /financials`, `/alerts`, `POST /alerts/{id}/acknowledge`, `GET /gates`, `/system-health`, `/reservations`, `/audit-logs`, `/users` | Admin JWT | 19 admin routes covering telemetry, bay overrides + audit log, camera reaper, financials (`SIMULATED` separated), alerts, & health |
| `/api/admin/space-discovery` | `GET /config`, `/jobs`, `POST /upload`, `POST /upload/init`, `PUT /upload/{id}/chunk`, `POST /upload/{id}/complete`, `DELETE /upload/{id}`, `POST /jobs/{id}/fork-manual-map`, `POST /jobs/{id}/retry`, `GET /jobs/{id}/frame`, `POST /jobs/{id}/analyze`, `GET /jobs/{id}`, `POST /jobs/{id}/cancel`, `GET /jobs/{id}/video` (HTTP 206 Range), `GET /jobs/{id}/artifacts/{key}`, `POST /jobs/{id}/validate-polygon`, `GET/POST /jobs/{id}/draft`, `POST /jobs/{id}/approve`, `POST /jobs/{id}/publish` | Admin JWT + Job Owner | Video upload, CV space discovery, manual map forking, quad validation, draft review/approve, production DB publish |
| `/api/admin/space-discovery` | `GET/PUT/POST /jobs/{id}/manual-tracks`, `DELETE .../manual-tracks/{track_id}`, `POST /jobs/{id}/occupancy-replay`, `GET /jobs/{id}/occupancy-replays`, `GET /.../occupancy-replay/{rid}`, `.../timeline`, `.../snapshot`, `.../cancel` | Admin JWT + Job Owner | Manual keyframe track CRUD + `AUTOMATIC`/`MANUAL`/`HYBRID` offline replay + timestamp snapshot lookup |
| WebSockets (`ws.py`) | `WS /ws/parking`, `/api/ws/parking`, `WS /ws/admin`, `/api/ws/admin` | Public WS / Admin JWT (`?token=` or in-band `AUTHENTICATE`) | Live bay status updates (`PUBLIC_PARKING_EVENT_KEYS` only) & `mall_id`-scoped admin broadcasts |

### 7.2 Android Implementation vs. Web Implementation Parity
- **Android (`com.parksmart.app`):**
  - **Customer Interface (14 screens):** Animated `SplashScreen`, Graphite+Platinum `AuthScreen` (with animated password strength bar + validation shake), `HomeScreen` (occupancy hero cockpit + search/EV/ADA/avail filters + active pass/session banners), `MallDetailScreen` (availability & floor picker), `ParkingLayoutScreen` (`SpatialParkingMap`/`StructuredFacilityLayout`/`PreservedPolygonBayMap`, interval pickers via `BookingMonthlyCalendar` + `StartTimeRuler`, vehicle compatibility), `ReservationSuccessScreen`, `BookingsScreen` (`ActiveFastPassCard`, `HoldPassCard` countdown), `ActiveSessionScreen` (`SessionClock` monotonic timer), `CheckoutSummaryScreen` (software simulation notice), `EntranceSimulationScreen`, `ProfileScreen`, `VehicleManagementScreen`, `NotificationScreen`, `PaymentHistoryScreen`, `SettingsScreen`.
  - **Admin Interface (3 screens, multi-tab):** `AdminRestrictedScreen` role gate -> `AdminPortalScreen` (`AI_SETUP` Graphite telemetry hero, `NEW_MAP`, `REVIEW_PUBLISH`, `PARKING_LAYOUT`, `REPLAY` split-pane synchronized VideoView + BayMap + ByteTrack/Manual/Hybrid diagnostics, `INVENTORY` manual overrides with audit dialog) + `AdminNewMapWorkspace` (unlimited 4-corner quadrilateral drawing, undo/redo, overlap guard, submit -> preview/monitor).
  - **QR Limitation Observed:** Both `BookingsScreen.kt` and `ReservationSuccessScreen.kt` render Material `Icons.Default.QrCode2` with `BayPilotQrLaserScanner` overlay rather than generating a scannable matrix QR bitmap from `qrToken` (unlike Web's `qrcode.react` `QRCodeSVG`).
- **Web Frontend (`frontend/`):**
  - **Admin Console (`AdminDashboardPage.tsx`, 13 views):** Active, well-structured React Query + WebSocket console covering Executive Overview (Recharts + live MJPEG stream), Multi-Mall KPIs, Floor Layout + Override Drawer, CCTV Heartbeat Reaper, Space Discovery SVG editor + `<video>` Occupancy Playback, Reservations, Sessions, Financials, Customers, Gates, Alerts, Audit Trail, System Health. Missing chunked upload, `approve`/`publish`, `NEW_MAP`, and Manual/Hybrid track editing (all present in Android).
  - **Customer Web UI (`HomePage`, `MallDiscoveryPage`, `ReservationsPage`):** Older pre-BayPilot interface with hardcoded plate `'KA 03 MH 4921'`, fixed `1–4 hrs` duration, missing `/vehicles`/`/payments/history`/`/notifications`, unauthenticated `/ws/parking`, and an `UNKNOWN`-bay selection bug in `ParkingMap.tsx`.

---

## 8. AI and Machine Learning Implementation

### 8.1 Model Identity, Weights & Training vs. Inference Classification

| Component | Exact Model / Method | Trained / Pretrained / Heuristic | Exact File / Weights / Parameters |
|---|---|---|---|
| **Object Detection** | **YOLOv8n** (`ultralytics 8.4.208`, `torch 2.15.0` CPU) | **Pretrained COCO Inference Only** (0 custom training scripts in repo) | `ai/models/yolov8n.pt` (6,549,796 B; SHA-256 `F59B3D833E2FF32E194B5BB8E08D211DC7C5BDF144B90D2C8412C47CCFC83B36`); classes `{2: car, 3: motorcycle, 5: bus, 7: truck}`; default `conf=0.35`, replay `conf=0.25`, stage-2 probe `0.10`, dedup `IoU >= 0.55` |
| **Vehicle Tracking** | **Custom 2-Stage ByteTrack** (`ByteTrackVehicleTracker`) | **Deterministic Signal Processing & Linear Assignment** (not `model.track()`) | `cv2.KalmanFilter(8, 4)` + `lap.lapjv` / greedy fallback; `track_buffer=5.0s / max(min_frames, 30)`, `min_hits=2`, ground-contact EMA speed (`> 0.025 norm/s`) |
| **Bay Mapping Discovery** | **Classical OpenCV / NumPy Geometric Pipeline** (`space_discovery.py`) | **Classical CV / Unsupervised Heuristics Only** (NO `sklearn`, `DBSCAN`, `KMeans`, `shapely`) | Shi-Tomasi + KLT RANSAC alignment, LAB chroma mask (`> 26`), Top-Hat + CLAHE, temporal median (`support >= 0.45`), `YOLOVehicleDetector(0.25)` static car suppression, Hough+LSD, PCA merge, DFS row components, 5-iter IRLS + `polyfit` |
| **Vehicle-to-Bay Association** | **Ground-Contact Footprint + Temporal State Machine** (`polygon_matcher.py`) | **Geometric & Temporal Heuristic** | `gc=(cx, y1+0.80h)`, 5-pt wheel probe (`>=40%`), foreground `absdiff >= 22`, 1-to-1 primary claim (`>=0.18`), stationary entry gate, hysteresis window `3` (replay) / `8` (live) |
| **Manual & Hybrid Tracks** | **Linear Keyframe Interpolation & Suppression** (`occupancy_replay.py`) | **Deterministic Interpolation + Rules** | Linear box interp across keyframes, exit cutoff, AI suppression on `replaces_track_id`, `IoU >= 0.30`, or centroid `<= 0.055` |
| **Fallback Detector** | **OpenCV Canny Contours** (`detector.py`) | **Classical Heuristic Fallback** (`reliable=False`, `STATUS_UNCERTAIN`) | Blur + Canny `(40, 140)` + `RETR_EXTERNAL` (`area > 1000`, `0.3 <= w/h <= 3.0`) triggered only if YOLO weights load fails |

### 8.2 Recorded Accuracy, Tracking & Latency Measurements (`ai/evaluation/results/`)
*(Strictly distinguishing dataset categories from `tracking_benchmark_report.json`, `visual_validation_summary.json`, `DIAGNOSTIC_REPORT.md`, and `whatsapp_smoke_20261125/`):*

| Dataset / Benchmark | Footage Type | Detection (P / R / F1) | Space Discovery (P / R / Mean IoU) | Tracking (GT / Pred Veh, IDSW, Frag, MOTA, IDF1) | Bay Association & Occupancy Transitions | Observed Latency / Throughput |
|---|---|---:|---:|---:|---|---|
| **`gemini_car_entry_parking.mp4`** (1280×720, 24fps, 60 sampled @ 6fps, `imgsz=640`) | Generative AI Video | `1.000 / 1.000 / 1.000` (8 keyframes: TP=7, FP=0, FN=0) | *(12 approved GT bays reused)* | `1 / 1`, `IDSW=0`, `Frag=0`, `MOTA=1.000`, `IDF1=1.000` | Assoc P/R `1.0 / 1.0`; **1/1** `OCCUPIED` (`DRAFT-F12`, 9.0s), `0` false occ/avail; `passed=true` | `2.046 FPS` (29.33s; `yolo=193.9ms`, `decode/oh=257.9ms`, `fg=32.7ms`, peak traced `152.5 MB`) *(Prior pre-opt baseline: `0.908 FPS`)* |
| **`WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4`** (546×360, 29.97fps, 274 sampled @ 5.99fps, `imgsz=960`) | Real Low-Res CCTV | `0.8857 / 0.9627 / 0.9226` (7 keyframes: TP=155, FP=20, FN=6) | `19` preds: `11/31` matched, `P=0.5789`, `R=0.3548`, `mIoU=0.7874` (Clear: `4/7`, `mIoU=0.9635`) | `25 / 31`, `IDSW=3`, `Frag=2`, `TrackCons=0.9733`, `MOTA=0.8199`, `IDF1=0.9107` | Assoc P/R `0.8819 / 0.8682`; `1` matched + **`17` false OCCUPIED**, `1` matched + **`16` false AVAILABLE**, spurious `DRAFT-R1-6`; **`passed=false`** | `5.714 FPS` (47.95s; `yolo=118.2ms`, `bytetrack=18.5ms`, `matcher=31.9ms`, traced `16.6 MB`) *(Prior pre-opt: `2.585 FPS` / 106s; 2026-11-27 smoke `imgsz=640`: `82.85ms` / `12.07 FPS`, `416.5 MB` RSS)* |
| **`eval_clean_oblique.mp4`** (854×480, 12fps, 48f) | Synthetic Video | Empty lot (0 GT) | **`26/26`** matched (`P=1.0, R=1.0`, `mIoU=0.9114` / diag `0.9455`) | Empty lot | `AVAILABLE P/R = 1.0 / 1.0`, `passed=true` | — |
| **`eval_clean_overhead.mp4`** (960×540, 12fps, 48f) | Synthetic Video | Empty lot (0 GT) | **`16/16`** matched (`P=1.0, R=1.0`, `mIoU=0.9611` JSON / `0.9641` MD) | Empty lot | `AVAILABLE P/R = 1.0 / 1.0`, `passed=true` | — |
| **`eval_moving_camera.mp4`** (854×480) | Synthetic Video | — | `0` candidates (`MOVING_CAMERA` abstention) | — | Requires admin assisted mapping | — |
| **`synthetic_entry_aisle_park_exit`** (800×600, 24f) | Synthetic Box Sequence (`_SeqDet`) | `1.0 / 1.0 / 1.0` (`TP=13`) | — | `1 / 1`, `IDSW=0`, `MOTA=1.0`, `IDF1=1.0` | Assoc P/R `1.0/1.0`, `0` false transitions, `passed=true` | — |
| **`synthetic_multi_vehicle_occlusion_8_scenarios`** (800×600, 28f) | Synthetic Multi-Car Occlusion (`_MultiDet`) | `1.0 / 1.0 / 1.0` (`TP=38`) | — | `2 / 2`, `IDSW=0`, `MOTA=1.0`, `IDF1=1.0` | Assoc P/R `1.0/0.9667`, `0` false transitions, `passed=true` | — |

### 8.3 Technical Challenges & Limitations Observed in AI Code
1. **CPU-Bound Throughput:** `torch 2.15.0` runs CPU-only (`cuda_available=False`), yielding `2.05–5.71 FPS` full replay speed (`83–194 ms` per YOLO pass depending on resolution).
2. **Real CCTV Flicker & Occlusion Failure (`whatsapp_real_cctv`):** Low-resolution (`546×360`) parked cars under tree/pillar shadows drop below `conf=0.25` sporadically, causing `17` false `OCCUPIED` and `16` false `AVAILABLE` flicker events and `passed=false` on the automated CCTV benchmark. Moreover, because no frame is empty (`STATUS_NO_VEHICLES`), foreground `absdiff` refinement never activates (`foreground_mask_ms=0.0`).
3. **Burned-In OSD Interference & H.264 Compression:** WhatsApp footage contains baked-in UI text overlays (`"Space Available"`, `"car 0.8x"`), requiring heuristic top-banner chroma masking and limiting clear-bay space discovery recall (`4/7`) / occluded recall (`7/24`).
4. **Live Daemon vs. Offline Divergence:** `ai/camera_service.py` calls `MultiFrameSlotMatcher(use_tracked_association=False)` and omits `ByteTrackVehicleTracker` and stationary motion gating — meaning live camera mode does not share the aisle-filtering protection of `occupancy_replay.py`.

---

## 9. Project Workflow

### 9.1 Admin Workflow: Video Upload -> New Map / AI Discovery -> Publish -> Synchronized Monitoring

```mermaid
sequenceDiagram
    actor Admin as Admin (Android BayPilot)
    participant API as FastAPI (space_discovery.py)
    participant SD as SpaceDiscoveryService (2 workers)
    participant RE as OccupancyReplayService (1 worker)
    participant AI as YOLOv8n + ByteTrack + Matcher
    participant DB as SQLite / PostgreSQL (parksmart.db)

    Admin->>API: POST /upload/init -> PUT /chunk -> POST /complete (SHA-256 verified)
    API-->>Admin: 201 Created (job_id, video probe dimensions/FPS/rotation)

    alt Option A: Manual 4-Corner "New Map" Workflow
        Admin->>API: GET /jobs/{job_id}/frame?timestamp_seconds=...
        Admin->>Admin: Tap 4 corners per bay (Unlimited N, Undo/Redo, overlap check)
        Admin->>API: POST /jobs/{job_id}/draft (workflow_type="NEW_MAP", DRAFT-A*)
    else Option B: Classical CV Space Discovery
        Admin->>API: POST /jobs/{job_id}/analyze
        API->>SD: Queue discover_parking_spaces_from_video()
        SD-->>API: Candidates + deliverables (PNGs + manifest)
        Admin->>API: Inspect / edit 4 corners -> POST /jobs/{job_id}/draft
    end

    Admin->>API: POST /jobs/{job_id}/approve -> POST /jobs/{job_id}/publish
    API->>DB: immediate_transaction(): upsert ParkingSlots (UNKNOWN), Camera, CameraSlotMappings, Floor counts

    Note over Admin,RE: Synchronized Video + BayMap Historical Replay (Isolated from Live DB)
    opt Optional Manual Corrections / Keyframes
        Admin->>API: PUT /jobs/{job_id}/manual-tracks (M-1 boxes + keyframes + exit_ts)
    end
    Admin->>API: POST /jobs/{job_id}/occupancy-replay (mode: AUTOMATIC | MANUAL | HYBRID)
    API->>RE: Queue run_occupancy_replay() -> timeline.json + snapshots
    AI-->>RE: Tracks (T-1..Tn / M-1), ground-contact association, confirmed transitions
    Admin->>API: Poll GET /occupancy-replay/{rid} & GET /timeline
    Admin->>Admin: Scrub VideoView (VideoSeekSynchronizer) <-> PreservedPolygonBayMap sync
```

### 9.2 Customer Workflow: Discovery -> Conflict-Free Booking -> Entrance QR -> Overstay Checkout

```mermaid
flowchart TD
    A["1. Splash & Auth (SplashScreen -> AuthScreen)<br/>JWT Stored in EncryptedSharedPreferences (AES256)"] --> B["2. Home & Facility Selection (HomeScreen -> MallDetailScreen)<br/>Live Occupancy Ring + Search/EV/ADA Filters"]
    B --> C["3. Floor & Geometry Map (ParkingLayoutScreen + /ws/parking)<br/>SpatialParkingMap / PreservedPolygonBayMap<br/>AVAILABLE (Green) | OCCUPIED (Red) | UNKNOWN/MAINT (Non-Bookable)"]
    C --> D["4. Time-Slot & Vehicle Check<br/>BookingMonthlyCalendar + StartTimeRuler + /slots/{id}/availability"]
    D --> E["5. Atomic Hold Creation (POST /api/reservations)<br/>SQLite BEGIN IMMEDIATE checks overlaps & session_blocks_interval"]
    E -->|Slot Taken| E1["HTTP 409 Conflict -> Map Refreshes"]
    E -->|Eligible| F["PENDING_PAYMENT / 15-min Hold Created<br/>(QR Blocked if Unpaid; UNPAID_ sentinel stripped)"]
    F --> G{"Payment Verification<br/>(Admin Confirmed or Razorpay Verify/Webhook)"}
    G -->|Confirmed & PAID| H["PKSM-{code}-{sha256} QR Unlocked -> ReservationSuccessScreen"]
    H --> I["6. Software Gate Simulation & Check-In<br/>POST /validate-entrance-qr (AuditLog replay guard) -> POST /check-in<br/>Reservation: CHECKED_IN | Slot: OCCUPIED | Session: ACTIVE"]
    I --> J["7. Active Monotonic Session Timer (ActiveSessionScreen)<br/>SystemClock.elapsedRealtime() + 15m Grace + Overstay Accrual"]
    J --> K["8. Checkout & Slot Release (POST /api/parking/check-out)<br/>Decimal ROUND_HALF_UP Penalty -> SIMULATED_OPENED Barrier -> Slot Released"]
```

---

## 10. Testing and Validation

### 10.1 Automated Testing Frameworks & DB Isolation Mechanisms
- **Backend (`pytest 9.2.0`, `pytest-asyncio 1.4.1.post1`, FastAPI `TestClient` / `httpx`):**
  - `backend/tests/conftest.py` clones `parksmart.db` to `brain_scratch/test_api_runner.db`, overrides `get_db`, `SessionLocal`, and `scheduler_service.SessionLocal`, deletes the clone on teardown, and verifies SHA-256 equivalence of `parksmart.db` and `parksmart.db-wal`.
- **AI / CV (`pytest 9.2.0`):**
  - `ai/tests/conftest.py` enforces session SHA-256 read-only verification on `parksmart.db` and monkeypatches `_default_readonly_session` to fail on uninjected prod DB access.
- **Android (`JUnit 4.13.2`, `Robolectric 4.14.1` SDK 34, `kotlinx-coroutines-test 1.10.2`, `work-testing 2.9.0`, `androidx.compose.ui:ui-test-junit4`):**
  - Unit tests live in `android/app/src/test/` across 31 test suites; note Gradle unit tests require running with default profile (passing `-PBAYPILOT_DEBUG_PROFILE=usb` causes `ReleaseEndpointConfigTest` / `WebSocketIsolationTest` assumptions to fail if profiles mismatch).
- **Web Frontend (`Vitest 5.1.2`, `jsdom 29.1.1`, `@testing-library/react 16.3.3`):**
  - Covers `SpaceDiscoveryView` and `OccupancyPlaybackPanel` with mocked API handlers.

### 10.2 Directly Observed Automated Test Execution Results (`2026-12-10`)
All four automated suites were directly executed on `2026-12-10`:

| Suite | Command Run | Total Cases | Passed | Failed | Skipped | Duration & Notes |
|---|---|---:|---:|---:|---:|---|
| **Android Unit Tests** | `.\gradlew.bat testDebugUnitTest --no-daemon` | **292** | **292** | **0** | **0** | `3m 10s`; covers DTOs, WS isolation/lifecycle, WorkManager retries, `SessionClock`, IST time-slot math, `31`-badge tracking placement, New Map / Manual / Hybrid VM logic, Motion tokens |
| **AI / CV Suite** | `.\venv\Scripts\python.exe -m pytest ai\tests -q` | **183** | **183** | **0** | **0** | `92.02s`; 13 test files covering YOLO provisioning, ByteTrack, matcher, metrics, space discovery, manual/hybrid replay, visual diagnostics |
| **Backend API & Service Suite** *(concurrent run)* | `.\venv\Scripts\python.exe -m pytest backend\tests -q` | **398** | **397** | **1** | **0** | `245.91s`; **1 failure**: `test_coordinate_pipeline_end_to_end_aspect_preservation[landscape_16_9-640-360-src_px_poly0]` raised `TimeoutError` at `wait_for_job(..., timeout=15.0)` due to concurrent CPU load while `ai\tests` executed simultaneously |
| **Backend E2E Isolation Re-run** | `.\venv\Scripts\python.exe -m pytest backend\tests\test_coordinate_pipeline_e2e.py -q` | **3** | **3** | **0** | **0** | `10.23s`; all 3 aspect-ratio cases passed standalone |
| **Web Frontend Tests** | `.\node_modules\.bin\vitest.cmd run` | **17** | **17** | **0** | **0** | `9.75s`; `SpaceDiscoveryView.test.tsx` (`11/11`) + `OccupancyPlaybackPanel.test.tsx` (`6/6`) |
| **Total Distinct Tests** | *(All 4 Subsystems)* | **890** | **889 / 890** *(890 after standalone e2e rerun)* | **1** *(timeout under concurrency)* | **0** | Observed zero skipped tests |

*(Note: Legacy project reports and `BAYPILOT_FINAL_ACCEPTANCE_REPORT.html` cite `852` tests (`177 AI + 398 Backend + 277 Android`), omitting Web `17` tests and predating `6` added AI tests and `15` added Android motion/UI tests that brought the current count to `890`.)*

### 10.3 Integration Verification Scripts & Physical Device Status
- **API/WS E2E Harnesses (`scripts/`):** `test_role_authorization.py`, `test_multi_user_sync.py`, `verify_all_requirements.py`, `verify_checkpoint2.py`, `verify_checkpoint3.py`, and `capture_phase3_screenshots.py` automate RBAC (`401`/`403`/`200`), dual-customer WS broadcast + `409` double-booking prevention, and Playwright screenshots (not re-executed in this read-only audit; `verify_parksmart.py` at root is broken due to unauthenticated `/api/admin/dashboard` call and missing `import os`).
- **Physical OnePlus 12R (`f26d23c2`, Android 16):**
  - Historical physical acceptance artifacts exist under `ai/evaluation/results/exhibition_acceptance_20261205/` and `backups/accepted_release/app-debug-accepted.apk` (`24,432,659` B, SHA-256 `D70963B5414774BACF0286A270B6A8386853AC2732CB52ADB3BF30F6F8702743`).
  - A newer APK candidate `android/app/build/outputs/apk/candidate/app-candidate.apk` (`23,744,922` B, SHA-256 `E191296D3101D985D9F0DBB90BC167C5EEEB23306A48C7E135A56637B3E04C76`) built cleanly on `2026-12-10`, **but physical verification on OnePlus 12R for this candidate APK has NOT yet been executed** because `adb devices -l` showed the phone disconnected at inspection time (`2026-12-10 19:30`).

---

## 11. Security and Reliability

### 11.1 Implemented Safeguards
1. **Password & Token Security (`security.py`, `AuthTokenManager.kt`):**
   - Passwords hashed with `bcrypt 5.0.0` (auto-salt, 72-byte boundary enforced). Public `POST /api/auth/register` ignores any client `role` field and forces `role = "customer"`.
   - Stateless `HS256` JWTs (`1440m` default TTL); Android stores JWT + cached user object in hardware-backed `EncryptedSharedPreferences` (`AES256_GCM` master key + `AES256_SIV` key / `AES256_GCM` value encryption), clearing session + WebSocket + WorkManager reminders automatically on logout, account switch, or `HTTP 401`.
2. **RBAC & Strict Route/WebSocket Scope Isolation:**
   - Admin REST routes require `get_current_active_admin` (`role == "admin"`). Admin Space Discovery/Replay routes additionally enforce `job.owner_admin_id == admin_user.id`.
   - Android `enforceRoleBackStackGuard` prevents `ADMIN` users from opening customer tabs or connecting customer WS, and blocks `CUSTOMER` / `UNKNOWN` users from `AdminRestrictedKey`.
   - `/ws/admin` enforces JWT validation via `run_in_threadpool`, closes invalid sockets with `1008`, locks immutable `mall_id` scope, and blocks unauthorized client actions (`FORBIDDEN_CLIENT_ACTIONS`).
3. **AI Ingestion Fail-Closed Protections (`ai_ingestion_service.py`, `dependencies.py`):**
   - Constant-time `hmac.compare_digest` on `X-AI-API-Key` (returns `503` if unconfigured, `401` if invalid).
   - Rejects naive timestamps, timestamps older than `10s`, future skew `> 5s`, `NaN`/`Inf`/out-of-range confidences, unmapped camera-slot links, or offline/mismatched cameras. Protects `MAINTENANCE`, `ACTIVE` sessions, and `CHECKED_IN` reservations from AI overwrites.
4. **Payment Webhook & Release Endpoint Guardrails:**
   - Webhook HMAC-SHA256 verified over raw request bytes (`hmac.compare_digest`), fails closed (`500`) if `RAZORPAY_WEBHOOK_SECRET` unset, deduplicates via `PaymentWebhook.event_id`, caps retries at `5`.
   - Android Gradle `verifyReleaseEndpointConfig` + runtime `EndpointConfigValidator` reject cleartext `http://` / `ws://`, placeholders, credentials in URLs, and loopback hosts on `release` builds; debug cleartext is whitelisted strictly to `10.0.2.2`, `localhost`, `127.0.0.1`.
5. **Storage Path Jail & Video Magic-Byte Check (`space_discovery_service.py`):**
   - Job and upload IDs validated against strict hex regexes (`disc-[a-f0-9]{12,32}`, `upl-[a-f0-9]{12,32}`); file access locked inside `storage_root` via `os.path.realpath` + `os.path.commonpath`; video uploads verify MP4/MOV/M4V/AVI/MKV container headers (`ftyp`/`RIFF`/`EBML`) before FFmpeg/OpenCV decoding.
6. **Database Concurrency & Clock Reliability:**
   - SQLite `BEGIN IMMEDIATE` serialization (`immediate_transaction`) prevents double-bookings and concurrent capture races; Android `SessionClock` anchors parking durations to monotonic `SystemClock.elapsedRealtime()`.

### 11.2 Verified Security Gaps & Reliability Weaknesses Found in Code
1. **Permissive CORS Override (`backend/app/main.py:24-28`):** `CORSMiddleware` hardcodes `allow_origins=["*"]` paired with `allow_credentials=True`, ignoring `settings.CORS_ORIGINS`.
2. **Unauthenticated Payment Recovery Routes (`backend/app/api/routes/payments.py:263-278`):** `POST /api/payments/recovery/webhooks` and `POST /api/payments/recovery/stuck-payments` have NO authentication or admin dependency (`Depends(get_db)` only).
3. **Unauthenticated AI Telemetry Read Routes (`backend/app/api/routes/ai.py:189-238`):** `GET /api/ai/detections`, `GET /api/ai/live-snapshot`, and `GET /api/ai/live-feed` expose live frame snapshots and detection logs without authentication.
4. **`SECRET_KEY` & `AI_SERVICE_API_KEY` Omitted in Prod Validator (`backend/app/core/config.py`):** `validate_environment_and_secrets()` checks Razorpay secrets in `ENVIRONMENT=production`, but does **not** reject the default hardcoded dev `SECRET_KEY` (`"parksmart_super_secret_jwt_key_..."`) or empty `AI_SERVICE_API_KEY`.
5. **`get_optional_current_user` Uncaught Cast (`dependencies.py:65`):** `int(user_id)` lacks `try/except`, allowing a malformed non-numeric `sub` in a valid-signature JWT to raise HTTP 500 instead of falling back to `None`.
6. **In-Memory Scheduler Alert Cache (`scheduler_service.py:39`):** `_sent_milestones` is stored in process RAM, meaning overstay notifications can repeat after server restarts.

---

## 12. Development Process and Technical Decisions

*(Compiled strictly from verifiable artifacts on disk — workspace Git repository in `C:\Users\prane\Downloads\Parksmart` has no committed history (`fatal: your current branch 'master' does not have any commits yet`).)*

1. **Multi-Phase Incremental Traceability (`alembic/`, DB Backups, Docs):**
   - **Phase 1 (`f66049408ad0`, `parksmart_backup_phase1.db`, `ParkSmart_Project_Report.html`):** Built FastAPI + 14-table SQLite/Postgres core, `ai/camera_service.py` synthetic webcam/CCTV demo loop, WebSocket manager, and dark-themed React/Vite SPA (`frontend/`).
   - **Mobile Architecture Pivot (`MOBILE_INTEGRATION_PLAN.md` v2.1.0, `2026-11-09`):** Selected native **Kotlin + Jetpack Compose** over React Native + Expo for direct hardware/clock/service access (`SystemClock.elapsedRealtime()`, WorkManager, `EncryptedSharedPreferences`, future CameraX). Designed decoupled reservation hold vs. checkout penalty billing.
   - **Phase 2 Schema & Concurrency Hardening (`3a1b4c7d9e2f`, `b74c19e83f21`, `PHASE2_CHECKPOINT_LOG.md`):** Added fixed-precision `Numeric` facility pricing/refund policies, converted `payments` to multi-purpose (`RESERVATION`/`OVERSTAY_PENALTY`/`LEGACY_CHECKOUT`), added `payment_webhooks` idempotency, SQLite `BEGIN IMMEDIATE` transactions, and `.env` flag `ENABLE_BACKGROUND_OVERSTAY_MONITOR=false` to freeze demo fixtures (`parksmart.db` Reservation #27 / Session #20).
   - **Phase 2B–3 Freshness, Admin & Exhibition BayPilot (`2026-11-12` – `2026-12-10`):** Added sensor freshness degradation (`occupancy_freshness_service.py`), 13-tab React Admin console, Android Space Discovery + `AdminNewMapWorkspace` (4-corner manual mapping), YOLOv8n + custom ByteTrack + `AUTOMATIC`/`MANUAL`/`HYBRID` offline replay, track badge de-overlapping (`TrackingLabelPlacement.kt`), `VideoSeekSynchronizer`, and the app-wide `Motion.kt` + Midnight Graphite / Platinum / Ice Teal UI upgrade (`app-candidate.apk`).
2. **Intentional Tradeoffs Documented in Code/Reports:**
   - **Hardware & Payment Isolation:** Physical boom barriers, live RTSP streams, and live Razorpay charges are explicitly disabled in UI & demo scripts so exhibition runs remain deterministic and offline-safe over USB `adb reverse`.
   - **Offline Replay Isolation:** Uploaded video analysis (`space_discovery` and `occupancy_replay`) uses separate thread pools and JSON storage so reviewing/scrubbing historical CCTV never alters customer-facing live `parking_slots` unless an admin explicitly clicks `Publish`.

---

## 13. Hardware and Software Requirements

### 13.1 Verified Development / Host Server Environment
- **Operating System:** Windows 10/11 (observed Windows 10.0.26300; `scripts/start_exhibition_demo.ps1` uses PowerShell; Linux supported via Dockerfiles).
- **CPU / Memory Baseline:** Verified running on a 12-core CPU-only laptop without CUDA (`torch 2.15.0+cpu`, `cuda_available=False`). Peak observed YOLOv8n RSS memory: `416.48 MB` (`per_frame_detections_6fps.json`); peak traced Python allocation during 720p replay: `152.47 MB`. *(Optional CUDA GPU would accelerate YOLO inference above the measured `2.05–5.71 FPS` CPU baseline, though not required.)*
- **Required Host Software:**
  - Python `3.12.5` (`3.10+` minimum per `README.md`) with `venv` (`backend/requirements.txt` + `ai/requirements.txt` + `lap`).
  - JDK `17` (Android Gradle Plugin `9.0.1` + Kotlin `2.3.20`; Gradle JVM `-Xmx2048m`; Windows unit tests `-Xmx1024m`), Android SDK (`compileSdk 36`, `targetSdk 36`, `minSdk 24`).
  - Android Debug Bridge (`adb` `1.0.41` / `37.0.1`) + USB-C cable (`USB Debugging` enabled) for local Android phone demos.
  - Node.js `v24.12.0` (`18+` per `README.md`, `20-alpine` in `frontend/Dockerfile`) + `npm` (required only for `frontend/`).
  - Headless Google Chrome or Microsoft Edge (required for Playwright tests and `generate_pdf_report.py` / `generate_acceptance_pdf.py`).
  - NTP clock synchronization recommended for multi-node production UTC timestamp accuracy (`MOBILE_INTEGRATION_PLAN.md`).
  - Docker + Docker Compose (`postgres:16-alpine`, `python:3.12-slim`, `node:20-alpine`, `nginx:alpine`) if deploying containerized *(after fixing `docker-compose.yml` env alias and `Dockerfile` cross-module copy gaps)*.

### 13.2 Client Device Requirements
- **Android Mobile Client (`BayPilot` / `com.parksmart.app`):**
  - **Minimum:** Android 7.0 (`minSdk = 24`), `INTERNET` / `ACCESS_NETWORK_STATE`, `POST_NOTIFICATIONS` on Android 13+.
  - **Target / Verified Exhibition Hardware:** OnePlus 12R (`CPH2585` / `OP5D35L1`, Android 16 / SDK 36, display `1264 × 2780 px`).
- **Web Admin Browser (`frontend/`):** Modern Chromium/browser with ES module, WebSocket, SVG, and HTML5 `<video>` support (tested with Playwright Chromium and Vitest `jsdom`).

---

## 14. Results, Applications and Limitations

### 14.1 Current Achievements
- Delivered an end-to-end **multi-facility smart parking ecosystem** connecting a FastAPI/SQLite backend, offline/replay YOLOv8n + custom ByteTrack CV engine, native Kotlin/Jetpack Compose mobile app (`BayPilot`), and 13-tab React Admin web console.
- Solved **aisle false occupancy** in controlled/clean video evaluation (`gemini_car_entry_parking.mp4`: `100%` precision/recall, `MOTA=1.0`, `IDF1=1.0`, `0` false occupied/available transitions, `2.05 FPS` CPU replay; clean overhead/oblique space discovery `100%` match at `0.91–0.96` IoU).
- Implemented **unlimited 4-corner manual bay mapping (`New Map`)**, **`MANUAL` & `HYBRID` vehicle tracking with keyframe interpolation & duplicate suppression**, **isolated draft-to-publish geometry pipelines**, **15-minute reservation holds with `BEGIN IMMEDIATE` double-booking locks**, **monotonic `SessionClock` timing**, and **890 automated tests** (`292` Android + `183` AI + `398` Backend + `17` Frontend).

### 14.2 Potential Real-World Applications
- Commercial shopping malls, tech parks, airports, and hospitals needing camera-based stall occupancy digitization without installing per-bay ultrasonic/magnetic loops.
- Operator-assisted retrofits where manual 4-corner polygon calibration handles irregular angled lots or occluded pillars while offline/online analytics track dwell duration, grace overstays, and facility utilization.

### 14.3 Current Limitations, Known Issues & Bugs Observed in Code
1. **Low-Res Occluded Real CCTV Flicker:** `whatsapp_real_cctv` benchmark still fails acceptance (`passed=false`, `17` false `OCCUPIED`, `16` false `AVAILABLE`, `3` ID switches, `35.48%` space discovery recall, `DRAFT-R1-6` spurious occupancy) due to confidence drops on heavily shadowed/occluded `546×360` parked vehicles and lack of an empty reference frame for foreground masking.
2. **Android QR Pass Not Machine-Scannable:** Customer `BookingsScreen.kt` and `ReservationSuccessScreen.kt` render Material's static `Icons.Default.QrCode2` glyph rather than generating a real QR matrix bitmap encoding `qrToken` (unlike `QRAccessModal.tsx` on Web).
3. **Simulated Hardware & Paused Payments:** Physical barriers (`exit_barrier_status = "SIMULATED_OPENED"`), live RTSP camera feeds, and Razorpay Android SDK checkout remain software-simulated or paused.
4. **Live `camera_service.py` Uses Legacy Association:** Sets `use_tracked_association=False`, bypassing `ByteTrackVehicleTracker` and stationary entry gating used in `occupancy_replay.py`.
5. **Android vs. Web Platform Divergence:** React customer web UI misses time-slot interval picking, vehicles, notifications, and `UNKNOWN`-bay lock; React Admin lacks `NEW_MAP`, chunked upload, `approve`/`publish`, and `MANUAL`/`HYBRID` tracks; Android Admin lacks Executive Overview analytics, multi-mall comparison, financials ledger, alerts acknowledge, and `/ws/admin`.
6. **Containerization, Script & Security Defects:** `docker-compose.yml` + `backend/Dockerfile` + `ai/Dockerfile` have cross-module import/env mismatches; `backend/seed.py` and root `verify_parksmart.py` have broken syntax/imports; backend has `allow_origins=["*"]` CORS, unauthenticated `/api/payments/recovery/*` and `/api/ai/{detections,live-snapshot,live-feed}`, unused `camera_id` on reaper endpoint, mock `hourly_occupancy` in `/api/admin/analytics`, and default `SECRET_KEY` unchecked in production mode.
7. **Concurrent Backend Test Contention:** `test_coordinate_pipeline_e2e.py` timed out (`15.0s`) when executed simultaneously with heavy CPU AI tests (passed `3/3` in `10.23s` standalone).
8. **Candidate APK Pending Physical Re-Test:** Latest `app-candidate.apk` (`23,744,922` B, `E191296D...`) compiled and passed unit tests on `2026-12-10`, but could not be verified on OnePlus 12R because USB connection was absent at check time.

---

## 15. Complete Technical Inventory

### 15.1 Languages & Runtimes
- **Python `3.12.5`**, **Kotlin `2.3.20`**, **Java `17` (toolchain) / `1.8.0_351` (PATH default)**, **TypeScript `~7.0.2`**, **JavaScript (ES/Vite/Node `v24.12.0`)**, **SQL (SQLite 3 / PostgreSQL 16)**, **HTML5 / CSS3**, **PowerShell / Windows Batch / Dockerfile / INI / XML / YAML**.

### 15.2 All Dependencies (Exact Manifest / Observed Environment Versions)
- **Python `venv` Core & Backend (`pip list`):** `fastapi 0.162.2`, `starlette 1.10.0`, `uvicorn 0.54.0`, `pydantic 2.14.3`, `pydantic_core 2.50.4`, `pydantic-settings 2.16.2`, `SQLAlchemy 2.1.8`, `alembic 1.20.1`, `Mako 1.4.3`, `psycopg2-binary 2.9.13`, `python-jose 3.5.0`, `ecdsa 0.19.2`, `cryptography 50.0.2`, `bcrypt 5.0.0`, `passlib 1.7.4`, `python-multipart 0.0.33`, `websockets 17.4`, `httpx 0.28.1`, `httpcore 1.0.9`, `requests 2.34.2`, `urllib3 2.8.0`, `email-validator 2.3.0`, `python-dotenv 1.2.4`, `anyio 4.16.0`, `h11 0.16.0`, `httptools 0.9.0`, `watchfiles 1.3.0`, `click 8.5.1`, `Jinja2 3.1.6`.
- **Python AI / Evaluation / Tooling (`pip list`):** `ultralytics 8.4.208`, `ultralytics-platform 0.1.107`, `ultralytics-thop 2.2.5`, `torch 2.15.0`, `torchvision 0.29.2`, `opencv-python 5.0.0.93`, `opencv-python-headless 5.0.0.93`, `numpy 2.5.4`, `lap 0.5.14`, `pillow 13.0.0`, `matplotlib 3.11.2`, `polars 2.1.0`, `psutil 7.2.2`, `nvidia-ml-py 13.615.71`, `PyYAML 6.0.3`, `pytest 9.2.0`, `pytest-asyncio 1.4.1.post1`, `playwright 1.65.2`.
- **Android (`libs.versions.toml` & `app/build.gradle.kts`):** AGP `9.0.1`, Kotlin `2.3.20`, `core-ktx 1.18.0`, `activity-compose 1.13.0`, `lifecycle-runtime-ktx / runtime-compose / viewmodel-compose / viewmodel-navigation3 2.10.0`, `compose-bom 2026.03.01` (`ui`, `material3`, `material-icons-extended`, `ui-tooling-preview`), `navigation3-runtime / navigation3-ui 1.0.1`, `retrofit 2.11.0`, `converter-kotlinx-serialization 2.11.0`, `kotlinx-serialization-json 1.7.3`, `okhttp 4.12.0`, `logging-interceptor 4.12.0`, `work-runtime-ktx 2.9.0`, `security-crypto 1.1.0-alpha06`, `junit 4.13.2`, `kotlinx-coroutines-test 1.10.2`, `work-testing 2.9.0`, `robolectric 4.14.1`, `androidx.test:core 1.7.0`, `ext:junit 1.3.0`, `runner 1.7.0`, `espresso-core 3.7.0`.
- **Web Frontend (`frontend/package.json`):** `react ^19.3.1`, `react-dom ^19.3.1`, `react-router-dom ^7.18.5`, `@tanstack/react-query ^5.107.1`, `lucide-react ^1.70.0`, `framer-motion ^14.10.1`, `recharts ^3.10.1`, `qrcode.react ^4.2.0`, `html5-qrcode ^2.3.8`, `clsx ^2.1.1`, `tailwind-merge ^3.7.0`, `vite ^8.3.6`, `@vitejs/plugin-react ^6.1.2`, `typescript ~7.0.2`, `tailwindcss ^3.4.17`, `autoprefixer ^10.6.2`, `postcss ^8.5.32`, `vitest ^5.1.2`, `jsdom ^29.1.1`, `@testing-library/react ^16.3.3`, `@testing-library/dom ^10.4.2`, `@testing-library/jest-dom ^8.0.0`, `@testing-library/user-event ^14.6.13`, `oxlint ^1.90.0`.

### 15.3 AI Models, Algorithms, Databases & Configuration Files
- **AI Weights:** `ai/models/yolov8n.pt` (duplicate copy also at root `yolov8n.pt`, `6,549,796` bytes, SHA-256 `F59B3D83...`).
- **Database Files:** `parksmart.db` (`4,030,464` B, SHA-256 `D00231A0...`), `backups/parksmart_20261205_baseline.db` (`4,030,464` B), `backups/parksmart_backup_m2b_pre_quarantine.db` (`1,925,120` B), `parksmart_backup_phase1.db` (`524,288` B), `parksmart_backup_pre_step2.db` (`548,864` B), `parksmart_pre_step3_backup.db` (`720,896` B), empty trap `backend/parksmart.db` (`0` B).
- **Build & Config Files:** `.env`, `.env.example`, `.gitignore`, `alembic.ini`, `docker-compose.yml`, `backend/Dockerfile`, `ai/Dockerfile`, `frontend/Dockerfile`, `backend/requirements.txt`, `ai/requirements.txt`, `android/build.gradle.kts`, `android/settings.gradle.kts`, `android/gradle.properties`, `android/local.properties`, `android/gradle/libs.versions.toml`, `android/app/build.gradle.kts`, `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/res/xml/network_security_config.xml`, `android/app/src/debug/res/xml/network_security_config.xml`, `android/app/src/test/resources/robolectric.properties`, `frontend/package.json`, `frontend/vite.config.ts`, `frontend/tsconfig*.json`, `frontend/tailwind.config.js`, `frontend/postcss.config.js`, `frontend/.oxlintrc.json`, `frontend/vitest.config.ts`.
- **Scripts & Generators:** `scripts/start_exhibition_demo.ps1`, `scripts/start_exhibition_demo.cmd`, `scripts/capture_phase3_screenshots.py`, `scripts/verify_checkpoint2.py`, `scripts/verify_checkpoint3.py`, `scripts/test_role_authorization.py`, `scripts/test_multi_user_sync.py`, `scripts/verify_all_requirements.py`, `scripts/generate_acceptance_pdf.py`, `generate_pdf_report.py`, stale `verify_parksmart.py`.
- **APK Artifacts:** Accepted frozen release `android/app/build/outputs/apk/debug/app-debug.apk` & `backups/accepted_release/app-debug-accepted.apk` (`24,432,659` B, SHA-256 `D70963B5...`); latest UI/motion build `android/app/build/outputs/apk/candidate/app-candidate.apk` (`23,744,922` B, SHA-256 `E191296D...`).
- **Evaluation Data & Ground Truth (`ai/evaluation/`):** `footage/gemini_car_entry_parking.mp4`, `footage/WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4`, `footage/benchmark/*`; `ground_truth/` (`eval_clean_oblique_gt.json`, `eval_clean_overhead_gt.json`, `eval_moving_camera_gt.json`, `gemini_car_entry_parking_gt.json`, `whatsapp_lot_gt.json`, `whatsapp_tracking_gt.json`); JSON/MD benchmarks under `results/`.

---

## 16. Additional Relevant Information, Contradictions & Unresolved Questions

### 16.1 Verified Documentation-vs-Code Contradictions
1. **`README.md`:** Claims `(Cream UI)`, `React 18`, `14 Normalized Tables`, and `10 test cases`; actual React frontend is dark mode + `React 19.3.1`, ORM has `15` tables (+`alembic_version`), total distinct tests are `890` (`889/890` passed in concurrent batch, `890/890` isolating e2e), and `backend/seed.py` fails to parse due to a syntax error at lines `79–83`.
2. **`docker-compose.yml` & `Dockerfile`s:** `docker-compose.yml` passes `AI_SERVICE_API_KEY` (ignored by `config.py`'s `PARKSMART_AI_API_KEY` alias) and `AI_API_KEY` (ignored by `camera_service.py`), `backend/Dockerfile` omits `ai/` even though `space_discovery_service.py` / `occupancy_replay_service.py` import `ai.*`, and `ai/Dockerfile` omits `backend/` even though `camera_service.py` imports `ai.mapping_loader` -> `backend.app.*`.
3. **`MOBILE_INTEGRATION_PLAN.md`:** Still states `Status: ⚠️ AWAITING IMPLEMENTATION APPROVAL` and specifies `razorpay-android-sdk` + `Float` pricing columns + endpoints `/api/payments/{id}/refund`, `/api/admin/sessions/{id}/release`, `/api/admin/malls/{id}/pricing`; actual implementation uses `httpx` REST on backend, pauses Razorpay UI on Android, uses `Numeric` money fields, and implements `/api/admin/financials` & `/api/admin/sessions`.
4. **`EXHIBITION_DEMO_GUIDE.md`:** References older APK hash (`23,069,523` B / `4650C533...`), `Authorize Driver`, and pre-seeded `L4-01..L4-07`, whereas accepted APK is `24,432,659` B (`D70963B5...`), `start_exhibition_demo.ps1` creates `L4` empty (`total_slots=0`), and Android uses `New Map` (`Bay 01..Bay N`).
5. **Visual Evaluation Reports:** `visual_diagnostics/DIAGNOSTIC_REPORT.md` states Clean Overhead Mean IoU `0.9641` while `visual_validation_summary.json` records `0.9611`; `tracking_benchmark_report.json` evaluates `19` WhatsApp discovery predictions vs `18` in `visual_validation_summary.json`.
6. **Hardcoded Machine Paths & System Health Stub:** Multiple scripts & `BAYPILOT_FINAL_ACCEPTANCE_REPORT.html` hardcode `C:\Users\prane\.gemini\antigravity\brain\ead1b075-8520-494f-a1af-f97ae6654de9`; `/api/admin/system-health` & `/api/admin/cameras` hardcode `"OPENCV_FALLBACK"` & `"Missing yolov8n.pt..."` even when `ai/models/yolov8n.pt` is present.

### 16.2 Unresolved Questions & Unverified Items
1. **Live Physical Verification of Latest `app-candidate.apk`:** Physical OnePlus 12R (`f26d23c2`) verification of the newest Midnight Graphite + Ice Teal + Motion UI build (`E191296D...`) could not run because ADB reported no attached devices on `2026-12-10 19:30`.
2. **Containerized PostgreSQL Runtime:** PostgreSQL 16 + Alembic `upgrade head` + Docker Compose multi-container runtime was not executed (and cannot run unmodified until `Dockerfile` / env var aliases are corrected).
3. **Live Razorpay API & Webhook Delivery:** Only mocked unit tests verify Razorpay REST order creation, capture verification, and webhook handling; live `api.razorpay.com` keys/transactions were intentionally not executed.
4. **Live RTSP Hardware Camera & Physical Barrier Hardware:** Never tested against physical IP CCTV streams or relay barrier controllers.
5. **Production `frontend/` Build & Live Admin Playwright Run:** Only `vitest run` (`17/17`) was executed in this audit; `npm run build`, `oxlint`, and live Playwright scripts against running servers were not re-executed.
6. **Root `scripts/generate_acceptance_pdf.py` / Old Reports Lineage:** Workspace has no Git commits, so earlier commit-by-commit authorship and dates prior to `alembic/` and `PHASE2_CHECKPOINT_LOG.md` timestamps (`2026-11-09`) cannot be independently verified.
7. **Stray Files in Repo Root:** Exact origin/purpose of 0-byte file `=` and `ui_*.xml` / `live_*.png` diagnostic artifacts left in root (vs `ai/evaluation/results/`) cannot be confirmed from commit logs.

---

## 17. Implementation Status Summary

| Feature / Subsystem | Status | Ground-Truth Evidence |
|---|---|---|
| FastAPI Auth, Malls, Floors, Slots, Time-Slot Availability, Recommendations | **Implemented & Tested** | Routes + services + `398` backend pytest suite |
| Reservation Holds (`15m`), `BEGIN IMMEDIATE` Conflict Guard (`409`), Overstay `Decimal` Engine | **Implemented & Tested** | `reservation_service.py`, `penalty_service.py`, tests |
| Razorpay Backend Order/Capture/Webhook & Recovery | **Implemented (Mock-Tested; UI/Prod Paused)** | `payment_service.py` verified via mocks; live Razorpay disabled |
| Android Customer App (14 screens, Nav3, `SessionClock`, WS telemetry, Spatial/Polygon Maps) | **Implemented & Unit-Tested** | `292` Android unit tests + accepted APK on `f26d23c2` *(candidate APK physical check pending)* |
| Android Customer Scannable QR Bitmap Generation | **Unimplemented (Icon Placeholder)** | Uses `Icons.Default.QrCode2` instead of matrix QR bitmap (`Web` uses `QRCodeSVG`) |
| Android Admin (`New Map`, Space Discovery, `AUTOMATIC`/`MANUAL`/`HYBRID` Video+BayMap, Overrides) | **Implemented & Tested** | `AdminPortalScreen.kt`, `AdminNewMapWorkspace.kt`, unit & API tests |
| Offline Video Space Discovery & `occupancy_replay` Tracking Pipeline | **Implemented (Mixed Real-CCTV Accuracy)** | `183` AI tests; `100%` clean/Gemini benchmarks; `passed=false` on occluded WhatsApp CCTV (`17` false occ / `16` false avail) |
| Live Camera Daemon (`ai/camera_service.py`) | **Partially Implemented** | Works in simulator/HTTP loop, but uses legacy ROI (`use_tracked_association=False`) without ByteTrack |
| React Web Enterprise Admin Console (13 tabs + `/ws/admin`) | **Implemented (Missing Publish / New Map / Manual Tracks)** | Active TanStack Query UI; `17` Vitest specs pass |
| React Web Customer Portal | **Stale / Superseded MVP** | Hardcoded `'KA 03 MH 4921'`, fixed `1–4h`, lacks time-slot intervals & allows selecting `UNKNOWN` bays |
| Physical Boom Barriers, Optical Gate Scanners, Live RTSP Hardware | **Out of Scope / Software-Simulated** | Explicitly mocked with UI disclaimers |
| Docker Compose Stack & `backend/seed.py` & `verify_parksmart.py` | **Broken / Out-of-Sync** | Syntax error in `seed.py`, broken `ai`/`backend` Dockerfile imports & env names |

---

## 18. Concise Executive Summary & Pre-Report Collection Checklist

### Executive Summary
BayPilot (ParkSmart) is a substantially engineered, working software system featuring a FastAPI + SQLite WAL backend, a pretrained YOLOv8n + custom 8-state Kalman/ByteTrack + classical OpenCV geometry pipeline, a full-featured native Android Kotlin/Jetpack Compose customer & admin app, and a 13-tab React Admin web console. Across directly executed suites on `2026-12-10`, **889 of 890 automated tests passed** in a single combined pass (**890/890** when running the timed-out E2E discovery test standalone), with zero code changes made to any application files during this audit. At the same time, inspection uncovered critical factual boundaries that downstream report/PPT authoring must respect accurately: there is no committed Git history in the workspace, live hardware barriers/RTSP/Razorpay charges are disabled/simulated, real low-res CCTV shows flicker limitations (`17` false `OCCUPIED` transitions), Android QR cards use a vector icon rather than a scannable matrix bitmap, Docker manifests/`seed.py` currently have integration defects, and the newest UI-upgraded `app-candidate.apk` still awaits physical OnePlus 12R confirmation.

### Checklist of Additional Information to Collect Before Preparing Final Report / PPT
1. **Physical Verification on OnePlus 12R (`f26d23c2`):** Reconnect phone via USB, run `scripts/start_exhibition_demo.ps1`, install `app-candidate.apk` (`E191296D...`), and capture fresh screenshots + `logcat` of the updated Midnight Graphite + Ice Teal UI, Splash-to-Auth transitions, New Map, and Synchronized Video + BayMap.
2. **Decision on Unresolved Engineering Defects:** Clarify whether to fix (or explicitly classify as out-of-scope known limitations in the report) `backend/seed.py`, `docker-compose.yml` env aliases, unauthenticated `/api/payments/recovery/*` & `/api/ai/{detections,live-snapshot,live-feed}`, permissive CORS `["*"]`, and Android scannable QR generation.
3. **Web Frontend & Playwright Run Confirmation:** Decide whether the final report/PPT focuses exclusively on **Android BayPilot + FastAPI + AI** or also presents the **React 13-Tab Enterprise Admin Console** (if included, run `npm run build`, `oxlint`, and fresh Playwright captures).
4. **Benchmark Framing & Ground Truth Attribution:** Ensure PPT/report slides explicitly split `gemini_car_entry_parking.mp4` (`GENERATIVE_VIDEO`, `100%`, `2.05 FPS`), `eval_clean_*` (`SYNTHETIC`), and `WhatsApp Video` (`REAL_CCTV`, `MOTA=0.8199`, `IDF1=0.9107`, false transition limitations) rather than mixing single-car and multi-car CCTV numbers.
5. **Project Metadata Not Present in Code:** Collect academic team member names, guide/mentor details, institution branding, submission date, and hardware cost/deployment budget figures (none exist inside the repository).
