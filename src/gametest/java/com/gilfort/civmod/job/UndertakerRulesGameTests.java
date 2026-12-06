package com.gilfort.civmod.job;

import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;

import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the level numbers of the Undertaker as pure functions (vault {@code Jobs/Undertaker.md}, spec #400, ticket
 * #402). The expected numbers are the ones of the spec, not recomputed from the code. Every level is the settler's skill
 * level from 1 to 100.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class UndertakerRulesGameTests {

    private static final double EPSILON = 1e-9;

    private UndertakerRulesGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "undertaker_rules_keep_chance", UndertakerRulesGameTests::keepChance);
            register(helper, "undertaker_rules_speed_bonus", UndertakerRulesGameTests::speedBonus);
            register(helper, "undertaker_rules_extra_hearts", UndertakerRulesGameTests::extraHearts);
            register(helper, "undertaker_rules_ceremony_time", UndertakerRulesGameTests::ceremonyTime);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** 0.25 percent per skill level, at most 25 percent, which skill 100 reaches exactly. */
    private static void keepChance(GameTestHelper helper) {
        int[] skills = {1, 2, 40, 99, 100, 150};
        double[] percent = {0.25, 0.5, 10.0, 24.75, 25.0, 25.0};
        for (int i = 0; i < skills.length; i++) {
            double chance = UndertakerRules.keepChancePercent(skills[i], UndertakerNumbers.NONE);
            helper.assertTrue(Math.abs(chance - percent[i]) < EPSILON, "Skill " + skills[i] + " keeps " + chance + " percent, expected " + percent[i]);
        }
        helper.succeed();
    }

    /** Walking speed grows from +10 percent at skill 1 to +40 percent at skill 100, linear between them. */
    private static void speedBonus(GameTestHelper helper) {
        int[] skills = {1, 34, 67, 100};
        double[] percent = {10.0, 20.0, 30.0, 40.0};
        for (int i = 0; i < skills.length; i++) {
            double bonus = UndertakerRules.speedBonusPercent(skills[i], UndertakerNumbers.NONE);
            helper.assertTrue(Math.abs(bonus - percent[i]) < EPSILON, "Skill " + skills[i] + " walks " + bonus + " percent faster, expected " + percent[i]);
        }
        helper.succeed();
    }

    /** Extra hearts grow from 4 at skill 1 to 10 at skill 100, linear between them and rounded to a whole heart. */
    private static void extraHearts(GameTestHelper helper) {
        int[] skills = {1, 34, 50, 67, 100};
        int[] hearts = {4, 6, 7, 8, 10};
        for (int i = 0; i < skills.length; i++) {
            int extra = UndertakerRules.extraHearts(skills[i], UndertakerNumbers.NONE);
            helper.assertTrue(extra == hearts[i], "Skill " + skills[i] + " has " + extra + " extra hearts, expected " + hearts[i]);
        }
        helper.succeed();
    }

    /** The ceremony takes 30 seconds, which is 600 ticks, and no level changes it. */
    private static void ceremonyTime(GameTestHelper helper) {
        int ticks = UndertakerRules.ceremonyTicks(UndertakerNumbers.NONE);
        helper.assertTrue(ticks == 600, "Ceremony ticks " + ticks);
        helper.succeed();
    }
}
