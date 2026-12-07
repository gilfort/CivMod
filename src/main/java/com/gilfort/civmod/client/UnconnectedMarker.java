package com.gilfort.civmod.client;

import com.gilfort.civmod.registry.ModItems;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.Level;

/**
 * The floating, rotating red X of a block that is not connected to its settlement, as part of a block entity's render state.
 */
final class UnconnectedMarker {

    /** How far away the X is drawn, in blocks. */
    static final int VIEW_DISTANCE = 32;

    private static final float DEGREES_PER_TICK = 3.0F;
    private static final float SCALE = 0.25F;

    private final ItemStackRenderState item = new ItemStackRenderState();
    private float rotation;

    void extract(ItemModelResolver itemModelResolver, Level level, float partialTicks) {
        rotation = (level.getGameTime() + partialTicks) * DEGREES_PER_TICK;
        itemModelResolver.updateForTopItem(item, ModItems.UNCONNECTED_MARKER.get().getDefaultInstance(), ItemDisplayContext.FIXED, level, null, 0);
    }

    /**
     * @param height the height of the X above the bottom of the block
     */
    void submit(PoseStack poseStack, SubmitNodeCollector collector, float height) {
        if (item.isEmpty()) {
            return;
        }
        poseStack.pushPose();
        poseStack.translate(0.5F, height, 0.5F);
        poseStack.rotateDegrees(Axis.YP, rotation);
        poseStack.scale(SCALE, SCALE, SCALE);
        item.submit(poseStack, collector, LightCoordsUtil.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 0);
        poseStack.popPose();
    }
}
