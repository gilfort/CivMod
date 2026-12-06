package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.FallenSettler;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;

/**
 * A dead settler an Undertaker holds, as the Undertaker saves it: the corpse is gone from the world, so the Undertaker holds
 * everything a revival or a burial needs, and a restart goes on where it was.
 *
 * @param dead     what the corpse kept of the dead settler; once the burial began, without its gear
 * @param mortuary the Mortuary the Undertaker carries it to or buries it from
 * @param burying  whether the Undertaker is past the Mortuary and on its way to bury the settler
 */
public record CarriedDead(FallenSettler dead, BlockPos mortuary, boolean burying) {

    /** Save codec; a save from before the burial existed has no {@code burying} and reads as a carry. */
    public static final Codec<CarriedDead> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            FallenSettler.CODEC.fieldOf("dead").forGetter(CarriedDead::dead),
            BlockPos.CODEC.fieldOf("mortuary").forGetter(CarriedDead::mortuary),
            Codec.BOOL.optionalFieldOf("burying", false).forGetter(CarriedDead::burying)
    ).apply(instance, CarriedDead::new));
}
