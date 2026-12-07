package com.gilfort.civmod.client;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.block.JobBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;

/**
 * Draws a floating, rotating red X above unconnected JobBlocks and the beam of a glowing Center Block.
 */
public class JobBlockRenderer implements BlockEntityRenderer<JobBlockEntity, JobBlockRenderer.State> {

    private static final float MARKER_HEIGHT = 1.5F;

    private final ItemModelResolver itemModelResolver;

    /**
     * @param context the renderer context
     */
    public JobBlockRenderer(BlockEntityRendererProvider.Context context) {
        this.itemModelResolver = context.itemModelResolver();
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(JobBlockEntity blockEntity, State state, float partialTicks, Vec3 cameraPosition,
            ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(blockEntity, state, partialTicks, cameraPosition, breakProgress);
        state.beam = blockEntity.getGlow() == JobBlockEntity.GLOW_BEAM;
        if (state.beam && blockEntity.getLevel() != null) {
            state.beamTime = blockEntity.getLevel().getGameTime() + partialTicks;
        }
        state.unconnected = blockEntity.isUnconnected();
        if (state.unconnected && blockEntity.getLevel() != null) {
            state.marker.extract(itemModelResolver, blockEntity.getLevel(), partialTicks);
        }
    }

    @Override
    public void submit(State state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.beam) {
            // Like a beacon's beam, white, from the block up to the build limit.
            BeaconRenderer.submitBeaconBeam(poseStack, collector, BeaconRenderer.BEAM_LOCATION, state.beamTime, 1.0F, 0,
                    BeaconRenderer.MAX_RENDER_Y, 0xFFFFFFFF, BeaconRenderer.SOLID_BEAM_RADIUS, BeaconRenderer.BEAM_GLOW_RADIUS);
        }
        if (state.unconnected) {
            state.marker.submit(poseStack, collector, MARKER_HEIGHT);
        }
    }

    /**
     * Widens the bounding box of a glowing block up to the build limit, so the beam is not culled when the block
     * itself is out of view. Other JobBlocks keep the default one-block box.
     */
    @Override
    public AABB getRenderBoundingBox(JobBlockEntity blockEntity) {
        BlockPos pos = blockEntity.getBlockPos();
        if (blockEntity.getGlow() != JobBlockEntity.GLOW_BEAM) {
            return new AABB(pos);
        }
        return new AABB(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1, BeaconRenderer.MAX_RENDER_Y,
                pos.getZ() + 1);
    }

    /** Like a vanilla beacon, the beam is visible from the full render distance. */
    @Override
    public int getViewDistance() {
        return Minecraft.getInstance().options.getEffectiveRenderDistance() * 16;
    }

    /** Only a glowing block is drawn from the beam distance; every other JobBlock keeps the short range. */
    @Override
    public boolean shouldRender(JobBlockEntity blockEntity, Vec3 cameraPosition) {
        int range = blockEntity.getGlow() == JobBlockEntity.GLOW_BEAM ? getViewDistance() : UnconnectedMarker.VIEW_DISTANCE;
        return Vec3.atCenterOf(blockEntity.getBlockPos()).closerThan(cameraPosition, range);
    }

    @Override
    public boolean shouldRenderOffScreen() {
        return true;
    }

    /**
     * Render state of a JobBlock.
     */
    public static class State extends BlockEntityRenderState {
        boolean unconnected;
        boolean beam;
        float beamTime;
        final UnconnectedMarker marker = new UnconnectedMarker();
    }
}
