package com.gilfort.civmod.settlement;

import java.util.List;
import java.util.Optional;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * What a settlement keeps of its own past (vault {@code Systems/Chronicle.md}). Immutable; {@link SettlementData#foundingDay} and
 * {@link SettlementChronicle} swap it for a changed copy, so a list read from it never changes under its reader.
 *
 * @param foundingDay the settler day the settlement was founded on ({@link DayClock}); empty until it is known, as in a save from
 *                    before it was kept
 * @param chronicle   the lines of the Settlement Chronicle by their day, oldest first; none is ever dropped
 */
record SettlementHistory(Optional<Long> foundingDay, List<SettlementEntry> chronicle) {

    /** A settlement whose past is not known yet. */
    static final SettlementHistory UNKNOWN = new SettlementHistory(Optional.empty(), List.of());

    /** Save codec (the fields sit next to the settlement's other fields, see {@link Settlement#CODEC}). */
    static final MapCodec<SettlementHistory> MAP_CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.LONG.optionalFieldOf("founding_day").forGetter(SettlementHistory::foundingDay),
            SettlementEntry.CODEC.listOf().optionalFieldOf("chronicle", List.of()).forGetter(SettlementHistory::chronicle)
    ).apply(instance, SettlementHistory::new));

    SettlementHistory {
        chronicle = List.copyOf(chronicle);
    }

    /** This history with the founding day known. */
    SettlementHistory withFoundingDay(long day) {
        return new SettlementHistory(Optional.of(day), chronicle);
    }

    /** This history with other chronicle lines. */
    SettlementHistory withChronicle(List<SettlementEntry> lines) {
        return new SettlementHistory(foundingDay, lines);
    }
}
