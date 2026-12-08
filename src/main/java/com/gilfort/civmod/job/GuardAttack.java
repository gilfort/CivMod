package com.gilfort.civmod.job;

import com.gilfort.civmod.npc.Settler;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;

/**
 * How a Guard Job attacks ({@link GuardSpecializationProfile#attack}). The fight ({@link GuardFight}) picks the enemy, walks
 * towards it while it is out of reach if the attack {@link #chases}, asks for line of sight before an attack and wears the
 * weapon. The attack only answers how far, whether, and what one attack does. An implementation keeps nothing about a settler or
 * a fight.
 */
interface GuardAttack {

    /** The attack of the Guard: walk up and hit with the weapon in hand. */
    GuardAttack MELEE = new MeleeAttack();

    /**
     * @return how far around itself it looks for enemies, and from how far it still hits back, in blocks
     */
    double sightBlocks();

    /**
     * Asked for one enemy per scan at most, so it may search a path.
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
     * @return whether the Guard walks after an enemy out of reach; if not, it lets go of one that is out of reach or sight
     */
    default boolean chases() {
        return true;
    }

    /**
     * @return the ticks before an attack in which the Guard holds its weapon in use, such as drawing a bow; the first attack of
     *         a fight waits that long
     */
    default int readyTicks() {
        return 0;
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
