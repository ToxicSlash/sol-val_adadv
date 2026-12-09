# SOL: Valheim ADADV — current handoff

ToxicSlash/sol-val_adadv · dev · 2026-12-09 (Melbourne)
State: active. Goal: reliable Fabric 1.20.1 SOL 1.1.3 food/diet mechanics and ADADV compatibility.
Scope: keep main, live pack/saves, registry IDs, save/config semantics and balance unchanged. Full installed pack is final gate only. Use ModernFix runtime baseline; Java 17 / Gradle 8.4 / Architectury Loom 1.3.349 build, Java 21 / Loader 0.19.3 reduced installed runtime, visual-test for installed dependency access. This is Minecraft SOL, not valheim-natural-creatures.

## Next batch

Run [47712934901](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47712934901), 989d2c7: baseline initial phase and 25 consecutive paired food/drink ticks passed; clean initial shutdown, restart, blessing restoration, Nether and Overworld transitions, actual sleep, 9,880 skipped and 101 ordinary ticks (apple 4,519 remaining), drink expiry and client sleep_sync passed. Client crashed afterward; original report header omitted by tail-only diagnostics, so exact cause unknown. Death/respawn witness not reached. Current batch retains death trigger/observation/request markers, waits for real vanilla DeathScreen then uses normal respawn sequence, captures crash-report exception headers before cleanup, and adds connected-all workflow selection for baseline and independent installed legacy tickfix comparison using a single remapped build. Legacy comparison proceeds even if baseline death fails, unless cancelled or launcher setup failed; it checks initial gameplay only. No production changes, no live writes or automatic tickfix removal. Remaining creative/cake/purge, bow/shield sync, same-process reconnect, invalid payloads and old peers.

## Evidence

Reviewed source and latest tested source before current batch: 989d2c7e8fb98e56ed48e1172e7e4550322bfef7 (partial pass, death client crash); latest fully passing 108797b. Current diagnostic/comparison batch is the commit containing this handoff; runtime pending.

| Criterion | Observed result | Evidence |
| --- | --- | --- |
| Diet mappings | Passed, 356 bundled; farming and dimension registry witnesses | [data](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47066691721), [farming](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/46820351405), [dimensions](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47059981357); merged Aether owns Deep Aether namespace; [diet details](DIET_EXPANSION.md) |
| Stomach model | Passed 4 markers, 401c00c | [47271211193](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47271211193) |
| Detached player | Passed 8 markers, remap and clean reduced server exit | [47326247049](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47326247049): eat/reject, untracked gate, interrupted milk, milk completion, purge, nested honey exactly one sync request, pre-login diet restore, paired tick/doTick ownership |
| Client overlay and packet bounds | Passed, 10 detached markers and clean shutdown | [47466088259](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47466088259), 61a59fb; mapping isolation, invalid mapping, codec and UTF-8 bounds |
| Connected gameplay | Passed both sides and clean exit | [47468991310](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47468991310): join, apple, five real server ticks, interrupted honey, completion and disconnect |
| Server food rules | Passed connected conflicting-config and disconnect checks | [47489019247](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47489019247), 36ac864 |
| Restart and dimension sync | Passed both connected phases | [47601921610](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47601921610), 108797b |
| Sleep and death/respawn | Sleep passed; client crashed afterward | [47712934901](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/47712934901): exact overnight and ordinary ticks, expiry and client sleep sync; death/respawn unverified |
| Legacy tickfix | Matched baseline initial phase passed; installed-provider comparison pending | Current connected-all job runs both against same remapped SOL; legacy compares paired food/drink timer ownership and clean shutdown |
| Pre-pack and installed pack gate | Not yet ready | Deferred until reduced integration, save lifecycle and performance milestones |

## Decisions and remaining work

- Preserve core food sync client-thread decode, tracked gate, snapshot server slots, nested eat completion sequence and pre-login restore. Prior fixture failure history: [previous handoff](https://github.com/ToxicSlash/sol-val_adadv/blob/5bd2412d94a944394c662a0dd7d332852dec3ee9/docs/CURRENT_HANDOFF.md).
- Food/diet correctness: utility drinks/placeable/custom meals and actual KubeJS availability; deterministic slot reduction, malformed/duplicate NBT, legacy migration, overflow, reload/cache invalidation and stack-dependent foods. Verify effects/owned modifier cleanup, starvation damage type, max-health ownership vs CMobs/L2/equipment and speed buff semantics without silent rebalance. Check legacy scoreboard/KubeJS overlap, admin console targeting/reload, dependency metadata and handshake limits; retain warn-only mod-list policy.
- Milestone: two-player visual HUD, 2–5 slots plus drink, GUI scales/F5/inventory/overlays, save/restart, stress, performance and lazy-loading audit with matched ModernFix workloads (MSPT, allocation, packets, frame times, first use/reload). Final disposable pack: actual pinned dependencies/config/KubeJS/overlays, one SOL implementation, tickfix and legacy script compatibility, no live writes or main merge.
- Standards: [runner](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/DEVHUB_RUNNER_STANDARD.md), [performance](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/ADADV_PERFORMANCE_STANDARD.md), [troubleshooting](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/DEVHUB_TROUBLESHOOTING.md), [handoff guide](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/HANDOFF_STANDARD.md).
