"""
Three-task evaluation benchmark & visual evidence generator for:
  1. Gemini generative parking video (`gemini_car_entry_parking.mp4`)
  2. Real CCTV parking lot video (`WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4`)
  3. Synthetic benchmarks (`eval_clean_oblique.mp4`, `eval_clean_overhead.mp4`,
     and controlled 10-step entry->aisle->park->exit sequence)

Keeps synthetic, generative, and real CCTV domains strictly separate and outputs
independent metrics for Detection (Task A), Polygons (Task B), and Tracking &
Bay Association (Task C), plus annotated visual evidence frames and overlay MP4.
"""
from __future__ import annotations

import json
import os
from typing import Any, Dict, List

import cv2
import numpy as np

from ai.detector import (
    DetectionResult,
    MODE_YOLO_ACTIVE,
    STATUS_NO_VEHICLES,
    STATUS_RELIABLE_DETECTIONS,
)
from ai.evaluation.bay_gt_eval import evaluate_discovery_result
from ai.evaluation.occupancy_replay import run_occupancy_replay
from ai.evaluation.space_discovery import DiscoveryConfig, discover_parking_spaces_from_video
from ai.evaluation.tracking_eval import evaluate_replay_against_three_tasks
from ai.evaluation.video_replay import SyntheticVideoReplayer, probe_video
from ai.polygon_matcher import validate_polygon_coordinates


OUT_DIR = os.path.join("ai", "evaluation", "results", "tracking_association")


def _load_gemini_gt() -> Dict[str, Any]:
    with open(os.path.join("ai", "evaluation", "ground_truth", "gemini_car_entry_parking_gt.json"), encoding="utf-8") as f:
        return json.load(f)


def _draft_from_gemini_gt(gt: Dict[str, Any], video_path: str) -> Dict[str, Any]:
    props = probe_video(video_path)
    approved = []
    for idx, b in enumerate(gt["bays"]):
        approved.append({
            "candidate_id": f"CAND-{idx + 1:03d}",
            "draft_slot_id": b["slot_code"],
            "decision": "ACCEPTED",
            "active_polygon_norm": b["polygon_norm"],
        })
    return {
        "job_id": "disc-gemini-bench",
        "draft_id": "draft-gemini-bench",
        "source_video_sha256": props.sha256,
        "frame_dimensions": {"width": props.width, "height": props.height},
        "approved_bays": approved,
    }


def _draft_from_bay_gt(gt_path: str, video_path: str, job_id: str) -> tuple[Dict[str, Any], Dict[str, Any]]:
    props = probe_video(video_path)
    with open(gt_path, encoding="utf-8") as f:
        gt = json.load(f)
    approved = []
    for idx, b in enumerate(gt["bays"]):
        pts = [
            [
                max(0.0, min(1.0, round(pt[0] / props.width, 4))),
                max(0.0, min(1.0, round(pt[1] / props.height, 4))),
            ]
            for pt in b["polygon_px"]
        ]
        ok, vpts, _ = validate_polygon_coordinates(pts, frame_shape=(props.height, props.width))
        if not ok or vpts is None:
            continue
        approved.append({
            "candidate_id": f"CAND-{idx + 1:03d}",
            "draft_slot_id": f"DRAFT-{b['gt_id']}",
            "decision": "ACCEPTED",
            "active_polygon_norm": vpts,
        })
    return {
        "job_id": job_id,
        "draft_id": f"draft-{job_id}",
        "source_video_sha256": props.sha256,
        "frame_dimensions": {"width": props.width, "height": props.height},
        "approved_bays": approved,
    }, gt


def _render_timeline_visuals(video_path: str, timeline: Dict[str, Any], out_dir: str) -> Dict[str, Any]:
    """Render frame-by-frame annotated MP4 + milestone keyframe composite for Gemini replay."""
    os.makedirs(out_dir, exist_ok=True)
    snapshots = timeline.get("snapshots") or []
    approved = timeline.get("approved_spaces") or []
    poly_by_id = {sp["draft_space_id"]: sp["polygon_norm"] for sp in approved}

    cap = cv2.VideoCapture(video_path)
    w = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
    h = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    fps = float(cap.get(cv2.CAP_PROP_FPS) or 24.0)

    out_mp4 = os.path.join(out_dir, "gemini_tracking_overlay.mp4")
    fourcc = cv2.VideoWriter_fourcc(*"mp4v")
    writer = cv2.VideoWriter(out_mp4, fourcc, min(fps, 12.0), (w, h))

    milestone_frames = {0, 48, 72, 108, 168, 204, 228, 236}
    captured_panels: List[tuple[int, float, np.ndarray]] = []

    snap_by_fidx = {int(s["frame_index"]): s for s in snapshots}
    for s in snapshots:
        fidx = int(s["frame_index"])
        cap.set(cv2.CAP_PROP_POS_FRAMES, fidx)
        ok, frame = cap.read()
        if not ok:
            continue
        vis = frame.copy()
        overlay = vis.copy()

        states = s.get("states") or {}
        for sid, poly in poly_by_id.items():
            px = np.array([[int(round(p[0] * w)), int(round(p[1] * h))] for p in poly], dtype=np.int32)
            st = (states.get(sid) or {}).get("occupancy_state", "UNKNOWN")
            col = (0, 200, 90) if st == "AVAILABLE" else ((0, 60, 240) if st == "OCCUPIED" else (0, 175, 255))
            cv2.fillPoly(overlay, [px], col)
            cv2.polylines(vis, [px], True, col, 2)
            cx = int(px[:, 0].mean())
            cy = int(px[:, 1].mean())
            cv2.putText(vis, sid.replace("DRAFT-", ""), (cx - 16, cy), cv2.FONT_HERSHEY_SIMPLEX, 0.45, (255, 255, 255), 1, cv2.LINE_AA)

        cv2.addWeighted(overlay, 0.22, vis, 0.78, 0.0, vis)

        for tv in s.get("tracked_vehicles") or []:
            nb = tv.get("norm_box")
            if not nb or len(nb) != 4:
                continue
            x1, y1, x2, y2 = int(nb[0] * w), int(nb[1] * h), int(nb[2] * w), int(nb[3] * h)
            motion = str(tv.get("motion_state") or "TRACK").upper()
            bcol = (255, 210, 40) if motion == "STATIONARY" else (0, 215, 255)
            cv2.rectangle(vis, (x1, y1), (x2, y2), bcol, 2)

            gc = tv.get("ground_contact_norm") or [(nb[0] + nb[2]) / 2.0, nb[1] + 0.80 * (nb[3] - nb[1])]
            gx, gy = int(gc[0] * w), int(gc[1] * h)
            cv2.circle(vis, (gx, gy), 6, (0, 0, 255), -1)
            cv2.circle(vis, (gx, gy), 7, (255, 255, 255), 1)

            assoc_sid = tv.get("associated_slot_id")
            if assoc_sid and assoc_sid in poly_by_id:
                pts = poly_by_id[assoc_sid]
                bcx = int(sum(p[0] for p in pts) / len(pts) * w)
                bcy = int(sum(p[1] for p in pts) / len(pts) * h)
                cv2.line(vis, (gx, gy), (bcx, bcy), (0, 255, 255), 2, cv2.LINE_AA)

            lbl = f"{tv.get('track_label', 'T?')} {tv.get('class', 'car')} ({motion}) -> {assoc_sid or 'AISLE'}"
            cv2.rectangle(vis, (x1, max(0, y1 - 24)), (min(w, x1 + len(lbl) * 9 + 12), max(24, y1)), (15, 20, 35), -1)
            cv2.putText(vis, lbl, (x1 + 5, max(18, y1 - 6)), cv2.FONT_HERSHEY_SIMPLEX, 0.5, bcol, 1, cv2.LINE_AA)

        sc = s.get("summary_counts") or {}
        hud = f"t={s['timestamp_seconds']:.2f}s | AVAIL={sc.get('available', 0)} OCC={sc.get('occupied', 0)} UNK={sc.get('unknown', 0)}"
        cv2.rectangle(vis, (12, 12), (560, 44), (15, 20, 35), -1)
        cv2.putText(vis, hud, (20, 34), cv2.FONT_HERSHEY_SIMPLEX, 0.6, (255, 255, 255), 2, cv2.LINE_AA)

        writer.write(vis)
        if fidx in milestone_frames:
            captured_panels.append((fidx, float(s["timestamp_seconds"]), vis.copy()))

    cap.release()
    writer.release()

    # Build 4x2 high-res visual timeline storyboard PNG
    storyboard_path = os.path.join(out_dir, "gemini_sequence_storyboard.png")
    if captured_panels:
        pw, ph = 640, 360
        cols, rows = 2, (len(captured_panels) + 1) // 2
        board = np.zeros((rows * ph + 32, cols * pw, 3), dtype=np.uint8)
        board[:] = (16, 20, 28)
        for idx, (fidx, ts, img) in enumerate(captured_panels):
            r, c = divmod(idx, cols)
            resized = cv2.resize(img, (pw, ph))
            board[r * ph:(r + 1) * ph, c * pw:(c + 1) * pw] = resized
        cv2.putText(
            board,
            "BayPilot Tracked Vehicle Entry -> Aisle Pass -> Park in F-12 Sequence (ByteTrack + Ground-Contact 1-to-1)",
            (16, rows * ph + 22),
            cv2.FONT_HERSHEY_SIMPLEX,
            0.65,
            (180, 230, 255),
            2,
            cv2.LINE_AA,
        )
        cv2.imwrite(storyboard_path, board)

    return {
        "overlay_video_path": out_mp4,
        "storyboard_png_path": storyboard_path,
        "rendered_frames": len(snapshots),
        "storyboard_keyframes": [f for f, _, _ in captured_panels],
    }


def _run_synthetic_entry_exit_check() -> Dict[str, Any]:
    """
    Controlled synthetic 10-step benchmark testing BOTH entry into a bay while
    an aisle overhang touches neighbors AND exit leaving the bay EMPTY->AVAILABLE.
    """
    bay_a = [[0.10, 0.16], [0.35, 0.16], [0.35, 0.45], [0.10, 0.45]]
    bay_b = [[0.40, 0.16], [0.65, 0.16], [0.65, 0.45], [0.40, 0.45]]
    syn = SyntheticVideoReplayer(total_frames=24, fps=6.0, width=800, height=600)
    draft = {
        "job_id": "disc-syn-entry-exit",
        "draft_id": "draft-syn-entry-exit",
        "source_video_sha256": syn.sha256,
        "frame_dimensions": {"width": 800, "height": 600},
        "approved_bays": [
            {"candidate_id": "C-1", "draft_slot_id": "DRAFT-A01", "decision": "ACCEPTED", "active_polygon_norm": bay_a},
            {"candidate_id": "C-2", "draft_slot_id": "DRAFT-B02", "decision": "ACCEPTED", "active_polygon_norm": bay_b},
        ],
    }

    # Frames 0..3: empty
    # Frames 4..8: car moves rapidly across foreground aisle (bbox top overlaps BAY-A/B bottom, ground contact in aisle)
    # Frames 9..10: car turns smoothly into BAY-B (decreasing step, overlapping smoothly with previous frame)
    # Frames 11..16: car rests stationary inside BAY-B ([340, 120, 500, 260])
    # Frames 17..23: car departs and lot becomes empty again -> BAY-B transitions OCCUPIED -> AVAILABLE
    def _syn_box(idx: int):
        if 4 <= idx <= 8:
            x1 = 60 + (idx - 4) * 65
            return [float(x1), 210.0, float(x1 + 160), 380.0], None
        if idx == 9:
            return [330.0, 175.0, 490.0, 325.0], "DRAFT-B02"
        if idx == 10:
            return [340.0, 145.0, 500.0, 290.0], "DRAFT-B02"
        if 11 <= idx <= 16:
            return [340.0, 120.0, 500.0, 260.0], "DRAFT-B02"
        return None, None

    class _SeqDet:
        def detect_vehicles_with_status(self, frame):
            idx = getattr(self, "_i", 0)
            self._i = idx + 1
            dets = []
            box, _ = _syn_box(idx)
            if box is not None:
                dets.append({
                    "class": "car", "confidence": 0.94, "reliable": True, "is_uncertain": False,
                    "box": box,
                    "norm_box": [box[0] / 800.0, box[1] / 600.0, box[2] / 800.0, box[3] / 600.0],
                })
            status = STATUS_RELIABLE_DETECTIONS if dets else STATUS_NO_VEHICLES
            return DetectionResult(status=status, mode=MODE_YOLO_ACTIVE, detections=dets, frame_shape=frame.shape)

    tl = run_occupancy_replay(
        synthetic_replayer=syn,
        draft_payload=draft,
        processing_fps=6.0,
        confirmation_threshold=3,
        unknown_threshold=3,
        detector=_SeqDet(),
    )

    gt_frames = []
    for fidx in range(24):
        ts = fidx / 6.0
        vehicles = []
        box, exp_bay = _syn_box(fidx)
        if box is not None:
            vehicles.append({
                "gt_track_id": "SYN-1",
                "vehicle_class": "car",
                "box_px": box,
                "expected_bay_id": exp_bay,
            })
        bstates = {
            "DRAFT-A01": "AVAILABLE" if fidx >= 2 else "UNKNOWN",
            "DRAFT-B02": "OCCUPIED" if 13 <= fidx <= 18 else ("AVAILABLE" if fidx >= 2 else "UNKNOWN"),
        }
        gt_frames.append({
            "frame_index": fidx,
            "timestamp_seconds": ts,
            "boxes_annotated": True,
            "must_be_associated": (fidx >= 11),
            "vehicles": vehicles,
            "bay_states": bstates,
        })

    gt_manifest = {
        "gt_unique_vehicles": 1,
        "expected_transitions": [
            {"draft_space_id": "DRAFT-B02", "timestamp_seconds": 13 / 6.0, "previous_state": "AVAILABLE", "new_state": "OCCUPIED"},
            {"draft_space_id": "DRAFT-B02", "timestamp_seconds": 19 / 6.0, "previous_state": "OCCUPIED", "new_state": "AVAILABLE"},
        ],
        "frames": gt_frames,
    }
    res = evaluate_replay_against_three_tasks(
        dataset_name="synthetic_entry_aisle_park_exit",
        domain_category="SYNTHETIC_BENCHMARK",
        timeline=tl,
        gt_manifest=gt_manifest,
    )
    return {"evaluation": res.to_dict(), "transitions": tl["transitions"]}


def _run_synthetic_multi_vehicle_occlusion_check() -> Dict[str, Any]:
    """
    Controlled multi-vehicle synthetic benchmark covering all 8 tracking scenarios:
      1. Vehicle 1 enters camera view
      2. Moves through aisle
      3. Parks in Bay A
      4. Remains stationary
      5. Vehicle 2 enters
      6. Vehicle 2 temporarily disappears/dims behind an obstacle (low-conf Stage-2 recovery, 0 ID switches)
      7. Multiple vehicles parked simultaneously (Bay A + Bay B)
      8. Vehicle 1 exits (Bay A -> AVAILABLE) while Bay B remains OCCUPIED
    """
    bay_a = [[0.08, 0.14], [0.32, 0.14], [0.32, 0.44], [0.08, 0.44]]
    bay_b = [[0.44, 0.14], [0.68, 0.14], [0.68, 0.44], [0.44, 0.44]]
    syn = SyntheticVideoReplayer(total_frames=28, fps=6.0, width=800, height=600)
    draft = {
        "job_id": "disc-syn-multi-occ",
        "draft_id": "draft-syn-multi-occ",
        "source_video_sha256": syn.sha256,
        "frame_dimensions": {"width": 800, "height": 600},
        "approved_bays": [
            {"candidate_id": "C-1", "draft_slot_id": "DRAFT-A01", "decision": "ACCEPTED", "active_polygon_norm": bay_a},
            {"candidate_id": "C-2", "draft_slot_id": "DRAFT-B02", "decision": "ACCEPTED", "active_polygon_norm": bay_b},
        ],
    }

    def _car1(idx: int):
        if 2 <= idx <= 4:
            x1 = 20.0 + (idx - 2) * 30.0
            return [x1, 310.0, x1 + 140.0, 440.0], None, True, 0.93
        if idx == 5:
            return [90.0, 220.0, 230.0, 350.0], "DRAFT-A01", True, 0.92
        if 6 <= idx <= 19:
            return [92.0, 108.0, 232.0, 240.0], "DRAFT-A01", True, 0.94
        return None, None, True, 0.0

    def _car2(idx: int):
        if 8 <= idx <= 9:
            x1 = 560.0 - (idx - 8) * 55.0
            return [x1, 315.0, x1 + 140.0, 445.0], None, True, 0.91
        if 10 <= idx <= 11:
            # Obstacle occlusion simulation: dimmed low-conf detection recovered via ByteTrack Stage-2
            x1 = 440.0 - (idx - 10) * 40.0
            return [x1, 315.0, x1 + 140.0, 445.0], None, False, 0.20
        if idx == 12:
            return [375.0, 210.0, 515.0, 340.0], "DRAFT-B02", True, 0.90
        if 13 <= idx <= 27:
            return [378.0, 108.0, 518.0, 240.0], "DRAFT-B02", True, 0.93
        return None, None, True, 0.0

    class _MultiDet:
        def detect_vehicles_with_status(self, frame):
            idx = getattr(self, "_i", 0)
            self._i = idx + 1
            rel: List[Dict[str, Any]] = []
            unc: List[Dict[str, Any]] = []
            for box, _, is_rel, conf in (_car1(idx), _car2(idx)):
                if box is None:
                    continue
                d = {
                    "class": "car",
                    "confidence": conf,
                    "reliable": is_rel,
                    "is_uncertain": not is_rel,
                    "box": box,
                    "norm_box": [box[0] / 800.0, box[1] / 600.0, box[2] / 800.0, box[3] / 600.0],
                }
                (rel if is_rel else unc).append(d)
            if rel:
                status = STATUS_RELIABLE_DETECTIONS
            elif unc:
                status = STATUS_RELIABLE_DETECTIONS
            else:
                status = STATUS_NO_VEHICLES
            return DetectionResult(
                status=status,
                mode=MODE_YOLO_ACTIVE,
                detections=rel,
                uncertain_detections=unc,
                frame_shape=frame.shape,
            )

    tl = run_occupancy_replay(
        synthetic_replayer=syn,
        draft_payload=draft,
        processing_fps=6.0,
        confirmation_threshold=3,
        unknown_threshold=4,
        detector=_MultiDet(),
    )

    gt_frames = []
    for fidx in range(28):
        ts = fidx / 6.0
        vehicles = []
        b1, e1, r1, _ = _car1(fidx)
        b2, e2, r2, _ = _car2(fidx)
        if b1 is not None:
            vehicles.append({"gt_track_id": "SYN-M1", "vehicle_class": "car", "box_px": b1, "expected_bay_id": e1})
        if b2 is not None:
            vehicles.append({"gt_track_id": "SYN-M2", "vehicle_class": "car", "box_px": b2, "expected_bay_id": e2})
        bstates = {
            "DRAFT-A01": "OCCUPIED" if 9 <= fidx <= 19 else ("AVAILABLE" if fidx >= 2 else "UNKNOWN"),
            "DRAFT-B02": "OCCUPIED" if fidx >= 16 else ("AVAILABLE" if fidx >= 2 else "UNKNOWN"),
        }
        gt_frames.append({
            "frame_index": fidx,
            "timestamp_seconds": ts,
            "boxes_annotated": True,
            "must_be_associated": (6 <= fidx <= 19) or (fidx >= 14),
            "vehicles": vehicles,
            "bay_states": bstates,
        })

    gt_manifest = {
        "gt_unique_vehicles": 2,
        "expected_transitions": [
            {"draft_space_id": "DRAFT-A01", "timestamp_seconds": 9 / 6.0, "previous_state": "AVAILABLE", "new_state": "OCCUPIED"},
            {"draft_space_id": "DRAFT-B02", "timestamp_seconds": 16 / 6.0, "previous_state": "AVAILABLE", "new_state": "OCCUPIED"},
            {"draft_space_id": "DRAFT-A01", "timestamp_seconds": 22 / 6.0, "previous_state": "OCCUPIED", "new_state": "AVAILABLE"},
        ],
        "frames": gt_frames,
    }
    res = evaluate_replay_against_three_tasks(
        dataset_name="synthetic_multi_vehicle_occlusion_8_scenarios",
        domain_category="SYNTHETIC_BENCHMARK",
        timeline=tl,
        gt_manifest=gt_manifest,
    )
    return {"evaluation": res.to_dict(), "transitions": tl["transitions"]}


def run_all_tracking_benchmarks(out_dir: str = OUT_DIR) -> Dict[str, Any]:
    os.makedirs(out_dir, exist_ok=True)

    # 1. Gemini Generative Car Entry & Parking Video
    gemini_vp = os.path.join("ai", "evaluation", "footage", "gemini_car_entry_parking.mp4")
    gemini_gt = _load_gemini_gt()
    gemini_draft = _draft_from_gemini_gt(gemini_gt, gemini_vp)
    gemini_tl = run_occupancy_replay(
        video_path=gemini_vp,
        draft_payload=gemini_draft,
        processing_fps=6.0,
        confidence_threshold=0.25,
        confirmation_threshold=3,
        unknown_threshold=3,
    )
    gemini_eval = evaluate_replay_against_three_tasks(
        dataset_name="gemini_car_entry_parking",
        domain_category="GENERATIVE_VIDEO",
        timeline=gemini_tl,
        gt_manifest=gemini_gt,
    )
    gemini_vis = _render_timeline_visuals(gemini_vp, gemini_tl, out_dir)

    # 2. Real CCTV: WhatsApp Video (calibrated 7-keyframe tracking GT + independent bay polygons!)
    wa_vp = os.path.join("ai", "evaluation", "footage", "WhatsApp Video 2026-11-25 at 8.38.22 PM.mp4")
    wa_gt_path = os.path.join("ai", "evaluation", "ground_truth", "whatsapp_lot_gt.json")
    wa_trk_gt_path = os.path.join("ai", "evaluation", "ground_truth", "whatsapp_tracking_gt.json")
    wa_draft, _ = _draft_from_bay_gt(wa_gt_path, wa_vp, "disc-wa-bench")
    wa_tl = run_occupancy_replay(
        video_path=wa_vp,
        draft_payload=wa_draft,
        processing_fps=6.0,
        confidence_threshold=0.25,
        confirmation_threshold=2,
        unknown_threshold=3,
    )
    with open(wa_trk_gt_path, encoding="utf-8") as f:
        wa_eval_gt = json.load(f)
    wa_disc = discover_parking_spaces_from_video(wa_vp, config=DiscoveryConfig(sample_count=12))
    wa_poly_eval = evaluate_discovery_result(wa_disc, wa_gt_path)
    wa_eval = evaluate_replay_against_three_tasks(
        dataset_name="whatsapp_real_cctv",
        domain_category="REAL_CCTV",
        timeline=wa_tl,
        gt_manifest=wa_eval_gt,
        polygon_eval_summary=wa_poly_eval,
    )

    # 3. Synthetic Empty Lot Benchmarks (Clean Oblique & Clean Overhead)
    syn_results = []
    for ds_name, rel_vp, rel_gt in [
        ("eval_clean_oblique", "ai/evaluation/footage/benchmark/eval_clean_oblique.mp4", "ai/evaluation/ground_truth/eval_clean_oblique_gt.json"),
        ("eval_clean_overhead", "ai/evaluation/footage/benchmark/eval_clean_overhead.mp4", "ai/evaluation/ground_truth/eval_clean_overhead_gt.json"),
    ]:
        s_draft, s_raw_gt = _draft_from_bay_gt(rel_gt, rel_vp, f"disc-{ds_name}")
        s_tl = run_occupancy_replay(
            video_path=rel_vp,
            draft_payload=s_draft,
            processing_fps=6.0,
            confidence_threshold=0.25,
            confirmation_threshold=2,
            unknown_threshold=3,
        )
        s_bst = {ab["draft_slot_id"]: "AVAILABLE" for ab in s_draft["approved_bays"]}
        s_gt = {
            "gt_unique_vehicles": 0,
            "static_occupied_bays": [],
            "expected_transitions": [],
            "frames": [{"frame_index": 40, "timestamp_seconds": 40.0 / 12.0, "boxes_annotated": True, "vehicles": [], "bay_states": s_bst}],
        }
        s_disc = discover_parking_spaces_from_video(rel_vp, config=DiscoveryConfig(sample_count=6))
        s_poly = evaluate_discovery_result(s_disc, rel_gt)
        s_eval = evaluate_replay_against_three_tasks(
            dataset_name=ds_name,
            domain_category="SYNTHETIC_BENCHMARK",
            timeline=s_tl,
            gt_manifest=s_gt,
            polygon_eval_summary=s_poly,
        )
        syn_results.append(s_eval.to_dict())

    entry_exit = _run_synthetic_entry_exit_check()
    syn_results.append(entry_exit["evaluation"])
    multi_occ = _run_synthetic_multi_vehicle_occlusion_check()
    syn_results.append(multi_occ["evaluation"])

    report = {
        "generative_video": {
            "evaluation": gemini_eval.to_dict(),
            "visuals": gemini_vis,
            "transitions": gemini_tl["transitions"],
            "perf": gemini_tl["performance_metrics"],
        },
        "real_cctv": {
            "evaluation": wa_eval.to_dict(),
            "latest_summary": wa_tl["latest_snapshot"]["summary_counts"],
            "transitions_count": len(wa_tl["transitions"]),
            "perf": wa_tl["performance_metrics"],
        },
        "synthetic_benchmarks": syn_results,
    }

    report_json = os.path.join(out_dir, "tracking_benchmark_report.json")
    with open(report_json, "w", encoding="utf-8") as f:
        json.dump(report, f, indent=2)
    return report


if __name__ == "__main__":
    rep = run_all_tracking_benchmarks()
    print(json.dumps({
        "gemini": {
            "task_a": rep["generative_video"]["evaluation"]["task_a_detection"],
            "task_c": rep["generative_video"]["evaluation"]["task_c_tracking_association"],
            "passed": rep["generative_video"]["evaluation"]["passed"],
            "perf": rep["generative_video"]["perf"],
            "visuals": rep["generative_video"]["visuals"],
        },
        "real_cctv_whatsapp": {
            "task_a": rep["real_cctv"]["evaluation"]["task_a_detection"],
            "task_b_poly": rep["real_cctv"]["evaluation"]["task_b_polygons"],
            "task_c": rep["real_cctv"]["evaluation"]["task_c_tracking_association"],
            "summary": rep["real_cctv"]["latest_summary"],
            "perf": rep["real_cctv"]["perf"],
        },
        "synthetic": [
            {"name": s["dataset_name"], "passed": s["passed"], "task_a": s["task_a_detection"], "task_c": s["task_c_tracking_association"]}
            for s in rep["synthetic_benchmarks"]
        ],
    }, indent=2))
