package com.gilfort.civmod.client;

import com.gilfort.civmod.npc.Corpse;

import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

/**
 * Renders a corpse as its settler lying asleep on its back, with its skin and worn pieces ({@link SettlerLook}).
 * <p>
 * Vanilla submits every {@link AvatarRenderState} with its player renderer, so only extracting the state runs here, and
 * what places the body has to be in the state too.
 */
public class CorpseRenderer extends EntityRenderer<Corpse, AvatarRenderState> {

    /** Half the body depth (4 px at the player model's scale): the model's axis lies this far above its back. */
    private static final double HALF_DEPTH = 2.0 / 16.0 * 0.9375;

    /**
     * @param context the renderer context
     */
    public CorpseRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public AvatarRenderState createRenderState() {
        return new AvatarRenderState();
    }

    @Override
    public void extractRenderState(Corpse corpse, AvatarRenderState state, float partialTicks) {
        super.extractRenderState(corpse, state, partialTicks);
        state.headEquipment = corpse.worn(EquipmentSlot.HEAD);
        state.chestEquipment = corpse.worn(EquipmentSlot.CHEST);
        state.legsEquipment = corpse.worn(EquipmentSlot.LEGS);
        state.feetEquipment = corpse.worn(EquipmentSlot.FEET);
        SettlerLook.apply(state, corpse.skin());
        Direction head = corpse.getDirection();
        state.pose = Pose.SLEEPING;
        // Vanilla turns a sleeper without a bed by its body rotation; this value puts the head toward the corpse's direction.
        state.bodyRot = 90.0F - head.toYRot();
        // No time passes for the model, so its arms do not sway.
        state.ageInTicks = 0.0F;
        // The model lies with its feet at the entity: move it back by half its length, so its middle is there, and up, so its
        // back rests on the ground. The player renderer takes the passenger offset as the offset of the whole model.
        state.passengerOffset = new Vec3(-head.getStepX() * Corpse.LENGTH / 2.0, HALF_DEPTH, -head.getStepZ() * Corpse.LENGTH / 2.0);
    }
}
