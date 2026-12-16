package vice.sol_valheim;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.architectury.platform.Platform;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

#if PRE_CURRENT_MC_1_19_2
import net.minecraft.core.Registry;
#elif POST_CURRENT_MC_1_20_1
import net.minecraft.core.registries.BuiltInRegistries;
#endif

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class DietConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("sol_valheim/diets");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = Platform.getConfigFolder().resolve(SOLValheim.MOD_ID).resolve("diets.json");

    // Authoritative local/server mappings and a remote tooltip-only overlay
    // must not share mutable state (especially in an integrated server).
    public record SyncPayload(String json, boolean withinLimit) {}
    private record Snapshot(Map<String, FoodEntry> foods, SyncPayload payload) {}
    private static volatile Snapshot local = new Snapshot(Collections.emptyMap(), encodePayload(new Data()));
    private static volatile Map<String, FoodEntry> remoteTooltipFoods;

    private DietConfig() {
    }

    public static synchronized boolean reload() {
        try {
            ensureConfigExists();
            String json = Files.readString(CONFIG_PATH, StandardCharsets.UTF_8);
            local = parse(GSON.fromJson(json, Data.class), true);
            LOGGER.info("Loaded {} diet food entries from {}", local.foods().size(), CONFIG_PATH);
            return true;
        } catch (Exception ex) {
            LOGGER.error("Failed to reload diet config from {}. Keeping the previous diet config.", CONFIG_PATH, ex);
            return false;
        }
    }

    public static synchronized boolean applySynced(String json) {
        try {
            // The server has already validated/clamped these point values. Do
            // not re-clamp them using a potentially stale client startup config.
            remoteTooltipFoods = parse(GSON.fromJson(json, Data.class), false).foods();
            return true;
        } catch (Exception ex) {
            LOGGER.error("Failed to apply synchronized diet config", ex);
            return false;
        }
    }

    public static String toJson() {
        return local.payload().json();
    }

    /** Immutable wire data published together with the authoritative mapping. */
    public static SyncPayload syncPayload() {
        return local.payload();
    }

    private static SyncPayload encodePayload(Data data) {
        String json = GSON.toJson(data);
        return new SyncPayload(json, DietSync.isWithinPayloadLimit(json));
    }

    public static FoodEntry get(String itemId) {
        return itemId == null ? null : local.foods().get(itemId);
    }

    public static FoodEntry getTooltip(String itemId) {
        var remote = remoteTooltipFoods;
        return itemId == null ? null : (remote == null ? local.foods() : remote).get(itemId);
    }

    public static void clearSynced() {
        remoteTooltipFoods = null;
    }

    public static int maxPoints() {
        var config = SOLValheim.Config.common.dietSystem;
        return Math.max(1, config.maxPoints);
    }

    public static int baseSecondsAtOnePoint() {
        return Math.max(1, SOLValheim.Config.common.dietSystem.baseSecondsAtOnePoint);
    }

    public static int secondsPerPoint() {
        return Math.max(1, SOLValheim.Config.common.dietSystem.secondsPerPoint);
    }

    public static int bonusAtPoints() {
        return Math.max(1, Math.min(maxPoints(), SOLValheim.Config.common.dietSystem.bonusAtPoints));
    }

    public static boolean showParticles() {
        return SOLValheim.Config.common.dietSystem.showParticles;
    }

    public static boolean showActionbar() {
        return SOLValheim.Config.common.dietSystem.showActionbar;
    }

    public static Path path() {
        return CONFIG_PATH;
    }

    public static void validateResolvedItems() {
        for (String itemId : local.foods().keySet()) {
            ResourceLocation id = ResourceLocation.tryParse(itemId);
            if (id != null && !itemExists(id))
                LOGGER.warn("Diet mapping references missing item '{}'", id);
        }
    }

    private static void ensureConfigExists() throws IOException {
        Files.createDirectories(CONFIG_PATH.getParent());
        if (Files.exists(CONFIG_PATH))
            return;

        try (InputStream in = DietConfig.class.getResourceAsStream("/sol_valheim/default_diets.json")) {
            if (in == null)
                throw new IOException("Bundled default_diets.json is missing");

            String bundledJson = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Data defaults = GSON.fromJson(bundledJson, Data.class);
            if (defaults == null)
                throw new IOException("Bundled default_diets.json is invalid");
            Files.writeString(CONFIG_PATH, GSON.toJson(defaults), StandardCharsets.UTF_8);
        }
    }

    private static Snapshot parse(Data parsed, boolean clampPoints) {
        if (parsed == null)
            throw new IllegalArgumentException("Diet config root cannot be null");
        if (parsed.foods == null)
            parsed.foods = new ArrayList<>();

        Map<String, FoodEntry> next = new LinkedHashMap<>();
        for (FoodEntry entry : parsed.foods) {
            if (entry == null || entry.id == null || entry.id.isBlank())
                continue;

            ResourceLocation itemId = ResourceLocation.tryParse(entry.id.trim());
            if (itemId == null) {
                LOGGER.warn("Ignoring invalid diet item id '{}'", entry.id);
                continue;
            }

            DietCategory category = DietCategory.fromId(entry.diet);
            if (category == null) {
                LOGGER.warn("Ignoring diet entry {} because '{}' is not a valid diet", itemId, entry.diet);
                continue;
            }

            if (clampPoints && entry.points < 1)
                LOGGER.warn("Diet mapping {} has {} points; it will be clamped to at least 1", itemId, entry.points);

            entry.id = itemId.toString();
            entry.diet = category.id;
            entry.points = clampPoints
                    ? Math.max(1, Math.min(maxPoints(), entry.points))
                    : Math.max(1, entry.points);
            if (next.put(entry.id, entry) != null)
                LOGGER.warn("Duplicate diet food entry for {}; the last entry wins", entry.id);
        }

        // Only authoritative reloads need a wire payload. A remote tooltip
        // overlay must not replace or re-encode the local snapshot.
        return new Snapshot(Collections.unmodifiableMap(next), clampPoints ? encodePayload(parsed) : null);
    }

    private static boolean itemExists(ResourceLocation id) {
        #if PRE_CURRENT_MC_1_19_2
        return Registry.ITEM.containsKey(id);
        #elif POST_CURRENT_MC_1_20_1
        return BuiltInRegistries.ITEM.containsKey(id);
        #endif
    }

    public static final class Data {
        public List<FoodEntry> foods = new ArrayList<>();
    }

    public static final class FoodEntry {
        public String id;
        public String diet;
        public int points = 1;

        public DietCategory category() {
            return DietCategory.fromId(diet);
        }
    }
}
