package com.gilfort.civmod.job;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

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
        AttributeInstance speed = settler.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) {
            throw new IllegalStateException("A settler without movement speed: " + settler);
        }
        // The bonus is kept per day by the Workplace, so asking after every decision reads no biome.
        double share = settler.level() instanceof ServerLevel level ? settler.getWork().activeJob()
                .map(job -> settler.getWork().biomeBonus(level, job.jobBlock()).walkSpeed().value() - 1.0).orElse(0.0) : 0.0;
        AttributeModifier applied = speed.getModifier(ID);
        if (share == 0.0) {
            speed.removeModifier(ID);
        } else if (applied == null || applied.amount() != share) {
            speed.addOrUpdateTransientModifier(new AttributeModifier(ID, share, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }
}
