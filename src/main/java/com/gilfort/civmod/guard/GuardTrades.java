package com.gilfort.civmod.guard;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;

/**
 * The Control trades a Guard made on one calendar day; saved with the Guard, so a restart does not give the trades of the day
 * out again. As for {@link Control} the day is kept with them and nothing has to run at the day change. Immutable.
 *
 * @param day      the calendar day they are from
 * @param settlers how often the Guard traded with each settler on it
 */
public record GuardTrades(long day, Map<UUID, Integer> settlers) {

    /** No trade yet. */
    public static final GuardTrades NONE = new GuardTrades(Long.MIN_VALUE, Map.of());

    /** Saved form. */
    public static final Codec<GuardTrades> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.LONG.fieldOf("day").forGetter(GuardTrades::day),
            Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.intRange(1, Integer.MAX_VALUE)).fieldOf("settlers").forGetter(GuardTrades::settlers)
    ).apply(instance, GuardTrades::new));

    /**
     * Keeps its own copy of the map.
     */
    public GuardTrades {
        settlers = Map.copyOf(settlers);
    }

    /**
     * @param when a calendar day
     * @return the trades the Guard used on that day
     */
    public int usedOn(long when) {
        return when == day ? settlers.values().stream().mapToInt(Integer::intValue).sum() : 0;
    }

    /**
     * @param settler a settler
     * @param when    a calendar day
     * @return how often the Guard traded with it on that day
     */
    public int withOn(UUID settler, long when) {
        return when == day ? settlers.getOrDefault(settler, 0) : 0;
    }

    /**
     * @param settler the settler of one more trade
     * @param when    the calendar day
     * @return the trades of that day with this one
     */
    public GuardTrades add(UUID settler, long when) {
        Map<UUID, Integer> added = new HashMap<>(when == day ? settlers : Map.of());
        added.merge(settler, 1, Integer::sum);
        return new GuardTrades(when, added);
    }
}
