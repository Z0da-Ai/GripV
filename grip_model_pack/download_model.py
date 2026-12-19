#!/usr/bin/env python3
"""
Downloads a `.litertlm` model into `grip_model_pack/src/main/assets/models/`
so it ships inside Grip MAX via Google Play Asset Delivery (`install-time`).

Stdlib-only (works on Windows, macOS, Linux, and GitHub Actions).
Never commits the binary to Git (ignored by .gitignore to avoid GitHub's 100 MB file limit).
"""
import argparse
import os
import sys
import urllib.request
from pathlib import Path

MODELS = {
    "qwen3-0.6b": {
        "file_name": "grip_model.litertlm",
        "url": "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
        "min_bytes": 400_000_000,
        "approx_mb": 586,
        "note": "Apache-2.0, ~586 MB, compatible with LiteRT-LM 0.18.0 (CPU/GPU) and Play install-time (<=1.5 GB).",
    },
    "qwen3-1.7b-int4": {
        "file_name": "grip_model.litertlm",
        "url": "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        "min_bytes": 700_000_000,
        "approx_mb": 932,
        "note": "Apache-2.0, ~932 MB INT4, fits Play install-time (<=1.5 GB). Best paired with LiteRT-LM >=0.19.0 for GPU composite ops.",
    },
}


def download_file(url: str, dest_file: Path, min_bytes: int, token: str | None) -> None:
    dest_file.parent.mkdir(parents=True, exist_ok=True)
    part_file = dest_file.with_suffix(dest_file.suffix + ".part")

    headers = {"User-Agent": "GripMaxModelFetcher/1.0"}
    if token:
        headers["Authorization"] = f"Bearer {token}"

    req = urllib.request.Request(url, headers=headers)
    print(f"Downloading:\n  URL:  {url}\n  Dest: {dest_file}")

    with urllib.request.urlopen(req, timeout=120) as resp:
        ctype = (resp.headers.get("Content-Type") or "").lower()
        if "text/html" in ctype:
            raise RuntimeError("Server returned HTML instead of a .litertlm binary (check gated token or URL).")
        total = int(resp.headers.get("Content-Length") or 0)
        downloaded = 0
        last_pct = -1

        with part_file.open("wb") as out:
            while True:
                chunk = resp.read(1024 * 1024)
                if not chunk:
                    break
                out.write(chunk)
                downloaded += len(chunk)
                if total > 0:
                    pct = int((downloaded * 100) / total)
                    if pct != last_pct and pct % 5 == 0:
                        last_pct = pct
                        print(f"  Progress: {pct}% ({downloaded // (1024*1024)} / {total // (1024*1024)} MB)", flush=True)

    size = part_file.stat().st_size
    if total > 0 and size != total:
        part_file.unlink(missing_ok=True)
        raise RuntimeError(f"Incomplete download: got {size} bytes, expected {total} bytes.")
    if size < min_bytes:
        part_file.unlink(missing_ok=True)
        raise RuntimeError(f"Downloaded file too small ({size} bytes < expected minimum {min_bytes} bytes).")

    part_file.replace(dest_file)
    print(f"Done! Saved {dest_file} ({size // (1024*1024)} MB).")


def main():
    parser = argparse.ArgumentParser(description="Fetch a .litertlm model into grip_model_pack.")
    parser.add_argument(
        "--model",
        default="qwen3-0.6b",
        choices=list(MODELS.keys()),
        help="Preset Apache-2.0 model to fetch (default: qwen3-0.6b).",
    )
    parser.add_argument(
        "--url",
        default="",
        help="Optional custom HTTPS URL to your fine-tuned .litertlm file (overrides --model).",
    )
    parser.add_argument(
        "--output-dir",
        default=str(Path(__file__).resolve().parent / "src" / "main" / "assets" / "models"),
        help="Target directory inside grip_model_pack.",
    )
    args = parser.parse_args()

    token = os.environ.get("HF_TOKEN") or None
    if args.url:
        if not args.url.startswith("https://"):
            sys.exit("Error: --url must start with https://")
        dest = Path(args.output_dir) / "grip_model.litertlm"
        download_file(args.url, dest, min_bytes=50_000_000, token=token)
    else:
        spec = MODELS[args.model]
        print(spec["note"])
        dest = Path(args.output_dir) / spec["file_name"]
        download_file(spec["url"], dest, min_bytes=spec["min_bytes"], token=token)


if __name__ == "__main__":
    main()
