"""
Reporting utilities for BayPilot offline evaluation harness.

Generates:
- Machine-readable JSON results (with complete reproduction metadata).
- CSV per-frame evaluation log.
- Human-readable Markdown evaluation report.

Unavailable metrics render as null (JSON) and N/A (Markdown) — never 0.
Synthetic vs real footage is distinguished explicitly.
"""
from __future__ import annotations

import csv
import json
import os
from datetime import datetime, timezone
from typing import Any, Dict, Optional

from ai.evaluation.runner import EvalRunResult


def _safe_pct(value: Optional[float]) -> str:
    if value is None:
        return "N/A"
    return f"{value * 100:.1f}%"


def _safe_float(value: Optional[float], decimals: int = 4, suffix: str = "") -> str:
    if value is None:
        return "N/A"
    return f"{value:.{decimals}f}{suffix}"


def save_json_results(result: EvalRunResult, output_dir: str) -> str:
    """Write machine-readable JSON results with full reproducibility metadata."""
    os.makedirs(output_dir, exist_ok=True)
    path = os.path.join(output_dir, f"{result.config.run_label}_results.json")

    per_frame_dicts = []
    for pfr in result.per_frame_results:
        occ_list = [
            {
                "slot_code": o.slot_code,
                "gt_state": o.gt_state,
                "predicted_state": o.predicted_state,
                "matched": o.matched,
                "is_unannotated_gt": o.is_unannotated_gt,
                "is_occluded": o.is_occluded,
                "in_uncertain_interval": o.in_uncertain_interval,
                "is_uncertain_gt": o.is_uncertain_gt,
                "is_detector_uncertain": o.is_detector_uncertain,
            }
            for o in pfr.occupancy_results
        ]
        fm_dict = None
        if pfr.frame_match is not None:
            fm_dict = {
                "boxes_evaluated": pfr.frame_match.boxes_evaluated,
                "skip_reason": pfr.frame_match.skip_reason,
                "tp": pfr.frame_match.tp,
                "fp": pfr.frame_match.fp,
                "fn": pfr.frame_match.fn,
                "loc_tp": pfr.frame_match.loc_tp,
                "loc_fp": pfr.frame_match.loc_fp,
                "loc_fn": pfr.frame_match.loc_fn,
                "class_tp": pfr.frame_match.class_tp,
                "class_fp": pfr.frame_match.class_fp,
                "class_fn": pfr.frame_match.class_fn,
                "class_mismatch_count": pfr.frame_match.class_mismatch_count,
                "class_mismatches": pfr.frame_match.class_mismatches,
                "tp_confidences": pfr.frame_match.tp_confidences,
                "fp_confidences": pfr.frame_match.fp_confidences,
            }
        per_frame_dicts.append({
            "frame_index": pfr.frame_index,
            "sampled_index": pfr.sampled_index,
            "timestamp_seconds": pfr.timestamp_seconds,
            "detection_status": pfr.detection_status,
            "detected_vehicle_count": pfr.detected_vehicle_count,
            "uncertain_vehicle_count": pfr.uncertain_vehicle_count,
            "detection_latency_ms": pfr.detection_latency_ms,
            "matching_latency_ms": pfr.matching_latency_ms,
            "slot_events": pfr.slot_events,
            "slot_states": pfr.slot_states,
            "frame_detection_match": fm_dict,
            "occupancy_results": occ_list,
        })

    payload = {
        "run_label": result.config.run_label,
        "timestamp_utc": datetime.now(timezone.utc).isoformat(),
        "source_type": "SYNTHETIC" if result.is_synthetic else "REAL_VIDEO",
        "video_filename": result.video_filename,
        "video_sha256": result.video_sha256,
        "frame_width": result.frame_width,
        "frame_height": result.frame_height,
        "fps": result.fps,
        "total_frames_in_source": result.total_frames_in_source,
        "sampled_frame_count": result.sampled_frame_count,
        "sample_every_n_frames": result.config.sample_every_n_frames,
        "evaluation_camera_id": result.config.evaluation_camera_id,
        "annotation_schema_version": result.annotation_schema_version,
        "model": {
            "model_name": result.model_name,
            "model_path": result.model_path,
            "model_sha256": result.model_sha256,
            "weights_source": result.weights_source,
            "detection_mode": result.detection_mode,
        },
        "polygon_definitions": result.valid_slot_mappings,
        "valid_slot_count": len(result.valid_slot_mappings),
        "rejected_slot_count": len(result.rejected_slot_mappings),
        "rejected_slot_mappings": result.rejected_slot_mappings,
        "detector_config": {
            "confidence_threshold": result.config.confidence_threshold,
            "low_confidence_floor": result.config.low_confidence_floor,
            "confirmation_threshold": result.config.confirmation_threshold,
            "min_overlap_ratio": result.config.min_overlap_ratio,
            "unknown_threshold": result.config.unknown_threshold,
            "iou_threshold": result.config.iou_threshold,
            "max_transition_delay_seconds": result.max_transition_delay_seconds,
        },
        "execution_environment": result.execution_environment,
        "evaluation_duration_seconds": result.duration_seconds,
        "errors": result.errors,
        "detection_metrics": result.detection_metrics.to_dict(),
        "occupancy_metrics": result.occupancy_metrics.to_dict() if result.occupancy_metrics else None,
        "all_state_transitions": result.all_state_transitions,
        "per_frame_results": per_frame_dicts,
    }

    with open(path, "w", encoding="utf-8") as fh:
        json.dump(payload, fh, indent=2)
    return path


def save_csv_results(result: EvalRunResult, output_dir: str) -> str:
    """Write per-frame CSV evaluation log. Returns path."""
    os.makedirs(output_dir, exist_ok=True)
    path = os.path.join(output_dir, f"{result.config.run_label}_per_frame.csv")

    fieldnames = [
        "frame_index", "sampled_index", "timestamp_seconds",
        "detection_status", "detected_vehicle_count", "uncertain_vehicle_count",
        "detection_latency_ms", "matching_latency_ms",
        "slot_events_count",
        "det_evaluated", "loc_tp", "loc_fp", "loc_fn",
        "class_tp", "class_fp", "class_fn", "class_mismatches",
    ]
    slot_codes = sorted({
        sc for pfr in result.per_frame_results for sc in pfr.slot_states
    })
    for sc in slot_codes:
        fieldnames.append(f"slot_{sc}_state")
        fieldnames.append(f"slot_{sc}_gt_state")

    with open(path, "w", newline="", encoding="utf-8") as fh:
        writer = csv.DictWriter(fh, fieldnames=fieldnames, extrasaction="ignore")
        writer.writeheader()
        for pfr in result.per_frame_results:
            fm = pfr.frame_match
            row: Dict[str, Any] = {
                "frame_index": pfr.frame_index,
                "sampled_index": pfr.sampled_index,
                "timestamp_seconds": pfr.timestamp_seconds,
                "detection_status": pfr.detection_status,
                "detected_vehicle_count": pfr.detected_vehicle_count,
                "uncertain_vehicle_count": pfr.uncertain_vehicle_count,
                "detection_latency_ms": pfr.detection_latency_ms,
                "matching_latency_ms": pfr.matching_latency_ms,
                "slot_events_count": len(pfr.slot_events),
                "det_evaluated": fm.boxes_evaluated if fm else "",
                "loc_tp": fm.loc_tp if (fm and fm.boxes_evaluated) else "",
                "loc_fp": fm.loc_fp if (fm and fm.boxes_evaluated) else "",
                "loc_fn": fm.loc_fn if (fm and fm.boxes_evaluated) else "",
                "class_tp": fm.class_tp if (fm and fm.boxes_evaluated) else "",
                "class_fp": fm.class_fp if (fm and fm.boxes_evaluated) else "",
                "class_fn": fm.class_fn if (fm and fm.boxes_evaluated) else "",
                "class_mismatches": fm.class_mismatch_count if (fm and fm.boxes_evaluated) else "",
            }
            occ_by_slot = {o.slot_code: o for o in pfr.occupancy_results}
            for sc in slot_codes:
                row[f"slot_{sc}_state"] = pfr.slot_states.get(sc, "")
                occ = occ_by_slot.get(sc)
                row[f"slot_{sc}_gt_state"] = occ.gt_state if occ else ""
            writer.writerow(row)

    return path


def save_markdown_report(result: EvalRunResult, output_dir: str) -> str:
    """Write human-readable Markdown evaluation report. Returns path."""
    os.makedirs(output_dir, exist_ok=True)
    path = os.path.join(output_dir, f"{result.config.run_label}_report.md")

    dm = result.detection_metrics
    om = result.occupancy_metrics
    env = result.execution_environment
    source_label = "⚠️ SYNTHETIC FIXTURE (not real recorded footage)" if result.is_synthetic else "🎥 REAL VIDEO FILE"
    now_utc = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC")

    lines = [
        "# BayPilot Offline Evaluation Report",
        "",
        f"**Generated:** {now_utc}  ",
        f"**Run label:** `{result.config.run_label}`  ",
        f"**Source type:** {source_label}  ",
        "",
        "---",
        "",
        "## 1. Source, Model and Reproducibility Metadata",
        "",
        "| Property | Value |",
        "| :--- | :--- |",
        f"| Video file | `{result.video_filename}` |",
        f"| Video SHA-256 | `{result.video_sha256 or 'N/A'}` |",
        f"| Frame size | {result.frame_width} × {result.frame_height} |",
        f"| FPS | {result.fps} |",
        f"| Total frames in source | {result.total_frames_in_source} |",
        f"| Sampled frame count | {result.sampled_frame_count} |",
        f"| Sampling rate | every {result.config.sample_every_n_frames} frame(s) |",
        f"| Evaluation camera ID | `{result.config.evaluation_camera_id}` |",
        f"| Annotation schema version | `{result.annotation_schema_version or 'N/A (no manifest)'}` |",
        f"| Model name | `{result.model_name or 'N/A'}` |",
        f"| Model path | `{result.model_path or 'N/A'}` |",
        f"| Model SHA-256 | `{result.model_sha256 or 'N/A'}` |",
        f"| Active detection mode | `{result.detection_mode or 'N/A'}` (`{result.weights_source}`) |",
        f"| Valid slot polygons | {len(result.valid_slot_mappings)} |",
        f"| Evaluation duration | {result.duration_seconds:.2f} s |",
        "",
        "### Matching and Detector Configuration",
        "",
        "| Parameter | Value |",
        "| :--- | :--- |",
        f"| Confidence threshold | {result.config.confidence_threshold} |",
        f"| Low-confidence floor | {result.config.low_confidence_floor} |",
        f"| Confirmation threshold | {result.config.confirmation_threshold} frames |",
        f"| Min polygon overlap ratio | {result.config.min_overlap_ratio} |",
        f"| Unknown streak threshold | {result.config.unknown_threshold if result.config.unknown_threshold is not None else 'disabled'} |",
        f"| IoU matching threshold | {result.config.iou_threshold} |",
        f"| Transition timing tolerance | {result.max_transition_delay_seconds:.3f} s (inclusive `<=`) |",
        "",
        "### Polygon Definitions",
        "",
        "```json",
        json.dumps([{"slot_code": m["slot_code"], "polygon": m["polygon"]} for m in result.valid_slot_mappings], indent=2),
        "```",
        "",
        "### Execution Environment",
        "",
        "| Component | Version |",
        "| :--- | :--- |",
        f"| Python | {env.get('python', 'N/A')} |",
        f"| Platform | {env.get('platform', 'N/A')} |",
        f"| PyTorch | {env.get('torch', 'N/A')} |",
        f"| CUDA available | {env.get('cuda_available', False)} |",
        f"| Ultralytics | {env.get('ultralytics', 'N/A')} |",
        f"| OpenCV | {env.get('opencv', 'N/A')} |",
        "",
        "---",
        "",
        "## 2. Vehicle Detection Metrics",
        "",
    ]

    if not dm.bounding_box_gt_available:
        lines += [
            "> [!NOTE]",
            f"> **Bounding-box ground-truth unavailable.** {dm.unavailable_reason}",
            "",
            "| Metric | Value |",
            "| :--- | :--- |",
            "| Localization Precision / Recall / F1 | N/A — no GT boxes |",
            "| Classification Precision / Recall / F1 | N/A — no GT boxes |",
            f"| Frames with GT boxes | {dm.frames_with_gt_boxes} |",
            f"| Frames without GT boxes | {dm.frames_without_gt_boxes} |",
            f"| Frames excluded (detector failure / invalid frame) | {dm.frames_excluded_detector_failure} |",
            "",
        ]
    else:
        lines += [
            f"**IoU match threshold:** {dm.iou_threshold}",
            "",
            "### Vehicle Localization (Class-Agnostic)",
            "",
            "| Metric | Value |",
            "| :--- | :--- |",
            f"| Localization TP / FP / FN | {dm.localization_tp} / {dm.localization_fp} / {dm.localization_fn} |",
            f"| Localization Precision | {_safe_pct(dm.localization_precision)} |",
            f"| Localization Recall | {_safe_pct(dm.localization_recall)} |",
            f"| Localization F1 Score | {_safe_float(dm.localization_f1)} |",
            "",
            "### Vehicle Classification (Class-Aware)",
            "",
            "| Metric | Value |",
            "| :--- | :--- |",
            f"| Class-Aware TP / FP / FN | {dm.class_tp} / {dm.class_fp} / {dm.class_fn} |",
            f"| Class-Aware Precision | {_safe_pct(dm.class_precision)} |",
            f"| Class-Aware Recall | {_safe_pct(dm.class_recall)} |",
            f"| Class-Aware F1 Score | {_safe_float(dm.class_f1)} |",
            f"| Class mismatch count | {dm.class_mismatch_count} |",
            f"| Classification accuracy on localized boxes | {_safe_pct(dm.classification_accuracy)} |",
            f"| Frames evaluated with GT boxes | {dm.frames_with_gt_boxes} |",
            f"| Frames skipped (unannotated / occupancy-only) | {dm.frames_without_gt_boxes} |",
            f"| Frames excluded (detector failure / invalid frame) | {dm.frames_excluded_detector_failure} |",
            "",
        ]

    lines += [
        "---",
        "",
        "## 3. Parking Occupancy & Transition Metrics",
        "",
    ]

    if om is None:
        lines += [
            "> [!NOTE]",
            "> No ground-truth manifest provided. Occupancy metrics are N/A.",
            "",
        ]
    else:
        entry_mean = (
            sum(om.entry_delays_seconds) / len(om.entry_delays_seconds)
            if om.entry_delays_seconds else None
        )
        exit_mean = (
            sum(om.exit_delays_seconds) / len(om.exit_delays_seconds)
            if om.exit_delays_seconds else None
        )
        lines += [
            "### Observation & Uncertainty Breakdown",
            "",
            "| Category | Count |",
            "| :--- | :---: |",
            f"| Total frame-slot observations | {om.total_observations} |",
            f"| Eligible evaluated observations (`OCCUPIED` / `AVAILABLE` GT) | {om.total_evaluated_frames} |",
            f"| Unannotated observations excluded | {om.unannotated_observations} |",
            f"| Occluded observations excluded (`OCCLUDED`) | {om.occluded_frames_skipped} |",
            f"| Ground-truth uncertain observations (`UNKNOWN` / `uncertain_intervals`) | {om.gt_uncertain_observations} |",
            f"| Detector/matcher `UNKNOWN` predictions (evaluable frames) | {om.unknown_frames} |",
            f"| Predicted `UNKNOWN` duration | {_safe_float(om.unknown_duration_seconds, 3, ' s')} |",
            "",
            "### `OCCUPIED` One-vs-Rest Confusion & Metrics",
            "",
            "| TP | FP | FN | TN | Precision | Recall | F1 |",
            "| :---: | :---: | :---: | :---: | :---: | :---: | :---: |",
            f"| {om.occupied_tp} | {om.occupied_fp} | {om.occupied_fn} | {om.occupied_tn} | {_safe_pct(om.occupied_precision)} | {_safe_pct(om.occupied_recall)} | {_safe_float(om.occupied_f1)} |",
            "",
            "### `AVAILABLE` One-vs-Rest Confusion & Metrics",
            "",
            "| TP | FP | FN | TN | Precision | Recall | F1 |",
            "| :---: | :---: | :---: | :---: | :---: | :---: | :---: |",
            f"| {om.available_tp} | {om.available_fp} | {om.available_fn} | {om.available_tn} | {_safe_pct(om.available_precision)} | {_safe_pct(om.available_recall)} | {_safe_float(om.available_f1)} |",
            "",
            "### `ENTRY` / `EXIT` Transition Evaluation (1-to-1)",
            "",
            "| Metric | Value |",
            "| :--- | :---: |",
            f"| Matching tolerance (`<=`) | {om.max_transition_delay_seconds:.3f} s |",
            f"| Correct `ENTRY` transitions | {om.correct_entry_transitions} |",
            f"| Correct `EXIT` transitions | {om.correct_exit_transitions} |",
            f"| False `ENTRY` (`OCCUPIED`) transitions | {om.false_entry_transitions} |",
            f"| False `EXIT` (`AVAILABLE`) transitions | {om.false_exit_transitions} |",
            f"| Missed `ENTRY` transitions | {om.missed_entry_transitions} |",
            f"| Missed `EXIT` transitions | {om.missed_exit_transitions} |",
            f"| Duplicate / chatter transitions | {om.duplicate_transitions} |",
            f"| `UNKNOWN` state transitions (non-binary) | {om.unknown_transitions} |",
            f"| Mean entry delay | {_safe_float(entry_mean, 3, ' s')} |",
            f"| Mean exit delay | {_safe_float(exit_mean, 3, ' s')} |",
            "",
            "### Safety Contract",
            "",
            "| Check | Result |",
            "| :--- | :--- |",
            f"| Emitted `AVAILABLE` on detector failure / invalid / uncertain | {om.false_available_on_detector_failure} |",
            f"| Emitted `OCCUPIED` on uncertain detection | {om.false_occupied_on_uncertain} |",
            f"| Safety contract satisfied | {'✅' if (om.false_available_on_detector_failure == 0 and om.false_occupied_on_uncertain == 0) else '❌ VIOLATION'} |",
            "",
        ]

    lines += [
        "---",
        "",
        "## 4. State Transitions Observed",
        "",
    ]
    transitions = result.all_state_transitions
    if transitions:
        lines.append("| Frame | Timestamp (s) | Slot | State | Previous State | Confidence |")
        lines.append("| :---: | :---: | :--- | :--- | :--- | :---: |")
        for ev in transitions[:50]:
            lines.append(
                f"| {ev.get('frame_index', '')} | {ev.get('frame_timestamp_seconds', '')} | "
                f"`{ev.get('slot_code', '')}` | **{ev.get('occupancy_state', '')}** | "
                f"{ev.get('previous_state', '')} | {ev.get('confidence', '')} |"
            )
        if len(transitions) > 50:
            lines.append(f"\n*... and {len(transitions) - 50} more transitions (see JSON results)*")
    else:
        lines.append("*No state transitions observed in this evaluation run.*")

    lines += [
        "",
        "---",
        "",
        "## 5. Real Footage Availability and Limitations",
        "",
    ]
    if result.is_synthetic:
        lines += [
            "> [!IMPORTANT]",
            "> **Real-world evaluation is PENDING.** This run used synthetic fixture frames.",
            "> Synthetic frames do not represent actual garage lighting, perspective, occlusion,",
            "> or vehicle appearance. Results are for harness validation only.",
            "",
        ]
    else:
        lines += [
            "> [!NOTE]",
            "> Real video footage was used. Accuracy results apply to this specific recording only.",
            "",
        ]

    lines += ["---", "", "## 6. Errors and Warnings", ""]
    if result.errors:
        for e in result.errors:
            lines.append(f"- `{e}`")
    else:
        lines.append("*No errors or warnings.*")

    lines += ["", "---", "", "*End of BayPilot Offline Evaluation Report*"]

    with open(path, "w", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + "\n")
    return path


def run_and_save(result: EvalRunResult, output_dir: Optional[str] = None) -> Dict[str, str]:
    """Save JSON, CSV, and Markdown outputs into an isolated directory."""
    out_dir = output_dir or os.path.join(result.config.results_dir, result.config.run_label)
    return {
        "json": save_json_results(result, out_dir),
        "csv": save_csv_results(result, out_dir),
        "markdown": save_markdown_report(result, out_dir),
    }
