package vice.sol_valheim.accessors;

import vice.sol_valheim.ValheimFoodData;

public interface PlayerEntityMixinDataAccessor
{
    ValheimFoodData sol_valheim$getFoodData();
    void sol_valheim$setFoodDataFromServer(ValheimFoodData data);
    long sol_valheim$getFoodCompletionSequence();
}
