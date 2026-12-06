package com.gilfort.civmod.npc;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Where a corpse lies (vault {@code Jobs/Undertaker.md}): on the nearest solid ground without fluid within
 * {@value #RANGE_BLOCKS} blocks of the death. It is looked for once, at the death; blocks of unloaded chunks are left out.
 */
final class CorpseSpot {

    static final int RANGE_BLOCKS = 8;
    /** The room the middle of a corpse needs on its spot, as wide as a settler stands. */
    private static final double FOOTPRINT_WIDTH_BLOCKS = 0.6;

    private CorpseSpot() {
    }

    /**
     * @param level the level
     * @param death where the settler died
     * @return the nearest safe spot, or the point of death if there is none in range
     */
    static Vec3 near(ServerLevel level, Vec3 death) {
        BlockPos center = BlockPos.containing(death);
        Vec3 nearest = death;
        double nearestSqr = (double) RANGE_BLOCKS * RANGE_BLOCKS;
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-RANGE_BLOCKS, -RANGE_BLOCKS, -RANGE_BLOCKS),
                center.offset(RANGE_BLOCKS, RANGE_BLOCKS, RANGE_BLOCKS))) {
            // A spot in this block can be no nearer than the block itself, so the far ones are skipped unread.
            if (new AABB(pos).distanceToSqr(death) > nearestSqr || !isDryAndLoaded(level, pos)) {
                continue;
            }
            double floor = level.getBlockFloorHeight(pos);
            if (!DismountHelper.isBlockFloorValid(floor)) {
                continue;
            }
            Vec3 spot = new Vec3(pos.getX() + 0.5, pos.getY() + floor, pos.getZ() + 0.5);
            double distanceSqr = spot.distanceToSqr(death);
            if (distanceSqr <= nearestSqr && hasRoom(level, spot)) {
                nearest = spot;
                nearestSqr = distanceSqr;
            }
        }
        return nearest;
    }

    private static boolean isDryAndLoaded(ServerLevel level, BlockPos pos) {
        return level.isLoaded(pos) && level.getFluidState(pos).isEmpty() && level.getFluidState(pos.below()).isEmpty();
    }

    private static boolean hasRoom(ServerLevel level, Vec3 spot) {
        return level.noCollision(AABB.ofSize(spot.add(0.0, Corpse.HEIGHT / 2.0, 0.0), FOOTPRINT_WIDTH_BLOCKS, Corpse.HEIGHT, FOOTPRINT_WIDTH_BLOCKS));
    }
}
