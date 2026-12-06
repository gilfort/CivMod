package com.gilfort.civmod.gametest;

import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.GravestoneBlock;
import com.gilfort.civmod.block.GravestoneBlockEntity;
import com.gilfort.civmod.gametest.FletcherGameTests.Setup;
import com.gilfort.civmod.gametest.UndertakerFetchGameTests.Fixture;
import com.gilfort.civmod.logistics.ItemKey;
import com.gilfort.civmod.npc.Burial;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.DeadState;
import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the Gravestone (vault {@code Jobs/Undertaker.md}, spec #400, ticket #406): its recipe, that the Stonemason takes it as a
 * pattern, that it resists explosions and pistons, that a stone a player puts down holds nobody, and how a grave holds its dead
 * settler, survives a save and ends its entry on the record of the dead when it is broken.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GravestoneGameTests {

    private static final BlockPos AT = new BlockPos(3, 1, 6);
    private static final BlockPos NEIGHBOUR = new BlockPos(5, 1, 6);
    private static final BlockPos BLAST_AT = new BlockPos(4, 1, 6);
    private static final float BLAST_POWER = 4.0F;
    private static final float TNT_PROOF = 3_600_000.0F;
    private static final long WORK_TICKS = 4000L;
    private static final double SEARCH_RANGE = 8.0;

    private GravestoneGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "gravestone_recipe_crafts_one_from_stone_and_dirt_or_moss", GravestoneGameTests::recipe);
            TestFunctions.register(helper, "gravestone_stonemason_crafts_it_as_a_pattern", GravestoneGameTests::stonemason);
            TestFunctions.register(helper, "gravestone_resists_explosions_and_pistons", GravestoneGameTests::resists);
            TestFunctions.register(helper, "gravestone_withers_and_dragons_leave_it_alone", GravestoneGameTests::withersAndDragonsLeaveItAlone);
            TestFunctions.register(helper, "gravestone_placed_by_hand_holds_nobody", GravestoneGameTests::placedByHand);
            TestFunctions.register(helper, "gravestone_holds_the_dead_settler", GravestoneGameTests::holdsTheDead);
            TestFunctions.register(helper, "gravestone_keeps_the_dead_settler_in_a_save", GravestoneGameTests::saved);
            TestFunctions.register(helper, "gravestone_broken_grave_leaves_the_record", GravestoneGameTests::brokenGraveLeavesTheRecord);
            TestFunctions.register(helper, "gravestone_broken_grave_after_the_settlement_is_gone", GravestoneGameTests::brokenAfterTheSettlementIsGone);
        });
    }

    private static GravestoneBlockEntity entity(GameTestHelper helper, BlockPos relative) {
        helper.assertTrue(helper.getLevel().getBlockEntity(helper.absolutePos(relative)) instanceof GravestoneBlockEntity,
                "A Gravestone block entity at " + relative);
        return (GravestoneBlockEntity) helper.getLevel().getBlockEntity(helper.absolutePos(relative));
    }

    private static List<ItemStack> dropsAround(ServerLevel level, BlockPos pos) {
        return level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(SEARCH_RANGE)).stream().map(ItemEntity::getItem).toList();
    }

    /** A dead settler of a settlement, as its corpse keeps it, and a Gravestone that holds it at {@link #AT}. */
    private static FallenSettler buryAt(GameTestHelper helper, Fixture fixture, Direction facing) {
        FallenSettler dead = fixture.victim().corpse().fallen().orElseThrow();
        helper.assertTrue(Burial.bury(fixture.level(), dead.withoutGear(), fixture.mortuary(), helper.absolutePos(AT), facing), "The Gravestone is put in place");
        return dead;
    }

    // ---------------------------------------------------------------- the recipe

    /**
     * Three stone and one dirt or one moss block, in a 2x2 square, make one Gravestone; four stone, or another block in place of the
     * dirt, make nothing.
     */
    private static void recipe(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ItemStack stone = new ItemStack(Items.STONE);
        for (ItemStack other : List.of(new ItemStack(Items.DIRT), new ItemStack(Items.MOSS_BLOCK))) {
            for (CraftingInput input : List.of(CraftingInput.of(2, 2, List.of(stone, stone, stone, other)),
                    CraftingInput.of(2, 2, List.of(stone, stone, other, stone)))) {
                var recipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level);
                helper.assertTrue(recipe.isPresent() && recipe.get().value().assemble(input).is(ModItems.GRAVESTONE.get())
                        && recipe.get().value().assemble(input).getCount() == 1, "One Gravestone from stone and " + other.getItem());
            }
        }
        for (ItemStack other : List.of(stone, new ItemStack(Items.COBBLESTONE), new ItemStack(Items.GRASS_BLOCK))) {
            CraftingInput input = CraftingInput.of(2, 2, List.of(stone, stone, stone, other));
            var recipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, input, level);
            helper.assertTrue(recipe.isEmpty() || !recipe.get().value().assemble(input).is(ModItems.GRAVESTONE.get()), "Nothing from stone and " + other.getItem());
        }
        helper.succeed();
    }

    /**
     * The Stonemason accepts the Gravestone as a pattern (it lies in the stone domain), crafts it at a crafting table from three stone
     * and a dirt that the Clerk holds, and delivers it.
     */
    private static void stonemason(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Setup setup = FletcherGameTests.setup(helper, List.of(new ItemStack(Items.STONE, 3), new ItemStack(Items.DIRT)),
                List.of(new ItemStack(ModItems.GRAVESTONE.get())));
        BlockPos craft = StonemasonGameTests.masonry(helper, new BlockPos(1, 1, 5));
        helper.setBlock(new BlockPos(3, 1, 5), Blocks.STONECUTTER);
        CraftspersonGameTests.placeTable(helper, new BlockPos(6, 1, 5));
        Settler settler = FletcherGameTests.worker(helper, setup, craft, StonemasonGameTests.stonemason());
        helper.assertTrue(Patterns.setOutput(level, craft, StonemasonGameTests.stonemason(), 0, ItemKey.of(ModItems.GRAVESTONE.get())).orElseThrow().checked(),
                "The Gravestone is a checked pattern of the Stonemason");
        CraftspersonGameTests.catchUp(level, settler, WORK_TICKS);
        helper.assertTrue(FletcherGameTests.count(level, setup.clerk(), ModItems.GRAVESTONE.get()) == 1,
                "The Gravestone arrived (status " + settler.getWork().status(craft) + ")");
        helper.assertTrue(FletcherGameTests.count(level, setup.clerk(), Items.STONE) == 0 && FletcherGameTests.count(level, setup.clerk(), Items.DIRT) == 0,
                "The stone and the dirt are used up");
        FletcherGameTests.cleanUp(setup, settler);
        helper.succeed();
    }

    // ---------------------------------------------------------------- the block

    /**
     * Neither a Gravestone nor an empty one is moved by a piston or blown up: its blast resistance is that of bedrock-hard blocks and
     * a real explosion beside it removes a block of dirt and leaves the stone, with its dead settler.
     */
    private static void resists(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockState stone = ModBlocks.GRAVESTONE.get().defaultBlockState();
        helper.assertTrue(stone.getPistonPushReaction() == PushReaction.IMMOVEABLE, "No piston moves it");
        helper.assertTrue(ModBlocks.GRAVESTONE.get().getExplosionResistance() >= TNT_PROOF, "Blast resistance: " + ModBlocks.GRAVESTONE.get().getExplosionResistance());
        helper.assertTrue(stone.getDestroySpeed(level, helper.absolutePos(AT)) > 0.0F, "A player can still break it");
        helper.setBlock(AT, stone);
        helper.setBlock(NEIGHBOUR, Blocks.DIRT);
        Vec3 center = Vec3.atCenterOf(helper.absolutePos(BLAST_AT));
        level.explode(null, center.x, center.y, center.z, BLAST_POWER, Level.ExplosionInteraction.TNT);
        helper.assertTrue(level.getBlockState(helper.absolutePos(NEIGHBOUR)).isAir(), "The explosion destroys dirt next to it");
        helper.assertTrue(level.getBlockState(helper.absolutePos(AT)).is(ModBlocks.GRAVESTONE.get()), "The Gravestone stands");
        helper.succeed();
    }

    /** The Wither and the Ender Dragon break blocks that explosions leave alone, unless the block is on their lists: only a player breaks a Gravestone. */
    private static void withersAndDragonsLeaveItAlone(GameTestHelper helper) {
        BlockState stone = ModBlocks.GRAVESTONE.get().defaultBlockState();
        helper.assertTrue(stone.is(BlockTags.WITHER_IMMUNE), "The Wither cannot break it");
        helper.assertTrue(stone.is(BlockTags.DRAGON_IMMUNE), "The Ender Dragon cannot break it");
        helper.succeed();
    }

    /**
     * A player puts a Gravestone down like any block: it holds nobody and no grave is on any record. Broken, it drops the plain item,
     * and the item carries nobody either.
     */
    private static void placedByHand(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 8; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        ServerPlayer player = TestPlayers.add(helper, Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 1, 2))));
        BlockPos floor = helper.absolutePos(AT.below());
        ItemStack held = new ItemStack(ModItems.GRAVESTONE.get());
        InteractionResult placed = held.useOn(new UseOnContext(level, player, InteractionHand.MAIN_HAND, held,
                new BlockHitResult(Vec3.atCenterOf(floor), Direction.UP, floor, false)));
        helper.assertTrue(placed.consumesAction(), "The player puts the Gravestone down: " + placed);
        BlockState state = level.getBlockState(helper.absolutePos(AT));
        helper.assertTrue(state.is(ModBlocks.GRAVESTONE.get()), "It stands there: " + state);
        helper.assertTrue(state.getValue(GravestoneBlock.FACING) == player.getDirection().getOpposite(), "It faces the player: " + state);
        helper.assertTrue(entity(helper, AT).grave().isEmpty(), "It holds nobody");
        level.destroyBlock(helper.absolutePos(AT), true);
        helper.assertTrue(level.getBlockState(helper.absolutePos(AT)).isAir(), "The player breaks it");
        List<ItemStack> drops = dropsAround(level, helper.absolutePos(AT));
        helper.assertTrue(drops.size() == 1 && drops.getFirst().is(ModItems.GRAVESTONE.get()) && drops.getFirst().getComponentsPatch().isEmpty(),
                "It drops the plain item: " + drops);
        TestPlayers.remove(player);
        helper.succeed();
    }

    // ---------------------------------------------------------------- the grave

    /**
     * A grave holds the dead settler without its gear, the record of the dead lists it as a grave at the position of the stone, and
     * breaking it drops the plain item with nobody in it.
     */
    private static void holdsTheDead(GameTestHelper helper) {
        Fixture fixture = UndertakerFetchGameTests.fixture(helper, UndertakerFetchGameTests.NEAR, 0);
        ServerLevel level = fixture.level();
        FallenSettler dead = buryAt(helper, fixture, Direction.EAST);
        BlockPos at = helper.absolutePos(AT);
        helper.assertTrue(level.getBlockState(at).getValue(GravestoneBlock.FACING) == Direction.EAST, "It faces east as asked");
        FallenSettler held = entity(helper, AT).grave().orElseThrow(() -> helper.assertionException("It holds the dead settler"));
        helper.assertTrue(held.settlerId().equals(dead.settlerId()) && held.deathDay() == dead.deathDay(), "It holds the right one");
        helper.assertTrue(held.gear(level).stream().allMatch(ItemStack::isEmpty), "Without its gear: " + held.gear(level));
        helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.GRAVE && entry.pos().equals(at) && entry.claim().isEmpty()).isPresent(),
                "A grave on the record at the position of the stone: " + fixture.entry());
        level.destroyBlock(at, true);
        List<ItemStack> drops = dropsAround(level, at);
        helper.assertTrue(drops.stream().anyMatch(drop -> drop.is(ModItems.GRAVESTONE.get()) && drop.getComponentsPatch().isEmpty()),
                "The item that drops carries nobody: " + drops);
        fixture.cleanUp(helper);
    }

    /** The dead settler survives a save and a load of the block entity, and a Gravestone that holds nobody stays empty. */
    private static void saved(GameTestHelper helper) {
        Fixture fixture = UndertakerFetchGameTests.fixture(helper, UndertakerFetchGameTests.NEAR, 0);
        ServerLevel level = fixture.level();
        FallenSettler dead = buryAt(helper, fixture, Direction.WEST);
        GravestoneBlockEntity before = entity(helper, AT);
        CompoundTag tag = before.saveWithoutMetadata(level.registryAccess());
        GravestoneBlockEntity after = new GravestoneBlockEntity(before.getBlockPos(), before.getBlockState());
        after.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), tag));
        FallenSettler loaded = after.grave().orElseThrow(() -> helper.assertionException("The grave holds the dead settler after the load"));
        helper.assertTrue(loaded.settlerId().equals(dead.settlerId()) && loaded.savedSettler().equals(before.grave().orElseThrow().savedSettler())
                && loaded.settlementId() == dead.settlementId() && loaded.deathDay() == dead.deathDay() && loaded.jobs().equals(dead.jobs()),
                "It is the same dead settler: " + loaded);
        GravestoneBlockEntity empty = new GravestoneBlockEntity(before.getBlockPos().above(), before.getBlockState());
        GravestoneBlockEntity emptyAfter = new GravestoneBlockEntity(before.getBlockPos().above(), before.getBlockState());
        emptyAfter.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), empty.saveWithoutMetadata(level.registryAccess())));
        helper.assertTrue(emptyAfter.grave().isEmpty(), "A Gravestone that holds nobody stays empty");
        fixture.cleanUp(helper);
    }

    /** Breaking the grave loses the settler: its entry leaves the record of the dead. */
    private static void brokenGraveLeavesTheRecord(GameTestHelper helper) {
        Fixture fixture = UndertakerFetchGameTests.fixture(helper, UndertakerFetchGameTests.NEAR, 0);
        buryAt(helper, fixture, Direction.NORTH);
        helper.assertTrue(fixture.entry().filter(entry -> entry.state() == DeadState.GRAVE).isPresent(), "A grave on the record: " + fixture.entry());
        fixture.level().destroyBlock(helper.absolutePos(AT), false);
        helper.assertTrue(fixture.entry().isEmpty(), "Off the record once the grave is broken: " + fixture.entry());
        fixture.cleanUp(helper);
    }

    /** A grave outlives its settlement: breaking it afterwards works and changes nothing else. */
    private static void brokenAfterTheSettlementIsGone(GameTestHelper helper) {
        Fixture fixture = UndertakerFetchGameTests.fixture(helper, UndertakerFetchGameTests.NEAR, 0);
        ServerLevel level = fixture.level();
        buryAt(helper, fixture, Direction.NORTH);
        TestSettlements.dissolve(level, fixture.settlement());
        helper.assertTrue(level.getBlockState(helper.absolutePos(AT)).is(ModBlocks.GRAVESTONE.get()), "The Gravestone outlives the settlement");
        helper.assertTrue(entity(helper, AT).grave().isPresent(), "It still holds the dead settler");
        level.destroyBlock(helper.absolutePos(AT), false);
        helper.assertTrue(level.getBlockState(helper.absolutePos(AT)).isAir(), "It can be broken");
        fixture.cleanUp(helper);
    }

}
