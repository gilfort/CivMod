package com.gilfort.civmod.luxury;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * The life of an item of a {@link LuxuryGroup} that runs out, stored on the item: it counts only while the item lies in a luxury
 * slot, so taking it out and putting it back extends nothing.
 *
 * @param daysLeft the mornings until it vanishes
 * @param day      the settler day it was last counted on
 */
public record LuxuryLife(int daysLeft, long day) {

    /** For the save. */
    public static final Codec<LuxuryLife> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.fieldOf("days_left").forGetter(LuxuryLife::daysLeft),
            Codec.LONG.fieldOf("day").forGetter(LuxuryLife::day)
    ).apply(instance, LuxuryLife::new));

    /** For the client. */
    public static final StreamCodec<ByteBuf, LuxuryLife> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, LuxuryLife::daysLeft, ByteBufCodecs.VAR_LONG, LuxuryLife::day, LuxuryLife::new);
}
