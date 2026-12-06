package com.gilfort.civmod.settlement;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mojang.serialization.MapCodec;

/**
 * What a settlement keeps of its dead: one {@link DeadEntry} per settler whose corpse, carrier or grave the settlement
 * could still deal with, in the order they were added. It is only an index, so a job or a window finds the dead without
 * loading chunks or scanning entities; the corpse entity and the grave block are the truth, and a row that is missing or
 * out of date costs nothing worse than a corpse that is not found. Immutable; {@link SettlementData#updateDead} swaps it for a
 * changed copy.
 *
 * @param entries the dead, at most one entry per settler
 */
public record DeadRecord(List<DeadEntry> entries) {

    /** A settlement whose dead are all gone. */
    public static final DeadRecord NONE = new DeadRecord(List.of());

    /** Save codec (the list sits next to the settlement's other fields, see {@link Settlement#CODEC}). */
    public static final MapCodec<DeadRecord> MAP_CODEC = DeadEntry.CODEC.listOf().optionalFieldOf("dead", List.of())
            .xmap(DeadRecord::new, DeadRecord::entries);

    /**
     * @param entries the dead, at most one entry per settler
     */
    public DeadRecord {
        entries = Collections.unmodifiableList(new ArrayList<>(entries));
    }

    /**
     * @param settler the UUID of a settler
     * @return its entry, empty when it is not on the record
     */
    public Optional<DeadEntry> find(UUID settler) {
        return entries.stream().filter(entry -> entry.settler().equals(settler)).findFirst();
    }

    /**
     * @param entry an entry
     * @return the record with the entry: it takes the place of the entry of the same settler, or goes to the end
     */
    public DeadRecord with(DeadEntry entry) {
        List<DeadEntry> changed = new ArrayList<>(entries);
        for (int i = 0; i < changed.size(); i++) {
            if (changed.get(i).settler().equals(entry.settler())) {
                changed.set(i, entry);
                return new DeadRecord(changed);
            }
        }
        changed.add(entry);
        return new DeadRecord(changed);
    }

    /**
     * @param settler the UUID of a settler
     * @return the record without its entry; the same record when there is none
     */
    public DeadRecord without(UUID settler) {
        List<DeadEntry> changed = new ArrayList<>(entries);
        changed.removeIf(entry -> entry.settler().equals(settler));
        return changed.size() == entries.size() ? this : new DeadRecord(changed);
    }
}
