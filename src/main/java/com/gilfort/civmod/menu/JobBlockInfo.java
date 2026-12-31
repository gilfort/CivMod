package com.gilfort.civmod.menu;

import java.util.List;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.ownership.WindowAccess;
import com.gilfort.civmod.settlement.JobPlaces;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * What a JobBlock window knows from the moment it opens: the header (the Job and the block level) and what never
 * changes while the window is open. Everything else that changes (the Workers and Missions tabs, the header tooltip)
 * syncs through {@link TabData}. Sent to the client when the menu opens.
 *
 * @param jobType  the offered job
 * @param level    the JobBlock level
 * @param overview the "?" overview of the biome bonuses of the block's Jobs ({@link BiomeBonusText#overview}), static for the Job
 * @param access   what the viewer may do in the window (a stranger gets a read-only window)
 * @param patternsOnly whether the window holds the Patterns tabs only, opened from a Clerk's recipe tab
 */
public record JobBlockInfo(Job jobType, int level, List<Component> overview, WindowAccess access, boolean patternsOnly) {

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, JobBlockInfo> STREAM_CODEC = StreamCodec.composite(
            Job.STREAM_CODEC, JobBlockInfo::jobType,
            ByteBufCodecs.VAR_INT, JobBlockInfo::level,
            ComponentSerialization.STREAM_CODEC.apply(ByteBufCodecs.list()), JobBlockInfo::overview,
            WindowAccess.STREAM_CODEC, JobBlockInfo::access,
            ByteBufCodecs.BOOL, JobBlockInfo::patternsOnly,
            JobBlockInfo::new);

    /**
     * @param jobType  the offered job
     * @param level    the JobBlock level
     * @param overview the biome bonus overview
     * @param access   the viewer's access
     */
    public JobBlockInfo {
        overview = List.copyOf(overview);
    }

    /**
     * @param jobType  the offered job
     * @param jobLevel the JobBlock level
     * @return the info of a JobBlock of that Job and level, for a viewer who may change everything
     */
    public static JobBlockInfo of(Job jobType, int jobLevel) {
        return of(jobType, jobLevel, WindowAccess.FULL);
    }

    /**
     * @param jobType  the offered job
     * @param jobLevel the JobBlock level
     * @param access   what the viewer may do in the window
     * @return the info of a JobBlock of that Job and level
     */
    public static JobBlockInfo of(Job jobType, int jobLevel, WindowAccess access) {
        return new JobBlockInfo(jobType, jobLevel, BiomeBonusText.overview(JobPlaces.offered(jobType)), access, false);
    }

    /**
     * @return this info for a window that holds the Patterns tabs only ({@link RemotePatterns})
     */
    JobBlockInfo asPatternsOnly() {
        return new JobBlockInfo(jobType, level, overview, access, true);
    }
}
