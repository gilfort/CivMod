package com.gilfort.civmod.enchanting;

import java.util.List;

import net.minecraft.util.RandomSource;

/**
 * What a book costs in XP points (vault {@code Jobs/Enchanter.md}): the vanilla points of the three levels an enchanting
 * table takes for its topmost offer, counted down from the offered level. Level 8 gives 57, 14 gives 93, 18 gives 126 and 30
 * gives 306. An offer below level 3 costs the points of the levels it has, counted down to level 0.
 * <p>
 * The skill of the Enchanter lowers that price: every skill level takes 0.75 % off, and the discount applies with a chance of
 * 65 %. At skill 100 the Enchanter pays 25 % of the price in 65 % of the cases and the whole price otherwise. The chance is
 * rolled once per book, the price is rounded up to whole points and is at least 1. Catch-up pays the mean instead of rolling.
 */
public final class BookPrice {

    /** How many levels the topmost offer of a table takes. */
    public static final int LEVELS_TAKEN = 3;

    /**
     * A stretch of the vanilla XP bar: from {@code firstLevel} on, going up one level needs {@code atFirstLevel} points, plus
     * {@code perLevel} more for every level above the first.
     */
    private record Band(int firstLevel, int atFirstLevel, int perLevel) {
    }

    /** The bands of the vanilla bar, the highest first. */
    private static final List<Band> BANDS = List.of(new Band(30, 112, 9), new Band(15, 37, 5), new Band(0, 7, 2));

    /** The highest skill level, which the discount counts up to. */
    private static final int MAX_SKILL = 100;
    /** The discount of one skill level in hundredths of a percent (0.75 %). */
    private static final int DISCOUNT_PER_LEVEL = 75;
    /** Hundredths of a percent that make the whole price. */
    private static final int WHOLE = 10_000;
    /** The chance that the discount applies, in percent. */
    private static final int CHANCE_PERCENT = 65;
    /** The chance is rolled against a number from 0 to this minus 1, so that it reads as a percentage. */
    private static final int PERCENT_ROLL_BOUND = 100;
    /** Mixed into the seed of a round so that the roll of the discount is not the roll of the table. */
    private static final long ROLL_SALT = 0x9E3779B97F4A7C15L;

    private BookPrice() {
    }

    /**
     * @param offeredLevel the level of the offer (1 or more)
     * @return the vanilla points of {@value #LEVELS_TAKEN} levels counted down from it
     */
    public static int points(int offeredLevel) {
        int total = 0;
        for (int level = Math.max(0, offeredLevel - LEVELS_TAKEN); level < offeredLevel; level++) {
            total += pointsToNextLevel(level);
        }
        return total;
    }

    /** The points the vanilla XP bar needs to go from this level to the next. */
    private static int pointsToNextLevel(int level) {
        Band band = BANDS.stream().filter(candidate -> level >= candidate.firstLevel()).findFirst().orElseThrow();
        return band.atFirstLevel() + (level - band.firstLevel()) * band.perLevel();
    }

    /**
     * Rolls the price of a book once.
     *
     * @param points the price before the skill, from {@link #points}
     * @param skill  the settler's skill level in the Enchanter
     * @param seed   the seed of the round (the same seed rolls the same price)
     * @return the whole price in a failed roll, the discounted price in a successful one
     */
    public static int rolled(int points, int skill, long seed) {
        boolean success = RandomSource.create(seed ^ ROLL_SALT).nextInt(PERCENT_ROLL_BOUND) < CHANCE_PERCENT;
        return success ? discounted(points, skill) : points;
    }

    /**
     * @param points the price before the skill
     * @param skill  the settler's skill level in the Enchanter
     * @return the price in a successful roll: 0.75 % off per level, rounded up, at least 1
     */
    public static int discounted(int points, int skill) {
        long left = WHOLE - (long) DISCOUNT_PER_LEVEL * Math.clamp(skill, 0, MAX_SKILL);
        return atLeastOne(Math.ceilDiv(points * left, WHOLE), points);
    }

    /**
     * @param points the price before the skill
     * @param skill  the settler's skill level in the Enchanter
     * @return the mean price, {@code points * (1 - 0.65 * 0.0075 * skill)}, rounded up, at least 1
     */
    public static int mean(int points, int skill) {
        long left = (long) WHOLE * 100 - (long) CHANCE_PERCENT * DISCOUNT_PER_LEVEL * Math.clamp(skill, 0, MAX_SKILL);
        return atLeastOne(Math.ceilDiv(points * left, WHOLE * 100L), points);
    }

    private static int atLeastOne(long price, int points) {
        return (int) Math.max(1, Math.min(price, points));
    }
}
