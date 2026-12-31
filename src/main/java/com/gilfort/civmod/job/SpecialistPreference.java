package com.gilfort.civmod.job;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.function.Supplier;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.OwnStep;
import com.gilfort.civmod.logistics.Pattern;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.google.common.base.Suppliers;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.crafting.Recipe;

/**
 * Specialists first (vault {@code Systems/Sub-Requests.md}): a producer leaves a request to a free settler of the
 * settlement whose job factor of the day is higher and who can make it. One instance serves one pick; the other
 * producers are only looked up once a request is there to be taken.
 */
final class SpecialistPreference {

    /**
     * When a request is picked.
     *
     * @param day     the day (catch-up: the simulated one)
     * @param dayTime the day time (catch-up: the simulated one)
     * @param now     the clock of the skips (live: game time, catch-up: the simulated clock)
     */
    record Moment(long day, long dayTime, long now) {
    }

    /**
     * The producer about to pick a request.
     *
     * @param settler   the settler
     * @param jobFactor its job factor of the day at its JobBlock
     * @param moment    when it picks
     */
    record Picker(Settler settler, double jobFactor, Moment moment) {
    }

    /**
     * A free settler with a higher job factor, and what it can make now.
     *
     * @param own      the step of its Job, if it has one
     * @param patterns its usable checked patterns a request can be served with, those short of a tool or station left out
     * @param skips    the requests it could not cover when it last tried
     */
    private record Specialist(Optional<OwnStep> own, List<Pattern> patterns, Map<UUID, Long> skips) {

        boolean canMake(ServerLevel level, Request request) {
            return !skips.containsKey(request.id()) && (own.filter(step -> step.claims(level, request)).isPresent()
                    || patterns.stream().anyMatch(pattern -> request.servedByPattern(pattern.output())));
        }
    }

    private final ServerLevel level;
    private final Settlement settlement;
    private final Picker picker;
    private final Supplier<List<Specialist>> specialists = Suppliers.memoize(this::find);

    SpecialistPreference(ServerLevel level, Settlement settlement, Picker picker) {
        this.level = level;
        this.settlement = settlement;
        this.picker = picker;
    }

    /** Whether the picker leaves the request to a free specialist. */
    boolean holdsBack(Request request) {
        return specialists.get().stream().anyMatch(specialist -> specialist.canMake(level, request));
    }

    private List<Specialist> find() {
        return settlement.blocks().stream().filter(SettlementBlock::connected)
                .flatMap(block -> block.assignees().stream()
                        .filter(assignee -> !assignee.id().equals(picker.settler().getUUID()) && Patterns.hasLibrary(block, assignee.job())
                                && mayOutrank(assignee.job()))
                        .flatMap(assignee -> specialist(block, assignee.id()).stream()))
                .toList();
    }

    /** Whether the Job's factor can be higher than the picker's at all, with the best station extra. */
    private boolean mayOutrank(Job job) {
        return job.jobFactor() > picker.jobFactor()
                || JobBalancing.of(job).stationExtras().stream().flatMap(List::stream).anyMatch(extra -> extra.jobFactor() > picker.jobFactor());
    }

    /** The settler with that id as a specialist at the JobBlock, empty if it is none or not free. */
    private Optional<Specialist> specialist(SettlementBlock block, UUID id) {
        if (!(level.getEntity(id) instanceof Settler settler) || settler.isRemoved()) {
            return Optional.empty();
        }
        Optional<SettlerJob> held = settler.jobAt(block.pos()).filter(job -> !job.apprentice());
        Optional<JobBlockSite> site = JobBlockSite.at(level, block.pos());
        if (held.isEmpty() || site.isEmpty() || !free(settler, held.get())
                || !(settler.getWork().loop(held.get()) instanceof ProducingLoop loop)) {
            return Optional.empty();
        }
        SettlerJob job = held.get();
        OptionalDouble factor = loop.jobFactorOfDay(level, job, site.get(), picker.moment().day());
        if (factor.isEmpty() || factor.getAsDouble() <= picker.jobFactor()) {
            return Optional.empty();
        }
        Map<ResourceKey<Recipe<?>>, Component> needs = block.needs(job.jobType());
        List<Pattern> patterns = ProducingLoop.requestable(level, Patterns.usable(level, block, job.jobType())).stream()
                .filter(pattern -> pattern.recipe().filter(needs::containsKey).isEmpty()).toList();
        Map<UUID, Long> skips = settler.getWork().workplaces().existing(job.jobBlock()).map(Workplace::skips).orElse(Map.of());
        return Optional.of(new Specialist(Patterns.profile(job.jobType()).ownStep(), patterns, skips));
    }

    /**
     * Free: on shift, without a request of its own, not held up at this Job and not at a Job of higher priority.
     */
    private boolean free(Settler settler, SettlerJob job) {
        SettlerWork work = settler.getWork();
        Schedule.DayTimes times = work.dayTimes(picker.moment().day());
        boolean onShift = !settler.isAway() && job.openAt(picker.moment().dayTime()) && picker.moment().dayTime() >= times.wake()
                && picker.moment().dayTime() < times.workEnd() && settler.getFood().level() > 0 && !work.bedRest().keptInBed(level);
        if (!onShift || settlement.requests().stream().anyMatch(request -> request.claimOf(settler.getUUID()).isPresent())) {
            return false;
        }
        boolean catchingUp = work.catchUp().pending();
        boolean heldUp = work.workplaces().existing(job.jobBlock())
                .map(workplace -> catchingUp && workplace.catchUpEnded() || workplace.isBlocked(level.getGameTime()) || workplace.status().isBlocked())
                .orElse(false);
        Optional<SettlerJob> other = catchingUp ? work.catchUp().busyJob() : work.activeJob();
        List<SettlerJob> jobs = settler.getJobs();
        return !heldUp && other.filter(busy -> busy.openAt(picker.moment().dayTime()) && jobs.indexOf(busy) >= 0 && jobs.indexOf(busy) < jobs.indexOf(job))
                .isEmpty();
    }
}
