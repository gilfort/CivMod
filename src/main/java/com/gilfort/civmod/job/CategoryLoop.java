package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobBlockSite;

import java.util.Optional;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * The work loop of one {@link JobCategory}, driven by the Settler Shell ({@link SettlerWork}; vault
 * {@code Systems/Job Categories.md}). The shell runs schedule, walking, food, sleep, job priorities, status, EXP and
 * the catch-up driver, picks the active Job by priority and hands control to the loop of that Job's category.
 * <p>
 * A loop answers the shell with {@link JobStep}s (walk to a target, deliver, wait, blocked, skip, pause / hold, work,
 * done): it never changes the settler's activity, walking target or active job itself, and a job's status changes
 * through a step or, outside one (catch-up, a status between steps), through the job's {@link Workplace} only. The
 * shell applies each step after the loop returned ({@link SettlerWork#apply}).
 * <p>
 * One instance per settler, shared by all of its jobs of that category; per-job state (buffer, status, work place of
 * the day, scan) lives in the job's {@link Workplace}; a loop keeps its own loop state and uses the shell's shared
 * services (Workplace and buffer, effective level, EXP, catch-up delivery, counters, the hand, announcements) through
 * the {@link SettlerWork} it was created for.
 */
interface CategoryLoop {

    /**
     * Plans the next step of a job; called at every decision for the jobs in priority order until one can work.
     *
     * @param level   the level
     * @param job     the job
     * @param site    the job's JobBlock site
     * @param day     the day
     * @param dayTime the time of day
     * @return what the job wants next ({@link JobStep}); the shell applies it
     */
    JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime);

    /**
     * Called at a decision for a job of this loop that was not planned because a higher priority job works.
     *
     * @param level   the level
     * @param job     the job
     * @param day     the day
     * @param dayTime the time of day
     */
    default void outranked(ServerLevel level, SettlerJob job, long day, long dayTime) {
    }

    /**
     * Called for every job of this loop when the settler's work day is over (live after work, catch-up at the end of
     * the work hours).
     *
     * @param level the level
     * @param job   the job
     */
    default void dayEnded(ServerLevel level, SettlerJob job) {
    }

    /**
     * The job's window is over while its work may still be running: the current step is finished first. Called at every
     * decision until it answers empty; {@link #dayEnded} then ends the job's work.
     *
     * @param level   the level
     * @param job     the job
     * @param site    the job's JobBlock site
     * @param day     the day
     * @param dayTime the time of day
     * @return the step that finishes what is in hand, empty if nothing is (the default)
     */
    default Optional<JobStep> finishStep(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        return Optional.empty();
    }

    /**
     * Catch-up: the job's window is over. By default the job's work ends as at the end of the work day.
     *
     * @param level   the level
     * @param job     the job
     * @param dayTime the simulated day time
     */
    default void windowPassed(ServerLevel level, SettlerJob job, long dayTime) {
        dayEnded(level, job);
    }

    /**
     * Called at every decision while the settler is in a step of this loop, before anything else is decided.
     *
     * @param level the level
     * @param job   the active job
     * @return a step that holds the decision ({@link JobStep.Pause}, {@link JobStep.Hold}, {@link JobStep.Wait}, e.g. a
     *         work break), or {@link JobStep.Skip} to decide as usual
     */
    JobStep holdsDecision(ServerLevel level, SettlerJob job);

    /**
     * Called every tick while the settler has reached the target of a step of this loop.
     *
     * @param level  the level
     * @param job    the active job
     * @param target the target of the step
     * @return {@link JobStep#WORK} / {@link JobStep#STAY} to go on, {@link JobStep.Done} when the step is over
     */
    JobStep tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target);

    /**
     * Whether everything a job needs for catch-up is loaded and prepared (starts preparing it otherwise).
     *
     * @param level   the level
     * @param job     the job
     * @param site    the job's JobBlock site (already loaded together with its drop-off)
     * @param day     the day
     * @param dayTime the time of day
     * @return whether the job is ready
     */
    boolean catchUpReady(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime);

    /** Resets per-run state before a catch-up run; nothing by default. */
    default void startCatchUp() {
    }

    /**
     * Called when a catch-up run is complete, before the settler's missed time is cleared; nothing by default.
     *
     * @param level the level
     */
    default void catchUpFinished(ServerLevel level) {
    }

    /**
     * Simulates work of a job during catch-up. A job that cannot go on is ended with {@link SettlerCatchUp#endJob}.
     *
     * @param level     the level
     * @param job       the job
     * @param day       the day
     * @param workTicks the work ticks available
     * @param span      the simulated day time and work span of the hour
     * @return the rolls made and the work ticks left over for the next job
     */
    SimulatedWork simulateWork(ServerLevel level, SettlerJob job, long day, double workTicks, SimulatedSpan span);

    /**
     * Whether the shell may teleport the settler to the target of its step when it makes no progress there for the anti-stuck
     * time ({@code CivModConfig.antiStuckTicks()}). A loop that must never beam the settler somewhere (an Undertaker on its way to
     * a corpse) says no and gives up on a target it cannot reach by itself.
     *
     * @param job the active job
     * @return whether a settler that is stuck is teleported; by default it is
     */
    default boolean teleportsWhenStuck(SettlerJob job) {
        return true;
    }

    /**
     * Whether the settler, standing at the target of its current step, works the block there in a way players must
     * not disturb (vault {@code Systems/Jobs.md}: a Producing Job crafting at its station). Players cannot open the
     * block's GUI then.
     *
     * @param job the job
     * @return whether the step's target is in use; by default it is not (trees, stone, water have no player lock)
     */
    default boolean usesTarget(SettlerJob job) {
        return false;
    }

    /**
     * Whether the job, while it uses its target ({@link #usesTarget}), also works another block players must not open
     * (the Smelter's further parallel furnaces with a charge running).
     *
     * @param job the job
     * @param pos a block other than the target
     * @return whether it is in use; by default no other block is
     */
    default boolean usesPlace(SettlerJob job, BlockPos pos) {
        return false;
    }

    /**
     * The item the "Missing materials" bubble of a job shows.
     *
     * @param job the job, whose status is "Missing materials"
     * @return the item, empty for the general icon; by default empty
     */
    default Optional<Item> missingItem(SettlerJob job) {
        return Optional.empty();
    }

    /**
     * Whether an item stays in the job's buffer when it is delivered to the drop-off (the Smelter's fuel rests).
     *
     * @param job   the job
     * @param stack an item in the buffer
     * @return whether it stays; by default everything is delivered
     */
    default boolean keeps(SettlerJob job, ItemStack stack) {
        return false;
    }

    /**
     * Forgets the loop's own state of a removed job (the shell drops the job's {@link Workplace}).
     *
     * @param jobBlock the JobBlock position
     */
    default void forget(BlockPos jobBlock) {
    }

    /**
     * Restores the saved state of this loop.
     *
     * @param snapshot the saved work state of the settler
     */
    default void restore(WorkSave.BuffersSnapshot snapshot) {
    }

    /**
     * Result of simulated work.
     *
     * @param rolls     production rolls made (counted against the catch-up budget)
     * @param remaining work ticks left over for the next job
     */
    record SimulatedWork(int rolls, double remaining) {
    }
}
