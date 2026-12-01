package com.gilfort.civmod.npc;

import java.util.EnumSet;

import com.gilfort.civmod.settlement.SettlementRules;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;

/**
 * The goal of a settler that flees (vault {@code Systems/Health.md}): it outranks the work goal while the {@link SettlerFlight}
 * is active, walks to the refuge and stands there until the mob is gone. Nothing runs unless a flight has started.
 */
final class FleeGoal extends Goal {

    private final Settler settler;
    private final SettlerFlight flight;
    private long nextPath;

    FleeGoal(Settler settler, SettlerFlight flight) {
        this.settler = settler;
        this.flight = flight;
        setFlags(EnumSet.of(Goal.Flag.MOVE));
    }

    @Override
    public boolean canUse() {
        return flight.active() && settler.level() instanceof ServerLevel level && flight.holdsSettler(level.getGameTime())
                && !settler.isSleeping() && !settler.isAway();
    }

    /** The flight ends here, in the same check, once no mob goes for the settler any more. */
    @Override
    public boolean canContinueToUse() {
        return settler.level() instanceof ServerLevel level && flight.holdsSettler(level.getGameTime()) && !settler.isSleeping() && !settler.isAway();
    }

    @Override
    public void start() {
        settler.standUp();
        settler.getNavigation().stop();
        nextPath = 0L;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        long now = settler.level().getGameTime();
        if (now < nextPath) {
            return;
        }
        nextPath = now + ThreatRules.REPATH_TICKS;
        flight.refuge().map(FleeRefuge::where).ifPresent(this::goTo);
    }

    private void goTo(BlockPos spot) {
        if (SettlementRules.horizontalDistance(settler.blockPosition(), spot) <= ThreatRules.ARRIVED_BLOCKS) {
            settler.getNavigation().stop();
        } else {
            settler.getNavigation().moveTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, ThreatRules.FLIGHT_SPEED);
        }
    }
}
