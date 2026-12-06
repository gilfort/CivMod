package com.gilfort.civmod.npc;

import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * The numbers of the corpse (vault {@code Jobs/Undertaker.md}) from {@code data/<namespace>/civmod_corpse/rules.json}; files of
 * all packs are merged, later values override, a missing value keeps the {@link #FALLBACK}. Nothing here touches the world.
 *
 * @param windowDays the whole days a corpse lies after the day of its death before it disappears (7, see {@link CorpseWindow})
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public record CorpseRules(int windowDays) {

    /** Values used when no file is loaded. */
    public static final CorpseRules FALLBACK = new CorpseRules(7);

    private static final Identifier ID = CivMod.id("corpse_rules");
    private static final FileToIdConverter FILES = FileToIdConverter.json("civmod_corpse");
    private static CorpseRules current = FALLBACK;

    private record Part(Optional<Integer> windowDays) {

        static final Codec<Part> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.intRange(1, 365).optionalFieldOf("window_days").forGetter(Part::windowDays)
        ).apply(instance, Part::new));
    }

    /**
     * @return the loaded rules
     */
    public static CorpseRules get() {
        return current;
    }

    /**
     * Replaces the loaded rules until the next reload (GameTests shorten the window this way).
     *
     * @param rules the rules to use
     */
    public static void use(CorpseRules rules) {
        current = rules;
    }

    /**
     * Merges JSON files in order (later values override).
     *
     * @param files parsed JSON files
     * @return the merged rules
     */
    public static CorpseRules merge(List<JsonElement> files) {
        CorpseRules merged = FALLBACK;
        for (JsonElement file : files) {
            Part part = Part.CODEC.parse(JsonOps.INSTANCE, file).getOrThrow();
            merged = new CorpseRules(part.windowDays().orElse(merged.windowDays()));
        }
        return merged;
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(ID, new Loader());
    }

    private static final class Loader extends SimplePreparableReloadListener<CorpseRules> {

        @Override
        protected CorpseRules prepare(ResourceManager manager, ProfilerFiller profiler) {
            List<JsonElement> files = new ArrayList<>();
            FILES.listMatchingResourceStacks(manager).entrySet().stream()
                    .filter(entry -> FILES.fileToId(entry.getKey()).getPath().equals("rules"))
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> {
                        for (Resource resource : entry.getValue()) {
                            try (Reader reader = resource.openAsReader()) {
                                files.add(JsonParser.parseReader(reader));
                            } catch (Exception e) {
                                CivMod.LOGGER.error("Failed to read corpse rules {} from pack {}", entry.getKey(), resource.sourcePackId(), e);
                            }
                        }
                    });
            try {
                return merge(files);
            } catch (Exception e) {
                CivMod.LOGGER.error("Invalid corpse rules, using fallback values", e);
                return FALLBACK;
            }
        }

        @Override
        protected void apply(CorpseRules prepared, ResourceManager manager, ProfilerFiller profiler) {
            current = prepared;
        }
    }
}
