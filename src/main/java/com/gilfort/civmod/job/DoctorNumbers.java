package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.settlement.SettlementRules;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * The numbers of the Doctor that a datapack can set in its job file ({@code doctor} in {@code civmod_jobs/<job>.json}, see
 * {@link JobBalancing}). A later file replaces what it names: one number, or a whole {@code treatment_seconds} or
 * {@code stock_by_level} object. The EXP per healed health point is the job's {@code base_exp}.
 *
 * @param treatmentSeconds how long one treatment takes ({@code treatment_seconds})
 * @param pointsPerDose    the health one dose of water bottle and kelp gives ({@code points_per_dose})
 * @param bedsPerLevel     the beds an Infirmary takes per level ({@code beds_per_level})
 * @param bedRadius        how far from its Infirmary a bed can be bound, in blocks ({@code bed_radius})
 * @param stockByLevel     the most a Doctor holds on each level of its Infirmary ({@code stock_by_level})
 */
public record DoctorNumbers(Optional<TreatmentSeconds> treatmentSeconds, Optional<Integer> pointsPerDose, Optional<Integer> bedsPerLevel,
        Optional<Integer> bedRadius, Optional<Stock> stockByLevel) {

    /** The longest treatment a file can set, in seconds. */
    private static final int MAX_TREATMENT_SECONDS = 600;
    /** The most health a dose can give. */
    private static final int MAX_POINTS_PER_DOSE = 1000;
    /** The most beds a level can add. */
    private static final int MAX_BEDS_PER_LEVEL = 16;
    /** The furthest from its Infirmary a file can let a bed be bound. */
    private static final int MAX_BED_RADIUS = 64;
    /** The most of one kind a file can put into the stock of a level. */
    private static final int MAX_STOCK = 64;

    private static final TreatmentSeconds DEFAULT_TREATMENT_SECONDS = new TreatmentSeconds(10, 2);
    private static final int DEFAULT_POINTS_PER_DOSE = 2;
    private static final int DEFAULT_BEDS_PER_LEVEL = 2;
    private static final int DEFAULT_BED_RADIUS = 12;
    private static final List<Integer> DEFAULT_BOTTLES = List.of(2, 3, 4, 6, 8);
    private static final Stock DEFAULT_STOCK = new Stock(DEFAULT_BOTTLES, List.of(64, 64, 64, 64, 64), DEFAULT_BOTTLES, DEFAULT_BOTTLES);

    /** Nothing set. */
    public static final DoctorNumbers NONE = new DoctorNumbers(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty());

    /** Codec of the {@code doctor} object. */
    public static final Codec<DoctorNumbers> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            TreatmentSeconds.CODEC.optionalFieldOf("treatment_seconds").forGetter(DoctorNumbers::treatmentSeconds),
            Codec.intRange(1, MAX_POINTS_PER_DOSE).optionalFieldOf("points_per_dose").forGetter(DoctorNumbers::pointsPerDose),
            Codec.intRange(0, MAX_BEDS_PER_LEVEL).optionalFieldOf("beds_per_level").forGetter(DoctorNumbers::bedsPerLevel),
            Codec.intRange(0, MAX_BED_RADIUS).optionalFieldOf("bed_radius").forGetter(DoctorNumbers::bedRadius),
            Stock.CODEC.optionalFieldOf("stock_by_level").forGetter(DoctorNumbers::stockByLevel)
    ).apply(instance, DoctorNumbers::new));

    /**
     * How long one treatment takes, by the Doctor's skill.
     *
     * @param atSkill1   seconds at skill 1
     * @param atSkill100 seconds at skill 100
     */
    public record TreatmentSeconds(int atSkill1, int atSkill100) {

        private static final Codec<TreatmentSeconds> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.intRange(1, MAX_TREATMENT_SECONDS).fieldOf("at_skill_1").forGetter(TreatmentSeconds::atSkill1),
                Codec.intRange(1, MAX_TREATMENT_SECONDS).fieldOf("at_skill_100").forGetter(TreatmentSeconds::atSkill100)
        ).apply(instance, TreatmentSeconds::new));
    }

    /**
     * The most a Doctor holds, one number for each Infirmary level from 1 to {@value SettlementRules#MAX_LEVEL}.
     *
     * @param waterBottles        water bottles
     * @param kelp                kelp
     * @param healingPotions      Potions of Healing
     * @param regenerationPotions Potions of Regeneration
     */
    public record Stock(List<Integer> waterBottles, List<Integer> kelp, List<Integer> healingPotions, List<Integer> regenerationPotions) {

        private static final Codec<List<Integer>> BY_LEVEL = Codec.intRange(0, MAX_STOCK)
                .listOf(SettlementRules.MAX_LEVEL, SettlementRules.MAX_LEVEL);

        private static final Codec<Stock> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                BY_LEVEL.fieldOf("water_bottles").forGetter(Stock::waterBottles),
                BY_LEVEL.fieldOf("kelp").forGetter(Stock::kelp),
                BY_LEVEL.fieldOf("healing_potions").forGetter(Stock::healingPotions),
                BY_LEVEL.fieldOf("regeneration_potions").forGetter(Stock::regenerationPotions)
        ).apply(instance, Stock::new));
    }

    /**
     * @param job a job
     * @return the numbers its job file sets, {@link #NONE} without any
     */
    static DoctorNumbers of(Job job) {
        return JobBalancing.of(job).doctor().orElse(NONE);
    }

    /**
     * @return how long one treatment takes
     */
    public TreatmentSeconds treatmentSecondsOrDefault() {
        return treatmentSeconds.orElse(DEFAULT_TREATMENT_SECONDS);
    }

    /**
     * @return the health one dose gives
     */
    public int pointsPerDoseOrDefault() {
        return pointsPerDose.orElse(DEFAULT_POINTS_PER_DOSE);
    }

    /**
     * @return the beds per Infirmary level
     */
    public int bedsPerLevelOrDefault() {
        return bedsPerLevel.orElse(DEFAULT_BEDS_PER_LEVEL);
    }

    /**
     * @return how far from its Infirmary a bed can be bound, in blocks
     */
    public int bedRadiusOrDefault() {
        return bedRadius.orElse(DEFAULT_BED_RADIUS);
    }

    /**
     * @return the most a Doctor holds, by Infirmary level
     */
    public Stock stockByLevelOrDefault() {
        return stockByLevel.orElse(DEFAULT_STOCK);
    }

    /**
     * @param earlier the numbers of the files before
     * @return these numbers, with what they leave open taken from the earlier ones
     */
    DoctorNumbers over(DoctorNumbers earlier) {
        return new DoctorNumbers(treatmentSeconds.or(earlier::treatmentSeconds), pointsPerDose.or(earlier::pointsPerDose),
                bedsPerLevel.or(earlier::bedsPerLevel), bedRadius.or(earlier::bedRadius), stockByLevel.or(earlier::stockByLevel));
    }
}
