package com.gilfort.civmod.job;

import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.SectionScan;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/**
 * Netherminer (vault {@code Jobs/Netherminer.md}): a Miner whose work place is an active nether portal and whose finds
 * are those of its own weight table. Nothing of the Nether is scanned or loaded: the "scan" lists every type of the
 * table once, so the Found tab, exclusions, Max and the roll work as for the Miner. The time behind the portal is
 * {@link NetherTrips}.
 */
public final class NetherminerProfile extends MinerProfile {

    /** How close the settler comes to the portal block before it steps through. */
    private static final double PORTAL_REACH = 1.5;

    @Override
    MinerWeights weights() {
        return MinerWeights.nether();
    }

    @Override
    public boolean isWorkPlace(ServerLevel level, BlockPos pos) {
        return level.isLoaded(pos) && level.getBlockState(pos).is(Blocks.NETHER_PORTAL);
    }

    @Override
    public boolean isAssignableWorkPlace(Level level, BlockPos pos) {
        return level.getBlockState(pos).is(Blocks.NETHER_PORTAL);
    }

    /** The nearest active portal in the Miner's work place range. */
    @Override
    public @Nullable BlockPos autoSearch(ServerLevel level, BlockPos jobBlock) {
        return BlockSearch.nearest(level, jobBlock, AUTO_SEARCH_HORIZONTAL, AUTO_SEARCH_VERTICAL, state -> state.is(Blocks.NETHER_PORTAL));
    }

    /** Settlers share a portal: occupation does not count. */
    @Override
    public @Nullable BlockPos autoSearch(ServerLevel level, BlockPos jobBlock, Predicate<BlockPos> free) {
        return autoSearch(level, jobBlock);
    }

    /** Daily, so a reloaded weight table shows from the next day; it costs nothing. */
    @Override
    public boolean rescanDaily() {
        return true;
    }

    @Override
    public SectionScan<MineScan.Result> createScan(BlockPos center, int radius) {
        MinerWeights weights = weights();
        MineScan.Result table = new MineScan.Result(once(weights.stones()), once(weights.ores()));
        return new SectionScan<>() {
            @Override
            public boolean isDone() {
                return true;
            }

            @Override
            public MineScan.Result result() {
                return table;
            }

            @Override
            public void step(ServerLevel level) {
            }
        };
    }

    /** Each type counted once: its roll weight is then exactly the weight of the table. */
    private static Map<Identifier, Integer> once(Map<Identifier, Double> weights) {
        return weights.keySet().stream().collect(Collectors.toUnmodifiableMap(Function.identity(), type -> 1));
    }

    @Override
    public double reach() {
        return PORTAL_REACH;
    }
}
