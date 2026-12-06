package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.FallenSettler;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;

/**
 * A dead settler an Undertaker carries to its Mortuary, as the Undertaker saves it: the corpse is gone from the world, so the
 * Undertaker holds everything a revival needs, and a restart goes on with the carry.
 *
 * @param dead     what the corpse kept of the dead settler
 * @param mortuary the Mortuary the Undertaker carries it to
 */
public record CarriedDead(FallenSettler dead, BlockPos mortuary) {

    /** Save codec. */
    public static final Codec<CarriedDead> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            FallenSettler.CODEC.fieldOf("dead").forGetter(CarriedDead::dead),
            BlockPos.CODEC.fieldOf("mortuary").forGetter(CarriedDead::mortuary)
    ).apply(instance, CarriedDead::new));
}
