package com.gilfort.civmod.job;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.resources.Identifier;

/**
 * The walking speed of the Brisk Step improvement: a settler walks faster while the job it has it for is the active one, on
 * the way there and also while it eats or rests in between. A modifier on the movement speed like {@link GuardStride}; it is
 * not saved, the settler applies it after every decision and when its job list changes.
 */
public final class BriskStride {

    private static final Identifier ID = CivMod.id("brisk_step");

    private BriskStride() {
    }

    /**
     * @param settler the settler whose active job or job list may have changed
     */
    public static void apply(Settler settler) {
        SpeedModifiers.apply(settler, ID, settler.getWork().activeJob().map(job -> Improvements.share(settler, job, Improvements.BRISK_STEP)).orElse(0.0));
    }
}
