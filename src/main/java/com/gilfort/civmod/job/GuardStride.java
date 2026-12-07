package com.gilfort.civmod.job;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;

import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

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
        AttributeInstance speed = settler.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) {
            throw new IllegalStateException("A settler without movement speed: " + settler);
        }
        double factor = settler.getJobs().stream().map(SettlerJob::jobType).filter(job -> job.category() == JobCategory.GUARD)
                .findFirst().map(job -> GuardSpecializationProfile.of(job).walkingFactor())
                .orElse(GuardSpecializationProfile.NEUTRAL_WALKING_FACTOR);
        if (factor == GuardSpecializationProfile.NEUTRAL_WALKING_FACTOR) {
            speed.removeModifier(ID);
        } else {
            speed.addOrUpdateTransientModifier(new AttributeModifier(ID, factor - GuardSpecializationProfile.NEUTRAL_WALKING_FACTOR,
                    AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }
}
