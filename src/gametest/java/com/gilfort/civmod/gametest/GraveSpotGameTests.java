package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.item.ScrollBinding;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModDataComponents;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.GraveSpots;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.JobPointsDisplay;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;
import com.gilfort.civmod.settlement.WorkPoint;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the grave spots of a Mortuary (vault {@code Jobs/Undertaker.md}, spec #400, ticket #405): setting and
 * removing them with the Scroll of Assignment, the limit of 8, containers that keep their meaning, what the scroll shows and
 * what is saved.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GraveSpotGameTests {

    private static final BlockPos MORTUARY = new BlockPos(1, 1, 1);
    private static final BlockPos DATA_MORTUARY = new BlockPos(0, 64, 0);

    private GraveSpotGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "grave_spot_set_and_remove", GraveSpotGameTests::setAndRemove);
            register(helper, "grave_spot_refusals", GraveSpotGameTests::refusals);
            register(helper, "grave_spot_limit", GraveSpotGameTests::limit);
            register(helper, "grave_spot_scroll_click", GraveSpotGameTests::scrollClick);
            register(helper, "grave_spot_container_keeps_meaning", GraveSpotGameTests::containerKeepsMeaning);
            register(helper, "grave_spot_display", GraveSpotGameTests::display);
            register(helper, "grave_spot_saved", GraveSpotGameTests::saved);
            register(helper, "grave_spot_taken_api", GraveSpotGameTests::takenApi);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** A Mortuary in bare settlement data (no world), the place for the rules that need none. */
    private static SettlementData dataWithMortuary() {
        SettlementData data = new SettlementData();
        TestSettlements.place(data, DATA_MORTUARY, ModJobs.UNDERTAKER.get(), 1);
        return data;
    }

    private static SettlementBlock mortuaryOf(SettlementData data) {
        return blockOf(data);
    }

    private static SettlementBlock blockOf(SettlementData data) {
        return data.settlementAt(DATA_MORTUARY).flatMap(settlement -> settlement.block(DATA_MORTUARY)).orElseThrow();
    }

    private static BlockPos spot(int number) {
        return DATA_MORTUARY.offset(2 + number, 0, 3);
    }

    /** A stone floor and a Mortuary in a new settlement; returns the absolute Mortuary position. */
    private static BlockPos mortuary(GameTestHelper helper) {
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
        TestSettlements.setBlock(helper, MORTUARY, ModBlocks.MORTUARY.get());
        return helper.absolutePos(MORTUARY);
    }

    private static List<WorkPoint> spots(GameTestHelper helper, BlockPos mortuary) {
        return JobBlockSite.blockAt(helper.getLevel(), mortuary).orElseThrow().workPoints();
    }

    private static List<String> keys(List<Component> messages) {
        return messages.stream().map(message -> message.getContents() instanceof TranslatableContents contents ? contents.getKey() : "").toList();
    }

    private static UseOnContext click(ServerLevel level, ServerPlayer player, ItemStack scroll, BlockPos at) {
        return new UseOnContext(level, player, InteractionHand.MAIN_HAND, scroll, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
    }

    private static ItemStack scrollBoundTo(BlockPos mortuary) {
        ItemStack scroll = new ItemStack(ModItems.SCROLL_OF_ASSIGNMENT.get());
        scroll.set(ModDataComponents.SCROLL_BINDING.get(), ScrollBinding.jobBlock(mortuary, "Undertaker"));
        return scroll;
    }

    // ---------------------------------------------------------------- setting and removing

    /** A click sets a spot with the facing of the click, a second click on it removes only that spot. */
    private static void setAndRemove(GameTestHelper helper) {
        SettlementData data = dataWithMortuary();
        SettlementBlock mortuary = mortuaryOf(data);
        helper.assertTrue(GraveSpots.isMortuary(mortuary), "The Undertaker's block is a Mortuary");
        helper.assertTrue(GraveSpots.toggle(data, DATA_MORTUARY, spot(0), true, Direction.EAST) == GraveSpots.Toggle.ADDED, "First spot is set");
        helper.assertTrue(GraveSpots.toggle(data, DATA_MORTUARY, spot(1), true, Direction.WEST) == GraveSpots.Toggle.ADDED, "Second spot is set");
        helper.assertTrue(mortuary.workPoints().equals(List.of(new WorkPoint(spot(0), Direction.EAST), new WorkPoint(spot(1), Direction.WEST))),
                "Both spots keep position and facing, in click order: " + mortuary.workPoints());
        helper.assertTrue(GraveSpots.toggle(data, DATA_MORTUARY, spot(0), true, Direction.SOUTH) == GraveSpots.Toggle.REMOVED,
                "A second click removes the spot, whatever the facing of that click");
        helper.assertTrue(mortuary.workPoints().equals(List.of(new WorkPoint(spot(1), Direction.WEST))), "Only the clicked spot is gone");
        helper.assertTrue(GraveSpots.gravestoneAt(new WorkPoint(spot(1), Direction.WEST)).equals(spot(1).above()),
                "The Gravestone goes into the free block above the clicked block");
        helper.succeed();
    }

    /** No Mortuary, outside the border and no place to stand are refused and change nothing. */
    private static void refusals(GameTestHelper helper) {
        SettlementData data = dataWithMortuary();
        helper.assertTrue(GraveSpots.toggle(data, DATA_MORTUARY, DATA_MORTUARY.offset(60, 0, 0), true, Direction.NORTH) == GraveSpots.Toggle.OUTSIDE,
                "A block outside the settlement is no spot");
        helper.assertTrue(GraveSpots.toggle(data, DATA_MORTUARY, spot(0), false, Direction.NORTH) == GraveSpots.Toggle.NOT_STANDABLE,
                "A block without a place to stand is no spot");
        helper.assertTrue(GraveSpots.toggle(data, new BlockPos(90, 64, 90), spot(0), true, Direction.NORTH) == GraveSpots.Toggle.NO_MORTUARY,
                "Not a JobBlock at all");
        helper.assertTrue(mortuaryOf(data).workPoints().isEmpty(), "Nothing was set");

        SettlementData other = new SettlementData();
        TestSettlements.place(other, DATA_MORTUARY, ModJobs.GUARD.get(), 1);
        helper.assertTrue(GraveSpots.toggle(other, DATA_MORTUARY, spot(0), true, Direction.NORTH) == GraveSpots.Toggle.NO_MORTUARY,
                "A Guard Post is no Mortuary");
        helper.succeed();
    }

    /** At most 8 open spots; the ninth is refused, a full Mortuary still removes one. */
    private static void limit(GameTestHelper helper) {
        SettlementData data = dataWithMortuary();
        SettlementBlock mortuary = mortuaryOf(data);
        for (int i = 0; i < GraveSpots.MAX_SPOTS; i++) {
            helper.assertTrue(GraveSpots.toggle(data, DATA_MORTUARY, spot(i), true, Direction.NORTH) == GraveSpots.Toggle.ADDED, "Spot " + (i + 1) + " fits");
        }
        helper.assertTrue(GraveSpots.MAX_SPOTS == 8 && mortuary.workPoints().size() == 8, "Eight spots");
        helper.assertTrue(GraveSpots.toggle(data, DATA_MORTUARY, spot(8), true, Direction.NORTH) == GraveSpots.Toggle.TOO_MANY, "A ninth is refused");
        helper.assertTrue(mortuary.workPoints().size() == 8, "Still eight");
        helper.assertTrue(GraveSpots.toggle(data, DATA_MORTUARY, spot(3), true, Direction.NORTH) == GraveSpots.Toggle.REMOVED, "A full Mortuary still removes a spot");
        helper.assertTrue(GraveSpots.toggle(data, DATA_MORTUARY, spot(8), true, Direction.NORTH) == GraveSpots.Toggle.ADDED, "Then there is room again");
        helper.succeed();
    }

    // ---------------------------------------------------------------- the scroll

    /** The real click: a spot with the facing of the player's look, a message each time, the full message at nine. */
    private static void scrollClick(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos mortuary = mortuary(helper);
        List<Component> overlay = new ArrayList<>();
        ServerPlayer player = TestPlayers.add(helper, Vec3.atBottomCenterOf(mortuary), message -> { }, overlay::add);
        try {
            // Looking west (yaw 90), the stone faces east: toward the player.
            player.setYRot(90.0F);
            ItemStack scroll = scrollBoundTo(mortuary);
            BlockPos first = helper.absolutePos(new BlockPos(4, 0, 4));
            scroll.getItem().onItemUseFirst(scroll, click(level, player, scroll, first));
            helper.assertTrue(spots(helper, mortuary).equals(List.of(new WorkPoint(first, Direction.EAST))), "Set with the facing of the click: " + spots(helper, mortuary));
            scroll.getItem().onItemUseFirst(scroll, click(level, player, scroll, first));
            helper.assertTrue(spots(helper, mortuary).isEmpty(), "The second click removes it: " + spots(helper, mortuary));

            for (int x = 3; x < 7; x++) {
                for (int z = 5; z < 7; z++) {
                    scroll.getItem().onItemUseFirst(scroll, click(level, player, scroll, helper.absolutePos(new BlockPos(x, 0, z))));
                }
            }
            helper.assertTrue(spots(helper, mortuary).size() == 8, "The full Mortuary holds eight: " + spots(helper, mortuary).size());
            scroll.getItem().onItemUseFirst(scroll, click(level, player, scroll, helper.absolutePos(new BlockPos(7, 0, 4))));
            helper.assertTrue(spots(helper, mortuary).size() == 8, "The ninth is refused");
            List<String> expected = new ArrayList<>(List.of("civmod.scroll.point.grave_spot", "civmod.scroll.point.removed"));
            for (int i = 0; i < 8; i++) {
                expected.add("civmod.scroll.point.grave_spot");
            }
            expected.add("civmod.scroll.point.too_many_grave_spots");
            helper.assertTrue(keys(overlay).equals(expected), "What the player reads: " + keys(overlay));

            scroll.getItem().onItemUseFirst(scroll, click(level, player, scroll, helper.absolutePos(new BlockPos(3, 0, 5))));
            helper.setBlock(new BlockPos(7, 1, 4), Blocks.STONE);
            scroll.getItem().onItemUseFirst(scroll, click(level, player, scroll, helper.absolutePos(new BlockPos(7, 0, 4))));
            helper.assertTrue(spots(helper, mortuary).size() == 7, "A block without room to stand is refused although there is room: " + spots(helper, mortuary).size());
        } finally {
            TestPlayers.remove(player);
        }
        helper.succeed();
    }

    /** A container keeps cycling collect inventory, drop-off inventory and nothing; it never becomes a grave spot. */
    private static void containerKeepsMeaning(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos mortuary = mortuary(helper);
        BlockPos chest = helper.absolutePos(new BlockPos(5, 1, 5));
        helper.setBlock(new BlockPos(5, 1, 5), Blocks.CHEST);
        List<Component> overlay = new ArrayList<>();
        ServerPlayer player = TestPlayers.add(helper, Vec3.atBottomCenterOf(mortuary), message -> { }, overlay::add);
        try {
            ItemStack scroll = scrollBoundTo(mortuary);
            SettlementBlock block = JobBlockSite.blockAt(level, mortuary).orElseThrow();
            scroll.getItem().onItemUseFirst(scroll, click(level, player, scroll, chest));
            helper.assertTrue(block.collect().filter(chest::equals).isPresent(), "First click: collect inventory");
            scroll.getItem().onItemUseFirst(scroll, click(level, player, scroll, chest));
            helper.assertTrue(block.dropOff().filter(chest::equals).isPresent() && block.collect().isEmpty(), "Second click: drop-off inventory");
            scroll.getItem().onItemUseFirst(scroll, click(level, player, scroll, chest));
            helper.assertTrue(block.dropOff().isEmpty() && block.collect().isEmpty(), "Third click: none");
            helper.assertTrue(block.workPoints().isEmpty(), "No grave spot came out of it");
            helper.assertTrue(keys(overlay).equals(List.of("civmod.scroll.point.collect", "civmod.scroll.point.drop_off", "civmod.scroll.point.removed")),
                    "What the player reads: " + keys(overlay));
        } finally {
            TestPlayers.remove(player);
        }
        helper.succeed();
    }

    // ---------------------------------------------------------------- display and saving

    /** What the scroll shows: the spots of a Mortuary in number order with their facing; its work list stays empty. */
    private static void display(GameTestHelper helper) {
        SettlementData data = dataWithMortuary();
        GraveSpots.toggle(data, DATA_MORTUARY, spot(0), true, Direction.EAST);
        GraveSpots.toggle(data, DATA_MORTUARY, spot(1), true, Direction.WEST);
        JobPointsDisplay.JobPoints points = JobPointsDisplay.collect(data, DATA_MORTUARY, Optional.of(DATA_MORTUARY)).get(0);
        helper.assertTrue(points.work().isEmpty(), "A Mortuary shows no work places");
        helper.assertTrue(points.guardPoints().equals(List.of(new JobPointsDisplay.GuardPoint(new WorkPoint(spot(0), Direction.EAST), false),
                new JobPointsDisplay.GuardPoint(new WorkPoint(spot(1), Direction.WEST), false))), "Numbered in order with facing: " + points.guardPoints());
        int before = data.revision();
        GraveSpots.toggle(data, DATA_MORTUARY, spot(1), true, Direction.WEST);
        helper.assertTrue(data.revision() > before, "A change sends the spots to the players holding the scroll again");
        helper.succeed();
    }

    /** Spots survive a save and load and go with the block when the Mortuary is gone. */
    private static void saved(GameTestHelper helper) {
        SettlementData data = dataWithMortuary();
        GraveSpots.toggle(data, DATA_MORTUARY, spot(0), true, Direction.SOUTH);
        GraveSpots.toggle(data, DATA_MORTUARY, spot(1), true, Direction.NORTH);
        var ops = helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE);
        SettlementData loaded = SettlementData.CODEC.parse(ops, SettlementData.CODEC.encodeStart(ops, data).getOrThrow()).getOrThrow();
        helper.assertTrue(blockOf(loaded).workPoints().equals(mortuaryOf(data).workPoints()),
                "The spots survive a save");
        helper.assertTrue(GraveSpots.openSpots(loaded, DATA_MORTUARY).size() == 2, "They are open spots after loading");
        helper.assertTrue(GraveSpots.openSpots(loaded, new BlockPos(90, 64, 90)).isEmpty(), "No Mortuary there, no spots");
        helper.succeed();
    }

    /** What the burial ticket uses: read the open spots, remove the one that got a grave, and a removed spot is gone for good. */
    private static void takenApi(GameTestHelper helper) {
        SettlementData data = dataWithMortuary();
        GraveSpots.toggle(data, DATA_MORTUARY, spot(0), true, Direction.EAST);
        GraveSpots.toggle(data, DATA_MORTUARY, spot(1), true, Direction.WEST);
        helper.assertTrue(GraveSpots.openSpots(data, DATA_MORTUARY).equals(List.of(new WorkPoint(spot(0), Direction.EAST), new WorkPoint(spot(1), Direction.WEST))),
                "Open spots in number order");
        int before = data.revision();
        helper.assertTrue(GraveSpots.remove(data, DATA_MORTUARY, spot(0)), "The taken spot is removed");
        helper.assertTrue(data.revision() > before, "The display is resent");
        helper.assertFalse(GraveSpots.remove(data, DATA_MORTUARY, spot(0)), "Removing it again does nothing");
        helper.assertFalse(GraveSpots.remove(data, new BlockPos(90, 64, 90), spot(1)), "No Mortuary, nothing to remove");
        helper.assertTrue(GraveSpots.openSpots(data, DATA_MORTUARY).equals(List.of(new WorkPoint(spot(1), Direction.WEST))), "One spot is left");
        helper.succeed();
    }
}
