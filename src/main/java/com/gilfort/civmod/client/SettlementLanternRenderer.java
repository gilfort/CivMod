package com.gilfort.civmod.client;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.block.SettlementLanternBlock;
import com.gilfort.civmod.block.SettlementLanternBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Draws the red X of an unconnected Settlement Lantern: above a standing one, below a hanging one, whose support is above.
 */
public class SettlementLanternRenderer implements BlockEntityRenderer<SettlementLanternBlockEntity, SettlementLanternRenderer.State> {

    private static final float ABOVE_STANDING = 1.2F;
    private static final float BELOW_HANGING = -0.35F;
    private static final double MARKER_REACH = 0.5;

    private final ItemModelResolver itemModelResolver;

    /**
     * @param context the renderer context
     */
    public SettlementLanternRenderer(BlockEntityRendererProvider.Context context) {
        this.itemModelResolver = context.itemModelResolver();
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(SettlementLanternBlockEntity blockEntity, State state, float partialTicks, Vec3 cameraPosition,
            ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(blockEntity, state, partialTicks, cameraPosition, breakProgress);
        state.unconnected = blockEntity.isUnconnected();
        if (state.unconnected && blockEntity.getLevel() != null) {
            state.height = blockEntity.getBlockState().getValue(SettlementLanternBlock.HANGING) ? BELOW_HANGING : ABOVE_STANDING;
            state.marker.extract(itemModelResolver, blockEntity.getLevel(), partialTicks);
        }
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.unconnected) {
            state.marker.submit(poseStack, collector, state.height);
        }
    }

    @Override
    public AABB getRenderBoundingBox(SettlementLanternBlockEntity blockEntity) {
        return new AABB(blockEntity.getBlockPos()).inflate(0.0, MARKER_REACH, 0.0);
    }

    @Override
    public int getViewDistance() {
        return UnconnectedMarker.VIEW_DISTANCE;
    }

    /**
     * Render state of a Settlement Lantern.
     */
    public static class State extends BlockEntityRenderState {
        boolean unconnected;
        float height;
        final UnconnectedMarker marker = new UnconnectedMarker();
    }
}
