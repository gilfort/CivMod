package com.gilfort.civmod.job;

import com.gilfort.civmod.job.Schedule.Activity;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.social.SocialRules;

import net.minecraft.server.level.ServerLevel;

/**
 * What the meeting check and the Guard's Control trades read of a settler (vault {@code Systems/Entertainment.md}):
 * whether it is asleep, unseen, threatened, busy or playing. Reads state only; nothing is scanned.
 */
final class SocialSituation {

    private final SettlerWork shell;
    private final Settler settler;
    private final SettlerLoops loops;
    private final SettlerMovement movement;
    private final SettlerSchool school;
    private final SettlerSocial social;

    SocialSituation(SettlerWork shell, SettlerLoops loops, SettlerMovement movement, SettlerSchool school, SettlerSocial social) {
        this.shell = shell;
        this.settler = shell.settler();
        this.loops = loops;
        this.movement = movement;
        this.school = school;
        this.social = social;
    }

    /**
     * Whether the settler may be interrupted by company: awake and visible, and not away on a Mission, leading Villagers,
     * serving a customer, treating a patient or waiting at an Infirmary, eating, playing as a Bard or {@link #threatened}.
     * Walking, working (a Bard on its round included), a work break and sitting (also a seated Tavern guest) can be
     * interrupted. A new state that must not be interrupted is one more component of {@link SocialRules.Situation}.
     *
     * @param level the level
     * @return whether the meeting check may run for this settler
     */
    boolean interruptible(ServerLevel level) {
        Activity activity = shell.activity();
        // A conversation would break off a treatment, a waiting patient would lose its place and a pupil would leave its class.
        boolean serving = settler.getWorkingJobs().stream().anyMatch(job -> loops.of(job) == loops.clerks() && ClerkCounter.busy(level, job.jobBlock()))
                || loops.doctors().treating(level.getGameTime()) || loops.undertakers().busy() || activity == Activity.PATIENT && movement.isAtTarget()
                || school.sitsAtSeat(activity);
        return SocialRules.interruptible(new SocialRules.Situation(asleep(), unseen(), loops.missions().departed(), loops.missions().leading(), serving,
                activity == Activity.EATING, playing(), social.inConversation(), threatened()));
    }

    /** @return whether the settler is awake and not on a mission, as the meeting check reads it: what a Guard's Control trade asks */
    boolean awakeAndNotOnMission() {
        return !(asleep() || unseen() || loops.missions().departed() || loops.missions().leading());
    }

    private boolean asleep() {
        return settler.isSleeping() || shell.activity() == Activity.SLEEP;
    }

    /** Invisible: away on a Mission, or foraging. */
    private boolean unseen() {
        return settler.isAway() || settler.isInvisible();
    }

    /**
     * Whether a threat has the settler (vault {@code Systems/Health.md}): it flees from a mob, or it is a Guard that
     * fights, retreats, recovers or answers a help call. A threatened settler neither talks nor greets. Reads the state of
     * the flight and of the Guard, nothing is scanned.
     */
    boolean threatened() {
        long now = settler.level().getGameTime();
        return settler.getFlight().holdsSettler(now) || loops.guards().threatened(now);
    }

    /** Whether the settler is a Bard whose status says it plays now (at a stop of its round, or on its Stage). */
    private boolean playing() {
        SettlerJob job = shell.activeJob().orElse(null);
        return job != null && shell.activity() == Activity.JOB && shell.status(job.jobBlock()) == JobStatus.PLAYING;
    }
}
