package com.gilfort.civmod.npc;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.neoforged.neoforge.common.NeoForge;

/**
 * The target goal that makes a hostile mob go for settlers (vault {@code Systems/Health.md}). It is the vanilla scan for the
 * nearest target ({@link NearestAttackableTargetGoal}: every 10 ticks on average, only while the mob has no target, with line
 * of sight) with two differences: visitors of the inn and settlers that are away are no targets, and a pick posts the
 * {@link MobTargetsSettlerEvent}. {@link MobTargets} adds it to the mobs near a settlement.
 */
public class SettlerTargetGoal extends NearestAttackableTargetGoal<Settler> {

    /** The vanilla default for the scan of a target goal, spelled out because the constant there is private. */
    private static final int DEFAULT_SCAN_INTERVAL_TICKS = 10;

    /**
     * @param mob the mob that goes for settlers
     */
    public SettlerTargetGoal(Mob mob) {
        super(mob, Settler.class, DEFAULT_SCAN_INTERVAL_TICKS, true, false, SettlerTargetGoal::isTarget);
    }

    /**
     * @param candidate an entity the scan found
     * @param level     the level of the mob
     * @return whether a mob may pick it: a settler that takes part in targeting and is not away
     */
    private static boolean isTarget(LivingEntity candidate, ServerLevel level) {
        return candidate instanceof Settler settler && Participation.TARGETING.includes(settler) && !settler.isAway();
    }

    @Override
    public void start() {
        super.start();
        if (mob.getTarget() instanceof Settler settler) {
            NeoForge.EVENT_BUS.post(new MobTargetsSettlerEvent(mob, settler));
        }
    }
}
