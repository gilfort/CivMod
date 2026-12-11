package com.gilfort.civmod.chronicle;

import java.util.List;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;

/**
 * One line of a settler's diary (vault {@code Systems/Chronicle.md}): the id of its type, the parameters the type builds the words
 * from, and the settlement day it was written on. The words are not saved. The number is fixed when the entry is written, so it
 * stays when the settler moves to another settlement.
 *
 * @param type          the id of the entry type in the {@code civmod:diary_entry_type} registry
 * @param params        the text parameters
 * @param settlementDay the day counted from the founding, which is Day 1; empty for a settler that was never in a settlement and
 *                      for an entry saved before days were counted this way
 */
public record DiaryEntry(Identifier type, List<String> params, Optional<Long> settlementDay) {

    /** Save codec. */
    public static final Codec<DiaryEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Identifier.CODEC.fieldOf("type").forGetter(DiaryEntry::type),
            Codec.STRING.listOf().optionalFieldOf("params", List.of()).forGetter(DiaryEntry::params),
            // Not "day": older saves hold the world day there, which is dropped.
            Codec.LONG.optionalFieldOf("settlement_day").forGetter(DiaryEntry::settlementDay)
    ).apply(instance, DiaryEntry::new));

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, DiaryEntry> STREAM_CODEC = StreamCodec.composite(
            Identifier.STREAM_CODEC, DiaryEntry::type,
            ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), DiaryEntry::params,
            ByteBufCodecs.optional(ByteBufCodecs.VAR_LONG), DiaryEntry::settlementDay,
            DiaryEntry::new);

    /**
     * @param type          the id of the entry type
     * @param params        the text parameters
     * @param settlementDay the day counted from the founding
     */
    public DiaryEntry {
        params = List.copyOf(params);
    }
}
