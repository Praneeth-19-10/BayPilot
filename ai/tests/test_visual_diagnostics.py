"""Unit tests for the 10-stage Visual Diagnostics & Per-Bay GT Comparison generator."""
import os

from ai.evaluation.visual_diagnostics import generate_video_visual_diagnostics


def test_visual_diagnostics_generates_all_10_pngs_and_tables(tmp_path):
    vp = os.path.join("ai", "evaluation", "footage", "benchmark", "eval_clean_overhead.mp4")
    gp = os.path.join("ai", "evaluation", "ground_truth", "eval_clean_overhead_gt.json")
    out_dir = str(tmp_path / "diag_overhead")

    summary = generate_video_visual_diagnostics(vp, gp, out_dir)
    assert len(summary["images"]) == 10
    for fn in summary["images"]:
        fpath = os.path.join(out_dir, fn)
        assert os.path.isfile(fpath), f"Missing visual diagnostic image {fn}"
        assert os.path.getsize(fpath) > 5000

    assert os.path.isfile(os.path.join(out_dir, "per_bay_comparison.csv"))
    assert os.path.isfile(os.path.join(out_dir, "per_bay_comparison.json"))
    assert summary["evaluation"]["overall"]["precision"] >= 0.90
    assert summary["evaluation"]["overall"]["recall"] >= 0.90
