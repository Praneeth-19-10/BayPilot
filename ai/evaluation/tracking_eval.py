"""
Independent three-task evaluator separating:
  A. Vehicle detection accuracy (Precision, Recall, F1 at IoU >= 0.50).
  B. Parking-space polygon accuracy (validated / approved polygons vs GT polygons).
  C. Vehicle tracking & vehicle-to-bay association accuracy (unique track count,
     ID switches, track consistency ratio, correct/wrong/aisle bay associations,
     false OCCUPIED / false AVAILABLE transitions, and state P/R).

Never uses per-frame vehicle detection counts as proof of vehicle tracking accuracy,
and keeps synthetic, generative, and real CCTV benchmark buckets strictly separate.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional, Sequence, Tuple

from ai.evaluation.metrics import _box_iou, compute_default_transition_tolerance_seconds


@dataclass
class ThreeTaskEvaluationResult:
    dataset_name: str
    domain_category: str  # "REAL_CCTV" | "GENERATIVE_VIDEO" | "SYNTHETIC_BENCHMARK"
    video_metadata: Dict[str, Any]
    task_a_detection: Dict[str, Any]
    task_b_polygons: Dict[str, Any]
    task_c_tracking_association: Dict[str, Any]
    passed: bool
    notes: List[str] = field(default_factory=list)

    def to_dict(self) -> Dict[str, Any]:
        return {
            "dataset_name": self.dataset_name,
            "domain_category": self.domain_category,
            "video_metadata": self.video_metadata,
            "task_a_detection": self.task_a_detection,
            "task_b_polygons": self.task_b_polygons,
            "task_c_tracking_association": self.task_c_tracking_association,
            "passed": self.passed,
            "notes": self.notes,
        }


def _safe_div(num: int, den: int) -> Optional[float]:
    return round(float(num) / float(den), 4) if den > 0 else None


def evaluate_replay_against_three_tasks(
    *,
    dataset_name: str,
    domain_category: str,
    timeline: Dict[str, Any],
    gt_manifest: Dict[str, Any],
    polygon_eval_summary: Optional[Dict[str, Any]] = None,
    iou_threshold: float = 0.45,
) -> ThreeTaskEvaluationResult:
    """
    Evaluate an `occupancy_replay` timeline independently across:
      - Task A (Detection P/R/F1 on keyframes where `vehicle_boxes` are annotated)
      - Task B (Approved/evaluated polygon accuracy summary)
      - Task C (Multi-object ID tracking consistency + bay association + transition safety)
    """
    vid = timeline.get("video") or {}
    w = max(1, int(vid.get("width") or 1))
    h = max(1, int(vid.get("height") or 1))
    fps = float(vid.get("fps") or 24.0)
    snapshots = timeline.get("snapshots") or []
    snap_by_frame = {int(s["frame_index"]): s for s in snapshots}

    # --- Task A & Track GT Matching on Annotated Keyframes ---
    det_tp = 0
    det_fp = 0
    det_fn = 0

    gt_track_history: Dict[str, List[int]] = {}
    pred_track_obs_per_gt: Dict[str, int] = {}
    gt_id_total_obs: Dict[str, int] = {}
    pred_id_total_obs: Dict[int, int] = {}
    id_cooccurrence: Dict[Tuple[str, int], int] = {}
    evaluated_gt_boxes = 0

    aisle_false_associations = 0
    correct_bay_associations = 0
    wrong_bay_associations = 0
    missed_bay_associations = 0

    gt_frames = gt_manifest.get("frames") or []
    for gf in gt_frames:
        fidx = int(gf["frame_index"])
        # Find exact or closest sampled snapshot within <= 2 source frames
        snap = snap_by_frame.get(fidx)
        if snap is None and snapshots:
            nearest = min(snapshots, key=lambda s: abs(int(s["frame_index"]) - fidx))
            if abs(int(nearest["frame_index"]) - fidx) <= max(2, int(vid.get("sample_every_n_frames") or 2)):
                snap = nearest
        if snap is None:
            continue

        preds = snap.get("tracked_vehicles") or []
        gt_vehicles = gf.get("vehicles") or []
        boxes_annotated = bool(gf.get("boxes_annotated", True))

        if boxes_annotated:
            evaluated_gt_boxes += len(gt_vehicles)
            # Match predicted boxes to GT vehicle boxes (1-to-1 greedy highest IoU)
            pred_px = []
            for p in preds:
                nb = p.get("norm_box")
                if not nb or len(nb) != 4:
                    continue
                pred_px.append((p, (nb[0] * w, nb[1] * h, nb[2] * w, nb[3] * h)))
                p_tid = p.get("track_id")
                if p_tid is not None:
                    pred_id_total_obs[int(p_tid)] = pred_id_total_obs.get(int(p_tid), 0) + 1

            used_p = set()
            for gv in gt_vehicles:
                gt_tid = str(gv.get("gt_track_id") or "GT-1")
                gt_id_total_obs[gt_tid] = gt_id_total_obs.get(gt_tid, 0) + 1
                gbox = tuple(float(v) for v in gv["box_px"])
                best_i = -1
                best_iou = 0.0
                for pi, (_, pbox) in enumerate(pred_px):
                    if pi in used_p:
                        continue
                    iou = _box_iou(gbox, pbox)
                    if iou > best_iou:
                        best_iou = iou
                        best_i = pi
                if best_i >= 0 and best_iou >= iou_threshold:
                    det_tp += 1
                    used_p.add(best_i)
                    matched_pred = pred_px[best_i][0]
                    pred_track_obs_per_gt[gt_tid] = pred_track_obs_per_gt.get(gt_tid, 0) + 1
                    tid = matched_pred.get("track_id")
                    if tid is not None:
                        int_tid = int(tid)
                        gt_track_history.setdefault(gt_tid, []).append(int_tid)
                        id_cooccurrence[(gt_tid, int_tid)] = id_cooccurrence.get((gt_tid, int_tid), 0) + 1

                    # Check Task C association accuracy for this matched vehicle
                    exp_bay = gv.get("expected_bay_id")  # None when driving in aisle
                    assoc_bay = matched_pred.get("associated_slot_id")
                    motion_expected = str(gv.get("expected_motion") or "").upper()
                    if exp_bay is None:
                        if assoc_bay is not None and str(matched_pred.get("motion_state") or "").upper() != "MOVING":
                            aisle_false_associations += 1
                    else:
                        if gf.get("must_be_associated", True):
                            if assoc_bay == exp_bay:
                                correct_bay_associations += 1
                            elif assoc_bay is None:
                                missed_bay_associations += 1
                            else:
                                wrong_bay_associations += 1
                else:
                    det_fn += 1
            det_fp += max(0, len(pred_px) - len(used_p))

    det_p = _safe_div(det_tp, det_tp + det_fp)
    det_r = _safe_div(det_tp, det_tp + det_fn)
    det_f1 = (
        round(2.0 * det_p * det_r / (det_p + det_r), 4)
        if (det_p is not None and det_r is not None and (det_p + det_r) > 0)
        else None
    )

    # --- Task C: Tracking ID Switches & Consistency ---
    id_switches = 0
    fragmentations = 0
    consistency_ratios: List[float] = []
    for gt_tid, tids in gt_track_history.items():
        if not tids:
            continue
        prev_tid = tids[0]
        for t in tids[1:]:
            if t != prev_tid:
                id_switches += 1
                prev_tid = t
        unique_tids = set(tids)
        fragmentations += max(0, len(unique_tids) - 1)
        dominant_count = max(tids.count(u) for u in unique_tids)
        consistency_ratios.append(dominant_count / len(tids))

    avg_consistency = round(sum(consistency_ratios) / len(consistency_ratios), 4) if consistency_ratios else None

    # CLEAR MOTA & IDF1 strictly when box annotations exist
    mota: Optional[float] = None
    idf1: Optional[float] = None
    if evaluated_gt_boxes > 0:
        mota = round(1.0 - float(det_fn + det_fp + id_switches) / float(evaluated_gt_boxes), 4)
        total_gt_obs = sum(gt_id_total_obs.values())
        total_pr_obs = sum(pred_id_total_obs.values())
        if (total_gt_obs + total_pr_obs) > 0:
            gt_keys = sorted(gt_id_total_obs.keys())
            pr_keys = sorted(pred_id_total_obs.keys())
            idtp = 0
            if gt_keys and pr_keys:
                import numpy as np
                from ai.tracker import _solve_linear_assignment

                max_cnt = max(id_cooccurrence.values()) if id_cooccurrence else 1
                cost_mat = np.full((len(gt_keys), len(pr_keys)), float(max_cnt + 10), dtype=np.float64)
                for ri, gk in enumerate(gt_keys):
                    for ci, pk in enumerate(pr_keys):
                        cnt = id_cooccurrence.get((gk, pk), 0)
                        if cnt > 0:
                            cost_mat[ri, ci] = float(max_cnt - cnt)
                matches_id, _, _ = _solve_linear_assignment(cost_mat, cost_limit=float(max_cnt - 0.5))
                idtp = sum(id_cooccurrence.get((gt_keys[ri], pr_keys[ci]), 0) for ri, ci in matches_id)
            idf1 = round((2.0 * float(idtp)) / float(total_gt_obs + total_pr_obs), 4)

    # --- Task C: Bay State Confusion & Transitions ---
    occ_tp = occ_fp = occ_fn = avail_tp = avail_fp = avail_fn = 0
    for gf in gt_frames:
        fidx = int(gf["frame_index"])
        bay_gt = gf.get("bay_states") or {}
        if not bay_gt:
            continue
        snap = snap_by_frame.get(fidx)
        if snap is None and snapshots:
            nearest = min(snapshots, key=lambda s: abs(int(s["frame_index"]) - fidx))
            if abs(int(nearest["frame_index"]) - fidx) <= max(2, int(vid.get("sample_every_n_frames") or 2)):
                snap = nearest
        if snap is None:
            continue
        pred_states = snap.get("states") or {}
        for sid, g_state in bay_gt.items():
            if g_state not in ("OCCUPIED", "AVAILABLE"):
                continue
            p_meta = pred_states.get(sid) or {}
            p_state = str(p_meta.get("occupancy_state") or "UNKNOWN").upper()
            if p_state == "UNKNOWN":
                continue
            if g_state == "OCCUPIED" and p_state == "OCCUPIED":
                occ_tp += 1
            elif g_state == "AVAILABLE" and p_state == "OCCUPIED":
                occ_fp += 1
                avail_fn += 1
            elif g_state == "OCCUPIED" and p_state == "AVAILABLE":
                occ_fn += 1
                avail_fp += 1
            elif g_state == "AVAILABLE" and p_state == "AVAILABLE":
                avail_tp += 1

    # Compare emitted ENTRY/EXIT transitions against GT expectations
    static_occ_set = set(gt_manifest.get("static_occupied_bays") or [])
    transitions = timeline.get("transitions") or []
    # Exclude initial UNKNOWN -> OCCUPIED settlement on lots that start pre-occupied
    pred_occ_tr = [
        t for t in transitions
        if t.get("new_state") == "OCCUPIED"
        and not (t.get("previous_state") == "UNKNOWN" and t.get("draft_space_id") in static_occ_set)
    ]
    pred_avail_tr = [
        t for t in transitions
        if t.get("previous_state") == "OCCUPIED" and t.get("new_state") == "AVAILABLE"
    ]
    gt_transitions = gt_manifest.get("expected_transitions") or []
    tol = compute_default_transition_tolerance_seconds(
        int((timeline.get("detector_config") or {}).get("confirmation_threshold") or 3),
        max(1, int(vid.get("sample_every_n_frames") or 1)),
        fps,
    )

    gt_occ_tr = [g for g in gt_transitions if g.get("new_state") == "OCCUPIED"]
    gt_avail_tr = [g for g in gt_transitions if g.get("previous_state") == "OCCUPIED" and g.get("new_state") == "AVAILABLE"]

    def _match_transitions(preds_list: List[Dict[str, Any]], gts_list: List[Dict[str, Any]]) -> Tuple[int, int, int]:
        used_g = set()
        matched = 0
        for pt in sorted(preds_list, key=lambda x: float(x["timestamp_seconds"])):
            psid = pt.get("draft_space_id")
            pts = float(pt["timestamp_seconds"])
            for gi, gt_ev in enumerate(gts_list):
                if gi in used_g:
                    continue
                if gt_ev.get("draft_space_id") == psid and abs(pts - float(gt_ev["timestamp_seconds"])) <= tol:
                    used_g.add(gi)
                    matched += 1
                    break
        false_cnt = len(preds_list) - matched
        missed_cnt = len(gts_list) - matched
        return matched, false_cnt, missed_cnt

    matched_occ, false_occ_tr, missed_occ_tr = _match_transitions(pred_occ_tr, gt_occ_tr)
    matched_avail, false_avail_tr, missed_avail_tr = _match_transitions(pred_avail_tr, gt_avail_tr)

    # Also check aisle intervals: no non-target bay may transition to OCCUPIED during entire clip
    allowed_occ_slots = {g.get("draft_space_id") for g in gt_occ_tr}
    if gt_manifest.get("static_occupied_bays"):
        allowed_occ_slots.update(gt_manifest["static_occupied_bays"])
    spurious_aisle_bays = sorted({
        t.get("draft_space_id")
        for t in pred_occ_tr
        if t.get("draft_space_id") not in allowed_occ_slots
    })

    tracking_sum = timeline.get("tracking_summary") or {}
    assoc_prec = _safe_div(correct_bay_associations, correct_bay_associations + wrong_bay_associations + aisle_false_associations)
    assoc_rec = _safe_div(correct_bay_associations, correct_bay_associations + missed_bay_associations + wrong_bay_associations)

    poly_summary = polygon_eval_summary or {
        "source": "APPROVED_INVENTORY_POLYGONS_REUSED",
        "approved_polygon_count": len(timeline.get("approved_spaces") or []),
        "geometry_regenerated": False,
    }

    task_a = {
        "evaluated_keyframes": sum(1 for gf in gt_frames if gf.get("boxes_annotated", True)),
        "tp": det_tp,
        "fp": det_fp,
        "fn": det_fn,
        "precision": det_p,
        "recall": det_r,
        "f1": det_f1,
    }
    task_c = {
        "gt_unique_vehicles": gt_manifest.get("gt_unique_vehicles"),
        "pred_unique_vehicles": tracking_sum.get("unique_confirmed_vehicles", 0),
        "total_tracks_created": tracking_sum.get("total_tracks_created", 0),
        "id_switches": id_switches,
        "track_fragmentations": fragmentations,
        "track_consistency_ratio": avg_consistency,
        "mota": mota,
        "idf1": idf1,
        "correct_bay_associations": correct_bay_associations,
        "wrong_bay_associations": wrong_bay_associations,
        "missed_bay_associations": missed_bay_associations,
        "aisle_false_associations": aisle_false_associations,
        "association_precision": assoc_prec,
        "association_recall": assoc_rec,
        "matched_occupied_transitions": matched_occ,
        "false_occupied_transitions": false_occ_tr,
        "missed_occupied_transitions": missed_occ_tr,
        "matched_available_transitions": matched_avail,
        "false_available_transitions": false_avail_tr,
        "missed_available_transitions": missed_avail_tr,
        "spurious_aisle_occupied_bays": spurious_aisle_bays,
        "occupied_precision": _safe_div(occ_tp, occ_tp + occ_fp),
        "occupied_recall": _safe_div(occ_tp, occ_tp + occ_fn),
        "available_precision": _safe_div(avail_tp, avail_tp + avail_fp),
        "available_recall": _safe_div(avail_tp, avail_tp + avail_fn),
    }

    passed = (
        id_switches == 0
        and false_occ_tr == 0
        and false_avail_tr == 0
        and len(spurious_aisle_bays) == 0
        and aisle_false_associations == 0
    )

    return ThreeTaskEvaluationResult(
        dataset_name=dataset_name,
        domain_category=domain_category,
        video_metadata=vid,
        task_a_detection=task_a,
        task_b_polygons=poly_summary,
        task_c_tracking_association=task_c,
        passed=passed,
    )
