package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the Fire Resistance potions behind the portal (spec #575, ticket #578), hour by hour as a trip and
 * catch-up take them. The expected health values are the ones of the spec.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class NetherPotionGameTests {

    private static final long DAY = 3L;

    private NetherPotionGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "netherminer_potion_normal", NetherPotionGameTests::normal);
            register(helper, "netherminer_potion_long", NetherPotionGameTests::longer);
            register(helper, "netherminer_potion_level_two", NetherPotionGameTests::levelTwo);
            register(helper, "netherminer_potion_expires", NetherPotionGameTests::expires);
            register(helper, "netherminer_saved_ranges", NetherPotionGameTests::savedRanges);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** What one test drives: a settler with potions in its pockets, its hazard and its buffer. */
    private record Miner(GameTestHelper helper, Settler settler, NetherHazard hazard, JobBuffer buffer) {

        /** Full health, then one hour of each day with a hit of the damage; returns the health lost in each. */
        void assertLosses(long day, int damage, float... losses) {
            hazard.force(damage);
            for (int hit = 0; hit < losses.length; hit++) {
                settler.setHealth(settler.getMaxHealth());
                hazard.hour(helper.getLevel(), settler, day, buffer);
                float lost = settler.getMaxHealth() - settler.getHealth();
                helper.assertTrue(lost == losses[hit], "Hit " + (hit + 1) + " takes " + losses[hit] + ", took " + lost);
            }
        }

        int carried() {
            return settler.getInventory().countItem(Items.POTION);
        }

        void finish() {
            settler.discard();
            helper.succeed();
        }
    }

    private static Miner miner(GameTestHelper helper, ItemStack... potions) {
        helper.setBlock(new BlockPos(1, 0, 1), net.minecraft.world.level.block.Blocks.STONE);
        Settler settler = ModEntityTypes.SETTLER.get().create(helper.getLevel(), EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(1, 1, 1)));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        helper.getLevel().addFreshEntity(settler);
        for (int pocket = 0; pocket < potions.length; pocket++) {
            settler.getInventory().setItem(Settler.POCKETS_START + pocket, potions[pocket]);
        }
        return new Miner(helper, settler, new NetherHazard(), new JobBuffer());
    }

    private static ItemStack potion() {
        return PotionContents.createItemStack(Items.POTION, Potions.FIRE_RESISTANCE);
    }

    /** Drunk at a hit, not at a miss: it halves three hits, and the fourth opens the next potion. */
    private static void normal(GameTestHelper helper) {
        Miner miner = miner(helper, potion(), potion());
        miner.assertLosses(DAY, 0, 0);
        helper.assertTrue(miner.carried() == 2, "A miss costs no potion");
        miner.assertLosses(DAY, 4, 2, 2, 2);
        helper.assertTrue(miner.carried() == 1, "One potion for three hits: " + miner.carried());
        miner.assertLosses(DAY, 4, 2);
        helper.assertTrue(miner.carried() == 0, "The fourth hit opens the next one: " + miner.carried());
        miner.assertLosses(DAY, 4, 2, 2, 4);
        helper.assertTrue(miner.buffer().count(Items.GLASS_BOTTLE) == 2, "The empty bottles go with the finds");
        miner.finish();
    }

    /** The long potion halves eight hits; the ninth opens the next potion. */
    private static void longer(GameTestHelper helper) {
        ItemStack strong = PotionContents.createItemStack(Items.POTION, Potions.LONG_FIRE_RESISTANCE);
        Miner miner = miner(helper, strong.copy(), strong.copy());
        miner.assertLosses(DAY, 2, 1, 1, 1, 1, 1, 1, 1, 1);
        helper.assertTrue(miner.carried() == 1, "One potion for eight hits: " + miner.carried());
        miner.assertLosses(DAY, 2, 1);
        helper.assertTrue(miner.carried() == 0, "The ninth hit opens the next one: " + miner.carried());
        miner.finish();
    }

    /** Fire Resistance II, as a mod or pack may add it, cancels three hits. */
    private static void levelTwo(GameTestHelper helper) {
        ItemStack strong = new ItemStack(Items.POTION);
        strong.set(DataComponents.POTION_CONTENTS, new PotionContents(Optional.empty(), Optional.empty(),
                List.of(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 3600, 1)), Optional.empty()));
        Miner miner = miner(helper, strong);
        miner.assertLosses(DAY, 4, 0, 0, 0, 4);
        miner.finish();
    }

    /** What is left of a potion is gone the next day; the next hit drinks the next one. */
    private static void expires(GameTestHelper helper) {
        Miner miner = miner(helper, potion(), potion());
        miner.assertLosses(DAY, 4, 2);
        miner.assertLosses(DAY + 1, 4, 2, 2, 2, 4);
        miner.assertLosses(DAY + 2, 4, 4);
        helper.assertTrue(miner.carried() == 0, "Both drunk");
        miner.finish();
    }

    /** A save with a value no trip can have does not load. */
    private static void savedRanges(GameTestHelper helper) {
        refuses(helper, FireWard.CODEC, "{day:1,hits:-1,damage_taken:0.5}");
        refuses(helper, FireWard.CODEC, "{day:1,hits:99,damage_taken:0.5}");
        refuses(helper, FireWard.CODEC, "{day:1,hits:3,damage_taken:-0.5}");
        refuses(helper, FireWard.CODEC, "{day:1,hits:3,damage_taken:1.5}");
        refuses(helper, NetherState.Trip.CODEC, "{job_block:[0,0,0],portal:[0,0,0],day:1,worked_until:0,away_ticks:-1}");
        helper.succeed();
    }

    private static void refuses(GameTestHelper helper, Codec<?> codec, String saved) {
        JsonElement json = JsonParser.parseString(saved);
        helper.assertTrue(codec.parse(JsonOps.INSTANCE, json).isError(), "Refused: " + saved);
    }
}
