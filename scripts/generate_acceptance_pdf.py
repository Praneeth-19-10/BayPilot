"""Generate the formatted A4 BAYPILOT_FINAL_ACCEPTANCE_REPORT.pdf from the editable HTML source."""
from __future__ import annotations

import os
import shutil
import sys
from pathlib import Path
from playwright.sync_api import sync_playwright

REPO_ROOT = Path(__file__).resolve().parent.parent
HTML_SOURCE = REPO_ROOT / "BAYPILOT_FINAL_ACCEPTANCE_REPORT.html"
PDF_OUTPUT = REPO_ROOT / "BAYPILOT_FINAL_ACCEPTANCE_REPORT.pdf"
ARTIFACT_PDF = Path(
    r"C:\Users\prane\.gemini\antigravity\brain\ead1b075-8520-494f-a1af-f97ae6654de9\BAYPILOT_FINAL_ACCEPTANCE_REPORT.pdf"
)

HEADER_HTML = """
<div style="width:100%; font-family:'Segoe UI',Arial,sans-serif; font-size:7.5pt; color:#526075;
            padding:0 15mm; display:flex; justify-content:space-between; border-bottom:0.5pt solid #d5dde7; padding-bottom:2mm;">
  <span><strong>BAYPILOT</strong> &mdash; Final Technical Implementation &amp; Physical Device Acceptance Report</span>
  <span>OnePlus 12R (Android 16)</span>
</div>
"""

FOOTER_HTML = """
<div style="width:100%; font-family:'Segoe UI',Arial,sans-serif; font-size:7.5pt; color:#526075;
            padding:0 15mm; display:flex; justify-content:space-between; border-top:0.5pt solid #d5dde7; padding-top:2mm;">
  <span>Exhibition Release Verification &middot; December 9, 2026</span>
  <span>Page <span class="pageNumber"></span> of <span class="totalPages"></span></span>
</div>
"""


def main() -> int:
    if not HTML_SOURCE.exists():
        print(f"ERROR: Editable HTML source missing: {HTML_SOURCE}", file=sys.stderr)
        return 1

    file_url = HTML_SOURCE.resolve().as_uri()
    with sync_playwright() as p:
        chrome_path = Path(r"C:\Program Files\Google\Chrome\Application\chrome.exe")
        edge_path = Path(r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe")
        launch_kwargs = {
            "headless": True,
            "args": ["--allow-file-access-from-files", "--disable-gpu"],
        }
        if chrome_path.exists():
            launch_kwargs["executable_path"] = str(chrome_path)
        elif edge_path.exists():
            launch_kwargs["executable_path"] = str(edge_path)
        else:
            launch_kwargs["channel"] = "chrome"
        browser = p.chromium.launch(**launch_kwargs)
        page = browser.new_page()
        page.goto(file_url, wait_until="networkidle")
        # Wait explicitly for all embedded local images to decode cleanly
        page.evaluate(
            """async () => {
                const imgs = Array.from(document.images);
                await Promise.all(imgs.map(img => img.complete ? Promise.resolve() : new Promise(r => { img.onload = r; img.onerror = r; })));
                window.__IMG_REPORT = imgs.map(i => ({src: i.src.split('/').pop(), ok: i.complete && i.naturalWidth > 0, w: i.naturalWidth, h: i.naturalHeight}));
            }"""
        )
        img_report = page.evaluate("() => window.__IMG_REPORT")
        broken = [x for x in img_report if not x["ok"]]
        print(f"IMAGES_CHECKED={len(img_report)} BROKEN={len(broken)}")
        if broken:
            print("BROKEN_IMAGES:", broken, file=sys.stderr)
            browser.close()
            return 2

        page.pdf(
            path=str(PDF_OUTPUT),
            format="A4",
            print_background=True,
            display_header_footer=True,
            header_template=HEADER_HTML,
            footer_template=FOOTER_HTML,
            margin={"top": "18mm", "right": "15mm", "bottom": "18mm", "left": "15mm"},
            prefer_css_page_size=True,
        )
        browser.close()

    if ARTIFACT_PDF.parent.exists():
        shutil.copy2(PDF_OUTPUT, ARTIFACT_PDF)
    print(f"PDF_GENERATED={PDF_OUTPUT} SIZE={os.path.getsize(PDF_OUTPUT)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
