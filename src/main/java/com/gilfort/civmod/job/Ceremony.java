package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/**
 * One tick of an Undertaker's ceremony, the same at the Mortuary for a revival, at a grave for a revival and at a grave spot for a
 * burial: it counts the {@link CeremonyClock}, looks at the place, shows the status when the ceremony starts and sends particles.
 */
final class Ceremony {

    /** Within this many blocks of the place of a ceremony or of its way the Undertaker has arrived. */
    static final double ARRIVED_BLOCKS = SettlerWork.REACH + 1.0;
    private static final int PARTICLE_INTERVAL_TICKS = 20;
    private static final int PARTICLE_COUNT = 6;
    private static final double PARTICLE_SPREAD_SIDEWAYS = 0.4;
    private static final double PARTICLE_SPREAD_UP = 0.3;
    private static final double PARTICLE_SPEED = 0.5;

    private Ceremony() {
    }

    /**
     * Where and what a ceremony is.
     *
     * @param status    the status the Undertaker shows while the ceremony runs
     * @param name      the name of the dead settler the status names
     * @param look      the block the Undertaker looks at
     * @param particles where the particles rise
     */
    record Scene(JobStatus status, Component name, BlockPos look, Vec3 particles) {
    }

    /**
     * Counts one tick of the ceremony. Call it on every tick the Undertaker is where the ceremony is held.
     *
     * @param clock the clock of the ceremony
     * @param level the level
     * @param shell the Settler Shell of the Undertaker
     * @param job   the Undertaker's job
     * @param scene where and what the ceremony is
     * @return whether the ceremony has taken its time; false while it runs
     */
    static boolean step(CeremonyClock clock, ServerLevel level, SettlerWork shell, SettlerJob job, Scene scene) {
        Settler settler = shell.settler();
        long now = level.getGameTime();
        boolean started = clock.tick(now, settler.getFlight().holdsSettler(now));
        settler.getLookControl().setLookAt(Vec3.atCenterOf(scene.look()));
        if (started) {
            shell.setStatus(job.jobBlock(), scene.status(), scene.name());
            shell.observe();
        }
        if (clock.over(now, UndertakerRules.ceremonyTicks(UndertakerNumbers.of(job.jobType())))) {
            return true;
        }
        if (now % PARTICLE_INTERVAL_TICKS == 0) {
            Vec3 at = scene.particles();
            level.sendParticles(ParticleTypes.ENCHANT, at.x, at.y, at.z, PARTICLE_COUNT, PARTICLE_SPREAD_SIDEWAYS, PARTICLE_SPREAD_UP,
                    PARTICLE_SPREAD_SIDEWAYS, PARTICLE_SPEED);
        }
        return false;
    }
}
