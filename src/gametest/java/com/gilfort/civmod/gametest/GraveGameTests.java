package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.GravestoneBlockEntity;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.gametest.UndertakerFetchGameTests.Fixture;
import com.gilfort.civmod.npc.Burial;
import com.gilfort.civmod.npc.CorpseRules;
import com.gilfort.civmod.npc.FallenSettler;
import com.gilfort.civmod.npc.GraveReading;
import com.gilfort.civmod.npc.Graves;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.GraveSpots;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;
import com.gilfort.civmod.settlement.WorkPoint;

import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of the grave for the player (vault {@code Jobs/Undertaker.md}, spec #400, ticket #407): what the screen reads out, the
 * revival with a right click, breaking the stone, and the end of the window, which turns the grave into a memorial.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GraveGameTests {

    private static final String REVIVED_LINE = "civmod.settler.revived";
    private static final String EXPIRED_LINE = "civmod.settler.grave_expired";
    private static final String NEAR_DEATH_TYPE = "near_death";
    private static final BlockPos AT = new BlockPos(3, 1, 6);
    private static final BlockPos FAR_AWAY = new BlockPos(100_000, 64, 100_000);
    private static final int OPEN_SPOTS_AT_MOST = GraveSpots.MAX_SPOTS;
    private static final double SEARCH_RANGE = 8.0;
    private static final long CAUSE_DAY = 7L;

    private GraveGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "grave_revive_with_a_totem_brings_the_settler_back", GraveGameTests::revives);
            TestFunctions.register(helper, "grave_revive_gives_the_spot_back", GraveGameTests::givesTheSpotBack);
            TestFunctions.register(helper, "grave_revive_drops_the_spot_when_the_mortuary_is_full", GraveGameTests::dropsTheSpotWhenFull);
            TestFunctions.register(helper, "grave_revive_after_the_mortuary_is_gone", GraveGameTests::afterTheMortuaryIsGone);
            TestFunctions.register(helper, "grave_revive_after_the_settlement_is_gone", GraveGameTests::afterTheSettlementIsGone);
            TestFunctions.register(helper, "grave_revive_needs_a_revival_item_and_a_settler", GraveGameTests::needsAnItemAndASettler);
            TestFunctions.register(helper, "grave_revive_not_after_the_window", GraveGameTests::notAfterTheWindow);
            TestFunctions.register(helper, "grave_screen_reads_the_grave", GraveGameTests::screenReads);
            TestFunctions.register(helper, "grave_screen_reads_a_memorial", GraveGameTests::screenReadsAMemorial);
            TestFunctions.register(helper, "grave_screen_opens_without_a_revival_item", GraveGameTests::screenOpens);
            TestFunctions.register(helper, "grave_break_loses_the_settler", GraveGameTests::breakLosesTheSettler);
            TestFunctions.register(helper, "grave_window_over_makes_a_memorial", GraveGameTests::windowOver);
            TestFunctions.register(helper, "grave_window_over_also_when_unloaded", GraveGameTests::windowOverWhenUnloaded);
            TestFunctions.register(helper, "grave_window_over_makes_the_memorial_when_read", GraveGameTests::memorialIsMadeWhenRead);
        });
    }

    // ---------------------------------------------------------------- fixtures

    private static Fixture fixture(GameTestHelper helper) {
        Fixture fixture = UndertakerFetchGameTests.fixture(helper, UndertakerFetchGameTests.NEAR, 0);
        fixture.player().setGameMode(GameType.SURVIVAL);
        return fixture;
    }

    /** The dead settler of the fixture lies in a grave at {@link #AT}, as the Undertaker leaves it, without gear. */
    private static FallenSettler bury(GameTestHelper helper, Fixture fixture) {
        FallenSettler dead = fixture.victim().corpse().fallen().orElseThrow();
        helper.assertTrue(dead.gear(fixture.level()).stream().anyMatch(stack -> !stack.isEmpty()), "The settler had gear before the burial");
        helper.assertTrue(Burial.bury(fixture.level(), dead.withoutGear(), fixture.mortuary(), helper.absolutePos(AT), Direction.EAST),
                "The Gravestone is put in place");
        // The Undertaker took the corpse away before it buried the settler.
        fixture.victim().corpse().discard();
        return dead;
    }

    private static BlockPos stone(GameTestHelper helper) {
        return helper.absolutePos(AT);
    }

    private static InteractionResult rightClick(GameTestHelper helper, ServerPlayer player, ItemStack held) {
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        BlockPos stone = stone(helper);
        // The block only: the click without an item would send the screen to a test player that has no connection for it.
        return helper.getLevel().getBlockState(stone).useItemOn(held, helper.getLevel(), player, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(stone), Direction.UP, stone, false));
    }

    private static ItemStack totem() {
        return new ItemStack(Items.TOTEM_OF_UNDYING);
    }

    private static List<ItemStack> dropsAround(ServerLevel level, BlockPos pos) {
        return level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(SEARCH_RANGE)).stream().map(ItemEntity::getItem).toList();
    }

    private static Settler living(GameTestHelper helper, Fixture fixture) {
        return fixture.living().orElseThrow(() -> helper.assertionException("The settler lives again"));
    }

    private static void assertSurvives(GameTestHelper helper, Fixture fixture) {
        helper.assertTrue(fixture.level().getBlockState(stone(helper)).is(ModBlocks.GRAVESTONE.get()), "The Gravestone stands");
        helper.assertTrue(fixture.living().isEmpty(), "Nobody was revived");
    }

    private static void moveClockPastTheWindow(ServerLevel level, long clockBefore) {
        UndertakerFetchGameTests.setClock(level, clockBefore + (CorpseRules.get().windowDays() + 2L) * DayClock.DAY_TICKS);
    }

    // ---------------------------------------------------------------- revival

    /**
     * A right click with a Totem brings the settler back where the stone stood: 1 health, its name, skills and diary, plus a diary entry
     * that names the player, and nothing of its former gear. The Totem is used up, the Gravestone is gone without a drop, the dead
     * settler is off the record, and the players near it read who brought it back.
     */
    private static void revives(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        bury(helper, fixture);
        fixture.heard().clear();

        InteractionResult result = rightClick(helper, fixture.player(), totem());

        helper.assertTrue(result.consumesAction(), "The click is taken: " + result);
        helper.assertTrue(level.getBlockState(stone(helper)).isAir(), "The Gravestone is gone");
        helper.assertTrue(dropsAround(level, stone(helper)).stream().noneMatch(stack -> stack.is(ModItems.GRAVESTONE.get())), "It drops nothing");
        Settler revived = living(helper, fixture);
        helper.assertTrue(revived.position().equals(Vec3.atBottomCenterOf(stone(helper))), "It stands where the stone was: " + revived.position());
        helper.assertTrue(revived.getHealth() == 1.0F, "1 health: " + revived.getHealth());
        helper.assertTrue(revived.getInventory().getItems().stream().allMatch(ItemStack::isEmpty), "Without its former gear: " + revived.getInventory().getItems());
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(stone(helper)).inflate(SEARCH_RANGE)).isEmpty(), "No gear on the ground");
        List<DiaryEntry> diary = new ArrayList<>(fixture.victim().diary());
        diary.add(new DiaryEntry(CivMod.id(NEAR_DEATH_TYPE), List.of(fixture.player().getName().getString()), Optional.of(1L)));
        helper.assertTrue(revived.getPast().chronicle().entries().equals(diary),
                "Its diary and the near-death entry that names the player: " + revived.getPast().chronicle().entries());
        helper.assertTrue(fixture.settlement().members().contains(fixture.victim().id()), "A member again");
        helper.assertTrue(fixture.entry().isEmpty(), "Off the record of the dead: " + fixture.entry());
        helper.assertTrue(fixture.player().getItemInHand(InteractionHand.MAIN_HAND).isEmpty(), "The Totem is used up");
        helper.assertTrue(UndertakerFetchGameTests.says(fixture.heard(), REVIVED_LINE), "The players near it read it: " + fixture.heard());
        revived.discard();
        fixture.cleanUp(helper);
    }

    /** The spot of the grave is open again at its Mortuary, where it was, facing the way it did. */
    private static void givesTheSpotBack(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        bury(helper, fixture);
        SettlementData data = SettlementData.get(level);
        helper.assertTrue(GraveSpots.openSpots(data, fixture.mortuary()).isEmpty(), "No open spot before the revival");

        rightClick(helper, fixture.player(), totem());

        helper.assertTrue(GraveSpots.openSpots(data, fixture.mortuary()).equals(List.of(new WorkPoint(stone(helper).below(), Direction.EAST))),
                "The floor under the stone is an open spot: " + GraveSpots.openSpots(data, fixture.mortuary()));
        living(helper, fixture).discard();
        fixture.cleanUp(helper);
    }

    /** A Mortuary with all its spots open takes no more: the spot of the revived grave is dropped. */
    private static void dropsTheSpotWhenFull(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        SettlementData data = SettlementData.get(level);
        bury(helper, fixture);
        for (int i = 0; i < OPEN_SPOTS_AT_MOST; i++) {
            BlockPos spot = helper.absolutePos(new BlockPos(i, 0, 8));
            helper.assertTrue(GraveSpots.toggle(data, fixture.mortuary(), spot, true, Direction.NORTH) == GraveSpots.Toggle.ADDED, "Spot " + i + " is set");
        }

        rightClick(helper, fixture.player(), totem());

        List<WorkPoint> open = GraveSpots.openSpots(data, fixture.mortuary());
        helper.assertTrue(open.size() == OPEN_SPOTS_AT_MOST && open.stream().noneMatch(spot -> spot.pos().equals(stone(helper).below())),
                "The Mortuary keeps its spots and the spot of the grave is dropped: " + open);
        living(helper, fixture);
        helper.assertTrue(level.getBlockState(stone(helper)).isAir(), "The settler is revived all the same");
        living(helper, fixture).discard();
        fixture.cleanUp(helper);
    }

    /** The grave outlives its Mortuary: the settler is revived, a member of its settlement, and the spot has nowhere to go. */
    private static void afterTheMortuaryIsGone(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        bury(helper, fixture);
        level.destroyBlock(fixture.mortuary(), false);

        rightClick(helper, fixture.player(), totem());

        Settler revived = living(helper, fixture);
        helper.assertTrue(level.getBlockState(stone(helper)).isAir() && fixture.entry().isEmpty(), "Revived and off the record");
        helper.assertTrue(fixture.settlement().members().contains(fixture.victim().id()), "Still a member");
        revived.discard();
        fixture.cleanUp(helper);
    }

    /** The grave outlives its settlement: the settler is revived, homeless. */
    private static void afterTheSettlementIsGone(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        bury(helper, fixture);
        TestSettlements.dissolve(level, fixture.settlement());
        helper.assertTrue(level.getBlockState(stone(helper)).is(ModBlocks.GRAVESTONE.get()), "The Gravestone outlives the settlement");

        rightClick(helper, fixture.player(), totem());

        Settler revived = living(helper, fixture);
        helper.assertTrue(revived.isHomeless(), "The settler is homeless");
        helper.assertTrue(level.getBlockState(stone(helper)).isAir(), "The Gravestone is gone");
        revived.discard();
        fixture.cleanUp(helper);
    }

    /** Only an item of the revival tag works, and only on a grave that holds a settler. */
    private static void needsAnItemAndASettler(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        bury(helper, fixture);
        ServerPlayer player = fixture.player();

        for (ItemStack other : List.of(ItemStack.EMPTY, new ItemStack(Items.STICK), new ItemStack(Items.GOLDEN_APPLE, 2))) {
            int count = other.getCount();
            rightClick(helper, player, other);
            assertSurvives(helper, fixture);
            helper.assertTrue(player.getItemInHand(InteractionHand.MAIN_HAND).getCount() == count, "The item stays with the player: " + other);
        }

        BlockPos empty = stone(helper).east(2);
        level.setBlock(empty, ModBlocks.GRAVESTONE.get().defaultBlockState(), 3);
        helper.assertTrue(level.getBlockEntity(empty) instanceof GravestoneBlockEntity grave && grave.grave().isEmpty(), "A stone put down by hand holds nobody");
        ItemStack held = new ItemStack(Items.TOTEM_OF_UNDYING, 2);
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        player.gameMode.useItemOn(player, level, held, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(empty), Direction.UP, empty, false));
        helper.assertTrue(held.getCount() == 2 && level.getBlockState(empty).is(ModBlocks.GRAVESTONE.get()), "A stone that holds nobody revives nobody and keeps the Totem");
        fixture.cleanUp(helper);
    }

    /** After the last day the grave is a memorial: a Totem does nothing and stays with the player, the stone stays. */
    private static void notAfterTheWindow(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        bury(helper, fixture);
        long clockBefore = level.getOverworldClockTime();
        moveClockPastTheWindow(level, clockBefore);

        rightClick(helper, fixture.player(), totem());

        assertSurvives(helper, fixture);
        helper.assertTrue(fixture.player().getItemInHand(InteractionHand.MAIN_HAND).is(Items.TOTEM_OF_UNDYING), "The Totem is kept");
        UndertakerFetchGameTests.setClock(level, clockBefore);
        fixture.cleanUp(helper);
    }

    // ---------------------------------------------------------------- the screen

    /**
     * The screen reads out the name, the day of the death, the cause and the days left, and the diary of the settler. The death line is
     * no diary entry, and the stone keeps everything it needs without the Mortuary and the settlement.
     */
    private static void screenReads(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        FallenSettler dead = bury(helper, fixture);
        long founding = fixture.settlement().foundingDay().orElseThrow();
        Component cause = Component.literal("Victim was slain by a Zombie");
        FallenSettler killed = new FallenSettler(dead.savedSettler(), dead.settlementId(), dead.jobs(), dead.bed(),
                founding + CAUSE_DAY - 1, dead.look(), Optional.of(cause));
        TestSettlements.dissolve(level, fixture.settlement());

        GraveReading reading = GraveReading.of(level, killed);

        helper.assertTrue(reading.name().equals(fixture.entry().orElseThrow().name()), "Its name: " + reading.name());
        helper.assertTrue(reading.deathSettlementDay().equals(Optional.of(CAUSE_DAY)) && reading.cause().equals(Optional.of(cause)),
                "Day and cause: " + reading);
        helper.assertTrue(reading.diary().equals(fixture.victim().diary()), "Its diary, with no death entry: " + reading.diary());
        helper.assertFalse(reading.memorial(), "A death in the future of the clock has its whole window left: " + reading.daysLeft());
        helper.assertTrue(GraveReading.of(level, dead).cause().equals(dead.cause()), "The cause comes from the dead settler");
        FallenSettler unknown = new FallenSettler(dead.savedSettler(), dead.settlementId(), dead.jobs(), dead.bed(), dead.deathDay(), dead.look(), Optional.empty());
        helper.assertTrue(GraveReading.of(level, unknown).cause().isEmpty(), "A death of an unknown cause reads out no cause");
        helper.assertTrue(GraveReading.of(level, dead).daysLeft() == CorpseRules.get().windowDays() + 1, "A death today leaves the window and a day");
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
        GraveReading.STREAM_CODEC.encode(buffer, reading);
        helper.assertTrue(GraveReading.STREAM_CODEC.decode(buffer).equals(reading), "It survives the way to the client");
        fixture.cleanUp(helper);
    }

    /** Once the window is over the screen reads a memorial: the same name, day, cause and diary, no days left. */
    private static void screenReadsAMemorial(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        FallenSettler dead = bury(helper, fixture);
        long clockBefore = level.getOverworldClockTime();
        moveClockPastTheWindow(level, clockBefore);

        GraveReading reading = GraveReading.of(level, dead);

        helper.assertTrue(reading.memorial() && reading.daysLeft() == 0, "A memorial: " + reading.daysLeft());
        helper.assertTrue(reading.name().equals(fixture.entry().orElseThrow().name()) && reading.deathSettlementDay().equals(Optional.of(1L))
                && reading.cause().equals(dead.cause())
                && reading.diary().equals(fixture.victim().diary()), "It keeps name, day, cause and diary: " + reading);
        UndertakerFetchGameTests.setClock(level, clockBefore);
        fixture.cleanUp(helper);
    }

    /**
     * A right click with an empty hand reads the grave out and changes nothing: the stone stands, nobody is revived, a Totem in the other
     * hand is not touched. A stone that holds nobody has nothing to read.
     */
    private static void screenOpens(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        bury(helper, fixture);
        BlockPos stone = stone(helper);
        helper.assertTrue(GraveReading.of(level, ((GravestoneBlockEntity) level.getBlockEntity(stone)).grave().orElseThrow()).daysLeft() > 0,
                "The window runs");
        BlockPos empty = stone.east(2);
        level.setBlock(empty, ModBlocks.GRAVESTONE.get().defaultBlockState(), 3);
        ServerPlayer player = fixture.player();
        InteractionResult onEmpty = player.gameMode.useItemOn(player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(empty), Direction.UP, empty, false));
        helper.assertFalse(onEmpty.consumesAction(), "A stone that holds nobody opens nothing: " + onEmpty);
        assertSurvives(helper, fixture);
        fixture.cleanUp(helper);
    }

    // ---------------------------------------------------------------- breaking the stone

    /** A player breaks the stone: the settler is lost for good and off the record, and the item that drops holds nobody. */
    private static void breakLosesTheSettler(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        bury(helper, fixture);
        BlockPos stone = stone(helper);

        helper.assertTrue(fixture.player().gameMode.destroyBlock(stone), "The player breaks the stone");

        helper.assertTrue(level.getBlockState(stone).isAir(), "The stone is gone");
        helper.assertTrue(fixture.entry().isEmpty(), "Off the record: " + fixture.entry());
        helper.assertTrue(fixture.living().isEmpty(), "The settler is not revived");
        List<ItemStack> drops = dropsAround(level, stone);
        helper.assertTrue(drops.stream().allMatch(drop -> drop.is(ModItems.GRAVESTONE.get()) && drop.getComponentsPatch().isEmpty()),
                "Whatever drops is the plain item: " + drops);
        fixture.cleanUp(helper);
    }

    // ---------------------------------------------------------------- the end of the window

    /**
     * The morning after the window the grave is a memorial: the players near it read the line of a corpse nobody revived, once, the
     * dead settler leaves the record, and the stone stays and keeps what the screen reads. A Totem does nothing.
     */
    private static void windowOver(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        FallenSettler dead = bury(helper, fixture);
        long clockBefore = level.getOverworldClockTime();
        fixture.heard().clear();
        helper.startSequence()
                .thenExecute(() -> moveClockPastTheWindow(level, clockBefore))
                .thenWaitUntil(() -> helper.assertTrue(fixture.entry().isEmpty(), "The grave leaves the record at the morning"))
                .thenExecute(() -> {
                    UndertakerFetchGameTests.setClock(level, clockBefore);
                    helper.assertTrue(fixture.heard().stream().filter(message -> message.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents contents
                            && contents.getKey().equals(EXPIRED_LINE)).count() == 1, "One line: " + fixture.heard());
                    helper.assertTrue(level.getBlockState(stone(helper)).is(ModBlocks.GRAVESTONE.get()), "The stone stays");
                    GravestoneBlockEntity memorial = (GravestoneBlockEntity) level.getBlockEntity(stone(helper));
                    helper.assertTrue(memorial.grave().isEmpty(), "The stone no longer holds the settler");
                    helper.assertTrue(memorial.memorial().filter(kept -> kept.deathDay() == dead.deathDay() && kept.cause().equals(dead.cause())
                            && kept.name().equals(dead.name(level)) && kept.diary().equals(dead.diary(level))).isPresent(),
                            "The memorial keeps name, day, cause and diary: " + memorial.memorial());
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }

    /**
     * A stone that nobody turned into a memorial at the morning (its chunk was not loaded) does it the first time it is read: the screen
     * shows name, day, cause and diary and no days left, the settler is gone from the stone, a Totem does nothing, and the memorial
     * survives a save and a load. The clock is moved by hand, so the test has an environment of its own.
     */
    private static void memorialIsMadeWhenRead(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        FallenSettler dead = bury(helper, fixture);
        GravestoneBlockEntity stone = (GravestoneBlockEntity) level.getBlockEntity(stone(helper));
        long clockBefore = level.getOverworldClockTime();
        moveClockPastTheWindow(level, clockBefore);
        helper.assertTrue(stone.grave().isPresent(), "Nobody has looked at the stone yet, it still holds the settler");

        GraveReading reading = Graves.reading(level, stone).orElseThrow(() -> helper.assertionException("A memorial can be read"));

        helper.assertTrue(reading.memorial() && reading.name().equals(dead.name(level)) && reading.deathSettlementDay().equals(Optional.of(1L))
                && reading.cause().equals(dead.cause()) && reading.diary().equals(dead.diary(level)), "It reads name, day, cause and diary: " + reading);
        helper.assertTrue(stone.grave().isEmpty() && stone.memorial().isPresent(), "The stone keeps the memorial and let go of the settler");
        GravestoneBlockEntity loaded = new GravestoneBlockEntity(stone.getBlockPos(), stone.getBlockState());
        loaded.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), stone.saveWithoutMetadata(level.registryAccess())));
        helper.assertTrue(loaded.grave().isEmpty() && Graves.reading(level, loaded).equals(Optional.of(reading)), "The memorial survives a save");
        helper.assertTrue(Graves.revive(level, stone(helper), Component.literal("Player")).isEmpty(), "Nobody is revived from a memorial");
        helper.assertTrue(fixture.living().isEmpty(), "Nobody stands up");
        UndertakerFetchGameTests.setClock(level, clockBefore);
        fixture.cleanUp(helper);
    }

    /** A grave in a chunk that is not loaded ends at the morning like any other, as the record says where it is. */
    private static void windowOverWhenUnloaded(GameTestHelper helper) {
        Fixture fixture = fixture(helper);
        ServerLevel level = fixture.level();
        bury(helper, fixture);
        UndertakerFetchGameTests.changeEntry(level, fixture.settlement(), fixture.victim().id(),
                entry -> new com.gilfort.civmod.settlement.DeadEntry(entry.settler(), entry.name(), FAR_AWAY, entry.state(), entry.deathDay(), entry.endDay(),
                        entry.cause(), entry.claim()));
        helper.assertFalse(level.isLoaded(FAR_AWAY), "The grave is where no chunk is loaded");
        long clockBefore = level.getOverworldClockTime();
        fixture.heard().clear();
        helper.startSequence()
                .thenExecute(() -> moveClockPastTheWindow(level, clockBefore))
                .thenWaitUntil(() -> helper.assertTrue(fixture.entry().isEmpty(), "The grave leaves the record"))
                .thenExecute(() -> {
                    UndertakerFetchGameTests.setClock(level, clockBefore);
                    helper.assertTrue(UndertakerFetchGameTests.says(fixture.heard(), EXPIRED_LINE), "The players of the settlement read it: " + fixture.heard());
                    fixture.cleanUp(helper);
                })
                .thenSucceed();
    }
}
