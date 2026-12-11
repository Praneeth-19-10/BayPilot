import json
import sys
import types

import numpy as np
import pytest
from sqlalchemy import create_engine, text
from sqlalchemy.orm import sessionmaker
from sqlalchemy.pool import StaticPool

from ai.camera_service import AICameraService, DEMO_SIMULATOR_MAPPINGS, build_health_payload
from ai.detector import MODE_YOLO_ACTIVE, YOLOVehicleDetector
from ai.mapping_loader import (
    MAPPING_STATUS_CAMERA_NOT_FOUND,
    MAPPING_STATUS_FACILITY_MISMATCH,
    MAPPING_STATUS_INVALID,
    MAPPING_STATUS_LOADED,
    MAPPING_STATUS_NO_MAPPINGS,
    load_validated_camera_mappings,
)
from ai.polygon_matcher import MultiFrameSlotMatcher, validate_polygon_coordinates
from backend.app.database.session import Base
from backend.app.models.entities import Camera, CameraSlotMapping, Floor, Mall, ParkingSlot


def _create_isolated_db():
    engine = create_engine(
        "sqlite:///:memory:",
        connect_args={"check_same_thread": False},
        poolclass=StaticPool,
    )
    Base.metadata.create_all(bind=engine)
    SessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
    return engine, SessionLocal


def _seed_two_malls(SessionLocal):
    db = SessionLocal()
    try:
        m1 = Mall(id=1, name="Mall One", slug="mall-one", address="1 A St", city="CityA", is_active=True)
        m2 = Mall(id=2, name="Mall Two", slug="mall-two", address="2 B St", city="CityB", is_active=True)
        db.add_all([m1, m2])

        f1 = Floor(id=1, mall_id=1, floor_code="G1", name="Garage 1", floor_level=1, total_slots=10, is_active=True)
        f2 = Floor(id=2, mall_id=1, floor_code="G2", name="Garage 2", floor_level=2, total_slots=10, is_active=True)
        f3 = Floor(id=3, mall_id=2, floor_code="L1", name="Level 1", floor_level=1, total_slots=10, is_active=True)
        db.add_all([f1, f2, f3])

        slots = [
            ParkingSlot(id=101, floor_id=1, slot_code="G1-S01", is_active=True),
            ParkingSlot(id=102, floor_id=1, slot_code="G1-S02", is_active=True),
            ParkingSlot(id=103, floor_id=1, slot_code="G1-S03", is_active=True),
            ParkingSlot(id=201, floor_id=2, slot_code="G2-S01", is_active=True),
            ParkingSlot(id=301, floor_id=3, slot_code="M2-S01", is_active=True),
        ]
        db.add_all(slots)

        cam1 = Camera(
            id=10,
            mall_id=1,
            floor_id=1,
            camera_code="CAM-GARAGE-01",
            name="Garage 1 North",
            source_type="RTSP",
            source_url="rtsp://127.0.0.1/stream1",
            status="OFFLINE",
        )
        cam2 = Camera(
            id=11,
            mall_id=2,
            floor_id=3,
            camera_code="CAM-MALL2-01",
            name="Mall 2 Level 1",
            source_type="RTSP",
            source_url="rtsp://127.0.0.1/stream2",
            status="OFFLINE",
        )
        cam_empty = Camera(
            id=12,
            mall_id=1,
            floor_id=2,
            camera_code="CAM-EMPTY-01",
            name="Unmapped Camera",
            source_type="WEBCAM",
            source_url="0",
            status="OFFLINE",
        )
        db.add_all([cam1, cam2, cam_empty])
        db.commit()
    finally:
        db.close()


class _FakeBox:
    def __init__(self, cls_id, conf, xyxy):
        self.cls = [type("_S", (), {"item": lambda self, v=cls_id: v})()]
        self.conf = [type("_S", (), {"item": lambda self, v=conf: v})()]
        self.xyxy = [type("_R", (), {"tolist": lambda self, x=list(xyxy): x})()]


class _FakeResult:
    def __init__(self, boxes):
        self.boxes = boxes


def _stub_yolo_detector(tmp_path, monkeypatch, boxes_fn):
    weights = tmp_path / "yolov8n.pt"
    weights.write_bytes(b"stub")

    class _YOLO:
        def __init__(self, _p):
            pass

        def __call__(self, frame, conf=0.10, verbose=False):
            return boxes_fn(frame, conf=conf, verbose=verbose)

    mod = types.ModuleType("ultralytics")
    mod.YOLO = _YOLO
    monkeypatch.setitem(sys.modules, "ultralytics", mod)
    return YOLOVehicleDetector(model_name=str(weights), confidence_threshold=0.35)


def test_01_camera_loads_three_valid_database_mappings(tmp_path):
    engine, SessionLocal = _create_isolated_db()
    _seed_two_malls(SessionLocal)
    db = SessionLocal()
    polys = [
        [[0.55, 0.25], [0.68, 0.25], [0.68, 0.65], [0.55, 0.65]],
        [[0.70, 0.25], [0.83, 0.25], [0.83, 0.65], [0.70, 0.65]],
        [[0.84, 0.25], [0.96, 0.25], [0.96, 0.65], [0.84, 0.65]],
    ]
    for sid, poly in zip([101, 102, 103], polys):
        db.add(CameraSlotMapping(camera_id=10, slot_id=sid, polygon_coordinates=json.dumps(poly)))
    db.commit()
    db.close()

    svc = AICameraService(
        camera_code="CAM-GARAGE-01",
        source_type="RTSP",
        source_url="rtsp://127.0.0.1/stream1",
        db_session_factory=SessionLocal,
        frame_cache_path=str(tmp_path / "cache.jpg"),
    )
    assert svc.mapping_status == MAPPING_STATUS_LOADED
    assert svc.active_camera_id == 10
    assert svc.active_mall_id == 1
    assert svc.active_floor_id == 1
    assert [m["slot_code"] for m in svc.slot_mappings] == ["G1-S01", "G1-S02", "G1-S03"]
    assert [m["polygon"] for m in svc.slot_mappings] == polys
    assert all(m["source"] == "DATABASE" for m in svc.slot_mappings)
    engine.dispose()


def test_02_camera_with_no_mappings_fails_safely(tmp_path):
    engine, SessionLocal = _create_isolated_db()
    _seed_two_malls(SessionLocal)

    svc = AICameraService(
        camera_code="CAM-EMPTY-01",
        source_type="WEBCAM",
        source_url="0",
        db_session_factory=SessionLocal,
        frame_cache_path=str(tmp_path / "cache.jpg"),
    )
    assert svc.mapping_status == MAPPING_STATUS_NO_MAPPINGS
    assert svc.slot_mappings == []
    code, health = build_health_payload(svc)
    assert code == 200
    assert health["status"] == "degraded"
    assert health["mapping_status"] == MAPPING_STATUS_NO_MAPPINGS
    assert health["mapped_slots_count"] == 0

    missing_res = load_validated_camera_mappings("CAM-UNKNOWN-99", db_session_factory=SessionLocal)
    assert not missing_res.valid
    assert missing_res.status == MAPPING_STATUS_CAMERA_NOT_FOUND
    engine.dispose()


@pytest.mark.parametrize(
    "bad_poly_raw,expected_reason",
    [
        ("not-valid-json", "INVALID_POLYGON_JSON"),
        ("[[0.1, 0.2], [0.3, 0.4]]", "TOO_FEW_POLYGON_POINTS"),
        ("[[0.1, 0.2], [0.3, 0.2], [0.5, 0.2]]", "ZERO_OR_DEGENERATE_AREA"),
        ("[[0.1, 0.1], [0.5, 0.5], [0.5, 0.1], [0.1, 0.5]]", "SELF_INTERSECTING_POLYGON"),
    ],
)
def test_03_camera_with_invalid_polygon_data_rejected(bad_poly_raw, expected_reason, tmp_path):
    engine, SessionLocal = _create_isolated_db()
    _seed_two_malls(SessionLocal)
    db = SessionLocal()
    db.add(CameraSlotMapping(camera_id=10, slot_id=101, polygon_coordinates=bad_poly_raw))
    db.commit()
    db.close()

    res = load_validated_camera_mappings("CAM-GARAGE-01", db_session_factory=SessionLocal)
    assert not res.valid
    assert res.status == MAPPING_STATUS_INVALID
    assert res.mappings == []
    assert res.rejected_mappings[0].reason == expected_reason

    svc = AICameraService(
        camera_code="CAM-GARAGE-01",
        source_type="RTSP",
        source_url="rtsp://127.0.0.1/stream1",
        db_session_factory=SessionLocal,
        frame_cache_path=str(tmp_path / "cache.jpg"),
    )
    assert svc.slot_mappings == []
    assert svc.matcher.slot_states["G1-S01"]["current_state"] == "UNKNOWN"
    engine.dispose()


def test_04_camera_with_duplicate_slot_mappings_rejected(tmp_path):
    # Use full ORM schema for all tables, replacing camera_slot_mappings without uq_camera_slot
    # so duplicate DB slot mappings for the same camera/slot can be verified end-to-end.
    db_file = tmp_path / "dup_mappings.db"
    engine = create_engine(f"sqlite:///{db_file}", connect_args={"check_same_thread": False})
    Base.metadata.create_all(bind=engine)
    SessionLocal = sessionmaker(autocommit=False, autoflush=False, bind=engine)
    _seed_two_malls(SessionLocal)

    with engine.begin() as conn:
        conn.execute(text("DROP TABLE camera_slot_mappings"))
        conn.execute(text(
            "CREATE TABLE camera_slot_mappings ("
            "id INTEGER PRIMARY KEY, camera_id INTEGER NOT NULL, "
            "slot_id INTEGER NOT NULL, polygon_coordinates TEXT NOT NULL, created_at DATETIME)"
        ))
        p1 = json.dumps([[0.10, 0.20], [0.20, 0.20], [0.20, 0.50], [0.10, 0.50]])
        p2 = json.dumps([[0.30, 0.20], [0.40, 0.20], [0.40, 0.50], [0.30, 0.50]])
        conn.execute(
            text("INSERT INTO camera_slot_mappings (id, camera_id, slot_id, polygon_coordinates) VALUES (1, 10, 101, :p1), (2, 10, 101, :p2)"),
            {"p1": p1, "p2": p2},
        )

    res = load_validated_camera_mappings("CAM-GARAGE-01", db_session_factory=SessionLocal)
    assert not res.valid
    assert res.status == MAPPING_STATUS_INVALID
    assert res.mappings == []
    assert len(res.rejected_mappings) == 2
    assert all(r.reason == "DUPLICATE_SLOT_MAPPING" for r in res.rejected_mappings)
    engine.dispose()


def test_05_mapping_belonging_to_different_camera_is_never_loaded(tmp_path):
    engine, SessionLocal = _create_isolated_db()
    _seed_two_malls(SessionLocal)
    db = SessionLocal()
    db.add(CameraSlotMapping(camera_id=10, slot_id=101, polygon_coordinates="[[0.1,0.1],[0.3,0.1],[0.3,0.4],[0.1,0.4]]"))
    db.add(CameraSlotMapping(camera_id=11, slot_id=301, polygon_coordinates="[[0.5,0.1],[0.7,0.1],[0.7,0.4],[0.5,0.4]]"))
    db.commit()
    db.close()

    svc1 = AICameraService(camera_code="CAM-GARAGE-01", source_type="RTSP", db_session_factory=SessionLocal, frame_cache_path=str(tmp_path / "c1.jpg"))
    svc2 = AICameraService(camera_code="CAM-MALL2-01", source_type="RTSP", db_session_factory=SessionLocal, frame_cache_path=str(tmp_path / "c2.jpg"))
    assert [m["slot_code"] for m in svc1.slot_mappings] == ["G1-S01"]
    assert [m["slot_code"] for m in svc2.slot_mappings] == ["M2-S01"]
    engine.dispose()


def test_06_cross_floor_and_cross_mall_mappings_rejected():
    engine, SessionLocal = _create_isolated_db()
    _seed_two_malls(SessionLocal)
    db = SessionLocal()
    # cam1 belongs to mall=1, floor=1; assign slot 201 (mall=1, floor=2) and slot 301 (mall=2, floor=3)
    db.add(CameraSlotMapping(camera_id=10, slot_id=201, polygon_coordinates="[[0.1,0.1],[0.3,0.1],[0.3,0.4],[0.1,0.4]]"))
    db.add(CameraSlotMapping(camera_id=10, slot_id=301, polygon_coordinates="[[0.5,0.1],[0.7,0.1],[0.7,0.4],[0.5,0.4]]"))
    db.commit()
    db.close()

    res = load_validated_camera_mappings("CAM-GARAGE-01", db_session_factory=SessionLocal)
    assert not res.valid
    assert res.mappings == []
    assert [r.reason for r in res.rejected_mappings] == ["SLOT_FLOOR_MISMATCH", "SLOT_MALL_MISMATCH"]

    # Facility/floor expectation mismatch on camera reassignment also fails closed
    mismatch_res = load_validated_camera_mappings("CAM-GARAGE-01", db_session_factory=SessionLocal, expected_mall_id=2)
    assert not mismatch_res.valid
    assert mismatch_res.status == MAPPING_STATUS_FACILITY_MISMATCH
    engine.dispose()


@pytest.mark.parametrize(
    "bad_coords_json,expected_reason",
    [
        ("[[NaN, 0.2], [0.3, 0.2], [0.3, 0.5], [0.1, 0.5]]", "NON_FINITE_COORDINATE"),
        ("[[Infinity, 0.2], [0.3, 0.2], [0.3, 0.5], [0.1, 0.5]]", "NON_FINITE_COORDINATE"),
        ("[[-Infinity, 0.2], [0.3, 0.2], [0.3, 0.5], [0.1, 0.5]]", "NON_FINITE_COORDINATE"),
        ("[[120, 100], [220, 100], [220, 200], [120, 200]]", "OUT_OF_NORMALIZED_BOUNDS"),
        ("[[-0.1, 0.2], [0.3, 0.2], [0.3, 0.5], [0.1, 0.5]]", "OUT_OF_NORMALIZED_BOUNDS"),
        ("[[0.1, 0.2], [1.2, 0.2], [0.3, 0.5], [0.1, 0.5]]", "OUT_OF_NORMALIZED_BOUNDS"),
        ("[[true, 0.2], [0.3, 0.2], [0.3, 0.5], [0.1, 0.5]]", "INVALID_COORDINATE_TYPE"),
    ],
)
def test_07_invalid_non_finite_and_out_of_bounds_coordinates_rejected(bad_coords_json, expected_reason):
    engine, SessionLocal = _create_isolated_db()
    _seed_two_malls(SessionLocal)
    db = SessionLocal()
    db.add(CameraSlotMapping(camera_id=10, slot_id=101, polygon_coordinates=bad_coords_json))
    db.commit()
    db.close()

    res = load_validated_camera_mappings("CAM-GARAGE-01", db_session_factory=SessionLocal)
    assert not res.valid
    assert res.mappings == []
    assert res.rejected_mappings[0].reason == expected_reason
    engine.dispose()


def test_08_frame_dimension_compatibility_and_mismatch_handling():
    poly = [[0.10, 0.25], [0.22, 0.25], [0.22, 0.70], [0.10, 0.70]]

    # Proportional normalized scaling (640x480 calibrated -> 1280x960 stream) succeeds
    ok, pts, reason = validate_polygon_coordinates(
        poly,
        frame_shape=(960, 1280, 3),
        expected_frame_size=(640, 480),
        allow_proportional_frame_scaling=True,
    )
    assert ok and pts == poly and reason is None

    # Aspect ratio mismatch (640x480 calibrated -> 1280x720 16:9 stream) fails validation safely
    bad_aspect, _, aspect_reason = validate_polygon_coordinates(
        poly,
        frame_shape=(720, 1280, 3),
        expected_frame_size=(640, 480),
        allow_proportional_frame_scaling=True,
    )
    assert not bad_aspect and "FRAME_ASPECT_MISMATCH" in aspect_reason

    # Exact-dimension policy rejects scaled stream
    bad_scale, _, scale_reason = validate_polygon_coordinates(
        poly,
        frame_shape=(960, 1280, 3),
        expected_frame_size=(640, 480),
        allow_proportional_frame_scaling=False,
    )
    assert not bad_scale and "FRAME_DIMENSIONS_MISMATCH" in scale_reason

    # Tiny collapsed frame fails pixel area/span checks safely
    tiny_ok, _, tiny_reason = validate_polygon_coordinates(poly, frame_shape=(4, 4, 3))
    assert not tiny_ok and tiny_reason in ("POLYGON_COLLAPSED_IN_FRAME", "POLYGON_PIXEL_AREA_TOO_SMALL")

    # Matcher records UNKNOWN instead of AVAILABLE on mismatched frame dimensions
    matcher = MultiFrameSlotMatcher(
        confirmation_threshold=2,
        unknown_threshold=2,
        expected_frame_size=(640, 480),
    )
    matcher.register_slot("G1-S01", initial_state="OCCUPIED")
    mappings = [{"slot_code": "G1-S01", "polygon": poly}]
    assert matcher.match_frame((720, 1280, 3), mappings, []) == []
    evs = matcher.match_frame((720, 1280, 3), mappings, [])
    assert [e["occupancy_state"] for e in evs] == ["UNKNOWN"]


def test_09_camera_switch_purges_previous_mappings_and_states(tmp_path, monkeypatch):
    engine, SessionLocal = _create_isolated_db()
    _seed_two_malls(SessionLocal)
    db = SessionLocal()
    db.add(CameraSlotMapping(camera_id=10, slot_id=101, polygon_coordinates="[[0.1,0.2],[0.3,0.2],[0.3,0.7],[0.1,0.7]]"))
    db.add(CameraSlotMapping(camera_id=11, slot_id=301, polygon_coordinates="[[0.6,0.2],[0.8,0.2],[0.8,0.7],[0.6,0.7]]"))
    db.commit()
    db.close()

    detector = _stub_yolo_detector(
        tmp_path,
        monkeypatch,
        lambda f, conf=0.10, verbose=False: [_FakeResult([_FakeBox(2, 0.90, [0.12 * 640, 0.25 * 480, 0.28 * 640, 0.65 * 480])])],
    )
    svc = AICameraService(
        camera_code="CAM-GARAGE-01",
        source_type="RTSP",
        source_url="rtsp://127.0.0.1/stream1",
        db_session_factory=SessionLocal,
        frame_cache_path=str(tmp_path / "cache.jpg"),
    )
    svc.detector = detector
    svc.matcher.confirmation_threshold = 2
    monkeypatch.setattr(svc, "send_occupancy_event", lambda _e: True)
    monkeypatch.setattr(svc, "get_frame", lambda: np.zeros((480, 640, 3), dtype=np.uint8))

    svc.step_iteration()
    svc.step_iteration()
    assert svc.matcher.slot_states["G1-S01"]["current_state"] == "OCCUPIED"

    # Switch to Mall 2 camera -> previous mappings, states, and facility identity must be completely purged
    svc.switch_camera("CAM-MALL2-01", expected_mall_id=2, expected_floor_id=3, source_type="RTSP", source_url="rtsp://127.0.0.1/stream2")
    assert svc.active_mall_id == 2
    assert svc.active_floor_id == 3
    assert [m["slot_code"] for m in svc.slot_mappings] == ["M2-S01"]
    assert "G1-S01" not in svc.matcher.slot_states
    assert list(svc.matcher.slot_states.keys()) == ["M2-S01"]
    assert svc.matcher.slot_states["M2-S01"]["current_state"] == "AVAILABLE"
    assert svc.matcher.slot_states["M2-S01"]["has_reliable_observation"] is False
    engine.dispose()


def test_10_mapping_reload_picks_up_updated_database_records(tmp_path):
    engine, SessionLocal = _create_isolated_db()
    _seed_two_malls(SessionLocal)
    db = SessionLocal()
    m1 = CameraSlotMapping(camera_id=10, slot_id=101, polygon_coordinates="[[0.1,0.2],[0.2,0.2],[0.2,0.5],[0.1,0.5]]")
    db.add(m1)
    db.commit()
    db.close()

    svc = AICameraService(
        camera_code="CAM-GARAGE-01",
        source_type="RTSP",
        db_session_factory=SessionLocal,
        frame_cache_path=str(tmp_path / "cache.jpg"),
    )
    assert [m["slot_code"] for m in svc.slot_mappings] == ["G1-S01"]

    # Update DB polygon and add a second mapping
    db2 = SessionLocal()
    row = db2.query(CameraSlotMapping).filter(CameraSlotMapping.camera_id == 10, CameraSlotMapping.slot_id == 101).first()
    updated_poly = [[0.15, 0.25], [0.28, 0.25], [0.28, 0.65], [0.15, 0.65]]
    row.polygon_coordinates = json.dumps(updated_poly)
    db2.add(CameraSlotMapping(camera_id=10, slot_id=102, polygon_coordinates="[[0.4,0.25],[0.55,0.25],[0.55,0.65],[0.4,0.65]]"))
    db2.commit()
    db2.close()

    svc.reload_mappings()
    assert svc.mapping_status == MAPPING_STATUS_LOADED
    assert [m["slot_code"] for m in svc.slot_mappings] == ["G1-S01", "G1-S02"]
    assert svc.slot_mappings[0]["polygon"] == updated_poly
    engine.dispose()


def test_11_demo_mode_remains_isolated_from_real_camera_db_mappings(tmp_path):
    engine, SessionLocal = _create_isolated_db()
    _seed_two_malls(SessionLocal)
    db = SessionLocal()
    # Real DB camera named CAM-GARAGE-01 uses slot G1-S01, NOT B1-A01..A03
    db.add(CameraSlotMapping(camera_id=10, slot_id=101, polygon_coordinates="[[0.55,0.25],[0.70,0.25],[0.70,0.70],[0.55,0.70]]"))
    db.commit()
    db.close()

    demo_svc = AICameraService(
        camera_code="CAM-GARAGE-01",
        source_type="DEMO",
        db_session_factory=SessionLocal,
        frame_cache_path=str(tmp_path / "demo.jpg"),
    )
    assert demo_svc.mapping_status == "DEMO_SIMULATOR"
    assert demo_svc.slot_mappings == DEMO_SIMULATOR_MAPPINGS

    real_svc = AICameraService(
        camera_code="CAM-GARAGE-01",
        source_type="RTSP",
        db_session_factory=SessionLocal,
        frame_cache_path=str(tmp_path / "real.jpg"),
    )
    assert real_svc.mapping_status == MAPPING_STATUS_LOADED
    assert [m["slot_code"] for m in real_svc.slot_mappings] == ["G1-S01"]

    # Unmapped real camera NEVER falls back to DEMO_SIMULATOR_MAPPINGS
    unmapped_svc = AICameraService(
        camera_code="CAM-EMPTY-01",
        source_type="WEBCAM",
        db_session_factory=SessionLocal,
        frame_cache_path=str(tmp_path / "empty.jpg"),
    )
    assert unmapped_svc.slot_mappings == []
    engine.dispose()


def test_12_missing_or_invalid_mappings_never_generate_available_or_occupied(tmp_path, monkeypatch):
    engine, SessionLocal = _create_isolated_db()
    _seed_two_malls(SessionLocal)
    db = SessionLocal()
    # Invalid mapping on CAM-GARAGE-01
    db.add(CameraSlotMapping(camera_id=10, slot_id=101, polygon_coordinates="[[100, 100], [200, 100], [200, 200], [100, 200]]"))
    db.commit()
    db.close()

    mode = {"empty": False}
    detector = _stub_yolo_detector(
        tmp_path,
        monkeypatch,
        lambda f, conf=0.10, verbose=False: [_FakeResult([])] if mode["empty"] else [_FakeResult([_FakeBox(2, 0.95, [50, 50, 300, 300])])],
    )
    published = []
    for code, stype in [("CAM-GARAGE-01", "RTSP"), ("CAM-EMPTY-01", "WEBCAM")]:
        svc = AICameraService(
            camera_code=code,
            source_type=stype,
            db_session_factory=SessionLocal,
            frame_cache_path=str(tmp_path / f"{code}.jpg"),
        )
        svc.detector = detector
        svc.matcher.confirmation_threshold = 2
        svc.matcher.unknown_threshold = 2
        monkeypatch.setattr(svc, "send_occupancy_event", lambda ev: published.append(ev) or True)
        monkeypatch.setattr(svc, "get_frame", lambda: np.zeros((480, 640, 3), dtype=np.uint8))

        mode["empty"] = False
        for _ in range(4):
            svc.step_iteration()
        mode["empty"] = True
        for _ in range(4):
            svc.step_iteration()

    assert [e for e in published if e["occupancy_state"] in ("OCCUPIED", "AVAILABLE")] == []
    engine.dispose()


def test_13_valid_db_mapping_emits_real_slot_code_on_occupied_and_available(tmp_path, monkeypatch):
    engine, SessionLocal = _create_isolated_db()
    _seed_two_malls(SessionLocal)
    db = SessionLocal()
    db.add(CameraSlotMapping(camera_id=10, slot_id=102, polygon_coordinates="[[0.55, 0.30], [0.75, 0.30], [0.75, 0.70], [0.55, 0.70]]"))
    db.commit()
    db.close()

    state = {"empty": False}
    detector = _stub_yolo_detector(
        tmp_path,
        monkeypatch,
        lambda f, conf=0.10, verbose=False: (
            [_FakeResult([])]
            if state["empty"]
            else [_FakeResult([_FakeBox(2, 0.91, [0.57 * 640, 0.32 * 480, 0.73 * 640, 0.68 * 480])])]
        ),
    )

    svc = AICameraService(
        camera_code="CAM-GARAGE-01",
        source_type="RTSP",
        source_url="rtsp://127.0.0.1/stream1",
        db_session_factory=SessionLocal,
        frame_cache_path=str(tmp_path / "cache.jpg"),
    )
    svc.detector = detector
    svc.matcher.confirmation_threshold = 3
    svc.matcher.unknown_threshold = 3
    sent_payloads = []
    monkeypatch.setattr(
        "ai.camera_service.requests.post",
        lambda url, json=None, headers=None, timeout=2.0: sent_payloads.append(json) or type("_R", (), {"status_code": 200, "json": lambda self: {"status": "success"}})(),
    )
    monkeypatch.setattr(svc, "get_frame", lambda: np.zeros((480, 640, 3), dtype=np.uint8))

    for _ in range(3):
        svc.step_iteration()
    assert len(sent_payloads) == 1
    assert sent_payloads[0]["camera_code"] == "CAM-GARAGE-01"
    assert sent_payloads[0]["slot_code"] == "G1-S02"
    assert sent_payloads[0]["mall_id"] == 1
    assert sent_payloads[0]["floor_id"] == 1
    assert sent_payloads[0]["occupancy_state"] == "OCCUPIED"

    state["empty"] = True
    for _ in range(3):
        svc.step_iteration()
    assert len(sent_payloads) == 2
    assert sent_payloads[1]["camera_code"] == "CAM-GARAGE-01"
    assert sent_payloads[1]["slot_code"] == "G1-S02"
    assert sent_payloads[1]["mall_id"] == 1
    assert sent_payloads[1]["floor_id"] == 1
    assert sent_payloads[1]["occupancy_state"] == "AVAILABLE"
    engine.dispose()
