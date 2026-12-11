package vice.sol_valheim.fabric;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.GameRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import vice.sol_valheim.*;
import vice.sol_valheim.accessors.DietDataAccessor;
import vice.sol_valheim.accessors.PlayerEntityMixinDataAccessor;

/** Opt-in focused two-real-client isolation fixture. */
final class IsolationServerRegression {
    private static final Logger LOG = LoggerFactory.getLogger("sol_valheim/isolation_server");
    private ServerPlayer a, b;
    private int phase;
    private boolean mealsIssued;
    private long sequenceA, sequenceB;

    static boolean enabled() {
        return "true".equals(System.getenv("SOL_CONNECTED_ISOLATION"));
    }

    static void register() {
        var probe = new IsolationServerRegression();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            SOLValheim.Config.common.maxSlots = 2;
            SOLValheim.Config.common.eatAgainPercentage = 0.05f;
            SOLValheim.Config.common.reEatMinimumSeconds = 0;
            // Fixture-only grace: loading and scheduling latency must not turn a
            // recipient-isolation test into an accidental diet-decay test.
            SOLValheim.Config.common.dietSystem.postEatDecayDelaySeconds = 120;
            ModConfig.clearRuntimeCaches();
            server.overworld().getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
            require(DietConfig.get("minecraft:apple").points == 7
                    && DietConfig.get("minecraft:bread").points == 4, "fixture mapping");
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            var player = handler.player;
            String name = player.getScoreboardName();
            boolean first = name.equals("SOLA");
            require(first ? probe.a == null : name.equals("SOLB") && probe.b == null, "unexpected join " + name);
            player.setGameMode(GameType.SURVIVAL);
            player.getInventory().clearContent();
            player.getInventory().selected = 0;
            if (first) {
                probe.a = player;
                probe.sequenceA = access(player).sol_valheim$getFoodCompletionSequence();
            } else {
                probe.b = player;
                probe.sequenceB = access(player).sol_valheim$getFoodCompletionSequence();
            }
            LOG.info("SOL_ISOLATION_JOIN {}", name);
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> probe.tick());
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            require(probe.phase == 3, "premature disconnect " + handler.player.getScoreboardName());
            LOG.info("SOL_ISOLATION_DISCONNECT {}", handler.player.getScoreboardName());
        });
    }

    private static PlayerEntityMixinDataAccessor access(ServerPlayer player) {
        return (PlayerEntityMixinDataAccessor) player;
    }

    private static DietData diet(ServerPlayer player) {
        return ((DietDataAccessor) player).sol_valheim$getDietData();
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new IllegalStateException("SOL_ISOLATION_SERVER " + detail);
    }

    private void tick() {
        if (a == null || b == null || phase == 3) return;
        var sa = access(a).sol_valheim$getFoodData();
        var sb = access(b).sol_valheim$getFoodData();
        var apple = new ItemStack(Items.APPLE);
        var bread = new ItemStack(Items.BREAD);
        if (phase == 0) {
            if (!mealsIssued) {
                a.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.APPLE, 2));
                b.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BREAD, 2));
                mealsIssued = true;
                LOG.info("SOL_ISOLATION_MEALS_ISSUED");
                return;
            }
            if (a.getInventory().selected != 1 || b.getInventory().selected != 1) return;
            require(sa.ItemEntries.size() == 1 && sa.getEatenFood(apple) != null
                    && sb.ItemEntries.size() == 1 && sb.getEatenFood(bread) != null,
                    "distinct stomachs after actual use");
            require(access(a).sol_valheim$getFoodCompletionSequence() == sequenceA + 1
                    && access(b).sol_valheim$getFoodCompletionSequence() == sequenceB + 1,
                    "one completion per player");
            LOG.info("SOL_ISOLATION_DIET A combat={} building={} decay={} B combat={} building={} decay={}",
                    diet(a).getPoints(DietCategory.COMBAT), diet(a).getPoints(DietCategory.BUILDING),
                    diet(a).getDecayTicks(DietCategory.COMBAT), diet(b).getPoints(DietCategory.COMBAT),
                    diet(b).getPoints(DietCategory.BUILDING), diet(b).getDecayTicks(DietCategory.BUILDING));
            require(diet(a).getPoints(DietCategory.COMBAT) == 7 && diet(b).getPoints(DietCategory.BUILDING) == 4
                    && diet(a).getPoints(DietCategory.BUILDING) == 0 && diet(b).getPoints(DietCategory.COMBAT) == 0,
                    "distinct diet points");
            LOG.info("SOL_ISOLATION_SERVER_CASE distinct");
            // Clear one target through the real console entry point, leaving the other untouched.
            var commands = a.getServer().getCommands();
            var source = a.getServer().createCommandSourceStack();
            require(commands.performPrefixedCommand(source, "solvalheim clearstomach SOLA") == 1
                    && commands.performPrefixedCommand(source, "solvalheim cleardiet SOLA") == 1,
                    "targeted clear succeeds");
            for (var player : new ServerPlayer[]{a,b})
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
            phase = 1;
        } else if (phase == 1) {
            if (a.getInventory().selected != 2 || b.getInventory().selected != 2) return;
            require(!sa.hasActiveFood() && !diet(a).hasAny()
                    && sb.ItemEntries.size() == 1 && sb.getEatenFood(bread) != null
                    && diet(b).getPoints(DietCategory.BUILDING) == 4,
                    "clearing A preserves B food and diet");
            require(!a.hasEffect(DietEffects.primary(DietCategory.COMBAT))
                    && b.hasEffect(DietEffects.primary(DietCategory.BUILDING)), "blessings isolated");
            LOG.info("SOL_ISOLATION_SERVER_CASE targeted_clear");
            for (var player : new ServerPlayer[]{a,b})
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.PAPER));
            phase = 3;
            LOG.info("SOL_ISOLATION_SERVER_PASS");
        }
    }
}
