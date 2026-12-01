"""Explicit, dry-run-first missing-default diet config migration.
Run against a COPY or stopped instance. Existing settings and rows are retained.
"""
import argparse
import json
import os
import re
import tempfile
from pathlib import Path

DEFAULTS = Path(__file__).resolve().parents[1] / "common/src/main/resources/sol_valheim/default_diets.json"
CATEGORIES = {"combat", "building", "mining", "adventuring"}
ID = re.compile(r"[a-z0-9_.-]+:[a-z0-9_./-]+")

def canonical(value):
    if not isinstance(value, str):
        raise ValueError("Invalid item ID")
    value = value.strip()
    if ":" not in value:
        value = "minecraft:" + value
    if not ID.fullmatch(value):
        raise ValueError("Invalid item ID: " + value)
    return value

def merge(existing, defaults, namespaces=None):
    for root in (existing, defaults):
        if not isinstance(root, dict) or not isinstance(root.get("foods"), list):
            raise ValueError("Expected an object with a foods array")
    seen = set()
    for entry in existing["foods"]:
        if not isinstance(entry, dict):
            raise ValueError("Invalid existing food entry; repair before migration")
        seen.add(canonical(entry.get("id")))
    default_ids = set()
    added = []
    for entry in defaults["foods"]:
        key = canonical(entry.get("id"))
        if key in default_ids or entry.get("diet") not in CATEGORIES or type(entry.get("points")) is not int or not 1 <= entry["points"] <= 6:
            raise ValueError("Invalid bundled mapping: " + key)
        default_ids.add(key)
        if key not in seen and (namespaces is None or key.split(":")[0] in namespaces):
            added.append(dict(entry))
    return {**existing, "foods": existing["foods"] + added}, added

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("config", type=Path)
    parser.add_argument("--defaults", type=Path, default=DEFAULTS)
    parser.add_argument("--namespace", action="append", help="Only merge selected mod namespaces (repeatable)")
    parser.add_argument("--apply", action="store_true", help="Write after backing up the original; default is dry run")
    args = parser.parse_args()
    original = args.config.read_bytes()
    existing = json.loads(original.decode("utf-8"))
    defaults = json.loads(args.defaults.read_text(encoding="utf-8"))
    merged, added = merge(existing, defaults, set(args.namespace) if args.namespace else None)
    for entry in added:
        print(entry["id"], entry["diet"], entry["points"])
    print(f"{len(added)} missing mappings; {len(existing['foods'])} existing rows retained.")
    if not args.apply or not added:
        print("No changes written.")
        return
    backup = args.config.with_name(args.config.name + ".before-diet-merge.bak")
    with backup.open("xb") as stream:
        stream.write(original)
    temp_path = None
    try:
        with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=args.config.parent, delete=False) as stream:
            temp_path = Path(stream.name)
            json.dump(merged, stream, ensure_ascii=False, indent=2)
            stream.write("\n")
            stream.flush()
            os.fsync(stream.fileno())
        if args.config.read_bytes() != original:
            raise RuntimeError("Config changed during migration; refusing to replace it")
        os.replace(temp_path, args.config)
    finally:
        if temp_path is not None:
            temp_path.unlink(missing_ok=True)
    print("Applied. Backup:", backup)

if __name__ == "__main__":
    main()
