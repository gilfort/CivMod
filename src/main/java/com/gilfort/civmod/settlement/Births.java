package com.gilfort.civmod.settlement;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.Codec;

import net.minecraft.core.UUIDUtil;

/**
 * Every settler born in a dimension (vault {@code Systems/Children.md}): its parents and what is left of its childhood, by the
 * child's UUID. It lives with the dimension and not with the child or a settlement, because it is asked while the child is
 * unloaded or homeless. A record stays once the child has grown up, so relatives are known for good.
 */
public final class Births {

    static final Codec<Map<UUID, Birth>> CODEC = Codec.unboundedMap(UUIDUtil.STRING_CODEC, Birth.CODEC);

    private final Map<UUID, Birth> births = new HashMap<>();
    private final Runnable changed;

    Births(Runnable changed) {
        this.changed = changed;
    }

    void load(Map<UUID, Birth> saved) {
        births.putAll(saved);
    }

    Map<UUID, Birth> saved() {
        return Map.copyOf(births);
    }

    void clear() {
        births.clear();
    }

    /**
     * Records a newborn.
     *
     * @param child         the child's UUID
     * @param mother        the mother's UUID
     * @param father        the father's UUID
     * @param childhoodDays the mornings it has to count until it has grown up
     * @param day           the day of the birth, whose morning does not count
     */
    public void add(UUID child, UUID mother, UUID father, int childhoodDays, long day) {
        births.put(child, new Birth(mother, father, childhoodDays, day, false));
        changed.run();
    }

    /**
     * @param settler a settler UUID
     * @return its birth, empty for a settler that was not born here
     */
    public Optional<Birth> of(UUID settler) {
        return Optional.ofNullable(births.get(settler));
    }

    /**
     * @param settler a settler UUID
     * @return whether it is a child
     */
    public boolean isChild(UUID settler) {
        return of(settler).filter(Birth::growing).isPresent();
    }

    /**
     * @param parent a settler UUID
     * @return the settlers born to it, grown, growing and dead ones
     */
    public List<UUID> childrenOf(UUID parent) {
        return births.entrySet().stream().filter(entry -> entry.getValue().hasParent(parent)).map(Map.Entry::getKey).toList();
    }

    /**
     * @param parent a settler UUID
     * @return whether it has a living child that has not grown up
     */
    public boolean hasGrowingChild(UUID parent) {
        return childrenOf(parent).stream().map(births::get).anyMatch(birth -> birth.growing() && !birth.dead());
    }

    /**
     * @param first  a settler UUID
     * @param second another settler UUID
     * @return whether both have a mother or a father in common (half siblings are siblings)
     */
    private boolean siblings(UUID first, UUID second) {
        Optional<Birth> one = of(first);
        Optional<Birth> other = of(second);
        return one.isPresent() && other.isPresent()
                && (other.get().hasParent(one.get().mother()) || other.get().hasParent(one.get().father()));
    }

    /**
     * @param first  a settler UUID
     * @param second another settler UUID
     * @return whether they are parent and child, or siblings: such a pair is never a couple
     */
    boolean related(UUID first, UUID second) {
        return of(first).filter(birth -> birth.hasParent(second)).isPresent()
                || of(second).filter(birth -> birth.hasParent(first)).isPresent()
                || siblings(first, second);
    }

    /**
     * Counts a morning of a child's childhood. A day counts once.
     *
     * @param child a settler UUID
     * @param day   the day of the morning
     * @return whether the child grew up with this morning
     */
    public boolean countMorning(UUID child, long day) {
        Birth birth = births.get(child);
        if (birth == null || !birth.growing() || day <= birth.countedDay()) {
            return false;
        }
        Birth counted = birth.counted(day);
        births.put(child, counted);
        changed.run();
        return !counted.growing();
    }

    /**
     * @param settler a settler UUID that died; nothing happens if it was not born here
     */
    public void died(UUID settler) {
        setDead(settler, true);
    }

    /**
     * @param settler a settler UUID that was brought back; nothing happens if it was not born here
     */
    public void revived(UUID settler) {
        setDead(settler, false);
    }

    private void setDead(UUID child, boolean dead) {
        Birth birth = births.get(child);
        if (birth != null && birth.dead() != dead) {
            births.put(child, birth.withDead(dead));
            changed.run();
        }
    }
}
