package com.gilfort.civmod.job;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.resources.Identifier;

/**
 * The walking factor of a settler's Guard Job ({@link GuardSpecializationProfile#walkingFactor}). It is a modifier on the
 * movement speed, so it covers every walk (post, chase, help call, retreat, meals) whether or not the Guard Job is the one
 * being worked. The modifier is not saved: the settler applies it whenever its job list changes or is loaded.
 */
public final class GuardStride {

    private static final Identifier ID = CivMod.id("guard_walking_factor");

    private GuardStride() {
    }

    /**
     * @param settler the settler whose job list changed
     */
    public static void apply(Settler settler) {
        double factor = GuardDuty.guardJob(settler).map(job -> GuardSpecializationProfile.of(job).walkingFactor())
                .orElse(GuardSpecializationProfile.NEUTRAL_WALKING_FACTOR);
        SpeedModifiers.apply(settler, ID, factor - GuardSpecializationProfile.NEUTRAL_WALKING_FACTOR);
    }
}
