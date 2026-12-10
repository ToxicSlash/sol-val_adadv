# SOL Valheim · dev · active
- Goal — stable Fabric 1.20.1 SOL food/diet; preserve saves, IDs and balance. No live pack/main changes.
- Now — console-targeted clear/reload + shared reload owner; connected command and client-sync witnesses added. Verify via `diet-runtime.yml`, suite `connected` (auto push).
- Evidence — [64faa8c / 48245525120](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48245525120): lifecycle + 18 HUD pixels checks pass. [3e20e2d / 48228936008](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48228936008): 22 core pass. New command batch untested.
- Next — two-client isolation/reconnect, HUD overlays/reload; then compatibility and measured performance; disposable pack last.
- While queued — audit effects/health, cache and handshake paths. Blocked: legacy tickfix absent; require exact installed pin.
- References — [checkpoint & roadmap](DEVELOPMENT.md) · [runner](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/DEVHUB_RUNNER_STANDARD.md) · [performance](https://github.com/ToxicSlash/adadv-cozy-addons/blob/main/docs/ADADV_PERFORMANCE_STANDARD.md).
