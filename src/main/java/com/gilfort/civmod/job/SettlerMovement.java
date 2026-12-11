package com.gilfort.civmod.job;

import java.util.function.BooleanSupplier;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * Walking and anti-stuck of the Settler Shell: the walking target, its reach and the progress towards it. A settler that
 * makes no progress for {@link CivModConfig#antiStuckTicks} is teleported to a standing spot at its target, if the loop
 * of its job allows it. The shell sets the activity a walk is for; this module only moves the settler.
 */
final class SettlerMovement {

    /** Navigation speed of every walk. */
    private static final double WALK_SPEED = 0.6;
    /** How much closer a settler must come to count as progress, in blocks. */
    private static final double PROGRESS_STEP = 1.0;
    /** How far above or below its target a settler still stands at it, in blocks. */
    private static final double TARGET_HEIGHT = 3.0;

    private final Settler settler;
    private final SettlerRest resting;
    private @Nullable BlockPos target;
    /** Reach of the current walking target (for a job step: the reach of its {@link JobStep.Walk}). */
    private double reach = SettlerWork.REACH;
    private double bestDistance = Double.MAX_VALUE;
    private long lastProgressTick;

    /**
     * @param settler the settler
     * @param resting the settler's rest, which knows the spot to step off a bed to
     */
    SettlerMovement(Settler settler, SettlerRest resting) {
        this.settler = settler;
        this.resting = resting;
    }

    /**
     * Starts a walk to a target: down from a bed first, then the path.
     *
     * @param level the level
     * @param pos   the target
     * @param reach how close the settler has to come
     */
    void walkTo(ServerLevel level, BlockPos pos, double reach) {
        this.reach = reach;
        stepOffBed(level);
        target = pos.immutable();
        resetProgress(level);
        navigateTo(pos);
    }

    /**
     * Takes up a target again without starting a path (a conversation is over: {@link #walkBackIfAway} follows).
     *
     * @param level  the level
     * @param pos    the target, null for none
     * @param reach  its reach
     */
    void resume(ServerLevel level, @Nullable BlockPos pos, double reach) {
        target = pos;
        this.reach = reach;
        resetProgress(level);
        settler.getNavigation().stop();
    }

    /** Requests the path to the target again if the settler is not there (the idle stroll's stop clears it). */
    void walkBackIfAway() {
        BlockPos current = target;
        if (current != null && !isAtTarget()) {
            navigateTo(current);
        }
    }

    /** Forgets the target: nothing to walk to. */
    void clear() {
        target = null;
    }

    /**
     * @param reach the reach of the current target (a job step's walk brings its own)
     */
    void setReach(double reach) {
        this.reach = reach;
    }

    /**
     * @return the walking target, null for none
     */
    @Nullable BlockPos target() {
        return target;
    }

    /**
     * @return the reach of the current target
     */
    double reach() {
        return reach;
    }

    /**
     * Keeps a walk going: being at the target or coming closer is progress; a settler without progress for too long is
     * teleported to its target if {@code teleports} allows it, and a finished path is requested again.
     *
     * @param level     the level
     * @param teleports whether the loop of the walk lets the settler be teleported when stuck
     */
    void checkStuck(ServerLevel level, BooleanSupplier teleports) {
        BlockPos current = target;
        if (current == null) {
            return;
        }
        double distance = settler.position().distanceTo(Vec3.atCenterOf(current));
        if (isAtTarget()) {
            // Being there is progress: a settler that stood at its target for long (a Clerk at its counter, a customer
            // in the queue) and is pushed away walks back instead of being teleported at once.
            bestDistance = distance;
            lastProgressTick = level.getGameTime();
            return;
        }
        if (distance < bestDistance - PROGRESS_STEP) {
            bestDistance = distance;
            lastProgressTick = level.getGameTime();
        } else if (level.getGameTime() - lastProgressTick > CivModConfig.antiStuckTicks() && teleports.getAsBoolean()) {
            Vec3 spot = StandingSpots.standingSpot(level, current, reach);
            settler.teleportTo(spot.x, spot.y, spot.z);
            settler.getNavigation().stop();
            lastProgressTick = level.getGameTime();
        } else if (settler.getNavigation().isDone()) {
            stepOffBed(level);
            navigateTo(current);
        }
    }

    /**
     * @return whether the settler stands at its target: within the reach across, at most {@value #TARGET_HEIGHT} blocks
     *         above or below
     */
    boolean isAtTarget() {
        BlockPos current = target;
        if (current == null) {
            return false;
        }
        Vec3 center = Vec3.atCenterOf(current);
        double dx = settler.getX() - center.x;
        double dz = settler.getZ() - center.z;
        return dx * dx + dz * dz <= reach * reach && Math.abs(settler.getY() - current.getY()) <= TARGET_HEIGHT;
    }

    /** Gets down from a bed the settler stands on before it walks ({@link SettlerRest#offBedSpot}). */
    private void stepOffBed(ServerLevel level) {
        resting.offBedSpot(level).ifPresent(spot -> settler.teleportTo(spot.x, spot.y, spot.z));
    }

    private void resetProgress(ServerLevel level) {
        bestDistance = Double.MAX_VALUE;
        lastProgressTick = level.getGameTime();
    }

    private void navigateTo(BlockPos pos) {
        settler.getNavigation().moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, WALK_SPEED);
    }
}
