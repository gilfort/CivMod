package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.npc.ThreatRules;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;

/**
 * The plain rules of the Doctor (vault {@code Jobs/Doctor.md}, spec #368): the injury classes, what a potion adds to the
 * heal pool, how long a treatment takes and how much it hands out, which treatment a patient gets and what it pays. They
 * read and change nothing in the world. The numbers a datapack can set ({@link DoctorNumbers}) come in as parameters.
 */
final class TreatmentRules {

    /** How badly a patient is hurt. */
    enum Injury {
        MINOR, NORMAL, SEVERE
    }

    /** Where the points of one treatment come from. */
    enum Source {
        /** A water bottle and kelp. */
        DOSE,
        /** The heal pool of the Infirmary. */
        POOL
    }

    /** What happens to a patient. */
    enum Treatment {
        /** Doses of water and kelp, standing. */
        DOSES_STANDING,
        /** Points of the pool, standing. */
        POOL_STANDING,
        /** A bed of the Infirmary, with doses of water and kelp. */
        BED_WITH_DOSES,
        /** A bed of the Infirmary, with points of the pool. */
        BED_WITH_POOL,
        /** A bed of the Infirmary, without material. */
        BED_REST,
        /** The patient's own bed, untreated. */
        OWN_BED,
        /** Sent home to heal by itself. */
        HOME
    }

    /**
     * What the Doctor has for a patient.
     *
     * @param freeBed      whether a bed of the Infirmary is free
     * @param waterAndKelp whether it has a water bottle and kelp
     * @param poolPoints   the points in the heal pool
     * @param potions      whether it has a potion it can open for the pool
     */
    record Means(boolean freeBed, boolean waterAndKelp, int poolPoints, boolean potions) {

        /** Whether the pool can give: it holds points or there is a potion to open. */
        private boolean hasPool() {
            return poolPoints > 0 || potions;
        }
    }

    /** The health Instant Health gives at its first level; each level doubles it, as in vanilla. */
    private static final int INSTANT_HEALTH_POINTS = 4;
    /** The ticks between two heals of Regeneration at its first level; each level halves them, as in vanilla. */
    private static final int REGENERATION_INTERVAL_TICKS = 50;
    /** The points one treatment hands out of the pool before the skill adds to it. */
    private static final int POOL_BASE_POINTS = 2;
    /** Every this many skill levels add one point to a treatment from the pool. */
    private static final int SKILL_LEVELS_PER_POOL_POINT = 10;

    private TreatmentRules() {
    }

    /**
     * @param health    the current health
     * @param maxHealth the maximum health
     * @return the class of the injury, empty at full health. Both edges are strict: of 20, 17 is minor and 16 is not
     *         ({@link ThreatRules#isMinor}), 6 is normal and 5 severe ({@link ThreatRules#isSevere})
     */
    static Optional<Injury> injury(float health, float maxHealth) {
        if (health >= maxHealth) {
            return Optional.empty();
        }
        if (ThreatRules.isSevere(health, maxHealth)) {
            return Optional.of(Injury.SEVERE);
        }
        return Optional.of(ThreatRules.isMinor(health, maxHealth) ? Injury.MINOR : Injury.NORMAL);
    }

    /**
     * What a potion adds to the heal pool, read from its effects so that modded and extended potions count: the health
     * Instant Health restores and the number of heals Regeneration makes over its duration. Absurd amplifiers wrap as they
     * do when the potion is drunk.
     *
     * @param potion an item stack
     * @return its points; 0 for anything but a drinkable potion and for a potion without these effects
     */
    static int healValue(ItemStack potion) {
        if (!potion.is(Items.POTION)) {
            return 0;
        }
        int value = 0;
        for (MobEffectInstance effect : potion.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY).getAllEffects()) {
            if (effect.is(MobEffects.INSTANT_HEALTH)) {
                value += Math.max(INSTANT_HEALTH_POINTS << effect.getAmplifier(), 0);
            } else if (effect.is(MobEffects.REGENERATION)) {
                int interval = Math.max(REGENERATION_INTERVAL_TICKS >> effect.getAmplifier(), 1);
                value += Math.max(effect.getDuration() / interval, 0);
            }
        }
        return value;
    }

    /**
     * @param skill   the Doctor's skill level
     * @param seconds the times at the lowest and the highest skill level
     * @return how long one treatment takes, in ticks, linear between the two times
     */
    static int treatmentTicks(int skill, DoctorNumbers.TreatmentSeconds seconds) {
        float progress = Mth.inverseLerp(skill, SettlerSkills.Skill.START.level(), SkillRules.MAX_LEVEL);
        return Math.round(Mth.lerp(progress, seconds.atSkill1(), seconds.atSkill100()) * SharedConstants.TICKS_PER_SECOND);
    }

    /**
     * @param source        where the points come from
     * @param skill         the Doctor's skill level
     * @param pointsPerDose the health one dose gives
     * @return the most health one treatment hands out: a dose gives the same at every skill, the pool 2 plus a point for
     *         every 10 skill levels
     */
    static int treatmentPoints(Source source, int skill, int pointsPerDose) {
        return switch (source) {
            case DOSE -> pointsPerDose;
            case POOL -> POOL_BASE_POINTS + skill / SKILL_LEVELS_PER_POOL_POINT;
        };
    }

    /**
     * The treatment by order of cost, the cheapest that works first.
     *
     * @param injury how badly the patient is hurt
     * @param means  what the Doctor has
     * @return what happens to the patient. A severe patient with a free bed gets it also without material; without a bed
     *         it gets the pool standing and is classed again from there
     */
    static Treatment treatment(Injury injury, Means means) {
        return switch (injury) {
            case MINOR -> minor(means);
            case NORMAL -> normal(means);
            case SEVERE -> severe(means);
        };
    }

    private static Treatment minor(Means means) {
        if (means.waterAndKelp()) {
            return Treatment.DOSES_STANDING;
        }
        return means.hasPool() ? Treatment.POOL_STANDING : Treatment.HOME;
    }

    private static Treatment normal(Means means) {
        if (means.freeBed() && means.waterAndKelp()) {
            return Treatment.BED_WITH_DOSES;
        }
        if (means.hasPool()) {
            return Treatment.POOL_STANDING;
        }
        return means.freeBed() ? Treatment.BED_REST : Treatment.HOME;
    }

    private static Treatment severe(Means means) {
        if (means.freeBed()) {
            return means.hasPool() ? Treatment.BED_WITH_POOL : Treatment.BED_REST;
        }
        return means.hasPool() ? Treatment.POOL_STANDING : Treatment.OWN_BED;
    }

    /**
     * @param injury    how badly the patient is treated as hurt
     * @param health    its current health, below the maximum
     * @param maxHealth its maximum health
     * @return the points a treatment may still give it, rounded up: up to full health, for a severe injury only until it
     *         is no longer severe ({@link ThreatRules#isSevere}), from where the patient is classed again
     */
    static int pointsNeeded(Injury injury, float health, float maxHealth) {
        float goal = injury == Injury.SEVERE ? ThreatRules.severeBelow(maxHealth) : maxHealth;
        return Mth.ceil(goal - health);
    }

    /**
     * @param healedPoints  the health points really moved to a patient
     * @param baseExp       the EXP per point on a level 1 Infirmary ({@code base_exp})
     * @param jobBlockLevel the level of the Infirmary
     * @return the EXP of the Doctor
     */
    static int exp(int healedPoints, int baseExp, int jobBlockLevel) {
        return healedPoints * baseExp * jobBlockLevel;
    }
}
