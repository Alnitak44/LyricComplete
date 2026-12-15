#!/usr/bin/env python3
"""Validate LyricComplete community data.

Community lyrics are plain LRC text files:
    data/<musicId % 100, two digits>/<musicId>.lrc

Usage:
    python scripts/validate.py [data_dir] [requests_dir]

Both default to data/ and requests/ under the repository root.
Exit code 0 = valid, 1 = errors printed.
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

MAX_FILE_BYTES = 2 * 1024 * 1024
MAX_LINES = 5000

TIME_TAG = re.compile(r"\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]")
METADATA_TAG = re.compile(r"^\[[A-Za-z#]+:[^\]]*\]$")


def is_int(value) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def display(path: Path) -> str:
    try:
        return path.resolve().relative_to(Path.cwd().resolve()).as_posix()
    except Exception:
        return str(path)


def validate_lyric(path: Path) -> list[str]:
    errors: list[str] = []
    rel = display(path)
    stem = path.stem
    if not stem.isdigit():
        return [f"{rel}: file name must be a numeric music id"]
    music_id = int(stem)
    if music_id <= 0:
        errors.append(f"{rel}: music id must be > 0")
    if path.parent.name != f"{music_id % 100:02d}":
        errors.append(
            f"{rel}: directory must be {music_id % 100:02d}/ for musicId {music_id}"
        )
    try:
        size = path.stat().st_size
    except OSError as exc:
        return [f"{rel}: cannot stat: {exc}"]
    if size > MAX_FILE_BYTES:
        errors.append(f"{rel}: file is too large ({size} bytes > {MAX_FILE_BYTES})")
    try:
        text = path.read_bytes().decode("utf-8-sig")
    except UnicodeDecodeError as exc:
        return [f"{rel}: not valid UTF-8: {exc}"]

    entries = 0
    has_text = False
    all_placeholder = True
    for number, raw_line in enumerate(text.replace("\r\n", "\n").replace("\r", "\n").split("\n"), 1):
        line = raw_line.strip()
        if not line:
            continue
        pos = 0
        starts: list[int] = []
        bad = False
        while True:
            match = TIME_TAG.match(line, pos)
            if not match:
                break
            seconds = int(match.group(2))
            if seconds > 59:
                errors.append(f"{rel}: line {number}: seconds must be <= 59")
                bad = True
                break
            fraction = match.group(3)
            millis = int((fraction + "000")[:3]) if fraction else 0
            starts.append(int(match.group(1)) * 60000 + seconds * 1000 + millis)
            pos = match.end()
        if bad:
            continue
        if not starts:
            if METADATA_TAG.match(line):
                continue
            errors.append(f"{rel}: line {number}: not a [mm:ss.xx]lyric line")
            continue
        lyric = line[pos:].strip()
        if not lyric:
            continue
        if re.search(r"\[\d{1,3}:\d{1,2}", lyric):
            errors.append(f"{rel}: line {number}: time tags must all be at the start of the line")
        for _start in starts:
            entries += 1
            has_text = True
            if "纯音乐" not in lyric and "純音樂" not in lyric:
                all_placeholder = False

    if not has_text:
        errors.append(f"{rel}: no time-tagged lyric lines")
    if entries > MAX_LINES:
        errors.append(f"{rel}: too many time-tagged lines ({entries} > {MAX_LINES})")
    if has_text and all_placeholder:
        errors.append(f"{rel}: pure-music placeholder text is not allowed")
    return errors


def validate_request(path: Path) -> list[str]:
    errors: list[str] = []
    rel = display(path)
    stem = path.stem
    if not stem.isdigit():
        return [f"{rel}: file name must be a numeric music id"]
    try:
        data = json.loads(path.read_text(encoding="utf-8-sig"))
    except Exception as exc:
        return [f"{rel}: invalid JSON: {exc}"]
    if not isinstance(data, dict):
        return [f"{rel}: top level must be an object"]
    if not is_int(data.get("musicId")) or data.get("musicId") != int(stem):
        errors.append(f"{rel}: musicId must equal the file name ({stem})")
    reported_at = data.get("reportedAt")
    if not isinstance(reported_at, str) or not reported_at.strip():
        errors.append(f"{rel}: reportedAt must be a non-empty string")
    return errors


def main(argv: list[str]) -> int:
    data_dir = Path(argv[1]) if len(argv) > 1 else Path("data")
    requests_dir = Path(argv[2]) if len(argv) > 2 else Path("requests")
    errors: list[str] = []
    lyric_count = 0
    request_count = 0

    if data_dir.is_dir():
        for path in sorted(data_dir.rglob("*")):
            if not path.is_file() or path.name.startswith("."):
                continue
            if path.name == "README.md":
                continue
            if path.suffix != ".lrc":
                errors.append(f"{display(path)}: data directory only allows .lrc files")
                continue
            lyric_count += 1
            errors.extend(validate_lyric(path))
    else:
        errors.append(f"{data_dir}: data directory not found")

    if requests_dir.is_dir():
        for path in sorted(requests_dir.glob("*.json")):
            request_count += 1
            errors.extend(validate_request(path))
    else:
        errors.append(f"{requests_dir}: requests directory not found")

    if errors:
        for error in errors:
            print("ERROR " + error)
        print(f"FAILED: {len(errors)} error(s) in {lyric_count} lyric file(s), "
              f"{request_count} request file(s)")
        return 1
    print(f"OK: {lyric_count} lyric file(s), {request_count} request file(s)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))