package com.gilfort.civmod.npc;

import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.settlement.TimeWindow;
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
 * The numbers of children (vault {@code Systems/Children.md}) from {@code data/<namespace>/civmod_children/rules.json}; files of
 * all packs are merged, later values override, missing values keep the {@link #FALLBACK}.
 *
 * @param birthChance     the chance that a couple that meets every condition has a child on a morning (0.15)
 * @param childhoodDays   the mornings a child counts until it has grown up (7)
 * @param seatsPerTeacher the children one Teacher teaches at most (8)
 * @param teacherExp      the EXP a Teacher earns per school day with a counted child, times the desk level (40)
 * @param schoolRoll      the roll of a child for a higher education level after a counted school day
 * @param schoolHours     when school is held (08:00 to 15:00); the work day still limits it
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public record ChildRules(double birthChance, int childhoodDays, int seatsPerTeacher, int teacherExp, SchoolRoll schoolRoll,
        TimeWindow schoolHours) {

    /**
     * @throws IllegalArgumentException unless the school hours run forwards within 06:00 to 20:00
     */
    public ChildRules {
        if (!schoolHours.isValid()) {
            throw new IllegalArgumentException("School hours must run forwards within " + TimeWindow.FIRST_HOUR + " to "
                    + TimeWindow.LAST_HOUR + ": " + schoolHours.from() + " to " + schoolHours.to());
        }
    }

    /**
     * The chance of a higher education level.
     *
     * @param percentPerPoint the chance in percent per Teacher level and point of natural disposition (0.2)
     * @param minPercent      the chance in percent it never falls below (5)
     */
    public record SchoolRoll(double percentPerPoint, double minPercent) {

        /**
         * @param teacherLevel the level the Teacher worked at
         * @param disposition  the natural disposition of the child
         * @return the chance of a success, from 0; 1 or more is certain
         */
        public double chance(int teacherLevel, int disposition) {
            return Math.max(minPercent, teacherLevel * disposition * percentPerPoint) / 100.0;
        }
    }

    /** Reload listener id. */
    private static final Identifier ID = CivMod.id("children_rules");
    /** Values used when no file is loaded. */
    public static final ChildRules FALLBACK = new ChildRules(0.15, 7, 8, 40, new SchoolRoll(0.2, 5.0), new TimeWindow(8, 15));

    private static final FileToIdConverter FILES = FileToIdConverter.json("civmod_children");
    private static ChildRules current = FALLBACK;

    private record Part(Optional<Double> birthChance, Optional<Integer> childhoodDays, Optional<Integer> seatsPerTeacher,
            Optional<Integer> teacherExp, Optional<Double> educationPercentPerPoint, Optional<Double> educationMinPercent,
            Optional<Integer> schoolStart, Optional<Integer> schoolEnd) {

        static final Codec<Part> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.doubleRange(0.0, 1.0).optionalFieldOf("birth_chance").forGetter(Part::birthChance),
                Codec.intRange(1, 365).optionalFieldOf("childhood_days").forGetter(Part::childhoodDays),
                Codec.intRange(0, 64).optionalFieldOf("seats_per_teacher").forGetter(Part::seatsPerTeacher),
                Codec.intRange(0, 100_000).optionalFieldOf("teacher_exp").forGetter(Part::teacherExp),
                Codec.doubleRange(0.0, 100.0).optionalFieldOf("education_percent_per_point").forGetter(Part::educationPercentPerPoint),
                Codec.doubleRange(0.0, 100.0).optionalFieldOf("education_min_percent").forGetter(Part::educationMinPercent),
                Codec.intRange(TimeWindow.FIRST_HOUR, TimeWindow.LAST_HOUR).optionalFieldOf("school_start").forGetter(Part::schoolStart),
                Codec.intRange(TimeWindow.FIRST_HOUR, TimeWindow.LAST_HOUR).optionalFieldOf("school_end").forGetter(Part::schoolEnd)
        ).apply(instance, Part::new));
    }

    /**
     * @return the loaded rules
     */
    public static ChildRules get() {
        return current;
    }

    /**
     * Replaces the loaded rules until the next reload (GameTests that run the live morning make the birth certain this way).
     *
     * @param rules the rules to use
     */
    public static void use(ChildRules rules) {
        current = rules;
    }

    /**
     * Merges JSON files in order (later values override).
     *
     * @param files parsed JSON files
     * @return the merged rules
     */
    public static ChildRules merge(List<JsonElement> files) {
        ChildRules merged = FALLBACK;
        for (JsonElement file : files) {
            Part part = Part.CODEC.parse(JsonOps.INSTANCE, file).getOrThrow();
            merged = new ChildRules(part.birthChance().orElse(merged.birthChance()), part.childhoodDays().orElse(merged.childhoodDays()),
                    part.seatsPerTeacher().orElse(merged.seatsPerTeacher()), part.teacherExp().orElse(merged.teacherExp()),
                    new SchoolRoll(part.educationPercentPerPoint().orElse(merged.schoolRoll().percentPerPoint()),
                            part.educationMinPercent().orElse(merged.schoolRoll().minPercent())),
                    new TimeWindow(part.schoolStart().orElse(merged.schoolHours().from()),
                            part.schoolEnd().orElse(merged.schoolHours().to())));
        }
        return merged;
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(ID, new Loader());
    }

    private static final class Loader extends SimplePreparableReloadListener<ChildRules> {

        @Override
        protected ChildRules prepare(ResourceManager manager, ProfilerFiller profiler) {
            List<JsonElement> files = new ArrayList<>();
            FILES.listMatchingResourceStacks(manager).entrySet().stream()
                    .filter(entry -> FILES.fileToId(entry.getKey()).getPath().equals("rules"))
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> {
                        for (Resource resource : entry.getValue()) {
                            try (Reader reader = resource.openAsReader()) {
                                files.add(JsonParser.parseReader(reader));
                            } catch (Exception e) {
                                CivMod.LOGGER.error("Failed to read children rules {} from pack {}", entry.getKey(), resource.sourcePackId(), e);
                            }
                        }
                    });
            try {
                return merge(files);
            } catch (Exception e) {
                CivMod.LOGGER.error("Invalid children rules, using fallback values", e);
                return FALLBACK;
            }
        }

        @Override
        protected void apply(ChildRules prepared, ResourceManager manager, ProfilerFiller profiler) {
            current = prepared;
        }
    }
}
