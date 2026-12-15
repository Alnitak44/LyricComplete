#!/usr/bin/env python3
"""Validate LyricComplete community data.

Usage:
    python scripts/validate.py [data_dir] [requests_dir]

Both default to data/ and requests/ under the repository root.
Exit code 0 = valid, 1 = errors printed.
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

MAX_FILE_BYTES = 2 * 1024 * 1024
MAX_LINES = 5000
MAX_WORDS_PER_LINE = 2000
MAX_TIMED_TEXT_ITEMS = 5000


def is_int(value) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def display(path: Path) -> str:
    try:
        return path.resolve().relative_to(Path.cwd().resolve()).as_posix()
    except Exception:
        return str(path)


def validate_timed_text(value, key: str, rel: str, errors: list[str]) -> None:
    if isinstance(value, str):
        return
    if not isinstance(value, list):
        errors.append(f"{rel}: {key} must be an array or a string")
        return
    if len(value) > MAX_TIMED_TEXT_ITEMS:
        errors.append(f"{rel}: {key} has too many items ({len(value)})")
        return
    for i, item in enumerate(value):
        where = f"{rel}: {key}[{i}]"
        if not isinstance(item, dict):
            errors.append(f"{where} must be an object")
            continue
        if not is_int(item.get("start")) or item["start"] < 0:
            errors.append(f"{where}.start must be an integer >= 0")
        if not isinstance(item.get("text"), str) or not item["text"].strip():
            errors.append(f"{where}.text must be a non-empty string")


def validate_lyric(path: Path) -> list[str]:
    errors: list[str] = []
    rel = display(path)
    stem = path.stem
    if not stem.isdigit():
        return [f"{rel}: file name must be a numeric music id"]
    music_id = int(stem)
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
        data = json.loads(path.read_text(encoding="utf-8-sig"))
    except Exception as exc:
        return [f"{rel}: invalid JSON: {exc}"]
    if not isinstance(data, dict):
        return [f"{rel}: top level must be an object"]

    if not is_int(data.get("musicId")) or data.get("musicId") != music_id:
        errors.append(f"{rel}: musicId must equal the file name ({music_id})")
    if data.get("pureMusic") is True:
        errors.append(f"{rel}: pureMusic must not be true")
    if "version" in data and (not is_int(data["version"]) or data["version"] < 1):
        errors.append(f"{rel}: version must be an integer >= 1")
    if "source" in data and not isinstance(data["source"], str):
        errors.append(f"{rel}: source must be a string")

    lines = data.get("lines")
    if not isinstance(lines, list) or not lines:
        errors.append(f"{rel}: lines must be a non-empty array")
    elif len(lines) > MAX_LINES:
        errors.append(f"{rel}: too many lines ({len(lines)} > {MAX_LINES})")
    else:
        previous_start = -1
        for i, line in enumerate(lines):
            where = f"{rel}: lines[{i}]"
            if not isinstance(line, dict):
                errors.append(f"{where} must be an object")
                continue
            start = line.get("start")
            end = line.get("end")
            text = line.get("text")
            if not is_int(start) or start < 0:
                errors.append(f"{where}.start must be an integer >= 0")
            else:
                if start < previous_start:
                    errors.append(f"{where}.start must not go backwards")
                previous_start = max(previous_start, start)
            if not is_int(end) or end < 0:
                errors.append(f"{where}.end must be an integer >= 0")
            elif is_int(start) and end < start:
                errors.append(f"{where}.end must be >= start")
            if not isinstance(text, str) or not text.strip():
                errors.append(f"{where}.text must be a non-empty string")

            words = line.get("words")
            if words is None:
                continue
            if not isinstance(words, list) or not words:
                errors.append(f"{where}.words must be a non-empty array when present")
                continue
            if len(words) > MAX_WORDS_PER_LINE:
                errors.append(f"{where}.words has too many items ({len(words)})")
                continue
            previous_word_start = -1
            for j, word in enumerate(words):
                word_where = f"{where}.words[{j}]"
                if not isinstance(word, dict):
                    errors.append(f"{word_where} must be an object")
                    continue
                word_start = word.get("start")
                word_end = word.get("end")
                word_text = word.get("text")
                if not is_int(word_start) or word_start < 0:
                    errors.append(f"{word_where}.start must be an integer >= 0")
                else:
                    if word_start < previous_word_start:
                        errors.append(f"{word_where}.start must not go backwards")
                    previous_word_start = max(previous_word_start, word_start)
                if not is_int(word_end) or word_end < 0:
                    errors.append(f"{word_where}.end must be an integer >= 0")
                elif is_int(word_start) and word_end < word_start:
                    errors.append(f"{word_where}.end must be >= start")
                if not isinstance(word_text, str) or not word_text:
                    errors.append(f"{word_where}.text must be a non-empty string")

    for key in ("translation", "romanization"):
        if key in data:
            validate_timed_text(data[key], key, rel, errors)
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
        for path in sorted(data_dir.rglob("*.json")):
            if path.name.startswith("."):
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
