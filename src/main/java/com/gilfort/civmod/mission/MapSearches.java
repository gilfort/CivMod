package com.gilfort.civmod.mission;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.job.SkillRules;
import com.mojang.datafixers.util.Either;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * The map searches of all settlers on map missions (vault {@code Jobs/Cartographer.md}), saved once per server so they go on
 * after a restart, also while their settlers are not loaded. One search runs at a time, in the order they started, for at most
 * the configured time per tick. It reads only what the generator of the target's dimension computes from the seed: no chunk is
 * loaded and nothing is read from disk. A search takes candidates ring by ring around the start, samples of a grid for a biome and
 * {@link StructureCandidates} for a structure, and passes by the places its settlement was given maps to before.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class MapSearches extends SavedData {

    /** Distance between two biome samples. */
    public static final int SAMPLE_SPACING_BLOCKS = 64;
    /**
     * Height of a sample, above the terrain: there the generator names the surface biome, not a cave biome under a mountain.
     */
    private static final int SAMPLE_Y = 256;
    /** Biomes of a Large Biomes world are this much wider than usual, and so is the distance between two of them. */
    public static final int LARGE_BIOMES_FACTOR = 4;
    private static final long NANOS_PER_MILLI = 1_000_000L;
    private static final Logger LOGGER = LogUtils.getLogger();

    private static @Nullable Script script;

    /**
     * One search.
     *
     * @param settler the settler it runs for
     * @param wanted  what it looks for
     * @param origin  where the rings start (x and z)
     * @param quota   the candidates the mission is worth: biome samples or structure places
     * @param tried   the candidates taken so far
     * @param hit     the place found
     */
    public record Search(UUID settler, Wanted wanted, BlockPos origin, int quota, int tried, Optional<BlockPos> hit) {

        private static final Codec<Search> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                UUIDUtil.CODEC.fieldOf("settler").forGetter(Search::settler),
                Wanted.CODEC.forGetter(Search::wanted),
                BlockPos.CODEC.fieldOf("origin").forGetter(Search::origin),
                Codec.intRange(0, Integer.MAX_VALUE).fieldOf("quota").forGetter(Search::quota),
                Codec.intRange(0, Integer.MAX_VALUE).fieldOf("tried").forGetter(Search::tried),
                BlockPos.CODEC.optionalFieldOf("hit").forGetter(Search::hit)
        ).apply(instance, Search::new));

        /**
         * @return whether the place is found or every candidate is taken
         */
        public boolean finished() {
            return hit.isPresent() || tried >= quota;
        }

        private Search progressed(int newTried, Optional<BlockPos> found) {
            return new Search(settler, wanted, origin, quota, newTried, found);
        }
    }

    /**
     * What a search looks for.
     *
     * @param mission  the map mission
     * @param reported the places the settlement was given maps to for it before: the search passes them by
     */
    public record Wanted(Identifier mission, List<BlockPos> reported) {

        private static final MapCodec<Wanted> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                Identifier.CODEC.fieldOf("mission").forGetter(Wanted::mission),
                BlockPos.CODEC.listOf().optionalFieldOf("reported", List.of()).forGetter(Wanted::reported)
        ).apply(instance, Wanted::new));

        /**
         * @param mission  the map mission
         * @param reported the places reported for it
         */
        public Wanted {
            reported = List.copyOf(reported);
        }
    }

    /**
     * A scripted search instead of the world generator (tests: the GameTest world is not controlled).
     *
     * @param sampler           says whether a candidate hits
     * @param candidatesPerTick the candidates taken per tick, in place of the time budget
     */
    public record Script(Sampler sampler, int candidatesPerTick) {
    }

    /** Whether the target of a search is at a place. */
    @FunctionalInterface
    public interface Sampler {

        /**
         * @param target the target searched for
         * @param pos    the candidate: a biome sample or a structure placement
         * @return whether the target is there
         */
        boolean matches(MapTarget target, BlockPos pos);
    }

    /** Data codec. */
    public static final Codec<MapSearches> CODEC = Search.CODEC.listOf().fieldOf("searches")
            .xmap(MapSearches::new, data -> List.copyOf(data.searches.values())).codec();

    /** Saved data type. */
    public static final SavedDataType<MapSearches> TYPE = new SavedDataType<>(CivMod.id("map_searches"), MapSearches::new, CODEC);

    /** By settler, in the order the searches started. */
    private final Map<UUID, Search> searches = new LinkedHashMap<>();
    /** The candidates of the running search, kept while it runs (their noise caches). */
    private @Nullable Running running;

    /** The candidates of one search, by number. */
    @FunctionalInterface
    private interface Hits {

        /**
         * @param candidate the number of the candidate
         * @return its place, if the target is there
         */
        Optional<BlockPos> at(int candidate);
    }

    private record Running(UUID settler, Hits hits) {
    }

    private MapSearches() {
    }

    private MapSearches(List<Search> saved) {
        saved.forEach(search -> searches.put(search.settler(), search));
    }

    /**
     * @param server the server
     * @return its searches
     */
    public static MapSearches of(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    /**
     * @param replacement the scripted search, or {@code null} for the world generator
     */
    public static void script(@Nullable Script replacement) {
        script = replacement;
    }

    /**
     * @param perDay the candidates one mission day is worth
     * @param days   the mission days
     * @param skill  the settler's skill
     * @return the candidates of a search: twice as many at the highest level as at level 0, linear in between
     */
    public static int quota(int perDay, int days, int skill) {
        double bonus = (double) Math.min(skill, SkillRules.MAX_LEVEL) / SkillRules.MAX_LEVEL;
        return (int) Math.min(Math.round((double) perDay * days * (1.0 + bonus)), Integer.MAX_VALUE);
    }

    /**
     * @param generator the generator of the searched dimension
     * @return the blocks a biome place has to be from every reported one of its target
     */
    public static int biomeRepeatDistance(ChunkGenerator generator) {
        int distance = CivModConfig.MAP_SEARCH_BIOME_REPEAT_DISTANCE.get();
        boolean largeBiomes = generator instanceof NoiseBasedChunkGenerator noise && noise.stable(NoiseGeneratorSettings.LARGE_BIOMES);
        return largeBiomes ? distance * LARGE_BIOMES_FACTOR : distance;
    }

    /**
     * Queues a search, replacing an older one of the settler.
     *
     * @param settler the settler
     * @param wanted  what it looks for
     * @param origin  where the rings start
     * @param quota   the candidates the search may take
     */
    public void start(UUID settler, Wanted wanted, BlockPos origin, int quota) {
        cancel(settler);
        searches.put(settler, new Search(settler, wanted, origin.immutable(), quota, 0, Optional.empty()));
        setDirty();
    }

    /**
     * @param settler a settler
     * @return its search, finished or not
     */
    public Optional<Search> search(UUID settler) {
        return Optional.ofNullable(searches.get(settler));
    }

    /**
     * Drops the search of a settler, if it has one.
     *
     * @param settler the settler
     */
    public void cancel(UUID settler) {
        if (searches.remove(settler) != null) {
            setDirty();
        }
        if (running != null && running.settler().equals(settler)) {
            running = null;
        }
    }

    @SubscribeEvent
    static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        MapSearches data = server.overworld().getDataStorage().get(TYPE);
        if (data != null) {
            data.advance(server);
        }
    }

    /** Works on the oldest unfinished search for one tick's share. */
    private void advance(MinecraftServer server) {
        Optional<Search> next = searches.values().stream().filter(search -> !search.finished()).findFirst();
        if (next.isEmpty()) {
            return;
        }
        Search search = next.get();
        if (running == null || !running.settler().equals(search.settler())) {
            Optional<Hits> hits = hits(server, search);
            if (hits.isEmpty()) {
                // The mission is gone, or the world generates none of its biomes or structures: nothing to find.
                searches.put(search.settler(), search.progressed(search.quota(), Optional.empty()));
                setDirty();
                return;
            }
            running = new Running(search.settler(), hits.get());
        }
        Script scripted = script;
        int end = scripted == null ? search.quota() : (int) Math.min((long) search.tried() + scripted.candidatesPerTick(), search.quota());
        long deadline = System.nanoTime() + CivModConfig.MAP_SEARCH_BUDGET_MILLIS.get() * NANOS_PER_MILLI;
        int tried = search.tried();
        Optional<BlockPos> hit;
        do {
            hit = running.hits().at(tried);
            tried++;
        } while (hit.isEmpty() && tried < end && (scripted != null || System.nanoTime() < deadline));
        searches.put(search.settler(), search.progressed(tried, hit));
        setDirty();
    }

    /**
     * @return what the candidates of a search hit, without the reported places; empty if there is nothing to find
     */
    private static Optional<Hits> hits(MinecraftServer server, Search search) {
        Optional<MapTarget> target = Missions.get(server.registryAccess(), search.wanted().mission()).flatMap(Mission::map);
        return target.flatMap(found -> {
            ServerLevel level = server.getLevel(found.dimension());
            if (level == null) {
                LOGGER.warn("No dimension {} for a map mission", found.dimension().identifier());
                return Optional.empty();
            }
            Optional<Hits> hits = found.match(
                    biomes -> biomeHits(level, found, biomes, search.origin()),
                    structures -> structureHits(level, found, structures, search.origin()));
            return hits.map(unreported -> passingBy(unreported, search.wanted().reported(), apart(level, found)));
        });
    }

    /** The blocks a hit has to be from every reported place: for a structure any other position will do. */
    private static long apart(ServerLevel level, MapTarget target) {
        return target.match(
                biomes -> Math.max(1, biomeRepeatDistance(level.getChunkSource().getGenerator())),
                structures -> 1);
    }

    /** The same hits without those nearer than {@code apart} blocks to a reported place, horizontally. */
    private static Hits passingBy(Hits hits, List<BlockPos> reported, long apart) {
        return number -> hits.at(number).filter(place -> reported.stream().noneMatch(spot -> {
            long dx = place.getX() - spot.getX();
            long dz = place.getZ() - spot.getZ();
            return dx * dx + dz * dz < apart * apart;
        }));
    }

    /** The test's answer for a candidate; read at every candidate, so a test can change the script under a running search. */
    private static Optional<BlockPos> scripted(MapTarget target, BlockPos pos) {
        return Optional.of(pos).filter(place -> script != null && script.sampler().matches(target, place));
    }

    private static Optional<Hits> biomeHits(ServerLevel level, MapTarget target, HolderSet<Biome> biomes,
            BlockPos origin) {
        if (script != null) {
            return Optional.of(number -> scripted(target, sample(origin, number)));
        }
        BiomeSource source = level.getChunkSource().getGenerator().getBiomeSource();
        if (source.possibleBiomes().stream().noneMatch(biomes::contains)) {
            return Optional.empty();
        }
        BiomeResolver resolver = source.createCachingResolver(level.getChunkSource().randomState());
        return Optional.of(number -> Optional.of(sample(origin, number)).filter(pos -> biomes.contains(resolver.getNoiseBiome(
                QuartPos.fromBlock(pos.getX()), QuartPos.fromBlock(pos.getY()), QuartPos.fromBlock(pos.getZ())))));
    }

    /** A scripted search takes the candidates of the shipped structure sets: the GameTest world generates no structures. */
    private static Optional<Hits> structureHits(ServerLevel level, MapTarget target,
            Either<TagKey<Structure>, ResourceKey<Structure>> name, BlockPos origin) {
        MinecraftServer server = level.getServer();
        Optional<HolderSet<Structure>> structures = resolve(server.registryAccess(), name);
        if (structures.isEmpty()) {
            LOGGER.warn("No structure {} for a map mission", name);
            return Optional.empty();
        }
        StructureCandidates.World world = StructureCandidates.World.of(level);
        if (script != null) {
            List<StructureSet> sets = server.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET).listElements().map(Holder::value).toList();
            StructureCandidates candidates = new StructureCandidates(world, sets, structures.get(), origin);
            return candidates.isEmpty() ? Optional.empty()
                    : Optional.of(number -> candidates.candidate(number).flatMap(candidate -> scripted(target, candidate.place())));
        }
        if (!server.getWorldGenSettings().options().generateStructures()) {
            return Optional.empty();
        }
        List<StructureSet> sets = world.state().possibleStructureSets().stream().map(Holder::value).toList();
        StructureCandidates candidates = new StructureCandidates(world, sets, generable(world.biomeSource(), structures.get()), origin);
        return candidates.isEmpty() ? Optional.empty()
                : Optional.of(number -> candidates.candidate(number).filter(candidates::generates).map(StructureCandidates.Candidate::place));
    }

    private static Optional<HolderSet<Structure>> resolve(RegistryAccess registries,
            Either<TagKey<Structure>, ResourceKey<Structure>> name) {
        Registry<Structure> registry = registries.lookupOrThrow(Registries.STRUCTURE);
        return name.map(tag -> registry.get(tag).map(named -> (HolderSet<Structure>) named),
                key -> registry.get(key).map(HolderSet::direct));
    }

    /** Only structures with a biome of this world: the others are never there, and their candidates would be wasted. */
    private static HolderSet<Structure> generable(BiomeSource source, HolderSet<Structure> structures) {
        return HolderSet.direct(structures.stream()
                .filter(structure -> structure.value().biomes().stream().anyMatch(source.possibleBiomes()::contains))
                .toList());
    }

    /**
     * The grid cell of a number: 0 is the start, then ring after ring, each ring walked once around its square.
     */
    static Vec3i ringOffset(int number) {
        int ring = (int) Math.ceil((Math.sqrt(number + 1.0) - 1.0) / 2.0);
        int dx = 0;
        int dz = 0;
        if (ring > 0) {
            int inRing = number - (2 * ring - 1) * (2 * ring - 1);
            int along = inRing % (2 * ring);
            switch (inRing / (2 * ring)) {
                case 0 -> {
                    dx = along - ring;
                    dz = -ring;
                }
                case 1 -> {
                    dx = ring;
                    dz = along - ring;
                }
                case 2 -> {
                    dx = ring - along;
                    dz = ring;
                }
                default -> {
                    dx = -ring;
                    dz = ring - along;
                }
            }
        }
        return new Vec3i(dx, 0, dz);
    }

    /** The biome sample of a number. */
    private static BlockPos sample(BlockPos origin, int number) {
        Vec3i cell = ringOffset(number);
        return new BlockPos(origin.getX() + cell.getX() * SAMPLE_SPACING_BLOCKS, SAMPLE_Y, origin.getZ() + cell.getZ() * SAMPLE_SPACING_BLOCKS);
    }
}
