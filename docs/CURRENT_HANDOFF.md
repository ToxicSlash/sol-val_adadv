# SOL: Valheim ADADV — current handoff

ToxicSlash/sol-val_adadv · dev · 2026-12-09 (Melbourne)
State: active. Goal: reliable Fabric 1.20.1 SOL 1.1.3 food/diet mechanics and ADADV compatibility.
Scope: keep main, live pack/saves, registry IDs, save/config semantics and balance unchanged. Full installed pack is final gate only. Use ModernFix runtime baseline; Java 17 / Gradle 8.4 / Architectury Loom 1.3.349 build, Java 21 / Loader 0.19.3 reduced installed runtime, visual-test for installed dependency access. This is Minecraft SOL, not valheim-natural-creatures.

## Next batch

Run [48215992274](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48215992274), 000e997: initial phase, paired timer ownership, restart, blessing, dimension transfer, actual sleep and client sleep_sync passed again. Server death trigger completed (health 0). Full crash header identifies ConnectedClientRegression.tick line 233: unknown phase; phase 14 fell into switch default while waiting for death packet. Current fixture fixes that state transition by returning while alive, keeps DeathScreen witness and waits five valid post-respawn ticks before disconnecting. Server now explicitly verifies active diet and blessing before killing the player, so cleanup is non-vacuous. Legacy comparison independently failed before staging: Missing installed Fabric dependency solvalheimtickfix. No installed legacy provider found by inventory; do not repeat identical missing-provider check or claim legacy compatibility passed. Keep opt-in connected-legacy workflow for when a pinned provider is available; bundled standalone source is not evidence of an installed JAR. No production changes or live writes. Verify baseline death/respawn, then advance consumption cases and HUD. Remaining creative/cake/purge, bow/shield sync, same-process reconnect, invalid payloads and old peers.

## Evidence

Reviewed source and latest tested source before current batch: 000e9977b7d98bcbc12f057dd8682384c8a026bb (fixture failure, legacy provider absent); latest fully passing 108797b. Current regression state correction is the commit containing this handoff; runtime pending.

| Criterion | Observed result | Evidence |
| --- | --- | --- |
| Diet mappings | Passed, 356 bundled; farming and dimension registry witnesses | [data](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47066691721), [farming](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/46820351405), [dimensions](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47059981357); merged Aether owns Deep Aether namespace; [diet details](DIET_EXPANSION.md) |
| Stomach model | Passed 4 markers, 401c00c | [47271211193](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47271211193) |
| Detached player | Passed 8 markers, remap and clean reduced server exit | [47326247049](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47326247049): eat/reject, untracked gate, interrupted milk, milk completion, purge, nested honey exactly one sync request, pre-login diet restore, paired tick/doTick ownership |
| Client overlay and packet bounds | Passed, 10 detached markers and clean shutdown | [47466088259](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47466088259), 61a59fb; mapping isolation, invalid mapping, codec and UTF-8 bounds |
| Connected gameplay | Passed both sides and clean exit | [47468991310](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47468991310): join, apple, five real server ticks, interrupted honey, completion and disconnect |
| Server food rules | Passed connected conflicting-config and disconnect checks | [47489019247](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47489019247), 36ac864 |
| Restart and dimension sync | Passed both connected phases | [47601921610](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47601921610), 108797b |
| Sleep and death/respawn | Sleep passed twice; death triggered; harness phase bug identified | [48215992274](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48215992274): unknown phase in client test, not production; correction pending verification |
| Legacy tickfix | Installed provider absent; comparison blocked | [48215992274](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48215992274): missing installed Fabric dependency solvalheimtickfix; baseline passed paired timers; verify pinned legacy provider only if needed |
| Pre-pack and installed pack gate | Not yet ready | Deferred until reduced integration, save lifecycle and performance milestones |

## Decisions and remaining work

- Preserve core food sync client-thread decode, tracked gate, snapshot server slots, nested eat completion sequence and pre-login restore. Prior fixture failure history: [previous handoff](https://github.com/ToxicSlash/sol-val_adadv/blob/5bd2412d94a944394c662a0dd7d332852dec3ee9/docs/CURRENT_HANDOFF.md).
- Food/diet correctness: utility drinks/placeable/custom meals and actual KubeJS availability; deterministic slot reduction, malformed/duplicate NBT, legacy migration, overflow, reload/cache invalidation and stack-dependent foods. Verify effects/owned modifier cleanup, starvation damage type, max-health ownership vs CMobs/L2/equipment and speed buff semantics without silent rebalance. Check legacy scoreboard/KubeJS overlap, admin console targeting/reload, dependency metadata and handshake limits; retain warn-only mod-list policy.
- Milestone: two-player visual HUD, 2–5 slots plus drink, GUI scales/F5/inventory/overlays, save/restart, stress, performance and lazy-loading audit with matched ModernFix workloads (MSPT, allocation, packets, frame times, first use/reload). Final disposable pack: actual pinned dependencies/config/KubeJS/overlays, one SOL implementation, tickfix and legacy script compatibility, no live writes or main merge.
- Standards: [runner](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/DEVHUB_RUNNER_STANDARD.md), [performance](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/ADADV_PERFORMANCE_STANDARD.md), [troubleshooting](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/DEVHUB_TROUBLESHOOTING.md), [handoff guide](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/HANDOFF_STANDARD.md).
