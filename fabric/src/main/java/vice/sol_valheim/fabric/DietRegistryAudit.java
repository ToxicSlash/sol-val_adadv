package vice.sol_valheim.fabric;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.UseAnim;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vice.sol_valheim.DietConfig;
import vice.sol_valheim.SOLValheim;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Explicit diagnostic only. Never mutates diet configuration, players or food caches. */
final class DietRegistryAudit {
    private static final Logger LOGGER = LoggerFactory.getLogger("sol_valheim/diet_audit");
    private static final Gson GSON = new Gson();
    private static final Set<String> SCOPE = Set.of(
            "minecraft", "farmersdelight", "bountifulfares", "farm_and_charm",
            "brewinandchewin", "culturaldelights", "bakery", "candlelight", "vinery",
            "mynethersdelight", "aether", "deep_aether", "phantasm", "eldritch_end",
            "repurposed-end", "repurposed_end", "netherexp", "adadv_nether",
            "betternether", "betterend", "galosphere", "kubejs");

    private DietRegistryAudit() {}

    static int run(MinecraftServer server) {
        try {
            Map<String, DietConfig.FoodEntry> bundled = readBundled();
            var active = GSON.fromJson(DietConfig.toJson(), DietConfig.Data.class);
            Set<String> mappedIds = new TreeSet<>(bundled.keySet());
            if (active != null && active.foods != null) {
                for (var entry : active.foods) {
                    if (entry != null && entry.id != null && DietConfig.get(entry.id) != null)
                        mappedIds.add(entry.id);
                }
            }
            Set<String> present = new TreeSet<>();
            Map<String, Integer> totals = new TreeMap<>();
            Map<String, Map<String, Integer>> byNamespace = new TreeMap<>();
            LOGGER.info("SOL_DIET_RUNTIME_BEGIN scope={}", new TreeSet<>(SCOPE));
            for (var id : new TreeSet<>(BuiltInRegistries.ITEM.keySet())) {
                String key = id.toString();
                if (!SCOPE.contains(id.getNamespace()) && !mappedIds.contains(key))
                    continue;
                present.add(key);
                var item = BuiltInRegistries.ITEM.get(id);
                var current = DietConfig.get(key);
                var defaults = bundled.get(key);
                try {
                    var stack = new ItemStack(item);
                    boolean edible = item.isEdible();
                    UseAnim animation = stack.getUseAnimation();
                    boolean drink = animation == UseAnim.DRINK && item != Items.SPLASH_POTION && item != Items.LINGERING_POTION;
                    boolean cake = item == Items.CAKE;
                    if (!edible && !drink && animation != UseAnim.EAT && !cake
                            && current == null && defaults == null)
                        continue;
                    var food = SOLValheim.getter.get(stack);
                    String kind = cake ? "vanilla_cake" : drink ? "drink" :
                            edible ? "edible" : animation == UseAnim.EAT ? "custom_eat" : "mapped_nonfood";
                    String state = item == Items.ROTTEN_FLESH ? "purge" :
                            current != null ? "mapped" : defaults != null ? "default_only" : "unmapped";
                    JsonObject row = new JsonObject();
                    row.addProperty("id", key);
                    row.addProperty("kind", kind);
                    row.addProperty("state", state);
                    row.addProperty("use_animation", animation.name());
                    row.addProperty("item_edible", edible);
                    row.addProperty("feature_enabled", item.isEnabled(server.overworld().enabledFeatures()));
                    row.addProperty("item_class", item.getClass().getName());
                    if (food != null) {
                        row.addProperty("nutrition", food.getNutrition());
                        row.addProperty("saturation_modifier", food.getSaturationModifier());
                        row.addProperty("meat", food.isMeat());
                        row.addProperty("always_edible", food.canAlwaysEat());
                        row.addProperty("effect_count", food.getEffects().size());
                    }
                    if (current != null) row.add("active", GSON.toJsonTree(current));
                    if (defaults != null) row.add("bundled", GSON.toJsonTree(defaults));
                    LOGGER.info("SOL_DIET_RUNTIME_ITEM {}", row);
                    count(totals, byNamespace, id.getNamespace(), kind + ":" + state);
                } catch (RuntimeException ex) {
                    JsonObject error = new JsonObject();
                    error.addProperty("id", key);
                    error.addProperty("error", ex.toString());
                    LOGGER.warn("SOL_DIET_RUNTIME_ERROR {}", error);
                    count(totals, byNamespace, id.getNamespace(), "error");
                }
            }
            for (String key : mappedIds) {
                if (present.contains(key)) continue;
                JsonObject row = new JsonObject();
                row.addProperty("id", key);
                row.addProperty("active", DietConfig.get(key) != null);
                row.addProperty("bundled", bundled.containsKey(key));
                LOGGER.info("SOL_DIET_RUNTIME_MISSING {}", row);
                count(totals, byNamespace, key.substring(0, key.indexOf(':')), "missing_registry");
            }
            JsonObject summary = new JsonObject();
            summary.add("counts", GSON.toJsonTree(totals));
            summary.add("namespaces", GSON.toJsonTree(byNamespace));
            summary.addProperty("bundled_entries", bundled.size());
            LOGGER.info("SOL_DIET_RUNTIME_SUMMARY {}", summary);
            return totals.values().stream().mapToInt(Integer::intValue).sum();
        } catch (Exception ex) {
            LOGGER.error("SOL_DIET_RUNTIME_FAILED", ex);
            return -1;
        }
    }

    private static void count(Map<String, Integer> totals, Map<String, Map<String, Integer>> namespaces,
                              String namespace, String kind) {
        totals.merge(kind, 1, Integer::sum);
        namespaces.computeIfAbsent(namespace, ignored -> new TreeMap<>()).merge(kind, 1, Integer::sum);
    }

    private static Map<String, DietConfig.FoodEntry> readBundled() throws Exception {
        try (InputStream in = DietConfig.class.getResourceAsStream("/sol_valheim/default_diets.json")) {
            if (in == null) throw new IllegalStateException("Bundled diet file missing");
            var data = GSON.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), DietConfig.Data.class);
            Map<String, DietConfig.FoodEntry> result = new TreeMap<>();
            for (var entry : data.foods) {
                if (result.putIfAbsent(entry.id, entry) != null)
                    throw new IllegalStateException("Duplicate bundled diet: " + entry.id);
            }
            return result;
        }
    }
}
