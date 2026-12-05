# SOL: Valheim ADADV — current handoff

ToxicSlash/sol-val_adadv · dev · 2026-12-05 (Melbourne)
State: active. Goal: reliable Fabric 1.20.1 SOL 1.1.3 food/diet mechanics and ADADV compatibility.
Scope: keep main, live pack/saves, registry IDs, save/config semantics and balance unchanged. Full installed pack is final gate only. Use ModernFix runtime baseline; Java 17 / Gradle 8.4 / Architectury Loom 1.3.349 build, Java 21 / Loader 0.19.3 reduced installed runtime, visual-test for installed dependency access. This is Minecraft SOL, not valheim-natural-creatures.

## Next batch

Connected suite passed on afe8f2e, run 47468991310. Current batch adds a versioned optional server food-rules channel, client-only isolated balance snapshot/cache (duration, thresholds, health, slots, namespace and item overrides), explicit side selection and disconnect invalidation; local HUD settings remain unchanged. Verify connected fixture with deliberately conflicting local and server food settings, actual repeat rejection and rule reset. No production balance changes or full pack. Remaining: creative/cake/purge, bow/shield sync, reconnect, sleep/dimension/death, legacy tickfix, invalid rule payload and old-peer coverage. Inspect the new connected run before declaring the rules gate complete.

## Evidence

Reviewed source and latest tested source before current batch: afe8f2ed912711891d6b2b564cff5f36e87e4766. Current rule-sync batch is the commit containing this handoff; runtime pending.

| Criterion | Observed result | Evidence |
| --- | --- | --- |
| Diet mappings | Passed, 356 bundled; farming and dimension registry witnesses | [data](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47066691721), [farming](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/46820351405), [dimensions](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47059981357); merged Aether owns Deep Aether namespace; [diet details](DIET_EXPANSION.md) |
| Stomach model | Passed 4 markers, 401c00c | [47271211193](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47271211193) |
| Detached player | Passed 8 markers, remap and clean reduced server exit | [47326247049](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47326247049): eat/reject, untracked gate, interrupted milk, milk completion, purge, nested honey exactly one sync request, pre-login diet restore, paired tick/doTick ownership |
| Client overlay and packet bounds | Passed, 10 detached markers and clean shutdown | [47466088259](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47466088259), 61a59fb; mapping isolation, invalid mapping, codec and UTF-8 bounds |
| Connected gameplay | Passed both sides and clean exit | [47468991310](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47468991310): join, apple, five real server ticks, interrupted honey, completion and disconnect |
| Server food rules | Implemented; connected conflicting-config test pending | Current push; reconnect, invalid payloads, old peers and other lifecycle gates remain |
| Pre-pack and installed pack gate | Not yet ready | Deferred until reduced integration, save lifecycle and performance milestones |

## Decisions and remaining work

- Preserve core food sync client-thread decode, tracked gate, snapshot server slots, nested eat completion sequence and pre-login restore. Prior fixture failure history: [previous handoff](https://github.com/ToxicSlash/sol-val_adadv/blob/5bd2412d94a944394c662a0dd7d332852dec3ee9/docs/CURRENT_HANDOFF.md).
- Food/diet correctness: utility drinks/placeable/custom meals and actual KubeJS availability; deterministic slot reduction, malformed/duplicate NBT, legacy migration, overflow, reload/cache invalidation and stack-dependent foods. Verify effects/owned modifier cleanup, starvation damage type, max-health ownership vs CMobs/L2/equipment and speed buff semantics without silent rebalance. Check legacy scoreboard/KubeJS overlap, admin console targeting/reload, dependency metadata and handshake limits; retain warn-only mod-list policy.
- Milestone: two-player visual HUD, 2–5 slots plus drink, GUI scales/F5/inventory/overlays, save/restart, stress, performance and lazy-loading audit with matched ModernFix workloads (MSPT, allocation, packets, frame times, first use/reload). Final disposable pack: actual pinned dependencies/config/KubeJS/overlays, one SOL implementation, tickfix and legacy script compatibility, no live writes or main merge.
- Standards: [runner](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/DEVHUB_RUNNER_STANDARD.md), [performance](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/ADADV_PERFORMANCE_STANDARD.md), [troubleshooting](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/DEVHUB_TROUBLESHOOTING.md), [handoff guide](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/HANDOFF_STANDARD.md).
