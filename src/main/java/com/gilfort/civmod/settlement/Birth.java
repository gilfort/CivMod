package com.gilfort.civmod.settlement;

import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.UUIDUtil;

/**
 * What the dimension keeps of a settler that was born here, saved by {@link Births}.
 *
 * @param mother     the mother's UUID
 * @param father     the father's UUID
 * @param daysLeft   the mornings the child still has to count, {@code 0} once it has grown up
 * @param countedDay the last day whose morning counted; the day of the birth at first
 * @param dead       whether it died; a revival clears this
 */
public record Birth(UUID mother, UUID father, int daysLeft, long countedDay, boolean dead) {

    /** Save codec. */
    static final Codec<Birth> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            UUIDUtil.CODEC.fieldOf("mother").forGetter(Birth::mother),
            UUIDUtil.CODEC.fieldOf("father").forGetter(Birth::father),
            Codec.intRange(0, Integer.MAX_VALUE).fieldOf("days_left").forGetter(Birth::daysLeft),
            Codec.LONG.fieldOf("counted_day").forGetter(Birth::countedDay),
            Codec.BOOL.optionalFieldOf("dead", false).forGetter(Birth::dead)
    ).apply(instance, Birth::new));

    /**
     * @return whether it has not grown up yet
     */
    public boolean growing() {
        return daysLeft > 0;
    }

    /**
     * @param settler a settler UUID
     * @return whether the settler is its mother or father
     */
    public boolean hasParent(UUID settler) {
        return mother.equals(settler) || father.equals(settler);
    }

    Birth counted(long day) {
        return new Birth(mother, father, daysLeft - 1, day, dead);
    }

    Birth withDead(boolean nowDead) {
        return new Birth(mother, father, daysLeft, countedDay, nowDead);
    }
}
