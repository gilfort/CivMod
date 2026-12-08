package com.gilfort.civmod.job;

import net.minecraft.SharedConstants;

/**
 * The attack of the Archer with a bow ({@link ShootingAttack}): it draws the bow before each shot.
 *
 * @param rangeBlocks how far it looks and shoots, from the job file
 */
record BowAttack(double rangeBlocks) implements ShootingAttack {

    /** The time of a full draw in vanilla: the Archer holds the bow drawn this long before a shot. */
    private static final int DRAW_TICKS = SharedConstants.TICKS_PER_SECOND;

    @Override
    public ArcherWeapons.Launcher launcher() {
        return ArcherWeapons.Launcher.BOW;
    }

    @Override
    public int readyTicks() {
        return DRAW_TICKS;
    }
}
