package com.gilfort.civmod.client;

import java.util.Optional;

import org.joml.Quaternionf;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerSkins;
import com.gilfort.civmod.npc.SleepingPose;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.ArmorModelSet;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.VillagerRenderer;
import net.minecraft.client.renderer.entity.layers.CustomHeadLayer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.entity.layers.WingsLayer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;

/**
 * Renders settlers with their villager-humanoid model ({@link SettlerModel}), skin and job clothing with its tier badge ({@link JobClothingLayer}). The worn pieces are drawn as armour
 * on vanilla's zombie villager armour meshes, sleeves split at the elbow; cloth is left out ({@link SettlerLook}).
 * While the greeting gesture plays, a held item is hidden.
 * <p>
 * The name tag is shown within {@value #NAME_DISTANCE} blocks and only with line of sight. Sleeping settlers lie on their
 * left side, right side or back ({@link SleepingPose}). Sitting settlers take the vanilla passenger pose, lowered to the
 * ground ({@link #SIT_DROP}).
 * <p>
 * A child is the same model in vanilla's baby proportions (head 0.75, body, arms and legs half size) with the same skin.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID, value = Dist.CLIENT)
public class SettlerRenderer extends MobRenderer<Settler, SettlerRenderState, SettlerModel> {

    private static final double NAME_DISTANCE = 16.0;
    /** Half the body depth vanilla's sleeping pose fits (the player's 4 px). */
    private static final float VANILLA_HALF_DEPTH = 2.0F * Corpse.BLOCKS_PER_MODEL_PIXEL;
    /** Half the settler's body depth (6 px): how far the back reaches below the body axis when lying face up. */
    private static final float HALF_DEPTH = 3.0F * Corpse.BLOCKS_PER_MODEL_PIXEL;
    /** How far the lower arm reaches out from the body axis (body 4 px + arm 4 px). */
    private static final float ARM_REACH = 8.0F * Corpse.BLOCKS_PER_MODEL_PIXEL;
    /** How deep the lower arm sinks into the mattress on a side: resting on top of it looks stiff. */
    private static final float ARM_SINK = 5.0F * Corpse.BLOCKS_PER_MODEL_PIXEL;
    /** The size of the model in the world, vanilla's scale for villagers and players. */
    private static final float MODEL_SCALE = 0.9375F;
    /** How far the passenger pose is lowered to sit on the ground: from the hip (12 px up) to the back of the forward legs (2 px). */
    private static final float SIT_DROP = (12.0F - 2.0F) * Corpse.BLOCKS_PER_MODEL_PIXEL;
    /** The size of a child's body, arms and legs next to an adult's, as {@link HumanoidModel#BABY_TRANSFORMER} builds them. */
    private static final float CHILD_LIMB_SCALE = 0.5F;
    /** How much faster a child swings its short legs, as vanilla's babies do. */
    private static final float CHILD_STRIDE_RATE = 3.0F;
    private static final ModelLayerLocation ADULT = new ModelLayerLocation(CivMod.id("settler"), "main");
    private static final ModelLayerLocation BARE_HEADED = new ModelLayerLocation(CivMod.id("settler"), "no_hat");
    private static final ModelLayerLocation CHILD = new ModelLayerLocation(CivMod.id("child_settler"), "main");
    private static final ArmorModelSet<ModelLayerLocation> ARMOUR = new ArmorModelSet<>(armourLayer("helmet"),
            armourLayer("chestplate"), armourLayer("leggings"), armourLayer("boots"));
    /** The item model of a rod with the line out (an item definition of this mod that points at vanilla's cast model). */
    private static final Identifier CAST_ROD_MODEL = CivMod.id("fishing_rod_cast");
    /** The rod the cast copy was made from, and that copy (render thread only). */
    private static ItemStack lastRod = ItemStack.EMPTY;
    private static ItemStack lastCastRod = ItemStack.EMPTY;

    private final SettlerModel adultModel;
    private final SettlerModel childModel;

    /**
     * @param context the renderer context
     */
    public SettlerRenderer(EntityRendererProvider.Context context) {
        super(context, new SettlerModel(context.bakeLayer(ADULT)), 0.5F);
        adultModel = model;
        childModel = new SettlerModel(context.bakeLayer(CHILD));
        addLayer(new JobClothingLayer(this, new SettlerModel(context.bakeLayer(BARE_HEADED))));
        addLayer(new CustomHeadLayer<>(this, context.getModelSet(), context.getPlayerSkinRenderCache(), VillagerRenderer.CUSTOM_HEAD_TRANSFORMS));
        addLayer(new WingsLayer<>(this, context.getModelSet(), context.getEquipmentRenderer()));
        addLayer(new ItemInHandLayer<>(this));
        addLayer(new HumanoidArmorLayer<>(this, ArmorModelSet.bake(ARMOUR, context.getModelSet(), SettlerModel::new),
                context.getEquipmentRenderer()));
    }

    static void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(ADULT, SettlerModel::createBodyLayer);
        event.registerLayerDefinition(BARE_HEADED, SettlerModel::createNoHatLayer);
        event.registerLayerDefinition(CHILD, () -> SettlerModel.createBodyLayer().apply(HumanoidModel.BABY_TRANSFORMER));
        ArmorModelSet<LayerDefinition> armour = SettlerModel.createArmorLayers();
        for (EquipmentSlot slot : ClothingRules.SLOTS) {
            event.registerLayerDefinition(ARMOUR.get(slot), () -> armour.get(slot));
        }
    }

    private static ModelLayerLocation armourLayer(String piece) {
        return new ModelLayerLocation(CivMod.id("settler"), piece);
    }

    @Override
    public SettlerRenderState createRenderState() {
        return new SettlerRenderState();
    }

    @Override
    public void extractRenderState(Settler settler, SettlerRenderState state, float partialTicks) {
        super.extractRenderState(settler, state, partialTicks);
        // The worn pieces are the settler's equipment (SettlerClothing#showWorn).
        HumanoidMobRenderer.extractHumanoidRenderState(settler, state, partialTicks, itemModelResolver);
        state.leftArmPose = getArmPose(settler, HumanoidArm.LEFT);
        state.rightArmPose = getArmPose(settler, HumanoidArm.RIGHT);
        state.skin = settler.shownSkin();
        state.child = settler.isChild();
        state.job = settler.shownJob();
        state.tier = settler.shownTier();
        // Vanilla draws armor on an invisible body, and a settler that is away is hidden with everything it wears. A child
        // wears none: the armour meshes do not fit its proportions.
        if (!settler.showsClothes() || settler.isInvisible() || state.child) {
            SettlerLook.undress(state);
        } else {
            SettlerLook.hideCloth(state);
        }
        // The size of the body, arms and legs, which the offsets of the poses are measured on.
        float size = state.child ? CHILD_LIMB_SCALE : 1.0F;
        if (state.child) {
            // Vanilla places the arms of a swing by it.
            state.ageScale = CHILD_LIMB_SCALE;
            state.walkAnimationPos *= CHILD_STRIDE_RATE;
        }
        state.line = FishingLineRenderer.extract(settler, partialTicks);
        state.drop = settler.isSitting() ? SIT_DROP * size : 0.0F;
        if (settler.castTarget().isPresent() && settler.getMainHandItem().is(Items.FISHING_ROD)) {
            showCastRod(settler, state);
        }
        state.isPassenger |= settler.isSitting();
        if (settler.isSipping()) {
            raiseToMouth(settler, state);
        }
        lieInBed(settler, state, size);
        state.greet.copyFrom(settler.greetGesture().state());
        if (settler.isGreeting()) {
            emptyHands(state);
        }
    }

    /** The greeting hand is empty, and so is the other: a held item and a cast line are hidden while the gesture plays. */
    private static void emptyHands(SettlerRenderState state) {
        state.rightHandItemState.clear();
        state.leftHandItemState.clear();
        state.line = Optional.empty();
    }

    /** Tonight's side pose of a sleeper, and how far it is moved up or down to lie on the bed; nothing while awake. */
    private static void lieInBed(Settler settler, SettlerRenderState state, float size) {
        state.roll = null;
        state.lift = 0.0F;
        Direction bed = state.bedOrientation;
        if (!settler.hasPose(Pose.SLEEPING) || bed == null) {
            return;
        }
        SleepingPose pose = SleepingPose.of(settler.getUUID(), settler.level().getOverworldClockTime());
        if (pose == SleepingPose.BACK) {
            // The settler's body is deeper than the player's, and a child's is shallower: onto the bed with its back.
            state.lift = HALF_DEPTH * size - VANILLA_HALF_DEPTH;
            return;
        }
        // Roll around the body axis, which runs along the bed. On its side the lower arm rests on the bed instead of
        // the back: lift the body axis by the difference, minus the part of the arm that sinks into the mattress.
        float angle = (float) Math.toRadians(pose == SleepingPose.LEFT_SIDE ? 90.0 : -90.0);
        state.roll = new Quaternionf().rotationAxis(angle, bed.getStepX(), 0.0F, bed.getStepZ());
        state.lift = (ARM_REACH - ARM_SINK) * size - VANILLA_HALF_DEPTH;
    }

    /**
     * A sip: the arm that holds the drink goes up to the mouth, in the pose vanilla uses for a goat horn.
     */
    private static void raiseToMouth(Settler settler, SettlerRenderState state) {
        if (settler.getMainArm() == HumanoidArm.RIGHT) {
            state.rightArmPose = HumanoidModel.ArmPose.TOOT_HORN;
        } else {
            state.leftArmPose = HumanoidModel.ArmPose.TOOT_HORN;
        }
    }

    /**
     * Vanilla picks the cast model of the rod only for a player with a hook out, so a settler with its line out gets the
     * cast model through a copy of the rod that names it.
     */
    private static void showCastRod(Settler settler, SettlerRenderState state) {
        ItemStack cast = castRodOf(settler.getMainHandItem());
        boolean right = settler.getMainArm() == HumanoidArm.RIGHT;
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.getItemModelResolver().updateForTopItem(right ? state.rightHandItemState : state.leftHandItemState, cast,
                right ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND : ItemDisplayContext.THIRD_PERSON_LEFT_HAND, minecraft.level, settler,
                settler.getId());
    }

    /** The cast-model copy of a rod; kept for the last rod seen, so a frame does not copy the stack again. */
    private static ItemStack castRodOf(ItemStack rod) {
        if (lastRod.isEmpty() || !ItemStack.isSameItemSameComponents(lastRod, rod)) {
            lastRod = rod.copy();
            lastCastRod = rod.copy();
            lastCastRod.set(DataComponents.ITEM_MODEL, CAST_ROD_MODEL);
        }
        return lastCastRod;
    }

    @Override
    protected float getShadowRadius(SettlerRenderState state) {
        float radius = super.getShadowRadius(state);
        return state.child ? radius * Settler.CHILD_SCALE : radius;
    }

    @Override
    public Identifier getTextureLocation(SettlerRenderState state) {
        return SettlerSkins.texture(state.skin);
    }

    @Override
    protected void scale(SettlerRenderState state, PoseStack poseStack) {
        poseStack.scale(MODEL_SCALE, MODEL_SCALE, MODEL_SCALE);
    }

    /** A drawn bow, a crossbow being loaded or held loaded and a raised shield take vanilla's poses; every other full hand just holds its item. */
    private static HumanoidModel.ArmPose getArmPose(Settler settler, HumanoidArm arm) {
        ItemStack held = settler.getItemHeldByArm(arm);
        if (held.isEmpty()) {
            return HumanoidModel.ArmPose.EMPTY;
        }
        if (CrossbowItem.isCharged(held)) {
            return HumanoidModel.ArmPose.CROSSBOW_HOLD;
        }
        if (!settler.isUsingItem() || settler.getUsedItemHand().asArm(settler.getMainArm()) != arm) {
            return HumanoidModel.ArmPose.ITEM;
        }
        return switch (held.getUseAnimation()) {
            case BOW -> HumanoidModel.ArmPose.BOW_AND_ARROW;
            case CROSSBOW -> HumanoidModel.ArmPose.CROSSBOW_CHARGE;
            case BLOCK -> HumanoidModel.ArmPose.BLOCK;
            default -> HumanoidModel.ArmPose.ITEM;
        };
    }

    @Override
    protected boolean shouldShowName(Settler settler, double distanceToCameraSq) {
        Minecraft minecraft = Minecraft.getInstance();
        return settler.hasCustomName() && !settler.isInvisible() && distanceToCameraSq <= NAME_DISTANCE * NAME_DISTANCE
                && minecraft.player != null && settler.isSeenBy(minecraft.player);
    }

    /** Puts the child model in for a child and draws the model in the settler's own pose. */
    @Override
    public void submit(SettlerRenderState state, PoseStack poseStack, SubmitNodeCollector collector, CameraRenderState camera) {
        model = state.child ? childModel : adultModel;
        poseStack.pushPose();
        if (state.posed()) {
            poseStack.translate(0.0F, state.lift - state.drop, 0.0F);
            if (state.roll != null) {
                poseStack.rotate(state.roll);
            }
        }
        super.submit(state, poseStack, collector, camera);
        poseStack.popPose();
        // Outside the pose: the line is drawn in world space from the settler's feet.
        state.line.ifPresent(line -> FishingLineRenderer.submit(line, poseStack, collector, state.lightCoords));
    }

    /**
     * The name tag is drawn inside the rolled or lowered pose: take the roll back out so it stays upright above the
     * settler, and the drop, since the tag already sits on the lower sitting hitbox.
     */
    @SubscribeEvent
    static void onNameTag(RenderNameTagEvent.DoRender event) {
        if (event.getEntityRenderState() instanceof SettlerRenderState state && state.posed()) {
            if (state.roll != null) {
                event.getPoseStack().rotate(new Quaternionf(state.roll).conjugate());
            }
            event.getPoseStack().translate(0.0F, state.drop - state.lift, 0.0F);
        }
    }
}
