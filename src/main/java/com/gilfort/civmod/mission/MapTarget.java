package com.gilfort.civmod.mission;

import java.util.Optional;
import java.util.function.Function;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.codec.RegistryCodecs;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.saveddata.maps.MapDecorationType;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;

/**
 * The result of a map mission (the {@code map} object of a mission file, vault {@code Jobs/Cartographer.md}): what the settler
 * searches for, biomes or structures of one dimension, and how the map marks it.
 *
 * @param biomes     the biomes searched for, an id or a {@code #tag}
 * @param structures the structures searched for, an id or a {@code #tag}; by name, because clients have no structure registry
 * @param decoration the marker on the map (default: the red cross)
 * @param dimension  the dimension searched (default: the Overworld)
 */
public record MapTarget(Optional<HolderSet<Biome>> biomes, Optional<Either<TagKey<Structure>, ResourceKey<Structure>>> structures,
        Holder<MapDecorationType> decoration, ResourceKey<Level> dimension) {

    /** Blocks of the Overworld per block of the Nether. */
    public static final int NETHER_SCALE = 8;

    /** Data and network codec. */
    public static final Codec<MapTarget> CODEC = RecordCodecBuilder.<MapTarget>create(instance -> instance.group(
            RegistryCodecs.holderSet(Registries.BIOME).optionalFieldOf("biomes").forGetter(MapTarget::biomes),
            Codec.either(TagKey.hashedCodec(Registries.STRUCTURE), ResourceKey.codec(Registries.STRUCTURE)).optionalFieldOf("structures")
                    .forGetter(MapTarget::structures),
            MapDecorationType.CODEC.optionalFieldOf("decoration", MapDecorationTypes.RED_X).forGetter(MapTarget::decoration),
            Level.RESOURCE_KEY_CODEC.optionalFieldOf("dimension", Level.OVERWORLD).forGetter(MapTarget::dimension)
    ).apply(instance, MapTarget::new)).validate(target -> target.biomes.isPresent() == target.structures.isPresent()
            ? DataResult.error(() -> "A map has either biomes or structures")
            : DataResult.success(target));

    /**
     * @param ofBiomes     the answer for a biome target
     * @param ofStructures the answer for a structure target
     * @return the answer for what this target searches for
     */
    public <T> T match(Function<HolderSet<Biome>, T> ofBiomes, Function<Either<TagKey<Structure>, ResourceKey<Structure>>, T> ofStructures) {
        return biomes.map(ofBiomes).orElseGet(() -> ofStructures.apply(structures.orElseThrow()));
    }

    /**
     * @param board the position of the Mission Board
     * @return where the search starts: in the Nether the board's x and z divided by 8, in the End 0/0, elsewhere the board
     */
    public BlockPos searchStart(BlockPos board) {
        if (dimension.equals(Level.NETHER)) {
            return new BlockPos(Math.floorDiv(board.getX(), NETHER_SCALE), board.getY(), Math.floorDiv(board.getZ(), NETHER_SCALE));
        }
        return dimension.equals(Level.END) ? new BlockPos(0, board.getY(), 0) : board;
    }
}
