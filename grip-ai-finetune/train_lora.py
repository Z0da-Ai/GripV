#!/usr/bin/env python3
"""
GRIP AI — Custom LoRA Fine-Tuning Script (Qwen3-1.7B / Qwen3-0.6B / Gemma 3 1B / Gemma 4 E2B).

Reads HF_TOKEN exclusively from the environment (never hardcoded).
After training, merges the LoRA adapter into a standalone Hugging Face checkpoint
ready for LiteRT-LM export via export_litertlm.py.
"""
import argparse
import json
import os
from pathlib import Path

import torch
from datasets import Dataset
from peft import LoraConfig, PeftModel, get_peft_model
from transformers import AutoModelForCausalLM, AutoTokenizer
from trl import SFTConfig, SFTTrainer


def load_jsonl_rows(path: Path) -> list[dict]:
    rows = []
    with path.open("r", encoding="utf-8") as f:
        for line_no, raw in enumerate(f, start=1):
            line = raw.strip()
            if not line:
                continue
            item = json.loads(line)
            if not all(k in item for k in ("system", "user", "assistant")):
                raise ValueError(f"Line {line_no} missing required keys: system, user, assistant")
            # Validate assistant output is valid JSON before training on it
            json.loads(item["assistant"])
            rows.append(item)
    if not rows:
        raise ValueError(f"Dataset {path} is empty.")
    return rows


def format_chat_example(row: dict, tokenizer) -> str:
    messages = [
        {"role": "system", "content": row["system"]},
        {"role": "user", "content": row["user"]},
        {"role": "assistant", "content": row["assistant"]},
    ]
    return tokenizer.apply_chat_template(
        messages,
        tokenize=False,
        add_generation_prompt=False,
    )


def main():
    parser = argparse.ArgumentParser(description="Fine-tune a GRIP AI base model with LoRA.")
    parser.add_argument(
        "--base-model",
        default="Qwen/Qwen3-1.7B",
        help="Recommended: Qwen/Qwen3-1.7B (Apache-2.0 sweet spot), Qwen/Qwen3-0.6B, or google/gemma-3-1b-it",
    )
    parser.add_argument("--dataset", default="grip_seed_dataset.jsonl", help="Path to JSONL training dataset")
    parser.add_argument("--output-dir", default="outputs/grip-lora", help="Where to save LoRA adapter")
    parser.add_argument("--merged-dir", default="outputs/grip-merged", help="Where to save merged HF checkpoint")
    parser.add_argument("--epochs", type=int, default=4)
    parser.add_argument("--batch-size", type=int, default=2)
    parser.add_argument("--grad-accum", type=int, default=4)
    parser.add_argument("--lr", type=float, default=2e-4)
    parser.add_argument("--max-seq-len", type=int, default=1536)
    parser.add_argument("--lora-r", type=int, default=16)
    parser.add_argument("--lora-alpha", type=int, default=32)
    args = parser.parse_args()

    hf_token = os.environ.get("HF_TOKEN") or None
    rows = load_jsonl_rows(Path(args.dataset))
    print(f"Loaded {len(rows)} validated JSON training examples from {args.dataset}")

    dtype = torch.bfloat16 if torch.cuda.is_available() and torch.cuda.is_bf16_supported() else torch.float16
    if not torch.cuda.is_available():
        dtype = torch.float32

    tokenizer = AutoTokenizer.from_pretrained(args.base_model, token=hf_token)
    if tokenizer.pad_token is None:
        tokenizer.pad_token = tokenizer.eos_token

    model = AutoModelForCausalLM.from_pretrained(
        args.base_model,
        token=hf_token,
        torch_dtype=dtype,
        device_map="auto" if torch.cuda.is_available() else None,
    )

    lora_config = LoraConfig(
        r=args.lora_r,
        lora_alpha=args.lora_alpha,
        lora_dropout=0.05,
        bias="none",
        task_type="CAUSAL_LM",
        target_modules=["q_proj", "k_proj", "v_proj", "o_proj", "gate_proj", "up_proj", "down_proj"],
    )
    model = get_peft_model(model, lora_config)
    model.print_trainable_parameters()

    formatted_texts = [format_chat_example(r, tokenizer) for r in rows]
    train_dataset = Dataset.from_dict({"text": formatted_texts})

    sft_config = SFTConfig(
        output_dir=args.output_dir,
        num_train_epochs=args.epochs,
        per_device_train_batch_size=args.batch_size,
        gradient_accumulation_steps=args.grad_accum,
        learning_rate=args.lr,
        lr_scheduler_type="cosine",
        warmup_ratio=0.08,
        logging_steps=5,
        save_strategy="epoch",
        bf16=(dtype == torch.bfloat16),
        fp16=(dtype == torch.float16),
        max_length=args.max_seq_len,
        dataset_text_field="text",
        report_to="none",
    )

    trainer = SFTTrainer(
        model=model,
        args=sft_config,
        train_dataset=train_dataset,
        processing_class=tokenizer,
    )
    trainer.train()

    adapter_dir = Path(args.output_dir) / "final_adapter"
    adapter_dir.mkdir(parents=True, exist_ok=True)
    trainer.model.save_pretrained(adapter_dir)
    tokenizer.save_pretrained(adapter_dir)
    print(f"Saved LoRA adapter to {adapter_dir}")

    # Merge into a standalone Hugging Face checkpoint for LiteRT-LM export
    merged_path = Path(args.merged_dir)
    merged_path.mkdir(parents=True, exist_ok=True)
    base_reload = AutoModelForCausalLM.from_pretrained(
        args.base_model,
        token=hf_token,
        torch_dtype=torch.float32,
        device_map="cpu",
    )
    merged = PeftModel.from_pretrained(base_reload, str(adapter_dir)).merge_and_unload()
    merged.save_pretrained(merged_path)
    tokenizer.save_pretrained(merged_path)
    print(f"Saved merged standalone checkpoint to {merged_path}")


if __name__ == "__main__":
    main()
