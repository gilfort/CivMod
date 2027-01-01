package com.gilfort.civmod.settlement;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.Job;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;

/**
 * Settlement rules for placing and removing JobBlocks (vault {@code Systems/Settlement.md}).
 * <p>
 * Pure logic on {@link SettlementData}; world side effects (block entity sync, messages, particles) are reported
 * to a {@link Listener}, which keeps this class testable without a world.
 */
public final class SettlementManager {

    /** Delay between founding and the arrival of the starting settlers. */
    public static final long SETTLER_DELAY_TICKS = 600L;

    private SettlementManager() {
    }

    /**
     * @param data the dimension's settlement data
     * @param pos  a position
     * @return the settlement whose zone covers the position: the join radius of its nearest block, else the exclusion zone, else the
     *         zone around the last Center Block of a settlement that has none; empty outside every zone
     */
    public static Optional<Settlement> settlementZoneAt(SettlementData data, BlockPos pos) {
        return Optional.ofNullable(zoneOwner(data, pos));
    }

    /**
     * @param data the dimension's settlement data
     * @param pos  a position
     * @return the settlement a JobBlock placed there would wait in or join (see {@link #place}): the one whose join radius covers
     *         the position, else the one whose exclusion zone does; empty outside every zone. The zone of a settlement in its Center
     *         grace does not count here, as it does not for {@link #place}.
     */
    public static Optional<Settlement> settlementForJobBlock(SettlementData data, BlockPos pos) {
        Nearest nearest = nearestInReach(data, pos);
        if (nearest == null) {
            nearest = nearestInExclusion(data, pos);
        }
        return nearest == null ? Optional.empty() : Optional.of(nearest.settlement());
    }

    /**
     * @param data the dimension's settlement data
     * @param pos  a position
     * @return whether a Center Block placed there would found a new settlement (outside every exclusion zone)
     */
    public static boolean wouldFound(SettlementData data, BlockPos pos) {
        return zoneOwner(data, pos) == null;
    }

    /**
     * @param data the dimension's settlement data
     * @param pos  a position
     * @param race the race of a Center Block
     * @return whether a Center Block placed there would be refused: the settlement there already has one of that race
     */
    public static boolean wouldRefuse(SettlementData data, BlockPos pos, Identifier race) {
        Settlement owner = zoneOwner(data, pos);
        return owner != null && owner.hasCenter(race);
    }

    /**
     * Finds the settlement a homeless NPC at the given position can join.
     *
     * @param data     the dimension's settlement data
     * @param pos      the NPC position
     * @param distance the maximum horizontal distance to a connected JobBlock
     * @return the settlement with the nearest connected JobBlock within that distance
     */
    public static Optional<Settlement> settlementNear(SettlementData data, BlockPos pos, double distance) {
        // Only JobBlocks pull a homeless settler in, no Extension Block.
        Nearest nearest = nearestConnected(data, pos, (block, d) -> block instanceof SettlementBlock && d <= distance);
        return nearest == null ? Optional.empty() : Optional.of(nearest.settlement());
    }

    /**
     * @param settlement a settlement
     * @param pos        a position
     * @return the connected JobBlock of the settlement nearest to the position
     */
    public static Optional<SettlementBlock> nearestBlock(Settlement settlement, BlockPos pos) {
        return settlement.blocks().stream().filter(SettlementBlock::connected)
                .min(Comparator.comparingDouble(block -> SettlementRules.horizontalDistance(pos, block.pos())));
    }

    /**
     * The block a settler of the settlement keeps near: the nearest connected JobBlock. Where that does not reach, out on a
     * street, the nearest Extension Block whose circle holds the position.
     *
     * @param settlement a settlement
     * @param pos        where the settler stands
     * @return the home block, empty if no JobBlock is connected
     */
    public static Optional<BorderBlock> homeBlock(Settlement settlement, BlockPos pos) {
        Optional<SettlementBlock> jobBlock = nearestBlock(settlement, pos);
        if (jobBlock.isEmpty() || SettlementRules.covers(jobBlock.get(), pos)) {
            return jobBlock.map(BorderBlock.class::cast);
        }
        return settlement.extensions().stream().filter(ExtensionBlock::connected)
                .filter(extension -> SettlementRules.covers(extension, pos))
                .min(Comparator.comparingDouble(extension -> SettlementRules.horizontalDistance(pos, extension.pos())))
                .map(BorderBlock.class::cast)
                .or(() -> jobBlock.map(BorderBlock.class::cast));
    }

    /**
     * Receives world side effects of settlement changes.
     */
    public interface Listener {

        /**
         * A JobBlock's settlement or connection state changed.
         *
         * @param pos          the block position
         * @param settlementId the settlement id, {@link Settlement#NO_SETTLEMENT} if none
         * @param connected    whether the block is connected
         */
        void blockChanged(BlockPos pos, int settlementId, boolean connected);

        /**
         * A previously unconnected JobBlock got connected automatically.
         *
         * @param pos the block position
         */
        void autoConnected(BlockPos pos);

        /**
         * A settlement was dissolved because its time without a Center Block ran out; its NPCs become homeless.
         *
         * @param settlement the dissolved settlement
         */
        default void dissolved(Settlement settlement) {
        }

        /**
         * A JobBlock with an assigned settler was removed; the settler loses the job.
         *
         * @param settler  the settler UUID
         * @param jobBlock the removed JobBlock position
         */
        default void jobRemoved(UUID settler, BlockPos jobBlock) {
        }

        /**
         * A bed bound to an Infirmary lost its binding with the record of that JobBlock.
         *
         * @param head the head of the bed
         */
        default void infirmaryBedUnbound(BlockPos head) {
        }

        /** Listener that ignores everything. */
        Listener NONE = new Listener() {
            @Override
            public void blockChanged(BlockPos pos, int settlementId, boolean connected) {
            }

            @Override
            public void autoConnected(BlockPos pos) {
            }
        };
    }

    /** How a placed JobBlock was integrated. */
    public enum Outcome {
        /** The Center Block founded a new settlement. */
        FOUNDED,
        /** The Center Block gave a settlement without one its Center Block back. */
        REVIVED,
        /** The Center Block was not registered: the settlement already has one of that race. */
        REFUSED,
        /** The block joined an existing settlement. */
        JOINED,
        /** The block lies in an exclusion zone but out of reach; it waits unconnected. */
        UNCONNECTED,
        /** The block lies outside every exclusion zone; it belongs to no settlement until one reaches it. */
        UNSETTLED
    }

    /**
     * Result of placing a JobBlock.
     *
     * @param settlement the settlement the block belongs to; for {@link Outcome#REFUSED} the one that refused it, empty
     *                   for {@link Outcome#UNSETTLED}
     * @param outcome    how it was integrated
     * @param distance   for {@link Outcome#UNCONNECTED}: horizontal distance to the nearest connected block
     * @param required   for {@link Outcome#UNCONNECTED}: the distance needed to connect to that block, {@code 0} if the
     *                   settlement has no connected block to reach
     */
    public record Placement(Optional<Settlement> settlement, Outcome outcome, int distance, int required) {

        /**
         * @return for {@link Outcome#UNCONNECTED}: whether the settlement has no connected block to reach
         */
        public boolean nothingToReach() {
            return required == 0;
        }
    }

    /**
     * Connection status of a JobBlock, for the GUI.
     *
     * @param settlement the settlement, if any
     * @param connected  whether the block is connected
     * @param distance   distance to the nearest connected block of the settlement ({@code 0} if connected)
     * @param required   distance needed to connect ({@code 0} if connected or if the settlement has no connected block)
     */
    public record Status(Optional<Settlement> settlement, boolean connected, int distance, int required) {
    }

    private record Nearest(Settlement settlement, BorderBlock block, double distance) {
    }

    /**
     * Registers a placed JobBlock: joins the settlement with the nearest connected JobBlock whose join radius covers
     * it (the new block's own level does not count), else waits
     * unconnected inside the nearest exclusion zone, else stays without a settlement: only a Center Block founds one
     * ({@link #placeCenter}). Joining connects further waiting blocks that come into reach.
     *
     * @param data     the dimension's settlement data
     * @param pos      the JobBlock position
     * @param jobType  the offered job
     * @param level    the JobBlock level
     * @param listener receives side effects
     * @return how the block was integrated
     */
    public static Placement place(SettlementData data, BlockPos pos, Job jobType, int level, Listener listener) {
        unregister(data, pos, listener);
        int clamped = SettlementRules.clampLevel(level);

        Nearest join = nearestInReach(data, pos);
        if (join != null) {
            data.addBlock(join.settlement(), new SettlementBlock(pos, jobType, clamped, true));
            listener.blockChanged(pos, join.settlement().id(), true);
            connectChain(data, join.settlement(), listener);
            return new Placement(Optional.of(join.settlement()), Outcome.JOINED, 0, 0);
        }

        Nearest exclusion = nearestInExclusion(data, pos);
        if (exclusion != null) {
            data.addBlock(exclusion.settlement(), new SettlementBlock(pos, jobType, clamped, false));
            listener.blockChanged(pos, exclusion.settlement().id(), false);
            Status status = status(data, pos);
            return new Placement(Optional.of(exclusion.settlement()), Outcome.UNCONNECTED, status.distance(), status.required());
        }

        data.addUnsettled(new SettlementBlock(pos, jobType, clamped, false));
        listener.blockChanged(pos, Settlement.NO_SETTLEMENT, false);
        return new Placement(Optional.empty(), Outcome.UNSETTLED, 0, 0);
    }

    /**
     * Registers a placed Extension Block by the join rule of {@link #place}: it joins, waits unconnected or stays without a
     * settlement.
     *
     * @param data     the dimension's settlement data
     * @param pos      the position of the Extension Block
     * @param listener receives side effects
     * @return how the block was integrated
     */
    public static Placement placeExtension(SettlementData data, BlockPos pos, Listener listener) {
        data.removeExtension(pos);

        Nearest join = nearestInReach(data, pos);
        if (join != null) {
            data.addExtension(join.settlement(), new ExtensionBlock(pos, true));
            listener.blockChanged(pos, join.settlement().id(), true);
            connectChain(data, join.settlement(), listener);
            return new Placement(Optional.of(join.settlement()), Outcome.JOINED, 0, 0);
        }

        Nearest exclusion = nearestInExclusion(data, pos);
        if (exclusion != null) {
            data.addExtension(exclusion.settlement(), new ExtensionBlock(pos, false));
            listener.blockChanged(pos, exclusion.settlement().id(), false);
            Status status = unconnectedStatus(exclusion.settlement(), pos);
            return new Placement(Optional.of(exclusion.settlement()), Outcome.UNCONNECTED, status.distance(), status.required());
        }

        data.addUnsettled(new ExtensionBlock(pos, false));
        listener.blockChanged(pos, Settlement.NO_SETTLEMENT, false);
        return new Placement(Optional.empty(), Outcome.UNSETTLED, 0, 0);
    }

    /**
     * Unregisters a removed Extension Block and rechecks the connection from the center.
     *
     * @param data     the dimension's settlement data
     * @param pos      the position of the removed block
     * @param listener receives side effects
     */
    public static void removeExtension(SettlementData data, BlockPos pos, Listener listener) {
        data.removeExtension(pos).ifPresent(settlement -> recheck(data, settlement, listener));
    }

    /** The nearest connected block whose join radius covers a position. */
    private static @Nullable Nearest nearestInReach(SettlementData data, BlockPos pos) {
        return nearestConnected(data, pos, (block, distance) -> distance <= SettlementRules.joinRadius(block));
    }

    /**
     * Registers a placed Center Block: outside every exclusion zone it founds a settlement; in the zone of a settlement
     * without a Center Block of its race it joins that settlement, connected, and ends the Center grace of one that had none;
     * otherwise it is refused and not registered. A position already registered as a Center Block stays as it is.
     *
     * @param data     the dimension's settlement data
     * @param pos      the Center Block position
     * @param jobType  the offered job
     * @param level    the JobBlock level
     * @param race     the race of the Center Block
     * @param gameTime the current game time
     * @param random   random source for the colour of a new settlement
     * @param listener receives side effects
     * @return how the block was integrated
     */
    public static Placement placeCenter(SettlementData data, BlockPos pos, Job jobType, int level, Identifier race, long gameTime,
            RandomSource random, Listener listener) {
        Optional<JobBlockSite> registered = JobBlockSite.at(data, pos).filter(site -> site.block().isCenter());
        if (registered.isPresent()) {
            return new Placement(Optional.of(registered.get().settlement()), Outcome.JOINED, 0, 0);
        }
        unregister(data, pos, listener);
        SettlementBlock center = SettlementBlock.center(pos, jobType, SettlementRules.clampLevel(level), race);
        Settlement owner = zoneOwner(data, pos);
        if (owner == null) {
            Settlement settlement = data.create(gameTime, SettlementColors.random(random), gameTime + SETTLER_DELAY_TICKS);
            data.addBlock(settlement, center);
            SettlementChronicle.founded(data, settlement);
            listener.blockChanged(pos, settlement.id(), true);
            connectChain(data, settlement, listener);
            return new Placement(Optional.of(settlement), Outcome.FOUNDED, 0, 0);
        }
        if (owner.hasCenter(race)) {
            return new Placement(Optional.of(owner), Outcome.REFUSED, 0, 0);
        }
        boolean revived = !owner.hasCenter();
        owner.setCenterGrace(Optional.empty());
        data.addBlock(owner, center);
        listener.blockChanged(pos, owner.id(), true);
        recheck(data, owner, listener);
        return new Placement(Optional.of(owner), revived ? Outcome.REVIVED : Outcome.JOINED, 0, 0);
    }

    /**
     * The settlement whose zones cover a position, for a Center Block: the nearest join radius, else the nearest
     * exclusion zone, else the zone a settlement keeps around its last Center Block while it has none.
     */
    private static @Nullable Settlement zoneOwner(SettlementData data, BlockPos pos) {
        Nearest nearest = nearestInReach(data, pos);
        if (nearest == null) {
            nearest = nearestInExclusion(data, pos);
        }
        if (nearest != null) {
            return nearest.settlement();
        }
        return data.settlements().stream()
                .filter(settlement -> settlement.centerGrace().filter(grace -> SettlementRules.horizontalDistance(pos, grace.lastCenter())
                        <= SettlementRules.CENTER_EXCLUSION_RADIUS).isPresent())
                .min(Comparator.comparingDouble(settlement -> SettlementRules.horizontalDistance(pos, settlement.centerGrace().orElseThrow().lastCenter())))
                .orElse(null);
    }

    /**
     * Changes the level of a registered JobBlock. A connected block with a larger radius may connect waiting blocks.
     *
     * @param data     the dimension settlement data
     * @param pos      the JobBlock position
     * @param level    the new level
     * @param listener receives side effects
     */
    public static void setLevel(SettlementData data, BlockPos pos, int level, Listener listener) {
        data.unsettledAt(pos).ifPresent(block -> {
            block.setLevel(level);
            data.changed();
        });
        JobBlockSite.at(data, pos).ifPresent(site -> {
            SettlementBlock block = site.block();
            if (block.level() == SettlementRules.clampLevel(level)) {
                return;
            }
            block.setLevel(level);
            data.changed();
            if (block.connected()) {
                connectChain(data, site.settlement(), listener);
            }
        });
    }

    /**
     * Sets the Ledgers of a registered Clerk JobBlock (vault {@code Jobs/Clerk.md}): each adds 9 active stock rule slots.
     *
     * @param data    the dimension settlement data
     * @param pos     the JobBlock position
     * @param ledgers the Ledgers on the block
     */
    static void setLedgers(SettlementData data, BlockPos pos, int ledgers) {
        data.unsettledAt(pos).or(() -> JobBlockSite.at(data, pos).map(JobBlockSite::block))
                .filter(block -> block.ledgers() != ledgers).ifPresent(block -> {
                    block.setLedgers(ledgers);
                    data.changed();
                });
    }

    /**
     * Sets the upgrades of a registered Mission Board (vault {@code Systems/Mission Jobs.md}).
     *
     * @param data     the dimension settlement data
     * @param pos      the JobBlock position
     * @param upgrades the upgrades on the board
     */
    static void setBoardUpgrades(SettlementData data, BlockPos pos, Set<Identifier> upgrades) {
        data.unsettledAt(pos).or(() -> JobBlockSite.at(data, pos).map(JobBlockSite::block))
                .filter(block -> !block.boardUpgrades().equals(upgrades)).ifPresent(block -> {
                    block.setBoardUpgrades(upgrades);
                    data.changed();
                });
    }

    /**
     * Unregisters a removed JobBlock and rechecks the connection from the center. A settlement left without a Center
     * Block gets its Center grace: it stays for {@value SettlementRules#CENTERLESS_DAYS} days and dissolves on the morning
     * after them ({@link #morning}).
     *
     * @param data     the dimension's settlement data
     * @param pos      the removed JobBlock position
     * @param day      the current settler day
     * @param listener receives side effects
     * @return the settlement the block belonged to, if any
     */
    public static Optional<Settlement> remove(SettlementData data, BlockPos pos, long day, Listener listener) {
        List<UUID> holders = JobBlockSite.at(data, pos).map(site -> site.block().everyone()).orElse(List.of());
        Optional<Settlement> removed = unregister(data, pos, listener);
        holders.forEach(holder -> listener.jobRemoved(holder, pos));
        removed.ifPresent(settlement -> {
            if (!settlement.hasCenter() && settlement.centerGrace().isEmpty()) {
                settlement.setCenterGrace(Optional.of(new Settlement.CenterGrace(pos.immutable(), day + SettlementRules.CENTERLESS_DAYS + 1)));
                data.changed();
            }
            recheck(data, settlement, listener);
        });
        return removed;
    }

    /**
     * The morning check of a dimension: settlements whose time without a Center Block has run out dissolve, however
     * many mornings passed. Their JobBlocks stay in the world without a settlement. A settlement from before founding days were
     * kept starts counting today.
     *
     * @param data     the dimension's settlement data
     * @param day      the settler day that began
     * @param listener receives side effects
     */
    public static void morning(SettlementData data, long day, Listener listener) {
        for (Settlement settlement : List.copyOf(data.settlements())) {
            if (settlement.centerGrace().filter(grace -> day >= grace.dissolveDay()).isPresent()) {
                dissolve(data, settlement, listener);
            } else {
                data.foundingDay(settlement, day);
            }
        }
    }

    /** Takes a JobBlock out of the records with all they hold for it, the bed bindings of an Infirmary included. */
    private static Optional<Settlement> unregister(SettlementData data, BlockPos pos, Listener listener) {
        JobBlockSite.blockAt(data, pos).ifPresent(block -> block.infirmary().heads().forEach(listener::infirmaryBedUnbound));
        return data.removeBlock(pos);
    }

    private static void dissolve(SettlementData data, Settlement settlement, Listener listener) {
        for (SettlementBlock block : List.copyOf(settlement.blocks())) {
            unregister(data, block.pos(), listener);
            SettlementBlock left = new SettlementBlock(block.pos(), block.jobType(), block.level(), false);
            // What was used on the block stays on it.
            left.setLedgers(block.ledgers());
            left.setBoardUpgrades(block.boardUpgrades());
            data.addUnsettled(left);
            listener.blockChanged(block.pos(), Settlement.NO_SETTLEMENT, false);
        }
        for (ExtensionBlock extension : List.copyOf(settlement.extensions())) {
            data.removeExtension(extension.pos());
            data.addUnsettled(new ExtensionBlock(extension.pos(), false));
            listener.blockChanged(extension.pos(), Settlement.NO_SETTLEMENT, false);
        }
        data.dissolve(settlement);
        listener.dissolved(settlement);
    }

    /**
     * @param data the dimension's settlement data
     * @param pos  a JobBlock position
     * @return the connection status of that JobBlock
     */
    public static Status status(SettlementData data, BlockPos pos) {
        Optional<JobBlockSite> site = JobBlockSite.at(data, pos);
        if (site.isEmpty()) {
            return new Status(Optional.empty(), false, 0, 0);
        }
        Settlement settlement = site.get().settlement();
        if (site.get().block().connected()) {
            return new Status(Optional.of(settlement), true, 0, 0);
        }
        return unconnectedStatus(settlement, pos);
    }

    /** How far the nearest connected block of a settlement is from an unconnected one, and how far it reaches. */
    private static Status unconnectedStatus(Settlement settlement, BlockPos pos) {
        return settlement.border()
                .min(Comparator.comparingDouble(other -> SettlementRules.horizontalDistance(pos, other.pos())))
                .map(nearest -> new Status(Optional.of(settlement), false,
                        (int) Math.ceil(SettlementRules.horizontalDistance(pos, nearest.pos())),
                        SettlementRules.joinRadius(nearest)))
                .orElse(new Status(Optional.of(settlement), false, 0, 0));
    }

    /**
     * Recomputes a settlement's connection from its Center Blocks with the join rule: blocks no longer chained to one
     * become unconnected, blocks in reach connect. Blocks that stay connected are not reported.
     */
    private static void recheck(SettlementData data, Settlement settlement, Listener listener) {
        Set<BlockPos> chained = chainedToCenter(settlement);
        for (BorderBlock block : settlement.border().filter(block -> !chained.contains(block.pos())).toList()) {
            data.setConnected(block, false);
            listener.blockChanged(block.pos(), settlement.id(), false);
        }
        connectChain(data, settlement, listener);
    }

    private static Set<BlockPos> chainedToCenter(Settlement settlement) {
        Set<BlockPos> chained = new HashSet<>();
        Deque<BorderBlock> open = new ArrayDeque<>();
        for (SettlementBlock block : settlement.blocks()) {
            if (block.isCenter()) {
                chained.add(block.pos());
                open.add(block);
            }
        }
        List<BorderBlock> all = settlement.chainBlocks().toList();
        while (!open.isEmpty()) {
            BorderBlock reacher = open.poll();
            for (BorderBlock candidate : all) {
                if (!chained.contains(candidate.pos())
                        && SettlementRules.horizontalDistance(candidate.pos(), reacher.pos()) <= SettlementRules.joinRadius(reacher)) {
                    chained.add(candidate.pos());
                    open.add(candidate);
                }
            }
        }
        return chained;
    }

    /** Connects the waiting blocks of a settlement and the blocks without a settlement that its chain reaches. */
    private static void connectChain(SettlementData data, Settlement settlement, Listener listener) {
        boolean changed = true;
        while (changed) {
            changed = false;
            for (BorderBlock candidate : settlement.chainBlocks().filter(block -> !block.connected()).toList()) {
                if (JobAssignments.insideBorder(settlement, candidate.pos())) {
                    data.setConnected(candidate, true);
                    listener.blockChanged(candidate.pos(), settlement.id(), true);
                    listener.autoConnected(candidate.pos());
                    changed = true;
                }
            }
            for (SettlementBlock candidate : List.copyOf(data.unsettled())) {
                if (JobAssignments.insideBorder(settlement, candidate.pos())) {
                    data.settle(settlement, candidate);
                    listener.blockChanged(candidate.pos(), settlement.id(), true);
                    listener.autoConnected(candidate.pos());
                    changed = true;
                }
            }
            for (ExtensionBlock candidate : data.unsettledExtensions()) {
                if (JobAssignments.insideBorder(settlement, candidate.pos())) {
                    data.settle(settlement, candidate);
                    listener.blockChanged(candidate.pos(), settlement.id(), true);
                    listener.autoConnected(candidate.pos());
                    changed = true;
                }
            }
        }
    }

    @FunctionalInterface
    private interface Reach {
        boolean test(BorderBlock block, double distance);
    }

    private static @Nullable Nearest nearestConnected(SettlementData data, BlockPos pos, Reach reach) {
        return nearest(data, pos, false, reach);
    }

    /** The nearest block whose exclusion zone covers a position: connected ones, and all of a settlement without a center. */
    private static @Nullable Nearest nearestInExclusion(SettlementData data, BlockPos pos) {
        return nearest(data, pos, true, (block, distance) -> distance <= SettlementRules.exclusionRadius(block));
    }

    private static @Nullable Nearest nearest(SettlementData data, BlockPos pos, boolean allWithoutCenter, Reach reach) {
        Nearest best = null;
        for (Settlement settlement : data.settlements()) {
            boolean everyBlock = allWithoutCenter && !settlement.hasCenter();
            for (BorderBlock block : settlement.chainBlocks().toList()) {
                if (!everyBlock && !block.connected()) {
                    continue;
                }
                double distance = SettlementRules.horizontalDistance(pos, block.pos());
                if (reach.test(block, distance) && (best == null || distance < best.distance())) {
                    best = new Nearest(settlement, block, distance);
                }
            }
        }
        return best;
    }
}
