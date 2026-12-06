package com.gilfort.civmod.npc;

import java.util.Optional;

import com.gilfort.civmod.block.GravestoneBlock;
import com.gilfort.civmod.block.GravestoneBlockEntity;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.settlement.DeadEntry;
import com.gilfort.civmod.settlement.DeadState;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;

/**
 * The grave of a dead settler (vault {@code Jobs/Undertaker.md}): a Gravestone that holds the dead settler, and the entry of the
 * record of the dead of its settlement that says it lies there. The block is the truth, the entry only an index for the Mortuary
 * window, so every step tolerates a settlement that is gone.
 */
public final class Burial {

    private Burial() {
    }

    /**
     * Puts a Gravestone in a free block, lets it hold the dead settler, and records the settler as buried there. Nothing is
     * destroyed: a block that is not air is left alone.
     *
     * @param level    the level
     * @param dead     the dead settler as the grave keeps it, without its gear
     * @param mortuary the Mortuary whose Undertaker buries it; the grave remembers it, so a revival can give the spot back
     * @param at       the block the Gravestone stands in
     * @param facing   the way the Gravestone faces
     * @return whether the Gravestone was placed
     */
    public static boolean bury(ServerLevel level, FallenSettler dead, BlockPos mortuary, BlockPos at, Direction facing) {
        if (!level.isLoaded(at) || !level.getBlockState(at).isAir()) {
            return false;
        }
        level.setBlock(at, ModBlocks.GRAVESTONE.get().defaultBlockState().setValue(GravestoneBlock.FACING, facing), Block.UPDATE_ALL);
        if (!(level.getBlockEntity(at) instanceof GravestoneBlockEntity grave)) {
            throw new IllegalStateException("The Gravestone at " + at + " has no block entity: " + level.getBlockEntity(at));
        }
        grave.hold(dead, mortuary);
        BlockPos graveAt = at.immutable();
        DeadRecords.update(level, dead, entry -> new DeadEntry(entry.settler(), entry.name(), graveAt, DeadState.GRAVE, entry.deathDay(),
                entry.endDay(), entry.cause(), Optional.empty()));
        return true;
    }

    /**
     * A Gravestone that held a dead settler is gone: the settler is lost, so its entry leaves the record of the dead. Only an entry
     * that says "grave" goes, a settler that is a corpse or carried again stays.
     *
     * @param level the level
     * @param dead  the dead settler the Gravestone held
     */
    public static void graveEnded(ServerLevel level, FallenSettler dead) {
        DeadRecords.graveEnded(level, dead);
    }
}
