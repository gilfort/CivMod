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
 * @param possessions the points of what the settler owns, before the cap (nothing gives any yet)
 */
public record Luxury(long day, Set<HomePart> home, int possessions) {

    /** The highest score. */
    public static final int MAX = 10;

    /** A settler whose home was never looked at. */
    public static final Luxury START = new Luxury(-1, Set.of(), 0);

    /** For the save. */
    public static final Codec<Luxury> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.LONG.fieldOf("day").forGetter(Luxury::day),
            HomePart.CODEC.listOf().fieldOf("home").forGetter(luxury -> luxury.home().stream().sorted().toList()),
            Codec.INT.fieldOf("possessions").forGetter(Luxury::possessions)
    ).apply(instance, (Long day, List<HomePart> home, Integer possessions) -> new Luxury(day, Set.copyOf(home), possessions)));

    /**
     * @param today the day of the look
     * @param found what was found
     * @return the luxury with the home of that day
     */
    public Luxury withHome(long today, Set<HomePart> found) {
        return new Luxury(today, Set.copyOf(found), possessions);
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
