package com.gilfort.civmod.job;

import java.util.EnumSet;
import java.util.Optional;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.ThreatRules;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;

/**
 * The goal that walks a Guard to its Guard Post while it retreats, and to the spot of a help call while it answers one (vault
 * {@code Jobs/Guard.md}, spec #357). It sits between the fight of the Guard ({@link GuardFight}) and the work goal: a fight that
 * starts takes the walk over, and the work goal waits until the Guard has arrived. Nothing runs for a settler that does not
 * retreat and answers no call; for it the checks end at a field that is empty.
 */
final class GuardMarch extends Goal {

    private final Settler settler;
    private final GuardRetreat retreat;
    private final Runnable endBreak;
    private final SettlerWork shell;
    private long nextPath;

    GuardMarch(Settler settler, GuardRetreat retreat, Runnable endBreak, SettlerWork shell) {
        this.settler = settler;
        this.retreat = retreat;
        this.endBreak = endBreak;
        this.shell = shell;
        setFlags(EnumSet.of(Goal.Flag.MOVE));
    }

    @Override
    public boolean canUse() {
        return destination().isPresent();
    }

    @Override
    public boolean canContinueToUse() {
        return destination().isPresent();
    }

    @Override
    public void start() {
        endBreak.run();
        nextPath = 0L;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        Optional<BlockPos> spot = destination();
        if (spot.isEmpty()) {
            return;
        }
        if (retreat.isThere(spot.get())) {
            settler.getNavigation().stop();
            retreat.arrived();
            return;
        }
        long now = settler.level().getGameTime();
        if (now >= nextPath) {
            nextPath = now + ThreatRules.REPATH_TICKS;
            BlockPos at = spot.get();
            settler.getNavigation().moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, ThreatRules.FLIGHT_SPEED);
        }
    }

    /**
     * The walk is over, or a fight took it: when nothing is left to walk to, the Guard decides what to do next at once (it rests
     * at its post, or goes back to its post or route), instead of up to five seconds later.
     */
    @Override
    public void stop() {
        if (settler.level() instanceof ServerLevel level && settler.isAlive() && destination().isEmpty()) {
            settler.getNavigation().stop();
            shell.decideNow(level);
        }
    }

    private Optional<BlockPos> destination() {
        return settler.level() instanceof ServerLevel level ? retreat.destination(level.getGameTime()) : Optional.empty();
    }
}
