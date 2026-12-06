package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * The numbers of the Undertaker that a datapack can set in its job file ({@code undertaker} in
 * {@code civmod_jobs/<job>.json}, see {@link JobBalancing}). A later file replaces what it names: one number, or a whole
 * {@code keep_chance}, {@code speed_bonus_percent} or {@code extra_hearts} object. The EXP of a recovery, burial or revival is
 * the job's {@code base_exp} times the JobBlock level.
 * <p>
 * Every "per level" number counts the settler's skill level from 1 to 100, not the level of the Mortuary.
 *
 * @param ceremonySeconds  how long the ceremony takes at every level ({@code ceremony_seconds})
 * @param keepChance       the chance to keep a Totem of Undying at a revival ({@code keep_chance})
 * @param speedBonusPercent the walking speed bonus while it fetches or carries a dead settler ({@code speed_bonus_percent})
 * @param extraHearts      the extra hearts it gets as absorption on that trip ({@code extra_hearts})
 * @param gravestoneStock  how many Gravestones it keeps in stock ({@code gravestone_stock})
 */
public record UndertakerNumbers(Optional<Integer> ceremonySeconds, Optional<KeepChance> keepChance, Optional<BySkill> speedBonusPercent,
        Optional<BySkill> extraHearts, Optional<Integer> gravestoneStock) {

    /** The longest ceremony a file can set, in seconds. */
    private static final int MAX_CEREMONY_SECONDS = 600;
    /** The most Gravestones a file can let the Undertaker keep: one stack. */
    private static final int MAX_GRAVESTONE_STOCK = 64;
    /** The greatest speed bonus a file can set, in percent. */
    private static final double MAX_SPEED_BONUS_PERCENT = 500.0;
    /** The most extra hearts a file can set. */
    private static final double MAX_EXTRA_HEARTS = 100.0;
    /** A chance cannot go above this, in percent. */
    private static final double MAX_PERCENT = 100.0;

    private static final int DEFAULT_CEREMONY_SECONDS = 30;
    private static final KeepChance DEFAULT_KEEP_CHANCE = new KeepChance(0.25, 25.0);
    private static final BySkill DEFAULT_SPEED_BONUS_PERCENT = new BySkill(10.0, 40.0);
    private static final BySkill DEFAULT_EXTRA_HEARTS = new BySkill(4.0, 10.0);
    private static final int DEFAULT_GRAVESTONE_STOCK = 2;

    /** Nothing set. */
    public static final UndertakerNumbers NONE = new UndertakerNumbers(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            Optional.empty());

    /** Codec of the {@code undertaker} object. */
    public static final Codec<UndertakerNumbers> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.intRange(1, MAX_CEREMONY_SECONDS).optionalFieldOf("ceremony_seconds").forGetter(UndertakerNumbers::ceremonySeconds),
            KeepChance.CODEC.optionalFieldOf("keep_chance").forGetter(UndertakerNumbers::keepChance),
            BySkill.codec(MAX_SPEED_BONUS_PERCENT).optionalFieldOf("speed_bonus_percent").forGetter(UndertakerNumbers::speedBonusPercent),
            BySkill.codec(MAX_EXTRA_HEARTS).optionalFieldOf("extra_hearts").forGetter(UndertakerNumbers::extraHearts),
            Codec.intRange(0, MAX_GRAVESTONE_STOCK).optionalFieldOf("gravestone_stock").forGetter(UndertakerNumbers::gravestoneStock)
    ).apply(instance, UndertakerNumbers::new));

    /**
     * The chance to keep a Totem: it grows with the skill level up to a cap.
     *
     * @param percentPerLevel the percent each skill level adds ({@code percent_per_level})
     * @param maxPercent      the most the chance reaches ({@code max_percent})
     */
    public record KeepChance(double percentPerLevel, double maxPercent) {

        private static final Codec<KeepChance> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.doubleRange(0.0, MAX_PERCENT).fieldOf("percent_per_level").forGetter(KeepChance::percentPerLevel),
                Codec.doubleRange(0.0, MAX_PERCENT).fieldOf("max_percent").forGetter(KeepChance::maxPercent)
        ).apply(instance, KeepChance::new));
    }

    /**
     * A number that grows linearly with the skill level.
     *
     * @param atSkill1   the number at skill 1
     * @param atSkill100 the number at skill 100
     */
    public record BySkill(double atSkill1, double atSkill100) {

        private static Codec<BySkill> codec(double max) {
            return RecordCodecBuilder.create(instance -> instance.group(
                    Codec.doubleRange(0.0, max).fieldOf("at_skill_1").forGetter(BySkill::atSkill1),
                    Codec.doubleRange(0.0, max).fieldOf("at_skill_100").forGetter(BySkill::atSkill100)
            ).apply(instance, BySkill::new));
        }
    }

    /**
     * @param job a job
     * @return the numbers its job file sets, {@link #NONE} without any
     */
    static UndertakerNumbers of(Job job) {
        return JobBalancing.of(job).undertaker().orElse(NONE);
    }

    /**
     * @return how long the ceremony takes, in seconds
     */
    public int ceremonySecondsOrDefault() {
        return ceremonySeconds.orElse(DEFAULT_CEREMONY_SECONDS);
    }

    /**
     * @return the chance to keep a Totem
     */
    public KeepChance keepChanceOrDefault() {
        return keepChance.orElse(DEFAULT_KEEP_CHANCE);
    }

    /**
     * @return the walking speed bonus in percent by skill
     */
    public BySkill speedBonusPercentOrDefault() {
        return speedBonusPercent.orElse(DEFAULT_SPEED_BONUS_PERCENT);
    }

    /**
     * @return the extra hearts by skill
     */
    public BySkill extraHeartsOrDefault() {
        return extraHearts.orElse(DEFAULT_EXTRA_HEARTS);
    }

    /**
     * @return how many Gravestones the Undertaker keeps in stock
     */
    public int gravestoneStockOrDefault() {
        return gravestoneStock.orElse(DEFAULT_GRAVESTONE_STOCK);
    }

    /**
     * @param earlier the numbers of the files before
     * @return these numbers, with what they leave open taken from the earlier ones
     */
    UndertakerNumbers over(UndertakerNumbers earlier) {
        return new UndertakerNumbers(ceremonySeconds.or(earlier::ceremonySeconds), keepChance.or(earlier::keepChance),
                speedBonusPercent.or(earlier::speedBonusPercent), extraHearts.or(earlier::extraHearts),
                gravestoneStock.or(earlier::gravestoneStock));
    }
}
