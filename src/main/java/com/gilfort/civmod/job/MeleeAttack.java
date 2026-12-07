package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.pathfinder.Path;

/**
 * The attack of the Guard (vault {@code Jobs/Guard.md}, "Scan and chase", "Damage"): it takes an enemy a path leads to, walks
 * up to it and hits it with the swing and the sound of vanilla, for the damage of the weapon plus the bonus of the level, as
 * often as the weapon's attack speed says ({@link GuardCombat}).
 */
final class MeleeAttack implements GuardAttack {

    /** How far around itself a Guard looks for enemies, in blocks. */
    private static final double SIGHT_BLOCKS = 16.0;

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
        return guard.isWithinMeleeAttackRange(mob);
    }

    @Override
    public int strike(ServerLevel level, Settler guard, Mob mob, ItemStack weapon, int skill) {
        double damage = GuardCombat.damage(GuardCombat.weaponDamage(weapon), skill);
        int interval = GuardCombat.hitInterval(GuardCombat.weaponSpeed(weapon));
        guard.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, false);
        level.playSound(null, mob.blockPosition(), SoundEvents.PLAYER_ATTACK_STRONG, SoundSource.NEUTRAL, 1.0F, 1.0F);
        mob.hurtServer(level, level.damageSources().mobAttack(guard), (float) damage);
        return interval;
    }
}
