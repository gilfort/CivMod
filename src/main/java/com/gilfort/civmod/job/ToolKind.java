package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.gilfort.civmod.api.GuardProfile;
import com.gilfort.civmod.api.ResourceCollectionProfile;
import com.gilfort.civmod.npc.SettlerJob;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * What the tool of a Job is, as the tool supply sees it ({@link ToolOrders}, {@link WorkRules#missingTool},
 * {@link SettlerWork#tool}): which items count, the item the "tool missing" bubble shows, what a skill allows and requires
 * of it, and which one of several on the belt is the best. A Resource Collection Job's tool is declared by its profile; a
 * Guard Job's tool is its weapon ({@link GuardSpecializationProfile#weapon}, {@link GuardWeapons} for the Guard), an
 * Archaeologian's its brush ({@link MissionBrush}).
 *
 * @param isTool    whether an item stack is a tool of the Job
 * @param icon      the item of the "tool missing" bubble (asked only when it shows)
 * @param ruleOf    what a Job skill allows and requires of the tool
 * @param best      the best tool of a set of stacks under a rule
 * @param preferred between tools of one rank, which is fetched or asked for first: the one that sorts first
 */
record ToolKind(Predicate<ItemStack> isTool, Supplier<Item> icon, IntFunction<ToolStaircase.Rule> ruleOf, Best best,
        Comparator<ItemStack> preferred) {

    /** A tool kind with no preference between tools of one rank. */
    ToolKind(Predicate<ItemStack> isTool, Supplier<Item> icon, IntFunction<ToolStaircase.Rule> ruleOf, Best best) {
        this(isTool, icon, ruleOf, best, (first, second) -> 0);
    }

    /** Picks the best tool among stacks. */
    @FunctionalInterface
    interface Best {

        /** The tool of the highest rank, at every level. */
        Best BY_RANK = (stacks, rule, isTool, workLevel) -> ToolStaircase.best(stacks, rule, isTool);

        /**
         * @param stacks    the stacks to choose from (empty ones included)
         * @param rule      what the Job skill allows
         * @param isTool    which stacks are tools of the Job
         * @param workLevel the level the settler works at, asked only by a pick that depends on it
         * @return the best allowed tool, empty if there is none
         */
        Optional<ItemStack> of(Iterable<ItemStack> stacks, ToolStaircase.Rule rule, Predicate<ItemStack> isTool, IntSupplier workLevel);
    }

    /**
     * @param stacks    the stacks to choose from (empty ones included)
     * @param rule      what the Job skill allows
     * @param workLevel the level the settler works at
     * @return the best allowed tool of this kind among the stacks, empty if there is none
     */
    Optional<ItemStack> best(Iterable<ItemStack> stacks, ToolStaircase.Rule rule, IntSupplier workLevel) {
        return best.of(stacks, rule, isTool, workLevel);
    }

    /**
     * @param profile a Resource Collection Job's profile
     * @return the kind of its tool: the staircase rule of its skill, the best tool is the one of the highest rank
     */
    static ToolKind of(ResourceCollectionProfile profile) {
        return new ToolKind(profile::isTool, profile::toolIcon, skill -> ToolStaircase.rule(profile, skill), Best.BY_RANK);
    }

    /**
     * @param job a Job of a settler
     * @return the kind of its tool, empty for a Job without one (every Resource Collection Job has one, bare-handed ones
     *         find none of their items, a Guard Job has its weapon and an Archaeologian its brush)
     */
    static Optional<ToolKind> of(SettlerJob job) {
        if (MissionBrush.needs(job.jobType())) {
            return Optional.of(MissionBrush.KIND);
        }
        Optional<ResourceCollectionProfile> collecting = job.jobType().profile(ResourceCollectionProfile.class);
        if (collecting.isPresent()) {
            return collecting.map(ToolKind::of);
        }
        return job.jobType().profile(GuardProfile.class).map(profile -> GuardSpecializationProfile.of(job).weapon());
    }
}
