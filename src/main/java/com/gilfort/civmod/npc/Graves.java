package com.gilfort.civmod.npc;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.block.GravestoneBlock;
import com.gilfort.civmod.block.GravestoneBlockEntity;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.DeadEntry;
import com.gilfort.civmod.settlement.DeadRecord;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.GraveSpots;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * What happens to a grave after the burial (vault {@code Jobs/Undertaker.md}): its window runs like the window of a corpse, a
 * settler in it can be revived while the window runs, and when the window is over the grave is a memorial.
 * <p>
 * The Gravestone is the truth and the record of the dead only an index, so a grave works without its Mortuary and its settlement.
 * A memorial is not on the record: when the window is over the Gravestone keeps only the name, the day, the cause and the diary of the
 * settler ({@link Memorial}), made at the morning the window ends when the stone is loaded, else the first time someone looks at it.
 */
public final class Graves {

    private static final String EXPIRED_LINE = "civmod.settler.grave_expired";

    private Graves() {
    }

    /**
     * @param level     the level
     * @param deathDay  the day the settler died
     * @return the days the window of its grave still runs, 0 for a memorial
     */
    public static int daysLeft(ServerLevel level, long deathDay) {
        return CorpseWindow.daysLeft(CorpseWindow.endDay(deathDay, CorpseRules.get().windowDays()), DayClock.day(level));
    }

    /**
     * @param level the level
     * @param grave a Gravestone
     * @return the settler it holds while its window runs, empty for a Gravestone that holds nobody and for a memorial
     */
    public static Optional<FallenSettler> revivable(ServerLevel level, GravestoneBlockEntity grave) {
        settle(level, grave);
        return grave.grave();
    }

    /**
     * @param level the level
     * @param grave a Gravestone
     * @return what its screen shows: the grave while its window runs, the memorial after it, empty for a Gravestone that holds nobody
     */
    public static Optional<GraveReading> reading(ServerLevel level, GravestoneBlockEntity grave) {
        settle(level, grave);
        return grave.grave().map(dead -> GraveReading.of(level, dead)).or(() -> grave.memorial().map(GraveReading::of));
    }

    /**
     * Turns a grave whose window is over into a memorial: the stone keeps the name, the day and the cause of the death and the diary
     * and lets go of the rest of the settler. A grave whose window runs and a stone that holds nobody stay as they are.
     *
     * @param level the level
     * @param grave a Gravestone
     */
    public static void settle(ServerLevel level, GravestoneBlockEntity grave) {
        grave.grave().filter(dead -> daysLeft(level, dead.deathDay()) == 0).ifPresent(dead -> grave.keepAsMemorial(Memorial.of(level, dead)));
    }

    /**
     * Writes the Undertaker as the claim of a grave nobody else is on the way to, so no other Undertaker goes for it.
     *
     * @param level        the level
     * @param settlementId the settlement the dead settler belonged to
     * @param dead         the UUID of the dead settler
     * @param undertaker   the UUID of the Undertaker
     */
    public static void claim(ServerLevel level, int settlementId, UUID dead, UUID undertaker) {
        CorpseCarry.change(level, settlementId, dead,
                entry -> entry.state() == DeadState.GRAVE ? CorpseCarry.withClaim(entry, Optional.of(undertaker)) : entry);
    }

    /**
     * Takes the claim of the Undertaker off a grave, if it is the one that holds it.
     *
     * @param level        the level
     * @param settlementId the settlement the dead settler belonged to
     * @param dead         the UUID of the dead settler
     * @param undertaker   the UUID of the Undertaker
     */
    public static void release(ServerLevel level, int settlementId, UUID dead, UUID undertaker) {
        CorpseCarry.change(level, settlementId, dead,
                entry -> entry.state() == DeadState.GRAVE && entry.claim().filter(undertaker::equals).isPresent()
                        ? CorpseCarry.withClaim(entry, Optional.empty()) : entry);
    }

    /**
     * Brings the settler of a grave back: the Gravestone goes without a drop and is not used again, the settler stands where it
     * stood, without its former gear (the grave holds none), and the spot goes back to the open spots of the Mortuary that has
     * room for it. The settler is homeless if its settlement is gone. Nothing is used up here: whoever revives takes the item.
     *
     * @param level   the level
     * @param stone   the position of the Gravestone
     * @param reviver who brings the settler back; named in its diary and in the chat line
     * @return the revived settler, empty when there is no Gravestone with a settler and a window that runs
     */
    public static Optional<Settler> revive(ServerLevel level, BlockPos stone, Component reviver) {
        if (!(level.getBlockEntity(stone) instanceof GravestoneBlockEntity grave)) {
            return Optional.empty();
        }
        Optional<FallenSettler> dead = revivable(level, grave);
        if (dead.isEmpty()) {
            return Optional.empty();
        }
        giveSpotBack(level, grave, stone);
        // Breaking the block takes the settler off the record; the revival does the same, so which one comes first does not matter.
        level.removeBlock(stone, false);
        return Optional.of(SettlerRevival.reviveCarried(level, dead.get(), Vec3.atBottomCenterOf(stone), reviver));
    }

    /** The floor block under the Gravestone is a free grave spot again, if its Mortuary is there and has room for it. */
    private static void giveSpotBack(ServerLevel level, GravestoneBlockEntity grave, BlockPos stone) {
        BlockPos floor = stone.below();
        SettlementData data = SettlementData.get(level);
        grave.mortuary()
                .filter(mortuary -> GraveSpots.openSpots(data, mortuary).stream().noneMatch(spot -> spot.pos().equals(floor)))
                .ifPresent(mortuary -> GraveSpots.toggle(data, mortuary, floor, true, grave.getBlockState().getValue(GravestoneBlock.FACING)));
    }

    /**
     * Ends the graves whose window is over: the players who hear of deaths read the same line as for a corpse that nobody revived, and
     * the grave leaves the record of the dead, so the line is sent once. The Gravestone stays as a memorial. Only the records are
     * looked at, so a grave in a chunk that is not loaded ends too. Runs when a day begins, not per tick.
     *
     * @param level the level
     */
    public static void endMemorials(ServerLevel level) {
        SettlementData data = SettlementData.get(level);
        for (Settlement settlement : List.copyOf(data.settlements())) {
            List<DeadEntry> ended = settlement.dead().entries().stream()
                    .filter(entry -> entry.state() == DeadState.GRAVE && daysLeft(level, entry.deathDay()) == 0).toList();
            if (ended.isEmpty()) {
                continue;
            }
            data.updateDead(settlement, record -> without(record, ended));
            for (DeadEntry entry : ended) {
                if (level.isLoaded(entry.pos()) && level.getBlockEntity(entry.pos()) instanceof GravestoneBlockEntity stone) {
                    settle(level, stone);
                }
                SettlerDeath.tell(level, Vec3.atCenterOf(entry.pos()), Optional.of(settlement), Component.translatable(EXPIRED_LINE, entry.name()));
            }
        }
    }

    private static DeadRecord without(DeadRecord record, List<DeadEntry> entries) {
        DeadRecord changed = record;
        for (DeadEntry entry : entries) {
            changed = changed.without(entry.settler());
        }
        return changed;
    }
}
