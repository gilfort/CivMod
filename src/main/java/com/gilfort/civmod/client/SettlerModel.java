package com.gilfort.civmod.client;

import java.util.EnumSet;
import java.util.Set;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.model.monster.zombie.ZombieVillagerModel;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.HumanoidArm;

/**
 * The settler: vanilla's zombie villager (villager head with the nose, robe, separate arms and legs) with each arm split at
 * the elbow into upper arm and forearm (source {@code blockbench/settler_family.bbmodel}). Both halves use the arm area of
 * the vanilla villager texture, so skins keep that layout.
 */
class SettlerModel extends HumanoidModel<SettlerRenderState> {

    /** In a cube the side at the highest y, which is the bottom in game (model y points down). */
    private static final Direction BOTTOM = Direction.UP;
    /** In a cube the side at the lowest y, which is the top in game. */
    private static final Direction TOP = Direction.DOWN;

    private final ModelPart rightForearm;
    private final ModelPart leftForearm;

    SettlerModel(ModelPart root) {
        super(root);
        rightForearm = rightArm.getChild("right_forearm");
        leftForearm = leftArm.getChild("left_forearm");
    }

    static LayerDefinition createBodyLayer() {
        return ZombieVillagerModel.createBodyLayer().apply(mesh -> {
            splitArm(mesh.getRoot(), "right", false, -5.0F, -3.0F, -1.0F);
            splitArm(mesh.getRoot(), "left", true, 5.0F, -1.0F, 1.0F);
            return mesh;
        });
    }

    /** The settler without the hat and its rim, for job clothing drawn without a hat. */
    static LayerDefinition createNoHatLayer() {
        return createBodyLayer().apply(mesh -> {
            mesh.getRoot().getChild("head").clearChild("hat").clearRecursively();
            return mesh;
        });
    }

    /**
     * Replaces a one-piece arm by three cubes, with the faces at the elbow hidden: the upper arm, the forearm and a flat
     * cube for the underside of the hand.
     *
     * @param pivotX where the shoulder is
     * @param minX   the left edge of the upper arm, seen from the shoulder
     * @param elbowX where the forearm turns, seen from the shoulder
     */
    private static void splitArm(PartDefinition root, String side, boolean mirror, float pivotX, float minX, float elbowX) {
        PartDefinition arm = root.addOrReplaceChild(side + "_arm",
                CubeListBuilder.create().texOffs(44, 22).mirror(mirror)
                        .addBox(minX, -2.0F, -2.0F, 4.0F, 6.0F, 4.0F, without(BOTTOM)),
                PartPose.offset(pivotX, 2.0F, 0.0F));
        arm.addOrReplaceChild(side + "_forearm",
                CubeListBuilder.create().mirror(mirror)
                        .texOffs(44, 28).addBox(-2.0F, 0.0F, -2.0F, 4.0F, 6.0F, 4.0F, without(TOP, BOTTOM))
                        .texOffs(44, 22).addBox(-2.0F, 6.0F, -2.0F, 4.0F, 0.0F, 4.0F, EnumSet.of(BOTTOM)),
                PartPose.offset(elbowX, 4.0F, 0.0F));
    }

    private static Set<Direction> without(Direction first, Direction... rest) {
        return EnumSet.complementOf(EnumSet.of(first, rest));
    }

    /** A held item follows the forearm. */
    @Override
    public void translateToHand(SettlerRenderState state, HumanoidArm arm, PoseStack poseStack) {
        super.translateToHand(state, arm, poseStack);
        ModelPart forearm = arm == HumanoidArm.RIGHT ? rightForearm : leftForearm;
        forearm.translateAndRotate(poseStack);
        // Back by the elbow's rest position: a straight arm holds its item where vanilla puts it.
        PartPose rest = forearm.getInitialPose();
        poseStack.translate(-rest.x() / 16.0F, -rest.y() / 16.0F, -rest.z() / 16.0F);
    }
}
