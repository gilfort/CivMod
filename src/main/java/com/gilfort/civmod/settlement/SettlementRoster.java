package com.gilfort.civmod.settlement;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/**
 * The Roster of a settlement (vault {@code Jobs/Administrator.md}): its settlers as it last saw them and the places of every
 * Job.
 */
public final class SettlementRoster {

    private SettlementRoster() {
    }

    /**
     * The settlers as they are now: a loaded one is looked at again, an unloaded one is listed as it was last seen. A member
     * the settlement never saw is left out until it is loaded.
     *
     * @param level      the settlement's dimension
     * @param settlement a settlement
     * @return its settlers, in the order they joined
     */
    public static List<RosterEntry> settlers(ServerLevel level, Settlement settlement) {
        for (UUID member : settlement.members()) {
            if (level.getEntity(member) instanceof Settler settler && settler.isAlive()) {
                record(settler, settler.getWork().missingNeeds(level));
            }
        }
        return settlement.members().stream().map(settlement::rosterEntry).flatMap(Optional::stream).toList();
    }

    /**
     * Writes down the name, Jobs and levels of a member of a settlement; the needs it misses stay as they were last found, which
     * takes a look at the world. Does nothing for a settler without a settlement.
     *
     * @param settler the settler
     */
    public static void record(Settler settler) {
        write(settler, settlement -> settlement.rosterEntry(settler.getUUID()).map(RosterEntry::missing).orElse(List.of()));
    }

    /**
     * Writes down what a member of a settlement is like now; does nothing for a settler without a settlement.
     *
     * @param settler the settler
     * @param missing the names of the needs it misses
     */
    public static void record(Settler settler, List<Component> missing) {
        write(settler, settlement -> missing);
    }

    /**
     * Notes whether an Administrator is at something else than its Job during its shift; does nothing for a settler that is
     * no Administrator of a settlement.
     *
     * @param settler the settler
     * @param away    whether it is
     */
    public static void recordAway(Settler settler, boolean away) {
        if (!(settler.level() instanceof ServerLevel level)) {
            return;
        }
        SettlementData data = SettlementData.get(level);
        data.settlement(settler.getSettlementId()).ifPresent(settlement -> settlement.rosterEntry(settler.getUUID())
                .ifPresent(entry -> entry.administration().filter(post -> post.away() != away).ifPresent(post -> {
                    settlement.putRosterEntry(settler.getUUID(), new RosterEntry(entry.name(), entry.jobs(), entry.missing(),
                            Optional.of(new RosterEntry.Administration(post.window(), away))));
                    data.setDirty();
                })));
    }

    private static void write(Settler settler, Function<Settlement, List<Component>> missing) {
        if (settler.level() instanceof ServerLevel level) {
            SettlementData data = SettlementData.get(level);
            data.settlement(settler.getSettlementId()).filter(settlement -> settlement.members().contains(settler.getUUID()))
                    .ifPresent(settlement -> {
                        RosterEntry entry = new RosterEntry(settler.getName(), jobs(settler), missing.apply(settlement),
                                administration(settler, settlement));
                        if (settlement.putRosterEntry(settler.getUUID(), entry)) {
                            data.setDirty();
                        }
                    });
        }
    }

    /** The settler's post as Administrator as it holds it now; where it is stays as it was last noted. */
    private static Optional<RosterEntry.Administration> administration(Settler settler, Settlement settlement) {
        boolean away = settlement.rosterEntry(settler.getUUID()).flatMap(RosterEntry::administration)
                .map(RosterEntry.Administration::away).orElse(false);
        return settler.getWorkingJobs().stream().filter(job -> job.jobType() == ModJobs.ADMINISTRATOR.get()).findFirst()
                .map(SettlerJob::window).map(window -> new RosterEntry.Administration(window, away));
    }

    /** The Jobs of a settler by priority; the same Job at two JobBlocks is one. */
    private static List<RosterEntry.JobLevel> jobs(Settler settler) {
        return settler.getJobs().stream()
                .map(job -> new RosterEntry.JobLevel(job.jobType().id(), settler.getSkills().get(job.jobType()).level(),
                        Apprentices.tiers(settler, job.jobType())))
                .distinct().toList();
    }

    /**
     * @param settlement a settlement
     * @return every Job with the places taken and offered, summed over the JobBlocks of the settlement
     */
    public static List<JobPlaces.Line> jobs(Settlement settlement) {
        Map<Job, JobPlaces.Line> sums = new HashMap<>();
        for (SettlementBlock block : settlement.blocks()) {
            for (JobPlaces.Line line : JobPlaces.lines(block)) {
                sums.merge(line.job(), new JobPlaces.Line(line.job(), line.taken(), line.places()),
                        (a, b) -> new JobPlaces.Line(a.job(), a.taken() + b.taken(), a.places() + b.places()));
            }
        }
        return ModJobs.REGISTRY.stream().map(job -> sums.getOrDefault(job, new JobPlaces.Line(job, 0, 0))).toList();
    }
}
