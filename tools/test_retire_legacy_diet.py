import hashlib
import json
from pathlib import Path
import tempfile
import unittest
import zipfile

from retire_legacy_diet import BACKUP, MARKERS, SCRIPT, retire


class RetirementTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        (self.root / "mods").mkdir()
        self.overlay = self.root / "automodpack" / "profiles" / "test"
        self.data = b"// synthetic regression fixture, not an installed script\n"
        self.digest = hashlib.sha256(self.data).hexdigest()
        for root in (self.root, self.overlay):
            source = root / SCRIPT
            source.parent.mkdir(parents=True)
            source.write_bytes(self.data)
        self.jar(self.root, True)

    def jar(self, root, native):
        (root / "mods").mkdir(exist_ok=True)
        with zipfile.ZipFile(root / "mods/sol.jar", "w") as jar:
            jar.writestr("fabric.mod.json", json.dumps({"id": "sol_valheim"}))
            for name in MARKERS if native else ():
                jar.writestr(name, b"fixture")

    def apply(self, enabled=True):
        return retire(self.root, apply=enabled, expected=self.digest)

    def active(self):
        return [(root / SCRIPT).exists() for root in (self.root, self.overlay)]

    def test_dry_run_and_retire_both_copies_idempotently(self):
        unrelated = self.root / SCRIPT.parent / "other.js"
        unrelated.write_bytes(b"preserve")
        self.assertEqual(self.apply(False), {"copies": 2, "retired": 0, "native_installed": True})
        self.assertEqual(self.active(), [True, True])
        self.assertEqual(self.apply()["retired"], 2)
        self.assertEqual(self.active(), [False, False])
        for root in (self.root, self.overlay):
            backup = self.root / BACKUP / (root / SCRIPT).relative_to(self.root).with_suffix(".js.bak")
            self.assertEqual(backup.read_bytes(), self.data)
        self.assertEqual(unrelated.read_bytes(), b"preserve")
        self.assertEqual(self.apply()["retired"], 0)

    def test_unknown_script_stops_entire_migration(self):
        (self.overlay / SCRIPT).write_bytes(b"changed locally")
        with self.assertRaisesRegex(RuntimeError, "fingerprint"):
            self.apply()
        self.assertEqual(self.active(), [True, True])
        self.assertFalse((self.root / BACKUP).exists())

    def test_old_native_jar_blocks_removal(self):
        self.jar(self.overlay, False)
        self.assertFalse(self.apply(False)["native_installed"])
        with self.assertRaisesRegex(RuntimeError, "native SOL"):
            self.apply()
        self.assertEqual(self.active(), [True, True])

    def test_old_base_jar_blocks_removal(self):
        self.jar(self.root, False)
        with self.assertRaisesRegex(RuntimeError, "native SOL"):
            self.apply()
        self.assertEqual(self.active(), [True, True])

    def test_conflicting_backup_preserves_active_scripts(self):
        backup = self.root / BACKUP / SCRIPT.with_suffix(".js.bak")
        backup.parent.mkdir(parents=True)
        backup.write_bytes(b"unrelated backup")
        with self.assertRaisesRegex(RuntimeError, "Conflicting backup"):
            self.apply()
        self.assertEqual(self.active(), [True, True])

    def test_repeat_after_interrupted_backup(self):
        backup = self.root / BACKUP / SCRIPT.with_suffix(".js.bak")
        backup.parent.mkdir(parents=True)
        backup.write_bytes(self.data)
        self.assertEqual(self.apply()["retired"], 2)
        self.assertEqual(self.active(), [False, False])


if __name__ == "__main__":
    unittest.main()
