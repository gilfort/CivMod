package com.gilfort.civmod.client;

import java.util.stream.Stream;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;

/**
 * The clothing of the Job a settler worked last ({@link JobLook}), drawn over the skin on the same cubes, like vanilla's
 * villager profession layer, tinted and with an overlay where the Job has one, and vanilla's badge of the settler's tier
 * on top. A helmet replaces the hat of the clothing. Children hold no Job and wear none.
 */
class JobClothingLayer extends RenderLayer<SettlerRenderState, SettlerModel> {

    /** The draw order of the pieces of clothing, above the skin (0). */
    private static final int PROFESSION_ORDER = 1;
    private static final int OVERLAY_ORDER = 2;
    private static final int BADGE_ORDER = 3;
    private static final int UNTINTED = ARGB.white(1.0F);
    /** The badges of tier 1 to 5, as vanilla draws them on a zombie villager. */
    private static final Identifier[] BADGES = Stream.of("stone", "iron", "gold", "emerald", "diamond")
            .map(badge -> Identifier.withDefaultNamespace("textures/entity/zombie_villager/profession_level/" + badge + ".png"))
            .toArray(Identifier[]::new);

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
        state.job.flatMap(JobLooks::get).ifPresent(clothing -> {
            JobLook look = clothing.look();
            boolean covered = !state.headEquipment.isEmpty() || !state.headItem.isEmpty() || state.wornHeadType != null;
            SettlerModel body = look.hat() && !covered ? getParentModel() : bareHeaded;
            draw(body, look.professionTexture(), look.tint().orElse(UNTINTED), PROFESSION_ORDER, poseStack, collector, lightCoords,
                    state);
            clothing.overlay().ifPresent(
                    texture -> draw(body, texture, UNTINTED, OVERLAY_ORDER, poseStack, collector, lightCoords, state));
            draw(body, BADGES[state.tier - 1], UNTINTED, BADGE_ORDER, poseStack, collector, lightCoords, state);
        });
    }

    private static void draw(SettlerModel body, Identifier texture, int color, int order, PoseStack poseStack,
            SubmitNodeCollector collector, int lightCoords, SettlerRenderState state) {
        renderColoredCutoutModel(body, texture, poseStack, collector, lightCoords, state, color, order);
    }
}
