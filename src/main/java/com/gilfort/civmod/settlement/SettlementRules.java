package com.gilfort.civmod.settlement;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.block.JobBlockSettlers;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.core.BlockPos;

/**
 * Numeric rules of settlements and JobBlocks (vault {@code Systems/Settlement.md}, {@code Systems/JobBlock.md}).
 */
public final class SettlementRules {

    /** Lowest JobBlock level. */
    public static final int MIN_LEVEL = 1;
    /** Highest JobBlock level. */
    public static final int MAX_LEVEL = 5;
    /** Join radius per JobBlock level in blocks. */
    public static final int JOIN_RADIUS_PER_LEVEL = 10;
    /** Exclusion radius per JobBlock level in blocks. */
    public static final int EXCLUSION_RADIUS_PER_LEVEL = 30;
    /** Join radius of a Center Block in blocks, at every level. */
    public static final int CENTER_JOIN_RADIUS = 25;
    /** Exclusion radius of a Center Block in blocks, at every level. */
    public static final int CENTER_EXCLUSION_RADIUS = 75;
    /** Whole days a settlement stays after losing its last Center Block; it dissolves on the morning after them. */
    public static final int CENTERLESS_DAYS = 3;
    /** Maximum skill level per JobBlock level. */
    public static final int SKILL_CAP_PER_LEVEL = 20;
    /** The most settlers a JobBlock holds in one Job (with its Specializations), whatever its datapack file says. */
    public static final int MAX_SETTLERS = 10;

    /** Served Clerks a Warehouse links per level (index 0 = level 1). */
    private static final int[] SERVED_CLERKS = {2, 4, 6, 8, 12};

    /** Containers a Clerk JobBlock links as storage per level (index 0 = level 1). */
    private static final int[] CLERK_STORAGE = {2, 4, 6, 10, 16};
    /** Stand spots per Clerk JobBlock. */
    public static final int MAX_STAND_SPOTS = 8;
    /** Blocks between a Stage and its Sound center at most (vault {@code Systems/Entertainment.md}). */
    public static final int MAX_SOUND_DISTANCE = 24;
    /** Ledgers a Clerk JobBlock takes at most (vault {@code Jobs/Clerk.md}). */
    public static final int MAX_LEDGERS = 3;
    /** Slots a Pantry gains per JobBlock level above 1 (vault {@code Jobs/Tavern Host.md}). */
    private static final int PANTRY_SLOTS_PER_LEVEL = 9;

    /** The exclusion radius of an Extension Block in join radii, the same ratio as a JobBlock's. */
    private static final int EXTENSION_EXCLUSION_FACTOR = 3;

    private SettlementRules() {
    }

    /**
     * @param block a block of a settlement's chain
     * @return the join radius around it
     */
    public static int joinRadius(BorderBlock block) {
        return switch (block) {
            case SettlementBlock jobBlock -> joinRadius(jobBlock);
            case ExtensionBlock _ -> CivModConfig.LANTERN_JOIN_RADIUS.get();
        };
    }

    /**
     * @param block a block of a settlement's chain
     * @param pos   a position
     * @return whether the position lies inside the block's join circle, height ignored
     */
    static boolean covers(BorderBlock block, BlockPos pos) {
        return distancePastRadius(pos, block.pos(), joinRadius(block)) <= 0.0;
    }

    /**
     * @param block a block of a settlement's chain
     * @return the exclusion radius around it
     */
    static int exclusionRadius(BorderBlock block) {
        return switch (block) {
            case SettlementBlock jobBlock -> exclusionRadius(jobBlock);
            case ExtensionBlock extension -> EXTENSION_EXCLUSION_FACTOR * joinRadius(extension);
        };
    }

    /**
     * @param level a JobBlock level
     * @return the level clamped to the valid range
     */
    public static int clampLevel(int level) {
        return Math.max(MIN_LEVEL, Math.min(MAX_LEVEL, level));
    }

    /**
     * A new or waiting JobBlock connects if it lies within the join radius of an already connected JobBlock; its own
     * level only counts once it is connected (so the outline shown to players is exactly the border).
     *
     * @param level the level of the connected JobBlock
     * @return the join radius around that JobBlock
     */
    public static int joinRadius(int level) {
        return JOIN_RADIUS_PER_LEVEL * level;
    }

    /**
     * @param block a settlement's JobBlock
     * @return the join radius around that block; fixed for a Center Block
     */
    public static int joinRadius(SettlementBlock block) {
        return block.isCenter() ? CENTER_JOIN_RADIUS : joinRadius(block.level());
    }

    /**
     * @param block a settlement's JobBlock
     * @return the exclusion radius around that block; fixed for a Center Block
     */
    static int exclusionRadius(SettlementBlock block) {
        return block.isCenter() ? CENTER_EXCLUSION_RADIUS : exclusionRadius(block.level());
    }

    /**
     * @param level the level of a settlement's JobBlock
     * @return the exclusion radius around that block
     */
    public static int exclusionRadius(int level) {
        return EXCLUSION_RADIUS_PER_LEVEL * level;
    }

    /** The JobBlock level of the first apprentice place. */
    public static final int FIRST_APPRENTICE_LEVEL = 4;
    /** The JobBlock level of the second apprentice place. */
    public static final int SECOND_APPRENTICE_LEVEL = 5;

    /**
     * @param level a JobBlock level
     * @return the apprentice places of a JobBlock at that level, on top of its normal places
     */
    public static int apprenticePlaces(int level) {
        if (level >= SECOND_APPRENTICE_LEVEL) {
            return 2;
        }
        return level >= FIRST_APPRENTICE_LEVEL ? 1 : 0;
    }

    /**
     * @param level the JobBlock level
     * @return the maximum skill level an NPC can reach at this JobBlock
     */
    public static int skillCap(int level) {
        return SKILL_CAP_PER_LEVEL * level;
    }

    /**
     * @param baseJob a Base Job a JobBlock offers
     * @param level   the JobBlock level
     * @return how many settlers the JobBlock holds in that Base Job and its Specializations: the {@code settlers} list
     *         of {@code civmod_job_blocks/<job>.json} ({@link JobBlockSettlers#settlers}), 1 without one
     */
    public static int capacity(Job baseJob, int level) {
        return JobBlockSettlers.settlers(baseJob, level);
    }

    /**
     * @param level the Warehouse level
     * @return how many Served Clerks a Warehouse uses at that level: 2 / 4 / 6 / 8 / 12
     */
    public static int servedClerks(int level) {
        return SERVED_CLERKS[clampLevel(level) - MIN_LEVEL];
    }

    /**
     * @param level the Clerk JobBlock level
     * @return how many linked containers a Clerk JobBlock uses at that level: 2 / 4 / 6 / 10 / 16
     */
    public static int clerkStorage(int level) {
        return CLERK_STORAGE[clampLevel(level) - MIN_LEVEL];
    }

    /**
     * @param blockJob the Job a JobBlock was made for
     * @param level    the JobBlock level
     * @return the storage slots of the block: none for a Clerk (its storage is linked containers only), a Pantry
     *         27 + 9 per level above 1 (27 / 36 / 45 / 54 / 63), 27 for every other Job
     */
    public static int storageSlots(Job blockJob, int level) {
        if (blockJob == ModJobs.CLERK.get()) {
            return 0;
        }
        if (blockJob != ModJobs.TAVERN_HOST.get()) {
            return JobBlockEntity.SLOTS;
        }
        return JobBlockEntity.SLOTS + PANTRY_SLOTS_PER_LEVEL * (clampLevel(level) - MIN_LEVEL);
    }

    /**
     * @param blockJob the Job a JobBlock was made for
     * @return whether the block has a till behind its storage slots: a Pantry
     */
    public static boolean hasTill(Job blockJob) {
        return blockJob == ModJobs.TAVERN_HOST.get();
    }

    /**
     * @param blockJob the Job a JobBlock was made for
     * @param level    the JobBlock level
     * @return all slots of the block's container: the storage, and behind it the till of a Pantry
     */
    public static int containerSlots(Job blockJob, int level) {
        return storageSlots(blockJob, level) + (hasTill(blockJob) ? 1 : 0);
    }

    /**
     * Horizontal (cylinder) distance, ignoring the height difference.
     *
     * @param a first position
     * @param b second position
     * @return the horizontal distance in blocks
     */
    public static double horizontalDistance(BlockPos a, BlockPos b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * The shape of a settlement border: a circle of the join radius around a connected JobBlock, height ignored. The border
     * is the union of those circles.
     *
     * @param pos      a position
     * @param jobBlock a connected JobBlock
     * @param radius   its join radius ({@link #joinRadius(BorderBlock)})
     * @return how many blocks the position lies beyond the circle: 0 or less inside it
     */
    public static double distancePastRadius(BlockPos pos, BlockPos jobBlock, int radius) {
        return horizontalDistance(pos, jobBlock) - radius;
    }
}
