package vice.sol_valheim.fabric;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import vice.sol_valheim.ConsumptionSystem;
import vice.sol_valheim.ModConfig;
import vice.sol_valheim.SOLValheim;
import vice.sol_valheim.accessors.PlayerEntityMixinDataAccessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.UUID;

/** Opt-in server-side player entity probe, never registered in the player list. */
final class PlayerConsumptionRegression {
    private static final Logger LOG = LoggerFactory.getLogger("sol_valheim/player_regression");
    private PlayerConsumptionRegression() {}
    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    static void run(MinecraftServer server) {
        int slots = SOLValheim.Config.common.maxSlots;
        try {
            SOLValheim.Config.common.maxSlots = 2;
            var player = new ServerPlayer(server, server.overworld(),
                    new GameProfile(UUID.fromString("3cbd836e-1659-4b9c-b4fd-199ac9c963c0"), "SOLFixture"));
            var accessor = (PlayerEntityMixinDataAccessor) player;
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
            require(ConsumptionSystem.commit(player, milk) && stomach.DrinkSlot != null,
                    "non-eat drink fallback service records separate slot");
            require(!ConsumptionSystem.commit(player, milk), "fresh drink rejects repeat");
            require(stomach.ItemEntries.size() == 2, "drink leaves food intact");
            LOG.info("SOL_PLAYER_CASE_PASS drink_service");
            var rotten = new ItemStack(Items.ROTTEN_FLESH, 2);
            player.eat(server.overworld(), rotten);
            require(rotten.getCount() == 1 && !stomach.hasActiveFood(), "actual rotten flesh eat purges stomach");
            LOG.info("SOL_PLAYER_CASE_PASS purge");
            LOG.info("SOL_PLAYER_REGRESSION_PASS");
        } finally {
            SOLValheim.Config.common.maxSlots = slots;
        }
    }
}
