package vice.sol_valheim;

import dev.architectury.networking.NetworkManager;
import io.netty.buffer.Unpooled;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vice.sol_valheim.accessors.PlayerEntityMixinDataAccessor;

public final class FoodSync {
    public static final ResourceLocation CHANNEL = new ResourceLocation(SOLValheim.MOD_ID, "food_sync");

    private static final Logger LOG = LoggerFactory.getLogger("sol_valheim/food_sync");

    private FoodSync() {
    }

    public static void initServer() {
        SOLValheim.setFoodSyncSender(FoodSync::sendToPlayer);
    }

    // Keep the same Architectury channel registration on both ends.
    // Resolve the player at execution time, not on the network thread.
    public static void initClient(Supplier<? extends Player> currentPlayer) {
        NetworkManager.registerReceiver(NetworkManager.s2c(), CHANNEL, (buf, context) -> {
            long session = ClientFoodRules.generation();
            final CompoundTag tag;
            try {
                tag = buf.readNbt();
                if (tag == null || buf.isReadable()) return;
            } catch (RuntimeException malformed) {
                LOG.warn("Rejected malformed stomach snapshot", malformed);
                return;
            }
            context.queue(() -> {
                if (session == ClientFoodRules.generation())
                    applyClientSnapshot(currentPlayer.get(), tag);
            });
        });
    }

    /** Called only for the current client player on the owning game thread. */
    public static void applyClientSnapshot(Player player, CompoundTag tag) {
        if (player == null || tag == null || !player.level().isClientSide)
            return;

        ValheimFoodData data = ValheimFoodData.readServerSnapshot(tag);
        ((PlayerEntityMixinDataAccessor) player).sol_valheim$setFoodDataFromServer(data);

        // Stop only a use rejected by authoritative stomach data.
        if (player.isUsingItem() && !ConsumptionSystem.canConsume(player, player.getUseItem()))
            player.stopUsingItem();
    }

    private static void sendToPlayer(ServerPlayer player, ValheimFoodData foodData) {
        if (player.connection == null) {
            return;
        }

        var buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeNbt(foodData.save(new CompoundTag()));
        NetworkManager.sendToPlayer(player, CHANNEL, buf);
    }
}
