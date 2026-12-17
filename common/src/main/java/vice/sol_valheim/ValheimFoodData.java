package vice.sol_valheim;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.UseAnim;

#if PRE_CURRENT_MC_1_19_2
import net.minecraft.core.Registry;
#elif POST_CURRENT_MC_1_20_1
import net.minecraft.core.registries.BuiltInRegistries;
#endif

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class ValheimFoodData
{
    public static final int DATA_VERSION = 2;

    public static final EntityDataSerializer<ValheimFoodData> FOOD_DATA_SERIALIZER = new EntityDataSerializer<>(){
        @Override
        public void write(FriendlyByteBuf buffer, ValheimFoodData value)
        {
            buffer.writeNbt(value.save(new CompoundTag()));
        }

        @Override
        public ValheimFoodData read(FriendlyByteBuf buffer) {
            CompoundTag tag = buffer.readNbt();
            return tag == null ? new ValheimFoodData() : ValheimFoodData.read(tag);
        }

        @Override
        public ValheimFoodData copy(ValheimFoodData value)
        {
            var ret = new ValheimFoodData();
            ret.MaxItemSlots = value.MaxItemSlots;
            ret.serverSnapshot = value.serverSnapshot;
            for (var entry : value.ItemEntries)
                ret.ItemEntries.add(new EatenFoodItem(entry));
            if (value.DrinkSlot != null)
                ret.DrinkSlot = new EatenFoodItem(value.DrinkSlot);
            return ret;
        }
    };

    public List<EatenFoodItem> ItemEntries = new ArrayList<>();
    public EatenFoodItem DrinkSlot;
    public int MaxItemSlots = sol_valheim$configuredMaxSlots();
    private boolean serverSnapshot;

    private ModConfig.Common.FoodConfig resolveFood(ItemStack stack) {
        return serverSnapshot ? ModConfig.getClientFoodConfig(stack) : ModConfig.getFoodConfig(stack);
    }

    public void eatItem(ItemStack food)
    {
        sol_valheim$sanitizeMaxSlots();

        if (food == null || food.isEmpty() || food.is(Items.ROTTEN_FLESH))
            return;

        var config = resolveFood(food);
        if (config == null)
            return;

        ItemStack stored = food.copy();
        stored.setCount(1);
        var isDrink = food.getUseAnimation() == UseAnim.DRINK;
        if (isDrink) {
            if (DrinkSlot != null && !DrinkSlot.canEatEarly())
                return;

            if (DrinkSlot == null)
                DrinkSlot = new EatenFoodItem(stored, config.getTime());
            else {
                DrinkSlot.ticksLeft = config.getTime();
                DrinkSlot.item = stored;
            }
            return;
        }

        var existing = getEatenFood(food);
        if (existing != null)
        {
            if (!existing.canEatEarly())
                return;

            existing.ticksLeft = config.getTime();
            existing.item = stored;
            sol_valheim$sortEntries();
            return;
        }

        if (ItemEntries.size() < MaxItemSlots) {
            ItemEntries.add(new EatenFoodItem(stored, config.getTime()));
            sol_valheim$sortEntries();
            return;
        }

        var replaceable = findReplaceableEntry();
        if (replaceable == null)
            return;

        replaceable.item = stored;
        replaceable.ticksLeft = config.getTime();
        sol_valheim$sortEntries();
    }

    public boolean canEat(ItemStack food)
    {
        sol_valheim$sanitizeMaxSlots();

        if (food == null || food.isEmpty())
            return false;

        if (food.is(Items.ROTTEN_FLESH))
            return true;

        if (resolveFood(food) == null)
            return false;

        if (food.getUseAnimation() == UseAnim.DRINK)
            return DrinkSlot == null || DrinkSlot.canEatEarly();

        var existing = getEatenFood(food);
        if (existing != null)
            return existing.canEatEarly();

        return ItemEntries.size() < MaxItemSlots || findReplaceableEntry() != null;
    }

    public EatenFoodItem getEatenFood(ItemStack food) {
        for (var entry : ItemEntries) {
            if (ItemStack.isSameItemSameTags(entry.item, food))
                return entry;
        }
        return null;
    }

    public EatenFoodItem findReplaceableEntry() {
        EatenFoodItem best = null;
        for (var entry : ItemEntries) {
            if (!entry.canEatEarly())
                continue;
            if (best == null || entry.ticksLeft < best.ticksLeft)
                best = entry;
        }
        return best;
    }

    public boolean hasActiveFood() {
        return !ItemEntries.isEmpty() || DrinkSlot != null;
    }

    public void clear()
    {
        ItemEntries.clear();
        DrinkSlot = null;
    }

    /** Returns true only when the stomach structure changed (expiry/invalid entry). */
    public boolean tick()
    {
        return advanceTicks(1);
    }

    /** Returns true only when an entry was removed while advancing. */
    public boolean advanceTicks(long ticks)
    {
        sol_valheim$sanitizeMaxSlots();
        if (ticks <= 0)
            return false;

        boolean changed = false;
        var iterator = ItemEntries.iterator();
        while (iterator.hasNext()) {
            var item = iterator.next();
            if (!sol_valheim$isValidFoodEntry(item) || item.item.getUseAnimation() == UseAnim.DRINK) {
                iterator.remove();
                changed = true;
                continue;
            }

            long left = (long) item.ticksLeft - ticks;
            if (left <= 0) {
                iterator.remove();
                changed = true;
            } else {
                item.ticksLeft = (int) Math.min(Integer.MAX_VALUE, left);
            }
        }

        if (DrinkSlot != null) {
            if (!sol_valheim$isValidFoodEntry(DrinkSlot) || DrinkSlot.item.getUseAnimation() != UseAnim.DRINK) {
                DrinkSlot = null;
                changed = true;
            } else {
                long left = (long) DrinkSlot.ticksLeft - ticks;
                if (left <= 0) {
                    DrinkSlot = null;
                    changed = true;
                } else {
                    DrinkSlot.ticksLeft = (int) Math.min(Integer.MAX_VALUE, left);
                }
            }
        }
        if (ItemEntries.size() > MaxItemSlots) {
            sol_valheim$trimToCapacity();
            changed = true;
        }
        return changed;
    }

    public float getTotalFoodNutrition()
    {
        float foodNutrition = 0f;
        for (var item : ItemEntries)
        {
            var food = resolveFood(item.item);
            if (food != null)
                foodNutrition += food.getHearts();
        }

        float total = foodNutrition;
        if (DrinkSlot != null)
        {
            total = foodNutrition * (1.0f + (serverSnapshot ? ClientFoodRules.effectiveCommon() : SOLValheim.Config.common).drinkSlotFoodEffectivenessBonus);
            var drink = resolveFood(DrinkSlot.item);
            if (drink != null)
                total += drink.getHearts();
        }

        return total;
    }

    public float getRegenSpeed()
    {
        float foodRegen = 0f;
        for (var item : ItemEntries)
        {
            var food = resolveFood(item.item);
            if (food != null)
                foodRegen += food.getHealthRegen();
        }

        float regen = 0.25f + foodRegen;
        if (DrinkSlot != null)
        {
            regen = 0.25f + foodRegen * (1.0f + (serverSnapshot ? ClientFoodRules.effectiveCommon() : SOLValheim.Config.common).drinkSlotFoodEffectivenessBonus);
            var drink = resolveFood(DrinkSlot.item);
            if (drink != null)
                regen += drink.getHealthRegen();
        }

        return regen;
    }

    public CompoundTag save(CompoundTag tag) {
        tag.putInt("data_version", DATA_VERSION);
        int count = 0;
        tag.putInt("max_slots", MaxItemSlots);
        for (var item : ItemEntries)
        {
            var registryName = item.item.getItem().arch$registryName();
            if (registryName == null)
                continue;

            tag.putString("id" + count, registryName.toString());
            CompoundTag stackData = item.item.getTag();
            if (stackData != null)
                tag.put("data" + count, stackData.copy());
            tag.putInt("ticks" + count, item.ticksLeft);
            count++;
        }
        tag.putInt("count", count);

        if (DrinkSlot != null)
        {
            var registryName = DrinkSlot.item.getItem().arch$registryName();
            if (registryName != null) {
                tag.putString("drink", registryName.toString());
                CompoundTag stackData = DrinkSlot.item.getTag();
                if (stackData != null)
                    tag.put("drinkData", stackData.copy());
                tag.putInt("drinkticks", DrinkSlot.ticksLeft);
            }
        }

        return tag;
    }

    public static ValheimFoodData read(CompoundTag tag) {
        return read(tag, false);
    }

    public static ValheimFoodData readServerSnapshot(CompoundTag tag) {
        return read(tag, true);
    }

    private static ValheimFoodData read(CompoundTag tag, boolean serverSnapshot) {
        var instance = new ValheimFoodData();
        instance.serverSnapshot = serverSnapshot;
        if (tag == null)
            return instance;

        // Version 0/1 data uses the same food/tick fields. Reading it through
        // this path transparently migrates it when the player is next saved.
        int version = tag.getInt("data_version");
        instance.MaxItemSlots = serverSnapshot && tag.contains("max_slots", 99)
                ? Math.max(2, Math.min(5, tag.getInt("max_slots")))
                : sol_valheim$configuredMaxSlots();
        int size = Math.max(0, Math.min(16, tag.getInt("count")));
        for (int count = 0; count < size; count++)
        {
            var stack = sol_valheim$readStack(tag.getString("id" + count), tag, "data" + count);
            if (stack == null)
                continue;

            int ticks = tag.getInt("ticks" + count);
            var eaten = new EatenFoodItem(stack, ticks);
            eaten.clientSnapshot = serverSnapshot;
            if (ticks <= 0 || !instance.sol_valheim$isValidFoodEntry(eaten)
                    || stack.getUseAnimation() == UseAnim.DRINK)
                continue;
            var existing = instance.getEatenFood(stack);
            if (existing == null)
                instance.ItemEntries.add(eaten);
            else if (ticks > existing.ticksLeft)
                existing.ticksLeft = ticks;
        }
        instance.sol_valheim$trimToCapacity();

        String drink = tag.getString("drink");
        int drinkTicks = tag.getInt("drinkticks");
        if (!drink.isBlank() && drinkTicks > 0)
        {
            String drinkDataKey = tag.contains("drinkData")
                    ? "drinkData"
                    : (tag.contains("drinkData" + size) ? "drinkData" + size : null);
            ItemStack stack = sol_valheim$readStack(drink, tag, drinkDataKey);
            if (stack != null && stack.getUseAnimation() == UseAnim.DRINK) {
                var eaten = new EatenFoodItem(stack, drinkTicks);
                eaten.clientSnapshot = serverSnapshot;
                if (instance.sol_valheim$isValidFoodEntry(eaten))
                    instance.DrinkSlot = eaten;
            }
        }

        return instance;
    }

    private static ItemStack sol_valheim$readStack(String idString, CompoundTag tag, String dataKey) {
        ResourceLocation id = ResourceLocation.tryParse(idString);
        if (id == null)
            return null;

        #if PRE_CURRENT_MC_1_19_2
        var item = Registry.ITEM.get(id);
        #elif POST_CURRENT_MC_1_20_1
        var item = BuiltInRegistries.ITEM.get(id);
        #endif

        if (item == null || item == Items.AIR)
            return null;

        var stack = new ItemStack(item, 1);
        if (dataKey != null && tag.contains(dataKey))
            stack.setTag(tag.getCompound(dataKey).copy());
        return stack;
    }

    private void sol_valheim$sortEntries() {
        ItemEntries.sort(Comparator.comparingInt(a -> a.ticksLeft));
    }

    /** Stable order; preserve the longest remaining distinct meals on capacity reduction. */
    private void sol_valheim$trimToCapacity() {
        sol_valheim$sortEntries();
        int excess = ItemEntries.size() - MaxItemSlots;
        if (excess > 0)
            ItemEntries.subList(0, excess).clear();
    }

    private void sol_valheim$sanitizeMaxSlots() {
        if (!serverSnapshot)
            MaxItemSlots = sol_valheim$configuredMaxSlots();
    }

    private static int sol_valheim$configuredMaxSlots() {
        if (SOLValheim.Config == null || SOLValheim.Config.common == null)
            return 3;
        return Math.max(2, Math.min(5, SOLValheim.Config.common.maxSlots));
    }

    private boolean sol_valheim$isValidFoodEntry(EatenFoodItem entry) {
        return entry != null
                && entry.item != null
                && !entry.item.isEmpty()
                && !entry.item.is(Items.AIR)
                && !entry.item.is(Items.ROTTEN_FLESH)
                && resolveFood(entry.item) != null;
    }

    public static class EatenFoodItem {
        public ItemStack item;
        public int ticksLeft;
        private boolean clientSnapshot;

        public ModConfig.Common.FoodConfig foodConfig() {
            return clientSnapshot ? ModConfig.getClientFoodConfig(item) : ModConfig.getFoodConfig(item);
        }

        public boolean canEatEarly() {
            var config = foodConfig();
            if (config == null)
                return false;
            return ticksLeft <= config.getReEatThresholdTicks();
        }

        public int getReEatThresholdTicks() {
            var config = foodConfig();
            return config == null ? 0 : config.getReEatThresholdTicks();
        }

        public EatenFoodItem(ItemStack item, int ticksLeft)
        {
            this.item = item.copy();
            this.item.setCount(1);
            this.ticksLeft = ticksLeft;
        }

        public EatenFoodItem(EatenFoodItem eaten)
        {
            this(eaten.item, eaten.ticksLeft);
            this.clientSnapshot = eaten.clientSnapshot;
        }
    }
}
