package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.phys.Vec3;

/**
 * The attack of the Archer (vault {@code Jobs/Archer.md}): it shoots what it sees within its range from where it stands,
 * without a path search. A shot takes one arrow out of the offhand slot and does the damage of its weapon
 * ({@link ArcherWeapons.Launcher}) plus the bonus of the level, as often as the weapon allows, 1 % faster per level
 * ({@link GuardCombat}). Its arrows are {@link ArcherArrows}, and the enchantments of the weapon act as in vanilla: what a shot
 * takes from the stock (Infinity), how many arrows it sends and how far apart (Multishot), and what the arrows carry.
 */
interface ShootingAttack extends GuardAttack {

    /** The share of its speed an arrow loses to the air each tick, and what gravity takes off its climb, as in vanilla. */
    double ARROW_DRAG = 0.01;
    double ARROW_GRAVITY = 0.05;
    /** A turn limit that lets the Archer face its target at once, in degrees. */
    float ANY_TURN_DEGREES = 360.0F;

    /** @return how far it looks and shoots, from the job file */
    double rangeBlocks();

    /** @return the kind of weapon it shoots */
    ArcherWeapons.Launcher launcher();

    @Override
    default double sightBlocks() {
        return rangeBlocks();
    }

    @Override
    default boolean canGetAt(Settler guard, Mob mob) {
        return true;
    }

    @Override
    default boolean inReach(Settler guard, Mob mob) {
        return guard.distanceToSqr(mob) <= rangeBlocks() * rangeBlocks();
    }

    @Override
    default int strike(ServerLevel level, Settler guard, Mob mob, ItemStack weapon, int skill) {
        ArcherWeapons.Launcher launcher = launcher();
        ItemStack ammo = guard.getInventory().getItem(Settler.OFFHAND);
        double damage = GuardCombat.damage(launcher.damage(), skill);
        int arrows = EnchantmentHelper.processProjectileCount(level, weapon, guard, 1);
        float spread = EnchantmentHelper.processProjectileSpread(level, weapon, guard, 0.0F);
        guard.lookAt(mob, ANY_TURN_DEGREES, ANY_TURN_DEGREES);
        for (int i = 0; i < arrows; i++) {
            float aside = aside(i, arrows, spread);
            AbstractArrow arrow = ArcherArrows.of(level, guard, ammo, weapon, damage);
            Projectile.spawnProjectile(arrow, level, ammo, shot -> aim(shot, mob, aside));
        }
        ammo.shrink(ArcherArrows.usedUp(level, guard, weapon, ammo));
        guard.getInventory().setChanged();
        // Vanilla wears the weapon once an arrow; the fight does the first.
        SettlerTools.wear(level, guard, GuardDuty.guardJob(guard).orElse(null), weapon, arrows - 1);
        level.playSound(null, guard.blockPosition(), launcher.shotSound(), SoundSource.NEUTRAL, 1.0F, 1.0F);
        return Math.max(GuardCombat.MIN_HIT_INTERVAL_TICKS, GuardCombat.shotInterval(launcher.shotTicks(weapon), skill));
    }

    /**
     * Where the arrows of one shot go: the first straight, the others by turns to either side, as vanilla spreads them.
     *
     * @return the degrees the arrow turns away from the target
     */
    private static float aside(int index, int arrows, float spread) {
        if (arrows == 1) {
            return 0.0F;
        }
        float step = 2.0F * spread / (arrows - 1);
        float offset = (arrows - 1) % 2 * step / 2.0F;
        return offset + (index % 2 == 0 ? 1 : -1) * ((index + 1) / 2) * step;
    }

    /**
     * Sends the arrow along the line the Archer sees, to the mob's eyes, higher by what the arrow drops on the way, and turned
     * aside by some degrees.
     */
    private void aim(AbstractArrow arrow, Mob mob, float aside) {
        float speed = launcher().arrowSpeed();
        double x = mob.getX() - arrow.getX();
        double z = mob.getZ() - arrow.getZ();
        double y = mob.getEyeY() - arrow.getY() + drop(Math.hypot(x, z), speed);
        Vec3 direction = new Vec3(x, y, z).yRot(aside * Mth.DEG_TO_RAD);
        arrow.shoot(direction.x, direction.y, direction.z, speed, 0.0F);
    }

    /**
     * @param blocks the distance on the ground
     * @param speed  the speed the arrow starts with
     * @return how far an arrow has fallen after flying that far
     */
    private static double drop(double blocks, float speed) {
        // The sum of the speed an arrow has kept over its ticks in the air, and the ticks that takes.
        double kept = blocks / speed;
        double ticks = Math.log1p(-kept * ARROW_DRAG) / Math.log1p(-ARROW_DRAG);
        return ARROW_GRAVITY / ARROW_DRAG * (ticks - kept);
    }
}
