package vice.sol_valheim.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.core.Direction;
import net.minecraft.world.level.GameRules;
import vice.sol_valheim.DietCategory;
import vice.sol_valheim.DietEffects;
import vice.sol_valheim.accessors.DietDataAccessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vice.sol_valheim.DietConfig;
import vice.sol_valheim.ModConfig;
import vice.sol_valheim.SOLValheim;
import vice.sol_valheim.ValheimFoodData;
import vice.sol_valheim.accessors.PlayerEntityMixinDataAccessor;

/** Opt-in disposable loopback fixture. No handlers registered in normal gameplay. */
final class ConnectedServerRegression {
    private static final Logger LOG = LoggerFactory.getLogger("sol_valheim/connected_server");
    private static final boolean RESTART = "true".equals(System.getenv("SOL_CONNECTED_RESTART"));
    private ServerPlayer player;
    private int phase, ticks, initialTimer;
    private long initialSequence, sleepStartDay, sleepStartGame;
    private int sleepStartApple, drinkStartTimer;
    private int hudSlots;
    private ServerPlayer deadPlayer;
    private boolean interruptedUseStarted;

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("SOL_CONNECTED_SERVER: " + message);
    }

    static void register() {
        if (IsolationServerRegression.enabled()) {
            IsolationServerRegression.register();
            return;
        }
        if (!"true".equals(System.getenv("SOL_CONNECTED_SERVER"))) return;
        var probe = new ConnectedServerRegression();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            boolean legacy = FabricLoader.getInstance().isModLoaded("solvalheimtickfix");
            require(legacy == "true".equals(System.getenv("SOL_CONNECTED_LEGACY")), "unexpected legacy tickfix presence");
            LOG.info("SOL_CONNECTED_LEGACY server loaded={}", legacy);
            SOLValheim.Config.common.maxSlots = 2;
            SOLValheim.Config.common.foodDurationMultiplier = RESTART ? 2f : 1.5f;
            SOLValheim.Config.common.eatAgainPercentage = RESTART ? 0.10f : 0.05f;
            SOLValheim.Config.common.reEatMinimumSeconds = 0;
            var rule = new ModConfig.Common.FoodOverride();
            rule.id = "minecraft:apple";
            rule.nutrition = 6;
            SOLValheim.Config.common.foodOverrides.add(rule);
            ModConfig.clearRuntimeCaches();
            require(DietConfig.get("minecraft:apple").points == (RESTART ? 9 : 7), "fixture mapping not loaded");
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            var player = handler.player;
            require(probe.player == null && player.getGameProfile().getName().equals("SOLVisual"), "unexpected player");
            probe.player = player;
            if (RESTART) {
                var stomach = ((PlayerEntityMixinDataAccessor) player).sol_valheim$getFoodData();
                var diet = ((DietDataAccessor) player).sol_valheim$getDietData();
                var apple = stomach.getEatenFood(new ItemStack(Items.APPLE));
                require(apple != null && stomach.DrinkSlot != null
                        && stomach.DrinkSlot.item.is(Items.HONEY_BOTTLE), "both persisted slots restored");
                checkRestoredTimer(apple.ticksLeft, "SOL_SAVED_APPLE");
                checkRestoredTimer(stomach.DrinkSlot.ticksLeft, "SOL_SAVED_DRINK");
                require(diet.getPoints(DietCategory.COMBAT) == 7, "persisted diet points not re-awarded or remapped");
                checkRestoredTimer(diet.getDecayTicks(DietCategory.COMBAT), "SOL_SAVED_DIET");
                require(player.getOffhandItem().is(Items.GLASS_BOTTLE), "persisted inventory bottle");
                probe.phase = 10;
                LOG.info("SOL_CONNECTED_SERVER_CASE restart_loaded");
                return;
            }
            player.setGameMode(GameType.SURVIVAL);
            player.getInventory().clearContent();
            player.getInventory().selected = 0;
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 2));
            probe.initialSequence = ((PlayerEntityMixinDataAccessor) player).sol_valheim$getFoodCompletionSequence();
            LOG.info("SOL_CONNECTED_SERVER_CASE joined");
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (probe.phase == 15 && probe.deadPlayer != null) {
                var replacement = server.getPlayerList().getPlayer(probe.deadPlayer.getUUID());
                if (replacement != null && replacement != probe.deadPlayer)
                    probe.player = replacement;
            }
            probe.tick();
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (handler.player != probe.player) return;
            require(probe.phase == 4, "disconnected before all gameplay cases passed");
            LOG.info("SOL_CONNECTED_SERVER_PASS");
        });
    }

    private static void checkRestoredTimer(int restored, String key) {
        int saved = Integer.parseInt(System.getenv(key));
        // Only the short interval from completion to disconnect can elapse;
        // real offline time and server restart must not advance these timers.
        require(restored > 0 && restored <= saved && saved - restored <= 100,
                key + " persisted timer mismatch: " + restored + " versus " + saved);
    }

    private void verifyAdminCommands(ValheimFoodData stomach) {
        var server = player.getServer();
        var commands = server.getCommands();
        var console = server.createCommandSourceStack();
        String target = player.getScoreboardName();
        var diet = ((DietDataAccessor) player).sol_valheim$getDietData();
        diet.setPoints(DietCategory.COMBAT, 5);
        diet.setDecayTicks(DietCategory.COMBAT, 100);
        vice.sol_valheim.DietSystem.refreshAllEffects(player, diet);
        require(player.hasEffect(DietEffects.primary(DietCategory.COMBAT)), "admin case starts with blessing");
        require(commands.performPrefixedCommand(player.createCommandSourceStack().withPermission(0),
                "solvalheim clearstomach " + target) == 0 && stomach.hasActiveFood(),
                "unprivileged source cannot clear stomach");
        require(commands.performPrefixedCommand(player.createCommandSourceStack().withPermission(0),
                "solvalheim cleardiet " + target) == 0 && diet.hasAny(), "unprivileged source cannot clear diet");
        require(commands.performPrefixedCommand(console, "solvalheim clearstomach") == 0
                && stomach.hasActiveFood(), "console without target cannot silently choose player");
        require(commands.performPrefixedCommand(console, "solvalheim clearstomach " + target) == 1
                && !stomach.hasActiveFood() && diet.hasAny(), "console targeted clear affects only stomach");
        require(commands.performPrefixedCommand(console, "solvalheim cleardiet " + target) == 1
                && !diet.hasAny() && !player.hasEffect(DietEffects.primary(DietCategory.COMBAT)),
                "console targeted diet clear removes blessing");
        require(commands.performPrefixedCommand(console, "solvalheim clearstomach " + target) == 0,
                "repeat clear is idempotent");
        LOG.info("SOL_CONNECTED_SERVER_CASE admin_clear");
        // Reload a mapping from the disposable server config, not the live pack.
        try {
            java.nio.file.Files.writeString(DietConfig.path(),
                    "{\"foods\":[{\"id\":\"minecraft:apple\",\"diet\":\"combat\",\"points\":11}]}");
        } catch (java.io.IOException error) {
            throw new IllegalStateException("fixture diet write failed", error);
        }
        var cached = ModConfig.getFoodConfig(new ItemStack(Items.APPLE));
        SOLValheim.Config.common.maxSlots = 2;
        stomach.MaxItemSlots = 2;
        require(commands.performPrefixedCommand(console, "solvalheim reload") == 1
                && DietConfig.get("minecraft:apple").points == 11
                && ModConfig.getFoodConfig(new ItemStack(Items.APPLE)) != cached,
                "console reload updates mapping and invalidates food cache");
        LOG.info("SOL_CONNECTED_SERVER_CASE admin_reload");
    }

    private void seedHud(ValheimFoodData stomach) {
        SOLValheim.Config.common.maxSlots = hudSlots;
        stomach.clear();
        var foods = new net.minecraft.world.item.Item[]{Items.APPLE, Items.BREAD, Items.CARROT,
                Items.BAKED_POTATO, Items.COOKED_BEEF};
        for (int i = 0; i < hudSlots; i++)
            stomach.eatItem(new ItemStack(foods[i]));
        stomach.eatItem(new ItemStack(Items.HONEY_BOTTLE));
        require(stomach.MaxItemSlots == hudSlots && stomach.ItemEntries.size() == hudSlots
                && stomach.DrinkSlot != null, "seed exact HUD capacity plus drink");
        // All slots are ready to refresh: the opaque green borders provide
        // a distinct per-slot framebuffer witness, independent of terrain.
        for (var entry : stomach.ItemEntries) {
            require(entry.getReEatThresholdTicks() >= 400, "fixture refresh threshold");
            entry.ticksLeft = 400;
        }
        require(stomach.DrinkSlot.getReEatThresholdTicks() >= 400, "fixture drink threshold");
        stomach.DrinkSlot.ticksLeft = 400;
        if (hudSlots == 2) {
            // First rendered slot is the unique shortest eligible replacement.
            stomach.ItemEntries.get(0).ticksLeft = 360;
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COOKED_CHICKEN));
        }
        FoodRulesNetworking.send(player);
        SOLValheim.syncFoodData(player, stomach);
        LOG.info("SOL_CONNECTED_HUD_SEEDED slots={}", hudSlots);
    }

    private void tick() {
        if (player == null || phase == 4) return;
        var accessor = (PlayerEntityMixinDataAccessor) player;
        ValheimFoodData stomach = accessor.sol_valheim$getFoodData();
        var apple = stomach.getEatenFood(new ItemStack(Items.APPLE));
        switch (phase) {
            case 0 -> {
                if (apple == null) return;
                require(player.getMainHandItem().is(Items.APPLE) && player.getMainHandItem().getCount() == 1,
                        "network apple use consumes exactly one item");
                require(accessor.sol_valheim$getFoodCompletionSequence() == initialSequence + 1,
                        "apple completion sequence");
                initialTimer = apple.ticksLeft;
                ticks = 0;
                phase = 1;
                LOG.info("SOL_CONNECTED_SERVER_CASE apple");
            }
            case 1 -> {
                ticks++;
                require(apple != null && apple.ticksLeft == initialTimer - ticks, "one food tick per actual server tick");
                if (ticks < 25) return;
                require(accessor.sol_valheim$getFoodCompletionSequence() == initialSequence + 1
                        && player.getMainHandItem().getCount() == 1, "no duplicate food consume");
                LOG.info("SOL_CONNECTED_SERVER_CASE timer");
                LOG.info("SOL_CONNECTED_SERVER_CASE rules_reject_repeat");
                player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.HONEY_BOTTLE));
                phase = 2;
            }
            case 2 -> {
                if (player.isUsingItem() && player.getUseItem().is(Items.HONEY_BOTTLE)) {
                    interruptedUseStarted = true;
                    return;
                }
                if (!interruptedUseStarted) return;
                require(stomach.DrinkSlot == null && player.getOffhandItem().is(Items.HONEY_BOTTLE),
                        "interrupted drink cannot consume or commit");
                LOG.info("SOL_CONNECTED_SERVER_CASE interrupted");
                phase = 3;
            }
            case 3 -> {
                if (stomach.DrinkSlot == null) return;
                require(stomach.DrinkSlot.item.is(Items.HONEY_BOTTLE)
                        && player.getOffhandItem().is(Items.GLASS_BOTTLE), "completed drink and bottle return");
                require(accessor.sol_valheim$getFoodCompletionSequence() == initialSequence + 2,
                        "one edible drink completion");
                require(apple != null && stomach.ItemEntries.size() == 1, "drink preserves food slot");
                var diet = ((DietDataAccessor) player).sol_valheim$getDietData();
                require(diet.getPoints(DietCategory.COMBAT) == 7, "one apple diet award");
                initialTimer = apple.ticksLeft;
                drinkStartTimer = stomach.DrinkSlot.ticksLeft;
                ticks = 0;
                LOG.info("SOL_CONNECTED_SERVER_CASE honey");
                phase = 18;
            }
            case 18 -> {
                ticks++;
                require(apple != null && stomach.DrinkSlot != null
                        && apple.ticksLeft == initialTimer - ticks
                        && stomach.DrinkSlot.ticksLeft == drinkStartTimer - ticks,
                        "one food and drink tick per actual server tick");
                require(accessor.sol_valheim$getFoodCompletionSequence() == initialSequence + 2,
                        "no repeated drink completion");
                if (ticks < 25) return;
                LOG.info("SOL_CONNECTED_SERVER_CASE paired_timer");
                // Exercise real client/server equipment use across an actual
                // stomach snapshot. Change the timer enough to prove receipt.
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BOW));
                player.getInventory().setItem(8, new ItemStack(Items.ARROW, 16));
                phase = 19;
            }
            case 19 -> {
                if (!player.isUsingItem() || !player.getUseItem().is(Items.BOW)) return;
                require(apple != null && stomach.DrinkSlot != null, "bow case retains active stomach");
                apple.ticksLeft = 8000;
                SOLValheim.syncFoodData(player, stomach);
                LOG.info("SOL_CONNECTED_BOW_SNAPSHOT");
                phase = 20;
            }
            case 20 -> {
                if (player.isUsingItem()) return;
                require(accessor.sol_valheim$getFoodCompletionSequence() == initialSequence + 2,
                        "bow release must not consume food");
                LOG.info("SOL_CONNECTED_SERVER_CASE bow_sync");
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHIELD));
                phase = 21;
            }
            case 21 -> {
                if (!player.isUsingItem() || !player.getUseItem().is(Items.SHIELD)) return;
                require(apple != null && stomach.DrinkSlot != null, "shield case retains active stomach");
                apple.ticksLeft = 7000;
                SOLValheim.syncFoodData(player, stomach);
                LOG.info("SOL_CONNECTED_SHIELD_SNAPSHOT");
                phase = 22;
            }
            case 22 -> {
                if (player.isUsingItem() || player.getInventory().selected != 5) return;
                require(accessor.sol_valheim$getFoodCompletionSequence() == initialSequence + 2
                        && apple != null && stomach.DrinkSlot != null
                        && player.getOffhandItem().is(Items.GLASS_BOTTLE),
                        "equipment use preserves food, drink and container");
                var diet = ((DietDataAccessor) player).sol_valheim$getDietData();
                require(diet.getPoints(DietCategory.COMBAT) == 7, "equipment cannot award diet points");
                LOG.info("SOL_CONNECTED_SERVER_CASE shield_sync");
                LOG.info("SOL_CONNECTED_PERSIST {} {} {}", apple.ticksLeft, stomach.DrinkSlot.ticksLeft,
                        diet.getDecayTicks(DietCategory.COMBAT));
                // A vanilla inventory acknowledgement guarantees the server
                // has completed all assertions before the client disconnects.
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
                phase = 4;
            }
            case 10 -> {
                if (player.getInventory().selected != 1) return;
                require(apple != null && stomach.DrinkSlot != null
                        && player.hasEffect(DietEffects.primary(DietCategory.COMBAT)),
                        "saved diet blessing restored during actual login");
                LOG.info("SOL_CONNECTED_SERVER_CASE restart_blessing");
                // Provide a safe, loaded landing platform above the Nether
                // ceiling. Keep real survival world replacement, without
                // relying on spectator chunk/render behaviour.
                var target = player.getServer().getLevel(Level.NETHER);
                require(target != null, "Nether available");
                for (int x = -1; x <= 1; x++)
                    for (int z = -1; z <= 1; z++)
                        target.setBlockAndUpdate(new BlockPos(x, 140, z), Blocks.OBSIDIAN.defaultBlockState());
                player.teleportTo(target, 0.5, 141, 0.5, 0f, 0f);
                phase = 11;
            }
            case 11 -> {
                require(player.level().dimension().equals(Level.NETHER)
                        && apple != null && stomach.DrinkSlot != null, "dimension change preserves food");
                LOG.info("SOL_CONNECTED_SERVER_CASE dimension");
                phase = 12;
            }
            case 12 -> {
                if (player.getInventory().selected != 2) return;
                var world = player.getServer().overworld();
                world.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, player.getServer());
                for (int x = -3; x <= 3; x++)
                    for (int z = -3; z <= 3; z++)
                        world.setBlockAndUpdate(new BlockPos(x, 140, z), Blocks.OBSIDIAN.defaultBlockState());
                world.setBlockAndUpdate(new BlockPos(0, 141, 0), Blocks.RED_BED.defaultBlockState()
                        .setValue(BedBlock.FACING, Direction.EAST).setValue(BedBlock.PART, BedPart.FOOT));
                world.setBlockAndUpdate(new BlockPos(1, 141, 0), Blocks.RED_BED.defaultBlockState()
                        .setValue(BedBlock.FACING, Direction.EAST).setValue(BedBlock.PART, BedPart.HEAD));
                player.teleportTo(world, 0.5, 141, 1.5, 0f, 0f);
                phase = 13;
            }
            case 13 -> {
                if (player.getInventory().selected != 3) return;
                var world = player.getServer().overworld();
                require(apple != null && stomach.DrinkSlot != null, "return dimension preserves slots");
                // Daytime changes do not update the world's cached sky
                // brightness until a subsequent level tick.
                world.setDayTime(14000);
                ticks = 0;
                phase = 17;
            }
            case 17 -> {
                var world = player.getServer().overworld();
                if (++ticks < 20) return;
                require(world.isNight(), "world must report night before attempting sleep");
                require(apple != null && stomach.DrinkSlot != null, "sleep setup preserves slots");
                var bed = new BlockPos(1, 141, 0);
                require(world.getBlockState(bed).is(Blocks.RED_BED)
                        && world.getBlockState(bed).getValue(BedBlock.PART) == BedPart.HEAD,
                        "sleep fixture bed head present");
                // Deliberate fixture timers: one survives the night, one expires.
                apple.ticksLeft = 14500;
                stomach.DrinkSlot.ticksLeft = 1000;
                sleepStartDay = world.getDayTime();
                sleepStartGame = world.getGameTime();
                sleepStartApple = apple.ticksLeft;
                SOLValheim.syncFoodData(player, stomach);
                var result = player.startSleepInBed(bed);
                require(result.right().isPresent(), "actual bed sleep rejected: " + result.left()
                        + "; day=" + world.getDayTime() + "; player=" + player.position()
                        + "; bed=" + world.getBlockState(bed));
                LOG.info("SOL_CONNECTED_SLEEP_STARTED day={}", sleepStartDay);
                phase = 14;
            }
            case 14 -> {
                var world = player.getServer().overworld();
                if (world.getDayTime() < 24000 || player.isSleeping()) return;
                long elapsed = world.getGameTime() - sleepStartGame;
                long skipped = world.getDayTime() - sleepStartDay - elapsed;
                require(skipped > 8500 && skipped <= 10000, "vanilla night skip occurred");
                require(apple != null && Math.abs(apple.ticksLeft - (sleepStartApple - elapsed - skipped)) <= 2,
                        "food advances by skipped and ordinary ticks exactly once");
                require(stomach.DrinkSlot == null, "drink expires during skipped night");
                LOG.info("SOL_CONNECTED_SERVER_CASE sleep elapsed={} skipped={} apple={}", elapsed, skipped, apple.ticksLeft);
                phase = 16;
            }
            case 16 -> {
                if (player.getInventory().selected != 4) return;
                require(apple != null && stomach.DrinkSlot == null, "sleep state before death");
                require(!player.isDeadOrDying(), "player alive before death");
                require(((DietDataAccessor) player).sol_valheim$getDietData().hasAny()
                        && player.hasEffect(DietEffects.primary(DietCategory.COMBAT)),
                        "death case starts with active diet points and blessing");
                deadPlayer = player;
                phase = 15;
                LOG.info("SOL_CONNECTED_DEATH_TRIGGER health={} position={}", player.getHealth(), player.position());
                player.kill();
                LOG.info("SOL_CONNECTED_DEATH_TRIGGERED dead={} health={}", player.isDeadOrDying(), player.getHealth());
            }
            case 15 -> {
                if (player == deadPlayer) return;
                require(!player.isDeadOrDying() && !stomach.hasActiveFood()
                        && !((DietDataAccessor) player).sol_valheim$getDietData().hasAny(),
                        "real respawn clears food and diet");
                require(!player.hasEffect(DietEffects.primary(DietCategory.COMBAT)), "death removes blessing");
                LOG.info("SOL_CONNECTED_SERVER_CASE death_respawn");
                phase = 23;
            }
            case 23 -> {
                // Do not seed the HUD until the client has observed the
                // authoritative empty respawn snapshot.
                if (player.getInventory().selected != 5) return;
                hudSlots = 2;
                seedHud(stomach);
                phase = 24;
            }
            case 24 -> {
                int acknowledgement = hudSlots == 5 ? 0 : hudSlots + 4;
                if (player.getInventory().selected != acknowledgement) return;
                require(stomach.ItemEntries.size() == hudSlots && stomach.DrinkSlot != null,
                        "HUD case retains server-authored slots");
                LOG.info("SOL_CONNECTED_SERVER_CASE hud_{}", hudSlots);
                if (hudSlots == 5) {
                    verifyAdminCommands(stomach);
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
                    phase = 4;
                } else {
                    hudSlots++;
                    seedHud(stomach);
                }
            }
            default -> throw new IllegalStateException("unknown server phase " + phase);
        }
    }
}
