#!/usr/bin/env python3
"""
Build script for the System Design book.

Usage:
    python3 build.py <edition>
where <edition> is the name of a manifest file under manifests/<edition>.txt
(one markdown path per line, relative to chapters/, blank lines / # comments ignored).

Produces:  output/<edition>.html  and  output/<edition>.pdf
"""
import sys
import subprocess
from pathlib import Path

import markdown

ROOT = Path(__file__).parent
CHAPTERS = ROOT / "chapters"
MANIFESTS = ROOT / "manifests"
OUTPUT = ROOT / "output"
CSS = (ROOT / "style.css").read_text()

CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"

TEMPLATE = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<title>{title}</title>
<style>
{css}
</style>
</head>
<body>
<div class="page-footer">{footer}</div>
{body}
</body>
</html>
"""

MD_EXTENSIONS = [
    "tables",
    "fenced_code",
    "toc",
    "attr_list",
    "def_list",
    "sane_lists",
    "md_in_html",
]

# Nicer title / footer text per edition. Falls back to a sensible default.
NICE_NAMES = {
    "tiered":        ("System Design Mastery — Tiered Edition",
                      "System Design Mastery · Tiered Edition"),
    "comprehensive": ("System Design Mastery — Comprehensive Edition",
                      "System Design Mastery · Comprehensive Edition"),
    "vol2":          ("System Design Mastery — Volume 2: Beyond the Basics",
                      "System Design Mastery · Volume 2 — Beyond the Basics"),
}


def build(edition: str):
    manifest = MANIFESTS / f"{edition}.txt"
    files = []
    for line in manifest.read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        files.append(CHAPTERS / line)

    parts = []
    for f in files:
        if not f.exists():
            print(f"  !! missing chapter: {f}")
            continue
        parts.append(f.read_text())
    md_text = "\n\n".join(parts)

    body = markdown.markdown(md_text, extensions=MD_EXTENSIONS)

    title, footer = NICE_NAMES.get(
        edition,
        (f"System Design Mastery — {edition.title()} Edition",
         f"System Design Mastery · {edition.title()} Edition"),
    )
    html_doc = TEMPLATE.format(title=title, css=CSS, footer=footer, body=body)

    OUTPUT.mkdir(exist_ok=True)
    html_path = OUTPUT / f"{edition}.html"
    pdf_path = OUTPUT / f"{edition}.pdf"
    html_path.write_text(html_doc)
    print(f"  HTML -> {html_path}  ({len(body):,} bytes)")

    cmd = [
        CHROME,
        "--headless=new",
        "--disable-gpu",
        "--no-pdf-header-footer",
        "--print-to-pdf-no-header",
        f"--print-to-pdf={pdf_path}",
        f"file://{html_path}",
    ]
    res = subprocess.run(cmd, capture_output=True, text=True)
    if pdf_path.exists():
        size = pdf_path.stat().st_size
        print(f"  PDF  -> {pdf_path}  ({size:,} bytes)")
    else:
        print("  !! PDF generation failed")
        print(res.stderr[-2000:])


if __name__ == "__main__":
    if len(sys.argv) < 2:
        print(__doc__)
        sys.exit(1)
    build(sys.argv[1])
