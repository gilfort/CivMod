package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;

import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.JobBlockSite;

import net.minecraft.server.level.ServerLevel;

/**
 * The time windows of a settler's jobs at a decision (vault {@code Systems/Jobs.md}): marks the jobs outside their hours
 * and ends their work, so that the settler delivers what is left and moves on. Which job may be worked at a day time is
 * {@link SettlerJob#openAt}.
 */
final class JobHours {

    private final SettlerWork shell;
    private final SettlerDelivery delivery;

    JobHours(SettlerWork shell, SettlerDelivery delivery) {
        this.shell = shell;
        this.delivery = delivery;
    }

    /** Sets or takes back the status "outside its hours". A full drop-off stays visible. */
    void mark(List<SettlerJob> jobs, long dayTime) {
        for (SettlerJob job : jobs) {
            JobStatus status = shell.status(job.jobBlock());
            if (!job.openAt(dayTime)) {
                if (!status.waitsForRoom()) {
                    shell.setStatus(job.jobBlock(), JobStatus.OUTSIDE_HOURS);
                }
            } else if (status == JobStatus.OUTSIDE_HOURS) {
                shell.setStatus(job.jobBlock(), JobStatus.IDLE);
            }
        }
    }

    /**
     * Goes on with the step of a job whose window closed during it ({@link CategoryLoop#finishStep}).
     *
     * @return whether such a step keeps the settler busy
     */
    boolean finishStep(ServerLevel level, List<SettlerJob> jobs, long day, long dayTime) {
        for (SettlerJob job : jobs) {
            CategoryLoop loop = shell.loop(job);
            if (job.openAt(dayTime) || loop == null || shell.workplace(job.jobBlock()).isBlocked(level.getGameTime())) {
                continue;
            }
            Optional<JobStep> step = JobBlockSite.at(level, job.jobBlock()).filter(site -> site.block().connected())
                    .flatMap(site -> loop.finishStep(level, job, site, day, dayTime));
            if (step.isPresent()) {
                // Before the step, which sets its own status.
                mark(jobs, dayTime);
                return shell.apply(level, job, step.get());
            }
        }
        return false;
    }

    /** Catch-up: ends once the work of every job whose window is over at that hour ({@link CategoryLoop#windowPassed}). */
    void passed(ServerLevel level, List<SettlerJob> jobs, long dayTime) {
        end(level, jobs, dayTime, (loop, job) -> loop.windowPassed(level, job, dayTime));
    }

    private void end(ServerLevel level, List<SettlerJob> jobs, long dayTime, BiConsumer<CategoryLoop, SettlerJob> ending) {
        for (SettlerJob job : jobs) {
            Workplace workplace = shell.workplace(job.jobBlock());
            CategoryLoop loop = shell.loop(job);
            if (job.openAt(dayTime)) {
                workplace.openHours();
            } else if (workplace.closeHours() && loop != null) {
                ending.accept(loop, job);
            }
        }
    }

    /**
     * Marks the jobs and, once when a window has closed, ends the job's work like the end of the work day does (claims and
     * tasks are released).
     *
     * @return the first job outside its hours with something to deliver, empty if there is none to deliver now
     */
    Optional<SettlerJob> close(ServerLevel level, List<SettlerJob> jobs, long day, long dayTime) {
        end(level, jobs, dayTime, (loop, job) -> loop.dayEnded(level, job));
        mark(jobs, dayTime);
        return jobs.stream()
                .filter(job -> !job.openAt(dayTime) && delivery.due(job, day))
                .filter(job -> !shell.workplace(job.jobBlock()).isBlocked(level.getGameTime()))
                .findFirst();
    }
}
