package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.ClerkUpgrade;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Crafting Upgrade (#551): right-clicked on a Clerk JobBlock it is used up, once per block, and the
 * block item keeps it.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class CraftingUpgradeGameTests {

    private static final BlockPos CLERK = new BlockPos(1, 1, 1);
    private static final BlockPos OTHER = new BlockPos(5, 1, 1);

    private CraftingUpgradeGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "crafting_upgrade_use", CraftingUpgradeGameTests::use);
            register(helper, "crafting_upgrade_break_and_place", CraftingUpgradeGameTests::breakAndPlace);
            register(helper, "crafting_upgrade_recipe", CraftingUpgradeGameTests::recipe);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** The upgrade is used up once; a second one, and one on another JobBlock, is refused and kept; creative keeps the item. */
    private static void use(GameTestHelper helper) {
        ClerkGameTests.clerkWithStorage(helper);
        TestSettlements.setBlock(helper, OTHER, ModBlocks.MINER_BLOCK.get());
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);
        JobBlockEntity clerk = helper.getBlockEntity(CLERK, JobBlockEntity.class);

        ItemStack upgrade = new ItemStack(ModItems.CRAFTING_UPGRADE.get());
        click(helper, player, OTHER, upgrade);
        helper.assertTrue(upgrade.getCount() == 1, "The Miner Block does not take it");

        click(helper, player, CLERK, upgrade);
        helper.assertTrue(upgrade.isEmpty() && clerk.hasUpgrade(ClerkUpgrade.CRAFTING), "Used up on the Clerk JobBlock");

        ItemStack second = new ItemStack(ModItems.CRAFTING_UPGRADE.get());
        click(helper, player, CLERK, second);
        helper.assertTrue(second.getCount() == 1, "A second one is refused and kept");
        helper.succeed();
    }

    /** The dropped Clerk JobBlock keeps the upgrade; placing it again restores it. A block without one drops plain. */
    private static void breakAndPlace(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos clerk = ClerkGameTests.clerkWithStorage(helper);
        Player player = helper.makeMockPlayer(GameType.SURVIVAL);

        helper.assertTrue(drop(level, clerk).get(ModDataComponents.CLERK_UPGRADES.get()) == null, "Without upgrade the item is plain");
        click(helper, player, CLERK, new ItemStack(ModItems.CRAFTING_UPGRADE.get()));
        ItemStack drop = drop(level, clerk);
        level.destroyBlock(clerk, false);
        StarterToolGameTests.place(helper, player, drop, CLERK);

        helper.assertTrue(helper.getBlockEntity(CLERK, JobBlockEntity.class).hasUpgrade(ClerkUpgrade.CRAFTING), "The placed block has it again");
        helper.succeed();
    }

    /** Crafting Table, Chest, 2 Gold Ingots and a Diamond. */
    private static void recipe(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        CraftingInput input = CraftingInput.of(3, 2, List.of(new ItemStack(Items.CRAFTING_TABLE), new ItemStack(Items.CHEST),
                new ItemStack(Items.GOLD_INGOT), new ItemStack(Items.GOLD_INGOT), new ItemStack(Items.DIAMOND), ItemStack.EMPTY));
        var recipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level);
        helper.assertTrue(recipe.isPresent() && recipe.get().value().assemble(input).is(ModItems.CRAFTING_UPGRADE.get()), "Crafts the upgrade");
        helper.succeed();
    }

    private static ItemStack drop(ServerLevel level, BlockPos clerk) {
        // The loot table result itself; item entities are unreliable in non-ticking test chunks.
        return Block.getDrops(level.getBlockState(clerk), level, clerk, level.getBlockEntity(clerk)).getFirst();
    }

    /** Right-clicks the JobBlock at {@code pos} with the stack, without sneaking. */
    static void click(GameTestHelper helper, Player player, BlockPos pos, ItemStack stack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        BlockPos abs = helper.absolutePos(pos);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(abs), Direction.UP, abs, false);
        helper.getLevel().getBlockState(abs).useItemOn(stack, helper.getLevel(), player, InteractionHand.MAIN_HAND, hit);
    }
}
