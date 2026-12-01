package com.gilfort.civmod.npc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.job.GuardDuty;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementRules;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Where a fleeing civilian runs to (vault {@code Systems/Health.md}): the nearest Guard Post of its settlement or the nearest
 * Guard of its settlement around it, whichever is closer; without either its own bed; without a bed away from the mob. Chosen once, when the flight
 * starts.
 *
 * @param spot  the Guard Post, the bed or the place away from the mob
 * @param guard the Guard it runs to, {@code null} for the other refuges; a Guard moves, so its place is read again
 */
record FleeRefuge(BlockPos spot, @Nullable Settler guard) {

    /**
     * @return where the settler runs to now: the place of the Guard while it lives, otherwise the stored spot
     */
    BlockPos where() {
        Settler runTo = guard;
        return runTo != null && runTo.isAlive() ? runTo.blockPosition() : spot;
    }

    /**
     * Looks for the refuge of a settler. One walk over the JobBlocks of its settlement and one query of the entities around it,
     * once for every flight.
     *
     * @param level   the level
     * @param settler the settler that flees
     * @param mob     the mob it flees from
     * @return the refuge
     */
    static FleeRefuge find(ServerLevel level, Settler settler, Mob mob) {
        Optional<Settlement> settlement = SettlementData.get(level).settlement(settler.getSettlementId());
        BlockPos here = settler.blockPosition();
        List<FleeRefuge> guarded = new ArrayList<>(guardPosts(settlement));
        guarded.addAll(guards(level, settler));
        return guarded.stream().min(Comparator.comparingDouble(refuge -> SettlementRules.horizontalDistance(here, refuge.where())))
                .or(() -> settlement.flatMap(found -> found.bedOf(settler.getUUID())).map(bed -> new FleeRefuge(bed, null)))
                .orElseGet(() -> awayFrom(settler, mob));
    }

    private static List<FleeRefuge> guardPosts(Optional<Settlement> settlement) {
        return settlement.stream().flatMap(found -> found.blocks().stream())
                .filter(block -> block.connected() && block.jobType().category() == JobCategory.GUARD)
                .map(SettlementBlock::pos).map(post -> new FleeRefuge(post, null)).toList();
    }

    private static List<FleeRefuge> guards(ServerLevel level, Settler settler) {
        return level.getEntitiesOfClass(Settler.class, settler.getBoundingBox().inflate(ThreatRules.GUARD_SEARCH_BLOCKS),
                other -> other != settler && other.isAlive() && other.getSettlementId() == settler.getSettlementId() && !other.isVisitor() && !other.isAway() && GuardDuty.holdsGuardJob(other))
                .stream().map(guard -> new FleeRefuge(guard.blockPosition(), guard)).toList();
    }

    private static FleeRefuge awayFrom(Settler settler, Mob mob) {
        Vec3 away = LandRandomPos.getPosAway(settler, ThreatRules.RUN_AWAY_BLOCKS, ThreatRules.RUN_AWAY_HEIGHT_BLOCKS, mob.position());
        return new FleeRefuge(away == null ? settler.blockPosition() : BlockPos.containing(away), null);
    }
}
