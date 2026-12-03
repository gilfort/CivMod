package com.gilfort.civmod.job;

import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * The treatments of one Doctor (vault {@code Jobs/Doctor.md}, spec #368): at its Infirmary it takes the patient that waits
 * longest ({@link InfirmaryQueue}) and gives it one treatment after the other until it is full. Before each one the rules
 * ({@link TreatmentRules#treatment}) choose between a dose of water bottle and kelp and points of the {@link HealPool}.
 * Each treatment takes the treatment time of the Doctor's skill and pays EXP for the points it handed out. A Doctor that is
 * hurt itself waits in the same queue and treats itself. A patient the Doctor has nothing for is sent home.
 * <p>
 * Not saved: after loading the patient comes again and its treatment starts over.
 */
final class DoctorTreatment {

    private final SettlerWork shell;
    private @Nullable Care care;

    /**
     * The patient the Doctor has.
     *
     * @param infirmary where it is treated
     * @param patient   the patient
     * @param source    where the points of the running or last treatment come from
     * @param ticksLeft how long the running treatment still takes, 0 between two treatments
     * @param lastTick  game time of the Doctor's last tick with this patient
     */
    private record Care(BlockPos infirmary, UUID patient, TreatmentRules.Source source, int ticksLeft, long lastTick) {
    }

    DoctorTreatment(SettlerWork shell) {
        this.shell = shell;
    }

    /**
     * One tick of the Doctor at its Infirmary.
     *
     * @param level the level
     * @param job   the Doctor Job
     * @param site  its Infirmary
     * @return {@link JobStep#WORKED_AND_DONE} when a treatment ends, so the Doctor decides whether it goes on, eats or ends
     *         its day; {@link JobStep#WORK} otherwise
     */
    JobStep tick(ServerLevel level, SettlerJob job, JobBlockSite site) {
        queueSelf(level, site);
        Optional<Settler> next = nextPatient(level, site);
        if (next.isEmpty()) {
            care = null;
            return JobStep.WORK;
        }
        Settler patient = next.get();
        Care current = care;
        if (current == null || !current.patient().equals(patient.getUUID()) || current.ticksLeft() == 0) {
            begin(level, job, site, patient);
            return JobStep.WORK;
        }
        shell.settler().getLookControl().setLookAt(patient);
        int ticksLeft = current.ticksLeft() - 1;
        care = new Care(site.pos(), patient.getUUID(), current.source(), ticksLeft, level.getGameTime());
        if (ticksLeft > 0) {
            return JobStep.WORK;
        }
        finish(level, job, site, patient, current.source());
        return JobStep.WORKED_AND_DONE;
    }

    /**
     * @param now the game time
     * @return whether a treatment is running: the Doctor finishes it before it does anything else
     */
    boolean running(long now) {
        Care current = care;
        return current != null && current.ticksLeft() > 0 && now - current.lastTick() <= InfirmaryQueue.STALE_TICKS;
    }

    /**
     * @param now the game time
     * @return whether the Doctor has a patient, also between two treatments of it
     */
    boolean busy(long now) {
        Care current = care;
        return current != null && now - current.lastTick() <= InfirmaryQueue.STALE_TICKS;
    }

    /**
     * Drops the patient of an Infirmary the Doctor no longer works at.
     *
     * @param infirmary the Infirmary
     */
    void forget(BlockPos infirmary) {
        Care current = care;
        if (current != null && current.infirmary().equals(infirmary)) {
            care = null;
        }
    }

    private void queueSelf(ServerLevel level, JobBlockSite site) {
        if (shell.patient().needsTreatment(level)) {
            InfirmaryQueue.arrive(level, site.pos(), shell.settler().getUUID());
        }
    }

    /** The patient whose turn it is; one that is full or was sent home gives up its place. */
    private Optional<Settler> nextPatient(ServerLevel level, JobBlockSite site) {
        UUID doctor = shell.settler().getUUID();
        // A hurt Doctor treats itself: no other Doctor on shift at the Infirmary takes it.
        Optional<UUID> next = InfirmaryQueue.take(level, site.pos(), doctor,
                id -> id.equals(doctor) || !onShiftHere(level, site.pos(), id));
        Optional<Settler> patient = next.map(level::getEntity)
                .filter(entity -> entity instanceof Settler settler && settler.isAlive() && settler.getWork().patient().needsTreatment(level))
                .map(Settler.class::cast);
        if (patient.isEmpty()) {
            next.ifPresent(gone -> InfirmaryQueue.leave(level, site.pos(), gone));
        }
        return patient;
    }

    private static boolean onShiftHere(ServerLevel level, BlockPos infirmary, UUID id) {
        return level.getEntity(id) instanceof Settler settler && settler.getWork().doctors().onShift(level, infirmary);
    }

    /** Starts the next treatment of the patient, or sends it home if there is none for it. */
    private void begin(ServerLevel level, SettlerJob job, JobBlockSite site, Settler patient) {
        Optional<TreatmentRules.Source> source = switch (choose(level, site, patient)) {
            case DOSES_STANDING -> Optional.of(TreatmentRules.Source.DOSE);
            case POOL_STANDING -> Optional.of(TreatmentRules.Source.POOL);
            // No patient is given a bed yet.
            case BED_WITH_DOSES, BED_WITH_POOL, BED_REST, OWN_BED, HOME -> Optional.empty();
        };
        if (source.isEmpty()) {
            sendHome(level, site, patient);
            return;
        }
        int ticks = TreatmentRules.treatmentTicks(shell.effectiveLevel(job), numbers(job).treatmentSecondsOrDefault());
        care = new Care(site.pos(), patient.getUUID(), source.get(), ticks, level.getGameTime());
    }

    /** What the rules of the Doctor give the patient with what lies at hand; no bed yet. */
    private TreatmentRules.Treatment choose(ServerLevel level, JobBlockSite site, Settler patient) {
        return TreatmentRules.treatment(injury(patient), new TreatmentRules.Means(false, DoctorSupply.hasDose(level, site),
                HealPool.points(site), HealPool.hasPotion(level, site)));
    }

    /** The class of a hurt patient. A Doctor treats itself standing in every injury class, as it would a minor one. */
    private TreatmentRules.Injury injury(Settler patient) {
        return patient == shell.settler() ? TreatmentRules.Injury.MINOR
                : TreatmentRules.injury(patient.getHealth(), patient.getMaxHealth()).orElseThrow();
    }

    /**
     * Hands out the points of a treatment that has taken its time. If its material is gone meanwhile, used up by another
     * Doctor of the Infirmary or by a player, nothing happens and the next treatment is chosen anew.
     */
    private void finish(ServerLevel level, SettlerJob job, JobBlockSite site, Settler patient, TreatmentRules.Source source) {
        int most = TreatmentRules.treatmentPoints(source, shell.effectiveLevel(job), numbers(job).pointsPerDoseOrDefault());
        int wanted = Math.min(most, TreatmentRules.pointsNeeded(injury(patient), patient.getHealth(), patient.getMaxHealth()));
        int handed = switch (source) {
            case DOSE -> DoctorSupply.useDose(level, shell, site) ? wanted : 0;
            case POOL -> HealPool.draw(level, shell, site, wanted);
        };
        if (handed > 0) {
            patient.heal(handed);
            shell.gainExp(level, job, TreatmentRules.exp(handed, job.jobType().baseExp(), site.level()), site.skillCap());
        }
        if (patient.getHealth() >= patient.getMaxHealth()) {
            InfirmaryQueue.leave(level, site.pos(), patient.getUUID());
            care = null;
        } else {
            care = new Care(site.pos(), patient.getUUID(), source, 0, level.getGameTime());
        }
    }

    private void sendHome(ServerLevel level, JobBlockSite site, Settler patient) {
        patient.getWork().patient().sendHome(level, site.pos());
        care = null;
    }

    private static DoctorNumbers numbers(SettlerJob job) {
        return JobBalancing.of(job.jobType()).doctor().orElse(DoctorNumbers.NONE);
    }
}
