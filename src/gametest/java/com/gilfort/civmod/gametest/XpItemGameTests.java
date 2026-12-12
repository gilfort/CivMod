package com.gilfort.civmod.gametest;

import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.item.XpItemRules;
import com.gilfort.civmod.item.XpItems;
import com.gilfort.civmod.registry.ModItems;
import com.google.gson.JsonParser;

import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the XP items (vault {@code Systems/Settler XP.md}, spec #503, ticket #506): the Experience Nugget and its
 * tag, the point values and the item settlers hand in from the data pack, the fall back to the own item, and the right
 * click that gives a player the points. The test data pack puts the vanilla gold nugget and iron nugget into the tag
 * {@code civmod:xp_items}, so they stand for the Create nugget of a pack. Tests that change the rules put the shipped ones back
 * before they end; a test function runs without interruption, so no other test sees the change.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class XpItemGameTests {

    private static final int NUGGET_POINTS = 20;
    private static final int GOLD_NUGGET_POINTS = 7;
    private static final String NAME_GOLD_NUGGET = "minecraft:gold_nugget";

    private XpItemGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "xp_item_defaults", XpItemGameTests::defaults);
            TestFunctions.register(helper, "xp_item_rules_merge", XpItemGameTests::rulesMerge);
            TestFunctions.register(helper, "xp_item_pack_names_its_item", XpItemGameTests::packNamesItsItem);
            TestFunctions.register(helper, "xp_item_missing_falls_back", XpItemGameTests::missingFallsBack);
            TestFunctions.register(helper, "xp_item_without_points_counts_nothing", XpItemGameTests::withoutPointsCountsNothing);
            TestFunctions.register(helper, "xp_item_right_click_gives_points", XpItemGameTests::rightClickGivesPoints);
            TestFunctions.register(helper, "xp_item_right_click_without_points", XpItemGameTests::rightClickWithoutPoints);
        });
    }

    /** The shipped data: the Experience Nugget is in the tag, carries 20 points and is what settlers hand in. */
    private static void defaults(GameTestHelper helper) {
        ItemStack nugget = new ItemStack(ModItems.EXPERIENCE_NUGGET.get());
        helper.assertTrue(nugget.is(XpItems.TAG), "The nugget is in civmod:xp_items");
        helper.assertTrue(XpItems.pointsOf(nugget) == NUGGET_POINTS, "20 points: " + XpItems.pointsOf(nugget));
        helper.assertTrue(XpItems.handIn().item() == ModItems.EXPERIENCE_NUGGET.get(), "Settlers hand in the nugget");
        helper.assertTrue(XpItems.handIn().points() == NUGGET_POINTS, "One handed-in item: " + XpItems.handIn().points());
        helper.assertTrue(XpItems.handIn().stack(3).getCount() == 3 && XpItems.handIn().stack(3).is(ModItems.EXPERIENCE_NUGGET.get()),
                "A stack of the handed-in item");
        helper.assertTrue(XpItems.pointsOf(ItemStack.EMPTY) == 0 && XpItems.pointsOf(new ItemStack(Items.STICK)) == 0,
                "An empty stack and an item outside the tag carry nothing");
        helper.succeed();
    }

    /** Files merge: a later {@code xp_item} wins, point values merge per item, a file without values keeps the defaults. */
    private static void rulesMerge(GameTestHelper helper) {
        helper.assertTrue(XpItemRules.merge(List.of()).equals(XpItemRules.FALLBACK), "No file at all: the defaults");
        helper.assertTrue(XpItemRules.merge(List.of(JsonParser.parseString("{}"))).equals(XpItemRules.FALLBACK), "An empty file keeps the defaults");
        XpItemRules pack = XpItemRules.merge(List.of(
                JsonParser.parseString("{\"xp_item\": \"" + NAME_GOLD_NUGGET + "\", \"points\": {\"" + NAME_GOLD_NUGGET + "\": 7}}"),
                JsonParser.parseString("{\"points\": {\"minecraft:iron_nugget\": 3}}")));
        helper.assertTrue(pack.xpItem().toString().equals(NAME_GOLD_NUGGET), "The pack names its item: " + pack.xpItem());
        helper.assertTrue(pack.points().size() == 3 && pack.points().get(ModItems.EXPERIENCE_NUGGET.getId()) == NUGGET_POINTS
                && pack.points().get(Identifier.parse(NAME_GOLD_NUGGET)) == GOLD_NUGGET_POINTS, "Values merge per item: " + pack.points());
        for (String bad : List.of("{\"points\": {\"minecraft:gold_nugget\": -1}}", "{\"points\": {\"minecraft:gold_nugget\": \"many\"}}", "{\"xp_item\": 5}")) {
            boolean refused = false;
            try {
                XpItemRules.merge(List.of(JsonParser.parseString(bad)));
            } catch (RuntimeException e) {
                refused = true;
            }
            helper.assertTrue(refused, "Refused: " + bad);
        }
        helper.succeed();
    }

    /** A pack adds another nugget to the tag and names it: settlers hand that in, the own item stays valid for the player. */
    private static void packNamesItsItem(GameTestHelper helper) {
        XpItems.use(goldNuggetPack());
        try {
            helper.assertTrue(XpItems.handIn().item() == Items.GOLD_NUGGET, "Settlers hand in the gold nugget: " + XpItems.handIn());
            helper.assertTrue(XpItems.handIn().points() == GOLD_NUGGET_POINTS, "Its points: " + XpItems.handIn().points());
            helper.assertTrue(XpItems.pointsOf(new ItemStack(Items.GOLD_NUGGET, 5)) == GOLD_NUGGET_POINTS, "Points are per item, not per stack");
            helper.assertTrue(XpItems.pointsOf(new ItemStack(ModItems.EXPERIENCE_NUGGET.get())) == NUGGET_POINTS, "The own nugget still counts");
        } finally {
            XpItems.use(XpItemRules.FALLBACK);
        }
        helper.succeed();
    }

    /** An item that does not exist, one outside the tag and one without points all fall back to the own item. */
    private static void missingFallsBack(GameTestHelper helper) {
        for (String named : List.of("create:experience_nugget", "minecraft:stick", "minecraft:iron_nugget")) {
            XpItems.use(XpItemRules.merge(List.of(JsonParser.parseString("{\"xp_item\": \"" + named + "\"}"))));
            try {
                helper.assertTrue(XpItems.handIn().item() == ModItems.EXPERIENCE_NUGGET.get(), named + ": the own item is handed in");
                helper.assertTrue(XpItems.handIn().points() == NUGGET_POINTS, named + ": with its points");
            } finally {
                XpItems.use(XpItemRules.FALLBACK);
            }
        }
        helper.succeed();
    }

    /** An item in the tag with no point value counts for nothing; a pack can also set a value of 0. */
    private static void withoutPointsCountsNothing(GameTestHelper helper) {
        helper.assertTrue(new ItemStack(Items.IRON_NUGGET).is(XpItems.TAG), "The iron nugget is in the tag");
        helper.assertTrue(XpItems.pointsOf(new ItemStack(Items.IRON_NUGGET)) == 0, "No value, no points");
        XpItems.use(XpItemRules.merge(List.of(JsonParser.parseString("{\"points\": {\"civmod:experience_nugget\": 0}}"))));
        try {
            helper.assertTrue(XpItems.pointsOf(new ItemStack(ModItems.EXPERIENCE_NUGGET.get())) == 0, "A pack can switch the nugget off");
        } finally {
            XpItems.use(XpItemRules.FALLBACK);
        }
        helper.succeed();
    }

    /** A right click gives the points at once, without orbs, and uses up one item; it works for a pack's item too. */
    private static void rightClickGivesPoints(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(new Vec3(1.5, 1.0, 1.5)));
        try {
            player.getAbilities().instabuild = false;
            ItemStack held = new ItemStack(ModItems.EXPERIENCE_NUGGET.get(), 3);
            player.setItemInHand(InteractionHand.MAIN_HAND, held);
            int before = player.totalExperience;

            InteractionResult result = player.gameMode.useItem(player, level, held, InteractionHand.MAIN_HAND);

            helper.assertTrue(result.consumesAction(), "The click is used: " + result);
            helper.assertTrue(player.totalExperience == before + NUGGET_POINTS, "20 points at once: " + (player.totalExperience - before));
            helper.assertTrue(player.getItemInHand(InteractionHand.MAIN_HAND).getCount() == 2, "One item is used up: " + player.getItemInHand(InteractionHand.MAIN_HAND));
            helper.assertTrue(level.getEntitiesOfClass(ExperienceOrb.class, new AABB(player.blockPosition()).inflate(10.0)).isEmpty(), "No orbs");

            player.gameMode.useItem(player, level, player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND);
            player.gameMode.useItem(player, level, player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND);
            helper.assertTrue(player.getItemInHand(InteractionHand.MAIN_HAND).isEmpty() && player.totalExperience == before + 3 * NUGGET_POINTS,
                    "Three clicks use up three items: " + player.getItemInHand(InteractionHand.MAIN_HAND) + ", XP " + player.totalExperience);

            XpItems.use(goldNuggetPack());
            try {
                int beforeGold = player.totalExperience;
                ItemStack gold = new ItemStack(Items.GOLD_NUGGET, 2);
                player.setItemInHand(InteractionHand.MAIN_HAND, gold);
                player.gameMode.useItem(player, level, gold, InteractionHand.MAIN_HAND);
                helper.assertTrue(player.totalExperience == beforeGold + GOLD_NUGGET_POINTS && gold.getCount() == 1, "A pack's nugget gives its own points");
            } finally {
                XpItems.use(XpItemRules.FALLBACK);
            }
        } finally {
            TestPlayers.remove(player);
        }
        helper.succeed();
    }

    /** An item without a point value and an item outside the tag give nothing and stay in the hand. */
    private static void rightClickWithoutPoints(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(new Vec3(1.5, 1.0, 1.5)));
        try {
            player.getAbilities().instabuild = false;
            int before = player.totalExperience;
            for (ItemStack held : List.of(new ItemStack(Items.IRON_NUGGET, 4), new ItemStack(Items.STICK, 4))) {
                player.setItemInHand(InteractionHand.MAIN_HAND, held);
                player.gameMode.useItem(player, level, held, InteractionHand.MAIN_HAND);
                helper.assertTrue(player.totalExperience == before && held.getCount() == 4, held + ": no points, nothing used up");
            }
        } finally {
            TestPlayers.remove(player);
        }
        helper.succeed();
    }

    private static XpItemRules goldNuggetPack() {
        return XpItemRules.merge(List.of(JsonParser.parseString(
                "{\"xp_item\": \"" + NAME_GOLD_NUGGET + "\", \"points\": {\"" + NAME_GOLD_NUGGET + "\": " + GOLD_NUGGET_POINTS + "}}")));
    }
}
