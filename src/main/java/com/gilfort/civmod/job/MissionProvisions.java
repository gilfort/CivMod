package com.gilfort.civmod.job;

import java.util.List;

import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.mission.EquipmentRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

/**
 * The provisions a settler takes on a mission (vault {@code Systems/Mission Jobs.md}): food from the supply it eats from,
 * its pockets first and then the nearest Pantry that would serve it. The food is used up at departure; what there is of
 * the full ration gives that share of the success bonus, and the settler leaves either way.
 */
final class MissionProvisions {

    private MissionProvisions() {
    }

    /**
     * Takes the food for a mission.
     *
     * @param level the level
     * @param shell the Settler Shell of the departing settler
     * @param days  the days of the mission
     * @return what the food taken adds to the success chance
     */
    static double take(ServerLevel level, SettlerWork shell, int days) {
        EquipmentRules rules = EquipmentRules.get();
        int ration = rules.foodPerDay() * days;
        if (ration <= 0 || rules.provisionBonus() <= 0.0) {
            return 0.0;
        }
        int missing = ration - fromPockets(level, shell, ration);
        if (missing > 0) {
            missing -= fromPantry(level, shell, missing);
        }
        return rules.provisionBonus() * (ration - missing) / ration;
    }

    /** @return how many food items the pockets gave */
    private static int fromPockets(ServerLevel level, SettlerWork shell, int wanted) {
        Settler settler = shell.settler();
        int taken = 0;
        for (int i = Settler.POCKETS_START; i < Settler.POCKETS_START + Settler.POCKETS_SIZE; i++) {
            ItemStack stack = settler.getInventory().getItem(i);
            while (taken < wanted && SettlerFood.isEdible(stack)) {
                keep(level, shell, SettlerFood.remainder(stack.split(1)));
                taken++;
            }
        }
        settler.getInventory().setChanged();
        return taken;
    }

    /** @return how many food items the Pantry gave */
    private static int fromPantry(ServerLevel level, SettlerWork shell, int wanted) {
        Settler settler = shell.settler();
        return SettlementData.get(level).settlement(settler.getSettlementId())
                .flatMap(settlement -> ClerkStorage.nearestFood(level, settlement, settler.blockPosition(), DayClock.dayTime(level),
                        shell.counters().ownPantry(), pantry -> true))
                .map(point -> fromStock(level, shell, ClerkStorage.stock(level, point.clerk(), false), wanted))
                .orElse(0);
    }

    private static int fromStock(ServerLevel level, SettlerWork shell, Stock stock, int wanted) {
        int taken = 0;
        List<ItemStack> contents = stock.contents();
        for (int slot = 0; slot < contents.size() && taken < wanted; slot++) {
            if (!SettlerFood.isEdible(contents.get(slot))) {
                continue;
            }
            for (int i = contents.get(slot).getCount(); i > 0 && taken < wanted; i--) {
                ItemStack food = stock.takeOne(slot);
                if (food.isEmpty()) {
                    break;
                }
                keep(level, shell, stock.insert(SettlerFood.remainder(food)));
                taken++;
            }
        }
        return taken;
    }

    /** What is left of an eaten item (a bowl or bottle) stays with the settler. */
    private static void keep(ServerLevel level, SettlerWork shell, ItemStack rest) {
        if (rest.isEmpty()) {
            return;
        }
        ItemStack dropped = shell.meals().addToPockets(rest);
        if (!dropped.isEmpty()) {
            shell.settler().spawnAtLocation(level, dropped);
        }
    }
}
