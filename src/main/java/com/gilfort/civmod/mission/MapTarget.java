package com.gilfort.civmod.mission;

import java.util.Optional;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.codec.RegistryCodecs;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.saveddata.maps.MapDecorationType;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;

/**
 * The result of a map mission (the {@code map} object of a mission file, vault {@code Jobs/Cartographer.md}): what the settler
 * searches for in the Overworld, biomes or structures, and how the map marks it.
 *
 * @param biomes     the biomes searched for, an id or a {@code #tag}
 * @param structures the structures searched for, an id or a {@code #tag}; by name, because clients have no structure registry
 * @param decoration the marker on the map (default: the red cross)
 */
public record MapTarget(Optional<HolderSet<Biome>> biomes, Optional<Either<TagKey<Structure>, ResourceKey<Structure>>> structures,
        Holder<MapDecorationType> decoration) {

    /** Data and network codec. */
    public static final Codec<MapTarget> CODEC = RecordCodecBuilder.<MapTarget>create(instance -> instance.group(
            RegistryCodecs.holderSet(Registries.BIOME).optionalFieldOf("biomes").forGetter(MapTarget::biomes),
            Codec.either(TagKey.hashedCodec(Registries.STRUCTURE), ResourceKey.codec(Registries.STRUCTURE)).optionalFieldOf("structures")
                    .forGetter(MapTarget::structures),
            MapDecorationType.CODEC.optionalFieldOf("decoration", MapDecorationTypes.RED_X).forGetter(MapTarget::decoration)
    ).apply(instance, MapTarget::new)).validate(target -> target.biomes.isPresent() == target.structures.isPresent()
            ? DataResult.error(() -> "A map has either biomes or structures")
            : DataResult.success(target));
}
