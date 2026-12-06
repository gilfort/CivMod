package com.gilfort.civmod.npc;

import java.util.Optional;

import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.mojang.logging.LogUtils;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import net.minecraft.core.Direction;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * What a dead settlement member leaves (vault {@code Jobs/Undertaker.md}): the settler lying on its back, with its gear and
 * everything a revival needs ({@link FallenSettler}). It is an entity of its own and no {@link Settler}, so no look for
 * settlers or members finds it and no mob goes for it.
 * <p>
 * Nothing harms or moves it, and it does nothing of its own. A right click with a revival item brings the settler back
 * ({@link SettlerRevival}); {@code /kill} removes it and drops the gear.
 * <p>
 * The entity sits at the middle of the lying body; {@link #getDirection()} is where the head points.
 */
public final class Corpse extends Entity {

    /** How many blocks one pixel of the player model covers: 16 px a block, drawn at the model's scale of 0.9375. */
    public static final float BLOCKS_PER_MODEL_PIXEL = 0.9375F / 16.0F;
    /** The length of the lying body, head to feet: 32 px of the model. */
    public static final float LENGTH = 32.0F * BLOCKS_PER_MODEL_PIXEL;
    /** The width of the lying body, arm to arm: 16 px of the model. */
    public static final float WIDTH = 16.0F * BLOCKS_PER_MODEL_PIXEL;
    /** The height of the hitbox: a little above the body, so the corpse is easy to aim at. */
    public static final float HEIGHT = 0.4F;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SAVE_KEY = "fallen";

    private static final EntityDataAccessor<Integer> SKIN = SynchedEntityData.defineId(Corpse.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<ItemStack> HEAD = SynchedEntityData.defineId(Corpse.class, EntityDataSerializers.ITEM_STACK);
    private static final EntityDataAccessor<ItemStack> CHEST = SynchedEntityData.defineId(Corpse.class, EntityDataSerializers.ITEM_STACK);
    private static final EntityDataAccessor<ItemStack> LEGS = SynchedEntityData.defineId(Corpse.class, EntityDataSerializers.ITEM_STACK);
    private static final EntityDataAccessor<ItemStack> FEET = SynchedEntityData.defineId(Corpse.class, EntityDataSerializers.ITEM_STACK);

    /** Server: whom the corpse is of; a client's copy has none. */
    private @Nullable FallenSettler fallen;

    /**
     * @param type  the entity type
     * @param level the level
     */
    public Corpse(EntityType<? extends Corpse> type, Level level) {
        super(type, level);
    }

    /**
     * Lays the corpse of a settler into the world.
     *
     * @param level  the level
     * @param at     the middle of the lying body, on the ground
     * @param facing the yaw the head points to; it is rounded to the nearest of the four directions
     * @param fallen whom the corpse is of
     * @return the corpse
     */
    static Corpse lay(ServerLevel level, Vec3 at, float facing, FallenSettler fallen) {
        Corpse corpse = new Corpse(ModEntityTypes.CORPSE.get(), level);
        corpse.snapTo(at.x, at.y, at.z, Direction.fromYRot(facing).toYRot(), 0.0F);
        corpse.remember(fallen);
        level.addFreshEntity(corpse);
        return corpse;
    }

    private void remember(FallenSettler fallen) {
        this.fallen = fallen;
        entityData.set(SKIN, fallen.look().skin());
        for (int i = 0; i < ClothingRules.SLOTS.size(); i++) {
            entityData.set(accessor(ClothingRules.SLOTS.get(i)), fallen.look().worn(i));
        }
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(SKIN, 0);
        builder.define(HEAD, ItemStack.EMPTY);
        builder.define(CHEST, ItemStack.EMPTY);
        builder.define(LEGS, ItemStack.EMPTY);
        builder.define(FEET, ItemStack.EMPTY);
    }

    private static EntityDataAccessor<ItemStack> accessor(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> HEAD;
            case CHEST -> CHEST;
            case LEGS -> LEGS;
            case FEET -> FEET;
            default -> throw new IllegalArgumentException("A corpse shows no " + slot);
        };
    }

    /**
     * @return whom the corpse is of; empty on the client, which only gets what the body shows
     */
    public Optional<FallenSettler> fallen() {
        return Optional.ofNullable(fallen);
    }

    /**
     * @return the skin index of the settler (see {@link SettlerSkins})
     */
    public int skin() {
        return entityData.get(SKIN);
    }

    /**
     * @param slot one of the four armor slots
     * @return the piece the body shows there, empty for none
     */
    public ItemStack worn(EquipmentSlot slot) {
        return entityData.get(accessor(slot));
    }

    /** The hitbox follows the lying body, which is longer than it is wide, along the direction of the head. */
    @Override
    protected AABB makeBoundingBox(Vec3 position) {
        boolean alongX = getDirection().getAxis() == Direction.Axis.X;
        return AABB.ofSize(position.add(0.0, HEIGHT / 2.0, 0.0), alongX ? LENGTH : WIDTH, HEIGHT, alongX ? WIDTH : LENGTH);
    }

    /** No physics: no gravity, no fluids, no fire, no portals. */
    @Override
    public void tick() {
    }

    @Override
    public void move(MoverType type, Vec3 delta) {
    }

    @Override
    public void push(double x, double y, double z) {
    }

    @Override
    public PushReaction getPistonPushReaction() {
        return PushReaction.IGNORE_ENTITY;
    }

    @Override
    public boolean isPushedByFluid() {
        return false;
    }

    @Override
    public boolean canUsePortal(boolean ignorePassenger) {
        return false;
    }

    @Override
    public boolean ignoreExplosion(Explosion explosion) {
        return true;
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float damage) {
        return false;
    }

    @Override
    public boolean isAttackable() {
        return false;
    }

    /** A player can aim at it. */
    @Override
    public boolean isPickable() {
        return !isRemoved();
    }

    /** Arrows fly past instead of bouncing off it. */
    @Override
    public boolean canBeHitByProjectile() {
        return false;
    }

    @Override
    public boolean isIgnoringBlockTriggers() {
        return true;
    }

    /** A right click with an item of {@link SettlerRevival#REVIVAL_ITEMS} brings the settler back; anything else does nothing. */
    @Override
    public InteractionResult interact(Player player, InteractionHand hand, Vec3 location) {
        ItemStack held = player.getItemInHand(hand);
        if (!SettlerRevival.isRevivalItem(held)) {
            return InteractionResult.PASS;
        }
        if (level() instanceof ServerLevel server && !isRemoved()) {
            fallen().ifPresent(dead -> SettlerRevival.revive(server, this, dead, player, held));
        }
        return InteractionResult.SUCCESS;
    }

    /** {@code /kill}: the corpse goes for good and its gear drops, so an operator can clean up. */
    @Override
    public void kill(ServerLevel level) {
        FallenSettler dead = fallen().orElseThrow(
                () -> new IllegalStateException("The corpse " + getUUID() + " at " + position() + " has no settler data"));
        Containers.dropContents(level, this, new SimpleContainer(dead.gear(level).toArray(ItemStack[]::new)));
        super.kill(level);
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        // A client's copy has nothing to save, but the debug copy of an entity (F3 + I) asks it to.
        fallen().ifPresent(dead -> output.store(SAVE_KEY, FallenSettler.CODEC, dead));
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        input.read(SAVE_KEY, FallenSettler.CODEC).ifPresentOrElse(this::remember, () -> {
            LOGGER.error("Removing a corpse without readable settler data at {}", position());
            discard();
        });
    }
}
