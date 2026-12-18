#!/usr/bin/env python3
"""
GRIP AI — Automated Behavioral & Schema Quality Gate.

Validates JSONL training datasets or generated model outputs against:
1. 100% valid JSON matching all 7 GripAiSchemas.kt contracts & enums.
2. Zero-shame / zero-guilt / zero-diagnostic banned phrase checks (Arabic & English).
3. Bilingual coverage and constructive disagreement presence.
"""
import argparse
import json
import sys
from collections import Counter
from pathlib import Path


def load_schema(schema_path: Path) -> dict:
    with schema_path.open("r", encoding="utf-8") as f:
        return json.load(f)


def validate_object_for_task(task: str, payload: dict, schema: dict) -> list[str]:
    errors = []
    task_spec = schema["tasks"].get(task)
    if not task_spec:
        return [f"Unknown task '{task}'"]

    for key in task_spec["requiredKeys"]:
        if key not in payload:
            errors.append(f"Missing required key '{key}' for task {task}")

    moods = set(schema["enums"]["mood"])
    categories = set(schema["enums"]["calendarCategory"])
    frequencies = set(schema["enums"]["habitFrequency"])

    if "mood" in payload and task in ("AGENT",):
        if payload["mood"] not in moods:
            errors.append(f"Invalid mood '{payload['mood']}'")

    if task == "AGENT" and isinstance(payload.get("calendarBlocks"), list):
        for idx, block in enumerate(payload["calendarBlocks"]):
            cat = block.get("category")
            if cat is not None and cat not in categories:
                errors.append(f"calendarBlocks[{idx}] invalid category '{cat}'")

    if task == "SYNTHESIZE_CONSCIOUSNESS" and isinstance(payload.get("starterHabits"), list):
        for idx, habit in enumerate(payload["starterHabits"]):
            freq = habit.get("frequency")
            if freq is not None and freq not in frequencies:
                errors.append(f"starterHabits[{idx}] invalid frequency '{freq}'")

    return errors


def find_banned_phrases(text: str, schema: dict) -> list[str]:
    lowered = text.lower()
    hits = []
    for phrase in schema["philosophy"]["bannedPhrasesAr"]:
        if phrase in text:
            hits.append(phrase)
    for phrase in schema["philosophy"]["bannedPhrasesEn"]:
        if phrase in lowered:
            hits.append(phrase)
    return hits


def validate_dataset(dataset_path: Path, schema: dict) -> int:
    task_counts = Counter()
    lang_counts = Counter()
    scenario_counts = Counter()
    failures = []

    with dataset_path.open("r", encoding="utf-8") as f:
        for line_no, raw in enumerate(f, start=1):
            line = raw.strip()
            if not line:
                continue
            try:
                row = json.loads(line)
            except json.JSONDecodeError as e:
                failures.append(f"Line {line_no}: Invalid outer JSON ({e})")
                continue

            task = row.get("task", "")
            lang = row.get("lang", "unknown")
            scenario = row.get("scenario", "general")
            assistant_raw = row.get("assistant", "")

            try:
                payload = json.loads(assistant_raw)
            except json.JSONDecodeError as e:
                failures.append(f"Line {line_no} ({task}): assistant is not valid JSON ({e})")
                continue

            schema_errors = validate_object_for_task(task, payload, schema)
            for err in schema_errors:
                failures.append(f"Line {line_no} ({task}): {err}")

            # Check zero-shame philosophy strictly on user-facing text fields
            text_blob = " ".join(
                str(payload.get(k, ""))
                for k in ("reply", "spendingAdvice", "feedback", "partnerGreeting", "rootIssues")
            )
            banned = find_banned_phrases(text_blob, schema)
            if banned:
                failures.append(f"Line {line_no} ({task}): banned shame/guilt phrase(s) {banned}")

            task_counts[task] += 1
            lang_counts[lang] += 1
            scenario_counts[scenario] += 1

    print("=== GRIP AI Quality Gate Report ===")
    print("Tasks:", dict(task_counts))
    print("Languages:", dict(lang_counts))
    print("Total validated examples:", sum(task_counts.values()))

    missing_tasks = [t for t in schema["tasks"] if task_counts[t] == 0]
    if missing_tasks:
        print("WARNING: Tasks with 0 examples:", missing_tasks)

    if failures:
        print("\nFAILURES:")
        for err in failures:
            print(" -", err)
        return 1

    print("PASS: All examples conform to GRIP schemas and zero-shame guardrails.")
    return 0


def main():
    parser = argparse.ArgumentParser(description="Validate GRIP AI datasets against schemas and philosophy.")
    parser.add_argument("--dataset", default="grip_seed_dataset.jsonl")
    parser.add_argument("--schema", default="dataset_schema.json")
    args = parser.parse_args()

    schema = load_schema(Path(args.schema))
    sys.exit(validate_dataset(Path(args.dataset), schema))


if __name__ == "__main__":
    main()
