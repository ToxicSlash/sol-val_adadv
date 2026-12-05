package vice.sol_valheim.fabric;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vice.sol_valheim.DietConfig;
import vice.sol_valheim.SOLValheim;
import vice.sol_valheim.accessors.PlayerEntityMixinDataAccessor;

/** Drives actual vanilla client use packets and observes the server's normal SOL sync. */
final class ConnectedClientRegression {
    private static final Logger LOG = LoggerFactory.getLogger("sol_valheim/connected_client");
    private int phase, ticks;

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("SOL_CONNECTED_CLIENT: " + message);
    }

    static void register() {
        if (!"true".equals(System.getenv("SOL_CONNECTED_CLIENT"))) return;
        var probe = new ConnectedClientRegression();
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            client.options.keyUse.setDown(false);
            require(probe.phase == 6, "disconnect before gameplay acceptance");
            require(DietConfig.getTooltip("minecraft:apple") == DietConfig.get("minecraft:apple"),
                    "disconnect restores local tooltip mapping");
            LOG.info("SOL_CONNECTED_CLIENT_CASE disconnect");
            LOG.info("SOL_CONNECTED_CLIENT_PASS");
            client.stop();
        });
        ClientTickEvents.END_CLIENT_TICK.register(probe::tick);
    }

    private void tick(Minecraft client) {
        var player = client.player;
        if (player == null || client.gameMode == null || client.level == null
                || client.getOverlay() != null || client.screen != null || phase == 6) return;
        var stomach = ((PlayerEntityMixinDataAccessor) player).sol_valheim$getFoodData();
        switch (phase) {
            case 0 -> {
                var remote = DietConfig.getTooltip("minecraft:apple");
                if (remote == null || remote.points != 7 || stomach.MaxItemSlots != 2
                        || !player.getMainHandItem().is(Items.APPLE)) return;
                require(SOLValheim.Config.common.maxSlots == 3, "fixture local slot count should differ");
                require(DietConfig.get("minecraft:apple") != remote, "remote tooltip isolated from local map");
                LOG.info("SOL_CONNECTED_CLIENT_CASE initial_sync");
                client.options.keyUse.setDown(true);
                client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                phase = 1;
            }
            case 1 -> {
                if (stomach.getEatenFood(new ItemStack(Items.APPLE)) == null) return;
                client.options.keyUse.setDown(false);
                LOG.info("SOL_CONNECTED_CLIENT_CASE apple_sync");
                phase = 2;
            }
            case 2 -> {
                if (!player.getOffhandItem().is(Items.HONEY_BOTTLE)
                        || !player.getMainHandItem().isEmpty()) return;
                client.options.keyUse.setDown(true);
                client.gameMode.useItem(player, InteractionHand.OFF_HAND);
                ticks = 0;
                phase = 3;
            }
            case 3 -> {
                if (++ticks < 5) return;
                require(player.isUsingItem(), "drink animation started before interruption");
                client.options.keyUse.setDown(false);
                client.gameMode.releaseUsingItem(player);
                ticks = 0;
                phase = 4;
            }
            case 4 -> {
                if (++ticks < 20) return;
                require(stomach.DrinkSlot == null && player.getOffhandItem().is(Items.HONEY_BOTTLE),
                        "interruption preserves bottle and empty drink slot");
                LOG.info("SOL_CONNECTED_CLIENT_CASE interrupted");
                client.options.keyUse.setDown(true);
                client.gameMode.useItem(player, InteractionHand.OFF_HAND);
                phase = 5;
            }
            case 5 -> {
                if (stomach.DrinkSlot == null || !player.getOffhandItem().is(Items.GLASS_BOTTLE)) return;
                require(stomach.DrinkSlot.item.is(Items.HONEY_BOTTLE)
                        && stomach.getEatenFood(new ItemStack(Items.APPLE)) != null, "drink snapshot preserves apple");
                client.options.keyUse.setDown(false);
                LOG.info("SOL_CONNECTED_CLIENT_CASE honey_sync");
                phase = 6;
                client.getConnection().getConnection().disconnect(Component.literal("SOL fixture complete"));
            }
            default -> throw new IllegalStateException("unknown phase");
        }
    }
}
