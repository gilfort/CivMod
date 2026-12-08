package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.settlement.GuardMode;

import net.minecraft.SharedConstants;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The test double of a Guard Specialization: it differs from the Guard in what a Specialization can set, the block chance
 * aside, which the Knight's own tests cover. It lives in the package of the Job loops, as the interface it implements is
 * internal.
 */
public final class TestGuardSpecialization implements GuardSpecializationProfile {

    private static final int PLAIN_WEAPON_TOP_SKILL = 40;
    private static final double RANGE_BLOCKS = 24.0;
    /** It retreats below this share of its health: 6 of 20 retreats, 7 does not. */
    private static final int RETREAT_BELOW_PERCENT = 35;

    /**
     * @param job a Job of the Guard category
     * @return how far its attack looks, in blocks; the attack is internal, so tests outside this package ask here
     */
    public static double sightBlocks(Job job) {
        return GuardSpecializationProfile.of(job).attack(job).sightBlocks();
    }

    /**
     * @param settler a settler whose first Job is a Guard Job
     * @return the weapon it would draw now, in Guard mode and before it has an enemy
     */
    public static ItemStack drawsNow(Settler settler) {
        SettlerJob job = settler.getJobs().getFirst();
        return GuardSpecializationProfile.of(job).armament(settler.getWork(), job, GuardMode.GUARD, Optional.empty())
                .map(Armament::weapon).orElse(ItemStack.EMPTY);
    }

    /** Its weapon is the trident, which is none of the Guard's; any one is fine up to skill 40, then it has to be enchanted. */
    @Override
    public ToolKind weapon() {
        return new ToolKind(stack -> stack.is(Items.TRIDENT), () -> Items.TRIDENT,
                skill -> new ToolStaircase.Rule(ToolTiers.MAX_TIER, ToolStaircase.NO_TIER, skill > PLAIN_WEAPON_TOP_SKILL), ToolKind.Best.BY_RANK);
    }

    /** It looks 24 blocks far, needs no way to the mob and hits from where it stands: 7 damage every second. */
    @Override
    public GuardAttack attack(Job job) {
        return new GuardAttack() {
            @Override
            public double sightBlocks() {
                return RANGE_BLOCKS;
            }

            @Override
            public boolean canGetAt(Settler guard, Mob mob) {
                return true;
            }

            @Override
            public boolean inReach(Settler guard, Mob mob) {
                return guard.distanceTo(mob) <= RANGE_BLOCKS;
            }

            @Override
            public int strike(ServerLevel level, Settler guard, Mob mob, ItemStack weapon, int skill) {
                mob.hurtServer(level, level.damageSources().mobAttack(guard), 7.0F);
                return SharedConstants.TICKS_PER_SECOND;
            }
        };
    }

    @Override
    public Optional<OffhandGear> offhandGear() {
        return Optional.of(new OffhandGear(stack -> stack.is(Items.SHIELD), () -> Items.SHIELD, OffhandGear.Amounts.ONE,
                stack -> false, ThoughtBubble.NO_TOOL));
    }

    @Override
    public double walkingFactor() {
        return 0.5;
    }

    @Override
    public int retreatBelowPercent() {
        return RETREAT_BELOW_PERCENT;
    }
}
