package com.gilfort.civmod.npc;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.monster.Enemy;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

/**
 * Hostile mobs near a settlement go for settlers (vault {@code Systems/Health.md}, spec #357). A mob of the vanilla
 * {@link Enemy} interface that joins a server level within {@value #RANGE_BLOCKS} blocks of a settlement border gets one
 * {@link SettlerTargetGoal}, one step behind the players in its target selector. A mob that joins farther out gets none; it
 * keeps whatever vanilla gives it. Calm neutral mobs (an enderman, a zombified piglin) are not hostile in this sense, the same
 * rule as for the Guards ({@code GuardEnemies}).
 * <p>
 * Cost: one check per mob when it joins the level (new spawn, loaded with its chunk, changed dimension), which looks at the
 * connected JobBlocks of the level's settlements and stops at the first border in range; a level without settlements stops
 * before that. After the join there is no work of this mod per tick: the goal is the vanilla scan of a target goal.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class MobTargets {

    /** How far past a settlement border a mob may join the level and still get the goal, in blocks. */
    public static final double RANGE_BLOCKS = 64.0;
    /**
     * The place of the goal in the target selector. A lower number goes first: a zombie has the hurt-by goal at 1, players at 2
     * and villagers at 3, so settlers come after all of them.
     */
    static final int GOAL_PRIORITY = 4;

    private MobTargets() {
    }

    @SubscribeEvent
    static void onJoin(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof Mob mob && isHostile(mob)
                && !hasGoal(mob) && isNearSettlement(level, mob)) {
            mob.targetSelector.addGoal(GOAL_PRIORITY, new SettlerTargetGoal(mob));
        }
    }

    /**
     * @param mob a mob
     * @return whether it is hostile: an {@link Enemy} that is not a calm neutral mob
     */
    private static boolean isHostile(Mob mob) {
        return mob instanceof Enemy && !(mob instanceof NeutralMob);
    }

    /** A mob that joins again (loaded from a chunk again, back from another dimension) keeps the goal it got the first time. */
    private static boolean hasGoal(Mob mob) {
        return mob.targetSelector.getAvailableGoals().stream().anyMatch(wrapped -> wrapped.getGoal() instanceof SettlerTargetGoal);
    }

    private static boolean isNearSettlement(ServerLevel level, Mob mob) {
        return SettlementData.get(level).settlements().stream()
                .anyMatch(settlement -> JobAssignments.distancePastBorder(settlement, mob.blockPosition()) <= RANGE_BLOCKS);
    }
}
