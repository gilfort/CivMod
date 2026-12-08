package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.api.GuardProfile;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThreatRules;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;

/**
 * What a Specialization of the Guard can set (vault {@code Jobs/Guard.md}, spec #425). Every Job of the Guard category runs the
 * same loop; a Job whose profile is one of these changes the points below, every other one behaves as the Guard
 * ({@link #GUARD}). Internal like {@link SecondaryToolProfile}: the public {@link GuardProfile} has no hook yet.
 */
interface GuardSpecializationProfile extends GuardProfile {

    /** The walking factor that changes nothing. */
    double NEUTRAL_WALKING_FACTOR = 1.0;

    /** The values of the Guard itself, and of every Guard Job whose profile sets nothing. */
    GuardSpecializationProfile GUARD = new GuardSpecializationProfile() {
    };

    /**
     * @param job a Job of the Guard category
     * @return what it sets, {@link #GUARD} if it sets nothing
     */
    static GuardSpecializationProfile of(Job job) {
        return job.profile(GuardSpecializationProfile.class).orElse(GUARD);
    }

    /**
     * @param job a settler's Job of the Guard category
     * @return what it sets, {@link #GUARD} if it sets nothing
     */
    static GuardSpecializationProfile of(SettlerJob job) {
        return of(job.jobType());
    }

    /**
     * What a Guard fights with at one moment.
     *
     * @param weapon the stack on its belt that strikes and wears
     * @param attack how it attacks with it
     */
    record Armament(ItemStack weapon, GuardAttack attack) {
    }

    /**
     * @return its weapon: which items count, the bubble icon, what a skill allows and requires and which one of the belt it
     *         takes. The tool supply (fetching, ordering) and the Tools need work on it as given.
     */
    default ToolKind weapon() {
        return GuardWeapons.KIND;
    }

    /**
     * @param job the Job asked for, so that the attack can take numbers from its job file
     * @return how it attacks the enemies it fights; it also says how far the Guard still hits back
     */
    default GuardAttack attack(Job job) {
        return GuardAttack.MELEE;
    }

    /**
     * What it fights with now. The fight asks before it looks for an enemy, with none, and again for the enemy it has at every
     * check and before every attack, so the answer may change with what the settler carries and with how near the enemy is.
     *
     * @param shell the settler's shell
     * @param job   its Job
     * @param enemy the enemy of the fight, empty before one is picked
     * @return the weapon and the attack, empty if it can fight no one now
     */
    default Optional<Armament> armament(SettlerWork shell, SettlerJob job, Optional<Mob> enemy) {
        return shell.tool(job, weapon()).map(weapon -> new Armament(weapon, attack(job.jobType())));
    }

    /**
     * @return what it holds in the offhand slot besides its weapon and how it is supplied, empty for nothing
     *         ({@link GuardOffhand})
     */
    default Optional<OffhandGear> offhandGear() {
        return Optional.empty();
    }

    /**
     * @return the factor on its walking speed, on every movement, for as long as a settler holds the Job
     *         ({@link GuardStride})
     */
    default double walkingFactor() {
        return NEUTRAL_WALKING_FACTOR;
    }

    /**
     * @param skill the effective skill level in the Job
     * @return the chance, 0 to 1, that it blocks a hit from the front with the shield in its offhand ({@link ShieldBlock})
     */
    default double blockChance(int skill) {
        return 0.0;
    }

    /**
     * @return whether it draws the enemies that go for a civilian near it onto itself ({@link KnightProtection})
     */
    default boolean protectsCivilians() {
        return false;
    }

    /**
     * @return the share of its maximum health, in percent, below which it breaks off and retreats
     */
    default int retreatBelowPercent() {
        return ThreatRules.GUARD_RETREAT_BELOW_PERCENT;
    }
}
