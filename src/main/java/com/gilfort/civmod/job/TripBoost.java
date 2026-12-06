package com.gilfort.civmod.job;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * What an Undertaker gets for a trip to a corpse: a bonus to its walking speed and extra hearts that work like Absorption (vault
 * {@code Jobs/Undertaker.md}). Both are attribute modifiers that are never saved, so they cannot outlive the trip in a save.
 * <p>
 * The hearts are given once, full, at the start: {@link #begin} fills them, {@link #resume} after a restart gives back the room
 * for them and leaves what the save kept. {@link #end} takes both away; the absorption goes with the room for it. The maximum
 * health is not touched.
 */
final class TripBoost {

    private static final Identifier SPEED = CivMod.id("undertaker_trip_speed");
    private static final Identifier HEARTS = CivMod.id("undertaker_trip_hearts");
    private static final double PERCENT = 100.0;
    private static final float HEALTH_PER_HEART = 2.0F;

    private boolean active;

    /**
     * @return whether the settler has the bonus now
     */
    boolean active() {
        return active;
    }

    /**
     * Starts a trip: the speed bonus and the extra hearts, which start full.
     *
     * @param settler   the Undertaker
     * @param speedPercent how much faster it walks, in percent
     * @param hearts    how many extra hearts it gets
     */
    void begin(Settler settler, double speedPercent, int hearts) {
        give(settler, speedPercent, hearts);
        settler.setAbsorptionAmount(hearts * HEALTH_PER_HEART);
    }

    /**
     * A trip goes on after a restart: the bonus is back, the hearts are not filled again.
     *
     * @param settler      the Undertaker
     * @param speedPercent how much faster it walks, in percent
     * @param hearts       how many extra hearts it gets
     */
    void resume(Settler settler, double speedPercent, int hearts) {
        give(settler, speedPercent, hearts);
        // The save kept the hearts that were left; they only had no room until now.
        settler.setAbsorptionAmount(settler.getAbsorptionAmount());
    }

    /**
     * Ends a trip: the bonus and the hearts that are left go. Does nothing to absorption from other sources.
     *
     * @param settler the Undertaker
     */
    void end(Settler settler) {
        remove(settler.getAttribute(Attributes.MOVEMENT_SPEED), SPEED);
        remove(settler.getAttribute(Attributes.MAX_ABSORPTION), HEARTS);
        // Absorption that was saved without the room for it (a restart in the middle of a trip) is cut back to the room there is.
        settler.setAbsorptionAmount(settler.getAbsorptionAmount());
        active = false;
    }

    private void give(Settler settler, double speedPercent, int hearts) {
        add(settler.getAttribute(Attributes.MOVEMENT_SPEED),
                new AttributeModifier(SPEED, speedPercent / PERCENT, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        add(settler.getAttribute(Attributes.MAX_ABSORPTION),
                new AttributeModifier(HEARTS, hearts * HEALTH_PER_HEART, AttributeModifier.Operation.ADD_VALUE));
        active = true;
    }

    private static void add(@Nullable AttributeInstance attribute, AttributeModifier modifier) {
        if (attribute != null) {
            attribute.addOrUpdateTransientModifier(modifier);
        }
    }

    private static void remove(@Nullable AttributeInstance attribute, Identifier id) {
        if (attribute != null) {
            attribute.removeModifier(id);
        }
    }
}
