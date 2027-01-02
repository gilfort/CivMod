package com.gilfort.civmod.job;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.mission.MapSearches;
import com.gilfort.civmod.mission.Mission;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.mission.MissionVillagers;
import com.gilfort.civmod.mission.Missions;
import com.gilfort.civmod.mission.OutcomeRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerDeath;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.MissionOffers;
import com.gilfort.civmod.settlement.SettlementAchievements;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;

/**
 * Work loop of the Mission Job Category (vault {@code Systems/Mission Jobs.md}). A settler whose Mission Job gets its
 * turn asks its board for a mission ({@link MissionPicks}); a reserved mission is taken off the offer and the settler
 * leaves at the start of the workday: it walks out of the settlement (like a foraging settler) and vanishes at the
 * border or after {@value #LEAVE_WALK_TICKS} ticks, is away (invisible, no AI, no hunger) until the mission's return
 * time and reappears where it vanished in the evening, with loot in the job's buffer and EXP – also during catch-up.
 * An Adventurer back from a Villager mission brings vanilla Villagers instead of loot and leads them to the board (during
 * catch-up they appear there). A map mission searches for a place while the settler is away ({@link MissionMaps}) and brings
 * a map of it; the settler stays away until the search is done. A settler that dies on the mission does not reappear: it is
 * removed with everything it carried.
 */
final class MissionLoop implements CategoryLoop {

    /** Players within this distance hear about a return. */
    private static final double RETURN_RANGE = 32.0;
    /** Ticks a departing settler walks out before it vanishes. */
    static final int LEAVE_WALK_TICKS = 600;
    /** Ticks an Adventurer leads its Villagers before they walk on to the board alone. */
    static final int LEAD_TICKS = 1200;

    private final SettlerWork shell;
    private final Settler settler;
    private final MissionWeaponSupply weapons;
    private final MissionBrush brush;
    private @Nullable MissionTrip trip;
    /** Where a departing settler walks to (not saved: recomputed after loading). */
    private @Nullable BlockPos leaveTarget;
    private long leaveStart;
    /**
     * The return time of the last mission, {@code -1} if none (not saved: a world loaded between the return and the
     * settler's own end of work lets it work for the rest of that window).
     */
    private long returnedAt = -1L;
    /** Outcomes used instead of the rolls, in order, the last one repeating (tests only, not saved). */
    private final Deque<MissionRules.Outcome> forcedOutcomes = new ArrayDeque<>();
    /**
     * The Villagers an Adventurer back from a Villager mission leads to its board, null when it leads none (not saved: after
     * loading they stay where they are as vanilla Villagers).
     */
    private @Nullable Lead lead;

    /**
     * Villagers led to a Mission Board.
     *
     * @param board     the Mission Board
     * @param villagers the Villagers' UUIDs
     * @param start     the game time the lead began
     */
    private record Lead(BlockPos board, List<UUID> villagers, long start) {
    }

    /**
     * @param shell the Settler Shell driving this loop
     */
    MissionLoop(SettlerWork shell) {
        this.shell = shell;
        this.settler = shell.settler();
        this.weapons = new MissionWeaponSupply(shell);
        this.brush = new MissionBrush(shell);
    }

    /**
     * @return whether the settler is away on a mission (vanished outside the settlement)
     */
    boolean isAway() {
        return trip != null && trip.gone();
    }

    /**
     * @return whether the settler has left for a mission (walking out or away)
     */
    boolean departed() {
        return trip != null && trip.departed();
    }

    /**
     * @return whether the settler leads Villagers to the Mission Board
     */
    boolean leading() {
        return lead != null;
    }

    /**
     * @return whether the settler holds a reserved mission or is away on one
     */
    boolean hasTrip() {
        return trip != null;
    }

    /**
     * @param dayTime the day time
     * @return whether a reserved mission is due to leave now
     */
    boolean departureDue(long dayTime) {
        return trip != null && !trip.departed() && dayTime < MissionRules.DEPARTURE_END;
    }

    /**
     * @param day the day
     * @return the day time the settler came back from a mission on that day; empty if it did not
     */
    OptionalLong returnedOn(long day) {
        return returnedAt >= 0 && DayClock.day(returnedAt) == day ? OptionalLong.of(DayClock.dayTime(returnedAt)) : OptionalLong.empty();
    }

    /**
     * @return the reserved or current mission
     */
    Optional<MissionTrip> trip() {
        return Optional.ofNullable(trip);
    }

    /**
     * @param outcomes the outcomes of the following rolls instead of random ones, in order; the last one repeats
     */
    void forceOutcome(MissionRules.Outcome... outcomes) {
        forcedOutcomes.clear();
        forcedOutcomes.addAll(List.of(outcomes));
    }

    // ---------------------------------------------------------------- persistence

    @Override
    public void restore(WorkSave.BuffersSnapshot snapshot) {
        trip = snapshot.trip().orElse(null);
    }

    // ---------------------------------------------------------------- decisions

    @Override
    public JobStep plan(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        BlockPos board = job.jobBlock();
        if (departed()) {
            return leave(level);
        }
        if (lead != null) {
            return lead(level);
        }
        if (!shell.buffer(board).isEmpty()) {
            return JobStep.DELIVER;
        }
        if (trip != null && !trip.board().equals(board)) {
            forget(trip.board());
        }
        // Both ways lead to the collect inventory: one of an earlier decision must not answer for the other.
        weapons.abandon();
        brush.abandon();
        Optional<JobStep> fetch = weapons.plan(level, job, site, dayTime).or(() -> brush.plan(level, job, site, dayTime));
        if (fetch.isPresent()) {
            return fetch.get();
        }
        if (MissionBrush.lacks(settler, job)) {
            if (trip != null) {
                giveBack(level);
            }
            stayHome(level, board, JobStatus.NO_TOOL);
            return JobStep.skip();
        }
        if (trip == null) {
            MissionPicks.request(level, board, settler);
            return JobStep.skip();
        }
        if (dayTime < MissionRules.DEPARTURE_END) {
            return depart(level, job, day);
        }
        return new JobStep.Wait(JobStatus.WAITING_DEPARTURE);
    }

    /**
     * A mission was picked for this settler: it is off the offer and reserved until the settler leaves.
     *
     * @param board    the Mission Board
     * @param mission  the mission
     * @param assigned whether the player assigned the mission to this settler
     */
    void reserve(BlockPos board, Identifier mission, boolean assigned) {
        trip = new MissionTrip(board, mission, -1L, Optional.empty(), assigned, 0.0);
        shell.setStatus(board, JobStatus.WAITING_DEPARTURE);
    }

    /**
     * No mission fits: the Mission Job waits a while and the settler works its next priority. Loot still to deliver
     * keeps the job going (blocking it would stop the delivery).
     *
     * @param level the level
     * @param board the Mission Board
     */
    void noMission(ServerLevel level, BlockPos board) {
        stayHome(level, board, JobStatus.NO_MISSION);
    }

    private void stayHome(ServerLevel level, BlockPos board, JobStatus why) {
        if (shell.buffer(board).isEmpty()) {
            shell.workplace(board).block(why, level.getGameTime());
        }
    }

    /** The reserved mission goes back to the board, still assigned to this settler if the player assigned it. */
    private void giveBack(ServerLevel level) {
        MissionTrip reserved = Objects.requireNonNull(trip);
        MissionOffers.giveBack(SettlementData.get(level), reserved.board(), reserved.mission(),
                reserved.assigned() ? Optional.of(settler.getUUID()) : Optional.empty(), reserved.assigned());
        trip = null;
    }

    /** The next search for a missing tool does not wait out the hour ("Try again"). */
    void forgetSearch() {
        weapons.forgetSearch();
        brush.forgetSearch();
    }

    /**
     * @param settler a settler
     * @return whether it takes no mission: any health is missing, with or without a Doctor (vault {@code Jobs/Doctor.md})
     */
    static boolean tooHurt(Settler settler) {
        return settler.getHealth() < settler.getMaxHealth();
    }

    private JobStep depart(ServerLevel level, SettlerJob job, long day) {
        MissionTrip reserved = trip;
        Optional<Mission> mission = reserved == null ? Optional.empty() : Missions.get(level.registryAccess(), reserved.mission());
        if (reserved == null || mission.isEmpty()) {
            // The mission was removed from the datapacks since it was reserved.
            trip = null;
            return JobStep.skip(JobStatus.IDLE);
        }
        if (tooHurt(settler)) {
            // Hurt since the mission was reserved: it stays home, and the mission goes back to the board.
            giveBack(level);
            noMission(level, reserved.board());
            return JobStep.skip();
        }
        trip = reserved.departing(MissionRules.returnTime(day, mission.get().days()))
                .withSuccessBonus(MissionProvisions.take(level, shell, mission.get().days()));
        MissionMaps.depart(level, shell, job, trip, mission.get());
        settler.getClothing().onMission(day, DayClock.day(trip.returnTime()));
        leaveTarget = null;
        return leave(level);
    }

    /**
     * Walks out of the settlement (the shell's anti-stuck teleport keeps it going).
     *
     * @param level the level
     * @return the walk out
     */
    JobStep leave(ServerLevel level) {
        BlockPos target = leaveTarget;
        if (target == null) {
            target = StandingSpots.outsideSettlement(level, shell.settler());
            leaveTarget = target;
            leaveStart = level.getGameTime();
        }
        return JobStep.walk(target, SettlerWork.REACH, JobStatus.ON_MISSION);
    }

    /**
     * Goes on walking out after the walk was interrupted (e.g. the settler was saved while leaving): the shell walks
     * the job out with {@link #leave}.
     *
     * @return the Mission Job to walk out with, empty if the settler no longer has it (the trip is forgotten)
     */
    Optional<SettlerJob> resumeLeaving() {
        MissionTrip current = trip;
        if (current == null) {
            return Optional.empty();
        }
        Optional<SettlerJob> job = missionJob(shell.jobs(), current.board());
        if (job.isEmpty()) {
            forget(current.board());
        }
        return job;
    }

    /** Vanishes outside the settlement: from now on the settler is away, standing with its Mission Job. */
    private JobStep vanish() {
        trip = Objects.requireNonNull(trip).withExit(settler.blockPosition());
        leaveTarget = null;
        shell.setAway(true);
        return new JobStep.Wait(JobStatus.ON_MISSION);
    }

    @Override
    public void outranked(ServerLevel level, SettlerJob job, long day, long dayTime) {
        // A higher priority has work at the start of the day: the reserved mission goes back to the board (still
        // assigned to this settler if the player assigned it).
        if (trip != null && !trip.departed() && dayTime < MissionRules.DEPARTURE_END) {
            giveBack(level);
            shell.setStatus(job.jobBlock(), JobStatus.IDLE);
        }
    }

    /**
     * Ends the mission once its return time has passed: the settler reappears where it vanished, rolls the outcome,
     * puts the loot into the job's buffer and gains EXP; it then walks back to deliver. A settler whose Mission Job is its
     * top priority right away asks for its next mission.
     *
     * @param level the level
     * @param clock the world time
     * @return whether the settler returned
     */
    boolean returnIfDue(ServerLevel level, long clock) {
        return returnIfDue(level, clock, OptionalLong.empty());
    }

    /**
     * {@link #returnIfDue(ServerLevel, long)} for one simulated hour of catch-up: quiet, the loot goes straight into the
     * drop-off. The delivery counts at the return time, or at the start of the hour when the settler came back while
     * nothing was simulated (at night).
     *
     * @param level the level
     * @param from  the world time at which the simulated hour starts
     * @param to    the world time at which it ends
     * @return whether the settler returned
     */
    boolean returnInCatchUp(ServerLevel level, long from, long to) {
        return returnIfDue(level, to, OptionalLong.of(from));
    }

    /**
     * @param to          the world time the return check runs at
     * @param catchUpFrom the start of the simulated hour; empty in live play
     */
    private boolean returnIfDue(ServerLevel level, long to, OptionalLong catchUpFrom) {
        MissionTrip ended = trip;
        if (ended == null || !ended.departed() || to < ended.returnTime()) {
            return false;
        }
        Optional<SettlerJob> job = missionJob(shell.jobs(), ended.board());
        Optional<Mission> mission = Missions.get(level.registryAccess(), ended.mission());
        if (mission.isPresent() && !MissionMaps.isSearchOverElseRestartLost(level, shell, job, ended, mission.get())) {
            return false;
        }
        // Catch-up delivers straight into the drop-off, at the day time the settler is back in the simulated hour.
        OptionalLong deliveryDayTime = catchUpFrom.isPresent()
                ? OptionalLong.of(DayClock.dayTime(Math.max(catchUpFrom.getAsLong(), ended.returnTime())))
                : OptionalLong.empty();
        trip = null;
        leaveTarget = null;
        returnedAt = ended.returnTime();
        shell.setAway(false);
        BlockPos board = ended.board();
        Optional<JobBlockSite> site = JobBlockSite.at(level, board);
        Optional<MapSearches.Search> found = MissionMaps.takeFound(level, settler);
        if (job.isEmpty() || site.isEmpty()) {
            return true;
        }
        shell.setStatus(board, JobStatus.IDLE);
        // What the return brings happened on the day it was due, also when that is only caught up now.
        long returnDay = DayClock.day(ended.returnTime());
        Optional<Homecoming> home = mission.map(taken -> new Homecoming(job.get(), site.get(), taken, ended.successBonus(), found));
        if (home.isPresent() && shell.onDayResult(returnDay,
                () -> finish(level, home.get(), deliveryDayTime)) == MissionRules.Outcome.DEATH) {
            shell.onDay(returnDay, () -> die(level, board, mission.get()));
            return true;
        }
        if (shell.jobs().get(0).equals(job.get())) {
            MissionPicks.request(level, board, settler);
        }
        return true;
    }

    /**
     * A settler back from its mission.
     *
     * @param job          its Mission Job
     * @param site         the Mission Board
     * @param mission      the mission it was on
     * @param successBonus what the provisions taken at departure add to the success chance
     * @param found        a map mission: its search, if that found a place
     */
    private record Homecoming(SettlerJob job, JobBlockSite site, Mission mission, double successBonus,
            Optional<MapSearches.Search> found) {
    }

    /**
     * Rolls the outcome; a survivor gets its loot, XP, EXP and a return message.
     *
     * @param home           what it comes back to
     * @param catchUpDayTime the day time of a catch-up delivery straight into the drop-off; empty in live play
     */
    private MissionRules.Outcome finish(ServerLevel level, Homecoming home, OptionalLong catchUpDayTime) {
        SettlerJob job = home.job();
        JobBlockSite site = home.site();
        Mission mission = home.mission();
        boolean catchUp = catchUpDayTime.isPresent();
        OutcomeRules rules = OutcomeRules.get();
        int cap = site.skillCap();
        int skill = shell.effectiveLevel(job);
        MissionRules.Chances chances = MissionRules.missionChances(rules, mission, skill, job.jobType(),
                MissionEquipment.odds(settler, job).withSuccessBonus(home.successBonus()));
        MissionRules.Outcome outcome = roll(level, chances);
        if (outcome == MissionRules.Outcome.DEATH && MissionTotem.use(settler)) {
            // A Totem saves only once: whatever the second roll says stands.
            outcome = roll(level, chances);
        }
        if (outcome == MissionRules.Outcome.DEATH) {
            return outcome;
        }
        if (mission.map().isPresent()) {
            // No success roll: the search decides.
            outcome = home.found().isPresent() ? MissionRules.Outcome.SUCCESS : MissionRules.Outcome.FAILED;
        }
        MissionEquipment.wear(settler, job, mission.days());
        Component message = Component.translatable("civmod.settler.mission.returned." + resultKey(mission, outcome),
                settler.getName(), mission.title());
        if (outcome == MissionRules.Outcome.SUCCESS && mission.villagers().isPresent()) {
            int arrived = bringVillagers(level, site.pos(), mission, skill, catchUp);
            message = Component.translatable("civmod.settler.mission.returned.villagers", settler.getName(), arrived);
        } else if (outcome == MissionRules.Outcome.SUCCESS && mission.map().isPresent()) {
            ItemStack map = MissionMaps.deliver(level, site.settlement(), mission, home.found().orElseThrow());
            bringItems(level, site, List.of(map), catchUpDayTime);
        } else if (outcome == MissionRules.Outcome.SUCCESS) {
            int finds = MissionRules.rolls(mission, skill, level.getRandom());
            List<ItemStack> loot = MissionLoot.roll(level, settler, mission, finds, shell.tool(job).orElse(ItemStack.EMPTY));
            MissionBrush.wear(settler, job, finds);
            bringItems(level, site, loot, catchUpDayTime);
        }
        if (outcome == MissionRules.Outcome.SUCCESS) {
            SettlementAchievements.writeFirst(settler, ModSettlementEntryTypes.FIRST_MISSION.get(), job.jobType());
        }
        shell.storeXp(level, job, MissionRules.xp(outcome, mission), catchUpDayTime);
        shell.announce(level, message, RETURN_RANGE);
        shell.gainExp(level, job, MissionRules.exp(outcome, rules, job.jobType().baseExp(), site.level(), mission.recommendedLevel()), cap);
        return outcome;
    }

    /** The end of the lang key of the return message. */
    private static String resultKey(Mission mission, MissionRules.Outcome outcome) {
        if (mission.map().isEmpty()) {
            return outcome.name().toLowerCase(Locale.ROOT);
        }
        return outcome == MissionRules.Outcome.SUCCESS ? "map" : "map.failed";
    }

    /** What comes home goes into the job's buffer, during catch-up straight into the drop-off. */
    private void bringItems(ServerLevel level, JobBlockSite site, List<ItemStack> items, OptionalLong catchUpDayTime) {
        if (catchUpDayTime.isPresent()) {
            shell.catchUp().deliverDirect(level, site, items, catchUpDayTime.getAsLong());
        } else {
            JobBuffer buffer = shell.workplace(site.pos()).buffer();
            items.forEach(buffer::add);
        }
    }

    /** One outcome roll, or the next forced outcome. */
    private MissionRules.Outcome roll(ServerLevel level, MissionRules.Chances chances) {
        MissionRules.Outcome forced = forcedOutcomes.size() > 1 ? forcedOutcomes.poll() : forcedOutcomes.peek();
        return forced != null ? forced : MissionRules.roll(chances, level.getRandom());
    }

    /**
     * The settler did not return: players in its settlement or near it hear about it (also during catch-up, a death is
     * news), then it is removed for good with everything it carried.
     */
    private void die(ServerLevel level, BlockPos board, Mission mission) {
        Component message = Component.translatable("civmod.settler.mission.died", settler.getName(), mission.title());
        SettlerDeath.tell(level, settler, JobBlockSite.at(level, board).map(JobBlockSite::settlement), message);
        settler.perish(level);
    }

    /**
     * The Villagers of a successful Villager mission arrive with the Adventurer and follow it to the board; during catch-up
     * they arrive at the board.
     *
     * @return how many Villagers arrived
     */
    private int bringVillagers(ServerLevel level, BlockPos board, Mission mission, int skill, boolean catchUp) {
        List<Villager> arrived = MissionVillagers.arrive(level, catchUp ? board : settler.blockPosition(), mission, skill, level.getRandom());
        if (!catchUp && !arrived.isEmpty()) {
            arrived.forEach(villager -> MissionVillagers.follow(villager, settler));
            lead = new Lead(board, arrived.stream().map(Villager::getUUID).toList(), level.getGameTime());
        }
        return arrived.size();
    }

    /**
     * The Mission Job of an Adventurer that leads Villagers, so the shell can start the lead outside a job step: the return
     * ends the work day, and the Schedule only asks a job step to hold the evening ({@link #holdsDecision}).
     *
     * @param level the level
     * @return the Mission Job, empty if the settler leads no Villagers (or no longer has the job: the lead ends)
     */
    Optional<SettlerJob> leadingJob(ServerLevel level) {
        Lead current = lead;
        if (current == null) {
            return Optional.empty();
        }
        Optional<SettlerJob> job = missionJob(shell.jobs(), current.board());
        if (job.isEmpty()) {
            endLead(level);
        }
        return job;
    }

    /**
     * Leads the Villagers to the board: the Adventurer walks there and the Villagers follow it (renewed at every decision, so
     * their own strolling does not take over); after {@value #LEAD_TICKS} ticks they walk on alone.
     *
     * @param level the level
     * @return the walk to the board, or a skip once the lead is over
     */
    JobStep lead(ServerLevel level) {
        Lead current = Objects.requireNonNull(lead);
        if (level.getGameTime() - current.start() >= LEAD_TICKS) {
            endLead(level);
            return JobStep.skip(JobStatus.IDLE);
        }
        forEachFollower(level, current, villager -> MissionVillagers.follow(villager, settler));
        return JobStep.walk(current.board(), SettlerWork.REACH, JobStatus.BRINGING_VILLAGERS);
    }

    /** The Villagers walk the last steps to the board on their own; the Adventurer leads no more. */
    private void endLead(ServerLevel level) {
        Lead current = lead;
        if (current != null) {
            forEachFollower(level, current, villager -> MissionVillagers.release(villager, current.board()));
        }
        lead = null;
    }

    private static void forEachFollower(ServerLevel level, Lead current, Consumer<Villager> action) {
        for (UUID id : current.villagers()) {
            if (level.getEntity(id) instanceof Villager villager && villager.isAlive()) {
                action.accept(villager);
            }
        }
    }

    /**
     * @param jobs  a settler's jobs
     * @param board a Mission Board
     * @return the settler's Mission Job at that board
     */
    static Optional<SettlerJob> missionJob(List<SettlerJob> jobs, BlockPos board) {
        return jobs.stream()
                .filter(job -> job.jobBlock().equals(board) && job.jobType().category() == JobCategory.MISSION).findFirst();
    }

    /**
     * @param level the level
     * @return the mission status for the GUI: away on or waiting for a mission, empty without one
     */
    Optional<Component> status(ServerLevel level) {
        if (trip == null) {
            return Optional.empty();
        }
        Component title = Missions.get(level.registryAccess(), trip.mission()).map(Mission::title)
                .orElseGet(() -> Component.literal(trip.mission().toString()));
        return Optional.of(trip.departed() ? Component.translatable("civmod.settler.status.on_mission", title)
                : Component.translatable("civmod.settler.status.mission_reserved", title));
    }

    /**
     * Walking out holds every decision (also the evening) until the settler vanishes; so does leading Villagers back to
     * the board (an Adventurer returns at the end of its work day).
     */
    @Override
    public JobStep holdsDecision(ServerLevel level, SettlerJob job) {
        if (lead != null) {
            return lead(level);
        }
        if (!departed() || isAway()) {
            return JobStep.skip();
        }
        if (leaveTarget == null || level.getGameTime() - leaveStart >= LEAVE_WALK_TICKS) {
            return vanish();
        }
        return new JobStep.Hold(JobStatus.ON_MISSION);
    }

    @Override
    public JobStep tickAtTarget(ServerLevel level, SettlerJob job, BlockPos target) {
        if (lead != null && target.equals(lead.board())) {
            // At the board: the Villagers are home, from now on they are vanilla Villagers.
            endLead(level);
            return JobStep.DONE_STANDING;
        }
        if (departed() && !isAway()) {
            return vanish();
        }
        return weapons.tickAtTarget(level, job, target).or(() -> brush.tickAtTarget(level, job, target)).orElse(JobStep.STAY);
    }

    // ---------------------------------------------------------------- catch-up

    @Override
    public boolean catchUpReady(ServerLevel level, SettlerJob job, JobBlockSite site, long day, long dayTime) {
        if (trip == null || !trip.departed() || trip.returnTime() > shell.catchUp().to()) {
            return true;
        }
        // The return is caught up: the loot is delivered to the drop-off.
        return level.isLoaded(site.pos()) && level.isLoaded(site.dropOff());
    }

    /**
     * Missions are not started during catch-up; the time goes to the next job.
     */
    @Override
    public SimulatedWork simulateWork(ServerLevel level, SettlerJob job, long day, double workTicks, SimulatedSpan span) {
        return new SimulatedWork(0, workTicks);
    }

    @Override
    public void forget(BlockPos jobBlock) {
        if (lead != null && jobBlock.equals(lead.board()) && settler.level() instanceof ServerLevel level) {
            endLead(level);
        }
        MissionTrip current = trip;
        if (current == null || !current.board().equals(jobBlock)) {
            return;
        }
        trip = null;
        leaveTarget = null;
        if (current.departed()) {
            if (settler.level() instanceof ServerLevel level) {
                MissionMaps.cancelSearch(level, settler);
            }
            shell.setAway(false);
        } else if (settler.level() instanceof ServerLevel level) {
            // The settler left the board: an assigned mission stays locked for the others.
            MissionOffers.giveBack(SettlementData.get(level), jobBlock, current.mission(), Optional.empty(), current.assigned());
        }
    }
}
