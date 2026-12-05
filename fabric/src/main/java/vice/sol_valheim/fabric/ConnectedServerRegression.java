package vice.sol_valheim.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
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
    private ServerPlayer player;
    private int phase, ticks, initialTimer;
    private long initialSequence;
    private boolean interruptedUseStarted;

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("SOL_CONNECTED_SERVER: " + message);
    }

    static void register() {
        if (!"true".equals(System.getenv("SOL_CONNECTED_SERVER"))) return;
        var probe = new ConnectedServerRegression();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            SOLValheim.Config.common.maxSlots = 2;
            SOLValheim.Config.common.foodDurationMultiplier = 1.5f;
            SOLValheim.Config.common.eatAgainPercentage = 0.05f;
            SOLValheim.Config.common.reEatMinimumSeconds = 0;
            var rule = new ModConfig.Common.FoodOverride();
            rule.id = "minecraft:apple";
            rule.nutrition = 6;
            SOLValheim.Config.common.foodOverrides.add(rule);
            ModConfig.clearRuntimeCaches();
            require(DietConfig.get("minecraft:apple").points == 7, "fixture mapping not loaded");
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            var player = handler.player;
            require(probe.player == null && player.getGameProfile().getName().equals("SOLVisual"), "unexpected player");
            probe.player = player;
            player.setGameMode(GameType.SURVIVAL);
            player.getInventory().clearContent();
            player.getInventory().selected = 0;
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 2));
            probe.initialSequence = ((PlayerEntityMixinDataAccessor) player).sol_valheim$getFoodCompletionSequence();
            LOG.info("SOL_CONNECTED_SERVER_CASE joined");
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> probe.tick());
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (handler.player != probe.player) return;
            require(probe.phase == 4, "disconnected before all gameplay cases passed");
            LOG.info("SOL_CONNECTED_SERVER_PASS");
        });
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
                LOG.info("SOL_CONNECTED_SERVER_CASE honey");
                phase = 4;
            }
            default -> throw new IllegalStateException("unknown phase");
        }
    }
}
