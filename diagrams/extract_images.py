#!/usr/bin/env python3
"""Extract embedded images from a .docx specification document."""

from __future__ import annotations

import argparse
from pathlib import Path
import sys


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Extract embedded images from a .docx file."
    )
    parser.add_argument(
        "input_docx",
        type=Path,
        help="Path to the source .docx file.",
    )
    parser.add_argument(
        "-o",
        "--output-dir",
        type=Path,
        default=Path(__file__).resolve().parent / "spec_images",
        help="Directory where extracted images will be saved (default: diagrams/spec_images).",
    )
    return parser.parse_args()


def extract_images(input_docx: Path, output_dir: Path) -> int:
    try:
        from docx import Document
    except ImportError as exc:
        raise RuntimeError(
            "python-docx is required. Install it with: pip install python-docx"
        ) from exc

    if not input_docx.is_file():
        raise FileNotFoundError(f"Input .docx file not found: {input_docx}")

    doc = Document(str(input_docx))
    output_dir.mkdir(parents=True, exist_ok=True)

    count = 0
    for rel in doc.part.rels.values():
        if "image" not in str(rel.reltype):
            continue
        target = str(rel.target_ref)
        ext = Path(target).suffix.lstrip(".") or "png"
        out_path = output_dir / f"image_{count:02d}.{ext}"
        out_path.write_bytes(rel.target_part.blob)
        count += 1
        print(f"Extracted: {out_path}")

    return count


def main() -> int:
    args = parse_args()
    try:
        total = extract_images(args.input_docx, args.output_dir)
    except (FileNotFoundError, RuntimeError, OSError) as exc:
        print(f"[ERROR] {exc}", file=sys.stderr)
        return 1

    print(f"Total images: {total}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
