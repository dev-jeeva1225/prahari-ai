#!/usr/bin/env python3
"""Split Prahari's documentation into chunks for Ask Prahari.

Writes backend/src/main/resources/ask/docs-chunks.jsonl: one JSON object per line with the
source file, the heading path, the GitHub anchor of the closest heading and the chunk text.
The backend indexes this file at startup, so the gateway image needs no access to the docs.

Chunks follow the document structure: every chunk belongs to exactly one section, and a
section longer than MAX_WORDS is split between blocks (paragraphs, lists, tables, code). A
table split across chunks repeats its header row, so every piece still reads on its own.

Usage:
    python3 scripts/build-docs-bundle.py          # rewrite the bundle
    python3 scripts/build-docs-bundle.py --check  # exit 1 if the bundle is out of date (CI)
"""

import hashlib
import json
import re
import sys
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "backend/src/main/resources/ask/docs-chunks.jsonl"

# Reader-facing docs only. Planning notes (docs/PLAN.md), index pages and agent instructions
# (CLAUDE.md) are left out: they repeat other pages or describe work rather than the product.
SOURCES = [
    "README.md",
    "frontend/src/content/user-guide.md",
    "docs/ARCHITECTURE.md",
    "docs/DEPLOYMENT.md",
    "docs/LOCAL_TESTING.md",
    "docs/QUESTIONNAIRE.md",
    "docs/adr/0*.md",
    "learnings/0*.md",
    "evals/README.md",
    "examples/paysetu-support/README.md",
]

# A chunk holds at most this many words, unless one line alone is longer. The embedding model
# reads 128 tokens, so the start of each chunk carries most of its vector; BM25 reads all of it.
MAX_WORDS = 160
# Sections that only list other headings would match almost any question.
SKIP_HEADINGS = {"contents", "table of contents"}

FENCE = re.compile(r"^\s*(```|~~~)")
HEADING = re.compile(r"^(#{1,6})\s+(.+?)\s*#*\s*$")
HTML_ONLY = re.compile(r"^\s*<[^>]+>\s*$")
IMAGE_ONLY = re.compile(r"^\s*!\[[^\]]*\]\([^)]*\)\s*$")
# ADR front matter ("- Status: Accepted", "- Date: ...") says nothing a reader asks about.
METADATA = re.compile(r"^- (Status|Date|Deciders|Supersedes|Superseded by):")


def source_files():
    files = []
    for pattern in SOURCES:
        matches = sorted(ROOT.glob(pattern))
        if not matches:
            raise SystemExit(f"no file matches {pattern}")
        files.extend(matches)
    return files


def plain_heading(text):
    """Heading text as GitHub renders it: no code ticks, emphasis or link targets."""
    text = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", text)
    return text.replace("`", "").replace("**", "").strip()


def slug(text, seen):
    """GitHub's heading anchor: lowercase, punctuation and symbols dropped, spaces to hyphens."""
    out = []
    for ch in plain_heading(text).lower():
        if ch in "-_" or ch == " ":
            out.append("-" if ch == " " else ch)
        elif unicodedata.category(ch)[0] in "LNM":
            out.append(ch)
    base = "".join(out)
    count = seen.get(base, 0)
    seen[base] = count + 1
    return base if count == 0 else f"{base}-{count}"


def sections(lines):
    """Yields (headings, anchor, body lines) for every heading, plus the text before the first one."""
    trail, anchor, body, seen, in_fence = [], "", [], {}, False
    for line in lines:
        if FENCE.match(line):
            in_fence = not in_fence
        match = None if in_fence else HEADING.match(line)
        if match:
            yield list(trail), anchor, body
            level = len(match.group(1))
            trail = trail[: level - 1] + [""] * max(0, level - 1 - len(trail))
            trail.append(plain_heading(match.group(2)))
            anchor = slug(match.group(2), seen)
            body = []
        else:
            body.append(line)
    yield list(trail), anchor, body


def blocks(body):
    """Groups section lines into blocks: fenced code, tables, and runs of text between blank lines."""
    current, kind, in_fence = [], None, False
    for line in body:
        if in_fence:
            current.append(line)
            if FENCE.match(line):
                in_fence = False
                yield "code", current
                current, kind = [], None
            continue
        if FENCE.match(line):
            if current:
                yield kind, current
            current, kind, in_fence = [line], "code", True
            continue
        if not line.strip() or METADATA.match(line) or HTML_ONLY.match(line) or IMAGE_ONLY.match(line) or line.strip() == "---":
            if current:
                yield kind, current
            current, kind = [], None
            continue
        line_kind = "table" if line.lstrip().startswith("|") else "text"
        if current and line_kind != kind:
            yield kind, current
            current = []
        kind = line_kind
        current.append(line.rstrip())
    if current:
        yield kind, current


def words(lines):
    return sum(len(line.split()) for line in lines)


def pieces(kind, lines):
    """Splits one block into pieces of at most MAX_WORDS words, at line boundaries."""
    if words(lines) <= MAX_WORDS:
        return [lines]
    header = lines[:2] if kind == "table" and len(lines) > 2 and set(lines[1].replace("|", "").strip()) <= set("-: ") else []
    rest = lines[len(header):]
    out, current = [], list(header)
    for line in rest:
        if len(current) > len(header) and words(current) + len(line.split()) > MAX_WORDS:
            out.append(current)
            current = list(header)
        current.append(line)
    if len(current) > len(header):
        out.append(current)
    if kind == "code" and len(out) > 1:
        # Keep every piece of a code block a valid fenced block.
        fence = lines[0].strip()[:3]
        out = [p if FENCE.match(p[0]) else [fence] + p for p in out]
        out = [p if FENCE.match(p[-1]) and len(p) > 1 else p + [fence] for p in out]
    return out


def chunk_section(body):
    chunks, current = [], []
    for kind, lines in blocks(body):
        for piece in pieces(kind, lines):
            if current and words(current) + words(piece) > MAX_WORDS:
                chunks.append(current)
                current = []
            if current:
                current.append("")
            current.extend(piece)
    if current:
        chunks.append(current)
    return ["\n".join(c).strip() for c in chunks if words(c) > 0]


def build():
    rows, ids = [], set()
    for file in source_files():
        path = file.relative_to(ROOT).as_posix()
        lines = file.read_text(encoding="utf-8").splitlines()
        title = next((plain_heading(m.group(2)) for m in map(HEADING.match, lines) if m and len(m.group(1)) == 1),
                     path)
        for headings, anchor, body in sections(lines):
            headings = [h for h in headings if h]
            if headings and headings[-1].lower() in SKIP_HEADINGS:
                continue
            for text in chunk_section(body):
                digest = hashlib.sha256("\n".join([path, *headings, text]).encode()).hexdigest()[:16]
                if digest in ids:
                    raise SystemExit(f"duplicate chunk in {path} under {headings}")
                ids.add(digest)
                rows.append({"id": digest, "path": path, "title": title, "headings": headings[1:] if headings and headings[0] == title else headings,
                             "anchor": anchor, "text": text})
    return "".join(json.dumps(r, ensure_ascii=False) + "\n" for r in rows), len(rows)


def main():
    content, count = build()
    if "--check" in sys.argv:
        current = OUT.read_text(encoding="utf-8") if OUT.exists() else ""
        if current != content:
            print(f"{OUT.relative_to(ROOT)} is out of date: run python3 scripts/build-docs-bundle.py")
            sys.exit(1)
        print(f"docs bundle up to date ({count} chunks)")
        return
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(content, encoding="utf-8")
    print(f"wrote {count} chunks to {OUT.relative_to(ROOT)}")


if __name__ == "__main__":
    main()
