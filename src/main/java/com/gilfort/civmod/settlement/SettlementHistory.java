package com.gilfort.civmod.settlement;

import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * What a settlement keeps of its own past (vault {@code Systems/Chronicle.md}). Immutable;
 * {@link SettlementData#foundingDay} swaps it for a changed copy.
 *
 * @param foundingDay the settler day the settlement was founded on ({@link DayClock}); empty until it is known, as in a save from
 *                    before it was kept
 */
record SettlementHistory(Optional<Long> foundingDay) {

    /** A settlement whose past is not known yet. */
    static final SettlementHistory UNKNOWN = new SettlementHistory(Optional.empty());

    /** Save codec (the fields sit next to the settlement's other fields, see {@link Settlement#CODEC}). */
    static final MapCodec<SettlementHistory> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.LONG.optionalFieldOf("founding_day").forGetter(SettlementHistory::foundingDay)
    ).apply(instance, SettlementHistory::new));
}
