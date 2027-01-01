package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.BrushItem;
import net.minecraft.world.item.Items;

/**
 * The brush of an Archaeologian (vault {@code Jobs/Archaeologian.md}): its job tool, without which it takes no mission.
 * Any brush on the belt counts, there are no tiers. A missing one is fetched from the collect inventory, also shortly
 * before the departure window closes, and ordered from the Home Clerk like any job tool.
 */
public final class MissionBrush {

    static final ToolKind KIND = new ToolKind(stack -> stack.getItem() instanceof BrushItem, () -> Items.BRUSH,
            skill -> ToolStaircase.Rule.NONE, ToolKind.Best.BY_RANK);

    private final SettlerWork shell;
    private final Settler settler;
    private final MissionToolFetch fetch;

    MissionBrush(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
        this.fetch = new MissionToolFetch(shell, KIND);
    }

    /** @return whether that Job's missions need a brush */
    static boolean needs(Job job) {
        return job == ModJobs.ARCHAEOLOGIAN.get();
    }

    /** @return whether the settler needs a brush for that Job and has none */
    public static boolean lacks(Settler settler, SettlerJob job) {
        return needs(job.jobType()) && SettlerTools.best(settler, KIND.isTool()).isEmpty();
    }

    /**
     * The brush loses 1 durability per find, by vanilla's durability rule (so Unbreaking counts). It may break; the finds
     * are all brought anyway.
     *
     * @param settler the settler back from its mission
     * @param job     its Mission Job
     * @param finds   how many finds it brings
     */
    static void wear(Settler settler, SettlerJob job, int finds) {
        if (needs(job.jobType())) {
            settler.getWork().tool(job, KIND).ifPresent(brush -> brush.hurtAndBreak(finds, settler, EquipmentSlot.MAINHAND));
            settler.getInventory().setChanged();
        }
    }

    /** Drops the way of an earlier decision. */
    void abandon() {
        fetch.abandon();
    }

    /** The next search does not wait out the hour ("Try again"). */
    void forgetSearch() {
        fetch.forgetSearch();
    }

    /**
     * Before a mission is picked or started: sees to the brush.
     *
     * @return the walk to the collect inventory if a brush waits there, else empty
     */
    Optional<JobStep> plan(ServerLevel level, SettlerJob job, JobBlockSite site, long dayTime) {
        if (!needs(job.jobType())) {
            return Optional.empty();
        }
        if (!lacks(settler, job)) {
            ToolOrders.settled(level, settler, job, KIND);
            return Optional.empty();
        }
        return fetch.walk(level, job, site, dayTime, shell.toolRule(job, KIND));
    }

    /**
     * @return what happens at the target of the walk to the collect inventory, empty if the target is not that
     */
    Optional<JobStep> tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        return fetch.tickAtTarget(level, job, target);
    }
}
