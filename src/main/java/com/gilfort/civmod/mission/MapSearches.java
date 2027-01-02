package com.gilfort.civmod.mission;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.job.SkillRules;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.QuartPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * The map searches of all settlers on map missions (vault {@code Jobs/Cartographer.md}), saved once per server so they go on
 * after a restart, also while their settlers are not loaded. One search runs at a time, in the order they started, for at most
 * the configured time per tick. It reads only the climate noise of the Overworld's generator: no chunk is loaded and nothing is
 * read from disk. The samples lie ring by ring on a grid around the start.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class MapSearches extends SavedData {

    /** Distance between two samples. */
    public static final int SAMPLE_SPACING_BLOCKS = 64;
    /**
     * Height of a sample, above the terrain: there the generator names the surface biome, not a cave biome under a mountain.
     */
    private static final int SAMPLE_Y = 256;
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private static @Nullable Script script;

    /**
     * One search.
     *
     * @param settler the settler it runs for
     * @param mission the map mission
     * @param origin  where the rings start (x and z)
     * @param samples the samples the mission is worth
     * @param tried   the samples taken so far
     * @param hit     the place found
     */
    public record Search(UUID settler, Identifier mission, BlockPos origin, int samples, int tried, Optional<BlockPos> hit) {

        private static final Codec<Search> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                UUIDUtil.CODEC.fieldOf("settler").forGetter(Search::settler),
                Identifier.CODEC.fieldOf("mission").forGetter(Search::mission),
                BlockPos.CODEC.fieldOf("origin").forGetter(Search::origin),
                Codec.intRange(0, Integer.MAX_VALUE).fieldOf("samples").forGetter(Search::samples),
                Codec.intRange(0, Integer.MAX_VALUE).fieldOf("tried").forGetter(Search::tried),
                BlockPos.CODEC.optionalFieldOf("hit").forGetter(Search::hit)
        ).apply(instance, Search::new));

        /**
         * @return whether the place is found or every sample is taken
         */
        public boolean finished() {
            return hit.isPresent() || tried >= samples;
        }

        private Search progressed(int newTried, Optional<BlockPos> found) {
            return new Search(settler, mission, origin, samples, newTried, found);
        }
    }

    /**
     * A scripted search instead of the world generator (tests: the GameTest world is not controlled).
     *
     * @param sampler        says whether a sample hits
     * @param samplesPerTick the samples taken per tick, in place of the time budget
     */
    public record Script(Sampler sampler, int samplesPerTick) {
    }

    /** Whether the target of a search is at a place. */
    @FunctionalInterface
    public interface Sampler {

        /**
         * @param target the target searched for
         * @param pos    the sampled place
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
    /** The sampler of the running search, kept while it runs (its biome resolver caches). */
    private @Nullable Running running;

    private record Running(UUID settler, Predicate<BlockPos> matches) {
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
     * @param samplesPerDay the samples one mission day is worth
     * @param days          the mission days
     * @param skill         the settler's skill
     * @return the samples of a search: twice as many at the highest level as at level 0, linear in between
     */
    public static int samples(int samplesPerDay, int days, int skill) {
        double bonus = (double) Math.min(skill, SkillRules.MAX_LEVEL) / SkillRules.MAX_LEVEL;
        return (int) Math.min(Math.round((double) samplesPerDay * days * (1.0 + bonus)), Integer.MAX_VALUE);
    }

    /**
     * Queues a search, replacing an older one of the settler.
     *
     * @param settler the settler
     * @param mission the map mission
     * @param origin  where the rings start
     * @param samples the samples the search may take
     */
    public void start(UUID settler, Identifier mission, BlockPos origin, int samples) {
        cancel(settler);
        searches.put(settler, new Search(settler, mission, origin.immutable(), samples, 0, Optional.empty()));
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
            Optional<Predicate<BlockPos>> matches = sampler(server, search.mission());
            if (matches.isEmpty()) {
                // The mission is gone, or the world generates none of its biomes: nothing to find.
                searches.put(search.settler(), search.progressed(search.samples(), Optional.empty()));
                setDirty();
                return;
            }
            running = new Running(search.settler(), matches.get());
        }
        Script scripted = script;
        int end = scripted == null ? search.samples() : (int) Math.min((long) search.tried() + scripted.samplesPerTick(), search.samples());
        long deadline = System.nanoTime() + CivModConfig.MAP_SEARCH_BUDGET_MILLIS.get() * NANOS_PER_MILLI;
        int tried = search.tried();
        Optional<BlockPos> hit = Optional.empty();
        do {
            BlockPos pos = sample(search.origin(), tried);
            tried++;
            if (running.matches().test(pos)) {
                hit = Optional.of(pos);
            }
        } while (hit.isEmpty() && tried < end && (scripted != null || System.nanoTime() < deadline));
        searches.put(search.settler(), search.progressed(tried, hit));
        setDirty();
    }

    private static Optional<Predicate<BlockPos>> sampler(MinecraftServer server, Identifier mission) {
        Optional<MapTarget> target = Missions.get(server.registryAccess(), mission).flatMap(Mission::map);
        if (target.isEmpty()) {
            return Optional.empty();
        }
        Script scripted = script;
        if (scripted != null) {
            // Read at every sample, so a test can change the script under a running search.
            return Optional.of(pos -> script != null && script.sampler().matches(target.get(), pos));
        }
        ServerLevel overworld = server.overworld();
        BiomeSource source = overworld.getChunkSource().getGenerator().getBiomeSource();
        HolderSet<Biome> biomes = target.get().biomes();
        if (source.possibleBiomes().stream().noneMatch(biomes::contains)) {
            return Optional.empty();
        }
        BiomeResolver resolver = source.createCachingResolver(overworld.getChunkSource().randomState());
        return Optional.of(pos -> biomes.contains(resolver.getNoiseBiome(QuartPos.fromBlock(pos.getX()), QuartPos.fromBlock(pos.getY()),
                QuartPos.fromBlock(pos.getZ()))));
    }

    /**
     * The sample of a number: 0 is the start, then ring after ring, each ring walked once around its square.
     */
    private static BlockPos sample(BlockPos origin, int number) {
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
        return new BlockPos(origin.getX() + dx * SAMPLE_SPACING_BLOCKS, SAMPLE_Y, origin.getZ() + dz * SAMPLE_SPACING_BLOCKS);
    }
}
