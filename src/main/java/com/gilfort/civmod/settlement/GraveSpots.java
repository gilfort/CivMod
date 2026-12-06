package com.gilfort.civmod.settlement;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * The grave spots of a Mortuary (vault {@code Jobs/Undertaker.md}): the player marks them with the Scroll of Assignment.
 * A spot is the block the player clicked, a floor an Undertaker can stand next to; the Gravestone later goes into the free
 * block above it, facing the way the player clicked. Spots ride on the work points of the JobBlock (a Mortuary has no work
 * place), so they are saved, limited to {@value #MAX_SPOTS} and removed with the block like guard points.
 *
 * <p>A spot is open until a grave is built on it: whoever builds the grave calls {@link #remove} for it.
 */
public final class GraveSpots {

    /** Most open grave spots a Mortuary holds (the work points limit of every JobBlock). */
    public static final int MAX_SPOTS = SettlementBlock.MAX_WORK_POINTS;

    /** What a click with the scroll did to the grave spots of a Mortuary. */
    public enum Toggle {
        /** The block is a grave spot now. */
        ADDED,
        /** The block was a grave spot and is none now. */
        REMOVED,
        /** The JobBlock is no registered Mortuary. */
        NO_MORTUARY,
        /** The block lies outside the settlement. */
        OUTSIDE,
        /** The Mortuary holds {@value GraveSpots#MAX_SPOTS} open spots already. */
        TOO_MANY,
        /** An Undertaker has no place to stand at the block (two blocks of air above a sturdy top). */
        NOT_STANDABLE
    }

    private GraveSpots() {
    }

    /**
     * @param block a JobBlock
     * @return whether it is a Mortuary
     */
    public static boolean isMortuary(SettlementBlock block) {
        return block.jobType() == ModJobs.UNDERTAKER.get();
    }

    /**
     * Sets or removes a grave spot: a click on a spot removes it, a click on any other block inside the settlement adds it
     * with the facing of the click. Containers do not come here: the scroll cycles them as collect and drop-off inventory.
     *
     * @param data      the dimension's settlement data
     * @param mortuary  the bound Mortuary
     * @param target    the clicked position
     * @param standable whether an Undertaker can stand at the target
     * @param facing    the direction the Gravestone faces (reverse of the player's look direction)
     * @return what happened
     */
    public static Toggle toggle(SettlementData data, BlockPos mortuary, BlockPos target, boolean standable, Direction facing) {
        Optional<JobBlockSite> site = JobBlockSite.at(data, mortuary);
        if (site.isEmpty() || !isMortuary(site.get().block())) {
            return Toggle.NO_MORTUARY;
        }
        SettlementBlock block = site.get().block();
        BlockPos pos = target.immutable();
        if (block.mutableWorkPoints().removeIf(point -> point.pos().equals(pos))) {
            data.changed();
            return Toggle.REMOVED;
        }
        if (!JobAssignments.insideBorder(site.get().settlement(), pos)) {
            return Toggle.OUTSIDE;
        }
        if (!standable) {
            return Toggle.NOT_STANDABLE;
        }
        if (block.workPoints().size() >= MAX_SPOTS) {
            return Toggle.TOO_MANY;
        }
        block.mutableWorkPoints().add(new WorkPoint(pos, facing));
        data.changed();
        return Toggle.ADDED;
    }

    /**
     * @param data     the dimension's settlement data
     * @param mortuary the Mortuary JobBlock
     * @return its open grave spots in the order they were set, empty if there is no Mortuary at the position
     */
    public static List<WorkPoint> openSpots(SettlementData data, BlockPos mortuary) {
        return JobBlockSite.blockAt(data, mortuary).filter(GraveSpots::isMortuary).map(SettlementBlock::workPoints).orElse(List.of());
    }

    /**
     * Removes a spot, for example because a grave stands on it now. The display is sent again.
     *
     * @param data     the dimension's settlement data
     * @param mortuary the Mortuary JobBlock
     * @param spot     the position of the spot (the floor block that was clicked)
     * @return whether the Mortuary had that spot
     */
    public static boolean remove(SettlementData data, BlockPos mortuary, BlockPos spot) {
        Optional<SettlementBlock> block = JobBlockSite.blockAt(data, mortuary).filter(GraveSpots::isMortuary);
        if (block.isEmpty() || !block.get().mutableWorkPoints().removeIf(point -> point.pos().equals(spot))) {
            return false;
        }
        data.changed();
        return true;
    }

    /**
     * @param spot a grave spot
     * @return where its Gravestone stands: the block above the clicked floor block
     */
    public static BlockPos gravestoneAt(WorkPoint spot) {
        return spot.pos().above();
    }
}
