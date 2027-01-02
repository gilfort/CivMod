package com.gilfort.civmod.npc;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.origin.SettlerOrigin;

import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;

/**
 * Which skin of the pool a settler draws when it appears, is born and grows up (vault {@code Systems/Look.md}). Every draw is
 * uniform. It is made once and the id is saved, so a pool that grows changes nobody.
 */
public final class SkinDraw {

    private SkinDraw() {
    }

    /**
     * Gives a settler that arrives as an adult its skin. Call it after its race and origin are set.
     *
     * @param settler the new settler
     * @param random  decides which skin
     */
    public static void dress(Settler settler, RandomSource random) {
        settler.setSkin(adult(settler.getRace(), gender(settler), random));
    }

    /**
     * Gives a newborn its skin. Call it after its race and origin are set.
     */
    static void dressChild(Settler child, Settler mother, Settler father, RandomSource random) {
        child.setSkin(child(child.getRace(), gender(child), List.of(mother.getSkin(), father.getSkin()), random));
    }

    /**
     * A boy growing up draws again among the skins of his type that fit a young man, so he may get a beard. A girl keeps her
     * skin, and so does a boy whose skin no pack defines: its type is not known.
     */
    static void growUp(Settler settler, RandomSource random) {
        Optional<Gender> gender = gender(settler);
        if (!gender.equals(Optional.of(Gender.MALE))) {
            return;
        }
        SettlerSkins.entry(settler.getSkin()).ifPresent(current -> {
            List<Identifier> grown = matching(skin -> skin.race().equals(settler.getRace()) && skin.type().equals(current.type())
                    && skin.fits(gender) && !skin.elder());
            if (!grown.isEmpty()) {
                settler.setSkin(any(grown, random));
            }
        });
    }

    /**
     * @param race   the settler's race
     * @param gender its gender, empty if it has none
     * @param random decides which skin
     * @return a skin of the race that fits the gender; without one any skin, with a log line
     */
    public static Identifier adult(Identifier race, Optional<Gender> gender, RandomSource random) {
        List<Identifier> fitting = matching(skin -> skin.race().equals(race) && skin.fits(gender));
        if (!fitting.isEmpty()) {
            return any(fitting, random);
        }
        return anyOfRace(race, skin -> true, random);
    }

    /**
     * @param race    the child's race
     * @param gender  its gender, empty if it has none
     * @param parents the skin ids of its parents
     * @param random  decides whose skin type it takes and which skin
     * @return a skin without beard and grey hair, of the type of one parent; any such skin if that type has none
     */
    public static Identifier child(Identifier race, Optional<Gender> gender, List<Identifier> parents, RandomSource random) {
        Predicate<SkinEntry> young = skin -> !skin.beard() && !skin.elder();
        List<Identifier> fitting = matching(skin -> skin.race().equals(race) && skin.fits(gender) && young.test(skin));
        if (fitting.isEmpty()) {
            return anyOfRace(race, young, random);
        }
        List<Identifier> types = parents.stream().flatMap(parent -> SettlerSkins.entry(parent).stream()).map(SkinEntry::type).toList();
        if (types.isEmpty()) {
            return any(fitting, random);
        }
        Identifier type = types.get(random.nextInt(types.size()));
        List<Identifier> ofType = fitting.stream().filter(id -> SettlerSkins.pool().get(id).type().equals(type)).toList();
        return any(ofType.isEmpty() ? fitting : ofType, random);
    }

    /** No skin fits: takes one of the race, preferably a wanted one, else any skin of the pool. */
    private static Identifier anyOfRace(Identifier race, Predicate<SkinEntry> wanted, RandomSource random) {
        SettlerSkins.warnOnce("no fit " + race, "The skin pool has no skin that fits every settler of race " + race + "; taking another");
        List<Identifier> ofRace = matching(skin -> skin.race().equals(race));
        List<Identifier> preferred = matching(skin -> skin.race().equals(race) && wanted.test(skin));
        if (!preferred.isEmpty()) {
            return any(preferred, random);
        }
        if (!ofRace.isEmpty()) {
            return any(ofRace, random);
        }
        List<Identifier> all = matching(wanted);
        return all.isEmpty() ? SettlerSkins.BASE : any(all, random);
    }

    private static List<Identifier> matching(Predicate<SkinEntry> filter) {
        return SettlerSkins.pool().entrySet().stream().filter(skin -> filter.test(skin.getValue())).map(Map.Entry::getKey).toList();
    }

    private static Identifier any(List<Identifier> skins, RandomSource random) {
        return skins.get(random.nextInt(skins.size()));
    }

    private static Optional<Gender> gender(Settler settler) {
        return settler.getPast().origin().map(SettlerOrigin::gender);
    }
}
