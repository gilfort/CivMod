package com.gilfort.civmod.settlement;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;

/**
 * The places a settlement has been given maps to (vault {@code Jobs/Cartographer.md}), so that the next search for the same
 * target finds another one. Immutable; {@link SettlementData#updateMapMemory} swaps it for a changed copy.
 *
 * @param places the reported places per map mission
 */
public record MapMemory(Map<Identifier, List<BlockPos>> places) {

    /** A settlement that has no map yet. */
    public static final MapMemory NONE = new MapMemory(Map.of());

    /** Save codec (the field sits next to the settlement's other fields, see {@link Settlement#CODEC}). */
    public static final MapCodec<MapMemory> MAP_CODEC = Codec.unboundedMap(Identifier.CODEC, BlockPos.CODEC.listOf())
            .optionalFieldOf("map_memory", Map.of()).xmap(MapMemory::new, MapMemory::places);

    /**
     * @param places the reported places per map mission
     */
    public MapMemory {
        places = Map.copyOf(places);
    }

    /**
     * @param mission a map mission
     * @return the places reported for it, oldest first
     */
    public List<BlockPos> of(Identifier mission) {
        return places.getOrDefault(mission, List.of());
    }

    /**
     * @param mission a map mission
     * @param place   a place its map was brought for
     * @return the memory with that place
     */
    public MapMemory with(Identifier mission, BlockPos place) {
        List<BlockPos> reported = new ArrayList<>(of(mission));
        reported.add(place.immutable());
        Map<Identifier, List<BlockPos>> changed = new LinkedHashMap<>(places);
        changed.put(mission, List.copyOf(reported));
        return new MapMemory(changed);
    }
}
