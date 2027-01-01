package com.gilfort.civmod.job;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import com.gilfort.civmod.api.ScanResult;
import com.gilfort.civmod.api.SectionScan;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.neoforged.neoforge.common.Tags;

/**
 * Lumberjack scan (vault {@code Jobs/Lumberjack.md}): counts logs per block type ({@link #isLog}: stripped logs and wood
 * are left out), leaves per block type and the cap blocks of huge mushrooms and huge fungi in a cylinder around the
 * primary work place. Mushroom stems are counted as logs of the brown or red mushroom, split by the caps found.
 * <p>
 * Processes one chunk section per {@link #step} call, skips sections without logs or leaves (palette pre-filter)
 * and unloaded chunks, and samples every 4th block (2×2 grid in x/z), extrapolating ×4. A sparse area is counted again
 * block by block: on the grid a lone tree reads as 0 or ×4, and the Lumberjack's minimum and speed need its real logs.
 */
public final class WoodScan implements SectionScan<WoodScan.Result> {

    /** Vertical half height of the scan. */
    public static final int HALF_HEIGHT = 10;
    /** Sampling factor (every 4th block). */
    private static final int SAMPLE_FACTOR = 4;
    /** Distance between the sampled columns. */
    private static final int SAMPLE_GRID = 2;
    /** The cap blocks of huge mushrooms and huge fungi. */
    private static final Set<Block> CAPS = Set.of(Blocks.BROWN_MUSHROOM_BLOCK, Blocks.RED_MUSHROOM_BLOCK, Blocks.NETHER_WART_BLOCK,
            Blocks.WARPED_WART_BLOCK, Blocks.SHROOMLIGHT);
    private static final Identifier MUSHROOM_STEM = BuiltInRegistries.BLOCK.getKey(Blocks.MUSHROOM_STEM);

    /**
     * Result of a scan.
     *
     * @param logs   estimated log count per block id; mushroom stems count under the brown and the red mushroom
     * @param leaves estimated leaf count per block id
     * @param caps   estimated cap block count per block id (mushroom blocks, wart blocks, shroomlight)
     */
    public record Result(Map<Identifier, Integer> logs, Map<Identifier, Integer> leaves, Map<Identifier, Integer> caps)
            implements ScanResult {

        /** Empty result. */
        public static final Result EMPTY = new Result(Map.of(), Map.of(), Map.of());

        /**
         * @return the estimated total number of logs
         */
        public int totalLogs() {
            return logs.values().stream().mapToInt(Integer::intValue).sum();
        }

        @Override
        public java.util.List<Identifier> foundBlocks() {
            return logs.keySet().stream().sorted().toList();
        }
    }

    private final BlockPos center;
    private final int radius;
    private final int minSectionX;
    private final int maxSectionX;
    private final int minSectionY;
    private final int maxSectionY;
    private final int minSectionZ;
    private final int maxSectionZ;
    private int sectionX;
    private int sectionY;
    private int sectionZ;
    private boolean done;
    /** Whether the second pass runs, which counts every block. */
    private boolean exact;
    private final Map<Identifier, Integer> logs = new HashMap<>();
    private final Map<Identifier, Integer> leaves = new HashMap<>();
    private final Map<Identifier, Integer> caps = new HashMap<>();

    /**
     * @param center the primary work place
     * @param radius the horizontal radius (10 × JobBlock level)
     */
    public WoodScan(BlockPos center, int radius) {
        this.center = center.immutable();
        this.radius = radius;
        this.minSectionX = SectionPos.blockToSectionCoord(center.getX() - radius);
        this.maxSectionX = SectionPos.blockToSectionCoord(center.getX() + radius);
        this.minSectionY = SectionPos.blockToSectionCoord(center.getY() - HALF_HEIGHT);
        this.maxSectionY = SectionPos.blockToSectionCoord(center.getY() + HALF_HEIGHT);
        this.minSectionZ = SectionPos.blockToSectionCoord(center.getZ() - radius);
        this.maxSectionZ = SectionPos.blockToSectionCoord(center.getZ() + radius);
        this.sectionX = minSectionX;
        this.sectionY = minSectionY;
        this.sectionZ = minSectionZ;
    }

    @Override
    public boolean isDone() {
        return done;
    }

    @Override
    public Result result() {
        Map<Identifier, Integer> woods = new HashMap<>(logs);
        Integer stems = woods.remove(MUSHROOM_STEM);
        if (stems != null) {
            splitByCaps(stems, woods);
        }
        return new Result(Map.copyOf(woods), Map.copyOf(leaves), Map.copyOf(caps));
    }

    /**
     * Brown and red huge mushrooms share their stem: the stems are split in the ratio of their cap blocks, as saplings
     * are taken from leaves. Without any cap they are half and half.
     */
    private void splitByCaps(int stems, Map<Identifier, Integer> woods) {
        int brownCaps = caps.getOrDefault(BuiltInRegistries.BLOCK.getKey(Blocks.BROWN_MUSHROOM_BLOCK), 0);
        int redCaps = caps.getOrDefault(BuiltInRegistries.BLOCK.getKey(Blocks.RED_MUSHROOM_BLOCK), 0);
        double brownShare = brownCaps + redCaps == 0 ? 0.5 : brownCaps / (double) (brownCaps + redCaps);
        int brown = (int) Math.round(stems * brownShare);
        if (brown > 0) {
            woods.put(BuiltInRegistries.BLOCK.getKey(Blocks.BROWN_MUSHROOM), brown);
        }
        if (stems > brown) {
            woods.put(BuiltInRegistries.BLOCK.getKey(Blocks.RED_MUSHROOM), stems - brown);
        }
    }

    @Override
    public void step(ServerLevel level) {
        if (done) {
            return;
        }
        scanSection(level, sectionX, sectionY, sectionZ);
        if (++sectionY > maxSectionY) {
            sectionY = minSectionY;
            if (++sectionZ > maxSectionZ) {
                sectionZ = minSectionZ;
                if (++sectionX > maxSectionX) {
                    finishPass();
                }
            }
        }
    }

    /**
     * Below this estimate fewer real logs than the minimum or full amount are possible (a sample finds at most every
     * log × {@value #SAMPLE_FACTOR}), so the pass is repeated exactly.
     */
    private void finishPass() {
        int estimate = logs.values().stream().mapToInt(Integer::intValue).sum();
        if (exact || estimate >= LumberjackOutput.logsCountedExactly() * SAMPLE_FACTOR) {
            done = true;
            return;
        }
        exact = true;
        logs.clear();
        leaves.clear();
        caps.clear();
        sectionX = minSectionX;
    }

    private void scanSection(ServerLevel level, int sx, int sy, int sz) {
        if (!level.hasChunk(sx, sz)) {
            return;
        }
        LevelChunk chunk = level.getChunk(sx, sz);
        int index = level.getSectionIndexFromSectionY(sy);
        if (index < 0 || index >= chunk.getSectionsCount()) {
            return;
        }
        LevelChunkSection section = chunk.getSection(index);
        if (section.hasOnlyAir() || !section.maybeHas(WoodScan::isRelevant)) {
            return;
        }
        int baseX = SectionPos.sectionToBlockCoord(sx);
        int baseY = SectionPos.sectionToBlockCoord(sy);
        int baseZ = SectionPos.sectionToBlockCoord(sz);
        long radiusSquared = (long) radius * radius;
        int grid = exact ? 1 : SAMPLE_GRID;
        int factor = exact ? 1 : SAMPLE_FACTOR;
        // Sample on an even grid in world coordinates so neighbouring sections line up.
        for (int x = 0; x < 16; x += grid) {
            for (int z = 0; z < 16; z += grid) {
                int dx = baseX + x - center.getX();
                int dz = baseZ + z - center.getZ();
                if ((long) dx * dx + (long) dz * dz > radiusSquared) {
                    continue;
                }
                for (int y = 0; y < 16; y++) {
                    int worldY = baseY + y;
                    if (Math.abs(worldY - center.getY()) > HALF_HEIGHT) {
                        continue;
                    }
                    BlockState state = section.getBlockState(x, y, z);
                    if (isLog(state)) {
                        logs.merge(BuiltInRegistries.BLOCK.getKey(state.getBlock()), factor, Integer::sum);
                    } else if (state.is(BlockTags.LEAVES)) {
                        leaves.merge(BuiltInRegistries.BLOCK.getKey(state.getBlock()), factor, Integer::sum);
                    } else if (CAPS.contains(state.getBlock())) {
                        caps.merge(BuiltInRegistries.BLOCK.getKey(state.getBlock()), factor, Integer::sum);
                    }
                }
            }
        }
    }

    private static boolean isRelevant(BlockState state) {
        return isLog(state) || state.is(BlockTags.LEAVES) || CAPS.contains(state.getBlock());
    }

    /**
     * Stripped logs and stripped wood only come from buildings, so they are no forest (vault
     * {@code Jobs/Lumberjack.md}).
     *
     * @param state a block state
     * @return whether it counts as a log of a tree: a {@link #isStem stem or log} without {@code #c:stripped_logs} and
     *         {@code #c:stripped_woods}
     */
    static boolean isLog(BlockState state) {
        return isStem(state) && !state.is(Tags.Blocks.STRIPPED_LOGS) && !state.is(Tags.Blocks.STRIPPED_WOODS);
    }

    /**
     * @param state a block state
     * @return whether it may be a work place: {@code #minecraft:logs} (with the Nether stems) or a mushroom stem
     */
    static boolean isStem(BlockState state) {
        return state.is(BlockTags.LOGS) || state.is(Blocks.MUSHROOM_STEM);
    }
}
