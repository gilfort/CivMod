package com.gilfort.civmod.job;

import java.util.Optional;
import java.util.function.Predicate;

import com.gilfort.civmod.npc.Settler;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.util.LandRandomPos;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/**
 * The step back of a Guard that keeps its distance ({@link GuardSpecializationProfile.Footwork#KEEP_AWAY}): from an enemy closer
 * than {@value #FROM_BLOCKS} blocks it walks until about {@value #TO_BLOCKS} lie between them, straight away from it if a path
 * leads there, else to another spot further from it. It tries once per attack, so a Guard that is cornered or cannot outrun its
 * enemy still attacks, and a fight costs at most two path searches per attack.
 */
final class GuardBackOff {

    private static final double FROM_BLOCKS = 6.0;
    private static final double TO_BLOCKS = 10.0;
    /** How far up or down the other spot may lie. */
    private static final int HEIGHT_BLOCKS = 4;
    private static final double SPEED = 1.0;

    private final Settler settler;
    /** Whether it may step back: not again before its next attack. */
    private boolean due = true;
    private boolean walking;

    GuardBackOff(Settler settler) {
        this.settler = settler;
    }

    /** Forgets the walk, for a new fight or one in which the Guard no longer keeps its distance. */
    void reset() {
        due = true;
        walking = false;
    }

    /** It attacked: it may step back again. */
    void attacked() {
        due = true;
    }

    /**
     * @return whether it is on its way back
     */
    boolean walking() {
        return walking;
    }

    /**
     * One tick of a fight in which the Guard keeps its distance: starts a walk back or ends the running one.
     *
     * @param enemy   the enemy of the fight
     * @param allowed where the Guard may walk to
     * @return whether the walk back ended now
     */
    boolean tick(Mob enemy, Predicate<BlockPos> allowed) {
        if (walking) {
            if (settler.distanceToSqr(enemy) < TO_BLOCKS * TO_BLOCKS && !settler.getNavigation().isDone()) {
                return false;
            }
            settler.getNavigation().stop();
            walking = false;
            return true;
        }
        // In the air there is no path to search, as after a hit that pushes it back.
        if (due && settler.onGround() && settler.distanceToSqr(enemy) < FROM_BLOCKS * FROM_BLOCKS) {
            due = false;
            walking = wayBack(enemy, allowed).filter(path -> settler.getNavigation().moveTo(path, SPEED)).isPresent();
        }
        return false;
    }

    private Optional<Path> wayBack(Mob enemy, Predicate<BlockPos> allowed) {
        Vec3 away = settler.position().subtract(enemy.position()).multiply(1.0, 0.0, 1.0).normalize();
        // Half a block further, so the walk does not end just short of the distance.
        Vec3 straight = enemy.position().add(away.scale(TO_BLOCKS + 0.5));
        return pathTo(BlockPos.containing(straight.x, settler.getY(), straight.z), allowed).or(() -> {
            Vec3 other = LandRandomPos.getPosAway(settler, (int) TO_BLOCKS, HEIGHT_BLOCKS, enemy.position());
            return Optional.ofNullable(other).filter(spot -> enemy.distanceToSqr(spot) > enemy.distanceToSqr(settler.position()))
                    .flatMap(spot -> pathTo(BlockPos.containing(spot), allowed));
        });
    }

    private Optional<Path> pathTo(BlockPos spot, Predicate<BlockPos> allowed) {
        return allowed.test(spot) ? Optional.ofNullable(settler.getNavigation().createPath(spot, 1)).filter(Path::canReach)
                : Optional.empty();
    }
}
