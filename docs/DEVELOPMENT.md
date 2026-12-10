# SOL Valheim ADADV — development record

## Scope and milestone order
Priority: a stable release ready for target modpack use; defer optional polish and redundant checks. Fabric 1.20.1, SOL 1.1.3, dev. Preserve IDs, saves, balance; no live pack/main changes. Build Java 17 / Gradle 8.4 / Loom 1.3.349; reduced runtime Java 21 / Loader 0.19.3 / ModernFix 5.25.2. Exact disposable provider closure; [runner](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/DEVHUB_RUNNER_STANDARD.md), [performance](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/ADADV_PERFORMANCE_STANDARD.md), [troubleshooting](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/DEVHUB_TROUBLESHOOTING.md).
1. Finish multiplayer isolation and remaining credible login/session risks. Carry forward passed gameplay/HUD foundation evidence.
2. Resolve actual pack compatibility and ownership: stack-dependent food, utility drinks, custom/placeable meals, attributes/effects, legacy script overlap. Review only credible remaining risks; avoid repeating stable features.
3. At reduced pre-pack milestone, audit repeated work, startup/reload and sync, measure affected player-facing costs with matched ModernFix inputs; targeted stress for credible risks.
4. Disposable installed-pack gate: actual config/KubeJS/overlay/provider pins, one SOL implementation, gameplay/save lifecycle and relevant performance. No main merge or live writes.

## Feature history

### Diet mapping and blessings
Owner: `common/.../DietConfig.java`, `DietSystem.java`, `DietData.java`, `docs/DIET_EXPANSION.md`. Implemented 356 bundled mappings; preserve assignments/points. Verified [data 47066691721](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47066691721), [farming 46820351405](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/46820351405), [dimensions 47059981357](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47059981357); merged Aether owns Deep Aether namespace. Blessing restore/purge/death accepted in connected fixture. Remaining: optional attribute provider ownership, legacy scoreboard/KubeJS interaction and actual installed utility/custom food mapping.

### Stomach, consumption and save lifecycle
Owner: `common/.../ValheimFoodData.java`, `ConsumptionSystem.java`, `mixin/PlayerEntityMixin.java`, `CakeBlockMixin.java`, `ServerPlayerMixin.java`. Implemented and accepted [3e20e2d / 48228936008](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48228936008), 22 core cases: malformed/duplicate NBT, migration, longest valid meal retention on capacity reduction, food/drink expiry, eligible refresh, creative, cake, purge, offhand honey/milk/container, numeric bounds. [64faa8c / 48245525120](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48245525120) accepts paired tick ownership, actual sleep, dimensions, restart/death/respawn, equipment use through sync. Remaining: modded stack-dependent food and health/effect ownership against actual CMOBS/L2/equipment; preserve speed/starvation semantics unless a confirmed bug or explicit balance decision.

### Server food rules and client session
Owner: `common/.../ClientFoodRules.java`, `ModConfig.java`, `FoodSync.java`, `DietSync.java`, Fabric networking and `DietFabricHooks.java`. Implemented server snapshots, remote/local cache isolation, strict numeric decode, session generations, end-tick transition snapshots, join/disconnect cleanup. Accepted core 3e20e2d and connected 64faa8c above (conflicting config and reconnect in new JVM). Current batch: separate opt-in `IsolationServerRegression` / `IsolationClientRegression` and `connected-isolation` suite, two actual clients use apple/bread, distinct points, target A clear and B retention on server and both clients, clean exits. Implemented, unverified; requires 14 GiB available, independent Gradle/run dirs. Same-JVM reconnect remains not verified; prior generation and reconnect coverage reused unless a credible gap is found.

### HUD
Owner: `common/.../FoodHUD.java`, `fabric/.../ConnectedClientRegression.java`. Accepted [64faa8c / 48245525120](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48245525120): 18 pixel witnesses, 2–5 meals plus drink, mixed GUI scales/icons/alignments, third-person; [four PNGs](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48245525120/artifacts/16255134440). No subjective frame inspection yet. Remaining: inspect frames; inventory/hide/overlay/reload only where credible pack rendering risk; no repeated layout matrix.

### Admin clear and reload
Owner: `fabric/.../DietFabricHooks.java`. Implemented console explicit-target clear, permission preservation, shared command/datapack reload owner. Accepted [823b133 / 48445888701](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48445888701): console commands clear the intended state, unauthorized sources rejected, no implicit console target, idempotent clear, mapping/cache and actual client resync. Keep command/normal datapack lifecycle behavior; no repeat absent change.

### Login compatibility handshake
Owner: `fabric/src/main/java/vice/sol_valheim/fabric/MultiplayerCompatGuard.java`. Existing protocol 2 and warn-only mod-list mismatch policy retained; unsupported handshake and incompatible versions still rejected by server. Current batch validates query framing, rejects duplicate IDs, blank/control fields, trailing response data; existing count/string bounds remain. Accepted [6f2d69b / 48486625135](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48486625135), core `handshake_codec` (valid map, duplicate, trailing, count, truncation, control, old query, valid query). Next verify normal login as part of distinct two-client milestone; no rerun of full HUD/lifecycle solely for a codec edit.

### Legacy tickfix
[48215992274](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48215992274): installed `solvalheimtickfix` absent. Baseline paired timer owner accepted. Opt-in legacy suite requires exact installed pin; don't repeat missing-provider check or remove mod automatically.

### Performance and pre-pack
Not measured yet. Audit owners above before profiling: per-tick food config resolution, effect refresh, attribute/scoreboard work, HUD allocations, packet frequency, caches/reload. Measure only affected costs and actual representative workload; no claims without matched evidence. Remaining compatibility risks block full-pack readiness. [Historical checkpoint](https://github.com/ToxicSlash/sol-val_adadv/blob/823b133d38cff835b4b9122a1815f61ddc26739a/docs/DEVELOPMENT.md) · [older evidence](https://github.com/ToxicSlash/sol-val_adadv/blob/64faa8c88f94afd77848823eb7ce9c6c33178b83/docs/CURRENT_HANDOFF.md).
