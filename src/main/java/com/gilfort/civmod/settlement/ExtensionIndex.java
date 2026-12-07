package com.gilfort.civmod.settlement;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;

/**
 * All Extension Blocks of a dimension by chunk, with the settlement that records each. The spawn check asks it at every natural
 * monster spawn, so it only looks at the chunks its radius covers, however long the streets get. Not saved: the settlements and
 * {@link SettlementData} save the blocks.
 */
final class ExtensionIndex {

    /**
     * @param block      an Extension Block
     * @param settlement the settlement that records it, empty while it belongs to none
     */
    record Entry(ExtensionBlock block, Optional<Settlement> settlement) {
    }

    private final Long2ObjectMap<Map<BlockPos, Entry>> byChunk = new Long2ObjectLinkedOpenHashMap<>();

    void put(ExtensionBlock block, Optional<Settlement> settlement) {
        byChunk.computeIfAbsent(ChunkPos.containing(block.pos()).pack(), chunk -> new LinkedHashMap<>())
                .put(block.pos(), new Entry(block, settlement));
    }

    Optional<Entry> get(BlockPos pos) {
        Map<BlockPos, Entry> chunk = byChunk.get(ChunkPos.containing(pos).pack());
        return chunk == null ? Optional.empty() : Optional.ofNullable(chunk.get(pos));
    }

    Optional<Entry> remove(BlockPos pos) {
        long key = ChunkPos.containing(pos).pack();
        Map<BlockPos, Entry> chunk = byChunk.get(key);
        if (chunk == null) {
            return Optional.empty();
        }
        Optional<Entry> removed = Optional.ofNullable(chunk.remove(pos));
        if (chunk.isEmpty()) {
            byChunk.remove(key);
        }
        return removed;
    }

    Stream<Entry> inChunk(ChunkPos chunk) {
        Map<BlockPos, Entry> entries = byChunk.get(chunk.pack());
        return entries == null ? Stream.empty() : entries.values().stream();
    }

    Stream<Entry> all() {
        return byChunk.values().stream().flatMap(chunk -> chunk.values().stream());
    }

    /** @return whether a connected Extension Block stands within the horizontal radius of the position */
    boolean connectedWithin(BlockPos pos, int radius) {
        int minX = SectionPos.blockToSectionCoord(pos.getX() - radius);
        int maxX = SectionPos.blockToSectionCoord(pos.getX() + radius);
        int minZ = SectionPos.blockToSectionCoord(pos.getZ() - radius);
        int maxZ = SectionPos.blockToSectionCoord(pos.getZ() + radius);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                Map<BlockPos, Entry> chunk = byChunk.get(ChunkPos.pack(x, z));
                if (chunk != null && chunk.values().stream().anyMatch(entry -> entry.block().connected()
                        && SettlementRules.horizontalDistance(pos, entry.block().pos()) <= radius)) {
                    return true;
                }
            }
        }
        return false;
    }

    void clear() {
        byChunk.clear();
    }
}
