package com.gilfort.civmod.luxury;

import java.io.Reader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * The numbers of the luxury need from {@code data/<namespace>/civmod_luxury/rules.json}; files of all packs are merged, later
 * values override, missing values keep the {@link #FALLBACK}. Which blocks count is said by block tags ({@link HomeSurvey}).
 *
 * @param tier3Threshold  tier 3 needs at least this score
 * @param tier4Threshold  tier 4 needs at least this score
 * @param tier5Threshold  tier 5 needs at least this score
 * @param homePoints      the points of each part of the home
 * @param homeCap         the most points the home gives
 * @param possessionsCap  the most points the possessions give
 * @param maxOtherBeds    the most other beds around the own one that still leave it a quiet sleeping place
 * @param frame           the box around the bed that is the home
 * @param possessions     the groups of luxury items, by name
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public record LuxuryRules(int tier3Threshold, int tier4Threshold, int tier5Threshold, Map<HomePart, Integer> homePoints, int homeCap,
        int possessionsCap, int maxOtherBeds, Frame frame, Map<String, LuxuryGroup> possessions) {

    /**
     * The box around the foot of the own bed that is looked at.
     *
     * @param radius blocks to each side (3: 7 by 7)
     * @param below  blocks under the bed
     * @param above  blocks over the bed
     */
    public record Frame(int radius, int below, int above) {
    }

    /** Reload listener id. */
    private static final Identifier ID = CivMod.id("luxury_rules");
    /** Values used when no file is loaded. */
    public static final LuxuryRules FALLBACK = new LuxuryRules(3, 6, 10, Map.of(HomePart.CARPET, 1, HomePart.LIGHT, 1, HomePart.PICTURE, 1,
            HomePart.FLOWER, 1, HomePart.BED_SPACING, 2), 6, 6, 1, new Frame(3, 1, 2),
            Map.of("good_food", LuxuryGroup.of("luxury_good_food", 2, 3, 3), "book", LuxuryGroup.of("luxury_book", 2, 10, 2),
                    "ornament", LuxuryGroup.of("luxury_ornament", 2, LuxuryGroup.ENDLESS, 1)));

    /** The widest frame a datapack can ask for: the search runs once per settler and day. */
    private static final int MAX_FRAME = 8;

    private static final FileToIdConverter FILES = FileToIdConverter.json("civmod_luxury");
    private static LuxuryRules current = FALLBACK;

    private record Part(Optional<Integer> tier3Threshold, Optional<Integer> tier4Threshold, Optional<Integer> tier5Threshold,
            Optional<Map<HomePart, Integer>> homePoints, Optional<Integer> homeCap, Optional<Integer> possessionsCap,
            Optional<Integer> maxOtherBeds, Optional<Map<String, LuxuryGroup.Part>> possessions) {

        static final Codec<Part> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.intRange(0, Luxury.MAX).optionalFieldOf("tier_3_threshold").forGetter(Part::tier3Threshold),
                Codec.intRange(0, Luxury.MAX).optionalFieldOf("tier_4_threshold").forGetter(Part::tier4Threshold),
                Codec.intRange(0, Luxury.MAX).optionalFieldOf("tier_5_threshold").forGetter(Part::tier5Threshold),
                Codec.unboundedMap(HomePart.CODEC, Codec.intRange(0, Luxury.MAX)).optionalFieldOf("home_points").forGetter(Part::homePoints),
                Codec.intRange(0, Luxury.MAX).optionalFieldOf("home_cap").forGetter(Part::homeCap),
                Codec.intRange(0, Luxury.MAX).optionalFieldOf("possessions_cap").forGetter(Part::possessionsCap),
                Codec.intRange(0, 64).optionalFieldOf("max_other_beds").forGetter(Part::maxOtherBeds),
                Codec.unboundedMap(Codec.STRING, LuxuryGroup.Part.CODEC).optionalFieldOf("possessions").forGetter(Part::possessions)
        ).apply(instance, Part::new));
    }

    private record FramePart(Optional<Integer> radius, Optional<Integer> below, Optional<Integer> above) {

        static final Codec<FramePart> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.intRange(1, MAX_FRAME).optionalFieldOf("frame_radius").forGetter(FramePart::radius),
                Codec.intRange(0, MAX_FRAME).optionalFieldOf("frame_below").forGetter(FramePart::below),
                Codec.intRange(0, MAX_FRAME).optionalFieldOf("frame_above").forGetter(FramePart::above)
        ).apply(instance, FramePart::new));

        Frame over(Frame base) {
            return new Frame(radius.orElse(base.radius()), below.orElse(base.below()), above.orElse(base.above()));
        }
    }

    /**
     * @return the loaded rules
     */
    public static LuxuryRules get() {
        return current;
    }

    /**
     * @param part a part of the home
     * @return the points it gives
     */
    public int points(HomePart part) {
        return homePoints.getOrDefault(part, 0);
    }

    /**
     * @param tier a need tier
     * @return the score the tier needs at least; 0 for a tier that asks for no luxury (1 and 2)
     */
    public int threshold(int tier) {
        return switch (tier) {
            case 3 -> tier3Threshold;
            case 4 -> tier4Threshold;
            case 5 -> tier5Threshold;
            default -> 0;
        };
    }

    /**
     * @param stack an item
     * @return the name of the group the item belongs to, the first by name if it belongs to several; empty for no luxury item
     */
    public Optional<String> groupOf(ItemStack stack) {
        return stack.isEmpty() ? Optional.empty()
                : possessions.keySet().stream().sorted().filter(name -> stack.is(possessions.get(name).items())).findFirst();
    }

    /**
     * @return the names of the groups in the order a settler fetches them
     */
    public List<String> fetchOrder() {
        return possessions.keySet().stream()
                .sorted(Comparator.<String>comparingInt(name -> possessions.get(name).fetchOrder()).thenComparing(Comparator.naturalOrder()))
                .toList();
    }

    /**
     * Merges JSON files in order (later values override, the home points part by part, the groups value by value).
     *
     * @param files parsed JSON files
     * @return the merged rules
     */
    public static LuxuryRules merge(List<JsonElement> files) {
        LuxuryRules merged = FALLBACK;
        for (JsonElement file : files) {
            Part part = Part.CODEC.parse(JsonOps.INSTANCE, file).getOrThrow();
            Map<HomePart, Integer> points = new EnumMap<>(merged.homePoints());
            part.homePoints().ifPresent(points::putAll);
            Map<String, LuxuryGroup> groups = new HashMap<>(merged.possessions());
            part.possessions().ifPresent(changes -> changes.forEach((name, change) -> groups.put(name, change.over(name, groups.get(name)))));
            merged = new LuxuryRules(part.tier3Threshold().orElse(merged.tier3Threshold()), part.tier4Threshold().orElse(merged.tier4Threshold()),
                    part.tier5Threshold().orElse(merged.tier5Threshold()), Map.copyOf(points), part.homeCap().orElse(merged.homeCap()),
                    part.possessionsCap().orElse(merged.possessionsCap()), part.maxOtherBeds().orElse(merged.maxOtherBeds()),
                    FramePart.CODEC.parse(JsonOps.INSTANCE, file).getOrThrow().over(merged.frame()), Map.copyOf(groups));
        }
        return merged;
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(ID, new Loader());
    }

    private static final class Loader extends SimplePreparableReloadListener<LuxuryRules> {

        @Override
        protected LuxuryRules prepare(ResourceManager manager, ProfilerFiller profiler) {
            List<JsonElement> files = new ArrayList<>();
            FILES.listMatchingResourceStacks(manager).entrySet().stream()
                    .filter(entry -> FILES.fileToId(entry.getKey()).getPath().equals("rules"))
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> {
                        for (Resource resource : entry.getValue()) {
                            try (Reader reader = resource.openAsReader()) {
                                files.add(JsonParser.parseReader(reader));
                            } catch (Exception e) {
                                CivMod.LOGGER.error("Failed to read luxury rules {} from pack {}", entry.getKey(), resource.sourcePackId(), e);
                            }
                        }
                    });
            try {
                return merge(files);
            } catch (Exception e) {
                CivMod.LOGGER.error("Invalid luxury rules, using fallback values", e);
                return FALLBACK;
            }
        }

        @Override
        protected void apply(LuxuryRules prepared, ResourceManager manager, ProfilerFiller profiler) {
            current = prepared;
        }
    }
}
