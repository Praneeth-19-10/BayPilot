"""
Evaluation polygon configuration for isolated offline testing.

Provides manually calibrated test polygons WITHOUT inserting or modifying
production database mappings. Polygon geometry is validated before evaluation.
Mismatched camera geometry is rejected — never silently applied.
"""
from __future__ import annotations

import math
from typing import Any, Dict, List, Optional, Tuple

from ai.polygon_matcher import validate_polygon_coordinates


class EvalPolygonConfigError(ValueError):
    """Raised when evaluation polygon configuration is invalid."""


def build_eval_slot_mappings(
    polygon_specs: List[Dict[str, Any]],
    frame_shape: Optional[Tuple[int, ...]] = None,
    expected_frame_size: Optional[Tuple[int, int]] = None,
    allow_proportional_frame_scaling: bool = True,
    evaluation_camera_id: str = "EVAL_CAM",
) -> Tuple[List[Dict[str, Any]], List[Dict[str, Any]]]:
    """
    Validate and convert manually specified polygon specs into the slot_mappings
    format consumed by MultiFrameSlotMatcher. Uses isolated evaluation camera identity
    — never touches production camera_slot_mappings table.

    Parameters
    ----------
    polygon_specs : list of dicts with keys:
        - slot_code: str
        - polygon: list of [x, y] pairs in normalized [0,1] coordinates
    frame_shape : Optional[Tuple[int, int, int]] — (height, width, [channels])
    expected_frame_size : Optional[Tuple[int, int]] — (width, height) for aspect check
    evaluation_camera_id : str — arbitrary test identifier, NOT a production camera code

    Returns
    -------
    valid_mappings : list of validated slot mapping dicts
    rejected : list of dicts describing rejected specs with reason
    """
    valid: List[Dict[str, Any]] = []
    rejected: List[Dict[str, Any]] = []
    seen_slot_codes: set = set()

    for spec in polygon_specs:
        slot_code = str(spec.get("slot_code", "")).strip()
        if not slot_code:
            rejected.append({"spec": spec, "reason": "EMPTY_SLOT_CODE"})
            continue

        if slot_code in seen_slot_codes:
            rejected.append({"slot_code": slot_code, "reason": "DUPLICATE_SLOT_CODE"})
            continue
        seen_slot_codes.add(slot_code)

        raw_polygon = spec.get("polygon")
        ok, validated_poly, reason = validate_polygon_coordinates(
            raw_polygon,
            frame_shape=frame_shape,
            expected_frame_size=expected_frame_size,
            allow_proportional_frame_scaling=allow_proportional_frame_scaling,
        )
        if not ok or validated_poly is None:
            rejected.append({
                "slot_code": slot_code,
                "reason": reason or "INVALID_POLYGON",
            })
            continue

        valid.append({
            "slot_code": slot_code,
            "polygon": validated_poly,
            "source": "EVAL_MANUAL",
            "camera_code": evaluation_camera_id,
            # No real slot_id / mall_id / floor_id — isolated evaluation only
        })

    return valid, rejected
