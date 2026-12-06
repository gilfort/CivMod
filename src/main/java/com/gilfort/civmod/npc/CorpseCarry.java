package com.gilfort.civmod.npc;

import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.DeadEntry;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * What an Undertaker does with a {@link Corpse} (vault {@code Jobs/Undertaker.md}): it claims the dead settler on the record of
 * the settlement, picks the corpse up, puts it down again or ends its window while it carries it. A corpse that is picked up
 * is gone from the world; the dead settler stays on the record as carried, and the Undertaker keeps it with its own save.
 * <p>
 * Every change goes through the record of the dead of the settlement ({@link DeadRecords}); a settlement that is gone has none,
 * and nothing is done to it.
 */
public final class CorpseCarry {

    /** How far from where the record says the corpse lies an Undertaker looks for it. */
    private static final double PICKUP_RANGE_BLOCKS = 4.0;

    private CorpseCarry() {
    }

    /**
     * Writes the Undertaker as the claim of a corpse that nobody carries, so no other Undertaker goes for it.
     *
     * @param level        the level
     * @param settlementId the settlement the dead settler belonged to
     * @param dead         the UUID of the dead settler
     * @param undertaker   the UUID of the Undertaker
     */
    public static void claim(ServerLevel level, int settlementId, UUID dead, UUID undertaker) {
        change(level, settlementId, dead, entry -> entry.state() == DeadState.CORPSE ? withClaim(entry, Optional.of(undertaker)) : entry);
    }

    /**
     * Takes the claim of the Undertaker off the dead settler, if it is the one that holds it.
     *
     * @param level        the level
     * @param settlementId the settlement the dead settler belonged to
     * @param dead         the UUID of the dead settler
     * @param undertaker   the UUID of the Undertaker
     */
    public static void release(ServerLevel level, int settlementId, UUID dead, UUID undertaker) {
        change(level, settlementId, dead,
                entry -> entry.state() == DeadState.CORPSE && entry.claim().filter(undertaker::equals).isPresent() ? withClaim(entry, Optional.empty()) : entry);
    }

    /**
     * Picks a corpse up: the dead settler is carried by the Undertaker on the record first, so the end of the corpse does not take
     * it off, then the corpse is removed from the world.
     *
     * @param level        the level
     * @param settlementId the settlement the dead settler belonged to
     * @param dead         the UUID of the dead settler
     * @param undertaker   the UUID of the Undertaker
     * @param near         where the corpse lies
     * @return what the corpse kept of the dead settler, empty when there is no such corpse near the place
     */
    public static Optional<FallenSettler> pickUp(ServerLevel level, int settlementId, UUID dead, UUID undertaker, BlockPos near) {
        Optional<Corpse> corpse = level.getEntitiesOfClass(Corpse.class, new AABB(near).inflate(PICKUP_RANGE_BLOCKS),
                found -> found.fallen().filter(fallen -> fallen.settlerId().equals(dead)).isPresent()).stream().findFirst();
        if (corpse.isEmpty()) {
            return Optional.empty();
        }
        BlockPos at = corpse.get().blockPosition();
        Optional<FallenSettler> kept = corpse.get().fallen();
        change(level, settlementId, dead, entry -> new DeadEntry(entry.settler(), entry.name(), at, DeadState.CARRIED, entry.deathDay(),
                entry.endDay(), entry.cause(), Optional.of(undertaker)));
        corpse.get().discard();
        return kept;
    }

    /**
     * Puts a carried settler down as a corpse again, near a place.
     *
     * @param level  the level
     * @param dead   the dead settler
     * @param near   where the Undertaker stands
     * @param facing the yaw the head of the corpse points to
     */
    public static void putDown(ServerLevel level, FallenSettler dead, Vec3 near, float facing) {
        Corpse corpse = Corpse.lay(level, CorpseSpot.near(level, near), facing, dead);
        BlockPos at = corpse.blockPosition();
        // The new corpse found the entry on the record and left it as it was.
        DeadRecords.update(level, dead, entry -> new DeadEntry(entry.settler(), entry.name(), at, DeadState.CORPSE, entry.deathDay(),
                entry.endDay(), entry.cause(), Optional.empty()));
    }

    /**
     * @param level the level
     * @param dead  a dead settler
     * @return whether its window is over, so nobody can revive it any more
     */
    public static boolean windowOver(ServerLevel level, FallenSettler dead) {
        return CorpseWindow.isOver(CorpseWindow.endDay(dead.deathDay(), CorpseRules.get().windowDays()), DayClock.day(level));
    }

    /**
     * The window of a carried settler ended: its gear drops where the carrier stands, the players who heard of the death read
     * that it is gone, and it leaves the record.
     *
     * @param level   the level
     * @param dead    the dead settler
     * @param carrier the Undertaker that carries it
     */
    public static void expire(ServerLevel level, FallenSettler dead, Entity carrier) {
        dead.dropGear(level, carrier);
        SettlerDeath.tell(level, carrier, dead.settlement(level), Component.translatable("civmod.settler.corpse_expired", dead.name(level)));
        DeadRecords.forget(level, dead);
    }

    private static void change(ServerLevel level, int settlementId, UUID dead, UnaryOperator<DeadEntry> change) {
        SettlementData data = SettlementData.get(level);
        Optional<Settlement> settlement = data.settlement(settlementId);
        settlement.flatMap(found -> found.dead().find(dead)).ifPresent(entry -> {
            DeadEntry changed = change.apply(entry);
            if (!changed.equals(entry)) {
                data.updateDead(settlement.get(), record -> record.with(changed));
            }
        });
    }

    private static DeadEntry withClaim(DeadEntry entry, Optional<UUID> claim) {
        return new DeadEntry(entry.settler(), entry.name(), entry.pos(), entry.state(), entry.deathDay(), entry.endDay(), entry.cause(), claim);
    }
}
