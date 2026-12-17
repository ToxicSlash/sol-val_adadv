package vice.sol_valheim.fabric;

import com.mojang.authlib.GameProfile;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import io.netty.buffer.Unpooled;
import vice.sol_valheim.DietConfig;
import vice.sol_valheim.DietSync;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CakeBlock;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import vice.sol_valheim.ConsumptionSystem;
import vice.sol_valheim.FoodSync;
import vice.sol_valheim.DietCategory;
import vice.sol_valheim.DietEffects;
import vice.sol_valheim.accessors.DietDataAccessor;
import vice.sol_valheim.ModConfig;
import vice.sol_valheim.SOLValheim;
import vice.sol_valheim.accessors.PlayerEntityMixinDataAccessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.UUID;

/** Opt-in detached server player probe; packet listener exists but no remote client or player-list registration. */
final class PlayerConsumptionRegression {
    private static final Logger LOG = LoggerFactory.getLogger("sol_valheim/player_regression");
    private PlayerConsumptionRegression() {}
    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static final class FixturePlayer extends ServerPlayer {
        FixturePlayer(MinecraftServer server) {
            this(server, true);
        }

        FixturePlayer(MinecraftServer server, boolean attachListener) {
            super(server, server.overworld(),
                    new GameProfile(UUID.fromString("3cbd836e-1659-4b9c-b4fd-199ac9c963c0"), "SOLFixture"));
            if (attachListener)
                attachListener(server);
        }

        void attachListener(MinecraftServer server) {
            // Normal listener with an unopened connection; no remote client.
            new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), this);
        }

        void tickServerPlayer() {
            // Dedicated server scheduling separates ServerPlayer.tick from
            // the player simulation reached via its packet listener.
            tick();
            doTick();
        }

        void finishUse() {
            super.completeUsingItem();
        }
    }

    private static void expectRejected(Runnable decode, String description) {
        boolean rejected = false;
        try {
            decode.run();
        } catch (RuntimeException invalid) {
            rejected = true;
        }
        require(rejected, description);
    }

    private static void verifyHandshakeCodec() {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buf.writeVarInt(2);
            buf.writeUtf("fabric-api");
            buf.writeUtf("0.92.11+1.20.1");
            buf.writeUtf("sol_valheim");
            buf.writeUtf("1.1.3");
            require(MultiplayerCompatGuard.readModMap(buf).equals(java.util.Map.of(
                    "fabric-api", "0.92.11+1.20.1", "sol_valheim", "1.1.3")),
                    "valid login mod map unchanged");
            buf.clear();
            buf.writeVarInt(2);
            for (int i = 0; i < 2; i++) {
                buf.writeUtf("sol_valheim");
                buf.writeUtf("1.1." + i);
            }
            expectRejected(() -> MultiplayerCompatGuard.readModMap(buf), "duplicate IDs cannot overwrite first version");
            buf.clear();
            buf.writeVarInt(0);
            buf.writeByte(1);
            expectRejected(() -> MultiplayerCompatGuard.readModMap(buf), "trailing response bytes rejected");
            buf.clear();
            buf.writeVarInt(4097);
            expectRejected(() -> MultiplayerCompatGuard.readModMap(buf), "oversized mod count rejected");
            buf.clear();
            buf.writeVarInt(1);
            buf.writeUtf("sol_valheim");
            expectRejected(() -> MultiplayerCompatGuard.readModMap(buf), "truncated version rejected");
            buf.clear();
            buf.writeVarInt(1);
            buf.writeUtf("sol_valheim");
            buf.writeUtf("bad\nversion");
            expectRejected(() -> MultiplayerCompatGuard.readModMap(buf), "control characters cannot reach mismatch logs");
            buf.clear();
            buf.writeVarInt(2);
            require(MultiplayerCompatGuard.readQueryProtocol(buf) == 2, "valid protocol query");
            buf.clear();
            buf.writeVarInt(1);
            require(MultiplayerCompatGuard.readQueryProtocol(buf) == 1, "old protocol reaches existing version policy");
            buf.clear();
            buf.writeVarInt(2);
            buf.writeByte(0);
            expectRejected(() -> MultiplayerCompatGuard.readQueryProtocol(buf), "trailing query bytes rejected");
        } finally {
            buf.release();
        }
    }

    /** Actual legacy config and installed food JARs, no fixture balance edits. */
    static void runInstalledConfig(MinecraftServer server) {
        var common = SOLValheim.Config.common;
        require(common != null && common.dietSystem != null && common.dietBlessings != null
                && common.foodConfigs != null && common.foodOverrides != null
                && common.namespaceFoodRules != null, "legacy config retains fields and receives new defaults");
        require(common.maxSlots >= 2 && common.maxSlots <= 5, "installed stomach capacity supported");
        require(!DietConfig.toJson().isBlank() && DietConfig.get("minecraft:apple") != null,
                "diet mappings loaded or created on legacy configuration");
        LOG.info("SOL_INSTALLED_CONFIG_CASE legacy_rules slots={} legacyOverrides={} exactOverrides={} dietMax={}",
                common.maxSlots, common.foodConfigs.size(), common.foodOverrides.size(), DietConfig.maxPoints());
        for (String id : new String[]{"minecraft:golden_apple", "farmersdelight:stuffed_potato", "mynethersdelight:cooked_loin"}) {
            var itemId = new net.minecraft.resources.ResourceLocation(id);
            var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(itemId);
            require(item != Items.AIR && item.isEdible(), "installed food registered: " + id);
            var stack = new ItemStack(item, 2);
            var food = ModConfig.getFoodConfig(stack);
            var mapping = DietConfig.get(id);
            require(food != null && food.getTime() > 0 && mapping != null && mapping.category() != null,
                    "installed food and diet rules: " + id);
            var player = new FixturePlayer(server);
            var accessor = (PlayerEntityMixinDataAccessor) (ServerPlayer) player;
            var stomach = accessor.sol_valheim$getFoodData();
            var diet = ((DietDataAccessor) (ServerPlayer) player).sol_valheim$getDietData();
            long before = accessor.sol_valheim$getFoodCompletionSequence();
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            player.startUsingItem(InteractionHand.MAIN_HAND);
            require(player.isUsingItem(), "installed food starts normal use: " + id);
            player.finishUse();
            require(accessor.sol_valheim$getFoodCompletionSequence() == before + 1
                    && stomach.getEatenFood(new ItemStack(item)) != null
                    && diet.getPoints(mapping.category()) == Math.min(DietConfig.maxPoints(), Math.max(1, mapping.points)),
                    "one real food completion and exact mapped diet award: " + id);
            if (item == Items.GOLDEN_APPLE)
                require(player.hasEffect(net.minecraft.world.effect.MobEffects.ABSORPTION)
                        && player.hasEffect(net.minecraft.world.effect.MobEffects.REGENERATION),
                        "native golden apple effects survive SOL");
            LOG.info("SOL_INSTALLED_CONFIG_CASE {} points={} nutrition={} duration={}", id,
                    diet.getPoints(mapping.category()), food.nutrition, food.getTime());
        }
        // The old KubeJS script is absent from this disposable runtime, including
        // its scoreboard objectives. Exercise both native tiers and the purge via food.
        var nativePlayer = new FixturePlayer(server);
        var nativeDiet = ((DietDataAccessor) (ServerPlayer) nativePlayer).sol_valheim$getDietData();
        for (var category : DietCategory.values())
            require(nativePlayer.getScoreboard().getObjective(category.legacyScoreboard) == null,
                    "native-only fixture has no legacy diet objectives");
        require(nativePlayer.getScoreboard().getObjective(vice.sol_valheim.DietSystem.LEGACY_TIMER_OBJECTIVE) == null,
                "native-only fixture has no legacy timer objective");
        nativePlayer.eat(server.overworld(), new ItemStack(Items.GOLDEN_APPLE));
        int first = Math.min(DietConfig.maxPoints(), DietConfig.get("minecraft:golden_apple").points);
        require(nativeDiet.getPoints(DietCategory.COMBAT) == first
                && nativePlayer.hasEffect(DietEffects.primary(DietCategory.COMBAT)),
                "native food grants first blessing without legacy script");
        nativePlayer.eat(server.overworld(), new ItemStack(Items.ENCHANTED_GOLDEN_APPLE));
        int total = Math.min(DietConfig.maxPoints(), first + DietConfig.get("minecraft:enchanted_golden_apple").points);
        require(nativeDiet.getPoints(DietCategory.COMBAT) == total
                && total >= DietConfig.bonusAtPoints()
                && nativePlayer.getEffect(DietEffects.primary(DietCategory.COMBAT)).getAmplifier() == 1
                && nativePlayer.hasEffect(DietEffects.bonus(DietCategory.COMBAT)),
                "native food grants greater blessing without legacy script");
        nativePlayer.eat(server.overworld(), new ItemStack(Items.ROTTEN_FLESH));
        require(!nativeDiet.hasAny() && !nativePlayer.hasEffect(DietEffects.primary(DietCategory.COMBAT))
                && !nativePlayer.hasEffect(DietEffects.bonus(DietCategory.COMBAT)),
                "native rotten flesh clears both blessings without legacy script");
        LOG.info("SOL_INSTALLED_CONFIG_CASE native_only_blessings first={} greater={} purge=true", first, total);
        LOG.info("SOL_INSTALLED_CONFIG_PASS");
    }


    private record NativeModifier(String attribute, String uuid, double ordinary, double greater,
                                  net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation operation) {}

    private static void checkNativeModifier(ServerPlayer player, NativeModifier expected, double amount) {
        var id = new net.minecraft.resources.ResourceLocation(expected.attribute());
        var attribute = net.minecraft.core.registries.BuiltInRegistries.ATTRIBUTE.getOptional(id)
                .orElseThrow(() -> new IllegalStateException("Installed attribute not registered: " + id));
        var instance = player.getAttribute(attribute);
        require(instance != null, "Installed attribute not attached to player: " + id);
        var modifier = instance.getModifier(UUID.fromString(expected.uuid()));
        if (Math.abs(amount) < 0.0000001) {
            require(modifier == null, "No inactive diet modifier on " + id);
        } else {
            require(modifier != null && Math.abs(modifier.getAmount() - amount) < 0.0000001
                    && modifier.getOperation() == expected.operation(),
                    "Exact native diet modifier on " + id + " expected " + amount);
        }
    }

    static void runInstalledAttributes(MinecraftServer server) {
        var cfg = SOLValheim.Config.common.dietBlessings;
        var add = net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADDITION;
        var multiply = net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.MULTIPLY_BASE;
        var modifiers = java.util.Map.of(
                DietCategory.COMBAT, java.util.List.of(
                        new NativeModifier("minecraft:generic.attack_damage", "cb515903-6df7-4367-88f2-2b9e49bf78af", cfg.warriorsAttackDamage, 2 * cfg.warriorsAttackDamage, add),
                        new NativeModifier("minecraft:generic.attack_speed", "9ee97a37-9f0c-46db-8c9d-ea64b7fa4f7a", cfg.warriorsAttackSpeed, 2 * cfg.warriorsAttackSpeed, add),
                        new NativeModifier("zenith_attributes:healing_received", "b5ac0264-ef05-4425-8767-25e8e9851721", 0, cfg.greaterWarriorsHealingReceived, add),
                        new NativeModifier("obscure_api:critical_hit", "8c2d890f-ffdb-40de-9a24-8840b4a58377", 0, cfg.greaterWarriorsCriticalHit, add)),
                DietCategory.BUILDING, java.util.List.of(
                        new NativeModifier("reach-entity-attributes:reach", "727937d9-7779-44c9-ae1d-3c38614b0575", cfg.buildersReach, 2 * cfg.buildersReach, add),
                        new NativeModifier("doublejumpattribute:doublejumpattribute", "e0d58ef2-5ecd-4c44-a41c-11635047eec1", 0, cfg.greaterBuildersDoubleJump, add),
                        new NativeModifier("bettertrims:item_magnet", "de12a250-c5fb-4cf2-9425-2bb82b30974a", 0, cfg.greaterBuildersItemMagnet, add)),
                DietCategory.MINING, java.util.List.of(
                        new NativeModifier("zenith_attributes:mining_speed", "de07647d-4faa-4a95-b5f1-b1362712fb76", cfg.minersMiningSpeed, 2 * cfg.minersMiningSpeed, add),
                        new NativeModifier("bettertrims:fortune", "a2d9987e-1dd3-43be-8168-d1fede7b224d", 0, cfg.greaterMinersFortune, add),
                        new NativeModifier("bettertrims:miners_rush", "1de98e54-2dd1-445c-8f72-33b278d9075b", 0, cfg.greaterMinersRush, add)),
                DietCategory.ADVENTURING, java.util.List.of(
                        new NativeModifier("minecraft:generic.movement_speed", "20ab0528-ad69-4bd4-93b3-b7b3c0f6ea51", cfg.wayfarersMovementSpeed, 2 * cfg.wayfarersMovementSpeed, multiply),
                        new NativeModifier("minecraft:generic.luck", "4263c81c-dc03-41f3-8839-d7ea21dd091a", cfg.wayfarersLuck, 2 * cfg.wayfarersLuck, add),
                        new NativeModifier("zenith_attributes:dodge_chance", "c8e26a84-8132-42fb-b53f-421c43359b0e", 0, cfg.greaterWayfarersDodgeChance, add),
                        new NativeModifier("bettertrims:swim_speed", "e2e5dd84-1aba-4602-a30e-cf690dbef433", 0, cfg.greaterWayfarersSwimSpeed, add)));
        var player = new FixturePlayer(server);
        var diet = ((DietDataAccessor) (ServerPlayer) player).sol_valheim$getDietData();
        int threshold = DietConfig.bonusAtPoints();
        require(threshold > 1 && threshold <= DietConfig.maxPoints(), "both native blessing tiers reachable");
        for (var category : DietCategory.values())
            diet.setPoints(category, threshold - 1);
        vice.sol_valheim.DietSystem.refreshAllEffects(player, diet);
        for (var category : DietCategory.values()) {
            require(player.hasEffect(DietEffects.primary(category)) && !player.hasEffect(DietEffects.bonus(category)),
                    "ordinary native blessing " + category.id);
            for (var expected : modifiers.get(category))
                checkNativeModifier(player, expected, expected.ordinary());
            diet.setPoints(category, threshold);
        }
        vice.sol_valheim.DietSystem.refreshAllEffects(player, diet);
        for (var category : DietCategory.values()) {
            require(player.hasEffect(DietEffects.bonus(category)), "greater native blessing " + category.id);
            for (var expected : modifiers.get(category))
                checkNativeModifier(player, expected, expected.greater());
            LOG.info("SOL_INSTALLED_ATTRIBUTE_CASE {} modifiers={}", category.id, modifiers.get(category).size());
        }
        vice.sol_valheim.DietSystem.purge(player, diet, false);
        for (var category : DietCategory.values()) {
            require(!player.hasEffect(DietEffects.primary(category)) && !player.hasEffect(DietEffects.bonus(category)),
                    "purged native blessing " + category.id);
            for (var expected : modifiers.get(category))
                checkNativeModifier(player, expected, 0);
        }
        LOG.info("SOL_INSTALLED_ATTRIBUTE_CASE purge");
        LOG.info("SOL_INSTALLED_ATTRIBUTE_PASS");
    }


    private static ItemStack registeredStack(String id) {
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(new net.minecraft.resources.ResourceLocation(id));
        require(item != Items.AIR, "Installed fixture item registered: " + id);
        return new ItemStack(item);
    }

    private static void useAndFinish(FixturePlayer player, ItemStack stack, String id) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var result = stack.getItem().use(player.level(), player, InteractionHand.MAIN_HAND);
        require(result.getResult().consumesAction() && player.isUsingItem(),
                "Native use starts consumption: " + id);
        player.finishUse();
        require(!player.isUsingItem(), "Use completes: " + id);
    }

    /** Actual provider item use/finish, not direct calls into SOL's commit hook. */
    static void runProviderFood(MinecraftServer server) {
        for (String id : new String[]{"farmersdelight:bone_broth", "farmersdelight:hot_cocoa",
                "vinery:red_grapejuice", "bountifulfares:black_tea_bottle",
                "farm_and_charm:nettle_tea_cup", "brewinandchewin:beer"}) {
            var player = new FixturePlayer(server);
            var stack = registeredStack(id);
            var original = stack.copy();
            var stomach = ((PlayerEntityMixinDataAccessor) (ServerPlayer) player).sol_valheim$getFoodData();
            var diet = ((DietDataAccessor) (ServerPlayer) player).sol_valheim$getDietData();
            require(stack.getUseAnimation() == net.minecraft.world.item.UseAnim.DRINK
                    && ModConfig.getFoodConfig(stack) != null, "Tracked drink rules: " + id);
            useAndFinish(player, stack, id);
            require(stomach.DrinkSlot != null && ItemStack.isSameItemSameTags(stomach.DrinkSlot.item, original)
                    && stomach.ItemEntries.isEmpty(), "One separate drink slot with original item: " + id);
            require(stomach.DrinkSlot.ticksLeft == ModConfig.getFoodConfig(original).getTime(),
                    "Exact configured drink duration: " + id);
            require(!ItemStack.isSameItemSameTags(player.getMainHandItem(), original),
                    "Native survival container or consumption: " + id);
            var mapping = DietConfig.get(id);
            if (mapping == null)
                require(!diet.hasAny(), "Unmapped drink does not award points: " + id);
            else
                require(diet.getPoints(mapping.category()) == Math.min(DietConfig.maxPoints(), mapping.points),
                        "Mapped drink awards once: " + id);
            LOG.info("SOL_PROVIDER_FOOD_CASE {} container={}", id, player.getMainHandItem().getItem());
        }

        // Potions share item identity but their native effects and saved stack
        // NBT differ. SOL's configured drink values remain item-based.
        for (var potion : new net.minecraft.world.item.alchemy.Potion[]{
                net.minecraft.world.item.alchemy.Potions.SWIFTNESS, net.minecraft.world.item.alchemy.Potions.NIGHT_VISION}) {
            var player = new FixturePlayer(server);
            var stack = net.minecraft.world.item.alchemy.PotionUtils.setPotion(new ItemStack(Items.POTION), potion);
            var original = stack.copy();
            var stomach = ((PlayerEntityMixinDataAccessor) (ServerPlayer) player).sol_valheim$getFoodData();
            useAndFinish(player, stack, "potion variant");
            require(player.getMainHandItem().is(Items.GLASS_BOTTLE)
                    && stomach.DrinkSlot != null && ItemStack.isSameItemSameTags(stomach.DrinkSlot.item, original),
                    "Potion variant and glass bottle preserved");
            for (var effect : potion.getEffects())
                require(player.hasEffect(effect.getEffect()), "Native potion variant effect survives");
            var saved = stomach.save(new CompoundTag());
            var restored = vice.sol_valheim.ValheimFoodData.read(saved);
            require(restored.DrinkSlot != null && ItemStack.isSameItemSameTags(restored.DrinkSlot.item, original),
                    "Potion variant NBT roundtrips");
            saved.getCompound("drinkData").putString("fixture_mutation", "snapshot");
            require(ItemStack.isSameItemSameTags(stomach.DrinkSlot.item, original)
                    && ItemStack.isSameItemSameTags(restored.DrinkSlot.item, original),
                    "Stomach save/read must not share mutable NBT");
        }
        LOG.info("SOL_PROVIDER_FOOD_CASE potion_variants");
        for (var item : new net.minecraft.world.item.Item[]{Items.SPLASH_POTION, Items.LINGERING_POTION}) {
            var player = new FixturePlayer(server);
            var stack = new ItemStack(item);
            require(ModConfig.getFoodConfig(stack) == null, "Thrown potion is not a stomach drink");
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            var result = item.use(player.level(), player, InteractionHand.MAIN_HAND);
            require(result.getResult().consumesAction() && !player.isUsingItem()
                    && !((PlayerEntityMixinDataAccessor) (ServerPlayer) player).sol_valheim$getFoodData().hasActiveFood(),
                    "Throwable potion still uses native throw path");
        }
        LOG.info("SOL_PROVIDER_FOOD_CASE throwable_potions");
        // Older My Nether's Delight exposed ghasmati as a mapped nonfood;
        // the installed version may rename/remove it. Test the failure mode
        // independently of that registry change with a deliberately mapped stick.
        try {
            require(DietConfig.applySynced("{\"foods\":[{\"id\":\"minecraft:stick\",\"diet\":\"building\",\"points\":3}]}"),
                    "Synthetic mapped ingredient tooltip fixture");
            var ingredient = new ItemStack(Items.STICK);
            require(DietConfig.getTooltip("minecraft:stick") != null
                    && ModConfig.getFoodConfig(ingredient) == null, "Mapping alone does not make an ingredient edible");
            var tooltip = new java.util.ArrayList<net.minecraft.network.chat.Component>();
            SOLValheim.addTooltip(ingredient, net.minecraft.world.item.TooltipFlag.Default.NORMAL, tooltip);
            require(tooltip.isEmpty(), "Nonfood mapping does not promise unearned diet bonus");
        } finally {
            DietConfig.clearSynced();
        }
        LOG.info("SOL_PROVIDER_FOOD_CASE nonfood_tooltip");
        var healing = new FixturePlayer(server);
        var shard = registeredStack("aether:ambrosium_shard");
        require(ModConfig.getFoodConfig(shard) == null, "Ambrosium is a native healing utility, not a meal");
        healing.setHealth(1f);
        useAndFinish(healing, shard, "ambrosium shard");
        require(healing.getHealth() > 1f
                && !((PlayerEntityMixinDataAccessor) (ServerPlayer) healing).sol_valheim$getFoodData().hasActiveFood()
                && !((DietDataAccessor) (ServerPlayer) healing).sol_valheim$getDietData().hasAny(),
                "Native ambrosium healing remains outside SOL food/diet");
        LOG.info("SOL_PROVIDER_FOOD_CASE ambrosium");
        LOG.info("SOL_PROVIDER_FOOD_PASS");
    }


    /** Compare old two-independent-conditions schedule against actual owner callbacks. */
    private static void verifySnapshotBudget(MinecraftServer server) {
        var cfg = SOLValheim.Config.common;
        int oldSlots = cfg.maxSlots;
        int oldInterval = cfg.stomachSafetySyncSeconds;
        try {
            cfg.maxSlots = 5;
            cfg.stomachSafetySyncSeconds = 1;
            var player = new FixturePlayer(server);
            var stomach = ((PlayerEntityMixinDataAccessor) (ServerPlayer) player).sol_valheim$getFoodData();
            var items = new net.minecraft.world.item.Item[]{Items.APPLE, Items.BREAD, Items.CARROT, Items.BAKED_POTATO, Items.COOKED_BEEF};
            for (int i = 0; i < items.length; i++) {
                var stack = new ItemStack(items[i]);
                stomach.eatItem(stack);
                stomach.getEatenFood(stack).ticksLeft = (i + 1) * 20;
            }
            stomach.eatItem(new ItemStack(Items.HONEY_BOTTLE));
            stomach.DrinkSlot.ticksLeft = 160;
            require(stomach.ItemEntries.size() == 5, "snapshot benchmark has five meals");
            long[] observed = {0, 0};
            long previousCount = 0, previousBytes = 0;
            SOLValheim.setFoodSyncSender((target, data) -> {
                require(target == player, "snapshot benchmark recipient");
                observed[0]++;
                observed[1] += snapshotBytes(data);
            });
            for (int tick = 1; tick <= 160; tick++) {
                int before = stomach.ItemEntries.size() + (stomach.DrinkSlot == null ? 0 : 1);
                long beforePackets = observed[0];
                player.tickCount = tick;
                player.tickServerPlayer();
                int after = stomach.ItemEntries.size() + (stomach.DrinkSlot == null ? 0 : 1);
                boolean changed = before != after;
                boolean safety = tick % 20 == 0 && after > 0;
                int previous = (changed ? 1 : 0) + (safety ? 1 : 0);
                previousCount += previous;
                if (previous > 0)
                    previousBytes += (long) previous * snapshotBytes(stomach);
                require(observed[0] - beforePackets == (changed || safety ? 1 : 0),
                        "exactly one snapshot on a changed or safety tick: " + tick);
                for (int i = 0; i < items.length; i++) {
                    var entry = stomach.getEatenFood(new ItemStack(items[i]));
                    int remaining = (i + 1) * 20 - tick;
                    require(remaining <= 0 ? entry == null : entry != null && entry.ticksLeft == remaining,
                            "snapshot benchmark meal countdown " + i + " tick " + tick);
                }
                require(tick == 160 ? stomach.DrinkSlot == null :
                        stomach.DrinkSlot != null && stomach.DrinkSlot.ticksLeft == 160 - tick,
                        "snapshot benchmark drink countdown");
            }
            require(previousCount == 13 && observed[0] == 8 && observed[1] < previousBytes,
                    "five coincident requests removed without missing corrections");
            LOG.info("SOL_SNAPSHOT_BUDGET ticks=160 previous_requests={} actual_requests={} previous_nbt_bytes={} actual_nbt_bytes={}",
                    previousCount, observed[0], previousBytes, observed[1]);
            LOG.info("SOL_PLAYER_CASE_PASS snapshot_budget");
        } finally {
            FoodSync.initServer();
            cfg.maxSlots = oldSlots;
            cfg.stomachSafetySyncSeconds = oldInterval;
        }
    }

    private static int snapshotBytes(vice.sol_valheim.ValheimFoodData data) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeNbt(data.save(new CompoundTag()));
            return buffer.readableBytes();
        } finally {
            buffer.release();
        }
    }

    static void run(MinecraftServer server) {
        int slots = SOLValheim.Config.common.maxSlots;
        try {
            SOLValheim.Config.common.maxSlots = 2;
            var player = new FixturePlayer(server);
            var accessor = (PlayerEntityMixinDataAccessor) (ServerPlayer) player;
            var stomach = accessor.sol_valheim$getFoodData();
            var apple = new ItemStack(Items.APPLE, 2);
            var bread = new ItemStack(Items.BREAD, 2);
            long before = accessor.sol_valheim$getFoodCompletionSequence();
            player.eat(server.overworld(), apple);
            require(apple.getCount() == 1 && stomach.getEatenFood(apple) != null,
                    "survival eat consumes exactly one apple and records stomach");
            require(accessor.sol_valheim$getFoodCompletionSequence() == before + 1, "one eat callback");
            player.eat(server.overworld(), apple);
            require(apple.getCount() == 1 && accessor.sol_valheim$getFoodCompletionSequence() == before + 1,
                    "rejected repeat does not consume or commit");
            player.eat(server.overworld(), bread);
            require(bread.getCount() == 1 && stomach.ItemEntries.size() == 2, "second food fills stomach");
            var carrot = new ItemStack(Items.CARROT, 2);
            player.eat(server.overworld(), carrot);
            require(carrot.getCount() == 2 && stomach.getEatenFood(carrot) == null, "full stomach rejects third");
            LOG.info("SOL_PLAYER_CASE_PASS eat_and_reject");
            require(ConsumptionSystem.canConsume(player, new ItemStack(Items.BOW))
                    && ConsumptionSystem.canConsume(player, new ItemStack(Items.SHIELD)),
                    "untracked equipment allowed even with full stomach");
            LOG.info("SOL_PLAYER_CASE_PASS untracked_use_gate");

            var milk = new ItemStack(Items.MILK_BUCKET);
            player.setItemInHand(InteractionHand.MAIN_HAND, milk);
            player.startUsingItem(InteractionHand.MAIN_HAND);
            require(player.isUsingItem(), "milk use starts");
            player.stopUsingItem();
            require(stomach.DrinkSlot == null && player.getMainHandItem().is(Items.MILK_BUCKET),
                    "interrupted milk use neither commits nor consumes");
            LOG.info("SOL_PLAYER_CASE_PASS interrupted_drink");
            long beforeMilk = accessor.sol_valheim$getFoodCompletionSequence();
            player.startUsingItem(InteractionHand.MAIN_HAND);
            player.finishUse();
            require(player.getMainHandItem().is(Items.BUCKET) && stomach.DrinkSlot != null,
                    "actual non-eat milk completion returns bucket and records separate drink slot");
            require(accessor.sol_valheim$getFoodCompletionSequence() == beforeMilk,
                    "non-eat milk must not take nested Player.eat path");
            require(!ConsumptionSystem.commit(player, new ItemStack(Items.MILK_BUCKET)), "fresh drink rejects repeat");
            require(stomach.ItemEntries.size() == 2, "drink leaves food intact");
            LOG.info("SOL_PLAYER_CASE_PASS drink_completion");
            var rotten = new ItemStack(Items.ROTTEN_FLESH, 2);
            player.eat(server.overworld(), rotten);
            require(rotten.getCount() == 1 && !stomach.hasActiveFood(), "actual rotten flesh eat purges stomach");
            LOG.info("SOL_PLAYER_CASE_PASS purge");
            // Honey is both edible and DRINK. Under a permissive threshold
            // a second commit would succeed; count sync requests rather than
            // relying on diet's same-tick deduplication.
            var honey = new ItemStack(Items.HONEY_BOTTLE);
            var honeyConfig = ModConfig.getFoodConfig(honey);
            require(honeyConfig != null, "honey has a SOL food config");
            float previousThreshold = honeyConfig.reEatPercentage;
            int[] syncs = {0};
            try {
                honeyConfig.reEatPercentage = 1.0f;
                SOLValheim.setFoodSyncSender((target, snapshot) -> {
                    require(target == player, "unexpected sync recipient");
                    syncs[0]++;
                });
                long beforeHoney = accessor.sol_valheim$getFoodCompletionSequence();
                player.setItemInHand(InteractionHand.OFF_HAND, honey);
                player.startUsingItem(InteractionHand.OFF_HAND);
                require(player.isUsingItem(), "offhand honey use starts");
                player.finishUse();
                require(player.getOffhandItem().is(Items.GLASS_BOTTLE), "honey returns glass bottle");
                require(stomach.DrinkSlot != null && stomach.DrinkSlot.item.is(Items.HONEY_BOTTLE),
                        "honey records drink slot");
                require(ConsumptionSystem.canConsume(player, new ItemStack(Items.HONEY_BOTTLE)),
                        "permissive threshold really allows duplicate commit");
                require(accessor.sol_valheim$getFoodCompletionSequence() == beforeHoney + 1,
                        "edible drink enters nested food completion exactly once");
                require(syncs[0] == 1, "edible drink commits and requests sync exactly once");
                LOG.info("SOL_PLAYER_CASE_PASS nested_edible_drink_once");
            } finally {
                honeyConfig.reEatPercentage = previousThreshold;
                FoodSync.initServer();
            }
            player.eat(server.overworld(), new ItemStack(Items.APPLE));
            var appleEntry = stomach.getEatenFood(new ItemStack(Items.APPLE));
            require(appleEntry != null, "apple recorded before ticking");
            appleEntry.ticksLeft = 5;
            stomach.DrinkSlot.ticksLeft = 5;

            // Keep a known valid saved diet even if the default apple mapping
            // changes. Remove the vanilla active-effect list so the test proves
            // SOL actually restores transient effects from persisted diet data.
            var diet = ((DietDataAccessor) (ServerPlayer) player).sol_valheim$getDietData();
            diet.clear();
            diet.setPoints(DietCategory.COMBAT, 1);
            diet.setDecayTicks(DietCategory.COMBAT, 100);
            var saved = player.saveWithoutId(new CompoundTag());
            saved.remove("ActiveEffects");
            var restored = new FixturePlayer(server, false);
            require(restored.connection == null, "pre-login player has no listener");
            restored.load(saved);
            var loadedStomach = ((PlayerEntityMixinDataAccessor) (ServerPlayer) restored).sol_valheim$getFoodData();
            var loadedDiet = ((DietDataAccessor) (ServerPlayer) restored).sol_valheim$getDietData();
            require(loadedDiet.getPoints(DietCategory.COMBAT) == 1
                    && loadedDiet.getDecayTicks(DietCategory.COMBAT) == 100,
                    "pre-login NBT restores diet points and timer without packet callbacks");
            var loadedApple = loadedStomach.getEatenFood(new ItemStack(Items.APPLE));
            require(loadedApple != null && loadedApple.ticksLeft == 5
                    && loadedStomach.DrinkSlot != null && loadedStomach.DrinkSlot.ticksLeft == 5,
                    "food and drink timers survive player save/load");
            require(!restored.hasEffect(DietEffects.primary(DietCategory.COMBAT)),
                    "diet blessing not restored before network listener");
            restored.attachListener(server);
            restored.tickServerPlayer();
            require(restored.hasEffect(DietEffects.primary(DietCategory.COMBAT)),
                    "first player simulation restores persisted diet blessing");
            LOG.info("SOL_PLAYER_CASE_PASS prelogin_diet_restore");
            require(loadedApple.ticksLeft == 4 && loadedStomach.DrinkSlot.ticksLeft == 4
                    && loadedDiet.getDecayTicks(DietCategory.COMBAT) == 99,
                    "one server-player cycle decrements each timer exactly once");
            for (int i = 0; i < 4; i++)
                restored.tickServerPlayer();
            require(!loadedStomach.hasActiveFood()
                    && loadedDiet.getDecayTicks(DietCategory.COMBAT) == 95,
                    "food and drink expire together after five cycles; diet decrements once per cycle");
            LOG.info("SOL_PLAYER_CASE_PASS server_player_tick_ownership");
            verifySnapshotBudget(server);
            var localApple = DietConfig.get("minecraft:apple");
            require(localApple != null, "local apple mapping present");
            String originalJson = DietConfig.toJson();
            var originalPayload = DietConfig.syncPayload();
            require(originalPayload.json() == originalJson
                    && originalPayload.withinLimit() == DietSync.isWithinPayloadLimit(originalJson)
                    && DietConfig.syncPayload() == originalPayload,
                    "local snapshot reuses its encoded wire payload and validation");
            String remoteJson = "{\"foods\":[{\"id\":\"minecraft:apple\",\"diet\":\"combat\",\"points\":77}]}";
            try {
                require(DietConfig.applySynced(remoteJson), "remote mapping accepted");
                require(DietConfig.getTooltip("minecraft:apple").points == 77,
                        "tooltip uses remote points without local clamp");
                require(DietConfig.get("minecraft:apple") == localApple
                        && DietConfig.toJson().equals(originalJson)
                        && DietConfig.syncPayload() == originalPayload,
                        "remote mappings cannot mutate authoritative local mappings");
                require(DietConfig.getTooltip("minecraft:bread") == null,
                        "remote omission does not leak local mapping");
                require(!DietConfig.applySynced("null")
                        && DietConfig.getTooltip("minecraft:apple").points == 77,
                        "invalid overlay leaves last valid overlay intact");
            } finally {
                DietSync.clearClientSession();
            }
            require(DietConfig.getTooltip("minecraft:apple") == localApple
                    && DietConfig.syncPayload() == originalPayload,
                    "session clear restores local tooltip mapping without rebuilding local payload");
            LOG.info("SOL_PLAYER_CASE_PASS diet_overlay_isolation");

            var packet = new FriendlyByteBuf(Unpooled.buffer());
            try {
                packet.writeUtf(remoteJson, DietSync.MAX_CONFIG_BYTES);
                require(DietSync.readConfig(packet).equals(remoteJson), "diet config wire roundtrip");
                packet.clear();
                packet.writeUtf(remoteJson, DietSync.MAX_CONFIG_BYTES);
                packet.writeByte(0);
                boolean rejected = false;
                try {
                    DietSync.readConfig(packet);
                } catch (RuntimeException expected) {
                    rejected = true;
                }
                require(rejected, "trailing bytes rejected");
                require(DietSync.isWithinPayloadLimit("a".repeat(DietSync.MAX_CONFIG_BYTES)),
                        "ASCII boundary accepted");
                require(!DietSync.isWithinPayloadLimit("é".repeat(DietSync.MAX_CONFIG_BYTES / 2 + 1)),
                        "multibyte UTF-8 overflow rejected despite short character count");
            } finally {
                packet.release();
            }
            LOG.info("SOL_PLAYER_CASE_PASS diet_payload_bounds");
            var edge = new FixturePlayer(server);
            var edgeAccessor = (PlayerEntityMixinDataAccessor) (ServerPlayer) edge;
            var edgeStomach = edgeAccessor.sol_valheim$getFoodData();
            var meal = new ItemStack(Items.APPLE, 3);
            edge.eat(server.overworld(), meal);
            var appleSlot = edgeStomach.getEatenFood(meal);
            require(appleSlot != null, "initial meal present");
            int threshold = appleSlot.getReEatThresholdTicks();
            require(threshold > 0, "fixture permits refresh");
            appleSlot.ticksLeft = threshold;
            long refreshSequence = edgeAccessor.sol_valheim$getFoodCompletionSequence();
            edge.eat(server.overworld(), meal);
            require(meal.getCount() == 1 && edgeStomach.ItemEntries.size() == 1
                    && appleSlot.ticksLeft == ModConfig.getFoodConfig(meal).getTime()
                    && edgeAccessor.sol_valheim$getFoodCompletionSequence() == refreshSequence + 1,
                    "eligible re-eat refreshes exactly once");
            LOG.info("SOL_PLAYER_CASE_PASS eligible_refresh");
            edge.getAbilities().instabuild = true;
            var creativeBread = new ItemStack(Items.BREAD, 2);
            edge.eat(server.overworld(), creativeBread);
            require(creativeBread.getCount() == 2 && edgeStomach.getEatenFood(creativeBread) != null,
                    "creative consume records food without shrinking stack");
            edge.getAbilities().instabuild = false;
            LOG.info("SOL_PLAYER_CASE_PASS creative_consumption");
            edgeStomach.clear();
            var world = server.overworld();
            var pos = new BlockPos(0, 150, 0);
            var previous = world.getBlockState(pos);
            var below = world.getBlockState(pos.below());
            try {
                world.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
                world.setBlockAndUpdate(pos, Blocks.CAKE.defaultBlockState());
                edge.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                var hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
                require(world.getBlockState(pos).use(world, edge, InteractionHand.MAIN_HAND, hit).consumesAction()
                        && world.getBlockState(pos).getValue(CakeBlock.BITES) == 1
                        && edgeStomach.getEatenFood(new ItemStack(Items.CAKE)) != null,
                        "cake interaction consumes exactly one bite and commits");
                require(!world.getBlockState(pos).use(world, edge, InteractionHand.MAIN_HAND, hit).consumesAction()
                        && world.getBlockState(pos).getValue(CakeBlock.BITES) == 1,
                        "fresh cake rejects repeat without consuming bite");
                LOG.info("SOL_PLAYER_CASE_PASS cake_gate");
            } finally {
                world.setBlockAndUpdate(pos, previous);
                world.setBlockAndUpdate(pos.below(), below);
            }
            var edgeDiet = ((DietDataAccessor) (ServerPlayer) edge).sol_valheim$getDietData();
            edgeDiet.setPoints(DietCategory.COMBAT, 5);
            edgeDiet.setDecayTicks(DietCategory.COMBAT, 100);
            vice.sol_valheim.DietSystem.refreshAllEffects(edge, edgeDiet);
            require(edge.hasEffect(DietEffects.primary(DietCategory.COMBAT)), "purge begins with active blessing");
            edge.eat(world, new ItemStack(Items.ROTTEN_FLESH));
            require(!edgeStomach.hasActiveFood() && !edgeDiet.hasAny()
                    && !edge.hasEffect(DietEffects.primary(DietCategory.COMBAT)), "purge clears stomach, diet and blessing");
            LOG.info("SOL_PLAYER_CASE_PASS purge_blessing");
            var common = SOLValheim.Config.common;
            int oldMin = common.minimumFoodDurationSeconds;
            int oldDefault = common.defaultTimer;
            try {
                var huge = new ModConfig.Common.FoodConfig();
                huge.nutrition = Integer.MAX_VALUE;
                huge.healthMultiplier = Float.MAX_VALUE;
                huge.durationMultiplier = Float.MAX_VALUE;
                huge.reEatMinimumSeconds = Integer.MAX_VALUE;
                common.minimumFoodDurationSeconds = Integer.MAX_VALUE;
                common.defaultTimer = Integer.MAX_VALUE;
                require(huge.getTime() == Integer.MAX_VALUE && huge.getHearts() == Integer.MAX_VALUE
                        && huge.getReEatMinimumTicks() == Integer.MAX_VALUE
                        && huge.getReEatThresholdTicks() == Integer.MAX_VALUE,
                        "large configured values saturate instead of wrapping");
                require(ModConfig.secondsToTicks(-1) == 0 && ModConfig.secondsToTicks(60) == 1200,
                        "ordinary and negative tick conversion");
                huge.healthRegenModifier = Float.NaN;
                require(Float.isFinite(huge.getHealthRegen()), "nonfinite regen cannot propagate");
            } finally {
                common.minimumFoodDurationSeconds = oldMin;
                common.defaultTimer = oldDefault;
            }
            LOG.info("SOL_PLAYER_CASE_PASS food_numeric_bounds");
            var localRule = ModConfig.getFoodConfig(new ItemStack(Items.APPLE));
            var json = com.google.gson.JsonParser.parseString(vice.sol_valheim.ClientFoodRules.encode()).getAsJsonObject();
            var remoteOverride = new com.google.gson.JsonObject();
            remoteOverride.addProperty("id", "minecraft:apple");
            remoteOverride.addProperty("nutrition", 42);
            var overrides = new com.google.gson.JsonArray();
            overrides.add(remoteOverride);
            json.add("foodOverrides", overrides);
            long session = vice.sol_valheim.ClientFoodRules.generation();
            try {
                require(vice.sol_valheim.ClientFoodRules.install(session, json.toString()), "valid rules accepted");
                var first = ModConfig.getClientFoodConfig(new ItemStack(Items.APPLE));
                require(first.nutrition == 42 && ModConfig.getFoodConfig(new ItemStack(Items.APPLE)) == localRule,
                        "remote rules and cache do not alter local food config");
                for (String invalid : new String[]{"1.5", "2147483648", "\"12\"", "null"}) {
                    var bad = json.deepCopy();
                    bad.add("defaultTimer", com.google.gson.JsonParser.parseString(invalid));
                    require(!vice.sol_valheim.ClientFoodRules.install(session, bad.toString())
                            && ModConfig.getClientFoodConfig(new ItemStack(Items.APPLE)) == first,
                            "invalid integer leaves last good cache intact: " + invalid);
                }
                var bad = json.deepCopy();
                bad.getAsJsonArray("foodOverrides").get(0).getAsJsonObject().addProperty("nutrition", 2.5);
                require(!vice.sol_valheim.ClientFoodRules.install(session, bad.toString()), "fractional nested integer rejected");
                remoteOverride.addProperty("nutrition", 43);
                require(vice.sol_valheim.ClientFoodRules.install(session, json.toString())
                        && ModConfig.getClientFoodConfig(new ItemStack(Items.APPLE)).nutrition == 43
                        && ModConfig.getClientFoodConfig(new ItemStack(Items.APPLE)) != first,
                        "remote replacement invalidates derived cache");
            } finally {
                vice.sol_valheim.ClientFoodRules.clear();
            }
            require(!vice.sol_valheim.ClientFoodRules.install(session, json.toString())
                    && ModConfig.getClientFoodConfig(new ItemStack(Items.APPLE)) == localRule,
                    "stale session cannot reinstall remote rules");
            LOG.info("SOL_PLAYER_CASE_PASS food_rules_validation");
            verifyHandshakeCodec();
            LOG.info("SOL_PLAYER_CASE_PASS handshake_codec");
            var legacyDiet = new net.minecraft.nbt.CompoundTag();
            legacyDiet.putInt("combat_points", 7);
            legacyDiet.putInt("combat_decay", 600);
            legacyDiet.putInt("global_timer", Integer.MAX_VALUE);
            var restoredDiet = vice.sol_valheim.DietData.read(legacyDiet);
            restoredDiet.incrementGlobalTimer();
            require(restoredDiet.getGlobalTimerTicks() == Integer.MAX_VALUE
                    && restoredDiet.getPoints(DietCategory.COMBAT) == 7
                    && restoredDiet.getDecayTicks(DietCategory.COMBAT) == 600,
                    "legacy diet read and timer saturation");
            var independent = vice.sol_valheim.DietData.read(restoredDiet.save(new net.minecraft.nbt.CompoundTag()));
            restoredDiet.clear();
            require(!restoredDiet.hasAny() && restoredDiet.getGlobalTimerTicks() == 0
                    && independent.getPoints(DietCategory.COMBAT) == 7
                    && independent.getDecayTicks(DietCategory.COMBAT) == 600,
                    "diet save roundtrip owns independent primitive state");
            LOG.info("SOL_PLAYER_CASE_PASS diet_primitive_storage");
            var beforeReload = ModConfig.getFoodConfig(new ItemStack(Items.APPLE));
            var originalOverrides = common.foodOverrides;
            try {
                var rule = new ModConfig.Common.FoodOverride();
                rule.id = "minecraft:apple";
                rule.nutrition = 37;
                common.foodOverrides = new java.util.ArrayList<>();
                common.foodOverrides.add(rule);
                ModConfig.clearRuntimeCaches();
                var afterReload = ModConfig.getFoodConfig(new ItemStack(Items.APPLE));
                require(afterReload != beforeReload && afterReload.nutrition == 37
                        && ModConfig.getFoodConfig(new ItemStack(Items.APPLE)) == afterReload,
                        "reload publishes fresh canonical derived config");
            } finally {
                common.foodOverrides = originalOverrides;
                ModConfig.clearRuntimeCaches();
            }
            LOG.info("SOL_PLAYER_CASE_PASS local_cache_reload");
            require(vice.sol_valheim.FoodEffectRules.activeTicks(6000, 0.5f) == 3000
                    && vice.sol_valheim.FoodEffectRules.activeTicks(6000, Float.NaN) == 0
                    && vice.sol_valheim.FoodEffectRules.amplifier(Integer.MIN_VALUE) == 0,
                    "food effect timing and malformed level");
            require(!vice.sol_valheim.FoodEffectRules.shouldRefresh(0, 2, 1)
                    && !vice.sol_valheim.FoodEffectRules.shouldRefresh(0, 0, -1)
                    && vice.sol_valheim.FoodEffectRules.shouldRefresh(0, 0, 29)
                    && vice.sol_valheim.FoodEffectRules.shouldRefresh(2, 0, 80),
                    "preserve stronger and infinite effects, refresh eligible food effect");
            var externalPlayer = new FixturePlayer(server);
            var maxHealth = externalPlayer.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH);
            var attack = externalPlayer.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE);
            require(maxHealth != null && attack != null, "attribute fixture available");
            var externalHealth = new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                    "fixture_equipment_health", 4.0, net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADDITION);
            var externalAttack = new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                    "fixture_equipment_attack", 2.0, net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADDITION);
            maxHealth.addTransientModifier(externalHealth);
            attack.addTransientModifier(externalAttack);
            externalPlayer.eat(server.overworld(), new ItemStack(Items.APPLE));
            require(maxHealth.getModifier(externalHealth.getId()) == externalHealth
                    && Math.abs(maxHealth.getValue() - maxHealth.getBaseValue() - 4.0) < 0.001,
                    "food max-health refresh preserves independent equipment modifier");
            var externalDiet = ((DietDataAccessor) (ServerPlayer) externalPlayer).sol_valheim$getDietData();
            externalDiet.setPoints(DietCategory.COMBAT, 5);
            externalDiet.setDecayTicks(DietCategory.COMBAT, 600);
            vice.sol_valheim.DietSystem.refreshAllEffects(externalPlayer, externalDiet);
            double oldDamage = common.dietBlessings.warriorsAttackDamage;
            try {
                var ownId = UUID.fromString("cb515903-6df7-4367-88f2-2b9e49bf78af");
                require(attack.getModifier(ownId) != null, "diet modifier present before invalid balance");
                common.dietBlessings.warriorsAttackDamage = Double.NaN;
                vice.sol_valheim.DietSystem.refreshAllEffects(externalPlayer, externalDiet);
                require(attack.getModifier(ownId) == null
                        && attack.getModifier(externalAttack.getId()) == externalAttack
                        && Double.isFinite(attack.getValue()),
                        "invalid diet balance removes only owned modifier");
            } finally {
                common.dietBlessings.warriorsAttackDamage = oldDamage;
                vice.sol_valheim.DietSystem.purge(externalPlayer, externalDiet, false);
            }
            LOG.info("SOL_PLAYER_CASE_PASS effect_attribute_ownership");
            LOG.info("SOL_PLAYER_REGRESSION_PASS");
        } finally {
            SOLValheim.Config.common.maxSlots = slots;
        }
    }
}
