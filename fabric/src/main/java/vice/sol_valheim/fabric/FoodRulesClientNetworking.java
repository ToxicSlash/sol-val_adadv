package vice.sol_valheim.fabric;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vice.sol_valheim.ClientFoodRules;
import vice.sol_valheim.DietSync;

final class FoodRulesClientNetworking {
    private static final Logger LOG = LoggerFactory.getLogger("sol_valheim/food_rules_client");
    private FoodRulesClientNetworking() {}

    static void register() {
        ClientPlayNetworking.registerGlobalReceiver(FoodRulesNetworking.CHANNEL, (client, handler, buf, sender) -> {
            long generation = ClientFoodRules.generation();
            final String json;
            try {
                json = DietSync.readConfig(buf);
            } catch (RuntimeException ex) {
                LOG.warn("Rejected malformed food rules packet", ex);
                return;
            }
            client.execute(() -> {
                if (client.getConnection() == handler && !ClientFoodRules.install(generation, json))
                    LOG.warn("Rejected invalid or stale food rules");
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> ClientFoodRules.clear());
    }
}
