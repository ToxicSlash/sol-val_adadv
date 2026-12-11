package vice.sol_valheim.fabric;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vice.sol_valheim.*;
import vice.sol_valheim.accessors.PlayerEntityMixinDataAccessor;

/** Uses normal vanilla consumption packets on two independently launched clients. */
final class IsolationClientRegression {
    private static final Logger LOG = LoggerFactory.getLogger("sol_valheim/isolation_client");
    private int phase, ticks;
    private String name;

    static void register() {
        var probe = new IsolationClientRegression();
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            client.options.keyUse.setDown(false);
            require(probe.phase == 4, "premature disconnect");
            require(ClientFoodRules.current() == null, "remote food rules cleared");
            LOG.info("SOL_ISOLATION_CLIENT_PASS {}", probe.name);
            client.stop();
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            var player = client.player;
            if (player == null || client.gameMode == null || client.screen != null || client.getOverlay() != null
                    || probe.phase == 4) return;
            probe.name = player.getScoreboardName();
            boolean first = probe.name.equals("SOLA");
            require(first || probe.name.equals("SOLB"), "unexpected client name");
            var own = new ItemStack(first ? Items.APPLE : Items.BREAD);
            var other = new ItemStack(first ? Items.BREAD : Items.APPLE);
            var stomach = ((PlayerEntityMixinDataAccessor) player).sol_valheim$getFoodData();
            if (probe.phase == 0) {
                if (ClientFoodRules.current() == null || stomach.MaxItemSlots != 2
                        || !player.getMainHandItem().is(own.getItem())) return;
                require(!stomach.hasActiveFood(), "initial empty snapshot");
                client.options.keyUse.setDown(true);
                client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                probe.phase = 1;
            } else if (probe.phase == 1) {
                if (stomach.getEatenFood(own) == null) return;
                client.options.keyUse.setDown(false);
                require(stomach.ItemEntries.size() == 1 && stomach.getEatenFood(other) == null,
                        "no other player's meal in snapshot");
                LOG.info("SOL_ISOLATION_CLIENT_CASE {} own_meal", probe.name);
                player.getInventory().selected = 1;
                probe.phase = 2;
            } else if (probe.phase == 2) {
                if (!player.getMainHandItem().is(Items.STICK)) return;
                if (++probe.ticks < 10) return;
                require(first ? !stomach.hasActiveFood() : stomach.ItemEntries.size() == 1
                        && stomach.getEatenFood(own) != null && stomach.getEatenFood(other) == null,
                        "targeted clear snapshot isolation");
                LOG.info("SOL_ISOLATION_CLIENT_CASE {} targeted_clear", probe.name);
                player.getInventory().selected = 2;
                probe.phase = 3;
            } else if (probe.phase == 3 && player.getMainHandItem().is(Items.PAPER)) {
                probe.phase = 4;
                client.getConnection().getConnection().disconnect(Component.literal("SOL isolation complete"));
            }
        });
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new IllegalStateException("SOL_ISOLATION_CLIENT " + detail);
    }
}
