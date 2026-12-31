package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;

import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/** The walk speed modifiers of a settler ({@link BiomeStride}, {@link BriskStride}, {@link GuardStride}). */
final class SpeedModifiers {

    private SpeedModifiers() {
    }

    /**
     * @param settler the settler
     * @param id      which modifier
     * @param share   the share of its speed the modifier adds, 0 removes it
     */
    static void apply(Settler settler, Identifier id, double share) {
        AttributeInstance speed = settler.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) {
            throw new IllegalStateException("A settler without movement speed: " + settler);
        }
        AttributeModifier applied = speed.getModifier(id);
        if (share == 0.0) {
            speed.removeModifier(id);
        } else if (applied == null || applied.amount() != share) {
            speed.addOrUpdateTransientModifier(new AttributeModifier(id, share, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
    }
}
