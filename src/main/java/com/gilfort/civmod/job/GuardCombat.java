package com.gilfort.civmod.job;

import java.util.function.Predicate;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.ConditionalEffect;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.effects.EnchantmentValueEffect;

/**
 * The numbers of a Guard's fight (vault {@code Jobs/Guard.md}, "Damage", "EXP"): what a hit does, how often the Guard hits and
 * what a kill is worth. Pure rules; the fight ({@link GuardFight}) applies them.
 */
public final class GuardCombat {

    /** A Guard gains one point of damage for every this many levels of its Job skill. */
    public static final int LEVELS_PER_DAMAGE_POINT = 25;
    /** The attack damage of a bare hand: what the vanilla attribute modifiers of a weapon are added to. */
    static final double BARE_HAND_DAMAGE = 1.0;
    /** The attack speed of a bare hand (hits per second): what the vanilla attribute modifiers of a weapon are added to. */
    static final double BARE_HAND_SPEED = 4.0;
    /** The shortest time between two hits, whatever the weapon says (ticks). */
    public static final int MIN_HIT_INTERVAL_TICKS = 5;
    /** The longest time between two hits, whatever the weapon says (ticks). */
    public static final int MAX_HIT_INTERVAL_TICKS = 60;
    /** The share of a mob's max health that one point of the JobBlock level of a kill is worth in EXP (the ledger: half). */
    public static final double DEFAULT_KILL_EXP_PER_HEALTH = 0.5;

    private static final RandomSource RATING_RANDOM = RandomSource.createThreadLocalInstance(0L);

    private GuardCombat() {
    }

    /**
     * @param weapon a weapon
     * @return the damage the weapon does in vanilla: the bare hand plus the attack damage of its attribute modifiers, without
     *         enchantments
     */
    public static double weaponDamage(ItemStack weapon) {
        return modifiers(weapon).compute(Attributes.ATTACK_DAMAGE, BARE_HAND_DAMAGE, EquipmentSlot.MAINHAND);
    }

    /**
     * @param weapon a weapon
     * @return how often the weapon hits in vanilla, in hits per second
     */
    public static double weaponSpeed(ItemStack weapon) {
        return modifiers(weapon).compute(Attributes.ATTACK_SPEED, BARE_HAND_SPEED, EquipmentSlot.MAINHAND);
    }

    /**
     * @param weapon a weapon
     * @return how good the weapon is against a mob that stands still: its damage against any target times its attack speed (an
     *         iron sword 6 x 1.6 = 9.6 beats a stone axe 9 x 0.8 = 7.2). The Guard picks its weapon by it.
     */
    public static double weaponRating(ItemStack weapon) {
        return damageAgainstAnyTarget(weapon) * weaponSpeed(weapon);
    }

    /**
     * The weapon's damage with the damage effects of its enchantments that have no condition (Sharpness). One with a condition
     * on the target (Smite, Bane of Arthropods) acts in the hit only: the pick does not know the next target.
     */
    private static double damageAgainstAnyTarget(ItemStack weapon) {
        return enchantedDamage(weapon, (float) weaponDamage(weapon), effect -> effect.requirements().isEmpty());
    }

    /**
     * Vanilla's value effects ask for a random source. The ratings of weapons share one and run on the server thread only.
     *
     * @return it, with the same seed every time, so a rating is the same from one look to the next
     */
    static RandomSource ratingRandom() {
        RATING_RANDOM.setSeed(0L);
        return RATING_RANDOM;
    }

    /**
     * @param weapon a weapon
     * @param damage what it does without enchantments
     * @param counts which damage effects of its enchantments to apply, judged without a target
     * @return the damage with those effects
     */
    static float enchantedDamage(ItemStack weapon, float damage, Predicate<ConditionalEffect<EnchantmentValueEffect>> counts) {
        float[] enchanted = {damage};
        RandomSource random = ratingRandom();
        EnchantmentHelper.runIterationOnItem(weapon, (enchantment, level) -> enchantment.value()
                .getEffects(EnchantmentEffectComponents.DAMAGE).stream()
                .filter(counts)
                .forEach(effect -> enchanted[0] = effect.effect().process(level, random, enchanted[0])));
        return enchanted[0];
    }

    private static ItemAttributeModifiers modifiers(ItemStack weapon) {
        return weapon.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
    }

    /**
     * @param weaponDamage the vanilla damage of the weapon
     * @param skill        the Guard's level in its Job
     * @return the damage of a hit: the weapon's damage plus one point for every {@value #LEVELS_PER_DAMAGE_POINT} levels
     */
    public static double damage(double weaponDamage, int skill) {
        return weaponDamage + Math.max(0, skill) / LEVELS_PER_DAMAGE_POINT;
    }

    /**
     * @param health a mob's health
     * @param damage the damage of a hit
     * @return how many hits it takes to kill the mob
     */
    public static int hitsToKill(double health, double damage) {
        return damage <= 0.0 ? Integer.MAX_VALUE : (int) Math.ceil(health / damage);
    }

    /**
     * @param weaponSpeed the weapon's hits per second
     * @return the ticks between two hits: the vanilla cooldown of the weapon, within sane bounds
     */
    public static int hitInterval(double weaponSpeed) {
        if (weaponSpeed <= 0.0) {
            return MAX_HIT_INTERVAL_TICKS;
        }
        return (int) Math.clamp(Math.round(SharedConstants.TICKS_PER_SECOND / weaponSpeed), MIN_HIT_INTERVAL_TICKS, MAX_HIT_INTERVAL_TICKS);
    }

    /**
     * @param baseTicks the ticks between two shots of the weapon at skill 0
     * @param skill     the shooter's level in its Job
     * @return the ticks between two shots: every level makes it 1 % faster, so level 100 shoots twice as often
     */
    public static int shotInterval(int baseTicks, int skill) {
        return (int) Math.round(baseTicks / (1.0 + Math.max(0, skill) / 100.0));
    }

    /**
     * @param maxHealth    the max health of the killed mob
     * @param jobLevel     the level of the Guard Post
     * @param perHealth    the EXP one point of max health is worth per level of the post
     * @return the EXP of a kill: the share of the max health times the level of the Guard Post, rounded down
     */
    public static int killExp(double maxHealth, int jobLevel, double perHealth) {
        return (int) Math.max(0.0, maxHealth * perHealth * jobLevel);
    }
}
