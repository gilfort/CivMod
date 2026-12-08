package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;

import net.minecraft.SharedConstants;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;

/**
 * The attack of the Archer with a bow (vault {@code Jobs/Archer.md}): it shoots what it sees within its range from where it
 * stands, without a path search. A shot takes one arrow out of the offhand slot, does {@value #DAMAGE} damage plus the bonus of
 * the level and comes every {@value #SHOT_TICKS} ticks, 1 % faster per level ({@link GuardCombat}). The arrow is one of
 * {@link ArcherArrows}, with the enchantments of the bow acting as in vanilla.
 *
 * @param rangeBlocks how far it looks and shoots, from the job file
 */
record BowAttack(double rangeBlocks) implements GuardAttack {

    private static final double DAMAGE = 6.0;
    private static final int SHOT_TICKS = 2 * SharedConstants.TICKS_PER_SECOND;
    /** The time of a full draw in vanilla: the Archer holds the bow drawn this long before a shot. */
    private static final int DRAW_TICKS = SharedConstants.TICKS_PER_SECOND;
    /** The speed of a fully drawn vanilla arrow, in blocks per tick. */
    private static final float ARROW_SPEED = 3.0F;
    /** The share of its speed an arrow loses to the air each tick, and what gravity takes off its climb, as in vanilla. */
    private static final double DRAG = 0.01;
    private static final double GRAVITY = 0.05;
    /** A turn limit that lets the Archer face its target at once, in degrees. */
    private static final float ANY_TURN_DEGREES = 360.0F;

    @Override
    public double sightBlocks() {
        return rangeBlocks;
    }

    @Override
    public boolean canGetAt(Settler guard, Mob mob) {
        return true;
    }

    @Override
    public boolean inReach(Settler guard, Mob mob) {
        return guard.distanceToSqr(mob) <= rangeBlocks * rangeBlocks;
    }

    @Override
    public boolean chases() {
        return false;
    }

    @Override
    public int readyTicks() {
        return DRAW_TICKS;
    }

    @Override
    public int strike(ServerLevel level, Settler guard, Mob mob, ItemStack weapon, int skill) {
        ItemStack ammo = guard.getInventory().getItem(Settler.OFFHAND);
        AbstractArrow arrow = ArcherArrows.of(level, guard, ammo, weapon, GuardCombat.damage(DAMAGE, skill));
        guard.lookAt(mob, ANY_TURN_DEGREES, ANY_TURN_DEGREES);
        Projectile.spawnProjectile(arrow, level, ammo, shot -> aim(shot, mob));
        ammo.shrink(1);
        guard.getInventory().setChanged();
        level.playSound(null, guard.blockPosition(), SoundEvents.ARROW_SHOOT, SoundSource.NEUTRAL, 1.0F, 1.0F);
        return GuardCombat.shotInterval(SHOT_TICKS, skill);
    }

    /** Sends the arrow along the line the Archer sees, to the mob's eyes, higher by what the arrow drops on the way. */
    private static void aim(AbstractArrow arrow, Mob mob) {
        double x = mob.getX() - arrow.getX();
        double z = mob.getZ() - arrow.getZ();
        double y = mob.getEyeY() - arrow.getY() + drop(Math.hypot(x, z));
        arrow.shoot(x, y, z, ARROW_SPEED, 0.0F);
    }

    /**
     * @param blocks the distance on the ground
     * @return how far an arrow has fallen after flying that far
     */
    private static double drop(double blocks) {
        // The sum of the speed an arrow has kept over its ticks in the air, and the ticks that takes.
        double kept = blocks / ARROW_SPEED;
        double ticks = Math.log1p(-kept * DRAG) / Math.log1p(-DRAG);
        return GRAVITY / DRAG * (ticks - kept);
    }
}
