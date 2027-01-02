package com.gilfort.civmod.mission;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

/**
 * The places where the target structures of a map search can be, in the order the search takes them: for each structure set
 * that holds one, ring by ring over the grid cells of a random-spread placement, or the positions of a ring placement
 * (strongholds) from near to far. Several sets take turns. Whether a structure is there comes from the seed as the world
 * generator decides it: no chunk is loaded and nothing is read from disk. Modded placements of other kinds have no candidates.
 */
final class StructureCandidates {

    /** What the generator of a dimension decides structures with. */
    record World(ChunkGeneratorStructureState state, ChunkGenerator generator, BiomeSource biomeSource, LevelHeightAccessor height,
            StructureTemplateManager templates, RegistryAccess registries) {

        static World of(ServerLevel level) {
            ChunkGenerator generator = level.getChunkSource().getGenerator();
            return new World(level.getChunkSource().getGeneratorState(), generator, generator.getBiomeSource(), level,
                    level.getStructureTemplateManager(), level.registryAccess());
        }
    }

    /** A place where a structure of a set can be. */
    record Candidate(StructureSet set, ChunkPos chunk) {

        /** @return the position a map marks */
        BlockPos place() {
            return set.placement().getLocatePos(chunk);
        }
    }

    /** A structure set and, for a ring placement, its positions from near to far. */
    private record Source(StructureSet set, List<ChunkPos> ringPositions) {
    }

    private final World world;
    private final HolderSet<Structure> targets;
    private final ChunkPos origin;
    private final List<Source> sources;
    private Climate.@Nullable Sampler climate;

    /**
     * @param world   the generator
     * @param sets    the structure sets to look through; those without a target are left out
     * @param targets the structures searched for
     * @param origin  where the search starts
     */
    StructureCandidates(World world, List<StructureSet> sets, HolderSet<Structure> targets, BlockPos origin) {
        this.world = world;
        this.targets = targets;
        this.origin = new ChunkPos(SectionPos.blockToSectionCoord(origin.getX()), SectionPos.blockToSectionCoord(origin.getZ()));
        this.sources = sets.stream()
                .filter(set -> set.structures().stream().anyMatch(entry -> targets.contains(entry.structure())))
                .map(this::source)
                .toList();
    }

    /** @return whether no set holds a target */
    boolean isEmpty() {
        return sources.isEmpty();
    }

    /**
     * @param number the number of a candidate, from 0
     * @return that candidate, empty once the positions of its ring placement are all taken
     */
    Optional<Candidate> candidate(int number) {
        Source source = sources.get(number % sources.size());
        int own = number / sources.size();
        if (source.set().placement() instanceof RandomSpreadStructurePlacement spread) {
            Vec3i cell = MapSearches.ringOffset(own);
            int spacing = spread.spacing();
            ChunkPos chunk = spread.getPotentialStructureChunk(world.state().getLevelSeed(),
                    (Math.floorDiv(origin.x(), spacing) + cell.getX()) * spacing, (Math.floorDiv(origin.z(), spacing) + cell.getZ()) * spacing);
            return Optional.of(new Candidate(source.set(), chunk));
        }
        return own < source.ringPositions().size()
                ? Optional.of(new Candidate(source.set(), source.ringPositions().get(own)))
                : Optional.empty();
    }

    /**
     * @param candidate a candidate
     * @return whether the world generator puts a target structure there
     */
    boolean generates(Candidate candidate) {
        ChunkPos chunk = candidate.chunk();
        if (!candidate.set().placement().isStructureChunk(world.state(), chunk.x(), chunk.z())) {
            return false;
        }
        // The weighted choice between the structures of a set, as ChunkGenerator.createStructures makes it.
        List<StructureSet.StructureSelectionEntry> options = new ArrayList<>(candidate.set().structures());
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
        random.setLargeFeatureSeed(world.state().getLevelSeed(), chunk.x(), chunk.z());
        int total = options.stream().mapToInt(StructureSet.StructureSelectionEntry::weight).sum();
        while (options.stream().anyMatch(option -> targets.contains(option.structure()))) {
            int choice = random.nextInt(total);
            int index = 0;
            while ((choice -= options.get(index).weight()) >= 0) {
                index++;
            }
            StructureSet.StructureSelectionEntry selected = options.remove(index);
            if (fits(selected.structure().value(), chunk)) {
                return targets.contains(selected.structure());
            }
            total -= selected.weight();
        }
        return false;
    }

    /** The check of StructureCheck.canCreateStructure: biome and terrain at the start, from noise. */
    private boolean fits(Structure structure, ChunkPos chunk) {
        if (climate == null) {
            climate = world.state().randomState().createClimateSampler(SamplerContext.builder().enableCaches().build());
        }
        return structure.findValidGenerationPoint(new Structure.GenerationContext(world.registries(), world.generator(), world.biomeSource(),
                climate, world.state().randomState(), world.templates(), world.state().getLevelSeed(), chunk, world.height(),
                structure.biomes()::contains)).isPresent();
    }

    private Source source(StructureSet set) {
        List<ChunkPos> positions = List.of();
        if (set.placement() instanceof ConcentricRingsStructurePlacement rings) {
            List<ChunkPos> all = world.state().getRingPositionsFor(rings);
            if (all != null) {
                positions = all.stream().sorted(Comparator.comparingLong(this::distanceSquared)).toList();
            }
        }
        return new Source(set, positions);
    }

    private long distanceSquared(ChunkPos chunk) {
        long dx = chunk.x() - origin.x();
        long dz = chunk.z() - origin.z();
        return dx * dx + dz * dz;
    }
}
