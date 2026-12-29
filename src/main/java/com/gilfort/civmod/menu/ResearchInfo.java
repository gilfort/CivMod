package com.gilfort.civmod.menu;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.improvement.Improvement;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.improvement.SettlerImprovements;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;

/**
 * An improvement of a job, with what the settler has of it.
 *
 * @param id             the improvement
 * @param percentPerTier what one tier changes, in percent
 * @param tier           the tier the settler has, 0 for none
 * @param exp            EXP towards the next tier
 * @param cost           EXP the next tier takes, 0 after the last tier
 * @param minSkill       the job skill the next tier needs, 0 for none
 * @param chosen         whether the settler researches it
 * @param taught         the tier it was taught and does not have yet, 0 for none
 */
public record ResearchInfo(Identifier id, int percentPerTier, int tier, int exp, int cost, int minSkill, boolean chosen,
        int taught) {

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, ResearchInfo> STREAM_CODEC = StreamCodec.composite(
            Identifier.STREAM_CODEC, ResearchInfo::id,
            ByteBufCodecs.VAR_INT, ResearchInfo::percentPerTier,
            ByteBufCodecs.VAR_INT, ResearchInfo::tier,
            ByteBufCodecs.VAR_INT, ResearchInfo::exp,
            ByteBufCodecs.VAR_INT, ResearchInfo::cost,
            ByteBufCodecs.VAR_INT, ResearchInfo::minSkill,
            ByteBufCodecs.BOOL, ResearchInfo::chosen,
            ByteBufCodecs.VAR_INT, ResearchInfo::taught,
            ResearchInfo::new);

    static List<ResearchInfo> of(Settler settler, Job job) {
        SettlerImprovements own = settler.getImprovements();
        return Improvements.forJob(job).entrySet().stream().map(entry -> {
            Identifier id = entry.getKey();
            SettlerImprovements.Progress progress = own.progress(job, id);
            Optional<Improvement.Tier> next = entry.getValue().after(progress.tier());
            return new ResearchInfo(id, entry.getValue().percentPerTier(), progress.tier(), progress.exp(),
                    next.map(Improvement.Tier::cost).orElse(0), next.map(Improvement.Tier::minSkill).orElse(0),
                    own.research(job).filter(id::equals).isPresent(),
                    own.lesson(job, id).map(SettlerImprovements.Lesson::tier).filter(tier -> tier > progress.tier()).orElse(0));
        }).toList();
    }
}
