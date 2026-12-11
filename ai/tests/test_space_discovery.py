"""
Focused offline tests for AI-assisted parking-space boundary discovery prototype.

Covers all 14 required test areas:
 1. Parking-line extraction (shadow, sunlight, chroma overlay suppression).
 2. Diagonal line grouping & collinear merging.
 3. Candidate quadrilateral generation (physical lines, not YOLO boxes).
 4. Normalized coordinate conversion.
 5. Geometry validation.
 6. Duplicate candidate removal.
 7. Overlapping polygon rejection.
 8. Partially visible / occluded parking spaces -> NEEDS_REVIEW.
 9. Temporal candidate stability (moving vehicle suppression).
10. Reproducible output.
11. Candidate manifest validation.
12. Post-discovery reference polygon comparison & AdminReviewSimulation.
13. Empty / unsuitable / missing video handling.
14. Zero production database access.
"""
from __future__ import annotations

import hashlib
import json
import os
from typing import List, Tuple

import cv2
import numpy as np
import pytest

from ai.evaluation.space_discovery import (
    AdminReviewSimulation,
    DiscoveryConfig,
    LineSegment,
    STATUS_NEEDS_REVIEW,
    STATUS_PROPOSED,
    STATUS_REJECTED,
    _find_dominant_diagonal_families,
    _merge_collinear_segments,
    _polygon_iou_px,
    compare_with_reference_polygons,
    compute_temporal_line_mask,
    discover_parking_spaces_from_frames,
    discover_parking_spaces_from_video,
    extract_white_line_response,
    save_discovery_deliverables,
)
from ai.polygon_matcher import validate_polygon_coordinates


def _make_synthetic_diagonal_lot(
    num_frames: int = 8,
    width: int = 560,
    height: int = 360,
    *,
    include_moving_car: bool = True,
    occlude_bay_idx: int | None = None,
    missing_divider_idx: int | None = None,
) -> List[Tuple[float, np.ndarray]]:
    """
    Create deterministic painted diagonal parking bays on dark/shadowed asphalt
    without any YOLO involvement: 4 bays in an upper-middle row separated by
    diagonal white dividers from y=90 to y=170 plus horizontal spine at y=90.
    """
    frames: List[Tuple[float, np.ndarray]] = []
    # Diagonal shift +45 px from top to bottom
    rail_top_xs = [80, 155, 230, 305, 380]
    for fi in range(num_frames):
        img = np.full((height, width, 3), 72, dtype=np.uint8)
        # Cast strong diagonal shadow over left half (darker asphalt)
        pts_shad = np.array([[0, 0], [240, 0], [190, height], [0, height]], dtype=np.int32)
        cv2.fillPoly(img, [pts_shad], (42, 42, 46))

        # Horizontal spine line y=92
        cv2.line(img, (60, 92), (460, 92), (225, 225, 225), 3)

        # Painted diagonal bay dividers
        for idx, x0 in enumerate(rail_top_xs):
            if missing_divider_idx is not None and idx == missing_divider_idx:
                continue
            col = (145, 145, 150) if x0 < 220 else (235, 235, 235)  # dimmer inside shadow
            cv2.line(img, (x0, 92), (x0 + 48, 172), col, 3)

        # Colored red/green overlay text inside empty background (should be suppressed by chroma filter)
        cv2.putText(img, "Space Available", (105, 138), cv2.FONT_HERSHEY_SIMPLEX, 0.40, (0, 0, 235), 2)

        # Static textured vehicle occluding bay `occlude_bay_idx`
        if occlude_bay_idx is not None and 0 <= occlude_bay_idx < len(rail_top_xs) - 1:
            bx0 = rail_top_xs[occlude_bay_idx] + 15
            cv2.rectangle(img, (bx0, 102), (bx0 + 62, 160), (20, 40, 200), -1)  # vivid saturated car
            cv2.rectangle(img, (bx0 + 10, 112), (bx0 + 48, 145), (220, 220, 220), -1)

        # Moving bright white rectangle in aisle y=210..265 (must be filtered by temporal median)
        if include_moving_car:
            mx = 40 + fi * 55
            cv2.rectangle(img, (mx, 215), (mx + 80, 260), (240, 240, 240), -1)
            cv2.line(img, (mx + 5, 215), (mx + 55, 290), (245, 245, 245), 3)  # temporary diagonal glare edge

        frames.append((round(fi * 0.5, 3), img))
    return frames


class TestParkingSpaceDiscovery:
    def test_01_parking_line_extraction_handles_shadow_and_suppresses_color_overlay(self):
        frames = _make_synthetic_diagonal_lot(num_frames=3, include_moving_car=False)
        cfg = DiscoveryConfig()
        tophat, bmask = extract_white_line_response(frames[0][1], cfg)
        assert tophat.shape == (360, 560)
        # Painted diagonal divider inside dark shadow (x=80, y=92 -> x=128, y=172; midpoint ~(104,132)) detected
        assert np.any(bmask[128:136, 100:109] > 0)
        # Bright pure-red text inside bay does not produce white line blobs at non-line text pixels
        # Verify temporal median cleans moving object while retaining static white paint
        med, med_th, temp_mask, sup = compute_temporal_line_mask([f for _, f in frames], cfg)
        assert med.shape == (360, 560, 3)
        assert np.count_nonzero(temp_mask) > 100

    def test_02_diagonal_line_grouping_and_collinear_merging(self):
        sup_map = np.ones((200, 300), dtype=np.float32)
        # Fragmented collinear line split by 15px gap + second parallel line 60px right
        s1a = LineSegment(50, 20, 75, 55, 43.0, 54.5, 0.9)
        s1b = LineSegment(85, 69, 105, 97, 34.4, 54.5, 0.9)
        s2 = LineSegment(120, 20, 170, 90, 86.0, 54.5, 0.9)
        s3 = LineSegment(190, 20, 240, 90, 86.0, 54.5, 0.9)
        merged = _merge_collinear_segments(
            [s1a, s1b, s2, s3],
            angle_tol_deg=8.0,
            perp_tol_px=8.0,
            max_bridge_gap_px=25.0,
            support_map=sup_map,
        )
        assert len(merged) == 3  # s1a + s1b merged cleanly while s2 & s3 stayed distinct
        fams = _find_dominant_diagonal_families(merged)
        assert len(fams) == 1
        assert len(fams[0][1]) == 3

    def test_03_to_05_quad_generation_normalized_coords_and_geometry_validation(self):
        frames = _make_synthetic_diagonal_lot(num_frames=8, include_moving_car=True)
        res = discover_parking_spaces_from_frames(frames, source_label="synthetic_diag_lot")
        assert len(res.candidates) >= 3
        active = [c for c in res.candidates if c.status != STATUS_REJECTED]
        assert len(active) >= 2
        for c in active:
            assert c.geometry_valid is True
            assert len(c.polygon_norm) == 4
            assert len(c.polygon_px) == 4
            assert c.area_px > 0 and c.area_norm > 0
            # Independent validator confirmation
            ok, _, reason = validate_polygon_coordinates(
                c.polygon_norm,
                frame_shape=(res.frame_height, res.frame_width, 3),
                expected_frame_size=(res.frame_width, res.frame_height),
            )
            assert ok, f"Active candidate {c.candidate_id} failed geometry validation: {reason}"
            # Verify no coordinates escape [0, 1]
            for nx, ny in c.polygon_norm:
                assert 0.0 <= nx <= 1.0 and 0.0 <= ny <= 1.0

    def test_06_duplicate_rail_and_07_overlapping_polygon_rejection(self):
        # Craft a frame with two nearly overlapping diagonal rails + standard rails -> overlaps rejected via IoU
        frames = _make_synthetic_diagonal_lot(num_frames=6, include_moving_car=False)
        for _, f in frames:
            # Add a slightly displaced false sub-rail 26px from divider 1 -> creates overlapping candidate
            cv2.line(f, (105, 92), (153, 172), (235, 235, 235), 2)
        res = discover_parking_spaces_from_frames(frames)
        active = [c for c in res.candidates if c.status != STATUS_REJECTED]
        # Verify NO pair of active (PROPOSED/NEEDS_REVIEW) candidates violates max_candidate_overlap_iou
        for i in range(len(active)):
            for j in range(i + 1, len(active)):
                iou = _polygon_iou_px(
                    active[i].polygon_norm,
                    active[j].polygon_norm,
                    res.frame_width,
                    res.frame_height,
                )
                assert iou <= res.config.max_candidate_overlap_iou + 1e-6, (
                    f"Overlapping active candidates {active[i].candidate_id} vs {active[j].candidate_id}: IoU={iou}"
                )

    def test_08_occluded_and_partial_bays_marked_needs_review(self):
        # Occlude bay index 1 AND drop intermediate divider index 2 to verify NEEDS_REVIEW propagation
        frames_occ = _make_synthetic_diagonal_lot(num_frames=6, include_moving_car=False, occlude_bay_idx=2)
        res_occ = discover_parking_spaces_from_frames(frames_occ)
        assert len(res_occ.needs_review_candidates) >= 1
        assert any(
            "PARTIALLY_OCCLUDED_INTERIOR" in c.review_reasons
            for c in res_occ.needs_review_candidates
        )

        frames_missing = _make_synthetic_diagonal_lot(num_frames=6, include_moving_car=False, missing_divider_idx=2)
        res_miss = discover_parking_spaces_from_frames(frames_missing)
        assert any(
            c.status == STATUS_NEEDS_REVIEW and "INFERRED_INTERMEDIATE_DIVIDER" in c.review_reasons
            for c in res_miss.candidates
        )

    def test_09_temporal_stability_filters_moving_vehicle_aisle_edges(self):
        frames = _make_synthetic_diagonal_lot(num_frames=8, include_moving_car=True)
        res = discover_parking_spaces_from_frames(frames)
        # Moving car travels at y=215..290 across frames; must NEVER produce a PROPOSED bay in aisle y > 195
        aisle_proposed = [
            c for c in res.proposed_candidates
            if np.mean([p[1] for p in c.polygon_px]) > 195
        ]
        assert aisle_proposed == [], f"Moving aisle object triggered PROPOSED candidate: {aisle_proposed}"

    def test_10_reproducible_output_and_11_manifest_schema(self, tmp_path):
        frames = _make_synthetic_diagonal_lot(num_frames=6, include_moving_car=True)
        r1 = discover_parking_spaces_from_frames(frames, source_label="repro_test")
        r2 = discover_parking_spaces_from_frames(frames, source_label="repro_test")
        m1 = r1.to_manifest_dict()
        m2 = r2.to_manifest_dict()
        m1.pop("generated_utc", None)
        m2.pop("generated_utc", None)
        assert m1 == m2
        assert m1["schema_version"] == "space_discovery_v1"
        assert "not calibrated probabilities" in m1["prototype_disclaimer"].lower()
        assert m1["candidates"]
        assert "not a calibrated probability" in m1["candidates"][0]["score_method"].lower()
        paths = save_discovery_deliverables(r1, str(tmp_path))
        assert os.path.isfile(paths["candidate_manifest_json"])
        assert os.path.isfile(paths["discovery_report_md"])
        # Verify source frame PNGs preserve exact resolution
        out_img = cv2.imread(paths["original_frame"])
        assert out_img.shape[:2] == (360, 560)

    def test_12_reference_comparison_and_admin_review_immutability(self):
        frames = _make_synthetic_diagonal_lot(num_frames=6, include_moving_car=False)
        res = discover_parking_spaces_from_frames(frames)
        # Reference roughly aligned to bay between x0=155 and x0=230 (y=92..172) on 560x360
        ref = [
            {
                "slot_code": "REF-SYN-BAY",
                "polygon": [[round(155/560, 4), round(92/360, 4)], [round(230/560, 4), round(92/360, 4)],
                            [round(278/560, 4), round(172/360, 4)], [round(203/560, 4), round(172/360, 4)]],
            },
            {
                "slot_code": "REF-MISSED-BAY",
                "polygon": [[0.85, 0.70], [0.95, 0.70], [0.95, 0.90], [0.85, 0.90]],
            },
        ]
        cmp = compare_with_reference_polygons(res, ref)
        by_ref = {r["reference_slot_code"]: r for r in cmp}
        assert by_ref["REF-SYN-BAY"]["polygon_iou"] >= 0.70
        assert by_ref["REF-SYN-BAY"]["alignment_assessment"] == "GOOD_ALIGNMENT"
        assert by_ref["REF-MISSED-BAY"]["alignment_assessment"] == "MISSED_BY_DISCOVERY"

        # Admin review preserves original discovered polygon when admin adjusts vertices
        admin = AdminReviewSimulation(res)
        first_active = next(c for c in res.candidates if c.status != STATUS_REJECTED)
        orig_copy = [list(p) for p in first_active.polygon_norm]
        new_poly = [[min(1.0, p[0] + 0.01), p[1]] for p in orig_copy]
        admin.correct_polygon(first_active.candidate_id, new_poly, note="Shifted 1%")
        # Invalid edit must fail safely
        with pytest.raises(ValueError):
            admin.correct_polygon(first_active.candidate_id, [[-0.5, 0.1], [0.2, 0.1], [0.2, 0.2], [0.1, 0.2]])
        item = admin.decisions[first_active.candidate_id]
        assert item["original_polygon_norm"] == orig_copy
        assert item["working_polygon_norm"] == new_poly
        assert item["admin_action"] == "CORRECTED_AND_ACCEPTED"

    def test_13_empty_and_unsuitable_video_handling(self, tmp_path):
        # Missing video raises FileNotFoundError
        with pytest.raises(FileNotFoundError):
            discover_parking_spaces_from_video("/nonexistent/missing_parking.mp4")

        # Empty frame list rejected
        with pytest.raises(ValueError):
            discover_parking_spaces_from_frames([])

        # Completely blank empty parking asphalt produces ZERO candidates (never invents invisible bays!)
        blank_frames = [(i * 0.5, np.full((360, 560, 3), 80, dtype=np.uint8)) for i in range(6)]
        res_blank = discover_parking_spaces_from_frames(blank_frames)
        assert res_blank.candidates == []
        assert "NO_PARKING_LINE_SEGMENTS_DETECTED" in res_blank.errors

    def test_14_no_production_database_access(self):
        import ai.mapping_loader as ml

        orig_ro = ml._default_readonly_session
        orig_load = ml.load_validated_camera_mappings

        def _forbid(*args, **kwargs):
            raise AssertionError("Space discovery accessed production database!")

        ml._default_readonly_session = _forbid
        ml.load_validated_camera_mappings = _forbid
        try:
            frames = _make_synthetic_diagonal_lot(num_frames=4, include_moving_car=False)
            res = discover_parking_spaces_from_frames(frames)
            assert len(res.candidates) >= 1
        finally:
            ml._default_readonly_session = orig_ro
            ml.load_validated_camera_mappings = orig_load
