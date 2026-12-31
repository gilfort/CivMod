package com.gilfort.civmod.job;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

/**
 * The walk speed of the biome ({@code walk_speed} of the biome bonus files, shipped for the Deliveryman in plains and
 * savanna): a settler walks faster while the job it has it for is the active one, on the way there and also while it eats
 * or rests in between, like {@link BriskStride}, with which it multiplies. The modifier is not saved, the settler applies
 * it after every decision and when its job list changes.
 */
public final class BiomeStride {

    private static final Identifier ID = CivMod.id("biome_walk_speed");

    private BiomeStride() {
    }

    /**
     * @param settler the settler whose active job or job list may have changed
     */
    public static void apply(Settler settler) {
        // The bonus is kept per day by the Workplace, so asking after every decision reads no biome.
        double share = settler.level() instanceof ServerLevel level ? settler.getWork().activeJob()
                .map(job -> settler.getWork().biomeBonus(level, job.jobBlock()).walkSpeed().value() - 1.0).orElse(0.0) : 0.0;
        SpeedModifiers.apply(settler, ID, share);
    }
}
