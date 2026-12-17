"""Targeted production food registry fixture, adapted from Cozy verify_pack_fish.py.
Run only on a disposable root; selected legacy settings and known diet scripts may be
copied for migration checks. Never execute the old script or open live worlds.
"""
from collections import deque
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import urllib.request
import zipfile

from retire_legacy_diet import SCRIPT, LEGACY_SHA256, BACKUP, pack_roots, checked_path, file_digest, retire

TARGETS = ("farmersdelight", "bountifulfares", "farm_and_charm", "brewinandchewin",
           "culturaldelights", "bakery", "candlelight", "vinery", "mynethersdelight")
DIMENSIONS = ("aether", "deep_aether", "phantasm", "eldritch_end", "repurposed-end", "netherexp", "galosphere")
DIMENSION_FOOD_PROVIDERS = {"aether", "deep_aether", "phantasm", "netherexp", "galosphere"}
ATTRIBUTE_PROVIDERS = ("zenith_attributes", "obscure_api", "doublejumpattribute", "bettertrims", "reach-entity-attributes")
INSTALLED_SUITES = {"installed-config", "installed-attributes"}
SHARED = ("fabric-api", "architectury", "cloth-config", "modernfix")
REPLACED = {"sol_valheim", "solvalheimtickfix"}
SYSTEM = {"fabricloader", "minecraft", "java"}
PREFERRED = {"fabric-api": "0.92.11+1.20.1"}

def instance_paths():
    explicit = os.getenv("ADADV_INSTANCE_PATH")
    if explicit:
        yield Path(explicit)
        return
    homes = [Path.home()]
    users = Path(os.getenv("SystemDrive", "C:") + "/Users")
    if users.is_dir():
        homes += [p for p in users.iterdir() if p.is_dir()]
    for root in homes:
        for base in (root / "curseforge", root / "Documents/CurseForge", root / "OneDrive/Documents/CurseForge"):
            yield base / "minecraft/Instances/adadv-2.0"

def read_metadata(jar):
    if "fabric.mod.json" not in jar.namelist():
        return []
    metadata = json.loads(jar.read("fabric.mod.json"))
    found = [metadata]
    for entry in metadata.get("jars", []):
        with zipfile.ZipFile(io.BytesIO(jar.read(entry["file"]))) as nested:
            found.extend(read_metadata(nested))
    return found


def installed_folders(instance):
    return [instance / "mods", *sorted(path for path in instance.iterdir()
                                       if path.is_dir() and "automodpack" in path.name.casefold())]


def inventory(instance):
    # Prefer the launcher's mods folder. AutoModpack may contain the same JAR.
    folders = installed_folders(instance)
    providers = {}
    for priority, folder in enumerate(folders):
        for path in sorted(folder.rglob("*.jar")):
            try:
                with zipfile.ZipFile(path) as jar:
                    metadata = read_metadata(jar)
            except (OSError, KeyError, ValueError, zipfile.BadZipFile):
                continue
            for index, entry in enumerate(metadata):
                for mod in (entry["id"], *entry.get("provides", [])):
                    # A root JAR is the explicit installation of a shared library.
                    # Many unrelated mods also bundle their own copy as a nested JAR.
                    rank = (index != 0, priority)
                    current = providers.setdefault(mod, [])
                    if current and rank < current[0][0]:
                        current.clear()
                    if not current or current[0][0] == rank:
                        current.append((rank, path, metadata))
    return providers


def fingerprint(path):
    with path.open("rb") as stream:
        digest = hashlib.sha256()
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
        return digest.digest()


def dependency_closure(providers, targets, *, shared=SHARED, replaced=REPLACED):
    selected = {}
    todo = deque((*shared, *targets))
    provided = replaced | SYSTEM
    while todo:
        mod = todo.popleft()
        if mod in provided or any(mod in ids for ids in selected.values()):
            continue
        candidates = providers.get(mod, [])
        if mod in PREFERRED and len(candidates) > 1:
            version = PREFERRED[mod]
            candidates = [candidate for candidate in candidates if any(
                entry["id"] == mod and entry.get("version") == version for entry in candidate[2])]
            if not candidates:
                raise RuntimeError(f"Missing verified installed Fabric dependency {mod} {version}")
        if not candidates:
            raise RuntimeError(f"Missing installed Fabric dependency {mod}")
        _, path, entries = candidates[0]
        if any(candidate != path and fingerprint(candidate) != fingerprint(path)
               for _, candidate, _ in candidates[1:]):
            choices = ", ".join(candidate.name for _, candidate, _ in candidates)
            raise RuntimeError(f"Ambiguous installed Fabric dependency {mod}: {choices}")
        root_id = entries[0]["id"]
        if root_id in replaced or root_id in {"automodpack"}:
            raise RuntimeError(f"Installed dependency {mod} would reintroduce {root_id}")
        selected[path] = {key for entry in entries for key in (entry["id"], *entry.get("provides", []))}
        for entry in entries:
            todo.extend(entry.get("depends", {}))
    return selected


def get_launcher():
    # Production loader previously verified for the installed pack in Cozy.
    url = "https://meta.fabricmc.net/v2/versions/loader/1.20.1/0.19.3/1.0.3/server/jar"
    with urllib.request.urlopen(url, timeout=60) as response:
        return response.read()

def find_distribution(root):
    candidates = []
    for path in root.glob("*.jar"):
        if path.name.endswith(("-sources.jar", "-dev.jar", "-dev-shadow.jar")):
            continue
        with zipfile.ZipFile(path) as jar:
            if "fabric.mod.json" in jar.namelist() and json.loads(jar.read("fabric.mod.json")).get("id") == "sol_valheim":
                candidates.append(path)
    if len(candidates) != 1:
        raise RuntimeError("Expected one remapped SOL artifact: " + str(candidates))
    return candidates[0]

def free_memory_gib():
    if os.name != "nt":
        return None
    import ctypes
    class MemoryStatus(ctypes.Structure):
        _fields_ = [("length", ctypes.c_ulong), ("load", ctypes.c_ulong)] + [
            (name, ctypes.c_ulonglong) for name in ("total", "available", "page_total", "page_available", "virtual_total", "virtual_available", "extended")]
    status = MemoryStatus()
    status.length = ctypes.sizeof(status)
    if not ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status)):
        raise RuntimeError("Unable to check available physical memory")
    return status.available / 2**30

def read_rows(log, offset):
    with log.open("rb") as stream:
        stream.seek(offset)
        data = stream.read()
    last = data.rfind(b"\n")
    if last < 0:
        return offset, []
    return offset + last + 1, data[:last+1].decode("utf-8", errors="replace").splitlines()

def stage_legacy_config(instance, root):
    source = instance / "config" / "sol_valheim"
    dest = root / "config" / "sol_valheim"
    dest.mkdir(parents=True)
    for name in ("common.json5", "client.json5", "diets.json"):
        path = source / name
        if name == "diets.json" and not path.exists():
            print("SOL_LEGACY_CONFIG diet absent; exercise bundled creation", flush=True)
            continue
        if not path.is_file() or path.is_symlink() or path.stat().st_size > 4 * 1024 * 1024:
            raise RuntimeError("Missing or invalid installed SOL config: " + name)
        digest = fingerprint(path)
        shutil.copy2(path, dest / name)
        if digest != fingerprint(dest / name):
            raise RuntimeError("Legacy SOL config staging hash mismatch")
        print("SOL_LEGACY_CONFIG", name, digest.hex(), flush=True)
    # Report allowlisted ownership signals, not raw script contents.
    script = instance / "kubejs" / "server_scripts" / "food_buffs.js"
    if script.is_file() and not script.is_symlink() and script.stat().st_size <= 4 * 1024 * 1024:
        text = script.read_text(encoding="utf-8-sig")
        patterns = {
            "events": r"(?:ItemEvents|PlayerEvents|ServerEvents|EntityEvents)\.[A-Za-z_]+",
            "scoreboard_ops": r"scoreboard\s+players\s+(?:add|remove|set|reset|operation|get)",
            "diet_objectives": r"cmobs\.diet\.[A-Za-z_]+",
            "effect_commands": r"\beffect\s+(?:give|clear)\b",
            "command_calls": r"\b(?:runCommandSilent|runCommand|scheduleInTicks)\b",
        }
        print("SOL_LEGACY_SCRIPT", json.dumps({
            "sha256": fingerprint(script).hex(),
            "signals": {key: sorted(set(re.findall(pattern, text))) for key, pattern in patterns.items()}
        }), flush=True)
    else:
        print("SOL_LEGACY_SCRIPT absent or not eligible; not executed", flush=True)


def stage_and_retire_legacy_scripts(instance, root):
    # Stage only the identified old script copies, never the remainder of KubeJS.
    # Overlay names are deliberately replaced with anonymous fixture names.
    copies = 0
    instance = Path(os.path.abspath(instance))
    for index, source_root in enumerate(dict.fromkeys(pack_roots(instance))):
        source = checked_path(instance, source_root / SCRIPT)
        if not source.exists():
            continue
        if file_digest(source) != LEGACY_SHA256:
            raise RuntimeError("Installed food_buffs.js changed; review before migration")
        dest_root = root if index == 0 else root / "automodpack" / ("fixture-" + str(index))
        dest = dest_root / SCRIPT
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, dest)
        if file_digest(dest) != LEGACY_SHA256:
            raise RuntimeError("Disposable legacy script staging hash mismatch")
        copies += 1
    result = retire(root, apply=True)
    if result != {"copies": copies, "retired": copies, "native_installed": True}:
        raise RuntimeError("Disposable legacy diet retirement did not match staged copies")
    if any((r / SCRIPT).exists() for r in pack_roots(root)):
        raise RuntimeError("Legacy script remains in disposable KubeJS paths")
    backups = list((root / BACKUP).rglob("food_buffs.js.bak"))
    if len(backups) != copies or any(file_digest(p) != LEGACY_SHA256 for p in backups):
        raise RuntimeError("Disposable legacy diet backup verification failed")
    print("SOL_DISPOSABLE_LEGACY_RETIREMENT", json.dumps(result), flush=True)


def run_fixture(distribution, selected, suite, instance=None):
    with tempfile.TemporaryDirectory(prefix="sol-diet-", dir=os.environ.get("RUNNER_TEMP")) as directory:
        root = Path(directory)
        if suite in INSTALLED_SUITES or suite == "provider-food":
            stage_legacy_config(instance, root)
        mods = root / "mods"
        mods.mkdir()
        shutil.copy2(distribution, mods / "sol.jar")
        if fingerprint(distribution) != fingerprint(mods / "sol.jar"):
            raise RuntimeError("Staged SOL jar hash mismatch")
        print("SOL_FIXTURE_BUILD", distribution.name, fingerprint(distribution).hex(), flush=True)
        for index, path in enumerate(selected):
            shutil.copy2(path, mods / f"dep-{index}.jar")
            digest = fingerprint(path)
            if digest != fingerprint(mods / f"dep-{index}.jar"):
                raise RuntimeError("Staged provider hash mismatch: " + path.name)
            print("SOL_FIXTURE_PROVIDER", path.name, digest.hex(), sorted(selected[path]), flush=True)
        if suite in INSTALLED_SUITES:
            stage_and_retire_legacy_scripts(instance, root)
        launcher = get_launcher()
        (root / "launch.jar").write_bytes(launcher)
        print("SOL_FIXTURE_LAUNCHER", hashlib.sha256(launcher).hexdigest(), flush=True)
        (root / "eula.txt").write_text("eula=true\n", encoding="utf-8")
        with socket.socket() as listener:
            listener.bind(("127.0.0.1", 0))
            port = listener.getsockname()[1]
        (root / "server.properties").write_text(
            f"server-ip=127.0.0.1\nserver-port={port}\nonline-mode=false\nview-distance=3\n"
            "simulation-distance=3\nlevel-type=minecraft:flat\nlevel-seed=873541\n", encoding="utf-8")
        log = root / "probe.log"
        available = free_memory_gib()
        if available is not None and available < 7:
            raise RuntimeError(f"SOL_FIXTURE_BLOCKED: only {available:.1f} GiB free; need 7 GiB for 3 GiB heap and headroom")
        print("SOL_FIXTURE_START available_GiB=", available, flush=True)
        with log.open("wb") as output:
            proc = subprocess.Popen(["java", "-Xmx3G", *(["-Dsol_valheim.playerRegression=true", "-Dsol_valheim.stomachRegression=true"] if suite == "core" else ["-Dsol_valheim.stomachRegression=true"] if suite == "stomach" else ["-Dsol_valheim.providerFoodRegression=true"] if suite == "provider-food" else ["-Dsol_valheim.installedConfigRegression=true", "-Dsol_valheim.installedAttributeRegression=true"] if suite == "installed-attributes" else ["-Dsol_valheim.installedConfigRegression=true"] if suite in INSTALLED_SUITES else []), "-jar", "launch.jar", "nogui"], cwd=root,
                                    stdin=subprocess.PIPE, stdout=output, stderr=subprocess.STDOUT)
            offset, ready, sent, summary, errors = 0, False, False, None, []
            rows, missing = {}, set()
            started = time.monotonic()
            deadline = started + 240
            heartbeat = started
            try:
                while time.monotonic() < deadline:
                    offset, lines = read_rows(log, offset)
                    for line in lines:
                        if any(marker in line for marker in ("SOL_PLAYER_CASE_PASS", "SOL_SNAPSHOT_BUDGET", "SOL_PLAYER_REGRESSION_PASS", "SOL_STOMACH_CASE_PASS", "SOL_STOMACH_REGRESSION_PASS", "SOL_INSTALLED_CONFIG_CASE", "SOL_INSTALLED_CONFIG_PASS", "SOL_INSTALLED_ATTRIBUTE_CASE", "SOL_INSTALLED_ATTRIBUTE_PASS", "SOL_PROVIDER_FOOD_CASE", "SOL_PROVIDER_FOOD_PASS")):
                            print(line, flush=True)
                        if re.search(r"Done \([0-9.]+s\)! For help", line):
                            ready = True
                        for marker in ("SOL_DIET_RUNTIME_ITEM ", "SOL_DIET_RUNTIME_MISSING ", "SOL_DIET_RUNTIME_ERROR ", "SOL_DIET_RUNTIME_SUMMARY "):
                            if marker not in line:
                                continue
                            data = json.loads(line.split(marker, 1)[1])
                            print(marker + json.dumps(data, ensure_ascii=True), flush=True)
                            if marker == "SOL_DIET_RUNTIME_ITEM ":
                                if data["id"] in rows:
                                    raise RuntimeError("Duplicate runtime row " + data["id"])
                                rows[data["id"]] = data
                            elif marker == "SOL_DIET_RUNTIME_MISSING ":
                                missing.add(data["id"])
                            elif marker == "SOL_DIET_RUNTIME_ERROR ":
                                errors.append(data)
                            else:
                                summary = data
                    if ready and not sent:
                        print("SOL_FIXTURE_READY; requesting console audit", flush=True)
                        proc.stdin.write(b"solvalheim dietaudit\n")
                        proc.stdin.flush()
                        sent = True
                    if summary is not None:
                        break
                    if proc.poll() is not None:
                        raise RuntimeError("Server exited before audit summary")
                    if time.monotonic() - heartbeat >= 15:
                        print("SOL_FIXTURE_HEARTBEAT", round(time.monotonic()-started), "ready=", ready, "rows=", len(rows), flush=True)
                        heartbeat = time.monotonic()
                    time.sleep(.5)
                if not ready or summary is None or errors:
                    raise RuntimeError("Incomplete runtime report or item inspection errors: " + str(errors))
                if suite == "core":
                    content = log.read_text(encoding="utf-8", errors="replace")
                    for marker in ("eat_and_reject", "untracked_use_gate", "interrupted_drink", "drink_completion", "purge", "nested_edible_drink_once", "prelogin_diet_restore", "server_player_tick_ownership", "snapshot_budget", "diet_overlay_isolation", "diet_payload_bounds", "eligible_refresh", "creative_consumption", "cake_gate", "purge_blessing", "food_numeric_bounds", "food_rules_validation", "handshake_codec", "diet_primitive_storage", "local_cache_reload", "effect_attribute_ownership"):
                        if "SOL_PLAYER_CASE_PASS " + marker not in content:
                            raise RuntimeError("Missing core regression witness: " + marker)
                    if "SOL_PLAYER_REGRESSION_PASS" not in content:
                        raise RuntimeError("Core regression did not complete")
                if suite in ("stomach", "core"):
                    content = log.read_text(encoding="utf-8", errors="replace")
                    for marker in ("capacity_and_drink", "snapshot_copy_and_tick", "expiry_and_elapsed", "legacy_and_clear", "malformed_and_capacity", "live_capacity_reduction"):
                        if "SOL_STOMACH_CASE_PASS " + marker not in content:
                            raise RuntimeError("Missing stomach regression witness: " + marker)
                    if "SOL_STOMACH_REGRESSION_PASS" not in content:
                        raise RuntimeError("Stomach regression did not complete")
                if suite in INSTALLED_SUITES:
                    content = log.read_text(encoding="utf-8", errors="replace")
                    for marker in ("legacy_rules", "minecraft:golden_apple", "farmersdelight:stuffed_potato", "mynethersdelight:cooked_loin", "native_only_blessings"):
                        if "SOL_INSTALLED_CONFIG_CASE " + marker not in content:
                            raise RuntimeError("Missing installed-config gameplay witness: " + marker)
                    if "SOL_INSTALLED_CONFIG_PASS" not in content:
                        raise RuntimeError("Installed config regression did not complete")
                if suite == "installed-attributes":
                    for marker in ("combat", "building", "mining", "adventuring", "purge"):
                        if "SOL_INSTALLED_ATTRIBUTE_CASE " + marker not in content:
                            raise RuntimeError("Missing native attribute witness: " + marker)
                    if "SOL_INSTALLED_ATTRIBUTE_PASS" not in content:
                        raise RuntimeError("Installed attribute regression did not complete")
                if suite == "provider-food":
                    content = log.read_text(encoding="utf-8", errors="replace")
                    for marker in ("farmersdelight:bone_broth", "farmersdelight:hot_cocoa", "vinery:red_grapejuice",
                                   "bountifulfares:black_tea_bottle", "farm_and_charm:nettle_tea_cup",
                                   "brewinandchewin:beer", "potion_variants", "throwable_potions",
                                   "nonfood_tooltip", "ambrosium"):
                        if "SOL_PROVIDER_FOOD_CASE " + marker not in content:
                            raise RuntimeError("Missing provider food witness: " + marker)
                    if "SOL_PROVIDER_FOOD_PASS" not in content:
                        raise RuntimeError("Provider food regression did not complete")
                expected = set(TARGETS) if suite == "farming" else DIMENSION_FOOD_PROVIDERS if suite == "dimensions" else set()
                found = {key.split(":")[0] for key, row in rows.items() if row["kind"] in {"edible", "drink", "custom_eat", "vanilla_cake"}}
                if expected - found:
                    raise RuntimeError("No registered food/drink rows in expected providers: " + str(expected-found))
                witnesses = ("minecraft:apple", "farmersdelight:stuffed_potato", "mynethersdelight:cooked_loin") if suite == "farming" else ("minecraft:apple", "aether:blue_berry", "deep_aether:cooked_quail", "phantasm:behemoth_steak", "netherexp:cooked_hogham", "galosphere:salted_jerky")
                if suite in ("core", "stomach"):
                    witnesses = ("minecraft:apple",)
                elif suite in INSTALLED_SUITES or suite == "provider-food":
                    witnesses = ("minecraft:apple", "farmersdelight:stuffed_potato", "mynethersdelight:cooked_loin")
                for id in witnesses:
                    row = rows.get(id)
                    if not row or row["state"] != "mapped" or not row["item_edible"] or not row.get("feature_enabled"):
                        raise RuntimeError("Expected mapped edible witness missing: " + id)
                with zipfile.ZipFile(distribution) as jar:
                    expected_count = len(json.loads(jar.read("sol_valheim/default_diets.json"))["foods"])
                if summary["bundled_entries"] != expected_count:
                    raise RuntimeError("Bundled diet count differs from artifact")
                if sum(summary["counts"].values()) != len(rows) + len(missing):
                    raise RuntimeError("Audit summary and row totals disagree")
                proc.stdin.write(b"stop\n")
                proc.stdin.flush()
                if proc.wait(timeout=40) != 0:
                    raise RuntimeError("Server stop returned nonzero")
                print("SOL_DIET_FIXTURE_PASS registry-only suite=", suite, "rows=", len(rows), "missing=", len(missing), flush=True)
            except BaseException:
                print("\n".join(log.read_text(encoding="utf-8", errors="replace").splitlines()[-100:]), flush=True)
                raise
            finally:
                if proc.poll() is None:
                    if os.name == "nt":
                        subprocess.run(["taskkill", "/PID", str(proc.pid), "/T", "/F"], check=False, timeout=20)
                    else:
                        proc.kill()
                    proc.wait(timeout=20)

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("distribution", type=Path)
    parser.add_argument("--suite", choices=("farming", "dimensions", "core", "stomach", "installed-config", "installed-attributes", "provider-food"), default="farming")
    args = parser.parse_args()
    instance = next((path for path in instance_paths() if (path / "mods").is_dir()), None)
    if instance is None:
        raise RuntimeError("Installed pack unavailable; set ADADV_INSTANCE_PATH on visual runner")
    distribution = find_distribution(args.distribution)
    providers = inventory(instance)
    targets = TARGETS if args.suite == "farming" else DIMENSIONS if args.suite == "dimensions" else ("farmersdelight", "mynethersdelight") if args.suite in INSTALLED_SUITES else ()
    if args.suite == "provider-food":
        targets = ("farmersdelight", "mynethersdelight", "vinery", "bountifulfares", "farm_and_charm", "brewinandchewin", "aether")
    if args.suite == "installed-attributes":
        targets += ATTRIBUTE_PROVIDERS
    # The installed custom Aether build may incorporate Deep Aether resources
    # without exposing a separate Fabric mod ID. Do not fabricate a dependency
    # alias: stage real metadata providers and verify the merged namespace.
    merged_deep_aether = args.suite == "dimensions" and "deep_aether" not in providers
    if merged_deep_aether:
        targets = tuple(mod for mod in targets if mod != "deep_aether")
    selected = dependency_closure(providers, targets)
    if merged_deep_aether:
        owners = []
        for path in selected:
            with zipfile.ZipFile(path) as jar:
                names = set(jar.namelist())
                if "assets/deep_aether/lang/en_us.json" in names and "assets/deep_aether/models/item/cooked_quail.json" in names:
                    owners.append(path)
        if not owners:
            raise RuntimeError("Deep Aether metadata absent and no selected archive contains the expected Deep Aether resources")
        for path in owners:
            print("SOL_FIXTURE_MERGED_NAMESPACE deep_aether", path.name, fingerprint(path).hex(), flush=True)
        # Keep the original live registry namespace and cooked-quail witness
        # assertions in run_fixture. Resource presence alone is not a pass.
    print("SOL_FIXTURE_SUITE", args.suite, "targets=", targets, "jars=", len(selected), flush=True)
    if len(selected) > 50:
        raise RuntimeError("Unexpectedly large reduced dependency closure: " + str(len(selected)))
    run_fixture(distribution, selected, args.suite, instance)

if __name__ == "__main__":
    main()
