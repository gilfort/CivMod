package com.gilfort.civmod.job;

import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * The numbers of the Doctor that a datapack can set in its job file ({@code doctor} in {@code civmod_jobs/<job>.json}, see
 * {@link JobBalancing}). A later file replaces what it names: one number, or a whole {@code treatment_seconds} or
 * {@code stock_per_level} object. The EXP per healed health point is the job's {@code base_exp}.
 *
 * @param treatmentSeconds how long one treatment takes ({@code treatment_seconds})
 * @param pointsPerDose    the health one dose of water bottle and kelp gives ({@code points_per_dose})
 * @param bedsPerLevel     the beds an Infirmary takes per level ({@code beds_per_level})
 * @param stockPerLevel    what a Doctor holds per level of its Infirmary ({@code stock_per_level})
 */
public record DoctorNumbers(Optional<TreatmentSeconds> treatmentSeconds, Optional<Integer> pointsPerDose, Optional<Integer> bedsPerLevel,
        Optional<Stock> stockPerLevel) {

    /** The longest treatment a file can set, in seconds. */
    private static final int MAX_TREATMENT_SECONDS = 600;
    /** The most health a dose can give. */
    private static final int MAX_POINTS_PER_DOSE = 1000;
    /** The most beds a level can add. */
    private static final int MAX_BEDS_PER_LEVEL = 16;
    /** The most of one item a level can add to the stock. */
    private static final int MAX_STOCK_PER_LEVEL = 64;

    private static final TreatmentSeconds DEFAULT_TREATMENT_SECONDS = new TreatmentSeconds(10, 2);
    private static final int DEFAULT_POINTS_PER_DOSE = 2;
    private static final int DEFAULT_BEDS_PER_LEVEL = 2;
    private static final Stock DEFAULT_STOCK_PER_LEVEL = new Stock(8, 8, 4, 4);

    /** Nothing set. */
    public static final DoctorNumbers NONE = new DoctorNumbers(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());

    /** Codec of the {@code doctor} object. */
    public static final Codec<DoctorNumbers> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            TreatmentSeconds.CODEC.optionalFieldOf("treatment_seconds").forGetter(DoctorNumbers::treatmentSeconds),
            Codec.intRange(1, MAX_POINTS_PER_DOSE).optionalFieldOf("points_per_dose").forGetter(DoctorNumbers::pointsPerDose),
            Codec.intRange(0, MAX_BEDS_PER_LEVEL).optionalFieldOf("beds_per_level").forGetter(DoctorNumbers::bedsPerLevel),
            Stock.CODEC.optionalFieldOf("stock_per_level").forGetter(DoctorNumbers::stockPerLevel)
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
     * What a Doctor holds per level of its Infirmary.
     *
     * @param waterBottles        water bottles
     * @param kelp                kelp
     * @param healingPotions      Potions of Healing
     * @param regenerationPotions Potions of Regeneration
     */
    public record Stock(int waterBottles, int kelp, int healingPotions, int regenerationPotions) {

        private static final Codec<Stock> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.intRange(0, MAX_STOCK_PER_LEVEL).fieldOf("water_bottles").forGetter(Stock::waterBottles),
                Codec.intRange(0, MAX_STOCK_PER_LEVEL).fieldOf("kelp").forGetter(Stock::kelp),
                Codec.intRange(0, MAX_STOCK_PER_LEVEL).fieldOf("healing_potions").forGetter(Stock::healingPotions),
                Codec.intRange(0, MAX_STOCK_PER_LEVEL).fieldOf("regeneration_potions").forGetter(Stock::regenerationPotions)
        ).apply(instance, Stock::new));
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
     * @return the stock per Infirmary level
     */
    public Stock stockPerLevelOrDefault() {
        return stockPerLevel.orElse(DEFAULT_STOCK_PER_LEVEL);
    }

    /**
     * @param earlier the numbers of the files before
     * @return these numbers, with what they leave open taken from the earlier ones
     */
    DoctorNumbers over(DoctorNumbers earlier) {
        return new DoctorNumbers(treatmentSeconds.or(earlier::treatmentSeconds), pointsPerDose.or(earlier::pointsPerDose),
                bedsPerLevel.or(earlier::bedsPerLevel), stockPerLevel.or(earlier::stockPerLevel));
    }
}
