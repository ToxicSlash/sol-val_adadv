package vice.sol_valheim;

/** Shared, side-neutral food effect timing and refresh policy. */
public final class FoodEffectRules {
    private FoodEffectRules() {}

    public static int activeTicks(int totalTicks, float fraction) {
        if (totalTicks <= 0 || !Float.isFinite(fraction) || fraction <= 0f) return 0;
        return (int) (totalTicks * Math.min(1f, fraction));
    }

    public static int amplifier(int level) {
        return Math.max(1, level) - 1;
    }

    public static boolean shouldRefresh(int requested, int current, int remaining) {
        if (current < 0 || current < requested) return true;
        return current == requested && remaining >= 0 && remaining < 30;
    }
}
