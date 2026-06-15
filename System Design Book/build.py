#!/opt/homebrew/bin/python3.11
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
    # Per-design books
    "url-shortener": ("URL Shortener — A Complete System Design",
                      "URL Shortener · LLD to Production HLD"),
    "rate-limiter":  ("Rate Limiter — A Complete System Design",
                      "Rate Limiter · LLD to Production HLD"),
    "notification-system": ("Notification System — A Complete System Design",
                            "Notification System · LLD to Production HLD"),
    "pubsub-messaging":    ("Pub/Sub Messaging — A Complete System Design (Kafka-style)",
                            "Pub/Sub Messaging · LLD to Production HLD"),
    "chat-system":         ("Chat System — A Complete System Design (WhatsApp / Messenger)",
                            "Chat System · LLD to Production HLD"),
    "news-feed":           ("News Feed — A Complete System Design (Twitter / Instagram)",
                            "News Feed · LLD to Production HLD"),
    "autocomplete":        ("Search Autocomplete — A Complete System Design (Typeahead)",
                            "Search Autocomplete · LLD to Production HLD"),
    "ride-sharing":        ("Ride Sharing — A Complete System Design (Uber / Lyft)",
                            "Ride Sharing · LLD to Production HLD"),
    "booking":             ("Movie Ticket Booking — A Complete System Design (BookMyShow)",
                            "Movie Ticket Booking · LLD to Production HLD"),
    "inventory":           ("Inventory Management — A Complete System Design (E-commerce at Scale)",
                            "Inventory Management · LLD to Production HLD"),
    "search-engine":       ("Search Engine — A Complete System Design (Google / Elasticsearch)",
                            "Search Engine · LLD to Production HLD"),
    "qa-platform":         ("Q&A Platform — A Complete System Design (Stack Overflow / Quora)",
                            "Q&A Platform · LLD to Production HLD"),
    "web-crawler":         ("Web Crawler — A Complete System Design (Googlebot)",
                            "Web Crawler · LLD to Production HLD"),
    "snake-ladder":        ("Snake & Ladder — A Complete System Design",
                            "Snake & Ladder · LLD + Scaling to Multiplayer"),
    "parking-lot":         ("Parking Lot — A Complete System Design",
                            "Parking Lot · LLD + Multi-Property SaaS"),
    "vending-machine":     ("Vending Machine — A Complete System Design",
                            "Vending Machine · LLD + IoT Fleet"),
    "atm":                 ("ATM — A Complete System Design (State Pattern)",
                            "ATM · LLD + Bank ATM Network"),
    "lru-cache":           ("LRU Cache — A Complete System Design",
                            "LRU Cache · LLD + Distributed Cache"),
    "filesystem":          ("In-Memory File System — A Complete System Design",
                            "In-Memory File System · LLD + Distributed Storage"),
    "logging":             ("Logging Framework — A Complete System Design",
                            "Logging Framework · LLD + Centralized Pipeline"),
    "splitwise":           ("Splitwise — A Complete System Design",
                            "Splitwise · LLD + CQRS at Scale"),
    "car-rental":          ("Car Rental System — A Complete System Design",
                            "Car Rental · LLD + Fleet Platform"),
    "task-management":     ("Task Management System — A Complete System Design",
                            "Task Management · LLD + Real-Time Collaboration"),
    "chess":               ("Chess — A Complete System Design",
                            "Chess · LLD + Online Platform"),
    "elevator":            ("Elevator System — A Complete System Design",
                            "Elevator · LLD + Smart Building Network"),
    "thread-pool":         ("Thread Pool & Blocking Queue — A Complete System Design",
                            "Thread Pool · LLD + Distributed Task System"),
    "tic-tac-toe":         ("Tic-Tac-Toe — A Complete System Design",
                            "Tic-Tac-Toe · LLD + Multiplayer"),
    "text-editor":         ("Text Editor with Undo/Redo — A Complete System Design",
                            "Text Editor · LLD + Collaborative Editing"),
    "deck-cards":          ("Deck of Cards & BlackJack — A Complete System Design",
                            "Deck of Cards · LLD + Online Card-Room"),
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
