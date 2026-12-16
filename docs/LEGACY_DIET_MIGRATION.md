# Replace legacy KubeJS diet with native SOL

The new ADADV SOL fork owns food consumption, diet awards, timers, blessings,
purge/death and administrative commands. The existing diet script must not run
alongside it. Do not remove KubeJS itself or unrelated scripts.

## Deployment order

1. Stop the client and dedicated server. Back up the pack and world as usual.
2. Replace the old SOL jar (and remove the obsolete tickfix if installed) with
   the qualified replacement on every participating instance/server; ensure
   the AutoModpack distribution also contains the replacement.
3. From this repository, preview the scoped migration with Python 3:
   
   ~~~powershell
   python tools/retire_legacy_diet.py --instance "C:\path\to\adadv-2.0"
   ~~~

   After confirming the reported copies and native installation, run:

   ~~~powershell
   python tools/retire_legacy_diet.py --instance "C:\path\to\adadv-2.0" --apply
   ~~~

   Repeat for the server's instance/distribution root when applicable. The
   migration checks the exact verified legacy hash and removes only
   kubejs/server_scripts/food_buffs.js from the instance and known AutoModpack
   overlays, after backing each copy up to .sol-valheim-migration/legacy-diet
   (outside KubeJS; original relative path, with .js.bak suffix). A changed
   script or mismatched backup blocks the whole preflight; review it manually.
   The tool requires the native SOL jar before applying and rejects conflicting
   older copies. It does not install jars or launch Minecraft.

4. Ensure the server-side AutoModpack source/manifest excludes the script;
   otherwise a subsequent sync could restore it. Repeat the dry run after
   syncing (expected copies=0). Start the server and clients on matching jars.

Existing worlds may retain legacy scoreboard objectives; the native mod can
mirror those only if present and configured. Do not import or reset old score
values during the migration. The native state is authoritative. A fresh world
needs no JavaScript-created objectives.

For rollback, stop Minecraft and restore the matching original SOL jar,
then move the backed-up .js.bak files back to their original relative
kubejs/server_scripts/food_buffs.js locations. Do not restore them while native
SOL is active. Never delete the backup as part of an automated migration.

No live pack file is modified by CI. Disposable runtime verification stages
the identified old script copies and retires them before launch.
