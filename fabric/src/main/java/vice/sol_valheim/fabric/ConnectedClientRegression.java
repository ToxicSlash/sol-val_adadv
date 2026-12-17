package vice.sol_valheim.fabric;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.CameraType;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vice.sol_valheim.DietConfig;
import vice.sol_valheim.ClientFoodRules;
import vice.sol_valheim.ModConfig;
import vice.sol_valheim.ConsumptionSystem;
import vice.sol_valheim.SOLValheim;
import vice.sol_valheim.accessors.PlayerEntityMixinDataAccessor;

/** Drives actual vanilla client use packets and observes the server's normal SOL sync. */
final class ConnectedClientRegression {
    private static final Logger LOG = LoggerFactory.getLogger("sol_valheim/connected_client");
    private static final boolean RESTART = "true".equals(System.getenv("SOL_CONNECTED_RESTART"));
    private int phase, ticks, transitionTicks, waitingTicks;
    private net.minecraft.client.player.LocalPlayer beforeDeath;
    private int deathScreenTicks;
    private int hudSlots = 2, hudTicks;

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("SOL_CONNECTED_CLIENT: " + message);
    }

    static void register() {
        if (IsolationServerRegression.enabled()) {
            IsolationClientRegression.register();
            return;
        }
        if (!"true".equals(System.getenv("SOL_CONNECTED_CLIENT"))) return;
        boolean legacy = FabricLoader.getInstance().isModLoaded("solvalheimtickfix");
        require(legacy == "true".equals(System.getenv("SOL_CONNECTED_LEGACY")), "unexpected legacy tickfix presence");
        LOG.info("SOL_CONNECTED_LEGACY client loaded={}", legacy);
        var probe = new ConnectedClientRegression();
        if (RESTART) probe.phase = 10;
        SOLValheim.Config.common.eatAgainPercentage = 1f;
        SOLValheim.Config.common.foodDurationMultiplier = 1f;
        ModConfig.clearRuntimeCaches();
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            client.options.keyUse.setDown(false);
            require(probe.phase == 6, "disconnect before gameplay acceptance");
            require(DietConfig.getTooltip("minecraft:apple") == DietConfig.get("minecraft:apple"),
                    "disconnect restores local tooltip mapping");
            require(ClientFoodRules.current() == null && ModConfig.getClientFoodConfig(new ItemStack(Items.APPLE)).getReEatPercentage() == 1f,
                    "remote food rules cleared while local preferences survive");
            LOG.info("SOL_CONNECTED_CLIENT_CASE rules_disconnect");
            LOG.info("SOL_CONNECTED_CLIENT_CASE disconnect");
            LOG.info("SOL_CONNECTED_CLIENT_PASS");
            client.stop();
        });
        ClientTickEvents.END_CLIENT_TICK.register(probe::tick);
    }

    private void configureHud(Minecraft client) {
        var config = SOLValheim.Config.client;
        config.useLargeIcons = hudSlots != 3;
        config.foodHudScale = hudSlots == 4 ? 0.75f : hudSlots == 5 ? 1.25f : 1f;
        config.foodHudRightAligned = hudSlots == 2 || hudSlots == 5;
        config.foodHudSpacing = 1;
        config.foodHudXOffset = config.foodHudRightAligned ? 0 : -80;
        config.foodHudYOffset = 0;
        config.foodHudShowReEatIndicator = true;
        config.foodHudHighlightReplacement = false;
        client.options.hideGui = false;
        client.options.setCameraType(hudSlots == 5 ? CameraType.THIRD_PERSON_BACK : CameraType.FIRST_PERSON);
        client.options.guiScale().set(hudSlots == 3 ? 1 : 2);
        client.resizeDisplay();
    }

    private void captureHud(Minecraft client, boolean replacement) {
        var config = SOLValheim.Config.client;
        var window = client.getWindow();
        int size = config.useLargeIcons ? 14 : 9;
        int height = config.useLargeIcons ? -6 : 0;
        int anchorX = window.getGuiScaledWidth() / 2 + 91 + config.foodHudXOffset;
        int anchorY = window.getGuiScaledHeight() - 39 + config.foodHudYOffset;
        String output = System.getenv("SOL_HUD_EVIDENCE");
        Path dir = output == null ? client.gameDirectory.toPath().resolve("sol-hud-evidence") : Path.of(output);
        try {
            Files.createDirectories(dir);
            try (var image = Screenshot.takeScreenshot(client.getMainRenderTarget())) {
                Path file = dir.resolve("sol-hud-" + hudSlots + (replacement ? "-replacement.png" : "-plus-drink.png"));
                image.writeToFile(file);
                double sx = (double) image.getWidth() / window.getGuiScaledWidth();
                double sy = (double) image.getHeight() / window.getGuiScaledHeight();
                for (int slot = 1; slot <= hudSlots + 1; slot++) {
                    int step = size + config.foodHudSpacing;
                    int start = config.foodHudRightAligned ? -step * slot + config.foodHudSpacing : step * (slot - 1);
                    int left = (int) Math.floor((anchorX + config.foodHudScale * (start - 1)) * sx);
                    int right = (int) Math.ceil((anchorX + config.foodHudScale * (start + size + 1)) * sx);
                    int top = (int) Math.floor((anchorY + config.foodHudScale * (height - 1)) * sy);
                    int bottom = (int) Math.ceil((anchorY + config.foodHudScale * (height + size + 1)) * sy);
                    require(left >= 0 && top >= 0 && right <= image.getWidth() && bottom <= image.getHeight(),
                            "HUD slot within framebuffer: " + slot);
                    int green = 0, orange = 0;
                    for (int y = top; y < bottom; y++)
                        for (int x = left; x < right; x++) {
                            int color = image.getPixelRGBA(x, y) & 0xFFFFFF;
                            if (color == 0x5ADC46) green++;
                            if (color == 0x0091FF) orange++;
                        }
                    if (replacement && slot == 1)
                        require(orange >= 6, "visible orange replacement border: " + orange);
                    else
                        require(green >= 6, "visible green refresh border for HUD slot " + slot + ": " + green);
                    LOG.info("SOL_CONNECTED_HUD_PIXELS slots={} slot={} green={} orange={} replacement={}", hudSlots, slot, green, orange, replacement);
                }
                LOG.info("SOL_CONNECTED_HUD_CAPTURE {} {}x{} gui={} large={} right={} scale={}",
                        file.getFileName(), image.getWidth(), image.getHeight(), window.getGuiScale(),
                        config.useLargeIcons, config.foodHudRightAligned, config.foodHudScale);
            }
        } catch (java.io.IOException error) {
            throw new IllegalStateException("SOL HUD capture failed", error);
        }
    }

    private void tick(Minecraft client) {
        var player = client.player;
        if ((phase == 0 || phase == 10) && ++waitingTicks % 100 == 0) {
            var data = player == null ? null : ((PlayerEntityMixinDataAccessor) player).sol_valheim$getFoodData();
            LOG.info("SOL_CONNECTED_WAIT ticks={} player={} screen={} slots={} rules={} diet={}",
                    waitingTicks, player != null,
                    client.screen == null ? "none" : client.screen.getClass().getSimpleName(),
                    data == null ? -1 : data.MaxItemSlots, ClientFoodRules.current() != null,
                    DietConfig.getTooltip("minecraft:apple") == null ? -1 : DietConfig.getTooltip("minecraft:apple").points);
        }
        if (phase >= 11 && phase <= 15 && ++transitionTicks % 40 == 0) {
            var data = player == null ? null : ((PlayerEntityMixinDataAccessor) player).sol_valheim$getFoodData();
            LOG.info("SOL_CONNECTED_TRANSITION ticks={} world={} screen={} overlay={} slots={} foods={} drink={}",
                    transitionTicks, client.level == null ? "none" : client.level.dimension().location(),
                    client.screen == null ? "none" : client.screen.getClass().getSimpleName(),
                    client.getOverlay() == null ? "none" : client.getOverlay().getClass().getSimpleName(),
                    data == null ? -1 : data.MaxItemSlots, data == null ? -1 : data.ItemEntries.size(),
                    data != null && data.DrinkSlot != null);
        }
        if (phase >= 11 && phase <= 15 && transitionTicks > 1800)
            throw new IllegalStateException("SOL_CONNECTED_CLIENT: lifecycle phase did not complete in 1800 client ticks");
        if (phase == 14) {
            // The server must first receive our hotbar acknowledgement and
            // then deliver the death packet. Waiting alive is a valid state.
            if (player == null || !player.isDeadOrDying()) return;
            // Use the normal death screen's sequence, not an early respawn
            // while the client is still processing the death packet.
            if (beforeDeath == null) {
                beforeDeath = player;
                LOG.info("SOL_CONNECTED_DEATH_OBSERVED health={} screen={}", player.getHealth(),
                        client.screen == null ? "none" : client.screen.getClass().getSimpleName());
            }
            if (!(client.screen instanceof DeathScreen)) return;
            if (++deathScreenTicks < 20) return;
            LOG.info("SOL_CONNECTED_RESPAWN_REQUEST");
            phase = 15;
            ticks = 0;
            transitionTicks = 0;
            player.respawn();
            client.setScreen(null);
            return;
        }
        if (player == null || client.gameMode == null || client.level == null
                || client.getOverlay() != null || client.screen != null || phase == 6) return;
        var stomach = ((PlayerEntityMixinDataAccessor) player).sol_valheim$getFoodData();
        switch (phase) {
            case 0 -> {
                var remote = DietConfig.getTooltip("minecraft:apple");
                if (ClientFoodRules.current() == null || remote == null || remote.points != 7 || stomach.MaxItemSlots != 2
                        || !player.getMainHandItem().is(Items.APPLE)) return;
                require(SOLValheim.Config.common.maxSlots == 3, "fixture local slot count should differ");
                require(DietConfig.get("minecraft:apple") != remote, "remote tooltip isolated from local map");
                var apple = new ItemStack(Items.APPLE);
                var serverRules = ModConfig.getClientFoodConfig(apple);
                var localRules = ModConfig.getFoodConfig(apple);
                require(serverRules.nutrition == 6 && serverRules.getReEatPercentage() == 0.05f
                        && serverRules.getTime() != localRules.getTime()
                        && localRules.getReEatPercentage() == 1f,
                        "server overrides and duration/threshold differ from local rules");
                require(SOLValheim.Config.common.foodDurationMultiplier == 1f,
                        "remote rules cannot mutate local config");
                LOG.info("SOL_CONNECTED_CLIENT_CASE rules_sync");
                LOG.info("SOL_CONNECTED_CLIENT_CASE initial_sync");
                client.options.keyUse.setDown(true);
                client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                phase = 1;
            }
            case 1 -> {
                if (stomach.getEatenFood(new ItemStack(Items.APPLE)) == null) return;
                client.options.keyUse.setDown(false);
                require(!ConsumptionSystem.canConsume(player, new ItemStack(Items.APPLE)),
                        "server threshold rejects repeat despite permissive local config");
                if (player.getMainHandItem().is(Items.APPLE)) {
                    client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                    require(!player.isUsingItem(), "client repeat animation rejected");
                }
                LOG.info("SOL_CONNECTED_CLIENT_CASE rules_reject_repeat");
                LOG.info("SOL_CONNECTED_CLIENT_CASE apple_sync");
                phase = 2;
            }
            case 2 -> {
                if (!player.getOffhandItem().is(Items.HONEY_BOTTLE)
                        || !player.getMainHandItem().isEmpty()) return;
                client.options.keyUse.setDown(true);
                client.gameMode.useItem(player, InteractionHand.OFF_HAND);
                ticks = 0;
                phase = 3;
            }
            case 3 -> {
                if (++ticks < 5) return;
                require(player.isUsingItem(), "drink animation started before interruption");
                client.options.keyUse.setDown(false);
                client.gameMode.releaseUsingItem(player);
                ticks = 0;
                phase = 4;
            }
            case 4 -> {
                if (++ticks < 20) return;
                require(stomach.DrinkSlot == null && player.getOffhandItem().is(Items.HONEY_BOTTLE),
                        "interruption preserves bottle and empty drink slot");
                LOG.info("SOL_CONNECTED_CLIENT_CASE interrupted");
                client.options.keyUse.setDown(true);
                client.gameMode.useItem(player, InteractionHand.OFF_HAND);
                phase = 5;
            }
            case 5 -> {
                if (stomach.DrinkSlot == null || !player.getOffhandItem().is(Items.GLASS_BOTTLE)) return;
                require(stomach.DrinkSlot.item.is(Items.HONEY_BOTTLE)
                        && stomach.getEatenFood(new ItemStack(Items.APPLE)) != null, "drink snapshot preserves apple");
                client.options.keyUse.setDown(false);
                LOG.info("SOL_CONNECTED_CLIENT_CASE honey_sync");
                ticks = 0;
                phase = 7;
            }
            case 7 -> {
                if (++ticks < 45) return;
                require(stomach.getEatenFood(new ItemStack(Items.APPLE)) != null
                        && stomach.DrinkSlot != null && stomach.DrinkSlot.item.is(Items.HONEY_BOTTLE),
                        "paired timers retain both slots");
                if (!player.getMainHandItem().is(Items.BOW) || !player.getInventory().getItem(8).is(Items.ARROW)) return;
                LOG.info("SOL_CONNECTED_CLIENT_CASE paired_timer_sync");
                client.options.keyUse.setDown(true);
                client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                require(player.isUsingItem(), "bow use starts while stomach active");
                phase = 8;
            }
            case 8 -> {
                var apple = stomach.getEatenFood(new ItemStack(Items.APPLE));
                require(player.isUsingItem() && player.getUseItem().is(Items.BOW), "food sync must not cancel bow use");
                if (apple == null || apple.ticksLeft > 8000) return;
                require(apple.ticksLeft > 7900 && stomach.DrinkSlot != null, "received forced bow snapshot");
                LOG.info("SOL_CONNECTED_CLIENT_CASE bow_sync");
                client.options.keyUse.setDown(false);
                client.gameMode.releaseUsingItem(player);
                phase = 9;
            }
            case 9 -> {
                if (!player.getMainHandItem().is(Items.SHIELD)) return;
                client.options.keyUse.setDown(true);
                client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
                require(player.isUsingItem(), "shield use starts while stomach active");
                phase = 20;
            }
            case 20 -> {
                var apple = stomach.getEatenFood(new ItemStack(Items.APPLE));
                require(player.isUsingItem() && player.getUseItem().is(Items.SHIELD), "food sync must not cancel shield use");
                if (apple == null || apple.ticksLeft > 7000) return;
                require(apple.ticksLeft > 6900 && stomach.DrinkSlot != null, "received forced shield snapshot");
                LOG.info("SOL_CONNECTED_CLIENT_CASE shield_sync");
                client.options.keyUse.setDown(false);
                client.gameMode.releaseUsingItem(player);
                player.getInventory().selected = 5;
                phase = 21;
            }
            case 21 -> {
                if (!player.getMainHandItem().is(Items.STICK)) return;
                phase = 6;
                client.getConnection().getConnection().disconnect(Component.literal("SOL fixture complete"));
            }
            case 10 -> {
                var remote = DietConfig.getTooltip("minecraft:apple");
                if (ClientFoodRules.current() == null || remote == null || remote.points != 9
                        || stomach.MaxItemSlots != 2 || !stomach.hasActiveFood()
                        || !player.getOffhandItem().is(Items.GLASS_BOTTLE)) return;
                require(stomach.getEatenFood(new ItemStack(Items.APPLE)) != null
                        && stomach.DrinkSlot != null && stomach.DrinkSlot.item.is(Items.HONEY_BOTTLE),
                        "restart snapshot includes both persisted slots");
                require(ModConfig.getClientFoodConfig(new ItemStack(Items.APPLE)).getReEatPercentage() == 0.10f
                        && SOLValheim.Config.common.eatAgainPercentage == 1f,
                        "reconnect installs changed server rules");
                LOG.info("SOL_CONNECTED_CLIENT_CASE restart_sync");
                // Vanilla carried-item packet acknowledges receipt of join sync.
                player.getInventory().selected = 1;
                phase = 11;
                ticks = 0;
            }
            case 11 -> {
                if (!client.level.dimension().equals(Level.NETHER)) return;
                if (stomach.MaxItemSlots != 2 || stomach.getEatenFood(new ItemStack(Items.APPLE)) == null
                        || stomach.DrinkSlot == null) return;
                if (++ticks < 5) return;
                require(stomach.DrinkSlot.item.is(Items.HONEY_BOTTLE), "dimension drink snapshot");
                require(ModConfig.getClientFoodConfig(new ItemStack(Items.APPLE)).getReEatPercentage() == 0.10f,
                        "dimension retains server rules");
                LOG.info("SOL_CONNECTED_CLIENT_CASE dimension_sync");
                player.getInventory().selected = 2;
                phase = 12;
                transitionTicks = 0;
            }
            case 12 -> {
                if (!client.level.dimension().equals(Level.OVERWORLD) || stomach.MaxItemSlots != 2
                        || stomach.getEatenFood(new ItemStack(Items.APPLE)) == null || stomach.DrinkSlot == null) return;
                player.getInventory().selected = 3;
                phase = 13;
                transitionTicks = 0;
            }
            case 13 -> {
                var apple = stomach.getEatenFood(new ItemStack(Items.APPLE));
                if (stomach.DrinkSlot != null || apple == null || apple.ticksLeft > 5000) return;
                require(apple.ticksLeft > 0 && stomach.MaxItemSlots == 2, "sleep snapshot keeps surviving apple");
                LOG.info("SOL_CONNECTED_CLIENT_CASE sleep_sync");
                player.getInventory().selected = 4;
                phase = 14;
                transitionTicks = 0;
            }
            case 15 -> {
                if (player == beforeDeath || player.isDeadOrDying() || stomach.MaxItemSlots != 2
                        || stomach.hasActiveFood()) {
                    ticks = 0;
                    return;
                }
                // Allow the server's end-of-tick respawn assertion and
                // transition snapshot to complete before disconnecting.
                if (++ticks < 5) return;
                require(ModConfig.getClientFoodConfig(new ItemStack(Items.APPLE)).getReEatPercentage() == 0.10f,
                        "respawn retains server food rules");
                LOG.info("SOL_CONNECTED_CLIENT_CASE death_respawn_sync");
                player.getInventory().selected = 5;
                phase = 22;
            }
            case 22 -> {
                if (stomach.MaxItemSlots != hudSlots || stomach.ItemEntries.size() != hudSlots
                        || stomach.DrinkSlot == null) {
                    hudTicks = 0;
                    return;
                }
                if (hudTicks == 0) configureHud(client);
                // Wait for subsequent frames, after GUI-scale resize and
                // overlays have settled, not the frame before the snapshot.
                if (++hudTicks < 20) return;
                require(stomach.ItemEntries.stream().allMatch(entry -> entry.canEatEarly())
                        && stomach.DrinkSlot.canEatEarly(), "all HUD fixture slots ready");
                if (hudSlots == 2) {
                    if (hudTicks == 20) {
                        require(player.getMainHandItem().is(Items.COOKED_CHICKEN),
                                "known held replacement food for HUD fixture");
                        captureHud(client, false);
                        SOLValheim.Config.client.foodHudHighlightReplacement = true;
                        return;
                    }
                    if (hudTicks < 30) return;
                    captureHud(client, true);
                    LOG.info("SOL_CONNECTED_CLIENT_CASE hud_replacement");
                    SOLValheim.Config.client.foodHudHighlightReplacement = false;
                } else {
                    captureHud(client, false);
                }
                LOG.info("SOL_CONNECTED_CLIENT_CASE hud_{}", hudSlots);
                player.getInventory().selected = hudSlots == 5 ? 0 : hudSlots + 4;
                hudTicks = 0;
                if (hudSlots == 5) phase = 23;
                else hudSlots++;
            }
            case 23 -> {
                if (!player.getMainHandItem().is(Items.STICK)
                        || stomach.MaxItemSlots != 2 || stomach.hasActiveFood()) return;
                var refreshed = DietConfig.getTooltip("minecraft:apple");
                if (refreshed == null || refreshed.points != 11
                        || ClientFoodRules.effectiveCommon().maxSlots != 2) return;
                LOG.info("SOL_CONNECTED_CLIENT_CASE admin_reload_sync");
                phase = 6;
                client.getConnection().getConnection().disconnect(Component.literal("SOL restart, HUD and admin fixture complete"));
            }
            default -> throw new IllegalStateException("unknown client phase " + phase);
        }
    }
}
