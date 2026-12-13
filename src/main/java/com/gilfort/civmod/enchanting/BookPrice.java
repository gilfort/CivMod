package com.gilfort.civmod.enchanting;

import java.util.List;

/**
 * What a book costs in XP points (vault {@code Jobs/Enchanter.md}): the vanilla points of the three levels an enchanting
 * table takes for its topmost offer, counted down from the offered level. Level 8 gives 57, 14 gives 93, 18 gives 126 and 30
 * gives 306. An offer below level 3 costs the points of the levels it has, counted down to level 0.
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
}
