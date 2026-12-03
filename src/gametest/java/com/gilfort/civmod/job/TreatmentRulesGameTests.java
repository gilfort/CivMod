package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.TreatmentRules.Injury;
import com.gilfort.civmod.job.TreatmentRules.Means;
import com.gilfort.civmod.job.TreatmentRules.Source;
import com.gilfort.civmod.job.TreatmentRules.Treatment;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potion;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the rules of the Doctor as pure functions (vault {@code Jobs/Doctor.md}, spec #368, ticket #370). The
 * expected numbers are the ones of the spec, not recomputed from the code.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class TreatmentRulesGameTests {

    /** The maximum health of a settler. */
    private static final float MAX_HEALTH = 20.0F;

    private TreatmentRulesGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "treatment_rules_injury_by_health", TreatmentRulesGameTests::injuryByHealth);
            register(helper, "treatment_rules_potion_heal_value", TreatmentRulesGameTests::potionHealValue);
            register(helper, "treatment_rules_skill_table", TreatmentRulesGameTests::skillTable);
            register(helper, "treatment_rules_order_by_cost", TreatmentRulesGameTests::orderByCost);
            register(helper, "treatment_rules_exp", TreatmentRulesGameTests::expPerPoint);
            register(helper, "treatment_rules_points_needed", TreatmentRulesGameTests::pointsNeeded);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** Of 20 health, 17 to 19 is minor, 6 to 16 normal and 0 to 5 severe; at 20 there is no injury. */
    private static void injuryByHealth(GameTestHelper helper) {
        assertInjury(helper, 20, Optional.empty());
        assertInjury(helper, 19, Optional.of(Injury.MINOR));
        assertInjury(helper, 17, Optional.of(Injury.MINOR));
        // Armor leaves fractions: the edges stay at exactly 16 and 6.
        assertInjury(helper, 16.5F, Optional.of(Injury.MINOR));
        assertInjury(helper, 5.5F, Optional.of(Injury.SEVERE));
        assertInjury(helper, 16, Optional.of(Injury.NORMAL));
        assertInjury(helper, 6, Optional.of(Injury.NORMAL));
        assertInjury(helper, 5, Optional.of(Injury.SEVERE));
        assertInjury(helper, 0, Optional.of(Injury.SEVERE));
        helper.succeed();
    }

    private static void assertInjury(GameTestHelper helper, float health, Optional<Injury> expected) {
        Optional<Injury> injury = TreatmentRules.injury(health, MAX_HEALTH);
        helper.assertTrue(injury.equals(expected), health + " of 20 health: " + injury + ", expected " + expected);
    }

    /**
     * Instant Health gives 4, 8, 16 and 32 by its level, Regeneration one point per heal of its duration (18 for I 0:45 and
     * for II 0:22, 36 for I 1:30), other effects nothing, and only a drinkable potion counts.
     */
    private static void potionHealValue(GameTestHelper helper) {
        assertHealValue(helper, potion(Items.POTION, Potions.HEALING), 4);
        assertHealValue(helper, potion(Items.POTION, Potions.STRONG_HEALING), 8);
        assertHealValue(helper, potion(new MobEffectInstance(MobEffects.INSTANT_HEALTH, 1, 2)), 16);
        assertHealValue(helper, potion(new MobEffectInstance(MobEffects.INSTANT_HEALTH, 1, 3)), 32);
        assertHealValue(helper, potion(Items.POTION, Potions.REGENERATION), 18);
        assertHealValue(helper, potion(Items.POTION, Potions.STRONG_REGENERATION), 18);
        assertHealValue(helper, potion(Items.POTION, Potions.LONG_REGENERATION), 36);
        assertHealValue(helper, potion(new MobEffectInstance(MobEffects.INSTANT_HEALTH, 1), new MobEffectInstance(MobEffects.SPEED, 900)), 4);
        assertHealValue(helper, potion(Items.POTION, Potions.SWIFTNESS), 0);
        assertHealValue(helper, potion(Items.POTION, Potions.WATER), 0);
        assertHealValue(helper, potion(Items.SPLASH_POTION, Potions.HEALING), 0);
        assertHealValue(helper, potion(Items.LINGERING_POTION, Potions.REGENERATION), 0);
        assertHealValue(helper, new ItemStack(Items.GOLDEN_APPLE), 0);
        helper.succeed();
    }

    private static ItemStack potion(Item item, Holder<Potion> potion) {
        return PotionContents.createItemStack(item, potion);
    }

    /** A drinkable potion with its own effects, as a mod or a command makes one. */
    private static ItemStack potion(MobEffectInstance... effects) {
        ItemStack stack = new ItemStack(Items.POTION);
        stack.set(DataComponents.POTION_CONTENTS,
                new PotionContents(Optional.empty(), Optional.empty(), List.of(effects), Optional.empty()));
        return stack;
    }

    private static void assertHealValue(GameTestHelper helper, ItemStack stack, int expected) {
        int value = TreatmentRules.healValue(stack);
        helper.assertTrue(value == expected,
                stack + " " + stack.get(DataComponents.POTION_CONTENTS) + ": " + value + ", expected " + expected);
    }

    /**
     * A treatment takes 10 s at skill 1, 2 s at skill 100 and linear between them. From the pool it hands out at most 2 plus
     * a tenth of the skill; a dose of water and kelp gives its points at every skill.
     */
    private static void skillTable(GameTestHelper helper) {
        int[] skills = {1, 9, 10, 20, 100};
        int[] ticks = {200, 187, 185, 169, 40};
        int[] poolPoints = {2, 2, 3, 4, 12};
        DoctorNumbers.TreatmentSeconds seconds = new DoctorNumbers.TreatmentSeconds(10, 2);
        for (int i = 0; i < skills.length; i++) {
            int skill = skills[i];
            int took = TreatmentRules.treatmentTicks(skill, seconds);
            helper.assertTrue(took == ticks[i], "Skill " + skill + " takes " + took + " ticks, expected " + ticks[i]);
            int pool = TreatmentRules.treatmentPoints(Source.POOL, skill, 2);
            helper.assertTrue(pool == poolPoints[i], "Skill " + skill + " hands out " + pool + " from the pool, expected " + poolPoints[i]);
            int dose = TreatmentRules.treatmentPoints(Source.DOSE, skill, 2);
            helper.assertTrue(dose == 2, "Skill " + skill + " gives " + dose + " with a dose, expected 2");
        }
        DoctorNumbers.TreatmentSeconds other = new DoctorNumbers.TreatmentSeconds(20, 4);
        helper.assertTrue(TreatmentRules.treatmentTicks(1, other) == 400 && TreatmentRules.treatmentTicks(100, other) == 80,
                "The times of a datapack count");
        helper.assertTrue(TreatmentRules.treatmentPoints(Source.DOSE, 100, 3) == 3, "The dose of a datapack counts");
        helper.succeed();
    }

    /**
     * The cheapest way that works comes first. Minor: water and kelp standing, else the pool standing, else home. Normal: a
     * bed with doses, else the pool standing, else a bed to rest, else home. Severe: a free bed, with the pool or to rest;
     * without a bed the pool standing, else the own bed. Points in the pool and a potion to open count alike.
     */
    private static void orderByCost(GameTestHelper helper) {
        Means everything = new Means(true, true, 5, true);
        Means noBed = new Means(false, true, 5, true);
        Means noKelp = new Means(true, false, 5, true);
        Means pointsOnly = new Means(false, false, 5, false);
        Means potionOnly = new Means(false, false, 0, true);
        Means bedAndDoses = new Means(true, true, 0, false);
        Means dosesOnly = new Means(false, true, 0, false);
        Means bedOnly = new Means(true, false, 0, false);
        Means nothing = new Means(false, false, 0, false);

        assertTreatment(helper, Injury.MINOR, everything, Treatment.DOSES_STANDING);
        assertTreatment(helper, Injury.MINOR, dosesOnly, Treatment.DOSES_STANDING);
        assertTreatment(helper, Injury.MINOR, noKelp, Treatment.POOL_STANDING);
        assertTreatment(helper, Injury.MINOR, pointsOnly, Treatment.POOL_STANDING);
        assertTreatment(helper, Injury.MINOR, potionOnly, Treatment.POOL_STANDING);
        assertTreatment(helper, Injury.MINOR, bedOnly, Treatment.HOME);
        assertTreatment(helper, Injury.MINOR, nothing, Treatment.HOME);

        assertTreatment(helper, Injury.NORMAL, everything, Treatment.BED_WITH_DOSES);
        assertTreatment(helper, Injury.NORMAL, bedAndDoses, Treatment.BED_WITH_DOSES);
        assertTreatment(helper, Injury.NORMAL, noBed, Treatment.POOL_STANDING);
        assertTreatment(helper, Injury.NORMAL, noKelp, Treatment.POOL_STANDING);
        assertTreatment(helper, Injury.NORMAL, potionOnly, Treatment.POOL_STANDING);
        assertTreatment(helper, Injury.NORMAL, bedOnly, Treatment.BED_REST);
        assertTreatment(helper, Injury.NORMAL, dosesOnly, Treatment.HOME);
        assertTreatment(helper, Injury.NORMAL, nothing, Treatment.HOME);

        assertTreatment(helper, Injury.SEVERE, everything, Treatment.BED_WITH_POOL);
        assertTreatment(helper, Injury.SEVERE, noKelp, Treatment.BED_WITH_POOL);
        assertTreatment(helper, Injury.SEVERE, bedAndDoses, Treatment.BED_REST);
        assertTreatment(helper, Injury.SEVERE, bedOnly, Treatment.BED_REST);
        assertTreatment(helper, Injury.SEVERE, noBed, Treatment.POOL_STANDING);
        assertTreatment(helper, Injury.SEVERE, potionOnly, Treatment.POOL_STANDING);
        assertTreatment(helper, Injury.SEVERE, dosesOnly, Treatment.OWN_BED);
        assertTreatment(helper, Injury.SEVERE, nothing, Treatment.OWN_BED);
        helper.succeed();
    }

    private static void assertTreatment(GameTestHelper helper, Injury injury, Means means, Treatment expected) {
        Treatment treatment = TreatmentRules.treatment(injury, means);
        helper.assertTrue(treatment == expected, injury + " with " + means + ": " + treatment + ", expected " + expected);
    }

    /**
     * A treatment may give the missing health rounded up; a severe injury only what is missing to 6 of 20, where the
     * patient stops being severely injured.
     */
    private static void pointsNeeded(GameTestHelper helper) {
        assertNeeded(helper, Injury.MINOR, 19.5F, 1);
        assertNeeded(helper, Injury.NORMAL, 8, 12);
        assertNeeded(helper, Injury.SEVERE, 3, 3);
        assertNeeded(helper, Injury.SEVERE, 5.5F, 1);
        // A Doctor treats itself as with a minor injury, so up to full health.
        assertNeeded(helper, Injury.MINOR, 5, 15);
        helper.succeed();
    }

    private static void assertNeeded(GameTestHelper helper, Injury injury, float health, int expected) {
        int needed = TreatmentRules.pointsNeeded(injury, health, MAX_HEALTH);
        helper.assertTrue(needed == expected, injury + " at " + health + " of 20: " + needed + ", expected " + expected);
    }

    /** One EXP per point really moved, times the level of the Infirmary: a zombie hit of 3 pays 3 at level 1 and 15 at level 5. */
    private static void expPerPoint(GameTestHelper helper) {
        helper.assertTrue(TreatmentRules.exp(3, 1, 1) == 3, "3 points on level 1");
        helper.assertTrue(TreatmentRules.exp(3, 1, 5) == 15, "3 points on level 5");
        helper.assertTrue(TreatmentRules.exp(4, 2, 3) == 24, "The base EXP of a datapack counts");
        helper.assertTrue(TreatmentRules.exp(0, 1, 5) == 0, "Nothing moved pays nothing");
        helper.succeed();
    }
}
