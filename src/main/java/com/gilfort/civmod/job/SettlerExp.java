package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.XpGain;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.SettlementRules;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;

/**
 * EXP and XP of a settler (vault {@code Systems/JobSkill Level.md}, {@code Systems/Settler XP.md}): skill EXP per job with
 * the talent bonus and the level-up shown to nearby players, and the XP counter that repairs Mending tools. While the
 * settler is caught up, {@link #gain} and the XP methods show nothing.
 */
final class SettlerExp {

    /** Players within this distance get the level-up message. */
    private static final double LEVEL_UP_RANGE = 32.0;
    /** Particles when the XP counter passes a hundred. */
    private static final int XP_BURST = 12;

    private final Settler settler;
    private final SettlerCatchUp catchUp;
    private final SettlerThoughts thoughts;

    /**
     * @param settler  the settler
     * @param catchUp  the catch-up runner, which says whether the settler is quiet
     * @param thoughts the thought bubbles (the talent bubble of a level-up)
     */
    SettlerExp(Settler settler, SettlerCatchUp catchUp, SettlerThoughts thoughts) {
        this.settler = settler;
        this.catchUp = catchUp;
        this.thoughts = thoughts;
    }

    /**
     * Grants EXP in a job, with the talent bonus of a favoured job; a level-up is shown to nearby players.
     *
     * @param level  the level
     * @param job    the job
     * @param amount the EXP
     * @param cap    the skill cap of the job's JobBlock
     */
    void gain(ServerLevel level, SettlerJob job, int amount, int cap) {
        Talent.Gain gain = Talent.gainExp(settler, job.jobType(), amount, cap);
        if (gain.levels() > 0 && !catchUp.quiet()) {
            showLevelUp(level, job, gain.confirmed());
        }
    }

    /**
     * A hand-out at the counter of this settler's Clerk JobBlock: EXP (base EXP × JobBlock level), in live play with an
     * arm swing and a sound.
     *
     * @param level   the level
     * @param clerk   the Clerk JobBlock
     * @param effects whether to show the swing and sound
     */
    void handedOut(ServerLevel level, BlockPos clerk, boolean effects) {
        Optional<SettlerJob> job = settler.getJobs().stream().filter(found -> found.jobBlock().equals(clerk)).findFirst();
        if (job.isEmpty()) {
            return;
        }
        int jobBlockLevel = JobBlockSite.levelAt(level, clerk);
        gain(level, job.get(), job.get().jobType().baseExp() * jobBlockLevel, SettlementRules.skillCap(jobBlockLevel));
        if (effects && !catchUp.quiet()) {
            settler.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
            level.playSound(null, settler.getX(), settler.getY(), settler.getZ(), SoundEvents.ITEM_PICKUP, SoundSource.NEUTRAL, 0.4F, 1.0F);
        }
    }

    /**
     * Collects new XP from an action: it repairs Mending tools, the rest goes into the counter. Catch-up adds the
     * expected XP instead of rolling.
     *
     * @param level the level
     * @param gains the gains of the action
     * @param used  the tool the action used (empty: none)
     */
    void collectXp(ServerLevel level, List<XpGain> gains, ItemStack used) {
        addXp(level, SettlerTools.mend(settler, used, settler.getXp().take(gains, level.getRandom(), catchUp.quiet())));
    }

    /**
     * Collects XP that repairs nothing: a mission's, no tool is used on a mission.
     *
     * @param level the level
     * @param gain  the gain
     */
    void storeXp(ServerLevel level, XpGain gain) {
        addXp(level, settler.getXp().take(List.of(gain), level.getRandom(), catchUp.quiet()));
    }

    private void addXp(ServerLevel level, int points) {
        if (settler.getXp().store(points) && !catchUp.quiet()) {
            level.sendParticles(ParticleTypes.COMPOSTER, settler.getX(), settler.getY() + 1.0, settler.getZ(),
                    XP_BURST, 0.4, 0.5, 0.4, 0.0);
        }
    }

    /**
     * Shows a level-up to nearby players (particles, sound, message); a talent it confirms also shows its bubble.
     *
     * @param level           the level
     * @param job             the job
     * @param talentConfirmed whether this level-up confirmed the talent
     */
    void showLevelUp(ServerLevel level, SettlerJob job, boolean talentConfirmed) {
        int newLevel = settler.getSkills().get(job.jobType()).level();
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, settler.getX(), settler.getY() + 2.0, settler.getZ(),
                8, 0.4, 0.3, 0.4, 0.0);
        level.playSound(null, settler.getX(), settler.getY(), settler.getZ(), SoundEvents.PLAYER_LEVELUP,
                SoundSource.NEUTRAL, 0.3F, 1.2F);
        Component message = Component.translatable("civmod.settler.level_up", settler.getName(), job.jobType().displayName(), newLevel);
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(settler) <= LEVEL_UP_RANGE * LEVEL_UP_RANGE) {
                player.sendOverlayMessage(message);
            }
        }
        if (talentConfirmed) {
            thoughts.talent(job, true);
        }
    }
}
