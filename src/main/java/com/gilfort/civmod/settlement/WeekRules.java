package com.gilfort.civmod.settlement;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.RulesLoader;
import com.gilfort.civmod.registry.ModJobs;
import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * The numbers of the good and bad weeks (vault {@code Systems/Resource Collection Jobs.md}) from
 * {@code data/<namespace>/civmod_weeks/rules.json}. Files of all packs are merged: a later number replaces an earlier one, the
 * Jobs add up (an addon lists only its own; {@code false} takes a Job out), and a missing value keeps the {@link #FALLBACK}.
 *
 * @param doubleChance the chance of a double yield in a good week
 * @param lossChance   the chance of nothing in a bad week
 * @param minDays      the shortest week
 * @param maxDays      the longest week
 * @param minInterval  the fewest days from the founding to the first week, or from the end of a week to the next
 * @param maxInterval  the most such days
 * @param goodShare    the chance that a week is a good one
 * @param jobs         the Job ids, {@code true} for a Job with weeks
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public record WeekRules(double doubleChance, double lossChance, int minDays, int maxDays, int minInterval, int maxInterval,
        double goodShare, Map<Identifier, Boolean> jobs) {

    private static final int MAX_DAYS_VALUE = 1000;

    /** Values used when no file is loaded. */
    public static final WeekRules FALLBACK = new WeekRules(0.25, 0.25, 5, 10, 20, 30, 2.0 / 3.0, Map.of(
            ModJobs.LUMBERJACK.getId(), true, ModJobs.GATHERER.getId(), true, ModJobs.PLANTATION_FARMER.getId(), true,
            ModJobs.VEGGY_FARMER.getId(), true, ModJobs.BEEKEEPER.getId(), true, ModJobs.FISHERMAN.getId(), true,
            ModJobs.ANIMAL_FARMER.getId(), true));

    private static final Identifier ID = CivMod.id("week_rules");
    private static final FileToIdConverter FILES = FileToIdConverter.json("civmod_weeks");

    private static volatile WeekRules current = FALLBACK;

    private record Part(Optional<Double> doubleChance, Optional<Double> lossChance, Optional<Integer> minDays, Optional<Integer> maxDays,
            Optional<Integer> minInterval, Optional<Integer> maxInterval, Optional<Double> goodShare, Optional<Map<Identifier, Boolean>> jobs) {

        private static final Codec<Double> SHARE = Codec.doubleRange(0.0, 1.0);

        static final Codec<Part> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                SHARE.optionalFieldOf("double_chance").forGetter(Part::doubleChance),
                SHARE.optionalFieldOf("loss_chance").forGetter(Part::lossChance),
                Codec.intRange(1, MAX_DAYS_VALUE).optionalFieldOf("min_days").forGetter(Part::minDays),
                Codec.intRange(1, MAX_DAYS_VALUE).optionalFieldOf("max_days").forGetter(Part::maxDays),
                Codec.intRange(0, MAX_DAYS_VALUE).optionalFieldOf("min_interval").forGetter(Part::minInterval),
                Codec.intRange(0, MAX_DAYS_VALUE).optionalFieldOf("max_interval").forGetter(Part::maxInterval),
                SHARE.optionalFieldOf("good_share").forGetter(Part::goodShare),
                Codec.unboundedMap(Identifier.CODEC, Codec.BOOL).optionalFieldOf("jobs").forGetter(Part::jobs)
        ).apply(instance, Part::new));
    }

    /**
     * Merges JSON files in order.
     *
     * @param files parsed JSON files
     * @return the merged rules
     */
    public static WeekRules merge(List<JsonElement> files) {
        double doubleChance = FALLBACK.doubleChance();
        double lossChance = FALLBACK.lossChance();
        int minDays = FALLBACK.minDays();
        int maxDays = FALLBACK.maxDays();
        int minInterval = FALLBACK.minInterval();
        int maxInterval = FALLBACK.maxInterval();
        double goodShare = FALLBACK.goodShare();
        Map<Identifier, Boolean> jobs = new HashMap<>(FALLBACK.jobs());
        for (JsonElement file : files) {
            Part part = Part.CODEC.parse(JsonOps.INSTANCE, file).getOrThrow();
            doubleChance = part.doubleChance().orElse(doubleChance);
            lossChance = part.lossChance().orElse(lossChance);
            minDays = part.minDays().orElse(minDays);
            maxDays = part.maxDays().orElse(maxDays);
            minInterval = part.minInterval().orElse(minInterval);
            maxInterval = part.maxInterval().orElse(maxInterval);
            goodShare = part.goodShare().orElse(goodShare);
            part.jobs().ifPresent(jobs::putAll);
        }
        if (minDays > maxDays || minInterval > maxInterval) {
            throw new IllegalArgumentException("A minimum is above its maximum: days " + minDays + "-" + maxDays
                    + ", interval " + minInterval + "-" + maxInterval);
        }
        return new WeekRules(doubleChance, lossChance, minDays, maxDays, minInterval, maxInterval, goodShare, Map.copyOf(jobs));
    }

    /**
     * @return the rules of the loaded datapacks
     */
    static WeekRules current() {
        return current;
    }

    /**
     * @param job a Job id
     * @return whether the Job has weeks
     */
    boolean hasWeeks(Identifier job) {
        return jobs.getOrDefault(job, false);
    }

    /**
     * @return the Jobs with weeks, in the order of their ids
     */
    List<Identifier> weekJobs() {
        return jobs.entrySet().stream().filter(Map.Entry::getValue).map(Map.Entry::getKey)
                .sorted(Comparator.comparing(Identifier::toString)).toList();
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(ID, new RulesLoader<>(FILES, "week rules", WeekRules::merge, FALLBACK, rules -> current = rules));
    }
}
