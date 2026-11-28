package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.CivMod;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Enemy;

/**
 * Which mobs a Guard fights (vault {@code Jobs/Guard.md}, "Enemies", "An angry neutral mob"): every mob with the vanilla
 * {@link Enemy} interface, creepers included, and every angry {@link NeutralMob} whoever provoked it. A calm neutral mob is
 * never an enemy, even when it is an {@code Enemy} too (an enderman, a zombified piglin): the neutral rule is asked first.
 * Mobs of the tag {@code civmod:guard_ignores} are left alone; it ships empty, addons fill it.
 */
public final class GuardEnemies {

    /** The mob types a Guard leaves alone. */
    public static final TagKey<EntityType<?>> IGNORED = TagKey.create(Registries.ENTITY_TYPE, CivMod.id("guard_ignores"));

    private GuardEnemies() {
    }

    /**
     * @param mob a mob
     * @return whether a Guard fights it: an angry neutral mob, else an {@link Enemy}, unless it is on the ignore tag or
     *         belongs to somebody (a tamed wolf that is angry at a skeleton is nobody's enemy)
     */
    public static boolean isEnemy(Mob mob) {
        if (mob.typeHolder().is(IGNORED) || mob instanceof OwnableEntity owned && owned.getOwnerReference() != null) {
            return false;
        }
        if (mob instanceof NeutralMob neutral) {
            return neutral.isAngry();
        }
        return mob instanceof Enemy;
    }

    /** What a scan asks about a candidate: the answers that cost something are asked in the order of {@link #pickTarget}. */
    public interface Probe<T> {

        /**
         * @param candidate an enemy within the scan radius
         * @return whether the Guard sees it and does not leave it alone at the moment
         */
        boolean seen(T candidate);

        /**
         * @param candidate an enemy the Guard sees
         * @return whether it stands close enough to the border for the Guard to go after it
         */
        boolean withinChaseLimit(T candidate);

        /**
         * The one path search of a scan.
         *
         * @param candidate an enemy the Guard sees and may go after
         * @return whether a path leads to it
         */
        boolean reachable(T candidate);

        /**
         * @param candidate an enemy to ignore for a while: too far out, or without a way to it
         */
        void leaveAlone(T candidate);
    }

    /**
     * Picks the target of a scan. The nearest candidate that is seen and not too far out gets the one path search of the scan;
     * when it fails it is left alone and the scan ends without a target (the next scan tries the next one), so a crowd of
     * mobs without a way costs one search a scan and not one each.
     *
     * @param nearestFirst the enemies within the scan radius, the nearest first
     * @param probe        the questions about a candidate
     * @return the target, empty if there is none to fight in this scan
     */
    public static <T> Optional<T> pickTarget(List<T> nearestFirst, Probe<T> probe) {
        for (T candidate : nearestFirst) {
            if (!probe.seen(candidate)) {
                continue;
            }
            if (!probe.withinChaseLimit(candidate)) {
                probe.leaveAlone(candidate);
                continue;
            }
            if (probe.reachable(candidate)) {
                return Optional.of(candidate);
            }
            probe.leaveAlone(candidate);
            return Optional.empty();
        }
        return Optional.empty();
    }
}
