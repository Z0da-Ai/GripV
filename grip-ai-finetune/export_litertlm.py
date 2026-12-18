#!/usr/bin/env python3
"""
GRIP AI — Merge (optional) & Export a fine-tuned model into a standalone `.litertlm` bundle
for 100% offline execution inside Grip MAX (Android LiteRT-LM runtime).
"""
import argparse
import os
import subprocess
import sys
from pathlib import Path


def merge_if_needed(base_model: str, adapter_dir: str, merged_dir: Path):
    import torch
    from peft import PeftModel
    from transformers import AutoModelForCausalLM, AutoTokenizer

    hf_token = os.environ.get("HF_TOKEN") or None
    print(f"Merging LoRA adapter '{adapter_dir}' into base model '{base_model}'...")
    base = AutoModelForCausalLM.from_pretrained(
        base_model,
        token=hf_token,
        torch_dtype=torch.float32,
        device_map="cpu",
    )
    tokenizer = AutoTokenizer.from_pretrained(base_model, token=hf_token)
    merged = PeftModel.from_pretrained(base, adapter_dir).merge_and_unload()
    merged_dir.mkdir(parents=True, exist_ok=True)
    merged.save_pretrained(merged_dir)
    tokenizer.save_pretrained(merged_dir)
    print(f"Merged checkpoint written to {merged_dir}")


def main():
    parser = argparse.ArgumentParser(description="Export GRIP AI checkpoint to Android .litertlm")
    parser.add_argument("--model-dir", default="outputs/grip-merged", help="Merged Hugging Face model directory")
    parser.add_argument("--base-model", default="", help="Optional base HF model ID if merging an adapter")
    parser.add_argument("--adapter-dir", default="", help="Optional LoRA adapter directory to merge first")
    parser.add_argument("--output-dir", default="outputs/litertlm", help="Destination directory for .litertlm")
    parser.add_argument(
        "--quantization",
        default="dynamic_wi8_afp32",
        choices=["dynamic_wi8_afp32", "dynamic_wi4b32_afp32"],
        help="dynamic_wi8_afp32 is recommended for LiteRT-LM 0.18.0 broad CPU/GPU support.",
    )
    args = parser.parse_args()

    model_path = Path(args.model_dir)
    if args.adapter_dir:
        if not args.base_model:
            sys.exit("Error: --base-model is required when --adapter-dir is provided.")
        merge_if_needed(args.base_model, args.adapter_dir, model_path)

    if not model_path.exists():
        sys.exit(f"Error: model directory '{model_path}' does not exist.")

    output_path = Path(args.output_dir)
    output_path.mkdir(parents=True, exist_ok=True)

    cmd = [
        sys.executable,
        "-m",
        "litert_torch.cli",
        "export_hf",
        "--hf_model_id",
        str(model_path.resolve()),
        "--output_dir",
        str(output_path.resolve()),
        "--quantization",
        args.quantization,
        "--externalize_embedder",
    ]
    print("Running LiteRT-LM export:", " ".join(cmd))
    subprocess.run(cmd, check=True)
    print(f"\nExport complete! Copy the generated .litertlm file from '{output_path}' to your phone and tap 'استيراد ملف .litertlm' inside Grip MAX.")


if __name__ == "__main__":
    main()
