package com.gilfort.civmod.settlement;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.origin.SettlerOrigin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;

/**
 * Who forms a couple (vault {@code Systems/Children.md}): a man and a woman whose beds touch on their long sides with the
 * heads in the same direction. Nothing scans for it per tick: the couples are worked out again when a bed changes its
 * owner and at 06:00, and a read checks the blocks.
 */
public final class Couples {

    private Couples() {
    }

    /**
     * Ends the couples that no longer stand and forms new ones. A standing couple is kept first, so a third bed changes
     * nothing; where several could form at once, chance decides. A new couple needs both settlers loaded.
     *
     * @param level      the dimension
     * @param settlement the settlement
     * @param random     decides between couples that could form at once
     */
    public static void update(ServerLevel level, Settlement settlement, RandomSource random) {
        List<Couple> couples = new ArrayList<>(settlement.couples());
        couples.removeIf(couple -> !stands(level, settlement, couple));
        Set<UUID> taken = new HashSet<>();
        couples.forEach(couple -> {
            taken.add(couple.man());
            taken.add(couple.woman());
        });
        List<Couple> possible = possible(level, settlement, taken);
        Util.shuffle(possible, random);
        for (Couple couple : possible) {
            if (!taken.contains(couple.man()) && !taken.contains(couple.woman())) {
                couples.add(couple);
                taken.add(couple.man());
                taken.add(couple.woman());
            }
        }
        if (!couples.equals(settlement.couples())) {
            SettlementData.get(level).setCouples(settlement, couples);
        }
    }

    /**
     * @param level      the dimension
     * @param settlement the settlement
     * @param settler    a settler UUID
     * @return the settler it forms a couple with; empty as well when the beds were broken or moved since the last update
     */
    public static Optional<UUID> partnerOf(ServerLevel level, Settlement settlement, UUID settler) {
        return settlement.couples().stream().filter(couple -> couple.has(settler) && stands(level, settlement, couple)).findFirst()
                .map(couple -> couple.partnerOf(settler));
    }

    /** The pairs of loaded settlers without a partner whose beds stand side by side. */
    private static List<Couple> possible(ServerLevel level, Settlement settlement, Set<UUID> taken) {
        List<Couple> result = new ArrayList<>();
        settlement.beds().forEach((head, owner) -> {
            Optional<Settler> man = candidate(level, owner, taken, Gender.MALE);
            if (man.isEmpty()) {
                return;
            }
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                BlockPos neighbour = head.relative(direction);
                UUID other = settlement.beds().get(neighbour);
                if (other != null && level.isLoaded(head) && level.isLoaded(neighbour) && sideBySide(level, head, neighbour)) {
                    candidate(level, other, taken, Gender.FEMALE).filter(woman -> !related(man.get(), woman))
                            .ifPresent(woman -> result.add(new Couple(owner, other)));
                }
            }
        });
        return result;
    }

    /** The settler, if it is loaded, has that gender and is free to pair. A settler without an origin has no gender. */
    private static Optional<Settler> candidate(ServerLevel level, UUID id, Set<UUID> taken, Gender gender) {
        if (taken.contains(id) || !(level.getEntity(id) instanceof Settler settler) || isChild(settler)) {
            return Optional.empty();
        }
        return settler.getPast().origin().map(SettlerOrigin::gender).filter(gender::equals).map(found -> settler);
    }

    /** A child is never part of a couple. There are no children yet (#464). */
    static boolean isChild(Settler settler) {
        return false;
    }

    /** Parent and child, and siblings, never pair. There are no families yet (#464). */
    static boolean related(Settler man, Settler woman) {
        return false;
    }

    /** Whether both are still members with beds side by side. Beds in unloaded chunks count as unchanged. */
    private static boolean stands(ServerLevel level, Settlement settlement, Couple couple) {
        Optional<BlockPos> his = settlement.bedOf(couple.man());
        Optional<BlockPos> hers = settlement.bedOf(couple.woman());
        if (his.isEmpty() || hers.isEmpty() || !settlement.members().contains(couple.man()) || !settlement.members().contains(couple.woman())) {
            return false;
        }
        BlockPos a = his.get();
        BlockPos b = hers.get();
        return a.getY() == b.getY() && a.distManhattan(b) == 1 && (!level.isLoaded(a) || !level.isLoaded(b) || sideBySide(level, a, b));
    }

    /** Whether the loaded blocks are two bed heads facing the same way, one at the long side of the other. */
    private static boolean sideBySide(ServerLevel level, BlockPos a, BlockPos b) {
        Optional<Direction> facing = headFacing(level, a);
        return facing.isPresent() && facing.equals(headFacing(level, b))
                && (b.equals(a.relative(facing.get().getClockWise())) || b.equals(a.relative(facing.get().getCounterClockWise())));
    }

    private static Optional<Direction> headFacing(ServerLevel level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof AbstractBedBlock) || !state.hasProperty(BedBlock.PART) || state.getValue(BedBlock.PART) != BedPart.HEAD) {
            return Optional.empty();
        }
        return Optional.of(state.getValue(BedBlock.FACING));
    }
}
