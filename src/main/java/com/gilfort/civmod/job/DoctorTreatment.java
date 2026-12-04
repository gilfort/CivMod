package com.gilfort.civmod.job;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/**
 * The treatments of one Doctor (vault {@code Jobs/Doctor.md}, spec #368): at its Infirmary it takes the patient that waits
 * longest ({@link InfirmaryQueue}). Before each treatment the rules ({@link TreatmentRules#treatment}) choose what it gets:
 * a dose of water bottle and kelp or points of the {@link HealPool} standing, a bed of the Infirmary, or nothing, so it is
 * sent home or to its own bed. A free bed goes to a waiting severe patient first. A patient standing is treated one
 * treatment after the other until it is full. A patient in bed waits in the same queue and is treated from the block: points
 * of the pool one after the other, doses one an in-game hour. Each treatment takes the treatment time of the Doctor's skill
 * and pays EXP for the points it handed out. A Doctor that is hurt itself waits in the queue too and treats itself
 * standing; only without material do the patient rules apply to it.
 * <p>
 * The Doctor Job reads "Treating" with the patient's name while it has one ({@link #report}). A patient that gets only a
 * bed or nothing for lack of material leaves it at "Missing materials" until what would help is there, the work day ends or
 * the player clicks "Try again".
 * <p>
 * Not saved: after loading the patient comes again and its treatment starts over.
 */
final class DoctorTreatment {

    private final SettlerWork shell;
    private @Nullable Care care;
    /** What a patient could not get for lack of material; null while nothing is missing. */
    private @Nullable Shortage shortage;

    /**
     * A lack of material at an Infirmary.
     *
     * @param infirmary the Infirmary
     * @param potion    whether only a potion helps, else water and kelp would do too
     */
    private record Shortage(BlockPos infirmary, boolean potion) {
    }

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
        if (next.filter(this::startsAnew).isPresent()) {
            // Before the next treatment is chosen, a free bed goes to a severe patient, maybe the one whose turn it is.
            bedSevereFirst(level, site);
            next = nextPatient(level, site);
        }
        if (next.isEmpty()) {
            care = null;
            return JobStep.WORK;
        }
        Settler patient = next.get();
        if (startsAnew(patient)) {
            begin(level, job, site, patient);
            // A Doctor that just got a bed, or was sent to its own, decides at once and goes there.
            boolean toBed = patient == shell.settler() && (shell.bedRest().hasBed(level) || shell.patient().waitsForBed());
            return toBed ? JobStep.WORKED_AND_DONE : JobStep.WORK;
        }
        shell.settler().getLookControl().setLookAt(patient);
        Care current = Objects.requireNonNull(care);
        int ticksLeft = current.ticksLeft() - 1;
        care = new Care(site.pos(), patient.getUUID(), current.source(), ticksLeft, level.getGameTime());
        if (ticksLeft > 0) {
            return JobStep.WORK;
        }
        finish(level, job, site, patient, current.source());
        return JobStep.WORKED_AND_DONE;
    }

    /** Whether no treatment of this patient is under way, so one has to be chosen. */
    private boolean startsAnew(Settler patient) {
        Care current = care;
        return current == null || !current.patient().equals(patient.getUUID()) || current.ticksLeft() == 0;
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
     * What the Doctor Job reads.
     *
     * @param status  the job status
     * @param subject what it is about, if it names something
     */
    record Report(JobStatus status, Optional<Component> subject) {
    }

    /**
     * @param level     the level
     * @param infirmary the Doctor's Infirmary
     * @return "Treating" with the name of the patient the Doctor has, else "Missing materials" while a patient could not get
     *         what it needs, else "Serving"
     */
    Report report(ServerLevel level, BlockPos infirmary) {
        Care current = care;
        if (current != null && current.infirmary().equals(infirmary) && busy(level.getGameTime())
                && level.getEntity(current.patient()) instanceof Settler patient) {
            return new Report(JobStatus.TREATING, Optional.of(patient.getName()));
        }
        return new Report(lacksMaterial(infirmary) ? JobStatus.MISSING_INPUTS : JobStatus.SERVING, Optional.empty());
    }

    /**
     * @param infirmary the Doctor's Infirmary
     * @return whether a patient could not get what it needs there
     */
    boolean lacksMaterial(BlockPos infirmary) {
        return shortageAt(infirmary).isPresent();
    }

    /**
     * Ends the lack of material once what would help is there.
     *
     * @param level the level
     * @param site  the Doctor's Infirmary
     */
    void checkShortage(ServerLevel level, JobBlockSite site) {
        boolean helped = shortageAt(site.pos())
                .filter(lack -> HealPool.available(level, site) || !lack.potion() && DoctorSupply.hasDose(level, site))
                .isPresent();
        if (helped) {
            shortage = null;
        }
    }

    /**
     * Drops the lack of material of an Infirmary: it shows again when a patient finds it still missing.
     *
     * @param infirmary the Infirmary
     */
    void forgetShortage(BlockPos infirmary) {
        if (shortageAt(infirmary).isPresent()) {
            shortage = null;
        }
    }

    private Optional<Shortage> shortageAt(BlockPos infirmary) {
        return Optional.ofNullable(shortage).filter(lack -> lack.infirmary().equals(infirmary));
    }

    /** Notes a treatment that falls short because material is missing: the patient gets no more than a bed, or nothing. */
    private void noteShortage(ServerLevel level, JobBlockSite site, Settler patient, TreatmentRules.Treatment treatment) {
        switch (treatment) {
            case HOME, OWN_BED, BED_REST -> {
                // A dose does not help a severe patient, nor one that was turned away although there is one. The Doctor
                // treats itself with a dose in every class.
                boolean potion = patient != shell.settler()
                        && (SettlerHealing.isSevere(patient) || DoctorSupply.hasDose(level, site));
                shortage = new Shortage(site.pos(), potion || shortageAt(site.pos()).filter(Shortage::potion).isPresent());
            }
            case DOSES_STANDING, POOL_STANDING, BED_WITH_DOSES, BED_WITH_POOL -> {
            }
        }
    }

    /**
     * Drops the patient of an Infirmary the Doctor no longer works at.
     *
     * @param infirmary the Infirmary
     */
    void forget(BlockPos infirmary) {
        forgetShortage(infirmary);
        Care current = care;
        if (current != null && current.infirmary().equals(infirmary)) {
            care = null;
        }
    }

    private void queueSelf(ServerLevel level, JobBlockSite site) {
        if (shell.patient().needsTreatment(level) && !shell.bedRest().hasBed(level)) {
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
                .filter(entity -> entity instanceof Settler settler && settler.isAlive() && treatable(level, site, settler))
                .map(Settler.class::cast);
        if (patient.isEmpty()) {
            next.ifPresent(gone -> InfirmaryQueue.leave(level, site.pos(), gone));
        }
        return patient;
    }

    /** Hurt and not sent home; a patient with a bed is treated only while it lies in one of this Infirmary. */
    private static boolean treatable(ServerLevel level, JobBlockSite site, Settler patient) {
        InfirmaryBedRest bedRest = InfirmaryBedRest.of(patient);
        return SettlerPatient.of(patient).needsTreatment(level) && (!bedRest.hasBed(level) || bedRest.liesAt(level, site.pos()));
    }

    /** A free bed goes to a severe patient that waits without one, before the patient whose turn it is can get it. */
    private void bedSevereFirst(ServerLevel level, JobBlockSite site) {
        for (UUID id : InfirmaryQueue.waiting(level, site.pos(), shell.settler().getUUID())) {
            if (level.getEntity(id) instanceof Settler patient && patient != shell.settler() && patient.isAlive()
                    && SettlerHealing.isSevere(patient) && SettlerPatient.of(patient).needsTreatment(level)
                    && !InfirmaryBedRest.of(patient).hasBed(level) && !onShiftHere(level, site.pos(), id)) {
                admit(level, site, patient);
            }
        }
    }

    /** Gives the patient a bed of the Infirmary, if one is free. */
    private static void admit(ServerLevel level, JobBlockSite site, Settler patient) {
        InfirmaryBeds.assign(level, site.pos(), patient.getUUID())
                .ifPresent(bed -> SettlerPatient.of(patient).admitted(level, site.pos()));
    }

    private static boolean onShiftHere(ServerLevel level, BlockPos infirmary, UUID id) {
        return level.getEntity(id) instanceof Settler settler && settler.getWork().doctors().onShift(level, infirmary);
    }

    /** Starts the next treatment of the patient, or does what else the rules say: a bed, or home. */
    private void begin(ServerLevel level, SettlerJob job, JobBlockSite site, Settler patient) {
        boolean abed = InfirmaryBedRest.of(patient).liesAt(level, site.pos());
        TreatmentRules.Treatment treatment = choose(level, site, patient, abed);
        noteShortage(level, site, patient, treatment);
        Optional<TreatmentRules.Source> source = abed ? inBed(level, site, patient, treatment) : standing(level, site, patient, treatment);
        if (source.isEmpty()) {
            care = null;
            return;
        }
        int ticks = TreatmentRules.treatmentTicks(shell.effectiveLevel(job), DoctorNumbers.of(job.jobType()).treatmentSecondsOrDefault());
        care = new Care(site.pos(), patient.getUUID(), source.get(), ticks, level.getGameTime());
    }

    /** What the Doctor does for a patient that is not in bed; empty when it gets no treatment standing. */
    private static Optional<TreatmentRules.Source> standing(ServerLevel level, JobBlockSite site, Settler patient,
            TreatmentRules.Treatment treatment) {
        switch (treatment) {
            case DOSES_STANDING -> {
                return Optional.of(TreatmentRules.Source.DOSE);
            }
            case POOL_STANDING -> {
                return Optional.of(TreatmentRules.Source.POOL);
            }
            case BED_WITH_DOSES, BED_WITH_POOL, BED_REST -> admit(level, site, patient);
            case OWN_BED -> SettlerPatient.of(patient).sendToOwnBed(level, site.pos());
            case HOME -> SettlerPatient.of(patient).sendHome(level, site.pos());
        }
        return Optional.empty();
    }

    /**
     * What the Doctor does for a patient in bed; empty when there is nothing for it now, and it waits again later. Doses
     * come one an hour, points of the pool one treatment after the other.
     */
    private static Optional<TreatmentRules.Source> inBed(ServerLevel level, JobBlockSite site, Settler patient,
            TreatmentRules.Treatment treatment) {
        InfirmaryBedRest bedRest = InfirmaryBedRest.of(patient);
        if (treatment == TreatmentRules.Treatment.BED_WITH_DOSES && bedRest.doseDue(level)) {
            return Optional.of(TreatmentRules.Source.DOSE);
        }
        if (treatment == TreatmentRules.Treatment.BED_WITH_POOL || treatment == TreatmentRules.Treatment.POOL_STANDING) {
            return Optional.of(TreatmentRules.Source.POOL);
        }
        bedRest.askLater(level);
        InfirmaryQueue.leave(level, site.pos(), patient.getUUID());
        return Optional.empty();
    }

    /** What the rules of the Doctor give the patient with what lies at hand. */
    private TreatmentRules.Treatment choose(ServerLevel level, JobBlockSite site, Settler patient, boolean abed) {
        boolean water = DoctorSupply.hasDose(level, site);
        int pool = HealPool.points(site);
        boolean potions = HealPool.hasPotion(level, site);
        if (patient == shell.settler()) {
            TreatmentRules.Treatment itself = TreatmentRules.treatment(treatedAs(patient, abed),
                    new TreatmentRules.Means(false, water, pool, potions));
            if (itself != TreatmentRules.Treatment.HOME) {
                return itself;
            }
        }
        // Without material the patient rules apply to the Doctor too.
        boolean freeBed = abed || !InfirmaryBeds.freeBeds(level, site.pos()).isEmpty();
        return TreatmentRules.treatment(classOf(patient, abed), new TreatmentRules.Means(freeBed, water, pool, potions));
    }

    /** The class the points of a treatment are counted for: a Doctor treats itself standing as it would a minor injury. */
    private TreatmentRules.Injury treatedAs(Settler patient, boolean abed) {
        return patient == shell.settler() ? TreatmentRules.Injury.MINOR : classOf(patient, abed);
    }

    /** The class of a hurt patient. One in bed stays there until it is full, so below severe it counts as a normal one. */
    private static TreatmentRules.Injury classOf(Settler patient, boolean abed) {
        TreatmentRules.Injury injury = TreatmentRules.injury(patient.getHealth(), patient.getMaxHealth())
                .orElseThrow(() -> new IllegalStateException(
                        "A patient to treat is not hurt: health " + patient.getHealth() + " of " + patient.getMaxHealth()));
        return abed && injury == TreatmentRules.Injury.MINOR ? TreatmentRules.Injury.NORMAL : injury;
    }

    /**
     * Hands out the points of a treatment that has taken its time. If its material is gone meanwhile, used up by another
     * Doctor of the Infirmary or by a player, nothing happens and the next treatment is chosen anew.
     */
    private void finish(ServerLevel level, SettlerJob job, JobBlockSite site, Settler patient, TreatmentRules.Source source) {
        int most = TreatmentRules.treatmentPoints(source, shell.effectiveLevel(job), DoctorNumbers.of(job.jobType()).pointsPerDoseOrDefault());
        InfirmaryBedRest bedRest = InfirmaryBedRest.of(patient);
        boolean abed = bedRest.liesAt(level, site.pos());
        int wanted = Math.min(most,
                TreatmentRules.pointsNeeded(treatedAs(patient, abed), patient.getHealth(), patient.getMaxHealth()));
        int handed = switch (source) {
            case DOSE -> DoctorSupply.useDose(level, shell, site) ? wanted : 0;
            case POOL -> HealPool.draw(level, shell, site, wanted);
        };
        if (handed > 0) {
            patient.heal(handed);
            shell.gainExp(level, job, TreatmentRules.exp(handed, job.jobType().baseExp(), site.level()), site.skillCap());
        }
        boolean dosedInBed = handed > 0 && source == TreatmentRules.Source.DOSE && abed;
        if (dosedInBed) {
            bedRest.dosed(level);
        }
        if (dosedInBed || patient.getHealth() >= patient.getMaxHealth()) {
            InfirmaryQueue.leave(level, site.pos(), patient.getUUID());
            care = null;
        } else {
            care = new Care(site.pos(), patient.getUUID(), source, 0, level.getGameTime());
        }
    }
}
