# SOL: Valheim ADADV — current handoff

ToxicSlash/sol-val_adadv · dev · 2026-12-05 (Melbourne)
State: active. Goal: reliable Fabric 1.20.1 SOL 1.1.3 food/diet mechanics and ADADV compatibility.
Scope: keep main, live pack/saves, registry IDs, save/config semantics and balance unchanged. Full installed pack is final gate only. Use ModernFix runtime baseline; Java 17 / Gradle 8.4 / Architectury Loom 1.3.349 build, Java 21 / Loader 0.19.3 reduced installed runtime, visual-test for installed dependency access. This is Minecraft SOL, not valheim-natural-creatures.

## Next batch

Run [47495479410](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47495479410), 71fb54b: initial phase, clean initial shutdown, persisted food/drink timers and diet points, restored blessing, changed rules/tooltip on reconnect, and server Nether transfer passed. Client dimension witness missing. Run [47504382803](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47504382803), 3d0e020: compiled, but initial loopback connection disconnected before join; no gameplay witnesses. Native receiver change unproven. Current batch restores previously verified Architectury registration and resolves current client player on game thread with session fencing. Keep end-of-tick transition coalescing and safe landing from 3d0e020. Trace opt-in login/query/wait phases, retry once only for confirmed pre-join disconnect, and bound client phase time. No claim of fixed dimension sync or known cause of pre-join failure. Verify both phases, dimension witnesses and clean exits. Remaining: respawn/death/sleep, same-process reconnect, legacy tickfix, creative/cake/purge, bow/shield sync, invalid payloads and old peers.

## Evidence

Reviewed source and latest tested source before current batch: 3d0e020dea70ead4f9e3e386d3ffd07beba88951 (compile passed, initial login failed); latest fully passing 36ac864. Current batch is the commit containing this handoff; runtime pending.

| Criterion | Observed result | Evidence |
| --- | --- | --- |
| Diet mappings | Passed, 356 bundled; farming and dimension registry witnesses | [data](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47066691721), [farming](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/46820351405), [dimensions](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47059981357); merged Aether owns Deep Aether namespace; [diet details](DIET_EXPANSION.md) |
| Stomach model | Passed 4 markers, 401c00c | [47271211193](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47271211193) |
| Detached player | Passed 8 markers, remap and clean reduced server exit | [47326247049](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47326247049): eat/reject, untracked gate, interrupted milk, milk completion, purge, nested honey exactly one sync request, pre-login diet restore, paired tick/doTick ownership |
| Client overlay and packet bounds | Passed, 10 detached markers and clean shutdown | [47466088259](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47466088259), 61a59fb; mapping isolation, invalid mapping, codec and UTF-8 bounds |
| Connected gameplay | Passed both sides and clean exit | [47468991310](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47468991310): join, apple, five real server ticks, interrupted honey, completion and disconnect |
| Server food rules | Passed connected conflicting-config and disconnect checks | [47489019247](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47489019247), 36ac864 |
| Restart and dimension sync | Partial pass; client dimension witness missing | [47495479410](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47495479410): restart_loaded, restart_blessing, restart_sync and server dimension; client timeout. [47504382803](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47504382803) failed before joining; current push restores registration and adds bounded pre-join retry; respawn not exercised |
| Pre-pack and installed pack gate | Not yet ready | Deferred until reduced integration, save lifecycle and performance milestones |

## Decisions and remaining work

- Preserve core food sync client-thread decode, tracked gate, snapshot server slots, nested eat completion sequence and pre-login restore. Prior fixture failure history: [previous handoff](https://github.com/ToxicSlash/sol-val_adadv/blob/5bd2412d94a944394c662a0dd7d332852dec3ee9/docs/CURRENT_HANDOFF.md).
- Food/diet correctness: utility drinks/placeable/custom meals and actual KubeJS availability; deterministic slot reduction, malformed/duplicate NBT, legacy migration, overflow, reload/cache invalidation and stack-dependent foods. Verify effects/owned modifier cleanup, starvation damage type, max-health ownership vs CMobs/L2/equipment and speed buff semantics without silent rebalance. Check legacy scoreboard/KubeJS overlap, admin console targeting/reload, dependency metadata and handshake limits; retain warn-only mod-list policy.
- Milestone: two-player visual HUD, 2–5 slots plus drink, GUI scales/F5/inventory/overlays, save/restart, stress, performance and lazy-loading audit with matched ModernFix workloads (MSPT, allocation, packets, frame times, first use/reload). Final disposable pack: actual pinned dependencies/config/KubeJS/overlays, one SOL implementation, tickfix and legacy script compatibility, no live writes or main merge.
- Standards: [runner](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/DEVHUB_RUNNER_STANDARD.md), [performance](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/ADADV_PERFORMANCE_STANDARD.md), [troubleshooting](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/DEVHUB_TROUBLESHOOTING.md), [handoff guide](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/HANDOFF_STANDARD.md).
