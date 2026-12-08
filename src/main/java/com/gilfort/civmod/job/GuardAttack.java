package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;

/**
 * How a Guard Job attacks ({@link GuardSpecializationProfile#armament}). The fight ({@link GuardFight}) picks the enemy, moves as
 * the {@link GuardSpecializationProfile.Footwork} says, asks for line of sight before an attack and wears the weapon. The attack
 * only answers how far, whether, and what one attack does. An implementation keeps nothing about a settler or a fight.
 */
interface GuardAttack {

    /** The attack of the Guard: walk up and hit with the weapon in hand. */
    GuardAttack MELEE = new MeleeAttack(0.0);

    /**
     * @return how far around itself it looks for enemies, and from how far it still hits back, in blocks
     */
    double sightBlocks();

    /**
     * Asked only of a Guard that walks after its enemies, for one enemy per scan at most, so it may search a path.
     *
     * @param guard the Guard
     * @param mob   an enemy it sees
     * @return whether it can get at the enemy; one it cannot get at is left alone for a while
     */
    boolean canGetAt(Settler guard, Mob mob);

    /**
     * @param guard the Guard
     * @param mob   the enemy of the fight
     * @return whether it attacks from where it stands
     */
    boolean inReach(Settler guard, Mob mob);

    /**
     * @return the ticks before an attack in which the Guard holds its weapon in use, such as drawing a bow; the first attack of
     *         a fight waits that long
     */
    default int readyTicks() {
        return 0;
    }

    /**
     * Asked only of an attack with {@link #readyTicks}.
     *
     * @param held          what the Guard's main hand shows
     * @param ticksToAttack the ticks until the next attack
     * @return whether the Guard takes its weapon in use now
     */
    default boolean readies(ItemStack held, long ticksToAttack) {
        return ticksToAttack <= readyTicks();
    }

    /**
     * Called each tick the Guard holds its weapon in use, for an attack that is done with it before it strikes, such as loading a
     * crossbow.
     *
     * @param level the level
     * @param guard the Guard
     */
    default void whileInUse(ServerLevel level, Settler guard) {
    }

    /**
     * One attack on an enemy that is in reach and in sight.
     *
     * @param level  the level
     * @param guard  the Guard
     * @param mob    the enemy
     * @param weapon the weapon on its belt it fights with
     * @param skill  the level it works at in the Job
     * @return the ticks until the next attack
     */
    int strike(ServerLevel level, Settler guard, Mob mob, ItemStack weapon, int skill);
}
