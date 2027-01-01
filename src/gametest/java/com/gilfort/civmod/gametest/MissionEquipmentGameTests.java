package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.MissionTrip;
import com.gilfort.civmod.menu.MissionsTabData;
import com.gilfort.civmod.mission.EquipmentRules;
import com.gilfort.civmod.mission.Mission;
import com.gilfort.civmod.mission.MissionOdds;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.mission.Missions;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModClothing;
import com.google.gson.JsonParser;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.equipment.ArmorType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/** GameTests for what equipment does to a mission (vault {@code Systems/Mission Jobs.md}): the death chance and wear. */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class MissionEquipmentGameTests {

    private static final double EPSILON = 1.0E-9;
    private static final int[] ARMOR = {Settler.ARMOR_START, Settler.ARMOR_START + 1, Settler.ARMOR_START + 2, Settler.ARMOR_START + 3};

    private MissionEquipmentGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "mission_equipment_odds", MissionEquipmentGameTests::odds);
            TestFunctions.register(helper, "mission_equipment_board", MissionEquipmentGameTests::board);
            TestFunctions.register(helper, "mission_equipment_rules", MissionEquipmentGameTests::rules);
            TestFunctions.register(helper, "mission_equipment_wear", MissionEquipmentGameTests::wear);
            TestFunctions.register(helper, "mission_equipment_wear_catch_up", MissionEquipmentGameTests::wearCatchUp);
            TestFunctions.register(helper, "mission_equipment_unbreaking", MissionEquipmentGameTests::unbreaking);
        });
    }

    private static boolean near(double a, double b) {
        return Math.abs(a - b) < EPSILON;
    }

    /** The death chance is cut by a share of itself; what equipment pushes below 1 % is 0. */
    private static void odds(GameTestHelper helper) {
        MissionRules.Chances half = new MissionOdds(0.464, 0.01, 0.0).apply(new MissionRules.Chances(0.35, 0.33));
        helper.assertTrue(near(half.death(), 0.33 * 0.536) && near(half.success(), 0.35), "Cut by 46.4 %: " + half);
        MissionRules.Chances easy = new MissionOdds(0.5, 0.01, 0.0).apply(new MissionRules.Chances(0.95, 0.01));
        helper.assertTrue(easy.death() == 0.0 && near(easy.failed(), 0.05), "Below 1 % is 0: " + easy);
        MissionRules.Chances bare = MissionOdds.NONE.apply(new MissionRules.Chances(0.95, 0.005));
        helper.assertTrue(near(bare.death(), 0.005), "Without equipment nothing is rounded down: " + bare);
        helper.succeed();
    }

    /** The equipment numbers come from the datapack; missing ones keep the fallback. */
    private static void rules(GameTestHelper helper) {
        EquipmentRules merged = EquipmentRules.merge(List.of(JsonParser.parseString("{\"armor_per_piece\":0.2}"),
                JsonParser.parseString("{\"wear_per_day\":3}")));
        helper.assertTrue(near(merged.armorPerPiece(), 0.2) && merged.wearPerDay() == 3 && near(merged.weaponShare(), 0.1), "Merged: " + merged);
        helper.succeed();
    }

    /** The Missions tab sends what each settler's equipment cuts from the death chance. */
    private static void board(GameTestHelper helper) {
        Settler settler = MissionRunGameTests.adventurer(helper);
        assertCut(helper, settler, 0.0, "nothing");

        wear(settler, Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS);
        // Over-tier armor counts, as a Guard wears it.
        assertCut(helper, settler, 0.4, "netherite armor");
        for (int slot : ARMOR) {
            settler.getInventory().getItem(slot).enchant(enchantment(helper, Enchantments.PROTECTION), 4);
        }
        assertCut(helper, settler, 0.4 * 1.16, "netherite armor, Protection 16 levels");
        wear(settler, Items.LEATHER_HELMET, Items.IRON_CHESTPLATE, Items.CHAINMAIL_LEGGINGS, Items.AIR);
        assertCut(helper, settler, 0.1 * (0.2 + 0.6 + 0.4), "leather, iron and chain pieces");
        wear(settler, Items.AIR, Items.AIR, Items.AIR, Items.AIR);

        // Skill 25 allows iron at most: a netherite sword is ignored, the best allowed weapon counts.
        belt(settler, new ItemStack(Items.NETHERITE_SWORD));
        assertCut(helper, settler, 0.0, "over-tier sword");
        belt(settler, new ItemStack(Items.NETHERITE_SWORD), new ItemStack(Items.STONE_SWORD), new ItemStack(Items.IRON_SWORD));
        assertCut(helper, settler, 0.06, "iron beats stone");
        belt(settler, GuardEnchantmentGameTests.enchanted(helper, Items.IRON_SWORD, Enchantments.SHARPNESS, 5));
        assertCut(helper, settler, 0.06 * 1.05, "Sharpness V");
        belt(settler, GuardEnchantmentGameTests.enchanted(helper, Items.BOW, Enchantments.POWER, 2));
        assertCut(helper, settler, 0.06 * 1.02, "bow with Power II");
        belt(settler, new ItemStack(Items.CROSSBOW));
        assertCut(helper, settler, 0.06, "crossbow");
        belt(settler, new ItemStack(Items.IRON_SWORD), new ItemStack(Items.TRIDENT));
        assertCut(helper, settler, 0.1, "trident");
        belt(settler, new ItemStack(Items.IRON_PICKAXE));
        assertCut(helper, settler, 0.0, "a pickaxe is no weapon");
        settler.discard();
        helper.succeed();
    }

    /** The counted weapon and every armor piece lose 10 durability per mission day, also on a failed mission. */
    private static void wear(GameTestHelper helper) {
        Settler settler = MissionRunGameTests.adventurer(helper);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.FAILED);
        equip(settler);
        MissionTotemGameTests.onceAway(helper, settler, trip -> {
            settler.getWork().returnFromMission(helper.getLevel(), trip.returnTime());
            assertWorn(helper, settler, trip);
        });
    }

    /** A mission caught up later wears the same. */
    private static void wearCatchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = MissionRunGameTests.adventurer(helper);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.SUCCESS);
        equip(settler);
        MissionTotemGameTests.onceAway(helper, settler, trip -> {
            settler.getWork().setCatchUp(level.getOverworldClockTime(), trip.returnTime() + 1000);
            CatchUp.runNow(level, List.of(settler));
            assertWorn(helper, settler, trip);
        });
    }

    /** Wear runs through vanilla's durability rule, so Unbreaking saves some of it. */
    private static void unbreaking(GameTestHelper helper) {
        Settler settler = MissionRunGameTests.adventurer(helper);
        settler.getWork().forceMissionOutcome(MissionRules.Outcome.FAILED);
        belt(settler, GuardEnchantmentGameTests.enchanted(helper, Items.IRON_SWORD, Enchantments.UNBREAKING, 3));
        MissionTotemGameTests.onceAway(helper, settler, trip -> {
            settler.getWork().returnFromMission(helper.getLevel(), trip.returnTime());
            ItemStack sword = settler.getInventory().getItem(Settler.BELT_START);
            // Each of the 10 points is ignored with 3 in 4: all of them landing has a chance of one in a million.
            helper.assertTrue(sword.getDamageValue() < 10 * days(helper, trip), "Unbreaking III: " + sword.getDamageValue());
        });
    }

    /** Iron armor except a cloth chest, the worn iron sword and a stone sword that does not count. */
    private static void equip(Settler settler) {
        wear(settler, Items.IRON_HELMET, Items.AIR, Items.IRON_LEGGINGS, Items.IRON_BOOTS);
        settler.getInventory().setItem(ARMOR[1], new ItemStack(ModClothing.piece(ModClothing.ClothSet.HIGH, ArmorType.CHESTPLATE).get()));
        belt(settler, new ItemStack(Items.STONE_SWORD), new ItemStack(Items.IRON_SWORD));
    }

    private static void assertWorn(GameTestHelper helper, Settler settler, MissionTrip trip) {
        int expected = 10 * days(helper, trip);
        for (int slot : List.of(ARMOR[0], ARMOR[2], ARMOR[3], Settler.BELT_START + 1)) {
            ItemStack stack = settler.getInventory().getItem(slot);
            helper.assertTrue(stack.getDamageValue() == expected, "Worn by " + expected + ": " + stack + " " + stack.getDamageValue());
        }
        helper.assertTrue(settler.getInventory().getItem(ARMOR[1]).getDamageValue() == 0, "Cloth is not equipment");
        helper.assertTrue(settler.getInventory().getItem(Settler.BELT_START).getDamageValue() == 0, "Only the counted weapon wears");
    }

    private static int days(GameTestHelper helper, MissionTrip trip) {
        return Missions.get(helper.getLevel().registryAccess(), trip.mission()).map(Mission::days).orElseThrow();
    }

    private static void wear(Settler settler, Item... pieces) {
        for (int i = 0; i < ARMOR.length; i++) {
            settler.getInventory().setItem(ARMOR[i], new ItemStack(pieces[i]));
        }
    }

    private static void belt(Settler settler, ItemStack... stacks) {
        for (int i = 0; i < Settler.BELT_SIZE; i++) {
            settler.getInventory().setItem(Settler.BELT_START + i, i < stacks.length ? stacks[i] : ItemStack.EMPTY);
        }
    }

    private static Holder<Enchantment> enchantment(GameTestHelper helper, ResourceKey<Enchantment> key) {
        return helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
    }

    private static void assertCut(GameTestHelper helper, Settler settler, double expected, String what) {
        List<MissionsTabData.MissionSettler> settlers = MissionsTabData
                .of(helper.getLevel(), helper.absolutePos(MissionRunGameTests.BOARD)).settlers();
        helper.assertTrue(settlers.size() == 1, "The Adventurer is listed: " + settlers);
        double cut = settlers.getFirst().odds().deathCut();
        helper.assertTrue(near(cut, expected), "Death cut with " + what + ": " + cut + ", expected " + expected);
    }
}
