package com.gilfort.civmod.job;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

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
        AttributeInstance speed = settler.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) {
            throw new IllegalStateException("A settler without movement speed: " + settler);
        }
        double share = settler.getWork().activeJob().map(job -> Improvements.share(settler, job, Improvements.BRISK_STEP)).orElse(0.0);
        AttributeModifier applied = speed.getModifier(ID);
        if (share == 0.0) {
            speed.removeModifier(ID);
        } else if (applied == null || applied.amount() != share) {
            speed.addOrUpdateTransientModifier(new AttributeModifier(ID, share, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }
}
