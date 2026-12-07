package com.gilfort.civmod.guard;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * The Control a settler has (vault {@code Systems/Needs.md}, "Guards"); saved with the settler. Control holds for one calendar
 * day and is 0 from 06:00 on. The day is kept with the points, so nothing has to run at the day change and the same holds for a
 * settler that is not loaded and for the days of a catch-up. There is no cap. Immutable.
 *
 * @param points the points of that day
 * @param day    the calendar day they are from
 */
public record Control(int points, long day) {

    /** No Control. */
    public static final Control NONE = new Control(0, Long.MIN_VALUE);

    /** Saved form. */
    public static final Codec<Control> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.intRange(0, Integer.MAX_VALUE).fieldOf("points").forGetter(Control::points),
            Codec.LONG.fieldOf("day").forGetter(Control::day)
    ).apply(instance, Control::new));

    /**
     * @param when a calendar day
     * @return the settler's Control on that day
     */
    public int pointsOn(long when) {
        return when == day ? points : 0;
    }

    /**
     * @param gained the points to add
     * @param when   the calendar day
     * @return the Control of that day with the points added
     */
    public Control add(int gained, long when) {
        return new Control(pointsOn(when) + gained, when);
    }
}
