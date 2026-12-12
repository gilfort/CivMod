package com.gilfort.civmod.item;

import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.registry.ModItems;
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
 * The XP item numbers (vault {@code Systems/Settler XP.md}) from {@code data/<namespace>/civmod_xp_items/rules.json}: the
 * item settlers hand in and the points each XP item carries. Files of all packs are merged, a later {@code xp_item}
 * replaces an earlier one, point values merge per item, and a missing value keeps the {@link #FALLBACK}. Nothing here
 * touches the world; {@link XpItems} answers the questions of the rest of the mod.
 *
 * @param xpItem the item settlers hand in; {@link XpItems} falls back to the Experience Nugget if it is unusable
 * @param points the points one item carries; an item of the tag {@code civmod:xp_items} without an entry carries none
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public record XpItemRules(Identifier xpItem, Map<Identifier, Integer> points) {

    /** The points one Experience Nugget carries until a pack says otherwise. */
    public static final int DEFAULT_NUGGET_POINTS = 20;
    private static final int MAX_POINTS = 1_000_000;

    /** Values used when no file is loaded. */
    public static final XpItemRules FALLBACK = new XpItemRules(ModItems.EXPERIENCE_NUGGET.getId(),
            Map.of(ModItems.EXPERIENCE_NUGGET.getId(), DEFAULT_NUGGET_POINTS));

    private static final Identifier ID = CivMod.id("xp_item_rules");
    private static final FileToIdConverter FILES = FileToIdConverter.json("civmod_xp_items");

    private record Part(Optional<Identifier> xpItem, Optional<Map<Identifier, Integer>> points) {

        static final Codec<Part> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.optionalFieldOf("xp_item").forGetter(Part::xpItem),
                Codec.unboundedMap(Identifier.CODEC, Codec.intRange(0, MAX_POINTS)).optionalFieldOf("points").forGetter(Part::points)
        ).apply(instance, Part::new));
    }

    /**
     * Merges JSON files in order (later values override).
     *
     * @param files parsed JSON files
     * @return the merged rules
     */
    public static XpItemRules merge(List<JsonElement> files) {
        Identifier xpItem = FALLBACK.xpItem();
        Map<Identifier, Integer> points = new HashMap<>(FALLBACK.points());
        for (JsonElement file : files) {
            Part part = Part.CODEC.parse(JsonOps.INSTANCE, file).getOrThrow();
            xpItem = part.xpItem().orElse(xpItem);
            part.points().ifPresent(points::putAll);
        }
        return new XpItemRules(xpItem, Map.copyOf(points));
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(ID, new Loader());
    }

    private static final class Loader extends SimplePreparableReloadListener<XpItemRules> {

        @Override
        protected XpItemRules prepare(ResourceManager manager, ProfilerFiller profiler) {
            List<JsonElement> files = new ArrayList<>();
            FILES.listMatchingResourceStacks(manager).entrySet().stream()
                    .filter(entry -> FILES.fileToId(entry.getKey()).getPath().equals("rules"))
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> {
                        for (Resource resource : entry.getValue()) {
                            try (Reader reader = resource.openAsReader()) {
                                files.add(JsonParser.parseReader(reader));
                            } catch (Exception e) {
                                CivMod.LOGGER.error("Failed to read XP item rules {} from pack {}", entry.getKey(), resource.sourcePackId(), e);
                            }
                        }
                    });
            try {
                return merge(files);
            } catch (Exception e) {
                CivMod.LOGGER.error("Invalid XP item rules, using fallback values", e);
                return FALLBACK;
            }
        }

        @Override
        protected void apply(XpItemRules prepared, ResourceManager manager, ProfilerFiller profiler) {
            XpItems.use(prepared);
        }
    }
}
