package com.gilfort.civmod.job;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.SpectralArrow;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SpectralArrowItem;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;

/**
 * The arrows of an Archer (vault {@code Jobs/Archer.md}). They fly through settlers, visitors, players and tamed animals, do the
 * damage of the shot at any distance and cannot be picked up. A stuck one vanishes after a minute as every vanilla arrow does.
 * They keep the vanilla entity types, so a client sees ordinary arrows.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
final class ArcherArrows {

    private ArcherArrows() {
    }

    /**
     * @param level  the level
     * @param archer who shoots
     * @param ammo   the stack the arrow is taken from; a spectral arrow stays one, any other keeps its potion
     * @param weapon the bow or crossbow, for its enchantments
     * @param damage what the arrow does on a hit, before the enchantments of the weapon
     * @return an arrow at the Archer's eyes, not yet shot
     */
    static AbstractArrow of(ServerLevel level, Settler archer, ItemStack ammo, ItemStack weapon, double damage) {
        ItemStack one = ammo.copyWithCount(1);
        AbstractArrow arrow = ammo.getItem() instanceof SpectralArrowItem ? new Spectral(level, archer, one, weapon, damage)
                : new Plain(level, archer, one, weapon, damage);
        arrow.pickup = AbstractArrow.Pickup.DISALLOWED;
        if (ArcherWeapons.Launcher.of(weapon) == ArcherWeapons.Launcher.CROSSBOW) {
            arrow.setSoundEvent(SoundEvents.CROSSBOW_HIT);
        }
        return arrow;
    }

    /**
     * @param level  the level
     * @param archer who shoots
     * @param weapon the bow or crossbow
     * @param ammo   the stack in the offhand slot
     * @return how many arrows a shot takes out of the stack, as in vanilla: none of the plain ones with Infinity
     */
    static int usedUp(ServerLevel level, Settler archer, ItemStack weapon, ItemStack ammo) {
        if (ammo.getItem() instanceof ArrowItem arrow && arrow.isInfinite(ammo, weapon, archer)) {
            return 0;
        }
        return EnchantmentHelper.processAmmoUse(level, weapon, ammo, 1);
    }

    private static boolean passes(Entity entity) {
        return entity instanceof Settler || entity instanceof Player
                || entity instanceof OwnableEntity pet && pet.getOwnerReference() != null;
    }

    /** Vanilla does speed times base damage, rounded up; the arrow slows down on the way, so the base is set at the hit. */
    private static double baseDamage(double damage, AbstractArrow arrow) {
        return (damage - 0.5) / arrow.getDeltaMovement().length();
    }

    /**
     * A client flies an ordinary arrow, which would bounce off a friend that the server's arrow passes: it is put past the friend
     * instead.
     */
    @SubscribeEvent
    static void onImpact(ProjectileImpactEvent event) {
        if (event.getProjectile() instanceof AbstractArrow arrow && arrow.level().isClientSide() && arrow.getOwner() instanceof Settler
                && event.getRayTraceResult() instanceof EntityHitResult hit && passes(hit.getEntity())) {
            event.setCanceled(true);
            arrow.setPos(arrow.position().add(arrow.getDeltaMovement()));
        }
    }

    private static final class Plain extends Arrow {
        private final double damage;

        private Plain(ServerLevel level, Settler archer, ItemStack arrow, ItemStack bow, double damage) {
            super(level, archer, arrow, bow);
            this.damage = damage;
        }

        @Override
        protected boolean canHitEntity(Entity entity) {
            return !passes(entity) && super.canHitEntity(entity);
        }

        @Override
        protected void onHitEntity(EntityHitResult hit) {
            setBaseDamage(baseDamage(damage, this));
            super.onHitEntity(hit);
        }
    }

    private static final class Spectral extends SpectralArrow {
        private final double damage;

        private Spectral(ServerLevel level, Settler archer, ItemStack arrow, ItemStack bow, double damage) {
            super(level, archer, arrow, bow);
            this.damage = damage;
        }

        @Override
        protected boolean canHitEntity(Entity entity) {
            return !passes(entity) && super.canHitEntity(entity);
        }

        @Override
        protected void onHitEntity(EntityHitResult hit) {
            setBaseDamage(baseDamage(damage, this));
            super.onHitEntity(hit);
        }
    }
}
