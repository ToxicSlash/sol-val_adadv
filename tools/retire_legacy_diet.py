"""Retire the verified ADADV food_buffs.js during the native SOL upgrade.

Dry run by default; apply only with Minecraft/server stopped and the replacement
SOL jar installed. No scripts are executed; backups stay outside KubeJS.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import stat
import zipfile

LEGACY_SHA256 = "a616a9efc7a8680f8ea2c65d729c25889e0622977ea50da1d94b22d1db8dd063"
SCRIPT = Path("kubejs/server_scripts/food_buffs.js")
BACKUP = Path(".sol-valheim-migration/legacy-diet")
MARKERS = {"vice/sol_valheim/DietSystem.class", "sol_valheim/default_diets.json"}
LIMIT = 4 * 1024 * 1024
SKIP = {"mods", "logs", "saves", "world", "worlds", "backups", "crash-reports",
        "screenshots", "cache", ".git", "assets", "libraries", "versions", "kubejs", "config"}


def checked_path(instance, path):
    """Reject redirected paths (including Windows junctions) before file access."""
    relative = path.relative_to(instance)
    cursor = instance
    for part in (".", *relative.parts):
        cursor = cursor / part
        try:
            info = cursor.lstat()
        except FileNotFoundError:
            continue
        if stat.S_ISLNK(info.st_mode) or getattr(info, "st_file_attributes", 0) & 0x400:
            raise RuntimeError("Migration refuses a redirected path")
    return path


def pack_roots(instance):
    yield instance
    for overlay in sorted(instance.iterdir()):
        if "automodpack" not in overlay.name.casefold() or not overlay.is_dir():
            continue
        checked_path(instance, overlay)
        for directory, dirs, _ in os.walk(overlay, followlinks=False):
            here = checked_path(instance, Path(directory))
            active_dirs = set(dirs)
            if "kubejs" in active_dirs or "mods" in active_dirs:
                yield here
            dirs[:] = sorted(d for d in dirs if d.casefold() not in SKIP)
            if len(here.relative_to(overlay).parts) >= 7:
                dirs[:] = []
            for d in dirs:
                checked_path(instance, here / d)


def file_digest(path):
    if not path.is_file() or path.stat().st_size > LIMIT:
        raise RuntimeError("Legacy diet script or backup is not an eligible regular file")
    return hashlib.sha256(path.read_bytes()).hexdigest()


def native_installed(instance, roots):
    """Require one native SOL root jar and no older SOL jars in known overlays."""
    live = 0
    for root in roots:
        mods = checked_path(instance, root / "mods")
        if not mods.is_dir():
            continue
        count = 0
        for path in sorted(mods.glob("*.jar")):
            checked_path(instance, path)
            try:
                with zipfile.ZipFile(path) as jar:
                    if "fabric.mod.json" not in jar.namelist():
                        continue
                    if json.loads(jar.read("fabric.mod.json")).get("id") != "sol_valheim":
                        continue
                    count += 1
                    if not MARKERS.issubset(jar.namelist()):
                        return False
            except (OSError, ValueError, zipfile.BadZipFile):
                # An unreadable mod can conceal a conflicting SOL installation.
                return False
        if count > 1:
            return False
        if root == instance:
            live = count
    return live == 1


def retire(instance, *, apply=False, expected=LEGACY_SHA256):
    instance = Path(os.path.abspath(instance))
    if not checked_path(instance, instance).is_dir() or not checked_path(instance, instance / "mods").is_dir():
        raise RuntimeError("Select an ADADV instance containing a mods directory")
    roots = tuple(dict.fromkeys(pack_roots(instance)))
    plans = []
    for root in roots:
        source = checked_path(instance, root / SCRIPT)
        backup = checked_path(instance, instance / BACKUP / source.relative_to(instance).with_suffix(".js.bak"))
        if source.exists():
            if file_digest(source) != expected:
                raise RuntimeError("Unexpected food_buffs.js fingerprint; no scripts retired")
            if backup.exists() and file_digest(backup) != expected:
                raise RuntimeError("Conflicting backup; no scripts retired")
            plans.append((source, backup))
        elif backup.exists() and file_digest(backup) != expected:
            raise RuntimeError("Conflicting retired script backup")

    native = native_installed(instance, roots)
    if apply and plans and not native:
        raise RuntimeError("Install the native SOL replacement in the instance and overlays first")
    if apply:
        # Complete and verify all backups before removing any active script.
        for source, backup in plans:
            if file_digest(source) != expected:
                raise RuntimeError("Legacy script changed during migration")
            backup.parent.mkdir(parents=True, exist_ok=True)
            checked_path(instance, backup)
            if not backup.exists():
                with backup.open("xb") as stream:
                    stream.write(source.read_bytes())
            if file_digest(backup) != expected:
                raise RuntimeError("Legacy script backup verification failed")
        for source, backup in plans:
            if file_digest(source) != expected or file_digest(backup) != expected:
                raise RuntimeError("Legacy script changed during migration")
            source.unlink()
        if any(source.exists() for source, _ in plans):
            raise RuntimeError("Legacy script remains active")
    return {"copies": len(plans), "retired": len(plans) if apply else 0, "native_installed": native}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--instance", required=True, type=Path)
    parser.add_argument("--apply", action="store_true", help="Remove verified active copies after making backups")
    args = parser.parse_args()
    print("SOL_LEGACY_RETIREMENT", json.dumps(retire(args.instance, apply=args.apply), sort_keys=True))


if __name__ == "__main__":
    main()
