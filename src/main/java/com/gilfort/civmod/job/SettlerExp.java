package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

import com.gilfort.civmod.api.XpGain;
import com.gilfort.civmod.chronicle.Diary;
import com.gilfort.civmod.improvement.StudyShare;
import com.gilfort.civmod.item.XpItems;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.registry.ModDiaryEntryTypes;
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
 * the talent bonus and the level-up shown to nearby players, and the XP that repairs Mending tools, fills the counter and
 * leaves the settler as XP items. While the settler is caught up, {@link #gain} and the XP methods show nothing.
 */
final class SettlerExp {

    /** Players within this distance get the level-up message. */
    private static final double LEVEL_UP_RANGE = 32.0;
    /** Particles when the settler makes an XP item. */
    private static final int XP_BURST = 12;

    private final Settler settler;
    private final SettlerWork shell;
    private final SettlerCatchUp catchUp;
    private final SettlerThoughts thoughts;

    /**
     * @param settler  the settler
     * @param shell    the Settler Shell, which keeps the buffer of each job
     * @param catchUp  the catch-up runner, which says whether the settler is quiet
     * @param thoughts the thought bubbles (the talent bubble of a level-up)
     */
    SettlerExp(Settler settler, SettlerWork shell, SettlerCatchUp catchUp, SettlerThoughts thoughts) {
        this.settler = settler;
        this.shell = shell;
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
        announce(level, job, Talent.gainExp(settler, job.jobType(), amount, cap));
    }

    /**
     * {@link #gain} for what an apprentice is paid from its master's work ({@link Talent#gainApprenticeExp}).
     *
     * @param level  the level
     * @param job    the job
     * @param amount the EXP
     * @param cap    the skill cap of the job's JobBlock
     */
    void gainAsApprentice(ServerLevel level, SettlerJob job, int amount, int cap) {
        announce(level, job, Talent.gainApprenticeExp(settler, job.jobType(), amount, cap));
    }

    /**
     * Writes a Researcher's surprise into the diary and shows its speech bubble, which catch-up leaves out.
     *
     * @param surprise what the surprise went into
     */
    void announceSurprise(StudyShare.Surprise surprise) {
        Diary.add(settler, ModDiaryEntryTypes.RESEARCH_SURPRISE.get(),
                List.of(surprise.improvement().toString(), surprise.job().id().toString()));
        thoughts.researchSurprise(!catchUp.quiet());
    }

    /**
     * {@link #gain} for the EXP of a studied item, which no research takes ({@link Talent#gainStudyExp}).
     *
     * @param level  the level
     * @param job    the job
     * @param amount the EXP
     * @param cap    the skill cap of the job's JobBlock
     */
    void gainByStudy(ServerLevel level, SettlerJob job, int amount, int cap) {
        announce(level, job, Talent.gainStudyExp(settler, job.jobType(), amount, cap));
    }

    private void announce(ServerLevel level, SettlerJob job, Talent.Gain gain) {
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
        Optional<SettlerJob> job = settler.getWorkingJobs().stream().filter(found -> found.jobBlock().equals(clerk)).findFirst();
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
     * Collects the XP of an action: rolls it (catch-up: the expected XP) and earns it.
     *
     * @param level the level
     * @param job   the job that did the action; its buffer receives the XP items
     * @param gains the gains of the action
     * @param used  the tool the action used (empty: none)
     * @param span  the simulated time of catch-up, {@link SimulatedSpan#LIVE} live
     */
    void collectXp(ServerLevel level, SettlerJob job, List<XpGain> gains, ItemStack used, SimulatedSpan span) {
        earnXp(level, job, settler.getXp().take(gains, level.getRandom(), catchUp.quiet()), used, span.catchUpDayTime());
    }

    /**
     * Collects XP that repairs nothing: a mission's, no tool is used on a mission.
     *
     * @param level          the level
     * @param job            the job that earned it
     * @param gain           the gain
     * @param catchUpDayTime the day time of a catch-up delivery; empty in live play
     */
    void storeXp(ServerLevel level, SettlerJob job, XpGain gain, OptionalLong catchUpDayTime) {
        bankXp(level, job, settler.getXp().take(List.of(gain), level.getRandom(), catchUp.quiet()), catchUpDayTime);
    }

    /**
     * The one way a settler earns XP points (vault {@code Systems/Settler XP.md}), for every source: Mending tools take what
     * they need first, the rest goes into the counter, and every whole XP item the counter then holds is made. The item goes
     * into the buffer of the job that earned the XP, which carries it to the drop-off with the other results; in catch-up it
     * goes into the drop-off directly. The remainder below one item stays in the counter.
     *
     * @param level          the level
     * @param job            the job that earned the XP
     * @param points         the points earned
     * @param used           the tool the action used, mended first (empty: none)
     * @param catchUpDayTime the day time of a catch-up delivery; empty in live play
     */
    void earnXp(ServerLevel level, SettlerJob job, int points, ItemStack used, OptionalLong catchUpDayTime) {
        bankXp(level, job, SettlerTools.mend(settler, used, points), catchUpDayTime);
    }

    private void bankXp(ServerLevel level, SettlerJob job, int points, OptionalLong catchUpDayTime) {
        settler.getXp().store(points);
        XpItems.HandIn handIn = XpItems.handIn();
        int items = settler.getXp().takeItems(handIn.points());
        if (items == 0) {
            return;
        }
        Optional<JobBlockSite> site = catchUpDayTime.isPresent() ? JobBlockSite.at(level, job.jobBlock()) : Optional.empty();
        JobBuffer buffer = shell.workplace(job.jobBlock()).buffer();
        for (int left = items; left > 0; ) {
            ItemStack stack = handIn.stack(Math.min(left, handIn.item().getDefaultMaxStackSize()));
            left -= stack.getCount();
            if (site.isPresent()) {
                catchUp.deliverDirect(level, site.get(), List.of(stack), catchUpDayTime.getAsLong());
            } else {
                buffer.add(stack);
            }
        }
        if (!catchUp.quiet()) {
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
