package com.gilfort.civmod.mission;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.codec.RegistryCodecs;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.saveddata.maps.MapDecorationType;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;

/**
 * The result of a map mission (the {@code map} object of a mission file, vault {@code Jobs/Cartographer.md}): what the settler
 * searches for in the Overworld and how the map marks it.
 *
 * @param biomes     the biomes searched for, an id or a {@code #tag}
 * @param decoration the marker on the map (default: the red cross)
 */
public record MapTarget(HolderSet<Biome> biomes, Holder<MapDecorationType> decoration) {

    /** Data and network codec. */
    public static final Codec<MapTarget> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            RegistryCodecs.holderSet(Registries.BIOME).fieldOf("biomes").forGetter(MapTarget::biomes),
            MapDecorationType.CODEC.optionalFieldOf("decoration", MapDecorationTypes.RED_X).forGetter(MapTarget::decoration)
    ).apply(instance, MapTarget::new));
}
