package com.gilfort.civmod.luxury;

import java.util.List;
import java.util.Set;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * The luxury of a settler (vault {@code Systems/Needs.md}), saved with it: the two parts of its score. The home part is what
 * was found around its bed at the last wake-up; the possession part counts at once when it changes.
 *
 * @param day         the day the home was looked at, -1 before the first time
 * @param home        the parts found around its own bed, empty without one
 * @param possessions the points of the luxury slots, before the cap ({@link LuxuryPossessions})
 * @param aged        the day the items in the luxury slots last lost days, -1 before the first time
 */
public record Luxury(long day, Set<HomePart> home, int possessions, long aged) {

    /** The saved name of {@link #aged}: a dead settler is saved without it, so the days it lies dead do not count. */
    public static final String AGED = "aged";

    /** The highest score. */
    public static final int MAX = 10;

    /** A settler whose home was never looked at. */
    public static final Luxury START = new Luxury(-1, Set.of(), 0, -1);

    /** For the save. */
    public static final Codec<Luxury> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.LONG.fieldOf("day").forGetter(Luxury::day),
            HomePart.CODEC.listOf().fieldOf("home").forGetter(luxury -> luxury.home().stream().sorted().toList()),
            Codec.INT.fieldOf("possessions").forGetter(Luxury::possessions),
            Codec.LONG.optionalFieldOf(AGED, -1L).forGetter(Luxury::aged)
    ).apply(instance, (Long day, List<HomePart> home, Integer possessions, Long aged) -> new Luxury(day, Set.copyOf(home), possessions, aged)));

    /**
     * @param today the day of the look
     * @param found what was found
     * @return the luxury with the home of that day
     */
    public Luxury withHome(long today, Set<HomePart> found) {
        return new Luxury(today, Set.copyOf(found), possessions, aged);
    }

    /**
     * @param points the points of the luxury slots now
     * @return the luxury with those possessions
     */
    public Luxury withPossessions(int points) {
        return new Luxury(day, home, points, aged);
    }

    /**
     * @param today the day the items lost their days
     * @return the luxury with that day noted
     */
    public Luxury agedOn(long today) {
        return new Luxury(day, home, possessions, today);
    }

    /**
     * @param rules the rules
     * @return the points of the home part, at most the home cap
     */
    public int homePoints(LuxuryRules rules) {
        return Math.min(rules.homeCap(), home.stream().mapToInt(rules::points).sum());
    }

    /**
     * @param rules the rules
     * @return the score: both parts, each at most its cap, together at most {@link #MAX}
     */
    public int score(LuxuryRules rules) {
        return Math.min(MAX, homePoints(rules) + Math.min(rules.possessionsCap(), possessions));
    }
}
