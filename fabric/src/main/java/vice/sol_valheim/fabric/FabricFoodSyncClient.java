package vice.sol_valheim.fabric;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.nbt.CompoundTag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vice.sol_valheim.FoodSync;

/** Resolve the current player only after preceding vanilla respawn packets execute. */
final class FabricFoodSyncClient {
    private static final Logger LOG = LoggerFactory.getLogger("sol_valheim/food_sync_client");
    private FabricFoodSyncClient() {}

    static void register() {
        ClientPlayNetworking.registerGlobalReceiver(FoodSync.CHANNEL, (client, handler, buf, sender) -> {
            final CompoundTag tag;
            try {
                tag = buf.readNbt();
                if (tag == null || buf.isReadable()) return;
            } catch (RuntimeException malformed) {
                LOG.warn("Rejected malformed stomach snapshot", malformed);
                return;
            }
            client.execute(() -> {
                // A queued packet from an ended connection must never mutate a
                // replacement player belonging to a new connection.
                if (client.getConnection() == handler)
                    FoodSync.applyClientSnapshot(client.player, tag);
            });
        });
    }
}
