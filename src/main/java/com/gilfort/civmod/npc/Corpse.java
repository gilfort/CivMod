package com.gilfort.civmod.npc;

import java.util.Optional;

import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.mojang.logging.LogUtils;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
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
 * Nothing harms or moves it. A right click with a revival item brings the settler back ({@link SettlerRevival}); {@code /kill}
 * removes it and drops the gear. Left alone, it ends the same way when its window is over ({@link CorpseWindow}), with a line in
 * chat for the players who heard of the death.
 * <p>
 * The entity sits at the middle of the lying body; {@link #getDirection()} is where the head points.
 * <p>
 * A player who aims at it reads "name (N days left)": the custom name carries that line, vanilla syncs it, and the renderer
 * shows a custom name for the entity under the crosshair. Only the server writes it, and only when N changes.
 */
public final class Corpse extends Entity {

    /** How many blocks one pixel of the settler model covers: 16 px a block, drawn at the model's scale of 0.9375. */
    public static final float BLOCKS_PER_MODEL_PIXEL = 0.9375F / 16.0F;
    /** The length of the lying body, head to feet: 34 px of the model. */
    public static final float LENGTH = 34.0F * BLOCKS_PER_MODEL_PIXEL;
    /** The width of the lying body, arm to arm: 16 px of the model. */
    public static final float WIDTH = 16.0F * BLOCKS_PER_MODEL_PIXEL;
    /** The height of the hitbox: a little above the body, so the corpse is easy to aim at. */
    public static final float HEIGHT = 0.4F;

    /**
     * How often a corpse looks at the day: every 5 seconds, each at its own tick of the cycle. The end of the window and the
     * fall of the days left are mornings, so a delay of this size is not noticed.
     */
    public static final int EXPIRY_CHECK_TICKS = 100;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String SAVE_KEY = "fallen";
    private static final String NAME_KEY = "civmod.corpse.name_days_left";
    private static final String NAME_LAST_DAY_KEY = "civmod.corpse.name_last_day";

    private static final EntityDataAccessor<String> SKIN = SynchedEntityData.defineId(Corpse.class, EntityDataSerializers.STRING);
    private static final EntityDataAccessor<ItemStack> HEAD = SynchedEntityData.defineId(Corpse.class, EntityDataSerializers.ITEM_STACK);
    private static final EntityDataAccessor<ItemStack> CHEST = SynchedEntityData.defineId(Corpse.class, EntityDataSerializers.ITEM_STACK);
    private static final EntityDataAccessor<ItemStack> LEGS = SynchedEntityData.defineId(Corpse.class, EntityDataSerializers.ITEM_STACK);
    private static final EntityDataAccessor<ItemStack> FEET = SynchedEntityData.defineId(Corpse.class, EntityDataSerializers.ITEM_STACK);

    /** Server: whom the corpse is of; a client's copy has none. */
    private @Nullable FallenSettler fallen;
    /** Server: the reload of the skin pool the shown skin was looked up in. */
    private int skinPoolVersion;
    /** Server: the days left the custom name says now; -1 until the name is written, so a loaded corpse always writes it. */
    private int shownDaysLeft = -1;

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
        corpse.showDaysLeftToday(level, fallen);
        level.addFreshEntity(corpse);
        return corpse;
    }

    private void remember(FallenSettler fallen) {
        this.fallen = fallen;
        showSkin(fallen);
        for (int i = 0; i < ClothingRules.SLOTS.size(); i++) {
            entityData.set(accessor(ClothingRules.SLOTS.get(i)), fallen.look().worn(i));
        }
    }

    /** The corpse keeps the settler's skin id and shows the base skin while no pack defines it. */
    private void showSkin(FallenSettler fallen) {
        skinPoolVersion = SettlerSkins.version();
        entityData.set(SKIN, SettlerSkins.shown(fallen.look().skin()).toString());
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        builder.define(SKIN, SettlerSkins.BASE.toString());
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
     * @return the id of the skin the body is drawn with (see {@link SettlerSkins})
     */
    public Identifier skin() {
        return Identifier.parse(entityData.get(SKIN));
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

    /** The settlement's record of the dead gets the corpse, if it has not got it already (see {@link DeadRecords}). */
    @Override
    public void onAddedToLevel() {
        super.onAddedToLevel();
        if (level() instanceof ServerLevel server) {
            fallen().ifPresent(dead -> DeadRecords.ensure(server, dead, blockPosition()));
        }
    }

    /**
     * A corpse that is revived, expires or is removed leaves the record; one that only unloads with its chunk does not
     * ({@link RemovalReason#shouldDestroy()}).
     */
    @Override
    public void onRemoval(RemovalReason reason) {
        super.onRemoval(reason);
        if (reason.shouldDestroy() && level() instanceof ServerLevel server) {
            fallen().ifPresent(dead -> DeadRecords.corpseEnded(server, dead));
        }
    }

    /**
     * No physics: no gravity, no fluids, no fire, no portals. All it does is look at the day now and then: once the window
     * is over, the corpse is gone, and until then the days left in its name follow the day. A corpse in an unloaded chunk does
     * not tick, so it looks soon after the chunk loads.
     */
    @Override
    public void tick() {
        if (!level().isClientSide() && skinPoolVersion != SettlerSkins.version()) {
            fallen().ifPresent(this::showSkin);
        }
        if (level() instanceof ServerLevel server && (server.getGameTime() + getId()) % EXPIRY_CHECK_TICKS == 0) {
            fallen().ifPresent(dead -> {
                long endDay = endDay(dead);
                long today = DayClock.day(server);
                if (CorpseWindow.isOver(endDay, today)) {
                    expire(server, dead);
                } else {
                    showDaysLeft(server, dead, endDay, today);
                }
            });
        }
    }

    private static long endDay(FallenSettler dead) {
        return CorpseWindow.endDay(dead.deathDay(), CorpseRules.get().windowDays());
    }

    private void showDaysLeftToday(ServerLevel level, FallenSettler dead) {
        showDaysLeft(level, dead, endDay(dead), DayClock.day(level));
    }

    /**
     * Writes "name (N days left)" as the custom name, unless it already says N, so the name goes out to the players only
     * when the day changes. A corpse whose window is over gets no name: it ends at its next look, and "0 days left" would only
     * flash by.
     */
    private void showDaysLeft(ServerLevel level, FallenSettler dead, long endDay, long today) {
        if (CorpseWindow.isOver(endDay, today)) {
            return;
        }
        int daysLeft = CorpseWindow.daysLeft(endDay, today);
        if (daysLeft != shownDaysLeft) {
            shownDaysLeft = daysLeft;
            setCustomName(daysLeft == 1
                    ? Component.translatable(NAME_LAST_DAY_KEY, dead.name(level))
                    : Component.translatable(NAME_KEY, dead.name(level), daysLeft));
        }
    }

    /** Nobody fetched the corpse in time: it disappears for good and drops its gear. */
    private void expire(ServerLevel level, FallenSettler dead) {
        dead.dropGear(level, this);
        SettlerDeath.tell(level, this, dead.settlement(level),
                Component.translatable("civmod.settler.corpse_expired", dead.name(level)));
        discard();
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

    /**
     * A right click with an item of {@link SettlerRevival#REVIVAL_ITEMS} brings the settler back; anything else does nothing.
     * The window is checked here too, because the corpse only looks at the day every {@value #EXPIRY_CHECK_TICKS} ticks: a
     * click after its end ends the corpse instead of reviving it.
     */
    @Override
    public InteractionResult interact(Player player, InteractionHand hand, Vec3 location) {
        ItemStack held = player.getItemInHand(hand);
        if (!SettlerRevival.isRevivalItem(held)) {
            return InteractionResult.PASS;
        }
        if (level() instanceof ServerLevel server && !isRemoved()) {
            fallen().ifPresent(dead -> {
                if (CorpseWindow.isOver(endDay(dead), DayClock.day(server))) {
                    expire(server, dead);
                } else {
                    SettlerRevival.revive(server, this, dead, player, held);
                }
            });
        }
        return InteractionResult.SUCCESS;
    }

    /** {@code /kill}: the corpse goes for good and its gear drops, so an operator can clean up. */
    @Override
    public void kill(ServerLevel level) {
        FallenSettler dead = fallen().orElseThrow(
                () -> new IllegalStateException("The corpse " + getUUID() + " at " + position() + " has no settler data"));
        dead.dropGear(level, this);
        super.kill(level);
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        // A client's copy has nothing to save, but the debug copy of an entity (F3 + I) asks it to.
        fallen().ifPresent(dead -> output.store(SAVE_KEY, FallenSettler.CODEC, dead));
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        input.read(SAVE_KEY, FallenSettler.CODEC).ifPresentOrElse(dead -> {
            remember(dead);
            if (level() instanceof ServerLevel server) {
                showDaysLeftToday(server, dead);
            }
        }, () -> {
            LOGGER.error("Removing a corpse without readable settler data at {}", position());
            discard();
        });
    }
}
