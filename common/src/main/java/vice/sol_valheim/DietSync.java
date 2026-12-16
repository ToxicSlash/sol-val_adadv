package vice.sol_valheim;

import dev.architectury.networking.NetworkManager;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;

public final class DietSync {
    public static final ResourceLocation CHANNEL = new ResourceLocation(SOLValheim.MOD_ID, "diet_config");
    // Leave space for the string length prefix within the 1 MiB S2C limit.
    public static final int MAX_CONFIG_BYTES = 1_048_576 - 5;
    private static final AtomicLong CLIENT_SESSION = new AtomicLong();
    private static final Logger LOGGER = LoggerFactory.getLogger("sol_valheim/diet_sync");

    private DietSync() {
    }

    public static void initClient() {
        NetworkManager.registerReceiver(NetworkManager.s2c(), CHANNEL, (buf, context) -> {
            long session = CLIENT_SESSION.get();
            final String json;
            try {
                json = readConfig(buf);
            } catch (RuntimeException ex) {
                LOGGER.warn("Rejected malformed synchronized diet config", ex);
                return;
            }
            context.queue(() -> {
                if (session == CLIENT_SESSION.get())
                    DietConfig.applySynced(json);
            });
        });
    }

    public static void clearClientSession() {
        CLIENT_SESSION.incrementAndGet();
        DietConfig.clearSynced();
    }

    public static boolean isWithinPayloadLimit(String json) {
        return json != null && json.length() <= MAX_CONFIG_BYTES
                && json.getBytes(StandardCharsets.UTF_8).length <= MAX_CONFIG_BYTES;
    }

    public static String readConfig(FriendlyByteBuf buf) {
        if (buf.readableBytes() > MAX_CONFIG_BYTES + 5)
            throw new IllegalArgumentException("Diet config packet exceeds byte limit");
        String json = buf.readUtf(MAX_CONFIG_BYTES);
        if (!isWithinPayloadLimit(json) || buf.isReadable())
            throw new IllegalArgumentException("Diet config byte limit or trailing data");
        return json;
    }

    public static void sendToPlayer(ServerPlayer player) {
        if (player == null || player.connection == null)
            return;

        var payload = DietConfig.syncPayload();
        if (!payload.withinLimit()) {
            LOGGER.error("Diet config exceeds UTF-8 synchronization limit; skipping sync for {}", player.getScoreboardName());
            return;
        }

        var buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeUtf(payload.json(), MAX_CONFIG_BYTES);
        NetworkManager.sendToPlayer(player, CHANNEL, buf);
    }
}
