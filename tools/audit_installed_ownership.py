"""Read-only SOL ownership discovery in the installed ADADV instance.

No live launch, script execution, config mutation, world access or raw script
contents in logs. Findings are candidates for disposable gameplay verification.
"""
from collections import Counter
import hashlib
import json
import os
from pathlib import Path
import re
from verify_diet_runtime import instance_paths, inventory

ROOT = Path(__file__).resolve().parents[1]
DEFAULTS = ROOT / "common/src/main/resources/sol_valheim/default_diets.json"
LIMIT = 4 * 1024 * 1024
PROVIDERS = (
    "sol_valheim", "solvalheimtickfix", "kubejs", "farmersdelight",
    "bountifulfares", "farm_and_charm", "brewinandchewin", "culturaldelights",
    "bakery", "candlelight", "vinery", "mynethersdelight", "aether",
    "deep_aether", "adadv_nether", "zenith_attributes", "obscure_api",
    "reach-entity-attributes", "doublejumpattribute", "bettertrims",
)
PATTERNS = {
    "sol_reference": re.compile(r"sol[_-]?valheim|solvalheimtickfix", re.I),
    "legacy_diet": re.compile(r"cmobs\.diet\.|cleardiet|clearstomach", re.I),
    "consumption_event": re.compile(r"ItemEvents\.(foodEaten|eaten)|(?:item\.food_eaten|foodEaten|finishUsingItem|LivingEntityUseItemEvent)", re.I),
    "food_definition": re.compile(r"\.food\s*\(|\.food\s*=|foodProperties|FoodProperties|\.nutrition\s*\(|\.saturationModifier\s*\(", re.I),
    "attribute_effect": re.compile(r"(?:max_health|attack_damage|attack_speed|movement_speed|healing_received|critical_hit|dodge_chance|addEffect|removeEffect|potionEffects|addAttributeModifier)", re.I),
}
CONFIG_FIELDS = ("maxSlots", "foodConfigs", "foodOverrides", "namespaceFoodRules",
                 "dietSystem", "dietBlessings", "mirrorLegacyScoreboards",
                 "startingHealth", "maxFoodHealth", "stomachSafetySyncSeconds")
SKIP = {"mods", "logs", "saves", "world", "worlds", "backups", "crash-reports",
        "screenshots", "cache", ".git", "assets", "libraries", "versions"}

def emit(kind, value):
    print(kind, json.dumps(value, ensure_ascii=True, sort_keys=True), flush=True)

def safe_walk(root, depth):
    """Never follow links or descend into world/log/backup directories."""
    if not root.is_dir() or root.is_symlink():
        return
    for directory, dirs, files in os.walk(root, followlinks=False):
        here = Path(directory)
        dirs[:] = sorted(d for d in dirs if d.casefold() not in SKIP
                         and not (here / d).is_symlink())
        if len(here.relative_to(root).parts) >= depth:
            dirs[:] = []
        for name in sorted(files):
            path = here / name
            if not path.is_symlink():
                yield path

def roots(instance):
    yield instance
    for overlay in sorted(p for p in instance.iterdir()
                          if p.is_dir() and not p.is_symlink()
                          and "automodpack" in p.name.casefold()):
        # Overlay layout varies; discover only config/kubejs directories.
        for directory, dirs, _ in os.walk(overlay, followlinks=False):
            here = Path(directory)
            dirs[:] = sorted(d for d in dirs if d.casefold() not in SKIP
                             and not (here / d).is_symlink())
            if len(here.relative_to(overlay).parts) >= 7:
                dirs[:] = []
            if any(d in dirs for d in ("config", "kubejs")):
                yield here
                dirs[:] = [d for d in dirs if d not in ("config", "kubejs")]

def bounded_read(path):
    with path.open("rb") as stream:
        data = stream.read(LIMIT + 1)
    if len(data) > LIMIT:
        raise ValueError("file exceeds audit size limit")
    return data

def diet_summary(data, defaults):
    obj = json.loads(data)
    if not isinstance(obj, dict) or not isinstance(obj.get("foods"), list):
        raise ValueError("invalid diet root")
    entries = {}
    duplicates = invalid = 0
    for entry in obj["foods"]:
        if not isinstance(entry, dict) or not isinstance(entry.get("id"), str):
            invalid += 1
            continue
        key = entry["id"].strip()
        if not re.fullmatch(r"[a-z0-9_.-]+:[a-z0-9_./-]+", key):
            invalid += 1
            continue
        if key in entries:
            duplicates += 1
        points = entry.get("points", 1)
        category = entry.get("diet")
        if type(points) is not int or points < 1 or not isinstance(category, str) or category.lower() not in {"combat", "building", "mining", "adventuring"}:
            invalid += 1
        entries[key] = (category.lower() if isinstance(category, str) else None, points)
    return {"entries": len(entries), "duplicates": duplicates, "invalid": invalid,
            "added": len(entries.keys() - defaults.keys()),
            "missing_defaults": len(defaults.keys() - entries.keys()),
            "changed": sum(entries[k] != defaults[k] for k in entries.keys() & defaults.keys())}

def audit(instance):
    defaults = {e["id"]: (e["diet"], e.get("points", 1))
                for e in json.loads(DEFAULTS.read_text(encoding="utf-8"))["foods"]}
    counts = Counter()
    seen = set()
    for root in roots(instance):
        counts["roots"] += 1
        for path in safe_walk(root / "config", 4):
            rel = path.relative_to(root / "config")
            if not any("sol_valheim" in p.lower() or "solvalheim" in p.lower() for p in rel.parts):
                continue
            if path.suffix.lower() not in {".json", ".json5", ".toml", ".conf"}:
                continue
            if path in seen:
                continue
            seen.add(path)
            counts["configs"] += 1
            try:
                data = bounded_read(path)
                result = {"path": path.relative_to(instance).as_posix(),
                          "sha256": hashlib.sha256(data).hexdigest()}
                if path.name == "diets.json":
                    result.update(diet_summary(data, defaults))
                    counts["diet_files"] += 1
                else:
                    text = data.decode("utf-8-sig")
                    result["recognized_fields"] = [key for key in CONFIG_FIELDS if re.search(r"\b" + key + r"\b", text)]
                emit("SOL_INSTALLED_CONFIG", result)
            except (OSError, ValueError, UnicodeError, TypeError) as exc:
                counts["errors"] += 1
                emit("SOL_INSTALLED_UNREADABLE", {"path": path.relative_to(instance).as_posix(), "type": type(exc).__name__})
        for sub in ("startup_scripts", "server_scripts", "client_scripts"):
            for path in safe_walk(root / "kubejs" / sub, 8):
                if path.suffix.lower() not in {".js", ".ts"} or path in seen:
                    continue
                seen.add(path)
                counts["scripts_scanned"] += 1
                try:
                    data = bounded_read(path)
                    text = data.decode("utf-8-sig")
                    hits = {key: len(pattern.findall(text)) for key, pattern in PATTERNS.items()}
                    hits = {key: n for key, n in hits.items() if n}
                    if hits:
                        counts["candidate_scripts"] += 1
                        emit("SOL_INSTALLED_SCRIPT_CANDIDATE", {
                            "path": path.relative_to(instance).as_posix(), "signals": hits,
                            "sha256": hashlib.sha256(data).hexdigest()})
                except (OSError, ValueError, UnicodeError) as exc:
                    counts["errors"] += 1
                    emit("SOL_INSTALLED_UNREADABLE", {"path": path.relative_to(instance).as_posix(), "type": type(exc).__name__})
    providers = inventory(instance)
    for mod in PROVIDERS:
        candidates = providers.get(mod, [])
        emit("SOL_INSTALLED_OWNER", {"id": mod, "present": bool(candidates),
              "candidates": sorted({p.name for _, p, _ in candidates}),
              "versions": sorted({str(entry.get("version", "")) for _, _, entries in candidates
                                  for entry in entries if entry.get("id") == mod or mod in entry.get("provides", [])})})
    emit("SOL_INSTALLED_AUDIT_SUMMARY", dict(counts))
    if counts["errors"]:
        raise RuntimeError("Installed ownership inventory incomplete; see unreadable markers")
    if not counts["configs"] and not counts["scripts_scanned"]:
        raise RuntimeError("No SOL configs or KubeJS scripts found; verify instance/overlay layout")

if __name__ == "__main__":
    instance = next((p for p in instance_paths() if (p / "mods").is_dir()), None)
    if instance is None:
        raise SystemExit("SOL_INSTALLED_BLOCKED: installed instance unavailable")
    audit(instance)
