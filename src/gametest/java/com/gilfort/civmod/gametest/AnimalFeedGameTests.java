package com.gilfort.civmod.gametest;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.gametest.FletcherGameTests.Setup;
import com.gilfort.civmod.logistics.CraftPlan;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.logistics.Pattern;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.logistics.Request;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for Animal Feed (#570, vault {@code Jobs/Animal Farmer.md}): three different items of the tag
 * {@code civmod:animal_feed_ingredients} make three Animal Feed, crafted by the player, a Craftsperson or a Composter.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class AnimalFeedGameTests {

    /** Work time of the previous workday the tests catch up. */
    private static final long WORK_TICKS = 24000L;

    private AnimalFeedGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "animal_feed_recipe", AnimalFeedGameTests::recipe);
            TestFunctions.register(helper, "animal_feed_patterns", AnimalFeedGameTests::patterns);
            TestFunctions.register(helper, "animal_feed_craftsperson", AnimalFeedGameTests::craftsperson);
            TestFunctions.register(helper, "animal_feed_composter", AnimalFeedGameTests::composter);
        });
    }

    /** Three different vegetables or seeds make 3 Animal Feed at the crafting grid; the same one twice does not. */
    private static void recipe(GameTestHelper helper) {
        for (Item[] mix : new Item[][] {{Items.WHEAT, Items.CARROT, Items.POTATO}, {Items.BEETROOT, Items.WHEAT_SEEDS, Items.CARROT}}) {
            ItemStack made = craft(helper, mix);
            helper.assertTrue(made.is(ModItems.ANIMAL_FEED.get()) && made.getCount() == 3, "3 Animal Feed from " + List.of(mix) + ": " + made);
        }
        for (Item[] mix : new Item[][] {{Items.WHEAT, Items.WHEAT, Items.WHEAT}, {Items.WHEAT, Items.WHEAT, Items.CARROT},
                {Items.WHEAT, Items.CARROT}, {Items.WHEAT, Items.CARROT, Items.APPLE}}) {
            ItemStack made = craft(helper, mix);
            helper.assertFalse(made.is(ModItems.ANIMAL_FEED.get()), "No Animal Feed from " + List.of(mix) + ": " + made);
        }
        helper.assertTrue(new ItemStack(ModItems.ANIMAL_FEED.get()).get(DataComponents.FOOD) == null, "Settlers do not eat it");
        helper.succeed();
    }

    /**
     * Output only, the pattern names wheat, carrot and potato and takes nothing else. A pattern placed in the grid uses
     * what was placed. The chain resolution asks for the vegetables that are missing.
     */
    private static void patterns(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos pos = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 1));
        Pattern named = Patterns.setOutput(level, pos, CraftspersonGameTests.craftJob(), 0, feed()).orElseThrow();
        helper.assertTrue(named.output().equals(feed()) && named.count() == 3 && named.checked(), "A usable pattern: " + named);
        helper.assertTrue(named.grid().subList(0, 3).equals(keys(Items.WHEAT, Items.CARROT, Items.POTATO)), "Wheat, carrot, potato: " + named.grid());
        List<Ingredient> inputs = Patterns.inputs(level, CraftspersonGameTests.profile(), named);
        helper.assertTrue(inputs.size() == 3 && inputs.stream().noneMatch(input -> input.test(new ItemStack(Items.BEETROOT))),
                "No substitute: " + inputs);

        List<Item> placed = List.of(Items.BEETROOT, Items.WHEAT_SEEDS, Items.CARROT);
        Pattern own = null;
        for (int cell = 0; cell < placed.size(); cell++) {
            own = Patterns.setInput(level, pos, CraftspersonGameTests.craftJob(), 1, cell, ItemKey.of(placed.get(cell))).orElseThrow();
        }
        helper.assertTrue(own.output().equals(feed()) && own.grid().subList(0, 3).equals(keys(Items.BEETROOT, Items.WHEAT_SEEDS, Items.CARROT)),
                "What was placed: " + own);

        CraftPlan plan = CraftPlan.plan(level, CraftspersonGameTests.profile(), List.of(named), feed(), 3, Map.of(),
                Map.of(ItemKey.of(Items.WHEAT), 3));
        helper.assertTrue(plan.missing().equals(List.of(new Request.Missing(ItemKey.of(Items.CARROT), 1), new Request.Missing(ItemKey.of(Items.POTATO), 1))),
                "Carrot and potato are asked for, wheat is not used three times: " + plan.missing());
        helper.succeed();
    }

    /** A Craftsperson serves a request for 3 Animal Feed from the Clerk storage. */
    private static void craftsperson(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = FletcherGameTests.setup(helper, vegetables(), List.of(new ItemStack(ModItems.ANIMAL_FEED.get(), 3)));
        BlockPos craft = CraftspersonGameTests.craftsperson(helper, new BlockPos(1, 1, 5));
        CraftspersonGameTests.placeTable(helper, new BlockPos(3, 1, 5));
        Patterns.setOutput(level, craft, CraftspersonGameTests.craftJob(), 0, feed());
        Settler settler = CraftspersonGameTests.craftsperson(helper, craft, new BlockPos(2, 1, 7), "Cora");
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);
        helper.assertTrue(FletcherGameTests.count(level, setup.clerk(), ModItems.ANIMAL_FEED.get()) == 3, "3 Animal Feed delivered");
        FletcherGameTests.cleanUp(setup, settler);
        helper.succeed();
    }

    /**
     * The Composter is the specialist for the pattern: it makes 3 Animal Feed at its composter without a hoe, and the
     * vegetables turn into no compost points.
     */
    private static void composter(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = FletcherGameTests.setup(helper, vegetables(), List.of(new ItemStack(ModItems.ANIMAL_FEED.get(), 3)));
        BlockPos craft = ComposterGameTests.composting(helper, new BlockPos(1, 1, 5));
        helper.setBlock(new BlockPos(3, 1, 5), Blocks.COMPOSTER);
        Pattern pattern = Patterns.setOutput(level, craft, ComposterGameTests.composter(), 1, feed()).orElseThrow();
        helper.assertTrue(pattern.checked(), "The Composter may use it: " + pattern);
        Settler settler = FletcherGameTests.worker(helper, setup, craft, ComposterGameTests.composter());
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);
        helper.assertTrue(FletcherGameTests.count(level, setup.clerk(), ModItems.ANIMAL_FEED.get()) == 3,
                "3 Animal Feed delivered (status " + settler.getWork().status(craft) + ")");
        helper.assertTrue(StationTypeGameTests.block(level, craft).restPoints(ComposterGameTests.composter()) == 0, "No compost points");
        helper.assertTrue(FletcherGameTests.count(level, setup.clerk(), Items.BONE_MEAL) == 0, "No bone meal");
        FletcherGameTests.cleanUp(setup, settler);
        helper.succeed();
    }

    private static List<ItemStack> vegetables() {
        return List.of(new ItemStack(Items.WHEAT, 1), new ItemStack(Items.CARROT, 1), new ItemStack(Items.POTATO, 1));
    }

    private static ItemKey feed() {
        return ItemKey.of(ModItems.ANIMAL_FEED.get());
    }

    private static List<ItemKey> keys(Item... items) {
        return Arrays.stream(items).map(ItemKey::of).toList();
    }

    /** What the crafting grid gives for these items. */
    private static ItemStack craft(GameTestHelper helper, Item... items) {
        ServerLevel level = helper.getLevel();
        CraftingInput input = CraftingInput.of(items.length, 1, Arrays.stream(items).map(ItemStack::new).toList());
        return level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level).map(holder -> holder.value().assemble(input))
                .orElse(ItemStack.EMPTY);
    }
}
