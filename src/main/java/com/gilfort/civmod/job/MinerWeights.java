package com.gilfort.civmod.job;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * Miner weights (vault {@code Jobs/Miner.md}): stone share per skill level and relative weights of stone and ore
 * types, from {@code data/<namespace>/civmod_miner/weights.json}; the Netherminer's table has the same format and comes from
 * {@code netherminer.json} next to it. Files of all packs are merged; later entries override earlier ones.
 * <p>
 * A file under {@code config/civmod/weights/<namespace>/<dimension>.json}, written by {@code /civmod weights scan}
 * ({@link WeightSurvey}), replaces a table as a whole: the Overworld's the Miner's, the Nether's the Netherminer's.
 *
 * @param stoneShareLevel1 stone share in percent at skill level 1
 * @param stoneSharePerLevel change of the stone share per level (percent points)
 * @param stones           weights of stone types
 * @param ores             weights of ore types
 * @param unknownStone     weight of stone types not listed
 * @param unknownOre       weight of ore types not listed
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public record MinerWeights(double stoneShareLevel1, double stoneSharePerLevel, Map<Identifier, Double> stones, Map<Identifier, Double> ores,
        double unknownStone, double unknownOre) {

    /** Reload listener id. */
    public static final Identifier ID = CivMod.id("miner_weights");
    /** Values used when no file is loaded. */
    public static final MinerWeights FALLBACK = new MinerWeights(99.7, -0.34, Map.of(), Map.of(), 10.0, 10.0);

    private static final FileToIdConverter FILES = FileToIdConverter.json("civmod_miner");
    /** The tables of the data packs, which are in force where no config file replaces them. */
    private static Tables dataPack = new Tables(FALLBACK, FALLBACK);
    private static Tables current = dataPack;

    /** The loaded tables: the Miner's and the Netherminer's. */
    private record Tables(MinerWeights miner, MinerWeights nether) {
    }

    /** One file; every field is optional and overrides what earlier files set. */
    private record Part(Optional<StoneShare> stoneShare, Map<Identifier, Double> stones, Map<Identifier, Double> ores,
            Optional<Double> unknownStone, Optional<Double> unknownOre) {
        static final Codec<Part> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                StoneShare.CODEC.optionalFieldOf("stone_share").forGetter(Part::stoneShare),
                Codec.unboundedMap(Identifier.CODEC, Codec.DOUBLE).optionalFieldOf("stones", Map.of()).forGetter(Part::stones),
                Codec.unboundedMap(Identifier.CODEC, Codec.DOUBLE).optionalFieldOf("ores", Map.of()).forGetter(Part::ores),
                Codec.DOUBLE.optionalFieldOf("unknown_stone").forGetter(Part::unknownStone),
                Codec.DOUBLE.optionalFieldOf("unknown_ore").forGetter(Part::unknownOre)
        ).apply(instance, Part::new));
    }

    private record StoneShare(double level1, double perLevel) {
        static final Codec<StoneShare> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.DOUBLE.fieldOf("level_1").forGetter(StoneShare::level1),
                Codec.DOUBLE.fieldOf("per_level").forGetter(StoneShare::perLevel)
        ).apply(instance, StoneShare::new));
    }

    /**
     * @return the loaded weights of the Miner
     */
    public static MinerWeights get() {
        return current.miner();
    }

    /**
     * @return the loaded weights of the Netherminer
     */
    public static MinerWeights nether() {
        return current.nether();
    }

    /**
     * Reads the config files again: they replace the data pack tables, and a removed file gives its table back.
     */
    public static void loadConfigFiles() {
        current = new Tables(configTable(Level.OVERWORLD).orElse(dataPack.miner()), configTable(Level.NETHER).orElse(dataPack.nether()));
    }

    /** The table a scan of this dimension replaces: the Netherminer's in the Nether, else the Miner's. */
    static MinerWeights replacedBy(ResourceKey<Level> dimension) {
        return dimension == Level.NETHER ? nether() : get();
    }

    /** Writes the config file of a dimension and puts it in force. */
    static Path write(ResourceKey<Level> dimension, MinerWeights table) throws IOException {
        Path file = configFile(dimension);
        JsonElement json = Part.CODEC.encodeStart(JsonOps.INSTANCE, new Part(
                Optional.of(new StoneShare(table.stoneShareLevel1(), table.stoneSharePerLevel())), table.stones(), table.ores(),
                Optional.of(table.unknownStone()), Optional.of(table.unknownOre()))).getOrThrow();
        Files.createDirectories(file.getParent());
        Files.writeString(file, new GsonBuilder().setPrettyPrinting().create().toJson(json));
        loadConfigFiles();
        return file;
    }

    private static Path configFile(ResourceKey<Level> dimension) {
        return FMLPaths.CONFIGDIR.get().resolve(CivMod.MOD_ID).resolve("weights").resolve(dimension.identifier().getNamespace())
                .resolve(dimension.identifier().getPath() + ".json");
    }

    /** The table of a dimension's config file; empty without a file or with an invalid one. */
    private static Optional<MinerWeights> configTable(ResourceKey<Level> dimension) {
        Path file = configFile(dimension);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try (Reader reader = Files.newBufferedReader(file)) {
            return Optional.of(merge(List.of(JsonParser.parseReader(reader))));
        } catch (IOException | JsonParseException | IllegalStateException e) {
            CivMod.LOGGER.error("Invalid miner weights {}, using the data pack table", file, e);
            return Optional.empty();
        }
    }

    /**
     * @param skillLevel the skill level
     * @return the share of the stone group (0–1)
     */
    public double stoneShare(int skillLevel) {
        return Math.clamp((stoneShareLevel1 + stoneSharePerLevel * (skillLevel - 1)) / 100.0, 0.0, 1.0);
    }

    /**
     * @param block a block type
     * @param stone whether it belongs to the stone group
     * @return its weight
     */
    public double weight(Identifier block, boolean stone) {
        return stone ? stones.getOrDefault(block, unknownStone) : ores.getOrDefault(block, unknownOre);
    }

    /**
     * The weight of a type in a roll: its base weight times the square root of the number of its blocks the scan
     * counted, so a big vein weighs more than a single block, but not in proportion.
     *
     * @param block a block type
     * @param stone whether it belongs to the stone group
     * @param count how many blocks of it the scan counted
     * @return its weight
     */
    public double rollWeight(Identifier block, boolean stone, int count) {
        return weight(block, stone) * Math.sqrt(count);
    }

    /**
     * Merges JSON files in order (later ones override).
     *
     * @param files parsed JSON files
     * @return the merged weights
     */
    public static MinerWeights merge(List<com.google.gson.JsonElement> files) {
        double level1 = FALLBACK.stoneShareLevel1();
        double perLevel = FALLBACK.stoneSharePerLevel();
        Map<Identifier, Double> stones = new HashMap<>();
        Map<Identifier, Double> ores = new HashMap<>();
        double unknownStone = FALLBACK.unknownStone();
        double unknownOre = FALLBACK.unknownOre();
        for (com.google.gson.JsonElement file : files) {
            Part part = Part.CODEC.parse(JsonOps.INSTANCE, file).getOrThrow();
            if (part.stoneShare().isPresent()) {
                level1 = part.stoneShare().get().level1();
                perLevel = part.stoneShare().get().perLevel();
            }
            stones.putAll(part.stones());
            ores.putAll(part.ores());
            unknownStone = part.unknownStone().orElse(unknownStone);
            unknownOre = part.unknownOre().orElse(unknownOre);
        }
        return new MinerWeights(level1, perLevel, Map.copyOf(stones), Map.copyOf(ores), unknownStone, unknownOre);
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(ID, new Loader());
    }

    private static final class Loader extends SimplePreparableReloadListener<Tables> {

        @Override
        protected Tables prepare(ResourceManager manager, ProfilerFiller profiler) {
            return new Tables(table(manager, "weights"), table(manager, "netherminer"));
        }

        /** The merged files of one table; the fallback values if one of them is invalid. */
        private static MinerWeights table(ResourceManager manager, String name) {
            List<com.google.gson.JsonElement> files = new java.util.ArrayList<>();
            FILES.listMatchingResourceStacks(manager).entrySet().stream()
                    .filter(entry -> FILES.fileToId(entry.getKey()).getPath().equals(name))
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> {
                        for (Resource resource : entry.getValue()) {
                            try (Reader reader = resource.openAsReader()) {
                                files.add(JsonParser.parseReader(reader));
                            } catch (Exception e) {
                                CivMod.LOGGER.error("Failed to read miner weights {} from pack {}", entry.getKey(), resource.sourcePackId(), e);
                            }
                        }
                    });
            try {
                return merge(files);
            } catch (Exception e) {
                CivMod.LOGGER.error("Invalid miner weights {}, using fallback values", name, e);
                return FALLBACK;
            }
        }

        @Override
        protected void apply(Tables prepared, ResourceManager manager, ProfilerFiller profiler) {
            dataPack = prepared;
            loadConfigFiles();
            CivMod.LOGGER.info("Loaded miner weights for {} stone and {} ore type(s), netherminer weights for {} and {}",
                    prepared.miner().stones().size(), prepared.miner().ores().size(), prepared.nether().stones().size(),
                    prepared.nether().ores().size());
        }
    }
}
