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
        LOG.info("SOL_INSTALLED_CONFIG_PASS");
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
