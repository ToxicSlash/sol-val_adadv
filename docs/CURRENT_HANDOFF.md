# SOL Valheim · dev · functional release

**Stage.** Qualify the full food and diet loop with installed providers; HUD must be correct and readable.

**Accepted.** [Reduced core and handshake](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48486625135) and connected own-meal witness. [Diet isolation](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/48487913082) failed before fixture fixes. [Combined run](https://github.com/ToxicSlash/sol-val_adadv/actions/runs/49725545218) compiled common but failed Fabric fixture compilation (duplicate local name); fixed without changing assertions.

**Next and done when.** With runner available, compile and consolidate affected core assertions (primitive storage, cache reload, effect ownership, diet overlay) and connected isolation/session checks. Verify external effects, reconnect and restart. Then inspect installed rules/providers, profile only decision-relevant costs and qualify HUD. Carry forward matching passes; defer visual polish.

**References.** [Goals](../README.md) · [Milestones and evidence](DEVELOPMENT.md#scope-and-milestone-order)
