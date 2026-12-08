package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/**
 * The attack of the Guard (vault {@code Jobs/Guard.md}, "Scan and chase", "Damage"): it takes an enemy a path leads to, walks
 * up to it and hits it with the swing and the sound of vanilla, for the damage of the weapon plus the bonus of the level, as
 * often as the weapon's attack speed says ({@link GuardCombat}). The enchantments of the weapon act through the vanilla
 * helpers, in the order of a vanilla mob's hit. A mob never sweeps, so Sweeping Edge does nothing.
 *
 * @param reachBlocks an enemy this near is in reach, besides one within the melee range of vanilla; 0 for that range alone
 */
public record MeleeAttack(double reachBlocks) implements GuardAttack {

    /** How far around itself a Guard looks for enemies, in blocks. */
    public static final double SIGHT_BLOCKS = 16.0;
    /** A turn limit that lets the Guard face its target at once, in degrees. */
    private static final float ANY_TURN_DEGREES = 360.0F;

    @Override
    public double sightBlocks() {
        return SIGHT_BLOCKS;
    }

    @Override
    public boolean canGetAt(Settler guard, Mob mob) {
        Path path = guard.getNavigation().createPath(mob, 0);
        return path != null && path.canReach();
    }

    @Override
    public boolean inReach(Settler guard, Mob mob) {
        return guard.isWithinMeleeAttackRange(mob) || guard.distanceToSqr(mob) <= reachBlocks * reachBlocks;
    }

    @Override
    public int strike(ServerLevel level, Settler guard, Mob mob, ItemStack weapon, int skill) {
        DamageSource source = level.damageSources().mobAttack(guard);
        float enchanted = EnchantmentHelper.modifyDamage(level, weapon, mob, source, (float) GuardCombat.weaponDamage(weapon));
        float damage = (float) GuardCombat.damage(enchanted, skill);
        int interval = GuardCombat.hitInterval(GuardCombat.weaponSpeed(weapon));
        // The extra push of Knockback goes the way the body faces.
        guard.lookAt(mob, ANY_TURN_DEGREES, ANY_TURN_DEGREES);
        guard.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
        level.playSound(null, mob.blockPosition(), SoundEvents.PLAYER_ATTACK_STRONG, SoundSource.NEUTRAL, 1.0F, 1.0F);
        Vec3 movement = mob.getDeltaMovement();
        if (mob.hurtServer(level, source, damage)) {
            // Settlers have no knockback of their own; half of what the enchantments add, as in vanilla.
            float knockback = EnchantmentHelper.modifyKnockback(level, weapon, mob, source, 0.0F) / 2.0F;
            guard.causeExtraKnockback(mob, knockback, movement, source, damage, true);
            // Fire Aspect and the like, with the belt weapon as their item, so wear they cause lands on it.
            EnchantmentHelper.doPostAttackEffectsWithItemSource(level, mob, source, weapon);
        }
        return interval;
    }
}
