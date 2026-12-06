package com.gilfort.civmod.npc;

import java.util.Optional;
import java.util.function.UnaryOperator;

import com.gilfort.civmod.settlement.DeadEntry;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Keeps the record of the dead of a settlement ({@link com.gilfort.civmod.settlement.DeadRecord}) in step with the corpses: a
 * corpse that comes into the world is put on it, a corpse that ends is taken off it. Both are cheap and run only when a
 * corpse is added to or removed from a level, never per tick. A settlement that is gone has no record, so nothing is done.
 */
final class DeadRecords {

    private DeadRecords() {
    }

    /**
     * Puts the dead settler of a corpse on the record of its settlement unless it is on it already, so a corpse that is made, a
     * corpse that loads again with its chunk and a corpse made before the record existed all end up on it once. An entry that
     * exists is left as it is: it may know more than the corpse (a claim, a carry).
     *
     * @param level the level
     * @param dead  whom the corpse is of
     * @param at    where the corpse lies
     */
    static void ensure(ServerLevel level, FallenSettler dead, BlockPos at) {
        Optional<Settlement> settlement = dead.settlement(level);
        if (settlement.isEmpty() || settlement.get().dead().find(dead.settlerId()).isPresent()) {
            return;
        }
        DeadEntry entry = new DeadEntry(dead.settlerId(), dead.name(level), at, DeadState.CORPSE, dead.deathDay(),
                CorpseWindow.endDay(dead.deathDay(), CorpseRules.get().windowDays()), dead.cause(), Optional.empty());
        SettlementData.get(level).updateDead(settlement.get(), record -> record.with(entry));
    }

    /**
     * Takes the dead settler off the record after its corpse ended for good: revived, expired or removed. A settler who is
     * carried or buried is no corpse any more, and its entry stays.
     *
     * @param level the level
     * @param dead  whom the corpse was of
     */
    static void corpseEnded(ServerLevel level, FallenSettler dead) {
        dead.settlement(level).ifPresent(settlement -> {
            Optional<DeadEntry> entry = settlement.dead().find(dead.settlerId());
            if (entry.isPresent() && entry.get().state() == DeadState.CORPSE) {
                SettlementData.get(level).updateDead(settlement, record -> record.without(dead.settlerId()));
            }
        });
    }

    /**
     * Takes the dead settler off the record after its grave ended for good: the Gravestone was broken. A settler that is a corpse or
     * carried again is on the record for another reason, and its entry stays.
     *
     * @param level the level
     * @param dead  whom the grave held
     */
    static void graveEnded(ServerLevel level, FallenSettler dead) {
        dead.settlement(level).ifPresent(settlement -> {
            Optional<DeadEntry> entry = settlement.dead().find(dead.settlerId());
            if (entry.isPresent() && entry.get().state() == DeadState.GRAVE) {
                SettlementData.get(level).updateDead(settlement, record -> record.without(dead.settlerId()));
            }
        });
    }

    /**
     * Takes the dead settler off the record whatever state it is in: an Undertaker revived it from its arms, or its window ended
     * while it was carried.
     *
     * @param level the level
     * @param dead  whom the entry is of
     */
    static void forget(ServerLevel level, FallenSettler dead) {
        dead.settlement(level).ifPresent(
                settlement -> SettlementData.get(level).updateDead(settlement, record -> record.without(dead.settlerId())));
    }

    /**
     * Changes the entry of a dead settler: where it is, in what state, and whom it is claimed by. Nothing happens when the
     * settlement or the entry is gone.
     *
     * @param level  the level
     * @param dead   whom the entry is of
     * @param change what to change
     */
    static void update(ServerLevel level, FallenSettler dead, UnaryOperator<DeadEntry> change) {
        dead.settlement(level).ifPresent(settlement -> settlement.dead().find(dead.settlerId())
                .ifPresent(entry -> SettlementData.get(level).updateDead(settlement, record -> record.with(change.apply(entry)))));
    }
}
