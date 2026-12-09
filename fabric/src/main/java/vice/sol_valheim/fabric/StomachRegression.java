package vice.sol_valheim.fabric;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import vice.sol_valheim.ModConfig;
import vice.sol_valheim.SOLValheim;
import vice.sol_valheim.ValheimFoodData;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Opt-in, isolated fixture regression checks. No player or world mutation. */
final class StomachRegression {
    private static final Logger LOG = LoggerFactory.getLogger("sol_valheim/stomach_regression");

    private StomachRegression() {}

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    static void run() {
        int previousSlots = SOLValheim.Config.common.maxSlots;
        try {
            SOLValheim.Config.common.maxSlots = 2;
            var data = new ValheimFoodData();
            var apple = new ItemStack(Items.APPLE, 8);
            var bread = new ItemStack(Items.BREAD);
            var milk = new ItemStack(Items.MILK_BUCKET);
            require(data.canEat(apple), "empty stomach accepts apple");
            data.eatItem(apple);
            require(apple.getCount() == 8 && data.ItemEntries.size() == 1
                    && data.ItemEntries.get(0).item.getCount() == 1, "stored stack must be independent");
            require(!data.canEat(apple), "fresh food must not refresh with default settings");
            data.eatItem(bread);
            require(data.ItemEntries.size() == 2 && !data.canEat(new ItemStack(Items.CARROT)), "full stomach rejects third food");
            require(data.canEat(milk), "drink slot independent of food capacity");
            data.eatItem(milk);
            require(data.DrinkSlot != null && data.ItemEntries.size() == 2, "drink stored separately");
            LOG.info("SOL_STOMACH_CASE_PASS capacity_and_drink");

            var tag = data.save(new CompoundTag());
            tag.putInt("max_slots", 5);
            var snapshot = ValheimFoodData.readServerSnapshot(tag);
            var copy = ValheimFoodData.FOOD_DATA_SERIALIZER.copy(snapshot);
            require(snapshot.MaxItemSlots == 5 && copy.MaxItemSlots == 5, "server slot count retained");
            require(copy.canEat(new ItemStack(Items.CARROT)), "snapshot capacity used by eligibility");
            int ticks = copy.getEatenFood(apple).ticksLeft;
            require(!copy.tick(), "ordinary decrement is not structural change");
            require(copy.getEatenFood(apple).ticksLeft == ticks - 1
                    && snapshot.getEatenFood(apple).ticksLeft == ticks
                    && copy.MaxItemSlots == 5, "one decrement, independent copy, authoritative slots");
            require(ValheimFoodData.read(tag).MaxItemSlots == 2, "persistent load uses configured capacity");
            LOG.info("SOL_STOMACH_CASE_PASS snapshot_copy_and_tick");

            var entry = data.getEatenFood(apple);
            entry.ticksLeft = 1;
            require(data.tick() && data.getEatenFood(apple) == null, "expiry reports structural removal");
            require(data.ItemEntries.size() == 1 && data.DrinkSlot != null, "expiry preserves other slots");
            data.advanceTicks(Long.MAX_VALUE);
            require(!data.hasActiveFood(), "large elapsed advance expires without overflow");
            LOG.info("SOL_STOMACH_CASE_PASS expiry_and_elapsed");

            var legacy = new CompoundTag();
            legacy.putString("drink", "minecraft:milk_bucket");
            legacy.putInt("drinkticks", 31);
            legacy.put("drinkData0", new CompoundTag());
            var migrated = ValheimFoodData.read(legacy);
            require(migrated.DrinkSlot != null && migrated.DrinkSlot.ticksLeft == 31, "legacy drink migration");
            migrated.clear();
            require(!migrated.hasActiveFood(), "clear removes drink and food");
            LOG.info("SOL_STOMACH_CASE_PASS legacy_and_clear");
            var malformed = new CompoundTag();
            malformed.putInt("count", 8);
            String[] ids = {"apple", "apple", "bread", "carrot", "milk_bucket", "rotten_flesh", "missing_sol_item", "beetroot"};
            int[] durations = {20, 80, 60, 100, 200, 200, 200, -1};
            for (int i = 0; i < ids.length; i++) {
                malformed.putString("id" + i, "minecraft:" + ids[i]);
                malformed.putInt("ticks" + i, durations[i]);
            }
            malformed.putString("drink", "minecraft:bread");
            malformed.putInt("drinkticks", 400);
            malformed.putInt("max_slots", 3);
            var normalized = ValheimFoodData.read(malformed);
            require(normalized.ItemEntries.size() == 2 && normalized.DrinkSlot == null
                    && normalized.getEatenFood(apple).ticksLeft == 80
                    && normalized.getEatenFood(new ItemStack(Items.CARROT)).ticksLeft == 100
                    && normalized.getEatenFood(bread) == null,
                    "persistent load keeps longest valid distinct meals up to configured capacity");
            var remote = ValheimFoodData.readServerSnapshot(malformed);
            require(remote.MaxItemSlots == 3 && remote.ItemEntries.size() == 3 && remote.DrinkSlot == null
                    && remote.getEatenFood(apple).ticksLeft == 80, "remote normalization respects server capacity");
            LOG.info("SOL_STOMACH_CASE_PASS malformed_and_capacity");
            SOLValheim.Config.common.maxSlots = 3;
            var reduced = new ValheimFoodData();
            reduced.eatItem(apple);
            reduced.eatItem(bread);
            reduced.eatItem(new ItemStack(Items.CARROT));
            reduced.eatItem(milk);
            reduced.getEatenFood(apple).ticksLeft = 10;
            reduced.getEatenFood(bread).ticksLeft = 50;
            reduced.getEatenFood(new ItemStack(Items.CARROT)).ticksLeft = 100;
            SOLValheim.Config.common.maxSlots = 2;
            require(reduced.tick() && reduced.ItemEntries.size() == 2 && reduced.DrinkSlot != null
                    && reduced.getEatenFood(apple) == null && reduced.getEatenFood(bread).ticksLeft == 49,
                    "live slot reduction is structural and preserves drink");
            LOG.info("SOL_STOMACH_CASE_PASS live_capacity_reduction");
            LOG.info("SOL_STOMACH_REGRESSION_PASS");
        } finally {
            SOLValheim.Config.common.maxSlots = previousSlots;
        }
    }
}
