#!/usr/bin/env python3
"""Copy a grok.com / accounts.x.ai data export into ~/life/export.

xAI ZIPs look like:
  ttl/30d/export_data/<user-id>/prod-grok-backend.json
  ttl/30d/export_data/<user-id>/prod-mc-asset-server/<asset-id>/content

Usage:
  ingest_grok_export.py /path/to/export.zip
  ingest_grok_export.py /path/to/extracted-dir
"""
from __future__ import annotations

import json
import shutil
import sys
import zipfile
from datetime import datetime, timezone
from pathlib import Path

HOME = Path.home()
LIFE = HOME / "life"
EXPORT = LIFE / "export"
CHATS = EXPORT / "chats"
MEDIA = LIFE / "media"

MAGIC = [
    (b"\xff\xd8\xff", ".jpg"),
    (b"\x89PNG\r\n\x1a\n", ".png"),
    (b"GIF87a", ".gif"),
    (b"GIF89a", ".gif"),
    (b"%PDF", ".pdf"),
]


def sniff_ext(path: Path) -> str:
    b = path.read_bytes()[:16]
    for magic, ext in MAGIC:
        if b.startswith(magic):
            return ext
    if len(b) >= 12 and b[4:8] == b"ftyp":
        return ".mp4"
    if b.startswith(b"RIFF") and b[8:12] == b"WEBP":
        return ".webp"
    if b[:2] == b"PK":
        return ".zip"
    return ""


def is_named_media(p: Path) -> bool:
    return p.suffix.lower() in {
        ".png",
        ".jpg",
        ".jpeg",
        ".gif",
        ".webp",
        ".heic",
        ".bmp",
        ".mp4",
        ".mov",
        ".webm",
        ".mkv",
        ".m4v",
        ".pdf",
    }


def unique_dest(dest_dir: Path, name: str) -> Path:
    dest_dir.mkdir(parents=True, exist_ok=True)
    dest = dest_dir / name
    n = 1
    stem, suf = Path(name).stem, Path(name).suffix
    while dest.exists():
        dest = dest_dir / f"{stem}-{n}{suf}"
        n += 1
    return dest


def copy_file(src: Path, dest_dir: Path, name: str | None = None) -> Path:
    dest = unique_dest(dest_dir, name or src.name)
    shutil.copy2(src, dest)
    return dest


def extract_zip(zpath: Path, dest: Path) -> Path:
    dest.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(zpath) as zf:
        zf.extractall(dest)
    return dest


def walk_files(root: Path):
    for p in root.rglob("*"):
        if p.is_file():
            yield p


def safe_title(title: str, i: int) -> str:
    cleaned = "".join(ch if ch.isalnum() or ch in "-_ " else "_" for ch in title).strip()
    cleaned = " ".join(cleaned.split())[:80]
    return cleaned or f"chat-{i}"


def role_of(sender: str) -> str:
    s = (sender or "").lower()
    if s in ("human", "user"):
        return "user"
    return "assistant"


def extract_grok_backend(path: Path, chats_dir: Path, asset_index: dict[str, Path]) -> int:
    try:
        data = json.loads(path.read_text(encoding="utf-8", errors="replace"))
    except Exception:
        return 0
    if not isinstance(data, dict) or not isinstance(data.get("conversations"), list):
        return 0
    chats_dir.mkdir(parents=True, exist_ok=True)
    written = 0
    for i, wrap in enumerate(data["conversations"]):
        if not isinstance(wrap, dict):
            continue
        conv = wrap.get("conversation") or {}
        responses = wrap.get("responses") or []
        if not isinstance(conv, dict) or not isinstance(responses, list):
            continue
        title = str(conv.get("title") or conv.get("id") or f"chat-{i}")
        created = conv.get("create_time") or ""
        modified = conv.get("modify_time") or ""
        cid = conv.get("id") or ""
        kind = conv.get("kind") or conv.get("creation_source") or ""
        lines = [
            f"# {title}",
            "",
            f"- id: `{cid}`",
            f"- created: {created}",
            f"- modified: {modified}",
            f"- source: grok.com (`{kind}`)",
            "",
        ]
        items = []
        for item in responses:
            r = (item or {}).get("response") if isinstance(item, dict) else None
            if not isinstance(r, dict):
                continue
            items.append(r)
        items.sort(key=lambda r: str(r.get("create_time") or ""))
        n_msg = 0
        for r in items:
            text = r.get("message")
            if not isinstance(text, str) or not text.strip():
                continue
            role = role_of(str(r.get("sender") or ""))
            ts = r.get("create_time") or ""
            lines += [f"## {role}" + (f"  ·  {ts}" if ts else ""), "", text.strip(), ""]
            atts = r.get("file_attachments") or []
            if isinstance(atts, list):
                for aid in atts:
                    if not isinstance(aid, str):
                        continue
                    media = asset_index.get(aid)
                    if media:
                        rel = media
                        try:
                            rel = media.relative_to(LIFE)
                        except ValueError:
                            pass
                        lines += [f"![]({rel})", ""]
                    else:
                        lines += [f"- missing attachment `{aid}`", ""]
            urls = r.get("generated_image_urls") or []
            if isinstance(urls, list):
                for u in urls:
                    if u:
                        lines += [f"- generated image: `{u}`", ""]
            n_msg += 1
        if n_msg == 0:
            continue
        md = chats_dir / f"{i:04d}-{safe_title(title, i)}.md"
        md.write_text("\n".join(lines), encoding="utf-8")
        written += 1
    return written


def index_assets(root: Path) -> tuple[dict[str, Path], int]:
    """Copy prod-mc-asset-server/<uuid>/content (and named media) into ~/life/media."""
    asset_index: dict[str, Path] = {}
    copied = 0
    for p in walk_files(root):
        dest = None
        aid = None
        if p.name == "content" and p.parent.parent.name == "prod-mc-asset-server":
            aid = p.parent.name
            ext = sniff_ext(p)
            if not ext:
                continue
            dest = copy_file(p, MEDIA, f"export-{aid}{ext}")
        elif is_named_media(p):
            dest = copy_file(p, MEDIA, f"export-{p.name}")
        if dest is not None:
            copied += 1
            if aid:
                asset_index[aid] = dest
    return asset_index, copied


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    src = Path(sys.argv[1]).expanduser().resolve()
    if not src.exists():
        print(f"not found: {src}", file=sys.stderr)
        return 1
    for d in (LIFE, EXPORT, MEDIA, CHATS):
        d.mkdir(parents=True, exist_ok=True)
    stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    work = EXPORT / f"raw-{stamp}"
    if src.is_file() and src.suffix.lower() == ".zip":
        root = extract_zip(src, work)
    elif src.is_dir():
        root = src
    else:
        root = work
        root.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, root / src.name)

    asset_index, media_n = index_assets(root)
    json_n = 0
    backends = list(root.rglob("prod-grok-backend.json"))
    if not backends:
        backends = [p for p in walk_files(root) if p.suffix.lower() == ".json"]
    for p in backends:
        json_n += extract_grok_backend(p, CHATS, asset_index)

    index = EXPORT / "INDEX.md"
    index.write_text(
        "\n".join(
            [
                f"# Grok export ingest {stamp}",
                "",
                f"- source: `{src}`",
                f"- unpacked: `{root}`",
                f"- chat markdown files: {json_n}",
                f"- media copied to `{MEDIA}`: {media_n}",
                "",
                "Review `chats/` then tell the life agent which durable facts to remember.",
                "Do not paste this whole tree into a prompt.",
                "",
                "## Chats",
                "",
                *[f"- `{p.name}`" for p in sorted(CHATS.glob("*.md"))[:400]],
                "",
            ]
        ),
        encoding="utf-8",
    )
    print(f"wrote {index}")
    print(f"chats={json_n} media={media_n}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
