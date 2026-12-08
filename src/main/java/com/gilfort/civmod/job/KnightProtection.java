package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModAttachments;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;

/**
 * The protection of the Knight (vault {@code Jobs/Knight.md}, spec #425): an enemy that goes for a civilian goes for a Knight
 * instead, the nearest one of the civilian's settlement within 10 blocks of the civilian that sees the enemy, is within the
 * enemy's follow range and is fit to stand for others ({@link GuardRetreat#standsForOthers}). A Knight without a shield
 * protects too.
 * <p>
 * Cost: nothing scans. It hangs on vanilla's change of a target, which a goal-driven mob repeats about every 2 ticks while it
 * hunts, so a Knight that arrives later takes the mob over. For these a mob costs one query of the entities around the civilian
 * a second at most; the other target changes end at the first checks. A brain-driven mob (piglin, hoglin, zoglin) reports its
 * target only when it picks it, so each such pick is looked at.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class KnightProtection {

    /** How far a Knight may be from the civilian it protects, in blocks. */
    private static final double REACH_BLOCKS = 10.0;
    /** How long a mob that sets its target again waits between two searches for a Knight, in ticks. */
    private static final int SEARCH_INTERVAL_TICKS = 20;

    private KnightProtection() {
    }

    @SubscribeEvent
    static void onTarget(LivingChangeTargetEvent event) {
        // The order matters: this runs about every 2 ticks per hunting mob, and the search of the level comes last.
        if (event.getNewAboutToBeSetTarget() instanceof Settler civilian && event.getEntity() instanceof Mob mob
                && mob.level() instanceof ServerLevel level && GuardDuty.isCivilian(civilian) && GuardEnemies.isEnemy(mob)
                && (isBrainPick(event) || takeSearchTurn(mob, level.getGameTime()))) {
            protector(level, civilian, mob).ifPresent(event::setNewAboutToBeSetTarget);
        }
    }

    /**
     * A brain reports a target once. It must not wait: the target goal that the mod gives a hostile brain-driven mob sets a
     * target the mob never reads, and its search would otherwise use up the turn of the pick that counts.
     */
    private static boolean isBrainPick(LivingChangeTargetEvent event) {
        return event.getTargetType() == LivingChangeTargetEvent.LivingTargetType.BEHAVIOR_TARGET;
    }

    /** Whether the mob's wait is over; if so, the next one starts. */
    private static boolean takeSearchTurn(Mob mob, long now) {
        if (now < mob.getData(ModAttachments.NEXT_PROTECTOR_SEARCH)) {
            return false;
        }
        mob.setData(ModAttachments.NEXT_PROTECTOR_SEARCH, now + SEARCH_INTERVAL_TICKS);
        return true;
    }

    private static Optional<Settler> protector(ServerLevel level, Settler civilian, Mob mob) {
        long now = level.getGameTime();
        return GuardDuty.guardsAround(level, civilian, REACH_BLOCKS).stream()
                .sorted(Comparator.comparingDouble(civilian::distanceToSqr))
                .filter(guard -> isKnight(guard) && guard.getWork().guardRetreat().standsForOthers(now))
                // The ray of the sight check comes last, nearest Knight first, so most searches cast one.
                .filter(knight -> mob.canAttack(knight) && canFollow(mob, knight) && knight.hasLineOfSight(mob))
                .findFirst();
    }

    /** A target goal drops a target beyond the follow range at once, so such a Knight could not hold the mob. */
    private static boolean canFollow(Mob mob, Settler knight) {
        double range = mob.getAttributeValue(Attributes.FOLLOW_RANGE);
        return mob.distanceToSqr(knight) <= range * range;
    }

    private static boolean isKnight(Settler guard) {
        return GuardDuty.guardJob(guard).filter(job -> GuardSpecializationProfile.of(job).protectsCivilians()).isPresent();
    }
}
