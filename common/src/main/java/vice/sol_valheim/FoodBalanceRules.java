package vice.sol_valheim;

import net.minecraft.resources.ResourceLocation;

public final class FoodBalanceRules {
    private FoodBalanceRules() {
    }

    public static void applyNamespaceRules(String itemId, ModConfig.Common.FoodConfig config) {
        if (SOLValheim.Config != null)
            applyNamespaceRules(itemId, config, SOLValheim.Config.common);
    }

    public static void applyNamespaceRules(String itemId, ModConfig.Common.FoodConfig config, ModConfig.Common common) {
        if (itemId == null || config == null || common == null || common.namespaceFoodRules == null)
            return;

        ResourceLocation id = ResourceLocation.tryParse(itemId);
        if (id == null)
            return;

        String namespace = id.getNamespace();
        for (var rule : common.namespaceFoodRules) {
            if (rule == null || rule.namespace == null || !namespace.equals(rule.namespace.trim()))
                continue;

            config.nutrition = Math.max(1, Math.round(config.nutrition * safeMultiplier(rule.nutritionMultiplier)));
            config.saturationModifier = Math.max(0.01f, safeProduct(config.saturationModifier, rule.saturationMultiplier));
            config.healthRegenModifier = Math.max(0f, safeProduct(config.healthRegenModifier, rule.healthRegenMultiplier));
            config.healthMultiplier = Math.max(0f, safeProduct(config.healthMultiplier, rule.healthMultiplier));
            config.durationMultiplier = Math.max(0.01f, safeProduct(config.durationMultiplier, rule.durationMultiplier));
        }
    }

    private static float safeProduct(float value, float multiplier) {
        if (!Float.isFinite(value)) value = 1f;
        return (float) Math.min(Float.MAX_VALUE, (double) value * safeMultiplier(multiplier));
    }

    private static float safeMultiplier(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value))
            return 1f;
        return Math.max(0f, value);
    }
}
