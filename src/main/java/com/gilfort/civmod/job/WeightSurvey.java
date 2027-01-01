package com.gilfort.civmod.job;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Counts the stone and ore blocks of a square of chunks in one dimension and writes them as the weight table of that
 * dimension ({@link MinerWeights}): a developer tool for modpack authors. It loads, and where needed generates, one chunk
 * per server tick, so a large radius takes long but never stalls the server for more than one chunk. One survey runs at
 * a time; it is not saved, so a server stop drops it.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class WeightSurvey {

    /** Largest radius in chunks: 65 x 65 = 4,225 chunks, about three and a half minutes. */
    public static final int MAX_RADIUS_CHUNKS = 32;
    /** Weight of the most frequent block of a group. */
    private static final double TOP_WEIGHT = 100.0;
    /** No found block weighs less than this. */
    private static final double MIN_WEIGHT = 0.1;
    /** Keeps three decimal places of a weight. */
    private static final double ROUNDING = 1000.0;

    private static @Nullable WeightSurvey running;

    private final CommandSourceStack source;
    private final ServerLevel level;
    private final int firstChunkX;
    private final int firstChunkZ;
    private final int side;
    private final Map<Identifier, Integer> stones = new HashMap<>();
    private final Map<Identifier, Integer> ores = new HashMap<>();
    private int counted;

    private WeightSurvey(CommandSourceStack source, int radius) {
        this.source = source;
        this.level = source.getLevel();
        this.firstChunkX = SectionPos.blockToSectionCoord(source.getPosition().x) - radius;
        this.firstChunkZ = SectionPos.blockToSectionCoord(source.getPosition().z) - radius;
        this.side = 2 * radius + 1;
    }

    /**
     * Starts a survey around the sender, which is told when it ends.
     *
     * @param source the sender
     * @param radius the radius in chunks, 0 to {@link #MAX_RADIUS_CHUNKS}
     * @return the number of chunks it counts, or 0 if another survey is still running
     */
    public static int start(CommandSourceStack source, int radius) {
        if (running != null) {
            return 0;
        }
        running = new WeightSurvey(source, radius);
        return running.side * running.side;
    }

    @SubscribeEvent
    static void onServerTick(ServerTickEvent.Post event) {
        if (running != null && running.step()) {
            WeightSurvey finished = running;
            running = null;
            finished.finish();
        }
    }

    @SubscribeEvent
    static void onServerStopping(ServerStoppingEvent event) {
        running = null;
    }

    /** Counts the next chunk; true after the last one. */
    private boolean step() {
        for (LevelChunkSection section : level.getChunk(firstChunkX + counted % side, firstChunkZ + counted / side).getSections()) {
            if (!section.hasOnlyAir()) {
                MineScan.collect(section, stones, ores);
            }
        }
        return ++counted == side * side;
    }

    private void finish() {
        if (stones.isEmpty() && ores.isEmpty()) {
            source.sendFailure(Component.translatable("civmod.command.weights.nothing"));
            return;
        }
        MinerWeights replaced = MinerWeights.replacedBy(level.dimension());
        MinerWeights table = new MinerWeights(replaced.stoneShareLevel1(), replaced.stoneSharePerLevel(), proportional(stones),
                proportional(ores), replaced.unknownStone(), replaced.unknownOre());
        try {
            Path file = MinerWeights.write(level.dimension(), table);
            boolean used = level.dimension() == Level.OVERWORLD || level.dimension() == Level.NETHER;
            source.sendSuccess(() -> Component.translatable(
                    used ? "civmod.command.weights.written" : "civmod.command.weights.written_unused",
                    file.toString(), table.stones().size(), table.ores().size()), true);
        } catch (IOException e) {
            CivMod.LOGGER.error("Failed to write the miner weights of {}", level.dimension().identifier(), e);
            source.sendFailure(Component.translatable("civmod.command.weights.failed"));
        }
    }

    /** Weights in proportion to the counts, the largest first: the most frequent block is 100, none is below 0.1. */
    private static Map<Identifier, Double> proportional(Map<Identifier, Integer> counts) {
        int top = counts.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        Map<Identifier, Double> weights = new LinkedHashMap<>();
        counts.entrySet().stream().sorted(Map.Entry.<Identifier, Integer>comparingByValue().reversed()).forEach(entry -> weights.put(
                entry.getKey(), Math.max(MIN_WEIGHT, Math.round(entry.getValue() * TOP_WEIGHT * ROUNDING / top) / ROUNDING)));
        return weights;
    }
}
