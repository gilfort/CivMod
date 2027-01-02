package com.gilfort.civmod.client;

import com.gilfort.civmod.npc.Corpse;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;
import com.mojang.blaze3d.vertex.PoseStack;

/**
 * Renders a corpse as its settler lying asleep on its back, with its skin and armour ({@link SettlerLook}).
 * <p>
 * A corpse is no living entity, so only extracting the state runs here; the body is drawn by a {@link SettlerRenderer}, and
 * what places it has to be in the state.
 */
class CorpseRenderer extends EntityRenderer<Corpse, SettlerRenderState> {

    /** Half the body depth (6 px of the model): the model's axis lies this far above its back. */
    private static final double HALF_DEPTH = 3.0 * Corpse.BLOCKS_PER_MODEL_PIXEL;

    private final SettlerRenderer body;

    CorpseRenderer(EntityRendererProvider.Context context) {
        super(context);
        body = new SettlerRenderer(context);
    }

    @Override
    public SettlerRenderState createRenderState() {
        return new SettlerRenderState();
    }

    @Override
    public void extractRenderState(Corpse corpse, SettlerRenderState state, float partialTicks) {
        super.extractRenderState(corpse, state, partialTicks);
        state.skin = corpse.skin();
        SettlerLook.dress(state, corpse::worn);
        Direction head = corpse.getDirection();
        state.pose = Pose.SLEEPING;
        // Vanilla turns a sleeper without a bed by its body rotation; this value puts the head toward the corpse's direction.
        state.bodyRot = 90.0F - head.toYRot();
        // No time passes for the model, so its arms do not sway.
        state.ageInTicks = 0.0F;
        // The model lies with its feet at the entity: move it back by half its length, so its middle is there, and up, so its
        // back rests on the ground. The renderer takes the passenger offset as the offset of the whole model.
        state.passengerOffset = new Vec3(-head.getStepX() * Corpse.LENGTH / 2.0, HALF_DEPTH, -head.getStepZ() * Corpse.LENGTH / 2.0);
    }

    /** The body renderer draws the name tag too. */
    @Override
    public void submit(SettlerRenderState state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        body.submit(state, poseStack, collector, camera);
    }
}
