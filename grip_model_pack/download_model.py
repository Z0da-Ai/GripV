#!/usr/bin/env python3
"""Download an on-device LLM model into the grip_model_pack folder.

Usage:
    python download_model.py qwen3-0.6b
    python download_model.py qwen3-1.7b-int4
    python download_model.py --url https://example.com/my-model.litertlm
    python download_model.py --url https://... --name my-model.litertlm

The file is saved directly inside this folder (grip_model_pack/), which is
the Play Asset Delivery module shipped with the GripV Android app.
"""

import argparse
import os
import sys
import urllib.request
import urllib.parse

PRESETS = {
    "qwen3-0.6b": {
        "url": "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
        "name": "Qwen3-0.6B.litertlm",
        "size_mb": 586,
    },
    "qwen3-1.7b-int4": {
        "url": "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        "name": "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        "size_mb": 932,
    },
}


def progress(block_num, block_size, total_size):
    downloaded = block_num * block_size
    if total_size > 0:
        pct = min(100.0, downloaded * 100.0 / total_size)
        mb = downloaded / (1024 * 1024)
        total_mb = total_size / (1024 * 1024)
        sys.stdout.write(f"\r  {mb:8.1f} / {total_mb:8.1f} MB  ({pct:5.1f}%)")
    else:
        mb = downloaded / (1024 * 1024)
        sys.stdout.write(f"\r  {mb:8.1f} MB downloaded")
    sys.stdout.flush()


def download(url, dest):
    print(f"Downloading: {url}")
    print(f"Saving to:   {dest}")
    urllib.request.urlretrieve(url, dest, reporthook=progress)
    print()  # newline after progress
    size = os.path.getsize(dest)
    print(f"Done. Size: {size / (1024*1024):.1f} MB")


def main():
    parser = argparse.ArgumentParser(description="Download a model into grip_model_pack/")
    parser.add_argument("preset", nargs="?", choices=list(PRESETS.keys()),
                        help="Preset model name")
    parser.add_argument("--url", help="Custom HTTPS URL to download")
    parser.add_argument("--name", help="Output file name (for --url)")
    parser.add_argument("--out-dir", default=None,
                        help="Output directory (default: this script's folder)")
    args = parser.parse_args()

    out_dir = args.out_dir or os.path.dirname(os.path.abspath(__file__))
    os.makedirs(out_dir, exist_ok=True)

    if args.url:
        if not args.url.startswith("https://"):
            print("Error: only https:// URLs are allowed.", file=sys.stderr)
            sys.exit(1)
        if args.name:
            name = args.name
        else:
            name = os.path.basename(urllib.parse.urlparse(args.url).path) or "model.litertlm"
        dest = os.path.join(out_dir, name)
        download(args.url, dest)
        return

    if not args.preset:
        parser.print_help()
        print("\nAvailable presets:")
        for k, v in PRESETS.items():
            print(f"  {k:20s} ~{v['size_mb']} MB")
        sys.exit(1)

    preset = PRESETS[args.preset]
    dest = os.path.join(out_dir, preset["name"])
    download(preset["url"], dest)


if __name__ == "__main__":
    main()
