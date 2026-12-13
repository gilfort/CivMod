package com.gilfort.civmod.job;

import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import com.gilfort.civmod.CivMod;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.EntityType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * The XP a kill is worth per mob (vault {@code Systems/Settler XP.md}, "Kill XP") from
 * {@code data/<namespace>/civmod_kill_xp/rules.json}. A mob that the file does not name keeps the vanilla value of its
 * type. Files of all packs are merged and a later value for the same mob replaces an earlier one. Nothing here touches the
 * world; {@link GuardKills} asks.
 *
 * @param points the points of a kill by mob type, replacing the vanilla value; 0 makes the mob worth nothing
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public record KillXpRules(Map<Identifier, Integer> points) {

    /** Values used when no file is loaded: every mob keeps its vanilla value. */
    public static final KillXpRules FALLBACK = new KillXpRules(Map.of());

    private static final int MAX_POINTS = 1_000_000;
    private static final Identifier ID = CivMod.id("kill_xp_rules");
    private static final FileToIdConverter FILES = FileToIdConverter.json("civmod_kill_xp");
    private static KillXpRules current = FALLBACK;

    private record Part(Optional<Map<Identifier, Integer>> points) {

        static final Codec<Part> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.unboundedMap(Identifier.CODEC, Codec.intRange(0, MAX_POINTS)).optionalFieldOf("xp").forGetter(Part::points)
        ).apply(instance, Part::new));
    }

    /**
     * @return the loaded rules
     */
    public static KillXpRules get() {
        return current;
    }

    /**
     * Replaces the loaded rules until the next reload (GameTests set a value this way).
     *
     * @param rules the rules to use
     */
    public static void use(KillXpRules rules) {
        current = rules;
    }

    /**
     * Merges JSON files in order (later values override).
     *
     * @param files parsed JSON files
     * @return the merged rules
     */
    public static KillXpRules merge(List<JsonElement> files) {
        Map<Identifier, Integer> merged = new HashMap<>();
        for (JsonElement file : files) {
            Part.CODEC.parse(JsonOps.INSTANCE, file).getOrThrow().points().ifPresent(merged::putAll);
        }
        return new KillXpRules(Map.copyOf(merged));
    }

    /**
     * @param type a mob type
     * @return the points a pack set for it; empty if it keeps the vanilla value
     */
    public OptionalInt pointsFor(EntityType<?> type) {
        Integer set = points.get(EntityType.getKey(type));
        return set == null ? OptionalInt.empty() : OptionalInt.of(set);
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(ID, new Loader());
    }

    private static final class Loader extends SimplePreparableReloadListener<KillXpRules> {

        @Override
        protected KillXpRules prepare(ResourceManager manager, ProfilerFiller profiler) {
            List<JsonElement> files = new ArrayList<>();
            FILES.listMatchingResourceStacks(manager).entrySet().stream()
                    .filter(entry -> FILES.fileToId(entry.getKey()).getPath().equals("rules"))
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> {
                        for (Resource resource : entry.getValue()) {
                            try (Reader reader = resource.openAsReader()) {
                                files.add(JsonParser.parseReader(reader));
                            } catch (Exception e) {
                                CivMod.LOGGER.error("Failed to read kill XP rules {} from pack {}", entry.getKey(), resource.sourcePackId(), e);
                            }
                        }
                    });
            try {
                return merge(files);
            } catch (Exception e) {
                CivMod.LOGGER.error("Invalid kill XP rules, using the vanilla values", e);
                return FALLBACK;
            }
        }

        @Override
        protected void apply(KillXpRules prepared, ResourceManager manager, ProfilerFiller profiler) {
            prepared.points().keySet().stream()
                    .filter(id -> !BuiltInRegistries.ENTITY_TYPE.containsKey(id))
                    .forEach(id -> CivMod.LOGGER.warn("Kill XP rule for {}: no such mob type, the entry is ignored", id));
            current = prepared;
        }
    }
}
