package com.gilfort.civmod.gametest;

import java.util.UUID;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.origin.Rescuer;
import com.gilfort.civmod.ownership.PlacementGuard;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the placement rule (spec #490, ticket #493; vault {@code Systems/Settlement.md}, decisions of 2026-12-11): a
 * stranger cannot place a JobBlock into the reach or the exclusion zone of a settlement, and cannot revive a settlement in its days
 * of grace with a Center Block. The tests that place an item go through the real placement, the others ask {@link PlacementGuard}
 * with a settlement data of their own, where no neighbouring test settlement can reach.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class OwnershipPlacementGameTests {

    private static final String REFUSED_KEY = "civmod.ownership.refused";
    /** Out of the reach of a Center Block (25), inside its exclusion zone (75). */
    private static final int ZONE_DISTANCE = 50;

    private OwnershipPlacementGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "ownership_placement_stranger_refused_in_reach", OwnershipPlacementGameTests::strangerRefusedInReach);
            TestFunctions.register(helper, "ownership_placement_stranger_refused_in_the_zone", OwnershipPlacementGameTests::strangerRefusedInTheZone);
            TestFunctions.register(helper, "ownership_placement_member_places", OwnershipPlacementGameTests::memberPlaces);
            TestFunctions.register(helper, "ownership_placement_open_settlement_accepts_everybody", OwnershipPlacementGameTests::openAcceptsEverybody);
            TestFunctions.register(helper, "ownership_placement_operator_and_fake_player_place", OwnershipPlacementGameTests::operatorAndFakePlayerPlace);
            TestFunctions.register(helper, "ownership_placement_stranger_cannot_revive_in_grace", OwnershipPlacementGameTests::strangerCannotRevive);
            TestFunctions.register(helper, "ownership_placement_member_revives_in_grace", OwnershipPlacementGameTests::memberRevives);
            TestFunctions.register(helper, "ownership_placement_new_settlement_outside_every_zone", OwnershipPlacementGameTests::foundsOutsideEveryZone);
            TestFunctions.register(helper, "ownership_placement_outside_the_zone_is_free", OwnershipPlacementGameTests::outsideTheZoneIsFree);
        });
    }

    // ---------------------------------------------------------------- fixtures

    /** A settlement of the test with its Center Block in the world, and the spot of a placement {@code distance} blocks away. */
    private record Site(ServerLevel level, Settlement settlement, BlockPos center) {

        BlockPos spot(int distance) {
            return center.offset(distance, 0, 0);
        }
    }

    private static Site site(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(2, 6, 2));
        TestSettlements.centerAt(level, center);
        return new Site(level, SettlementData.get(level).settlementAt(center).orElseThrow(), center);
    }

    private static void foundedBy(ServerLevel level, Settlement settlement, ServerPlayer founder) {
        SettlementData.get(level).updateOrigins(settlement,
                origins -> origins.withFounder(new Rescuer(founder.getUUID(), founder.getName().getString(), 0L)));
    }

    /** The player puts the item down on a stone block below the spot, the way a click on the floor does. */
    private static InteractionResult place(ServerLevel level, ServerPlayer player, Item item, BlockPos spot) {
        level.setBlock(spot.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(spot, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        ItemStack held = new ItemStack(item);
        return held.useOn(new UseOnContext(level, player, InteractionHand.MAIN_HAND, held,
                new BlockHitResult(Vec3.atCenterOf(spot.below()), Direction.UP, spot.below(), false)));
    }

    private static void assertRefused(GameTestHelper helper, OwnershipPlayer player, ServerPlayer founder) {
        helper.assertTrue(player.overlays().size() == 1, "One action bar message: " + player.overlays());
        helper.assertTrue(player.overlays().get(0).getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(REFUSED_KEY) && contents.getArgs()[0].equals(founder.getName().getString()),
                "It says whose settlement it is: " + player.overlays());
    }

    private static Settlement found(SettlementData data, int x, ServerPlayer founder) {
        BlockPos at = new BlockPos(x, 64, 0);
        Settlement settlement = SettlementManager.placeCenter(data, at, ModJobs.ADMINISTRATOR.get(), 1, Races.HUMAN, 0L,
                RandomSource.create(0L), SettlementManager.Listener.NONE).settlement().orElseThrow();
        data.updateOrigins(settlement, origins -> origins.withFounder(new Rescuer(founder.getUUID(), founder.getName().getString(), 0L)));
        return settlement;
    }

    private static boolean mayPlace(GameTestHelper helper, SettlementData data, int x, boolean center, ServerPlayer player) {
        return PlacementGuard.mayPlace(helper.getLevel(), data, new BlockPos(x, 64, 0), center, player);
    }

    // ---------------------------------------------------------------- the real placement

    /** A stranger cannot put a JobBlock into the reach of the settlement: the block is not placed, the item stays, the stranger is told. */
    private static void strangerRefusedInReach(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        foundedBy(site.level(), site.settlement(), founder);
        BlockPos spot = site.spot(10);
        int blocks = site.settlement().blocks().size();

        InteractionResult result = place(site.level(), stranger, ModItems.LUMBERJACK_BLOCK.get(), spot);

        helper.assertTrue(!result.consumesAction(), "The placement fails: " + result);
        helper.assertTrue(site.level().getBlockState(spot).isAir(), "No block stands there: " + site.level().getBlockState(spot));
        helper.assertTrue(site.settlement().blocks().size() == blocks, "The settlement did not grow");
        assertRefused(helper, stranger, founder);
        helper.succeed();
    }

    /** A founder and a team mate place a JobBlock into their settlement as before: it joins, and nobody is told off. */
    private static void memberPlaces(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer mate = OwnershipPlayer.of(helper, "mate");
        foundedBy(site.level(), site.settlement(), founder);
        PlayerTeam ours = site.level().getScoreboard().addPlayerTeam("place_" + UUID.randomUUID().toString().substring(0, 8));
        site.level().getScoreboard().addPlayerToTeam(founder.getScoreboardName(), ours);
        site.level().getScoreboard().addPlayerToTeam(mate.getScoreboardName(), ours);

        helper.assertTrue(place(site.level(), founder, ModItems.LUMBERJACK_BLOCK.get(), site.spot(10)).consumesAction(), "The founder places");
        helper.assertTrue(place(site.level(), mate, ModItems.LUMBERJACK_BLOCK.get(), site.spot(12)).consumesAction(), "A team mate places");

        helper.assertTrue(site.level().getBlockState(site.spot(10)).is(ModBlocks.LUMBERJACK_BLOCK.get()), "The founder's block stands");
        helper.assertTrue(site.level().getBlockState(site.spot(12)).is(ModBlocks.LUMBERJACK_BLOCK.get()), "The mate's block stands");
        helper.assertTrue(SettlementData.get(site.level()).settlementAt(site.spot(10)).filter(site.settlement()::equals).isPresent(),
                "It joined the settlement");
        helper.assertTrue(founder.overlays().stream().noneMatch(OwnershipPlacementGameTests::isRefusal)
                && mate.overlays().stream().noneMatch(OwnershipPlacementGameTests::isRefusal), "Nobody is refused");
        site.level().getScoreboard().removePlayerTeam(ours);
        helper.succeed();
    }

    private static boolean isRefusal(net.minecraft.network.chat.Component message) {
        return message.getContents() instanceof TranslatableContents contents && contents.getKey().equals(REFUSED_KEY);
    }

    /** A settlement without a founder accepts everybody, as today. */
    private static void openAcceptsEverybody(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer anyone = OwnershipPlayer.of(helper, "anyone");

        helper.assertTrue(site.settlement().origins().founder().isEmpty(), "Nobody founded it");
        helper.assertTrue(place(site.level(), anyone, ModItems.LUMBERJACK_BLOCK.get(), site.spot(10)).consumesAction(), "Anyone places");
        helper.assertTrue(site.level().getBlockState(site.spot(10)).is(ModBlocks.LUMBERJACK_BLOCK.get()), "The block stands");
        helper.assertTrue(anyone.overlays().stream().noneMatch(OwnershipPlacementGameTests::isRefusal), "Nobody is refused");
        helper.succeed();
    }

    /** A stranger cannot revive a settlement in its days of grace by placing a Center Block; the settlement stays centerless. */
    private static void strangerCannotRevive(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        foundedBy(site.level(), site.settlement(), founder);
        site.level().setBlock(site.center(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        helper.assertTrue(!site.settlement().hasCenter() && site.settlement().centerGrace().isPresent(), "The settlement is in its days of grace");
        BlockPos spot = site.spot(5);

        InteractionResult result = place(site.level(), stranger, ModItems.HUMAN_CENTER_BLOCK.get(), spot);

        helper.assertTrue(!result.consumesAction(), "The placement fails: " + result);
        helper.assertTrue(site.level().getBlockState(spot).isAir(), "No Center Block stands there");
        helper.assertTrue(!site.settlement().hasCenter() && site.settlement().centerGrace().isPresent(), "It is not revived");
        assertRefused(helper, stranger, founder);
        helper.succeed();
    }

    /** The founder revives the settlement in its days of grace, as today. */
    private static void memberRevives(GameTestHelper helper) {
        Site site = site(helper);
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        foundedBy(site.level(), site.settlement(), founder);
        site.level().setBlock(site.center(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        helper.assertTrue(site.settlement().centerGrace().isPresent(), "The settlement is in its days of grace");

        helper.assertTrue(place(site.level(), founder, ModItems.HUMAN_CENTER_BLOCK.get(), site.spot(5)).consumesAction(), "The founder places");

        helper.assertTrue(site.settlement().hasCenter() && site.settlement().centerGrace().isEmpty(), "The settlement is revived");
        helper.assertTrue(founder.overlays().stream().noneMatch(OwnershipPlacementGameTests::isRefusal), "Nobody is refused");
        helper.succeed();
    }

    /** A stranger founds a settlement where no exclusion zone is: the Center Block stands and founds a settlement. */
    private static void foundsOutsideEveryZone(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "newcomer");
        BlockPos spot = helper.absolutePos(new BlockPos(2, 6, 2));
        SettlementData data = SettlementData.get(level);
        helper.assertTrue(SettlementManager.wouldFound(data, spot), "No zone covers the spot");

        helper.assertTrue(place(level, stranger, ModItems.HUMAN_CENTER_BLOCK.get(), spot).consumesAction(), "The newcomer places");

        helper.assertTrue(data.settlementAt(spot).filter(Settlement::hasCenter).isPresent(), "A settlement stands around the Center Block");
        helper.assertTrue(stranger.overlays().stream().noneMatch(OwnershipPlacementGameTests::isRefusal), "Nobody is refused");
        helper.succeed();
    }

    // ---------------------------------------------------------------- the rule, in a settlement data of its own

    /** A stranger cannot place a JobBlock anywhere in the exclusion zone, also where the Center Block does not reach. */
    private static void strangerRefusedInTheZone(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        found(data, 0, founder);

        helper.assertTrue(!mayPlace(helper, data, ZONE_DISTANCE, false, stranger), "Refused out of reach, inside the zone");
        helper.assertTrue(!mayPlace(helper, data, 75, false, stranger), "Refused at the edge of the zone");
        assertRefused(helper, stranger, founder, 2);
        helper.succeed();
    }

    /** An operator and a fake player place into the settlement of somebody else. */
    private static void operatorAndFakePlayerPlace(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        found(data, 0, OwnershipPlayer.of(helper, "founder"));
        OwnershipPlayer operator = OwnershipPlayer.of(helper, "op", GameType.SURVIVAL, true);

        helper.assertTrue(mayPlace(helper, data, 10, false, operator), "An operator places in reach");
        helper.assertTrue(mayPlace(helper, data, ZONE_DISTANCE, false, FakePlayerFactory.getMinecraft(helper.getLevel())),
                "A fake player places in the zone");
        helper.assertTrue(operator.overlays().isEmpty(), "Nobody is told off");
        helper.succeed();
    }

    /** Outside every exclusion zone a stranger places JobBlocks (unsettled, as today) and Center Blocks (founding), nobody is told off. */
    private static void outsideTheZoneIsFree(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        found(data, 0, OwnershipPlayer.of(helper, "founder"));

        helper.assertTrue(mayPlace(helper, data, 76, true, stranger), "A Center Block founds a new settlement just outside the zone");
        helper.assertTrue(mayPlace(helper, data, 200, false, stranger), "A JobBlock far away is unsettled and free");
        helper.assertTrue(stranger.overlays().isEmpty(), "Nobody is told off");
        helper.succeed();
    }

    private static void assertRefused(GameTestHelper helper, OwnershipPlayer player, ServerPlayer founder, int times) {
        helper.assertTrue(player.overlays().size() == times, times + " action bar messages: " + player.overlays());
        helper.assertTrue(player.overlays().stream().allMatch(message -> message.getContents() instanceof TranslatableContents contents
                && contents.getKey().equals(REFUSED_KEY) && contents.getArgs()[0].equals(founder.getName().getString())),
                "It says whose settlement it is: " + player.overlays());
    }
}
