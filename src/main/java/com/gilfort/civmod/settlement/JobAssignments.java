package com.gilfort.civmod.settlement;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.job.SavedScan;
import com.gilfort.civmod.npc.Participation;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;

/**
 * Rules for work points and job assignment of JobBlocks (vault {@code Systems/Scroll of Assignment.md}).
 * <p>
 * Pure logic on {@link SettlementData}; facts about the world (is the block a valid work place, is it a container)
 * are passed in, so the rules are testable without a world.
 */
public final class JobAssignments {

    private JobAssignments() {
    }

    /** Role of a block for a JobBlock. */
    public enum Role {
        /** No role. */
        NONE,
        /** Work POI. */
        WORK,
        /** Collect inventory (tool supply). */
        COLLECT,
        /** Drop-off inventory. */
        DROP_OFF
    }

    /** Result of cycling a point. */
    public enum PointResult {
        /** Added as work POI. */
        WORK,
        /** Set as collect inventory (replaces a previous one). */
        COLLECT,
        /** Set as drop-off inventory (replaces a previous one). */
        DROP_OFF,
        /** Role removed. */
        REMOVED,
        /** The JobBlock is not registered. */
        NO_JOB_BLOCK,
        /** Outside the settlement's join radius. */
        OUTSIDE,
        /** Neither a valid work place for the job nor a container. */
        INVALID,
        /** Already {@value SettlementBlock#MAX_WORK_POINTS} work POIs. */
        TOO_MANY,
        /** Linked as Clerk storage. */
        STORAGE,
        /** Added as Clerk stand spot. */
        STAND_SPOT,
        /** The Clerk links as many containers as its level allows. */
        STORAGE_FULL,
        /** Already {@value SettlementRules#MAX_STAND_SPOTS} stand spots. */
        TOO_MANY_SPOTS,
        /** The container is storage of another Clerk. */
        TAKEN,
        /** Set as the Sound center of a Stage (replaces a previous one). */
        SOUND_CENTER,
        /** More than {@value SettlementRules#MAX_SOUND_DISTANCE} blocks from the Stage. */
        TOO_FAR
    }

    /** Result of assigning a JobBlock to a settler. */
    public enum AssignResult {
        /** The JobBlock level has no apprentice places yet. */
        APPRENTICE_LEVEL,
        /** Every apprentice place of the JobBlock is taken. */
        APPRENTICE_FULL,
        /** No settler at the JobBlock works the Job, so nobody can teach it. */
        NO_MASTER,
        /** The master of the Job has nothing the settler does not know. */
        NOTHING_TO_LEARN,
        /** Assigned. */
        OK,
        /** The JobBlock is not registered. */
        NO_JOB_BLOCK,
        /** The JobBlock is not connected to its settlement. */
        UNCONNECTED,
        /** Another settler holds the Job's only place. */
        OCCUPIED,
        /** Every place of the Job is taken (several places, e.g. Deliverymen or the Mission Board). */
        FULL,
        /** The JobBlock does not offer the Job (at its level). */
        NOT_OFFERED,
        /** The settler already holds another Job at this JobBlock (one Job per JobBlock). */
        SAME_BLOCK,
        /** The settler already has a Mission Job (at most one). */
        MISSION_JOB,
        /** The settler already has a Job of the Guard category (at most one). */
        GUARD_JOB,
        /** The settler belongs to another settlement or is homeless. */
        OTHER_SETTLEMENT,
        /** The settler takes no Job at all ({@link Participation#JOBS}). */
        NO_JOBS,
        /** The settler already has this job. */
        DUPLICATE,
        /** The settler to be replaced does not hold the Job (any more). */
        NOT_HOLDER
    }

    /**
     * @param block a JobBlock
     * @param pos   a position
     * @return the role of the position for that JobBlock
     */
    public static Role roleOf(SettlementBlock block, BlockPos pos) {
        if (block.workPoints().stream().anyMatch(point -> point.pos().equals(pos))) {
            return Role.WORK;
        }
        if (block.collect().filter(pos::equals).isPresent()) {
            return Role.COLLECT;
        }
        if (block.dropOff().filter(pos::equals).isPresent()) {
            return Role.DROP_OFF;
        }
        return Role.NONE;
    }

    /**
     * Cycles the role of a target block: none → work → collect → drop-off → none, skipping roles the target cannot
     * have (work needs a valid work place, collect / drop-off a container; the JobBlock itself is never a work POI).
     *
     * @param data       the dimension's settlement data
     * @param jobBlock   the bound JobBlock
     * @param target     the clicked position
     * @param validWork  whether the target is a valid work place for the job
     * @param container  whether the target is an item container
     * @return the result
     */
    public static PointResult cyclePoint(SettlementData data, BlockPos jobBlock, BlockPos target, boolean validWork, boolean container) {
        return cyclePoint(data, jobBlock, target, validWork, container, WorkPoint.DEFAULT_FACING);
    }

    /**
     * Like {@link #cyclePoint(SettlementData, BlockPos, BlockPos, boolean, boolean)}, for a click with a facing: a new
     * work POI keeps it.
     *
     * @param data       the dimension's settlement data
     * @param jobBlock   the bound JobBlock
     * @param target     the clicked position
     * @param validWork  whether the target is a valid work place for the job
     * @param container  whether the target is an item container
     * @param facing     the direction a settler faces at a new work POI (reverse of the player's look direction)
     * @return the result
     */
    public static PointResult cyclePoint(SettlementData data, BlockPos jobBlock, BlockPos target, boolean validWork, boolean container,
            Direction facing) {
        Optional<JobBlockSite> site = JobBlockSite.at(data, jobBlock);
        if (site.isEmpty()) {
            return PointResult.NO_JOB_BLOCK;
        }
        SettlementBlock block = site.get().block();
        boolean self = target.equals(jobBlock);
        boolean work = validWork && !self;
        Role current = roleOf(block, target);
        if (current == Role.NONE && !insideBorder(site.get().settlement(), target)) {
            return PointResult.OUTSIDE;
        }
        Role next = switch (current) {
            case NONE -> work ? Role.WORK : container ? Role.COLLECT : null;
            case WORK -> container ? Role.COLLECT : Role.NONE;
            case COLLECT -> Role.DROP_OFF;
            case DROP_OFF -> Role.NONE;
        };
        if (next == null) {
            return PointResult.INVALID;
        }
        if (next == Role.WORK && block.workPoints().size() >= SettlementBlock.MAX_WORK_POINTS) {
            return container ? apply(data, block, target, current, Role.COLLECT, facing) : PointResult.TOO_MANY;
        }
        return apply(data, block, target, current, next, facing);
    }

    private static PointResult apply(SettlementData data, SettlementBlock block, BlockPos target, Role from, Role to, Direction facing) {
        BlockPos pos = target.immutable();
        switch (from) {
            case WORK -> block.mutableWorkPoints().removeIf(point -> point.pos().equals(pos));
            case COLLECT -> block.setCollect(Optional.empty());
            case DROP_OFF -> block.setDropOff(Optional.empty());
            case NONE -> {
            }
        }
        PointResult result = switch (to) {
            case WORK -> {
                block.mutableWorkPoints().add(new WorkPoint(pos, facing));
                yield PointResult.WORK;
            }
            case COLLECT -> {
                block.setCollect(Optional.of(pos));
                yield PointResult.COLLECT;
            }
            case DROP_OFF -> {
                block.setDropOff(Optional.of(pos));
                yield PointResult.DROP_OFF;
            }
            case NONE -> PointResult.REMOVED;
        };
        if (from == Role.DROP_OFF || to == Role.DROP_OFF) {
            // A new drop-off: the pickups of the old one go (it no longer holds this job's harvest).
            data.settlementAt(block.pos()).ifPresent(settlement -> settlement.mutableDeliveries()
                    .removeIf(task -> task.jobBlock().equals(block.pos())));
        }
        data.changed();
        return result;
    }

    /**
     * Cycles a point of a Clerk JobBlock (vault {@code Systems/Scroll of Assignment.md}): a container cycles
     * storage → removed, any other block stand spot → removed. Registered JobBlocks never become storage; a container
     * belongs to one Clerk only.
     *
     * @param data      the dimension's settlement data
     * @param clerk     the bound Clerk JobBlock
     * @param target    the clicked position
     * @param container whether the target is an item container
     * @param standable whether a settler can stand on the target (two blocks of air above)
     * @param facing    the direction the Clerk faces on a new stand spot
     * @return the result
     */
    public static PointResult cycleClerkPoint(SettlementData data, BlockPos clerk, BlockPos target, boolean container, boolean standable,
            Direction facing) {
        Optional<JobBlockSite> site = JobBlockSite.at(data, clerk);
        if (site.isEmpty()) {
            return PointResult.NO_JOB_BLOCK;
        }
        SettlementBlock block = site.get().block();
        BlockPos pos = target.immutable();
        if (block.mutableStorage().remove(pos) || block.mutableStandSpots().removeIf(spot -> spot.pos().equals(pos))) {
            data.changed();
            return PointResult.REMOVED;
        }
        if (!insideBorder(site.get().settlement(), pos)) {
            return PointResult.OUTSIDE;
        }
        // A Pantry has no linked containers: only stand spots.
        if (container && block.jobType() != ModJobs.TAVERN_HOST.get()) {
            if (data.settlementAt(pos).isPresent()) {
                return PointResult.INVALID;
            }
            if (storageOwner(data, pos).isPresent()) {
                return PointResult.TAKEN;
            }
            if (block.storage().size() >= SettlementRules.clerkStorage(block.level())) {
                return PointResult.STORAGE_FULL;
            }
            block.mutableStorage().add(pos);
            data.changed();
            return PointResult.STORAGE;
        }
        if (!standable) {
            return PointResult.INVALID;
        }
        if (block.standSpots().size() >= SettlementRules.MAX_STAND_SPOTS) {
            return PointResult.TOO_MANY_SPOTS;
        }
        block.mutableStandSpots().add(new WorkPoint(pos, facing));
        data.changed();
        return PointResult.STAND_SPOT;
    }

    /**
     * Sets or removes the Sound center of a Stage (vault {@code Systems/Entertainment.md}): a block inside the settlement and
     * at most {@value SettlementRules#MAX_SOUND_DISTANCE} blocks from the Stage replaces the old center (a Stage has one);
     * clicking the center again, or the Stage block itself, removes it, so the Stage block is the center again.
     *
     * @param data   the dimension's settlement data
     * @param stage  the bound Stage
     * @param target the clicked position
     * @return {@link PointResult#SOUND_CENTER}, {@link PointResult#REMOVED}, or why the position does not work
     */
    public static PointResult cycleSoundCenter(SettlementData data, BlockPos stage, BlockPos target) {
        Optional<JobBlockSite> site = JobBlockSite.at(data, stage);
        if (site.isEmpty()) {
            return PointResult.NO_JOB_BLOCK;
        }
        SettlementBlock block = site.get().block();
        BlockPos pos = target.immutable();
        if (pos.equals(block.pos()) || block.soundCenter().filter(pos::equals).isPresent()) {
            block.setSoundCenter(Optional.empty());
            data.changed();
            return PointResult.REMOVED;
        }
        if (!insideBorder(site.get().settlement(), pos)) {
            return PointResult.OUTSIDE;
        }
        if (pos.distSqr(block.pos()) > (double) SettlementRules.MAX_SOUND_DISTANCE * SettlementRules.MAX_SOUND_DISTANCE) {
            return PointResult.TOO_FAR;
        }
        block.setSoundCenter(Optional.of(pos));
        data.changed();
        return PointResult.SOUND_CENTER;
    }

    /**
     * @param data      the dimension's settlement data
     * @param container a container position
     * @return the Clerk JobBlock the container is linked to as storage
     */
    public static Optional<SettlementBlock> storageOwner(SettlementData data, BlockPos container) {
        return data.settlements().stream().flatMap(settlement -> settlement.blocks().stream())
                .filter(block -> block.storage().contains(container)).findFirst();
    }

    /**
     * Removes a block that is gone as storage or stand spot of every Clerk and as Sound center of every Stage.
     *
     * @param data      the dimension's settlement data
     * @param container the container position
     * @return whether it was linked
     */
    public static boolean removePointsAt(SettlementData data, BlockPos container) {
        boolean removed = false;
        for (Settlement settlement : data.settlements()) {
            for (SettlementBlock block : settlement.blocks()) {
                removed |= block.mutableStorage().remove(container);
                removed |= block.mutableStandSpots().removeIf(spot -> spot.pos().equals(container));
                if (block.soundCenter().filter(container::equals).isPresent()) {
                    block.setSoundCenter(Optional.empty());
                    removed = true;
                }
            }
        }
        if (removed) {
            data.changed();
        }
        return removed;
    }

    /**
     * @param settlement a settlement
     * @param pos        a position
     * @return whether the position lies inside the border ({@link Settlement#border()})
     */
    public static boolean insideBorder(Settlement settlement, BlockPos pos) {
        return settlement.border().anyMatch(block -> SettlementRules.covers(block, pos));
    }

    /**
     * @param settlement a settlement
     * @param pos        a position
     * @return how many blocks the position lies beyond the border: 0 or less inside it (the distance to the nearest border
     *         is the smallest of the distances past the join radius of the connected JobBlocks and Extension Blocks),
     *         {@link Double#MAX_VALUE} when none is connected
     */
    public static double distancePastBorder(Settlement settlement, BlockPos pos) {
        return settlement.border()
                .mapToDouble(block -> SettlementRules.distancePastRadius(pos, block.pos(), SettlementRules.joinRadius(block)))
                .min().orElse(Double.MAX_VALUE);
    }

    /**
     * Assigns the Base Job of a JobBlock to a settler ({@link #assign(SettlementData, BlockPos, UUID, String, int, Collection, Job)}).
     *
     * @param data         the dimension's settlement data
     * @param jobBlock     the JobBlock position
     * @param settler      the settler UUID
     * @param settlerName  the settler name (for display)
     * @param settlementId the settler's settlement id ({@code -1} if homeless)
     * @param currentJobs  the job types the settler already has
     * @return the result
     */
    static AssignResult assign(SettlementData data, BlockPos jobBlock, UUID settler, String settlerName, int settlementId,
            Collection<Job> currentJobs) {
        return JobBlockSite.blockAt(data, jobBlock)
                .map(block -> assign(data, jobBlock, settler, settlerName, settlementId, currentJobs, block.jobType()))
                .orElse(AssignResult.NO_JOB_BLOCK);
    }

    /**
     * Checks whether a settler may take any Job of a JobBlock, before the job picker opens: the block is connected, in
     * the settler's settlement, the settler takes Jobs at all and holds none there yet.
     *
     * @param data         the dimension's settlement data
     * @param jobBlock     the JobBlock position
     * @param settler      the settler UUID
     * @param settlementId the settler's settlement id ({@code -1} if homeless)
     * @return {@link AssignResult#OK} or the reason the settler cannot join
     */
    public static AssignResult check(SettlementData data, BlockPos jobBlock, UUID settler, int settlementId) {
        Optional<JobBlockSite> site = JobBlockSite.at(data, jobBlock);
        if (site.isEmpty()) {
            return AssignResult.NO_JOB_BLOCK;
        }
        SettlementBlock block = site.get().block();
        if (!block.connected()) {
            return AssignResult.UNCONNECTED;
        }
        if (site.get().settlement().id() != settlementId) {
            return AssignResult.OTHER_SETTLEMENT;
        }
        if (!Participation.JOBS.includes(data, settler)) {
            return AssignResult.NO_JOBS;
        }
        if (block.holds(settler)) {
            return AssignResult.SAME_BLOCK;
        }
        return AssignResult.OK;
    }

    /**
     * Assigns one Job of a JobBlock to a settler (the job picker's choice). A settler holds at most one Job per JobBlock,
     * each Job once, at most one Mission Job and at most one Guard Job; a Job takes settlers up to its places
     * ({@link JobPlaces}).
     * <p>Edits only the JobBlock side: game code goes through {@link SettlementWorld}, which keeps the settler's job list
     * and Workplace in sync; GameTests that build settlement data without settler entities use {@code TestAssignments}.
     *
     * @param data         the dimension's settlement data
     * @param jobBlock     the JobBlock position
     * @param settler      the settler UUID
     * @param settlerName  the settler name (for display)
     * @param settlementId the settler's settlement id ({@code -1} if homeless)
     * @param currentJobs  the job types the settler already has
     * @param job          the chosen Job
     * @return the result
     */
    static AssignResult assign(SettlementData data, BlockPos jobBlock, UUID settler, String settlerName, int settlementId,
            Collection<Job> currentJobs, Job job) {
        AssignResult refused = refusal(data, jobBlock, settler, settlementId, currentJobs, job);
        if (refused != AssignResult.OK) {
            return refused;
        }
        SettlementBlock block = JobBlockSite.blockAt(data, jobBlock).orElseThrow();
        JobPlaces.Line line = JobPlaces.line(block, job).orElseThrow();
        if (line.full()) {
            // "Occupied by <name>" names the holder of a single place; the Mission Board always reports itself full.
            return line.places() == 1 && job.category() != JobCategory.MISSION ? AssignResult.OCCUPIED : AssignResult.FULL;
        }
        add(data, jobBlock, block, settler, settlerName, job);
        return AssignResult.OK;
    }

    /**
     * Replaces a holder of a full Job with another settler in one step (the replace window of the Scroll of
     * Assignment): the holder loses this Job place only, the settler takes it. Every refusal of
     * {@link #assign(SettlementData, BlockPos, UUID, String, int, Collection, Job)} except a full Job still applies.
     * <p>Edits only the JobBlock side: game code goes through {@link SettlementWorld}, which keeps the settlers' job
     * lists and Workplaces in sync; GameTests that build settlement data without settler entities use {@code TestAssignments}.
     *
     * @param data         the dimension's settlement data
     * @param jobBlock     the JobBlock position
     * @param settler      the settler taking the place
     * @param settlerName  the settler name (for display)
     * @param settlementId the settler's settlement id ({@code -1} if homeless)
     * @param currentJobs  the job types the settler already has
     * @param job          the Job
     * @param holder       the settler to replace
     * @return {@link AssignResult#OK}, {@link AssignResult#NOT_HOLDER} if the holder does not hold the Job, or the reason
     *         the settler cannot take it
     */
    static AssignResult replace(SettlementData data, BlockPos jobBlock, UUID settler, String settlerName, int settlementId,
            Collection<Job> currentJobs, Job job, UUID holder) {
        AssignResult refused = refusal(data, jobBlock, settler, settlementId, currentJobs, job);
        if (refused != AssignResult.OK) {
            return refused;
        }
        SettlementBlock block = JobBlockSite.blockAt(data, jobBlock).orElseThrow();
        if (JobPlaces.holders(block, job).stream().noneMatch(held -> held.id().equals(holder))) {
            return AssignResult.NOT_HOLDER;
        }
        // The holder goes first without a full check: after a JobBlock downgrade the Job may stay full without it.
        block.removeAssignee(holder);
        MissionOffers.removeAssignee(data, jobBlock, holder);
        endLostPost(data, jobBlock, holder);
        add(data, jobBlock, block, settler, settlerName, job);
        return AssignResult.OK;
    }

    /**
     * The refusals of an apprentice assignment that the settlement data alone decides ({@link Apprentices}).
     */
    static AssignResult apprenticeRefusal(SettlementData data, BlockPos jobBlock, UUID settler, int settlementId, Collection<Job> currentJobs,
            Job job) {
        AssignResult refused = refusal(data, jobBlock, settler, settlementId, currentJobs, job);
        if (refused != AssignResult.OK) {
            return refused;
        }
        SettlementBlock block = JobBlockSite.blockAt(data, jobBlock).orElseThrow();
        int places = SettlementRules.apprenticePlaces(block.level());
        if (places == 0) {
            return AssignResult.APPRENTICE_LEVEL;
        }
        if (block.apprentices().size() >= places) {
            return AssignResult.APPRENTICE_FULL;
        }
        return block.assignees().stream().noneMatch(assignee -> assignee.job() == job) ? AssignResult.NO_MASTER : AssignResult.OK;
    }

    /** Every refusal of an assignment except a full Job. */
    private static AssignResult refusal(SettlementData data, BlockPos jobBlock, UUID settler, int settlementId, Collection<Job> currentJobs,
            Job job) {
        AssignResult checked = check(data, jobBlock, settler, settlementId);
        if (checked != AssignResult.OK) {
            return checked;
        }
        SettlementBlock block = JobBlockSite.blockAt(data, jobBlock).orElseThrow();
        if (JobPlaces.line(block, job).isEmpty()) {
            return AssignResult.NOT_OFFERED;
        }
        // The Guard offered a second Guard Post reads that it is a Guard already; a Mission Job reads as the second one.
        if (currentJobs.contains(job) && job.category() != JobCategory.MISSION) {
            return AssignResult.DUPLICATE;
        }
        return secondOfItsKind(job, currentJobs).orElse(AssignResult.OK);
    }

    /** The refusal of a Job that would be the second one of a category a settler holds once, empty if it is none. */
    private static Optional<AssignResult> secondOfItsKind(Job job, Collection<Job> jobs) {
        Optional<AssignResult> heldOnce = switch (job.category()) {
            case MISSION -> Optional.of(AssignResult.MISSION_JOB);
            case GUARD -> Optional.of(AssignResult.GUARD_JOB);
            default -> Optional.empty();
        };
        return heldOnce.filter(refusal -> jobs.stream().anyMatch(held -> held.category() == job.category()));
    }

    private static void add(SettlementData data, BlockPos jobBlock, SettlementBlock block, UUID settler, String settlerName, Job job) {
        block.mutableAssignees().add(new SettlementBlock.Assignee(settler, settlerName, job));
        if (job == ModJobs.DELIVERYMAN.get()) {
            // A Clerk with own Deliverymen serves itself: it is no Served Clerk any more.
            JobBlockSite.at(data, jobBlock).ifPresent(site -> site.settlement().blocks()
                    .forEach(other -> other.mutableServed().remove(jobBlock)));
        }
        data.changed();
    }

    /**
     * The job switcher's choices (vault {@code Systems/Jobs.md}): the other Jobs unlocked at the settler's JobBlock it
     * may switch to. A Job sharing the settler's places (same Base Job) always has room; a Job with own places (the
     * Clerk JobBlock's Deliveryman) needs a free one. Jobs the settler holds at other JobBlocks and a second Mission or
     * Guard Job are left out, as the job picker refuses them.
     *
     * @param data      the dimension's settlement data
     * @param jobBlock  the JobBlock the settler works
     * @param settler   the settler UUID
     * @param otherJobs the Jobs the settler holds at other JobBlocks
     * @return the Jobs it may switch to, in picker order; empty if it does not work the JobBlock
     */
    public static List<Job> switchOptions(SettlementData data, BlockPos jobBlock, UUID settler, Collection<Job> otherJobs) {
        Optional<SettlementBlock> block = JobBlockSite.blockAt(data, jobBlock);
        Optional<SettlementBlock.Assignee> own = block.flatMap(found -> found.assignee(settler));
        if (own.isEmpty()) {
            return List.of();
        }
        Job current = own.get().job();
        return JobPlaces.lines(block.get()).stream()
                .filter(line -> line.job() != current && !otherJobs.contains(line.job()))
                .filter(line -> secondOfItsKind(line.job(), otherJobs).isEmpty())
                .filter(line -> base(line.job()) == base(current) || !line.full())
                .map(JobPlaces.Line::job).toList();
    }

    /**
     * Switches the Job a settler holds at a JobBlock to one of its {@link #switchOptions}, keeping its place in the
     * block's assignee order. On a Mission Board its mission assignments are removed (the missions stay locked), as
     * the new Mission Job may not be allowed on them.
     * <p>Edits only the JobBlock side: game code goes through {@link SettlementWorld}, which keeps the settler's job list
     * and Workplace in sync; GameTests that build settlement data without settler entities use {@code TestAssignments}.
     *
     * @param data      the dimension's settlement data
     * @param jobBlock  the JobBlock the settler works
     * @param settler   the settler UUID
     * @param otherJobs the Jobs the settler holds at other JobBlocks
     * @param job       the new Job
     * @return whether the Job was switched
     */
    static boolean switchJob(SettlementData data, BlockPos jobBlock, UUID settler, Collection<Job> otherJobs, Job job) {
        if (!switchOptions(data, jobBlock, settler, otherJobs).contains(job)) {
            return false;
        }
        JobBlockSite.blockAt(data, jobBlock).orElseThrow().setAssigneeJob(settler, job);
        MissionOffers.removeAssignee(data, jobBlock, settler);
        endLostPost(data, jobBlock, settler);
        if (job == ModJobs.DELIVERYMAN.get()) {
            JobBlockSite.at(data, jobBlock).ifPresent(site -> site.settlement().blocks().forEach(other -> other.mutableServed().remove(jobBlock)));
        }
        data.changed();
        return true;
    }

    /**
     * @param data     the dimension's settlement data
     * @param jobBlock a JobBlock position
     * @param settler  a settler UUID
     * @param job      a Job
     * @return whether the settler holds that Job at another JobBlock of the same settlement
     */
    public static boolean holdsElsewhere(SettlementData data, BlockPos jobBlock, UUID settler, Job job) {
        return JobBlockSite.at(data, jobBlock).stream().flatMap(site -> site.settlement().blocks().stream())
                .filter(block -> !block.pos().equals(jobBlock))
                .anyMatch(block -> block.assignee(settler).filter(assignee -> assignee.job() == job).isPresent()
                        || block.apprentice(settler).filter(apprentice -> apprentice.job() == job).isPresent());
    }

    private static Job base(Job job) {
        return job.parent().orElse(job);
    }

    /**
     * Frees a JobBlock of all its settlers (and removes their mission assignments, see {@link #unassign(SettlementData, BlockPos, UUID)}).
     * <p>Edits only the JobBlock side: game code goes through {@link SettlementWorld}, which keeps the settler's job list
     * and Workplace in sync; GameTests that build settlement data without settler entities use {@code TestAssignments}.
     *
     * @param data     the dimension's settlement data
     * @param jobBlock the JobBlock position
     * @return the settlers that worked it
     */
    static List<UUID> unassign(SettlementData data, BlockPos jobBlock) {
        Optional<SettlementBlock> block = JobBlockSite.blockAt(data, jobBlock);
        List<UUID> previous = block.map(SettlementBlock::everyone).orElse(List.of());
        if (!previous.isEmpty()) {
            block.get().clearAssignees();
            previous.forEach(settler -> {
                MissionOffers.removeAssignee(data, jobBlock, settler);
                endLostPost(data, jobBlock, settler);
            });
            releaseUntendedPatients(data, block.get());
            data.changed();
        }
        return previous;
    }

    /**
     * Removes one settler from a JobBlock; on a Mission Board its mission assignments are removed (the missions stay
     * locked).
     * <p>Edits only the JobBlock side: game code goes through {@link SettlementWorld}, which keeps the settler's job list
     * and Workplace in sync; GameTests that build settlement data without settler entities use {@code TestAssignments}.
     *
     * @param data     the dimension's settlement data
     * @param jobBlock the JobBlock position
     * @param settler  the settler UUID
     * @return whether the settler worked it
     */
    static boolean unassign(SettlementData data, BlockPos jobBlock, UUID settler) {
        Optional<SettlementBlock> block = JobBlockSite.blockAt(data, jobBlock);
        boolean removed = block.map(b -> b.removeAssignee(settler)).orElse(false);
        if (removed) {
            MissionOffers.removeAssignee(data, jobBlock, settler);
            endLostPost(data, jobBlock, settler);
            releaseUntendedPatients(data, block.orElseThrow());
            data.changed();
        }
        return removed;
    }

    private static void endLostPost(SettlementData data, BlockPos jobBlock, UUID settler) {
        JobBlockSite.at(data, jobBlock).ifPresent(site -> site.settlement().endLostPost(settler));
    }

    /**
     * With no Doctor left, the patients of an Infirmary get up (vault {@code Jobs/Doctor.md}); its beds stay bound and its
     * heal pool stays. A Doctor that is replaced hands them over to the new one.
     */
    private static void releaseUntendedPatients(SettlementData data, SettlementBlock block) {
        if (!block.infirmary().beds().isEmpty()
                && block.assignees().stream().noneMatch(assignee -> assignee.job() == ModJobs.DOCTOR.get())) {
            data.updateInfirmary(block, InfirmaryState::withoutPatients);
        }
    }

    /**
     * Sets leaf collection of a Lumberjack Block.
     *
     * @param data     the dimension's settlement data
     * @param jobBlock the JobBlock position
     * @param on       whether leaves are collected
     * @return the state now: whether leaves are collected (false without a JobBlock there)
     */
    public static boolean setLeaves(SettlementData data, BlockPos jobBlock, boolean on) {
        Optional<SettlementBlock> block = JobBlockSite.blockAt(data, jobBlock);
        block.filter(found -> found.collectLeaves() != on).ifPresent(found -> {
            found.setCollectLeaves(on);
            data.changed();
        });
        return block.map(SettlementBlock::collectLeaves).orElse(false);
    }

    /**
     * Sets the "Auto supply" option of a Clerk JobBlock.
     *
     * @param data     the dimension's settlement data
     * @param jobBlock the Clerk JobBlock position
     * @param on       whether missing tools, food and clothing are made and delivered for the settlers of its JobBlocks
     * @return the state now: whether the supply is on (true without a JobBlock there, the default)
     */
    public static boolean setAutoSupply(SettlementData data, BlockPos jobBlock, boolean on) {
        Optional<SettlementBlock> block = JobBlockSite.blockAt(data, jobBlock);
        block.filter(found -> found.autoSupply() != on).ifPresent(found -> {
            found.setAutoSupply(on);
            data.changed();
        });
        return block.map(SettlementBlock::autoSupply).orElse(true);
    }

    /**
     * Sets which tool the automatic supply of a Clerk JobBlock takes and orders.
     *
     * @param data       the dimension's settlement data
     * @param jobBlock   the Clerk JobBlock position
     * @param preference the best or the smallest tool
     */
    public static void setToolPreference(SettlementData data, BlockPos jobBlock, ToolPreference preference) {
        JobBlockSite.blockAt(data, jobBlock).filter(found -> found.toolPreference() != preference).ifPresent(found -> {
            found.setToolPreference(preference);
            data.changed();
        });
    }

    /**
     * Sets the treasure option of a Fisherman Block.
     *
     * @param data     the dimension's settlement data
     * @param jobBlock the JobBlock position
     * @param on       whether the Fisherman may catch treasure
     * @return the state now: whether treasure is on (true without a JobBlock there, the default)
     */
    public static boolean setTreasure(SettlementData data, BlockPos jobBlock, boolean on) {
        Optional<SettlementBlock> block = JobBlockSite.blockAt(data, jobBlock);
        block.filter(found -> found.treasure() != on).ifPresent(found -> {
            found.setTreasure(on);
            data.changed();
        });
        return block.map(SettlementBlock::treasure).orElse(true);
    }

    /**
     * Excludes or includes a found resource of a Resource Collection JobBlock (vault
     * {@code Systems/Resource Collection Jobs.md}): the job no longer produces an excluded type.
     *
     * @param data     the dimension's settlement data
     * @param jobBlock the JobBlock position
     * @param job      the Job whose exclusion it is (one Found tab section)
     * @param type     the found resource type
     * @return whether the type is excluded now
     */
    public static boolean toggleExcluded(SettlementData data, BlockPos jobBlock, Job job, Identifier type) {
        Optional<SettlementBlock> block = JobBlockSite.blockAt(data, jobBlock);
        boolean excluded = block.map(found -> found.toggleExcluded(job, type)).orElse(false);
        block.ifPresent(found -> data.changed());
        return excluded;
    }

    /**
     * Keeps the latest scan of a settler working a JobBlock on the JobBlock, per Job, so its Found tab shows it without
     * a settler.
     *
     * @param data     the dimension's settlement data
     * @param jobBlock the JobBlock position
     * @param job      the Job the settler works there
     * @param scan     the scan
     */
    public static void rememberScan(SettlementData data, BlockPos jobBlock, Job job, SavedScan scan) {
        JobBlockSite.blockAt(data, jobBlock).filter(block -> !block.foundScan(job).equals(Optional.of(scan))).ifPresent(block -> {
            block.setFoundScan(job, scan);
            data.changed();
        });
    }

    /**
     * Sets who carries a Producing JobBlock's results: its settler itself or Deliverymen (vault
     * {@code Jobs/Craftsperson.md}).
     *
     * @param data          the dimension's settlement data
     * @param jobBlock      the JobBlock position
     * @param byDeliveryman whether Deliverymen carry them
     * @return the state now: whether Deliverymen carry them (false for a JobBlock that is not producing)
     */
    public static boolean setDelivery(SettlementData data, BlockPos jobBlock, boolean byDeliveryman) {
        Optional<SettlementBlock> block = JobBlockSite.blockAt(data, jobBlock).filter(Patterns::isProducing);
        block.filter(found -> found.byDeliveryman() != byDeliveryman).ifPresent(found -> {
            found.setByDeliveryman(byDeliveryman);
            data.changed();
        });
        return block.map(SettlementBlock::byDeliveryman).orElse(false);
    }

    /**
     * @param data     the dimension's settlement data
     * @param jobBlock a JobBlock position
     * @param settler  a settler UUID
     * @return whether the settler is an assignee or apprentice of that JobBlock
     */
    public static boolean holds(SettlementData data, BlockPos jobBlock, UUID settler) {
        return JobBlockSite.blockAt(data, jobBlock).filter(block -> block.holds(settler)).isPresent();
    }
}
