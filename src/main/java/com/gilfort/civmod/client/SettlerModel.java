package com.gilfort.civmod.client;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.animation.KeyframeAnimation;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.LayerDefinitions;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeDefinition;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.monster.zombie.ZombieVillagerModel;
import net.minecraft.client.renderer.entity.ArmorModelSet;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;

/**
 * The settler: vanilla's zombie villager (villager head with the nose, robe, separate arms and legs) with each arm split at
 * the elbow into upper arm and forearm (source {@code blockbench/settler_family.bbmodel}). Both halves use the arm area of
 * the vanilla villager texture, so skins keep that layout. The armour sleeves are split the same way, and the same class
 * draws them, so skin, job clothing and armour bend together in the greeting gesture.
 */
class SettlerModel extends HumanoidModel<SettlerRenderState> {

    /** In a cube the side at the highest y, which is the bottom in game (model y points down). */
    private static final Direction BOTTOM = Direction.UP;
    /** In a cube the side at the lowest y, which is the top in game. */
    private static final Direction TOP = Direction.DOWN;

    /** Vanilla's texture coordinates of the arm on the skin (64 x 64) and on the armour textures (64 x 32). */
    private static final int SKIN_ARM_U = 44;
    private static final int SKIN_ARM_V = 22;
    private static final int ARMOUR_ARM_U = 40;
    private static final int ARMOUR_ARM_V = 16;
    /** How far the chest plate stands off the body, vanilla's {@link LayerDefinitions#OUTER_ARMOR_DEFORMATION}. */
    private static final float ARMOUR_GROW = 1.0F;

    /**
     * Where an arm sits.
     *
     * @param pivotX where the shoulder is
     * @param minX   the left edge of the upper arm, seen from the shoulder
     * @param elbowX where the forearm turns, seen from the shoulder
     */
    private record Arm(String side, boolean mirror, float pivotX, float minX, float elbowX) {
        static final Arm RIGHT = new Arm("right", false, -5.0F, -3.0F, -1.0F);
        static final Arm LEFT = new Arm("left", true, 5.0F, -1.0F, 1.0F);
    }

    private final ModelPart rightForearm;
    private final ModelPart leftForearm;
    private final KeyframeAnimation greet;

    SettlerModel(ModelPart root) {
        super(root);
        rightForearm = rightArm.getChild("right_forearm");
        leftForearm = leftArm.getChild("left_forearm");
        greet = SettlerAnimations.GREET.bake(root);
    }

    static LayerDefinition createBodyLayer() {
        return ZombieVillagerModel.createBodyLayer().apply(mesh -> splitArms(mesh, SKIN_ARM_U, SKIN_ARM_V, 0.0F));
    }

    /** The settler without the hat and its rim, for job clothing drawn without a hat. */
    static LayerDefinition createNoHatLayer() {
        return createBodyLayer().apply(mesh -> {
            mesh.getRoot().getChild("head").clearChild("hat").clearRecursively();
            return mesh;
        });
    }

    /** Vanilla's zombie villager armour with the sleeves split at the elbow. */
    static ArmorModelSet<LayerDefinition> createArmorLayers() {
        ArmorModelSet<LayerDefinition> vanilla = ZombieVillagerModel.createArmorLayerSet(LayerDefinitions.INNER_ARMOR_DEFORMATION,
                new CubeDeformation(ARMOUR_GROW));
        // Only the chest plate has sleeves. The other pieces get empty forearms, which every settler model has.
        return new ArmorModelSet<>(vanilla.head().apply(SettlerModel::addEmptyForearms),
                vanilla.chest().apply(mesh -> splitArms(mesh, ARMOUR_ARM_U, ARMOUR_ARM_V, ARMOUR_GROW)),
                vanilla.legs().apply(SettlerModel::addEmptyForearms),
                vanilla.feet().apply(SettlerModel::addEmptyForearms));
    }

    private static MeshDefinition splitArms(MeshDefinition mesh, int u, int v, float grow) {
        splitArm(mesh.getRoot(), Arm.RIGHT, u, v, grow);
        splitArm(mesh.getRoot(), Arm.LEFT, u, v, grow);
        return mesh;
    }

    private static MeshDefinition addEmptyForearms(MeshDefinition mesh) {
        for (Arm arm : List.of(Arm.RIGHT, Arm.LEFT)) {
            mesh.getRoot().getChild(arm.side() + "_arm").addOrReplaceChild(arm.side() + "_forearm", CubeListBuilder.create(),
                    PartPose.offset(arm.elbowX(), 4.0F, 0.0F));
        }
        return mesh;
    }

    /**
     * Replaces a one-piece arm by three cubes, with the faces at the elbow hidden: the upper arm, the forearm and a flat
     * cube for the underside of the hand. The texture rows are those of the one-piece arm.
     */
    private static void splitArm(PartDefinition root, Arm arm, int u, int v, float grow) {
        PartDefinition upper = root.addOrReplaceChild(arm.side() + "_arm",
                cubes(armCube(arm, u, v, arm.minX(), -2.0F, 6.0F, grow, without(BOTTOM))),
                PartPose.offset(arm.pivotX(), 2.0F, 0.0F));
        upper.addOrReplaceChild(arm.side() + "_forearm",
                cubes(armCube(arm, u, v + 6, -2.0F, 0.0F, 6.0F, grow, without(TOP, BOTTOM)),
                        armCube(arm, u, v, -2.0F, 6.0F, 0.0F, grow, EnumSet.of(BOTTOM))),
                PartPose.offset(arm.elbowX(), 4.0F, 0.0F));
    }

    /**
     * A piece of an arm, 4 x 4 across. Armour is grown around it; along the arm each half grows at its own end only (the
     * shoulder or the hand), so the halves meet at the elbow and do not overlap.
     */
    private static CubeDefinition armCube(Arm arm, int u, int v, float x, float y, float height, float grow,
            Set<Direction> faces) {
        // The flat cube of the hand moves down with the forearm; the halves move away from the elbow by half the growth.
        float growAlong = height == 0.0F ? 0.0F : grow / 2.0F;
        float shift = height == 0.0F ? grow : y < 0.0F ? -growAlong : growAlong;
        return new CubeDefinition(null, u, v, x, y + shift, -2.0F, 4.0F, height, 4.0F,
                new CubeDeformation(grow, growAlong, grow), arm.mirror(), 1.0F, 1.0F, faces);
    }

    /** {@link CubeListBuilder} has no way to add a cube that is both grown and missing a face. */
    private static CubeListBuilder cubes(CubeDefinition... definitions) {
        return new CubeListBuilder() {
            @Override
            public List<CubeDefinition> getCubes() {
                return List.of(definitions);
            }
        };
    }

    private static Set<Direction> without(Direction first, Direction... rest) {
        return EnumSet.complementOf(EnumSet.of(first, rest));
    }

    @Override
    public void setupAnim(SettlerRenderState state) {
        super.setupAnim(state);
        if (!state.greet.isStarted()) {
            return;
        }
        long millis = state.greet.getTimeInMillis(state.ageInTicks);
        float seconds = millis / 1000.0F;
        if (seconds >= SettlerAnimations.GREET.lengthInSeconds()) {
            return;
        }
        // The walking and holding pose of the greeting arm fades out while it rises and back in while it sinks.
        float raised = Mth.clamp(seconds / SettlerAnimations.RAISE_SECONDS, 0.0F, 1.0F)
                * Mth.clamp((SettlerAnimations.GREET.lengthInSeconds() - seconds) / SettlerAnimations.LOWER_SECONDS, 0.0F, 1.0F);
        rightArm.xRot *= 1.0F - raised;
        rightArm.yRot *= 1.0F - raised;
        rightArm.zRot *= 1.0F - raised;
        greet.apply(millis, 1.0F);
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
