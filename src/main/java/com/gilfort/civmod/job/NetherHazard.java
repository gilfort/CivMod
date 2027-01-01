package com.gilfort.civmod.job;

import java.util.Optional;
import java.util.OptionalInt;

import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerDamage;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The danger behind the portal (vault {@code Jobs/Netherminer.md}): one roll for each full hour away. A hit is ordinary
 * damage of its own type, so armor lowers it and wears; it never kills ({@link SettlerDamage}). Fire Resistance potions
 * from the settler's pockets hold hits off ({@link FireWard}). Live trips and catch-up take an hour the same way
 * ({@link #hour}).
 */
public final class NetherHazard {

    private static final int PERCENT = 100;

    /** The damage of every hour instead of a roll, 0 for a miss; null to roll (for tests). */
    private @Nullable Integer forced;
    /** What the potion drunk last still holds off; null before the first. */
    private @Nullable FireWard ward;

    /**
     * One roll.
     *
     * @param random        the source of the roll
     * @param chancePercent the chance of a hit
     * @param min           the least damage of a hit
     * @param max           the most damage of a hit; below {@code min} it counts as {@code min}
     * @return the damage, 0 for no hit
     */
    public static int damage(RandomSource random, int chancePercent, int min, int max) {
        if (random.nextInt(PERCENT) >= chancePercent) {
            return 0;
        }
        return min + random.nextInt(Math.max(min, max) - min + 1);
    }

    /**
     * Hurts a settler behind the portal. Hits follow each other without the pause of a fight, so that none is lost when
     * several hours pass at once.
     *
     * @param level   the level
     * @param settler the settler
     * @param damage  the damage before armor
     */
    public static void hit(ServerLevel level, Settler settler, float damage) {
        settler.damageCooldownTime = 0;
        settler.hurtServer(level, SettlerDamage.netherInjury(level), damage);
    }

    /**
     * One full hour behind the portal: rolls with the server config and hurts on a hit. A hit that no potion covers any
     * more drinks a Fire Resistance potion from the pockets, if there is one; the empty bottle goes to the finds.
     *
     * @param level   the level
     * @param settler the settler
     * @param day     the day of the trip
     * @param finds   what the settler brings back
     */
    void hour(ServerLevel level, Settler settler, long day, JobBuffer finds) {
        int damage = forced != null ? forced : damage(settler.getRandom(), CivModConfig.NETHERMINER_HIT_CHANCE_PERCENT.get(),
                CivModConfig.NETHERMINER_DAMAGE_MIN.get(), CivModConfig.NETHERMINER_DAMAGE_MAX.get());
        if (damage <= 0) {
            return;
        }
        float taken = heldOff(settler, day, damage, finds);
        if (taken > 0) {
            hit(level, settler, taken);
        }
    }

    /** @return what of a hit gets through the potion drunk */
    private float heldOff(Settler settler, long day, float damage, JobBuffer finds) {
        if (ward == null || !ward.covers(day)) {
            drink(settler, day, finds).ifPresent(drunk -> ward = drunk);
        }
        if (ward == null || !ward.covers(day)) {
            return damage;
        }
        float taken = damage * ward.damageTaken();
        ward = ward.afterHit();
        return taken;
    }

    /** @return what the first Fire Resistance potion of the pockets holds off, once drunk */
    private static Optional<FireWard> drink(Settler settler, long day, JobBuffer finds) {
        Container inventory = settler.getInventory();
        OptionalInt slot = NetherminerSupply.pocketSlots().filter(pocket -> FireWard.of(inventory.getItem(pocket), day).isPresent()).findFirst();
        if (slot.isEmpty()) {
            return Optional.empty();
        }
        Optional<FireWard> drunk = FireWard.of(inventory.getItem(slot.getAsInt()), day);
        inventory.removeItem(slot.getAsInt(), 1);
        finds.add(new ItemStack(Items.GLASS_BOTTLE));
        return drunk;
    }

    /** @return what the potion drunk last still holds off, to save */
    Optional<FireWard> ward() {
        return Optional.ofNullable(ward);
    }

    /** @param saved the saved ward */
    void restore(Optional<FireWard> saved) {
        ward = saved.orElse(null);
    }

    /** @param damage the damage of every following hour instead of a roll, 0 for no hit */
    void force(int damage) {
        forced = damage;
    }
}
