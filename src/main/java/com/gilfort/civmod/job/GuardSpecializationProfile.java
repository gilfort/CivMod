package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.api.GuardProfile;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThreatRules;
import com.gilfort.civmod.settlement.GuardMode;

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

    /** How a Guard moves in a fight. */
    enum Footwork {
        /** It walks after an enemy out of reach. */
        ADVANCE,
        /** It stays where it is and lets go of an enemy it cannot attack from there. */
        STAND,
        /** Like {@link #STAND}, and it steps back from an enemy that comes close ({@link GuardBackOff}). */
        KEEP_AWAY;

        /** @return whether it walks after an enemy out of reach; if not, it fights only what it reaches from where it is */
        boolean walksAfter() {
            return this == ADVANCE;
        }

        /** @return whether it steps back from an enemy that comes close */
        boolean stepsBack() {
            return this == KEEP_AWAY;
        }
    }

    /**
     * What a Guard fights with at one moment.
     *
     * @param weapon   the stack on its belt that strikes and wears
     * @param attack   how it attacks with it
     * @param footwork how it moves meanwhile
     */
    record Armament(ItemStack weapon, GuardAttack attack, Footwork footwork) {
    }

    /**
     * @return its weapon: which items count, the bubble icon, what a skill allows and requires and which one of the belt it
     *         takes. The tool supply (fetching, ordering) and the Tools need work on it as given.
     */
    default ToolKind weapon() {
        return GuardWeapons.KIND;
    }

    /**
     * @return how it attacks with {@link #weapon}, as the default {@link #armament} has it
     */
    default GuardAttack attack() {
        return GuardAttack.MELEE;
    }

    /**
     * @param job the Job asked for, whose job file may set the number
     * @return how far the Job sees its enemies, in blocks, which is also from how far a Guard that only hits back still does
     */
    default double sightBlocks(Job job) {
        return attack().sightBlocks();
    }

    /**
     * What it fights with now. The fight asks when a scan finds enemies around, before it has picked one, and again for the
     * enemy it has at every check and before every attack, so the answer may change with what the settler carries and with how
     * near the enemy is.
     *
     * @param shell the settler's shell
     * @param job   its Job
     * @param mode  the mode of its Guard Post when the fight began
     * @param enemy the enemy of the fight, empty before one is picked
     * @return the weapon, the attack and the footwork, empty if it can fight no one now
     */
    default Optional<Armament> armament(SettlerWork shell, SettlerJob job, GuardMode mode, Optional<Mob> enemy) {
        return shell.tool(job, weapon()).map(weapon -> new Armament(weapon, attack(), Footwork.ADVANCE));
    }

    /**
     * @return a second weapon it carries beside {@link #weapon}, empty for none. It takes one from its collect inventory and
     *         never orders one ({@link GuardSidearm}); the Tools need leaves it out.
     */
    default Optional<ToolKind> sidearm() {
        return Optional.empty();
    }

    /**
     * @param mode the mode of its Guard Post
     * @return whether it stays on its guard point then, so that a help call does not move it ({@link GuardRetreat#answer})
     */
    default boolean holdsPoint(GuardMode mode) {
        return false;
    }

    /**
     * @return what it holds in the offhand slot besides its weapon and how it is supplied, empty for nothing
     *         ({@link GuardOffhand})
     */
    default Optional<OffhandGear> offhandGear() {
        return Optional.empty();
    }

    /**
     * @param shell the settler's shell
     * @param job   its Job
     * @return {@link #offhandGear} as this settler is supplied with it now: what it carries can change when a supply is due
     */
    default Optional<OffhandGear> offhandSupply(SettlerWork shell, SettlerJob job) {
        return offhandGear();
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
