package com.gilfort.civmod.npc;

import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.settlement.DayClock;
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
 * @param schoolHours     when school is held (08:00 to 15:00)
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public record ChildRules(double birthChance, int childhoodDays, int seatsPerTeacher, int teacherExp, SchoolRoll schoolRoll,
        SchoolHours schoolHours) {

    /**
     * The school time of a day, in whole hours of the clock. The work day still limits it.
     *
     * @param start the hour class begins (8)
     * @param end   the hour class is over (15)
     */
    public record SchoolHours(int start, int end) {

        /** The work day begins at this hour, which is day time 0. */
        private static final int FIRST_HOUR = 6;
        private static final int LAST_HOUR = 20;

        /**
         * @throws IllegalArgumentException unless 6 &lt;= start &lt; end &lt;= 20
         */
        public SchoolHours {
            if (start < FIRST_HOUR || end > LAST_HOUR || end <= start) {
                throw new IllegalArgumentException("School hours must run forwards within " + FIRST_HOUR + " to " + LAST_HOUR
                        + ": " + start + " to " + end);
            }
        }

        /** @return the day time class begins */
        public long startTime() {
            return dayTime(start);
        }

        /** @return the day time class is over */
        public long endTime() {
            return dayTime(end);
        }

        /**
         * @param dayTime a day time
         * @return whether school is held then; at the end hour it is over
         */
        public boolean includes(long dayTime) {
            return dayTime >= startTime() && dayTime < endTime();
        }

        /** @return the school time of one day */
        public long ticks() {
            return endTime() - startTime();
        }

        private static long dayTime(int hour) {
            return (hour - FIRST_HOUR) * DayClock.HOUR_TICKS;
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
    public static final ChildRules FALLBACK = new ChildRules(0.15, 7, 8, 40, new SchoolRoll(0.2, 5.0), new SchoolHours(8, 15));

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
                Codec.intRange(SchoolHours.FIRST_HOUR, SchoolHours.LAST_HOUR).optionalFieldOf("school_start").forGetter(Part::schoolStart),
                Codec.intRange(SchoolHours.FIRST_HOUR, SchoolHours.LAST_HOUR).optionalFieldOf("school_end").forGetter(Part::schoolEnd)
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
                    new SchoolHours(part.schoolStart().orElse(merged.schoolHours().start()),
                            part.schoolEnd().orElse(merged.schoolHours().end())));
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
