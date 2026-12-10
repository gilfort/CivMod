package com.gilfort.civmod.origin;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.job.SettlerSkills;

import net.minecraft.util.RandomSource;

/**
 * What a child born in a settlement takes from its parents (vault {@code Systems/Children.md}): plain decisions from what the
 * parents are, used by {@link Origins#assignBorn}.
 */
final class Inheritance {

    /** The need tier of the parents from which a child's disposition is at least 2. */
    private static final int MIDDLE_TIER = 3;
    /** The need tier of the parents from which a child's disposition is at least 3. */
    private static final int HIGH_TIER = 4;
    /** The lowest disposition of a child of parents at {@link #MIDDLE_TIER}. */
    private static final int MIDDLE_TIER_DISPOSITION = 2;
    /** The lowest disposition of a child of parents at {@link #HIGH_TIER}. */
    private static final int HIGH_TIER_DISPOSITION = 3;

    private Inheritance() {
    }

    /**
     * The natural disposition of a child, better the better its parents live: from 1, 2 or 3 up to the highest, by the average of
     * their need tiers with a half tier rounded up.
     *
     * @param motherTier the mother's need tier
     * @param fatherTier the father's need tier
     * @param random     the random source of the birth
     * @return the disposition
     */
    static int disposition(int motherTier, int fatherTier, RandomSource random) {
        int tier = (motherTier + fatherTier + 1) / 2;
        int lowest = tier >= HIGH_TIER ? HIGH_TIER_DISPOSITION
                : tier >= MIDDLE_TIER ? MIDDLE_TIER_DISPOSITION : Lineage.MIN_DISPOSITION;
        return lowest + random.nextInt(Lineage.MAX_DISPOSITION - lowest + 1);
    }

    /**
     * The Job a child inherits a talent for: the highest one of a parent picked at random, a tie also picked at random. A parent
     * that has never trained a Job leaves the other's.
     *
     * @param mother the mother's skills
     * @param father the father's skills
     * @param random the random source of the birth
     * @return the Job, empty if neither parent has trained one
     */
    static Optional<Job> talent(SettlerSkills mother, SettlerSkills father, RandomSource random) {
        List<List<Job>> trained = Stream.of(mother, father).map(SettlerSkills::highestTrained).filter(jobs -> !jobs.isEmpty()).toList();
        if (trained.isEmpty()) {
            return Optional.empty();
        }
        List<Job> jobs = trained.get(random.nextInt(trained.size()));
        return Optional.of(jobs.get(random.nextInt(jobs.size())));
    }

    /**
     * A son takes his father's surname, a daughter her mother's, unchanged; without one the other parent's counts. A name that
     * the child's gender cannot carry counts as none, and with none the rules of its race roll one.
     *
     * @param gender the child's gender
     * @param mother the mother's origin, empty for a mother without one
     * @param father the father's origin, empty for a father without one
     * @param race   the child's race definition
     * @param names  the first names of the configured name culture
     * @param random the random source of the birth
     * @return the child's surname
     */
    static SettlerName.Surname surname(Gender gender, Optional<SettlerOrigin> mother, Optional<SettlerOrigin> father, RaceDefinition race,
            RaceDefinition.NameList names, RandomSource random) {
        Optional<SettlerOrigin> first = gender == Gender.MALE ? father : mother;
        Optional<SettlerOrigin> second = gender == Gender.MALE ? mother : father;
        return Stream.of(first, second)
                .flatMap(origin -> origin.flatMap(SettlerOrigin::name).map(SettlerName::surname).stream())
                .filter(surname -> surname.type() != SurnameType.NONE && surname.type().allows(gender))
                .findFirst()
                .orElseGet(() -> rolled(gender, mother, father, race, names, random));
    }

    /** A rolled surname; a patronymic or matronymic is made from the name of the real parent. */
    private static SettlerName.Surname rolled(Gender gender, Optional<SettlerOrigin> mother, Optional<SettlerOrigin> father,
            RaceDefinition race, RaceDefinition.NameList names, RandomSource random) {
        SettlerName.Surname surname = OriginRoller.rollSurname(race, names, gender, Optional.empty(), Place.born(), random);
        Optional<SettlerOrigin> namesake = switch (surname.type()) {
            case PATRONYMIC -> father;
            case MATRONYMIC -> mother;
            case TRADE, PLACE, TRAIT, CLAN, NONE -> Optional.empty();
        };
        return namesake.flatMap(SettlerOrigin::name)
                .map(name -> new SettlerName.Surname(surname.type(), name.first(), Optional.empty()))
                .orElse(surname);
    }
}
