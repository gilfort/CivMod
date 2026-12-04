package com.gilfort.civmod.job;

import java.util.List;
import java.util.OptionalInt;

import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The heal pool of an Infirmary (vault {@code Jobs/Doctor.md}, spec #368): the Doctor uses up a potion and keeps its heal
 * value as points, which it hands out to patients as needed, as the Smelter keeps fuel. The points belong to the Infirmary,
 * so its Doctors share them; they are saved with it and lost with it.
 * <p>
 * A potion comes from the collect inventory of the Infirmary and counts if it is worth something
 * ({@link TreatmentRules#healValue}); every other potion stays where it is. Its empty bottle goes into the buffer of the
 * Doctor that opened it and from there to the drop-off point.
 */
final class HealPool {

    private HealPool() {
    }

    /**
     * @param site an Infirmary
     * @return the points in its pool
     */
    static int points(JobBlockSite site) {
        return site.block().infirmary().pool();
    }

    /**
     * @param level the level
     * @param site  an Infirmary
     * @return whether a potion is there that can be opened for the pool
     */
    static boolean hasPotion(ServerLevel level, JobBlockSite site) {
        return DoctorSupply.atHand(level, site).contains(stack -> TreatmentRules.healValue(stack) > 0);
    }

    /**
     * @param level the level
     * @param site  an Infirmary
     * @return whether the pool can give: it holds points or a potion is there to open
     */
    static boolean available(ServerLevel level, JobBlockSite site) {
        return points(site) > 0 || hasPotion(level, site);
    }

    /**
     * Hands out points for one treatment. While the pool does not cover them, a potion is opened; what is not handed out
     * stays in the pool.
     *
     * @param level  the level
     * @param shell  the Doctor's Settler Shell
     * @param site   its Infirmary
     * @param wanted the points the treatment needs
     * @return the points handed out: less than wanted if pool and potions do not give more, 0 if there is nothing
     */
    static int draw(ServerLevel level, SettlerWork shell, JobBlockSite site, int wanted) {
        int pool = points(site);
        while (pool < wanted) {
            OptionalInt value = openPotion(level, shell, site);
            if (value.isEmpty()) {
                break;
            }
            // Absurd modded potions must not wrap the pool around.
            pool = (int) Math.min((long) pool + value.getAsInt(), Integer.MAX_VALUE);
        }
        int handed = Math.min(wanted, pool);
        int left = pool - handed;
        SettlementData.get(level).updateInfirmary(site.block(), state -> state.withPool(left));
        return handed;
    }

    /** Uses up the first potion of the stock that is worth something; returns its points. */
    private static OptionalInt openPotion(ServerLevel level, SettlerWork shell, JobBlockSite site) {
        Stock atHand = DoctorSupply.atHand(level, site);
        List<ItemStack> slots = atHand.contents();
        for (int slot = 0; slot < slots.size(); slot++) {
            int value = TreatmentRules.healValue(slots.get(slot));
            if (value > 0 && !atHand.takeOne(slot).isEmpty()) {
                shell.workplace(site.pos()).buffer().add(new ItemStack(Items.GLASS_BOTTLE));
                return OptionalInt.of(value);
            }
        }
        return OptionalInt.empty();
    }
}
