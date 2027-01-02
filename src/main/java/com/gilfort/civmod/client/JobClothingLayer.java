package com.gilfort.civmod.client;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.resources.Identifier;

/**
 * The clothing of the Job a settler worked last ({@link JobLook}), drawn over the skin on the same cubes, like vanilla's
 * villager profession layer. A helmet replaces the hat of the clothing. Children hold no Job and wear none.
 */
class JobClothingLayer extends RenderLayer<SettlerRenderState, SettlerModel> {

    /** The draw order of the pieces of clothing, above the skin (0). */
    private static final int PROFESSION_ORDER = 1;

    private final SettlerModel bareHeaded;

    /**
     * @param parent     the settler renderer
     * @param bareHeaded the settler model without the hat and its rim ({@link SettlerModel#createNoHatLayer})
     */
    JobClothingLayer(RenderLayerParent<SettlerRenderState, SettlerModel> parent, SettlerModel bareHeaded) {
        super(parent);
        this.bareHeaded = bareHeaded;
    }

    @Override
    public void submit(PoseStack poseStack, SubmitNodeCollector collector, int lightCoords, SettlerRenderState state, float yRot,
            float xRot) {
        if (state.isInvisible || state.child) {
            return;
        }
        state.job.flatMap(JobLooks::get).ifPresent(look -> {
            boolean covered = !state.headEquipment.isEmpty() || !state.headItem.isEmpty() || state.wornHeadType != null;
            SettlerModel body = look.hat() && !covered ? getParentModel() : bareHeaded;
            draw(body, look.professionTexture(), PROFESSION_ORDER, poseStack, collector, lightCoords, state);
        });
    }

    private static void draw(SettlerModel body, Identifier texture, int order, PoseStack poseStack, SubmitNodeCollector collector,
            int lightCoords, SettlerRenderState state) {
        renderColoredCutoutModel(body, texture, poseStack, collector, lightCoords, state, -1, order);
    }
}
