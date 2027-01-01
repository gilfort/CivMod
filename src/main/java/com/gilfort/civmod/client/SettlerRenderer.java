package com.gilfort.civmod.client;

import java.util.Optional;

import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SleepingPose;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;

/**
 * Renders settlers with the player model and their vanilla default skin (wide or slim arms). Skin and worn pieces come
 * from {@link SettlerLook}; this class adds what only a living settler does.
 * <p>
 * The name tag is shown within {@value #NAME_DISTANCE} blocks and only with line of sight. Sleeping settlers lie on their
 * left side, right side or back ({@link SleepingPose}). Sitting settlers take the vanilla passenger pose, lowered to the
 * ground ({@link #SIT_DROP}).
 * <p>
 * A child is drawn with the player model in vanilla's baby proportions (head 0.75, body, arms and legs half size), so the
 * settler skins fit it. The player renderer also draws real players: the child model is in it only for the length of one
 * render.
 * <p>
 * The render state is an {@link AvatarRenderState}, so vanilla submits it with its own player renderer (picked by the
 * skin's arm width): only extracting the state runs here. The side pose is therefore applied around that renderer, in
 * {@link #onRenderPre} / {@link #onRenderPost}, and taken back out for the name tag; so is the drop of the sitting pose.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID, value = Dist.CLIENT)
public class SettlerRenderer extends HumanoidMobRenderer<Settler, AvatarRenderState, PlayerModel> {

    private static final double NAME_DISTANCE = 16.0;
    /** Half the body depth (4 px): how far the back reaches below the body axis when lying face up. */
    private static final float HALF_DEPTH = 2.0F / 16.0F;
    /** How far the lower arm reaches out from the body axis (body 4 px + arm 4 px, slim arm 3 px). */
    private static final float ARM_REACH_WIDE = 8.0F / 16.0F;
    private static final float ARM_REACH_SLIM = 7.0F / 16.0F;
    /** How deep the lower arm sinks into the mattress on a side: resting on top of it looks stiff. */
    private static final float ARM_SINK = 5.0F / 16.0F;
    /**
     * How far the passenger pose is lowered to sit on the ground: the hip (12 px up, scaled by the player model's 0.9375)
     * down to the back of the forward legs (2 px).
     */
    private static final float SIT_DROP = (12.0F - 2.0F) / 16.0F * 0.9375F;
    /** The size of a child's body, arms and legs next to an adult's, as {@link HumanoidModel#BABY_TRANSFORMER} builds them. */
    private static final float CHILD_LIMB_SCALE = 0.5F;
    /** How much faster a child swings its short legs, as vanilla's babies do. */
    private static final float CHILD_STRIDE_RATE = 3.0F;
    private static final ModelLayerLocation CHILD_WIDE = new ModelLayerLocation(CivMod.id("child_settler"), "wide");
    private static final ModelLayerLocation CHILD_SLIM = new ModelLayerLocation(CivMod.id("child_settler"), "slim");
    /** The item model of a rod with the line out (an item definition of this mod that points at vanilla's cast model). */
    private static final Identifier CAST_ROD_MODEL = CivMod.id("fishing_rod_cast");
    /** The rod the cast copy was made from, and that copy (render thread only). */
    private static ItemStack lastRod = ItemStack.EMPTY;
    private static ItemStack lastCastRod = ItemStack.EMPTY;

    private final PlayerModel childWide;
    private final PlayerModel childSlim;

    /**
     * @param context the renderer context
     */
    public SettlerRenderer(EntityRendererProvider.Context context) {
        super(context, new PlayerModel(context.bakeLayer(ModelLayers.PLAYER), false), 0.5F);
        childWide = new PlayerModel(context.bakeLayer(CHILD_WIDE), false);
        childSlim = new PlayerModel(context.bakeLayer(CHILD_SLIM), true);
    }

    static void registerChildLayers(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(CHILD_WIDE, () -> childLayer(false));
        event.registerLayerDefinition(CHILD_SLIM, () -> childLayer(true));
    }

    private static LayerDefinition childLayer(boolean slim) {
        return LayerDefinition.create(PlayerModel.createMesh(CubeDeformation.NONE, slim), 64, 64).apply(HumanoidModel.BABY_TRANSFORMER);
    }

    @Override
    public AvatarRenderState createRenderState() {
        return new SettlerRenderState();
    }

    @Override
    public void extractRenderState(Settler settler, AvatarRenderState state, float partialTicks) {
        super.extractRenderState(settler, state, partialTicks);
        // The worn clothes are the settler's equipment (SettlerClothing#showWorn), which super has just put into the state.
        SettlerLook.apply(state, settler.getSkin());
        // Vanilla draws armor on an invisible body, and a settler that is away is hidden with everything it wears.
        if (!settler.showsClothes() || settler.isInvisible()) {
            SettlerLook.undress(state);
            // A helmet without an armour model would be drawn as an item on the head.
            state.headItem.clear();
        }
        SettlerRenderState settlerState = (SettlerRenderState) state;
        // The size of the body, arms and legs, which the offsets of the poses are measured on.
        float size = settler.isChild() ? CHILD_LIMB_SCALE : 1.0F;
        settlerState.childModel = null;
        if (settler.isChild()) {
            shrink(settlerState);
        }
        settlerState.line = FishingLineRenderer.extract(settler, partialTicks);
        settlerState.drop = settler.isSitting() ? SIT_DROP * size : 0.0F;
        if (settler.castTarget().isPresent() && settler.getMainHandItem().is(Items.FISHING_ROD)) {
            showCastRod(settler, state);
        }
        state.isPassenger |= settler.isSitting();
        if (settler.isSipping()) {
            raiseToMouth(settler, state);
        }
        lieInBed(settler, settlerState, size);
    }

    private void shrink(SettlerRenderState state) {
        state.childModel = state.skin.model() == PlayerModelType.SLIM ? childSlim : childWide;
        // Vanilla places the arms of a swing by it.
        state.ageScale = CHILD_LIMB_SCALE;
        state.walkAnimationPos *= CHILD_STRIDE_RATE;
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
            // A child's back is closer to the body axis than an adult's: down onto the bed with it.
            state.lift = HALF_DEPTH * size - HALF_DEPTH;
            return;
        }
        // Roll around the body axis, which runs along the bed. On its side the lower arm rests on the bed instead of
        // the back: lift the body axis by the difference, minus the part of the arm that sinks into the mattress.
        float angle = (float) Math.toRadians(pose == SleepingPose.LEFT_SIDE ? 90.0 : -90.0);
        state.roll = new Quaternionf().rotationAxis(angle, bed.getStepX(), 0.0F, bed.getStepZ());
        float armReach = state.skin.model() == PlayerModelType.SLIM ? ARM_REACH_SLIM : ARM_REACH_WIDE;
        state.lift = (armReach - ARM_SINK) * size - HALF_DEPTH;
    }

    /**
     * A sip: the arm that holds the drink goes up to the mouth, in the pose vanilla uses for a goat horn.
     */
    private static void raiseToMouth(Settler settler, AvatarRenderState state) {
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
    private static void showCastRod(Settler settler, AvatarRenderState state) {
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
    protected float getShadowRadius(AvatarRenderState state) {
        float radius = super.getShadowRadius(state);
        return ((SettlerRenderState) state).childModel == null ? radius : radius * Settler.CHILD_SCALE;
    }

    @Override
    public Identifier getTextureLocation(AvatarRenderState state) {
        return state.skin.body().texturePath();
    }

    /** A drawn bow, a crossbow being loaded or held loaded and a raised shield take vanilla's poses; every other full hand just holds its item. */
    @Override
    protected HumanoidModel.ArmPose getArmPose(Settler settler, HumanoidArm arm) {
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

    /**
     * Last listener, so the pose is only pushed and the child model only put in when the render goes ahead (and
     * {@link #onRenderPost} takes both out again).
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    static void onRenderPre(RenderLivingEvent.Pre<?, ?, ?> event) {
        if (!(event.getRenderState() instanceof SettlerRenderState state)) {
            return;
        }
        if (state.childModel != null && event.getRenderer() instanceof AvatarRenderer<?> renderer) {
            state.replacedModel = renderer.model;
            renderer.model = state.childModel;
        }
        if (state.posed()) {
            event.getPoseStack().pushPose();
            event.getPoseStack().translate(0.0F, state.lift - state.drop, 0.0F);
            if (state.roll != null) {
                event.getPoseStack().rotate(state.roll);
            }
        }
    }

    @SubscribeEvent
    static void onRenderPost(RenderLivingEvent.Post<?, ?, ?> event) {
        if (event.getRenderState() instanceof SettlerRenderState state) {
            if (state.replacedModel != null && event.getRenderer() instanceof AvatarRenderer<?> renderer) {
                renderer.model = state.replacedModel;
                state.replacedModel = null;
            }
            if (state.posed()) {
                event.getPoseStack().popPose();
            }
            // After the pose is taken out again: the line is drawn in world space from the settler's feet.
            state.line.ifPresent(line -> FishingLineRenderer.submit(line, event.getPoseStack(), event.getSubmitNodeCollector(), state.lightCoords));
        }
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

    /**
     * The player render state plus tonight's side pose (none when awake or lying on the back), the lift of a sleeper, the
     * sitting drop, the model of a child and the Fisherman's cast line (none while no line is out).
     */
    private static final class SettlerRenderState extends AvatarRenderState {
        private Optional<FishingLineRenderer.Line> line = Optional.empty();
        private @Nullable Quaternionf roll;
        private float lift;
        private float drop;
        private @Nullable PlayerModel childModel;
        /** The renderer's own model while the child model is in it. */
        private @Nullable PlayerModel replacedModel;

        /** @return whether the model is drawn in a pose of its own around the vanilla renderer */
        boolean posed() {
            return roll != null || lift != 0.0F || drop != 0.0F;
        }
    }
}
