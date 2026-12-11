package com.gilfort.civmod.settlement;

import java.util.List;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;

/**
 * One line of the Settlement Chronicle (vault {@code Systems/Chronicle.md}): the id of its type, the parameters the type builds the
 * words from, and the settlement day of what it tells. The words are not saved.
 *
 * @param type   the id of the entry type in the {@code civmod:settlement_entry_type} registry
 * @param params the text parameters
 * @param day    the day counted from the founding, which is Day 1
 */
public record SettlementEntry(Identifier type, List<String> params, long day) {

    /** Save codec. */
    public static final Codec<SettlementEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Identifier.CODEC.fieldOf("type").forGetter(SettlementEntry::type),
            Codec.STRING.listOf().optionalFieldOf("params", List.of()).forGetter(SettlementEntry::params),
            Codec.LONG.fieldOf("day").forGetter(SettlementEntry::day)
    ).apply(instance, SettlementEntry::new));

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, SettlementEntry> STREAM_CODEC = StreamCodec.composite(
            Identifier.STREAM_CODEC, SettlementEntry::type,
            ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), SettlementEntry::params,
            ByteBufCodecs.VAR_LONG, SettlementEntry::day,
            SettlementEntry::new);

    /**
     * @param type   the id of the entry type
     * @param params the text parameters
     * @param day    the day counted from the founding
     */
    public SettlementEntry {
        params = List.copyOf(params);
    }
}
