package com.gilfort.civmod.settlement;

import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;

/**
 * One dead settler on the record of its settlement ({@link DeadRecord}).
 *
 * @param settler  the UUID of the settler; it stays the same through death and revival
 * @param name     the name the settler had
 * @param pos      where the corpse or the grave is; while the settler is carried, where it was picked up
 * @param state    whether it lies as a corpse, is carried or lies in a grave
 * @param deathDay the day it died ({@link DayClock})
 * @param endDay   the morning its window ends, as the window rules read when the entry was made; the corpse is what ends
 * @param cause    how it died, as the death message of the settler (it names the attacker, if there was one); empty when not
 *                 known, as for a corpse made before the record existed
 * @param claim    the Undertaker that is on its way to the settler or carries it; empty for none
 */
public record DeadEntry(UUID settler, Component name, BlockPos pos, DeadState state, long deathDay, long endDay,
        Optional<Component> cause, Optional<UUID> claim) {

    /** Save codec. */
    public static final Codec<DeadEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            UUIDUtil.CODEC.fieldOf("settler").forGetter(DeadEntry::settler),
            ComponentSerialization.CODEC.fieldOf("name").forGetter(DeadEntry::name),
            BlockPos.CODEC.fieldOf("pos").forGetter(DeadEntry::pos),
            DeadState.CODEC.fieldOf("state").forGetter(DeadEntry::state),
            Codec.LONG.fieldOf("death_day").forGetter(DeadEntry::deathDay),
            Codec.LONG.fieldOf("end_day").forGetter(DeadEntry::endDay),
            ComponentSerialization.CODEC.optionalFieldOf("cause").forGetter(DeadEntry::cause),
            UUIDUtil.CODEC.optionalFieldOf("claim").forGetter(DeadEntry::claim)
    ).apply(instance, DeadEntry::new));
}
