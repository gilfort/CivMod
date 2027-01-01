package com.gilfort.civmod.job;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.GuardProfile;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.logistics.Stock;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * The weapon of a settler with a Mission Job (vault {@code Systems/Mission Jobs.md}). Any item of the tag
 * {@code civmod:mission_weapons} on the belt counts, up to the tier the skill allows; none is required and no mission waits
 * for one. The supply is about swords only: without a counting weapon the settler fetches an allowed sword from its collect
 * inventory as a Guard fetches its weapon, and with none there its Home Clerk is asked for a plain one ({@link ToolOrders}).
 * Close to the end of the departure window it does neither, so the walk or the queue cannot cost a departure.
 * Armor is part of the clothing ({@link ArmorOrCloth}).
 */
final class MissionWeaponSupply {

    private static final TagKey<Item> WEAPONS = TagKey.create(Registries.ITEM, CivMod.id("mission_weapons"));

    /** The part of the weapons the supply takes and orders, judged with {@link #rule}. */
    static final ToolKind SWORD = new ToolKind(stack -> stack.is(ItemTags.SWORDS), () -> Items.IRON_SWORD, MissionWeaponSupply::rule,
            ToolKind.Best.BY_RANK);

    /** From this day time to the end of the departure window no sword is fetched: enough is left to leave. */
    private static final long FETCH_CUTOFF = MissionRules.DEPARTURE_END - 1000L;

    private final SettlerWork shell;
    private final Settler settler;
    /** The way to the collect inventory while the settler fetches a sword (not saved). */
    private ClerkStorage.@Nullable Visit visit;
    /** The game time the collect inventory may be searched again (not saved). */
    private long searchAfter = Long.MIN_VALUE;

    MissionWeaponSupply(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
    }

    /** @return whether it is a weapon that counts on a mission, whatever its tier */
    static boolean isWeapon(ItemStack stack) {
        return stack.is(WEAPONS);
    }

    /** The tiers of the tool staircase a skill allows, with nothing required and so nothing enchanted. */
    private static ToolStaircase.Rule rule(int skill) {
        return new ToolStaircase.Rule(ToolStaircase.forSkill(skill).allowed(), ToolStaircase.NO_TIER, false);
    }

    /**
     * Before a mission is picked or started: sees to the weapon.
     *
     * @return the walk to the collect inventory if a sword waits there, else empty
     */
    Optional<JobStep> plan(ServerLevel level, SettlerJob job, JobBlockSite site, long dayTime) {
        visit = null;
        ToolStaircase.Rule rule = shell.toolRule(job, SWORD);
        if (ToolStaircase.best(SettlerTools.belt(settler), rule, stack -> stack.is(WEAPONS)).isPresent()) {
            // A Guard Job's sword request is its own.
            if (settler.getJobs().stream().noneMatch(held -> held.jobType().profile(GuardProfile.class).isPresent())) {
                ToolOrders.cancel(level, settler.getUUID(), ToolOrders.byItem(ToolOrders.kindOf(SWORD)));
            }
            return Optional.empty();
        }
        long time = level.getGameTime();
        boolean departureClose = dayTime >= FETCH_CUTOFF && dayTime < MissionRules.DEPARTURE_END;
        if (departureClose || time < searchAfter) {
            return Optional.empty();
        }
        ClerkStorage.Visit way = shell.counters().reachableVisit(level, site.collect(), ClerkStorage.visit(level, site.collect(), dayTime));
        Stock collect = ClerkStorage.stock(level, site.collect(), dayTime, way.counter());
        if (SettlerTools.find(collect, SWORD.isTool(), rule).isEmpty() && !ToolOrders.supply(level, settler, job, SWORD, site)) {
            searchAfter = time + ToolNeeds.SEARCH_INTERVAL;
            return Optional.empty();
        }
        visit = way;
        return Optional.of(JobStep.walk(way.target(), way.reach(), JobStatus.FETCHING_TOOL));
    }

    /**
     * @return what happens at the target of the walk to the collect inventory, empty if the target is not that
     */
    Optional<JobStep> tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        ClerkStorage.Visit way = visit;
        Optional<JobBlockSite> site = JobBlockSite.at(level, job.jobBlock());
        if (way == null || !way.target().equals(target) || site.isEmpty()) {
            return Optional.empty();
        }
        BlockPos collect = site.get().collect();
        if (way.counter() && !shell.counters().waitAtCounter(level, collect)) {
            return Optional.of(JobStep.STAY);
        }
        visit = null;
        Stock stock = ClerkStorage.stock(level, collect, DayClock.dayTime(level), way.counter());
        if (!SettlerTools.swap(settler, stock, SWORD, shell.toolRule(job, SWORD), ToolOrders.preference(site.get()))) {
            // No free belt slot, or the sword is gone: the next search waits an hour.
            searchAfter = level.getGameTime() + ToolNeeds.SEARCH_INTERVAL;
        } else if (stock.counter()) {
            ClerkCounter.handOut(level, collect, true);
        }
        return Optional.of(JobStep.DONE);
    }

    /**
     * @return whether the Job's end ends its sword request
     */
    static boolean ordersSword(SettlerJob job) {
        return job.jobType().category() == JobCategory.MISSION;
    }
}
