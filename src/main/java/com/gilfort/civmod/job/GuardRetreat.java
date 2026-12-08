package com.gilfort.civmod.job;

import java.util.Optional;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThreatRules;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementRules;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.Goal;

/**
 * What a Guard does about its own health and about the calls for help (vault {@code Jobs/Guard.md}, "Enemies and the fight", and
 * {@code Systems/Health.md}, spec #357). A Guard fights until its health is below the retreat share of its Job
 * ({@link GuardSpecializationProfile#retreatBelowPercent}, 50 % of the maximum health for the Guard), breaks off and walks
 * to its own Guard Post ({@link Phase#RETREATING}), rests there
 * ({@link Phase#RECOVERING}) and fights again from more than 80 % ({@link ThreatRules#guardFightsAgain}). While it is
 * withdrawn it looks for no monsters by itself, but it defends itself against a mob that hit it, and it answers a help call
 * ({@link HelpCall}): it leaves what it does, walks to the threatened settler and fights there, as long as it is not below
 * the retreat share. A Guard below 30 % health answers no call ({@link #staysForDoctor}), and neither does one whose Job holds
 * its guard point ({@link GuardSpecializationProfile#holdsPoint}).
 * <p>
 * With a Doctor on shift a hurt Guard leaves its post once it is on duty or recovering, and walks to the Infirmary
 * ({@link SettlerPatient}); that takes the place of the recovery at the post. On that visit, and in a bed the Doctor gives
 * it ({@link InfirmaryBedRest}), it looks for no monsters and hits back like a recovering Guard ({@link #attacker}).
 * Without a Doctor it recovers at its post.
 * <p>
 * The state is a handful of fields; the phase follows from the health and is looked at where it matters (the goals, the
 * decisions), never in a scan. The settler window shows "Retreating" and "Recovering" ({@link #statusText}); for a
 * recovering Guard that is a patient it shows the patient's status instead. The phase and the call are not saved: a Guard
 * that is loaded again starts on duty and withdraws again at once if it is still below the retreat share, unless it lies in an
 * Infirmary bed ({@link #foundInBed}).
 */
public final class GuardRetreat {

    /** Where a Guard is between a fight and its duty. */
    enum Phase {
        /** On duty: it fights the enemies it sees and goes about its post or route. */
        DUTY,
        /** Withdrawn and on its way to the Guard Post. */
        RETREATING,
        /** Withdrawn and at the Guard Post, until it is above 80 % health. */
        RECOVERING
    }

    private static final String RETREATING_KEY = "civmod.settler.status.retreating";
    private static final String RECOVERING_KEY = "civmod.settler.status.recovering";

    private final SettlerWork shell;
    private final Settler settler;
    /** Ends a work break, so a Guard that is called away stands up. */
    private final Runnable endBreak;
    private final GuardMarch march;
    /** The Guard Job of the settler, set by its decisions; empty until the first one. */
    private @Nullable SettlerJob job;
    private Phase phase = Phase.DUTY;
    /** The game time at which a retreat that has not reached the post gives up and rests where it stands. */
    private long retreatDeadline;
    /** Where the Guard goes to answer a help call; null while it answers none. */
    private @Nullable BlockPos callSpot;
    private long callUntil;
    /**
     * Whether the Guard was fit to fight (not below the retreat share) when it took the call: it fights for the call and
     * withdraws once it falls below that share.
     */
    private boolean callFights;

    GuardRetreat(SettlerWork shell, Runnable endBreak) {
        this.shell = shell;
        this.settler = shell.settler();
        this.endBreak = endBreak;
        this.march = new GuardMarch(settler, this, endBreak, shell);
    }

    /**
     * @return the goal that walks the Guard to its post or to a call; it outranks the work goal and gives way to the fight
     */
    public Goal goal() {
        return march;
    }

    /**
     * The settler works at a Guard Job: its post is known from now on.
     *
     * @param guardJob the Guard Job
     */
    void onDuty(SettlerJob guardJob) {
        job = guardJob;
    }

    /**
     * Called before {@link #onDuty} for a Guard that is given an Infirmary bed. One that does not know its post yet, as
     * after loading, and is below the retreat share rests already: the bed takes the place of the post, so it does not retreat there.
     *
     * @param guardJob the Guard Job
     */
    void foundInBed(SettlerJob guardJob) {
        if (job == null && belowRetreatHealth(guardJob)) {
            phase = Phase.RECOVERING;
        }
    }

    /**
     * Forgets everything of a Guard Job that went away.
     *
     * @param jobBlock the Guard Post of the Job
     */
    void forget(BlockPos jobBlock) {
        SettlerJob current = job;
        if (current != null && current.jobBlock().equals(jobBlock)) {
            job = null;
            phase = Phase.DUTY;
            callSpot = null;
            callUntil = 0L;
            callFights = false;
            retreatDeadline = 0L;
        }
    }

    // ---------------------------------------------------------------- what the rest of the Guard asks

    /**
     * @return the status of a Guard that is withdrawn and answers no call, empty otherwise
     */
    public Optional<Component> statusText() {
        if (job == null || callSpot != null) {
            return Optional.empty();
        }
        return switch (phase) {
            case DUTY -> Optional.empty();
            case RETREATING -> Optional.of(Component.translatable(RETREATING_KEY));
            // One that went to a Doctor meanwhile, or lies in its bed, reads as a patient.
            case RECOVERING -> Optional.of(shell.patientStatus().orElseGet(() -> Component.translatable(RECOVERING_KEY)));
        };
    }

    /**
     * The Guard's own walk takes over from the decisions of the Settler Shell while it is on its way to the post and while it
     * answers a call. The takeover is also an action: the shell leaves the meal, delivery or other walk it was in the middle of.
     *
     * @param level the level
     * @return whether the walk took over: the shell decides nothing now
     */
    boolean takesOverDecision(ServerLevel level) {
        if (job == null) {
            return false;
        }
        refresh(level.getGameTime());
        boolean holds = callSpot != null || phase == Phase.RETREATING;
        if (holds) {
            shell.leaveActivity();
        }
        return holds;
    }

    /**
     * The phase is brought up to date first, as in {@link #fightsOnDuty}.
     *
     * @param now the game time
     * @return whether a threat has the Guard: it retreats, recovers or answers a help call
     */
    boolean withdrawnOrCalled(long now) {
        refresh(now);
        return phase != Phase.DUTY || callSpot != null;
    }

    /**
     * @return whether the Guard rests at its post and must not go about a route or a guard point meanwhile
     */
    boolean staysAtPost() {
        return phase == Phase.RECOVERING && callSpot == null;
    }

    /**
     * @param now the game time
     * @return whether the Guard has been called and is fit to fight for the call
     */
    boolean answering(long now) {
        refresh(now);
        return callSpot != null && callFights;
    }

    /**
     * The phase is brought up to date first: the fight goal is asked before the march goal in every tick, and a Guard that was
     * just hurt below the retreat share must not scan once more as if it were on duty.
     *
     * @param now the game time
     * @return whether the Guard is on duty: it looks for enemies itself
     */
    boolean fightsOnDuty(long now) {
        refresh(now);
        return phase == Phase.DUTY;
    }

    /**
     * @param now the game time
     * @return whether the Guard can take on an enemy for others: it is on duty and no patient. One that answers a help call
     *         counts, one that retreats or recovers does not.
     */
    boolean standsForOthers(long now) {
        return fightsOnDuty(now) && !isPatient();
    }

    /** On a visit to a Doctor or in a bed there. */
    private boolean isPatient() {
        return shell.activity() == Schedule.Activity.PATIENT || shell.bedRest().holdsInfirmaryBed();
    }

    /**
     * Whether the Guard may fight a mob now. A Guard on duty may; a withdrawn one only for a call it is fit for, or against the
     * mob that hit it while it recovers. As soon as the health is below the retreat share the phase turns to a retreat and this says no.
     *
     * @param mob the mob
     * @param now the game time
     * @return whether it may fight the mob
     */
    boolean mayFight(Mob mob, long now) {
        refresh(now);
        return switch (phase) {
            case DUTY -> true;
            case RETREATING -> callSpot != null && callFights;
            case RECOVERING -> callSpot != null && callFights || attacker().filter(mob::equals).isPresent();
        };
    }

    /**
     * A Guard that recovers, or that is on duty but on its visit to a Doctor or in a bed there, looks for no enemies and only
     * hits back.
     *
     * @return the mob that hit such a Guard lately, while it lives and is an enemy within the sight of its attack
     */
    Optional<Mob> attacker() {
        boolean hitsBackOnly = phase == Phase.RECOVERING || phase == Phase.DUTY && isPatient();
        SettlerJob guardJob = job;
        if (!hitsBackOnly || guardJob == null || !(settler.getLastHurtByMob() instanceof Mob mob)) {
            return Optional.empty();
        }
        double sight = GuardSpecializationProfile.of(guardJob).attack(guardJob.jobType()).sightBlocks();
        boolean near = settler.distanceToSqr(mob) <= sight * sight;
        return mob.isAlive() && near && GuardEnemies.isEnemy(mob) ? Optional.of(mob) : Optional.empty();
    }

    // ---------------------------------------------------------------- the help call

    /**
     * The Guard answers a call for help: it leaves what it does, a conversation included, and walks to the spot. A Guard that is
     * severely injured, that has no post yet or that holds its guard point stays where it is.
     *
     * @param level the level
     * @param spot  where the threatened settler is
     * @return whether the Guard answers
     */
    boolean answer(ServerLevel level, BlockPos spot) {
        long now = level.getGameTime();
        refresh(now);
        if (job == null || staysForDoctor() || holdsPoint(level, job)) {
            return false;
        }
        callSpot = spot.immutable();
        callUntil = now + ThreatRules.HELP_CALL_TICKS;
        callFights = !belowRetreatHealth(job);
        endBreak.run();
        shell.breakOffTalk();
        shell.leaveActivity();
        return true;
    }

    private static boolean holdsPoint(ServerLevel level, SettlerJob guardJob) {
        return JobBlockSite.blockAt(level, guardJob.jobBlock())
                .filter(block -> GuardSpecializationProfile.of(guardJob).holdsPoint(block.guard().mode())).isPresent();
    }

    /**
     * Whether the Guard is severely injured ({@link ThreatRules#isSevere}). Such a Guard answers no call and nothing heals it by
     * time ({@link SettlerHealing}): it needs a Doctor, a potion or a golden apple, and waits at its Guard Post without a Doctor.
     */
    private boolean staysForDoctor() {
        return SettlerHealing.isSevere(settler);
    }

    // ---------------------------------------------------------------- the walk

    /**
     * @param now the game time
     * @return where the Guard walks to: the spot of its call, else its post while it retreats; empty if it walks nowhere
     */
    Optional<BlockPos> destination(long now) {
        if (job == null) {
            return Optional.empty();
        }
        refresh(now);
        if (callSpot != null) {
            return Optional.of(callSpot);
        }
        return phase == Phase.RETREATING ? Optional.of(job.jobBlock()) : Optional.empty();
    }

    /**
     * @param spot where the Guard walks to
     * @return whether it is there: within reach horizontally and not more than
     *         {@value ThreatRules#ARRIVED_HEIGHT_BLOCKS} blocks above or below
     */
    boolean isThere(BlockPos spot) {
        BlockPos here = settler.blockPosition();
        return SettlementRules.horizontalDistance(here, spot) <= ThreatRules.ARRIVED_BLOCKS
                && Math.abs(here.getY() - spot.getY()) <= ThreatRules.ARRIVED_HEIGHT_BLOCKS;
    }

    /**
     * The Guard stands at its destination: a call is over, a retreat turns to rest.
     */
    void arrived() {
        if (callSpot != null) {
            endCall();
        } else if (phase == Phase.RETREATING) {
            phase = Phase.RECOVERING;
        }
    }

    // ---------------------------------------------------------------- the phase

    /** Follows the health: retreats below the retreat share, fights again above 80 %, drops a call that ran out or that the Guard cannot keep. */
    private void refresh(long now) {
        SettlerJob guardJob = job;
        if (guardJob == null) {
            return;
        }
        if (callSpot != null && (now >= callUntil || staysForDoctor() || callFights && belowRetreatHealth(guardJob))) {
            endCall();
        }
        if (phase == Phase.DUTY) {
            if (belowRetreatHealth(guardJob)) {
                callSpot = null;
                beginRetreat(now);
            }
        } else if (ThreatRules.guardFightsAgain(settler.getHealth(), settler.getMaxHealth())) {
            phase = Phase.DUTY;
        } else if (phase == Phase.RETREATING && callSpot == null && now >= retreatDeadline) {
            phase = Phase.RECOVERING;
        }
    }

    private void beginRetreat(long now) {
        phase = Phase.RETREATING;
        retreatDeadline = now + ThreatRules.RETREAT_GIVE_UP_TICKS;
    }

    /** The call is over; a withdrawn Guard walks back to its post, with a fresh minute to get there. */
    private void endCall() {
        callSpot = null;
        if (phase != Phase.DUTY) {
            beginRetreat(settler.level().getGameTime());
        }
    }

    private boolean belowRetreatHealth(SettlerJob guardJob) {
        int share = GuardSpecializationProfile.of(guardJob).retreatBelowPercent();
        return ThreatRules.guardRetreats(settler.getHealth(), settler.getMaxHealth(), share);
    }
}
