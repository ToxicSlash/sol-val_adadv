package vice.sol_valheim.fabric;

import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vice.sol_valheim.ClientFoodRules;
import vice.sol_valheim.DietSync;
import vice.sol_valheim.SOLValheim;

/** Versioned optional channel: older peers retain their local prediction rules. */
final class FoodRulesNetworking {
    static final ResourceLocation CHANNEL = new ResourceLocation(SOLValheim.MOD_ID, "food_rules_v1");
    private static final Logger LOG = LoggerFactory.getLogger("sol_valheim/food_rules");
    private FoodRulesNetworking() {}

    static void send(ServerPlayer player) {
        if (!ServerPlayNetworking.canSend(player, CHANNEL)) return;
        String json = ClientFoodRules.encode();
        if (!DietSync.isWithinPayloadLimit(json)) {
            LOG.warn("Food rules exceed sync payload limit; client prediction may differ");
            return;
        }
        var buf = PacketByteBufs.create();
        buf.writeUtf(json, DietSync.MAX_CONFIG_BYTES);
        ServerPlayNetworking.send(player, CHANNEL, buf);
    }
}
