package vice.sol_valheim.fabric;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import java.util.HashSet;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import vice.sol_valheim.ConfigValidator;
import vice.sol_valheim.ConsumptionSystem;
import vice.sol_valheim.DietConfig;
import vice.sol_valheim.DietSync;
import vice.sol_valheim.DietSystem;
import vice.sol_valheim.ModConfig;
import vice.sol_valheim.SOLValheim;
import vice.sol_valheim.ValheimFoodData;
import vice.sol_valheim.accessors.DietDataAccessor;
import vice.sol_valheim.accessors.PlayerEntityMixinDataAccessor;

public final class DietFabricHooks {
    private static boolean initialized;

    private DietFabricHooks() {
    }

    public static void init() {
        if (initialized)
            return;
        initialized = true;
        ConnectedServerRegression.register();

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(Commands.literal("diet").executes(context -> {
                var player = context.getSource().getPlayerOrException();
                DietSystem.sendSummary(player, ((DietDataAccessor) player).sol_valheim$getDietData());
                return 1;
            }));

            dispatcher.register(Commands.literal("solvalheim")
                    .then(Commands.literal("diet").executes(context -> {
                        var player = context.getSource().getPlayerOrException();
                        DietSystem.sendSummary(player, ((DietDataAccessor) player).sol_valheim$getDietData());
                        return 1;
                    }))
                    .then(Commands.literal("stomach").executes(context -> showStomach(context.getSource().getPlayerOrException())))
                    .then(Commands.literal("foodinfo").executes(context -> showFoodInfo(context.getSource().getPlayerOrException())))
                    .then(Commands.literal("clearstomach")
                            .requires(source -> source.hasPermission(2))
                            .executes(context -> clearStomach(context.getSource(), context.getSource().getPlayerOrException()))
                            .then(Commands.argument("player", EntityArgument.player())
                                    .executes(context -> clearStomach(context.getSource(), EntityArgument.getPlayer(context, "player")))))
                    .then(Commands.literal("cleardiet")
                            .requires(source -> source.hasPermission(2))
                            .executes(context -> clearDiet(context.getSource(), context.getSource().getPlayerOrException()))
                            .then(Commands.argument("player", EntityArgument.player())
                                    .executes(context -> clearDiet(context.getSource(), EntityArgument.getPlayer(context, "player")))))
                    .then(Commands.literal("dietaudit")
                            .requires(source -> source.hasPermission(2))
                            .executes(context -> {
                                var source = context.getSource();
                                int count = DietRegistryAudit.run(source.getServer());
                                if (count < 0) {
                                    source.sendFailure(Component.literal("SOL diet audit failed; check server log."));
                                    return 0;
                                }
                                source.sendSuccess(() -> Component.literal("SOL diet audit recorded " + count + " rows in server log."), false);
                                return 1;
                            }))
                    .then(Commands.literal("reload")
                            .requires(source -> source.hasPermission(2))
                            .executes(context -> reloadDiet(context.getSource()))));
        });

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            ConfigValidator.validateStartup();
            DietConfig.validateResolvedItems();
            if (Boolean.getBoolean("sol_valheim.stomachRegression"))
                StomachRegression.run();
            if (Boolean.getBoolean("sol_valheim.playerRegression"))
                PlayerConsumptionRegression.run(server);
            if (Boolean.getBoolean("sol_valheim.installedConfigRegression"))
                PlayerConsumptionRegression.runInstalledConfig(server);
            if (Boolean.getBoolean("sol_valheim.installedAttributeRegression"))
                PlayerConsumptionRegression.runInstalledAttributes(server);
            if (Boolean.getBoolean("sol_valheim.providerFoodRegression"))
                PlayerConsumptionRegression.runProviderFood(server);
            if (Boolean.getBoolean("sol_valheim.dietAudit"))
                DietRegistryAudit.run(server);
        });

        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resourceManager, success) -> {
            if (success)
                reloadAndSync(server);
        });

        // Coalesce transition snapshots at the end of the server tick, after
        // vanilla has sent its world/player replacement packets. No player-list
        // scan or extra packet per ordinary tick.
        var pendingTransitionSync = new HashSet<ServerPlayer>();
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, origin, destination) ->
                pendingTransitionSync.add(player));
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            pendingTransitionSync.remove(oldPlayer);
            pendingTransitionSync.add(newPlayer);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (pendingTransitionSync.isEmpty()) return;
            for (var player : pendingTransitionSync) {
                if (server.getPlayerList().getPlayer(player.getUUID()) == player)
                    SOLValheim.syncFoodData(player, ((PlayerEntityMixinDataAccessor) player).sol_valheim$getFoodData());
            }
            pendingTransitionSync.clear();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> pendingTransitionSync.clear());

        ServerLifecycleEvents.SYNC_DATA_PACK_CONTENTS.register((player, joined) -> {
            if (!joined)
                return;

            FoodRulesNetworking.send(player);
            DietSync.sendToPlayer(player);
            SOLValheim.syncFoodData(player, ((PlayerEntityMixinDataAccessor) player).sol_valheim$getFoodData());
        });
    }

    private static int showStomach(ServerPlayer player) {
        ValheimFoodData data = ((PlayerEntityMixinDataAccessor) player).sol_valheim$getFoodData();
        player.sendSystemMessage(Component.literal("SOL Stomach " + data.ItemEntries.size() + "/" + data.MaxItemSlots).withStyle(ChatFormatting.GOLD));
        int index = 1;
        for (var entry : data.ItemEntries) {
            var id = BuiltInRegistries.ITEM.getKey(entry.item.getItem());
            String state = entry.canEatEarly() ? "ready" : "locked";
            player.sendSystemMessage(Component.literal(index + ". " + id + " - " + formatTicks(entry.ticksLeft) + " [" + state + "]")
                    .withStyle(entry.canEatEarly() ? ChatFormatting.GREEN : ChatFormatting.WHITE));
            index++;
        }
        if (data.DrinkSlot != null) {
            var id = BuiltInRegistries.ITEM.getKey(data.DrinkSlot.item.getItem());
            player.sendSystemMessage(Component.literal("Drink: " + id + " - " + formatTicks(data.DrinkSlot.ticksLeft)
                    + " [" + (data.DrinkSlot.canEatEarly() ? "ready" : "locked") + "]").withStyle(ChatFormatting.AQUA));
        }
        return 1;
    }

    private static int showFoodInfo(ServerPlayer player) {
        ItemStack stack = player.getMainHandItem();
        if (ModConfig.getFoodConfig(stack) == null)
            stack = player.getOffhandItem();
        var config = ModConfig.getFoodConfig(stack);
        if (stack.isEmpty() || config == null) {
            player.sendSystemMessage(Component.literal("Hold a SOL-compatible food or drink first.").withStyle(ChatFormatting.RED));
            return 0;
        }

        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String itemId = id == null ? "unknown" : id.toString();
        player.sendSystemMessage(Component.literal("SOL Food Info: " + itemId).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
        player.sendSystemMessage(Component.literal("Health: +" + formatHearts(config.getHearts()) + " hearts"));
        player.sendSystemMessage(Component.literal("Duration: " + formatTicks(config.getTime())));
        player.sendSystemMessage(Component.literal("Re-eat/replace at: " + formatTicks(config.getReEatThresholdTicks())
                + " remaining (" + Math.round(config.getReEatPercentage() * 100f) + "%, min " + (config.getReEatMinimumTicks() / 20) + "s)"));
        player.sendSystemMessage(Component.literal("Regen: " + String.format("%.2f", config.getHealthRegen())));
        player.sendSystemMessage(Component.literal("Balance source: " + balanceSource(itemId)).withStyle(ChatFormatting.GRAY));

        var diet = DietConfig.get(itemId);
        if (diet != null && diet.category() != null)
            player.sendSystemMessage(Component.literal("Diet: +" + diet.points + " " + diet.category().tooltipName).withStyle(diet.category().color));
        else
            player.sendSystemMessage(Component.literal("Diet: none").withStyle(ChatFormatting.DARK_GRAY));
        return 1;
    }

    private static String balanceSource(String itemId) {
        if (SOLValheim.Config.common.foodConfigs != null && SOLValheim.Config.common.foodConfigs.containsKey(itemId))
            return "legacy explicit food config";
        if (SOLValheim.Config.common.foodOverrides != null) {
            for (var override : SOLValheim.Config.common.foodOverrides) {
                if (override != null && itemId.equals(override.id))
                    return "generated values + exact food override";
            }
        }
        int colon = itemId.indexOf(':');
        String namespace = colon > 0 ? itemId.substring(0, colon) : itemId;
        if (SOLValheim.Config.common.namespaceFoodRules != null) {
            for (var rule : SOLValheim.Config.common.namespaceFoodRules) {
                if (rule != null && rule.namespace != null && namespace.equals(rule.namespace.trim()))
                    return "generated values + namespace rule " + namespace + ":*";
            }
        }
        return "automatically generated values";
    }

    private static int clearStomach(CommandSourceStack sender, ServerPlayer target) {
        boolean changed = ConsumptionSystem.clearStomach(target);
        sender.sendSuccess(() -> Component.literal((changed ? "Cleared " : "No active stomach food for ") + target.getScoreboardName())
                .withStyle(changed ? ChatFormatting.GREEN : ChatFormatting.GRAY), false);
        return changed ? 1 : 0;
    }

    private static int clearDiet(CommandSourceStack sender, ServerPlayer target) {
        boolean changed = ConsumptionSystem.clearDiet(target);
        sender.sendSuccess(() -> Component.literal((changed ? "Cleared diet for " : "No active diet for ") + target.getScoreboardName())
                .withStyle(changed ? ChatFormatting.GREEN : ChatFormatting.GRAY), false);
        return changed ? 1 : 0;
    }

    private static int reloadDiet(CommandSourceStack sender) {
        if (!reloadAndSync(sender.getServer())) {
            sender.sendFailure(Component.literal("Failed to reload " + DietConfig.path()));
            return 0;
        }
        sender.sendSuccess(() -> Component.literal("Reloaded diet mappings and refreshed SOL food caches. Startup balance config still requires its normal config reload/restart.")
                .withStyle(ChatFormatting.GREEN), false);
        return 1;
    }

    /** The explicit command and successful datapack reload share one owner. */
    private static boolean reloadAndSync(MinecraftServer server) {
        if (!DietConfig.reload())
            return false;
        ModConfig.clearRuntimeCaches();
        ConfigValidator.validateStartup();
        DietConfig.validateResolvedItems();
        for (var player : server.getPlayerList().getPlayers()) {
            DietSystem.onConfigReload(player, ((DietDataAccessor) player).sol_valheim$getDietData());
            FoodRulesNetworking.send(player);
            DietSync.sendToPlayer(player);
            SOLValheim.syncFoodData(player, ((PlayerEntityMixinDataAccessor) player).sol_valheim$getFoodData());
        }
        return true;
    }

    private static String formatTicks(int ticks) {
        int totalSeconds = Math.max(0, ticks / 20);
        int minutes = totalSeconds / 60;
        int seconds = totalSeconds % 60;
        return minutes > 0 ? minutes + "m " + seconds + "s" : seconds + "s";
    }

    private static String formatHearts(int healthPoints) {
        return healthPoints % 2 == 0 ? Integer.toString(healthPoints / 2) : String.format("%.1f", healthPoints / 2f);
    }
}
