package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.api.ServiceProfile;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;

/**
 * The work loops of one settler and which job each one runs (vault {@code Systems/Job Categories.md}): one loop per
 * implemented Job Category, a second Logistics loop for the Deliveryman, and the Service loops of the Tavern Host,
 * Priest, Teacher, Researcher, Doctor, Undertaker and Administrator beside the one that plays the acts of a Service profile.
 */
final class SettlerLoops {

    /** The work loop of each implemented Job Category. */
    private final Map<JobCategory, CategoryLoop> byCategory = new EnumMap<>(JobCategory.class);
    private final MissionLoop missions;
    private final NetherTrips netherTrips;
    private final ClerkLoop clerks;
    private final ProducingLoop producing;
    /** The Deliveryman's loop: a second Logistics loop beside the Clerk's. */
    private final DeliverymanLoop deliverymen;
    private final PriestLoop priests;
    private final TeacherLoop teachers;
    private final ResearcherLoop researchers;
    private final DoctorLoop doctors;
    private final UndertakerLoop undertakers;
    private final ServiceLoop services;
    private final GuardLoop guards;
    private final AdministratorLoop administrators;

    /**
     * @param shell the Settler Shell the loops work for
     */
    SettlerLoops(SettlerWork shell) {
        netherTrips = new NetherTrips(shell);
        byCategory.put(JobCategory.RESOURCE_COLLECTION, new ResourceCollectionLoop(shell, netherTrips));
        missions = new MissionLoop(shell);
        byCategory.put(JobCategory.MISSION, missions);
        clerks = new ClerkLoop(shell);
        byCategory.put(JobCategory.LOGISTICS, clerks);
        // All Producing Jobs work through this one loop.
        producing = new ProducingLoop(shell);
        byCategory.put(JobCategory.PRODUCING, producing);
        deliverymen = new DeliverymanLoop(shell);
        priests = new PriestLoop(shell);
        teachers = new TeacherLoop(shell);
        researchers = new ResearcherLoop(shell);
        doctors = new DoctorLoop(shell);
        undertakers = new UndertakerLoop(shell);
        services = new ServiceLoop(shell);
        byCategory.put(JobCategory.SERVICE, services);
        guards = new GuardLoop(shell);
        byCategory.put(JobCategory.GUARD, guards);
        administrators = new AdministratorLoop(shell);
    }

    /** @return every work loop of this settler (the category loops and the Deliveryman's) */
    List<CategoryLoop> all() {
        List<CategoryLoop> all = new ArrayList<>(byCategory.values());
        all.add(deliverymen);
        all.add(priests);
        all.add(teachers);
        all.add(researchers);
        all.add(doctors);
        all.add(undertakers);
        all.add(administrators);
        return all;
    }

    /**
     * @param job a job
     * @return the work loop of the job's category (null if the category is not implemented)
     */
    @Nullable CategoryLoop of(SettlerJob job) {
        if (job.jobType() == ModJobs.DELIVERYMAN.get()) {
            return deliverymen;
        }
        if (job.jobType().category() == JobCategory.SERVICE) {
            // The Tavern Host holds its counter like a Clerk; the Priest prays; the Teacher stays at its desk, the Researcher
            // too; the Doctor stays at its Infirmary; the Undertaker fetches and buries the dead; the Administrator stays at the
            // Center Block; any other Service Job plays the acts of its profile.
            if (ClerkStorage.shiftEnd(job.jobType()).isPresent()) {
                return clerks;
            }
            if (job.jobType() == ModJobs.PRIEST.get()) {
                return priests;
            }
            if (job.jobType() == ModJobs.TEACHER.get()) {
                return teachers;
            }
            if (job.jobType() == ModJobs.RESEARCHER.get()) {
                return researchers;
            }
            if (job.jobType() == ModJobs.DOCTOR.get()) {
                return doctors;
            }
            if (job.jobType() == ModJobs.UNDERTAKER.get()) {
                return undertakers;
            }
            if (job.jobType() == ModJobs.ADMINISTRATOR.get()) {
                return administrators;
            }
            return job.jobType().profile(ServiceProfile.class).isPresent() ? services : null;
        }
        CategoryLoop loop = byCategory.get(job.jobType().category());
        // The Logistics category has two loops: the Clerk's (here) and the Deliveryman's (above).
        return loop == clerks && job.jobType() != ModJobs.CLERK.get() ? null : loop;
    }

    /** @return the Mission loop (reserved or current mission) */
    MissionLoop missions() {
        return missions;
    }

    /** @return the Netherminer's time behind the portal */
    NetherTrips netherTrips() {
        return netherTrips;
    }

    /** @return the Clerk loop, which also holds the Tavern Host's counter */
    ClerkLoop clerks() {
        return clerks;
    }

    /** @return the loop of every Producing Job */
    ProducingLoop producing() {
        return producing;
    }

    /** @return the Deliveryman's loop */
    DeliverymanLoop deliverymen() {
        return deliverymen;
    }

    /** @return the Priest's loop */
    PriestLoop priests() {
        return priests;
    }

    /** @return the Doctor loop (shift and patient of a Doctor) */
    DoctorLoop doctors() {
        return doctors;
    }

    /** @return the Undertaker loop, which also holds a carry whose job is gone */
    UndertakerLoop undertakers() {
        return undertakers;
    }

    /** @return the loop that plays the acts of a Service profile */
    ServiceLoop services() {
        return services;
    }

    /** @return the Administrator loop (the duty of an Administrator) */
    AdministratorLoop administrators() {
        return administrators;
    }

    /** @return the Guard loop */
    GuardLoop guards() {
        return guards;
    }
}
