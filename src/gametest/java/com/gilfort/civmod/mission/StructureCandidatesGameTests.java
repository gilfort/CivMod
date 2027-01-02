package com.gilfort.civmod.mission;

import java.util.List;
import java.util.stream.IntStream;

import com.gilfort.civmod.CivMod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * The structure search against a normal overworld generator (the GameTest world is flat and generates no structures): what it
 * finds without chunks is what the vanilla generator builds there.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class StructureCandidatesGameTests {

    private static final long SEED = 599L;

    private StructureCandidatesGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("cartographer_vanilla_structures")),
                    StructureCandidatesGameTests::vanillaStructures);
            helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("cartographer_vanilla_dimension_structures")),
                    StructureCandidatesGameTests::vanillaDimensionStructures);
        });
    }

    /**
     * Fortresses and bastions (one weighted set) in the Nether and end cities in the End are found within a three-day quota, and
     * generating the structure at the spot yields pieces.
     */
    private static void vanillaDimensionStructures(GameTestHelper helper) {
        assertFinds(helper, LevelStem.NETHER, Level.NETHER, BuiltinStructures.FORTRESS, BuiltinStructures.BASTION_REMNANT);
        assertFinds(helper, LevelStem.END, Level.END, BuiltinStructures.END_CITY);
        helper.succeed();
    }

    /**
     * A village (a weighted set), a pillager outpost (rare, away from villages) and a stronghold (rings) are found within a
     * one-day quota, and generating the structure at the spot yields pieces.
     */
    private static void vanillaStructures(GameTestHelper helper) {
        assertFinds(helper, LevelStem.OVERWORLD, Level.OVERWORLD, BuiltinStructures.VILLAGE_PLAINS, BuiltinStructures.PILLAGER_OUTPOST,
                BuiltinStructures.STRONGHOLD);
        helper.succeed();
    }

    @SafeVarargs
    private static void assertFinds(GameTestHelper helper, ResourceKey<LevelStem> stem, ResourceKey<Level> dimension,
            ResourceKey<Structure>... targets) {
        ServerLevel level = helper.getLevel().getServer().getLevel(dimension);
        RegistryAccess registries = level.registryAccess();
        NoiseBasedChunkGenerator generator = (NoiseBasedChunkGenerator) registries.lookupOrThrow(Registries.WORLD_PRESET)
                .getOrThrow(WorldPresets.NORMAL).value().createWorldDimensions().get(stem).orElseThrow().generator();
        RandomState random = RandomState.create(registries.lookupOrThrow(Registries.NOISE), SEED, generator.generatorSettings().value());
        ChunkGeneratorStructureState state = generator.createState(registries.lookupOrThrow(Registries.STRUCTURE_SET), random, SEED);
        StructureCandidates.World world = new StructureCandidates.World(state, generator, generator.getBiomeSource(), level,
                level.getStructureTemplateManager(), registries);
        List<StructureSet> sets = state.possibleStructureSets().stream().map(Holder::value).toList();
        for (ResourceKey<Structure> key : targets) {
            Holder<Structure> target = registries.lookupOrThrow(Registries.STRUCTURE).getOrThrow(key);
            StructureCandidates candidates = new StructureCandidates(world, sets, HolderSet.direct(target), BlockPos.ZERO);
            StructureCandidates.Candidate found = IntStream.range(0, 600)
                    .mapToObj(candidates::candidate)
                    .flatMap(candidate -> candidate.stream())
                    .filter(candidates::generates)
                    .findFirst()
                    .orElse(null);
            helper.assertTrue(found != null, "Not found: " + key.identifier());
            helper.assertTrue(target.value().generate(target, dimension, registries, generator, generator.getBiomeSource(),
                    random.createClimateSampler(SamplerContext.builder().enableCaches().build()),
                    random, level.getStructureTemplateManager(), SEED, found.chunk(), 0, level, target.value().biomes()::contains).isValid(),
                    "Nothing generates at " + found.place() + ": " + key.identifier());
        }
    }
}
