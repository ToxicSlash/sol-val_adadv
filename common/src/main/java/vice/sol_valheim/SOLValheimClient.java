package vice.sol_valheim;

import net.minecraft.client.Minecraft;

public class SOLValheimClient
{
    static FoodHUD hud;
    public static void init() {
        FoodSync.initClient(() -> Minecraft.getInstance().player);
        DietSync.initClient();
        hud = new FoodHUD();
    }
}
