package vice.sol_valheim;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import java.util.concurrent.ConcurrentHashMap;

/** Client-only remote balance snapshot. Never writes the local AutoConfig object. */
public final class ClientFoodRules {
    private static final Gson GSON = new Gson();
    private static final String[] FIELDS = {
            "defaultTimer", "minimumFoodDurationSeconds", "foodHealthMultiplier",
            "foodDurationMultiplier", "maxSlots", "eatAgainPercentage",
            "reEatMinimumSeconds", "drinkSlotFoodEffectivenessBonus", "respawnGracePeriod",
            "namespaceFoodRules", "foodOverrides", "foodConfigs"
    };
    public record State(ModConfig.Common rules, Map<ResourceLocation, ModConfig.Common.FoodConfig> cache) {}
    private static volatile State remote;
    private static long generation;

    private ClientFoodRules() {}
    public static State current() { return remote; }
    public static ModConfig.Common effectiveCommon() {
        var state = remote;
        return state == null ? SOLValheim.Config.common : state.rules();
    }
    public static synchronized long generation() { return generation; }
    public static synchronized void clear() {
        generation++;
        remote = null;
    }

    public static String encode() {
        var full = GSON.toJsonTree(SOLValheim.Config.common).getAsJsonObject();
        var result = new JsonObject();
        for (String field : FIELDS)
            result.add(field, full.get(field));
        return GSON.toJson(result);
    }

    public static synchronized boolean install(long session, String json) {
        if (session != generation) return false;
        try {
            var object = JsonParser.parseString(json).getAsJsonObject();
            for (String field : FIELDS)
                if (!object.has(field) || object.get(field).isJsonNull()) return false;
            // Gson accepts numeric strings and truncates fractional integers.
            // Reject these before deserialization; install remains atomic.
            if (!integers(object, "defaultTimer", "minimumFoodDurationSeconds", "maxSlots",
                    "reEatMinimumSeconds", "respawnGracePeriod")
                    || !numbers(object, "foodHealthMultiplier", "foodDurationMultiplier",
                    "eatAgainPercentage", "drinkSlotFoodEffectivenessBonus")
                    || !object.get("namespaceFoodRules").isJsonArray()
                    || !object.get("foodOverrides").isJsonArray()
                    || !object.get("foodConfigs").isJsonObject()) return false;
            for (var value : object.getAsJsonArray("namespaceFoodRules")) {
                if (!value.isJsonObject()) return false;
                var rule = value.getAsJsonObject();
                if (!string(rule, "namespace") || !numbers(rule, "nutritionMultiplier", "saturationMultiplier",
                        "healthRegenMultiplier", "healthMultiplier", "durationMultiplier")) return false;
            }
            for (var value : object.getAsJsonArray("foodOverrides")) {
                if (!value.isJsonObject()) return false;
                var rule = value.getAsJsonObject();
                if (!string(rule, "id") || !integers(rule, "nutrition", "reEatMinimumSeconds")
                        || !numbers(rule, "saturationModifier", "healthRegenModifier", "healthMultiplier",
                        "durationMultiplier", "reEatPercentage")) return false;
            }
            for (var entry : object.getAsJsonObject("foodConfigs").entrySet()) {
                if (!entry.getValue().isJsonObject()) return false;
                var food = entry.getValue().getAsJsonObject();
                if (!integers(food, "nutrition", "reEatMinimumSeconds")
                        || !numbers(food, "saturationModifier", "healthRegenModifier", "healthMultiplier",
                        "durationMultiplier", "reEatPercentage")) return false;
                if (food.has("extraEffects")) {
                    if (!food.get("extraEffects").isJsonArray()) return false;
                    for (var value : food.getAsJsonArray("extraEffects")) {
                        if (!value.isJsonObject()) return false;
                        var effect = value.getAsJsonObject();
                        if (!integers(effect, "amplifier") || !numbers(effect, "duration")) return false;
                        // Gson omits null IDs; existing no-effect entries remain valid.
                        if (effect.has("ID") && !string(effect, "ID")) return false;
                    }
                }
            }
            var common = GSON.fromJson(object, ModConfig.Common.class);
            if (common == null || common.namespaceFoodRules == null || common.foodOverrides == null
                    || common.foodConfigs == null || common.namespaceFoodRules.size() > 4096
                    || common.foodOverrides.size() > 16384 || common.foodConfigs.size() > 16384
                    || !finite(common.foodDurationMultiplier, common.foodHealthMultiplier,
                               common.eatAgainPercentage, common.drinkSlotFoodEffectivenessBonus))
                return false;
            for (var rule : common.namespaceFoodRules)
                if (rule == null || rule.namespace == null || !finite(rule.nutritionMultiplier,
                        rule.saturationMultiplier, rule.healthRegenMultiplier, rule.healthMultiplier,
                        rule.durationMultiplier)) return false;
            for (var rule : common.foodOverrides)
                if (rule == null || rule.id == null || !finite(rule.saturationModifier,
                        rule.healthRegenModifier, rule.healthMultiplier, rule.durationMultiplier,
                        rule.reEatPercentage)) return false;
            for (var food : common.foodConfigs.values()) {
                if (food == null || food.extraEffects == null || food.extraEffects.size() > 256
                        || !finite(food.saturationModifier, food.healthRegenModifier, food.healthMultiplier,
                                   food.durationMultiplier, food.reEatPercentage)) return false;
                for (var effect : food.extraEffects)
                    if (effect == null || !Float.isFinite(effect.duration)) return false;
            }
            remote = new State(common, new ConcurrentHashMap<>());
            return true;
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    private static boolean string(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
    }

    private static boolean numbers(JsonObject object, String... keys) {
        for (String key : keys) {
            JsonElement value = object.get(key);
            if (value == null) continue; // Missing nested fields retain defaults.
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                    || !Float.isFinite(value.getAsFloat())) return false;
        }
        return true;
    }

    private static boolean integers(JsonObject object, String... keys) {
        for (String key : keys) {
            JsonElement value = object.get(key);
            if (value == null) continue;
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return false;
            try {
                value.getAsBigDecimal().intValueExact();
            } catch (ArithmeticException invalid) {
                return false;
            }
        }
        return true;
    }

    private static boolean finite(float... values) {
        for (float value : values)
            if (!Float.isFinite(value)) return false;
        return true;
    }
}
