package com.gilfort.civmod.job;

import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerDamage;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;

/**
 * The danger behind the portal (vault {@code Jobs/Netherminer.md}): one roll for each full hour away. A hit is ordinary
 * damage of its own type, so armor lowers it and wears; it never kills ({@link SettlerDamage}). Live trips and catch-up
 * take an hour the same way ({@link #hour}).
 */
public final class NetherHazard {

    private static final int PERCENT = 100;

    /** The damage of every hour instead of a roll, 0 for a miss; null to roll (for tests). */
    private Integer forced;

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
     * One full hour behind the portal: rolls with the server config and hurts on a hit.
     *
     * @param level   the level
     * @param settler the settler
     */
    void hour(ServerLevel level, Settler settler) {
        int damage = forced != null ? forced : damage(settler.getRandom(), CivModConfig.NETHERMINER_HIT_CHANCE_PERCENT.get(),
                CivModConfig.NETHERMINER_DAMAGE_MIN.get(), CivModConfig.NETHERMINER_DAMAGE_MAX.get());
        if (damage > 0) {
            hit(level, settler, damage);
        }
    }

    /** @param damage the damage of every following hour instead of a roll, 0 for no hit */
    void force(int damage) {
        forced = damage;
    }
}
