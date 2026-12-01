"""Read-only candidate inventory. Language/model/tag evidence is NOT proof of edibility."""
import hashlib
import json
import os
import re
import zipfile
from pathlib import Path
from collections import defaultdict

ROOT = Path(__file__).resolve().parents[1]
DEFAULTS = ROOT / "common/src/main/resources/sol_valheim/default_diets.json"
SCOPE = set("farmersdelight bountifulfares farm_and_charm brewinandchewin culturaldelights bakery candlelight vinery mynethersdelight aether deep_aether phantasm eldritch_end repurposed-end repurposed_end netherexp adadv_nether betternether betterend galosphere".split())
FOOD_TAG = re.compile(r"food|edible|meal|snack|fruit|vegetable|crop|meat|fish|drink|bread|cheese|cooked|mushroom|soup|grain", re.I)

def candidates():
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

def emit(kind, data):
    print(kind, json.dumps(data, ensure_ascii=True, sort_keys=True), flush=True)

def main():
    instance = next((p for p in candidates() if (p / "mods").is_dir()), None)
    if instance is None:
        raise SystemExit("SOL_DIET_AUDIT BLOCKED: set ADADV_INSTANCE_PATH to the instance root")
    folders = [instance / "mods"] + [p for p in instance.iterdir() if p.is_dir() and "automodpack" in p.name.lower()]
    jars = sorted({p for folder in folders for p in folder.rglob("*.jar")})
    defaults = {x["id"]: x for x in json.loads(DEFAULTS.read_text(encoding="utf-8"))["foods"]}
    evidence = defaultdict(set)
    labels = defaultdict(set)
    found = defaultdict(set)
    errors = []
    for path in jars:
        try:
            with zipfile.ZipFile(path) as z:
                names = set(z.namelist())
                if "fabric.mod.json" not in names:
                    continue
                meta = json.loads(z.read("fabric.mod.json"))
                mid = meta.get("id")
                if mid not in SCOPE:
                    continue
                digest = hashlib.sha256(path.read_bytes()).hexdigest()
                if digest in found[mid]:
                    continue
                found[mid].add(digest)
                emit("SOL_PROVIDER", {"id":mid,"version":meta.get("version"),"jar":path.name,"sha256":digest})
                for n in sorted(names):
                    m = re.fullmatch(r"assets/([^/]+)/lang/en_us.json", n)
                    if m:
                        ns = m.group(1)
                        for key, label in json.loads(z.read(n)).items():
                            k = re.fullmatch(r"(item|block)\.([^.]+)\.([a-z0-9_./-]+)", key)
                            if not k or k.group(2) != ns:
                                continue
                            id = ns + ":" + k.group(3)
                            labels[id].add(str(label))
                            evidence[id].add(k.group(1) + "_translation")
                    m = re.fullmatch(r"assets/([^/]+)/models/item/(.+)\.json", n)
                    if m:
                        evidence[m.group(1)+":"+m.group(2)].add("item_model")
                    if "/tags/items/" in n and n.endswith(".json") and FOOD_TAG.search(n.split("/tags/items/",1)[1]):
                        try:
                            tag = json.loads(z.read(n))
                            for entry in tag.get("values", []):
                                id = entry if isinstance(entry,str) else entry.get("id","") if isinstance(entry,dict) else ""
                                if isinstance(id,str) and re.fullmatch(r"[a-z0-9_.-]+:[a-z0-9_./-]+",id):
                                    evidence[id].add("tag:"+n)
                        except (ValueError, TypeError, AttributeError) as exc:
                            errors.append({"jar":path.name,"resource":n,"error":str(exc)})
        except (OSError, ValueError, zipfile.BadZipFile) as exc:
            errors.append({"jar":path.name,"error":str(exc)})
    for id, signals in sorted(evidence.items()):
        if id.split(":",1)[0] not in SCOPE:
            continue
        emit("SOL_ITEM_CANDIDATE", {"id":id,"names":sorted(labels[id]),"evidence":sorted(signals),"mapped":defaults.get(id)})
    for id, mapping in sorted(defaults.items()):
        ns = id.split(":",1)[0]
        if ns in found and id not in evidence:
            emit("SOL_MAPPING_NEEDS_REGISTRY_CHECK", mapping)
    for error in errors:
        emit("SOL_AUDIT_WARNING", error)
    emit("SOL_AUDIT_SUMMARY", {"scoped_providers":sorted(found),"scope_not_found":sorted(SCOPE-set(found)),"multiple_distinct_jars":sorted(k for k,v in found.items() if len(v)>1),"candidate_count":sum(id.split(":",1)[0] in SCOPE for id in evidence),"errors":len(errors)})
    if not found:
        raise SystemExit("No target providers found; inventory incomplete")

if __name__ == "__main__":
    main()
