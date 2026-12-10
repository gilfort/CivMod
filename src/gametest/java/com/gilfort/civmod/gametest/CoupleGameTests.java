package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerBeds;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.origin.Place;
import com.gilfort.civmod.origin.SettlerOrigin;
import com.gilfort.civmod.settlement.Couple;
import com.gilfort.civmod.settlement.Couples;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for couples (vault {@code Systems/Children.md}): a man and a woman whose beds stand side by side.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class CoupleGameTests {

    private static final BlockPos LEFT = new BlockPos(3, 1, 3);
    private static final BlockPos MIDDLE = new BlockPos(4, 1, 3);
    private static final BlockPos RIGHT = new BlockPos(5, 1, 3);

    private CoupleGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "couple_side_by_side", CoupleGameTests::sideBySide);
            register(helper, "couple_other_beds", CoupleGameTests::otherBeds);
            register(helper, "couple_who_pairs", CoupleGameTests::whoPairs);
            register(helper, "couple_first_stays", CoupleGameTests::firstStays);
            register(helper, "couple_all_at_once", CoupleGameTests::allAtOnce);
            register(helper, "couple_bed_released", CoupleGameTests::bedReleased);
            register(helper, "couple_bed_broken", CoupleGameTests::bedBroken);
            register(helper, "couple_partner_dies", CoupleGameTests::partnerDies);
            register(helper, "couple_save_load", CoupleGameTests::saveLoad);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    /** A settler of the settlement with a gender, standing still, so it claims no bed on its own. */
    private static Settler settler(GameTestHelper helper, Settlement settlement, String name, Gender gender) {
        Settler settler = AutoAssignmentGameTests.settler(helper, settlement, name, new BlockPos(2, 1, 7));
        settler.setNoAi(true);
        settler.getPast().setOrigin(new SettlerOrigin(gender, Optional.empty(), Place.somewhere(CivMod.id("plains")), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.empty()));
        return settler;
    }

    /** The partner the settler window names. */
    private static Optional<String> partner(Settler settler) {
        return SettlerInfo.of(settler).person().partner().map(Component::getString);
    }

    private static void assertPartner(GameTestHelper helper, Settler settler, Settler expected, String when) {
        helper.assertTrue(partner(settler).equals(Optional.of(expected.getName().getString())),
                when + ": partner of " + settler.getName().getString() + " is " + partner(settler));
    }

    private static void assertSingle(GameTestHelper helper, Settler settler, String when) {
        helper.assertTrue(partner(settler).isEmpty(), when + ": partner of " + settler.getName().getString() + " is " + partner(settler));
    }

    private static BlockState half(Direction facing, BedPart part) {
        return Blocks.BED.pick(DyeColor.RED).defaultBlockState().setValue(BedBlock.FACING, facing).setValue(BedBlock.PART, part);
    }

    /** Places a bed with its head at the relative position. */
    private static BlockPos bed(GameTestHelper helper, BlockPos relativeHead, Direction facing) {
        BlockPos head = helper.absolutePos(relativeHead);
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        helper.getLevel().setBlock(head.relative(facing.getOpposite()), half(facing, BedPart.FOOT), flags);
        helper.getLevel().setBlock(head, half(facing, BedPart.HEAD), flags);
        return head;
    }

    private static void breakBed(GameTestHelper helper, BlockPos head) {
        Direction facing = helper.getLevel().getBlockState(head).getValue(BedBlock.FACING);
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        helper.getLevel().setBlock(head.relative(facing.getOpposite()), Blocks.AIR.defaultBlockState(), flags);
        helper.getLevel().setBlock(head, Blocks.AIR.defaultBlockState(), flags);
    }

    // ---------------------------------------------------------------- tests

    private static void sideBySide(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler adam = settler(helper, settlement, "Adam", Gender.MALE);
        Settler berta = settler(helper, settlement, "Berta", Gender.FEMALE);

        ChildGameTests.claim(helper, settlement, adam, bed(helper, LEFT, Direction.NORTH));
        assertSingle(helper, adam, "One bed");
        ChildGameTests.claim(helper, settlement, berta, bed(helper, MIDDLE, Direction.NORTH));

        assertPartner(helper, adam, berta, "Beds side by side");
        assertPartner(helper, berta, adam, "Beds side by side");
        helper.succeed();
    }

    /** Adam's bed faces north; every other placement of a second bed leaves both single. */
    private static void otherBeds(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler adam = settler(helper, settlement, "Adam", Gender.MALE);
        Settler berta = settler(helper, settlement, "Berta", Gender.FEMALE);
        ChildGameTests.claim(helper, settlement, adam, bed(helper, MIDDLE, Direction.NORTH));

        assertNoCouple(helper, settlement, berta, new BlockPos(4, 1, 1), Direction.NORTH, "End to end");
        assertNoCouple(helper, settlement, berta, new BlockPos(4, 1, 2), Direction.SOUTH, "Head to head");
        assertNoCouple(helper, settlement, berta, new BlockPos(5, 1, 3), Direction.WEST, "At an angle");
        assertNoCouple(helper, settlement, berta, new BlockPos(3, 1, 3), Direction.SOUTH, "Side by side, heads opposite");
        assertNoCouple(helper, settlement, berta, new BlockPos(3, 1, 4), Direction.NORTH, "Shifted by one block");
        assertSingle(helper, adam, "No bed beside his");
        helper.succeed();
    }

    private static void assertNoCouple(GameTestHelper helper, Settlement settlement, Settler berta, BlockPos at, Direction facing, String when) {
        BlockPos head = bed(helper, at, facing);
        ChildGameTests.claim(helper, settlement, berta, head);
        helper.assertTrue(settlement.couples().isEmpty(), when + ": " + settlement.couples());
        breakBed(helper, head);
    }

    /** A couple is a man and a woman; a settler without an origin has no gender. */
    private static void whoPairs(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler adam = settler(helper, settlement, "Adam", Gender.MALE);
        Settler bruno = settler(helper, settlement, "Bruno", Gender.MALE);
        Settler nobody = AutoAssignmentGameTests.settler(helper, settlement, "Nobody", new BlockPos(2, 1, 7));
        nobody.setNoAi(true);
        ChildGameTests.claim(helper, settlement, adam, bed(helper, MIDDLE, Direction.NORTH));
        ChildGameTests.claim(helper, settlement, bruno, bed(helper, LEFT, Direction.NORTH));
        ChildGameTests.claim(helper, settlement, nobody, bed(helper, RIGHT, Direction.NORTH));

        helper.assertTrue(settlement.couples().isEmpty(), "Two men and a settler without a gender: " + settlement.couples());
        helper.succeed();
    }

    private static void firstStays(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler adam = settler(helper, settlement, "Adam", Gender.MALE);
        Settler berta = settler(helper, settlement, "Berta", Gender.FEMALE);
        Settler carla = settler(helper, settlement, "Carla", Gender.FEMALE);
        ChildGameTests.claim(helper, settlement, adam, bed(helper, MIDDLE, Direction.NORTH));
        ChildGameTests.claim(helper, settlement, berta, bed(helper, LEFT, Direction.NORTH));
        ChildGameTests.claim(helper, settlement, carla, bed(helper, RIGHT, Direction.NORTH));

        Couples.update(helper.getLevel(), settlement, OriginRolls.picks(0));
        assertPartner(helper, adam, berta, "A third bed");
        Couples.update(helper.getLevel(), settlement, OriginRolls.picks(1));
        assertPartner(helper, adam, berta, "A third bed");
        assertSingle(helper, carla, "A third bed");
        helper.succeed();
    }

    /** Three beds that became side by side without anyone looking: the roll picks the woman. */
    private static void allAtOnce(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler adam = settler(helper, settlement, "Adam", Gender.MALE);
        Settler berta = settler(helper, settlement, "Berta", Gender.FEMALE);
        Settler carla = settler(helper, settlement, "Carla", Gender.FEMALE);
        BlockPos middle = bed(helper, MIDDLE, Direction.NORTH);
        SettlementData data = SettlementData.get(helper.getLevel());
        data.assignBed(settlement, bed(helper, LEFT, Direction.NORTH), berta.getUUID());
        data.assignBed(settlement, bed(helper, RIGHT, Direction.NORTH), carla.getUUID());

        data.assignBed(settlement, middle, adam.getUUID());
        Couples.update(helper.getLevel(), settlement, OriginRolls.picks(0));
        Optional<String> first = partner(adam);
        data.releaseBed(settlement, middle);
        Couples.update(helper.getLevel(), settlement, OriginRolls.picks(0));
        data.assignBed(settlement, middle, adam.getUUID());
        Couples.update(helper.getLevel(), settlement, OriginRolls.picks(1));
        Optional<String> second = partner(adam);

        helper.assertTrue(first.isPresent() && second.isPresent() && !first.equals(second), "Partners of the two rolls: " + first + ", " + second);
        helper.assertTrue(settlement.couples().size() == 1, "One couple: " + settlement.couples());
        helper.succeed();
    }

    private static void bedReleased(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler adam = settler(helper, settlement, "Adam", Gender.MALE);
        Settler berta = settler(helper, settlement, "Berta", Gender.FEMALE);
        Settler carla = settler(helper, settlement, "Carla", Gender.FEMALE);
        ChildGameTests.claim(helper, settlement, adam, bed(helper, MIDDLE, Direction.NORTH));
        BlockPos hers = bed(helper, LEFT, Direction.NORTH);
        ChildGameTests.claim(helper, settlement, berta, hers);
        ChildGameTests.claim(helper, settlement, carla, bed(helper, RIGHT, Direction.NORTH));

        // The Scroll of Assignment on the settler's own bed releases it.
        SettlerBeds.assign(helper.getLevel(), SettlementData.get(helper.getLevel()), Optional.of(settlement), berta.getUUID(), hers);

        assertPartner(helper, adam, carla, "Berta's bed released");
        assertSingle(helper, berta, "Berta's bed released");
        helper.succeed();
    }

    private static void bedBroken(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler adam = settler(helper, settlement, "Adam", Gender.MALE);
        Settler berta = settler(helper, settlement, "Berta", Gender.FEMALE);
        ChildGameTests.claim(helper, settlement, adam, bed(helper, MIDDLE, Direction.NORTH));
        BlockPos hers = bed(helper, LEFT, Direction.NORTH);
        ChildGameTests.claim(helper, settlement, berta, hers);

        breakBed(helper, hers);
        assertSingle(helper, adam, "Read right after the bed broke");
        Couples.update(helper.getLevel(), settlement, helper.getLevel().getRandom());
        helper.assertTrue(settlement.couples().isEmpty(), "The morning ends the couple: " + settlement.couples());

        // A bed rebuilt at the same place, turned around, is no bed side by side.
        bed(helper, LEFT, Direction.SOUTH);
        Couples.update(helper.getLevel(), settlement, helper.getLevel().getRandom());
        helper.assertTrue(settlement.couples().isEmpty(), "Rebuilt with the head turned: " + settlement.couples());
        helper.succeed();
    }

    private static void partnerDies(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler adam = settler(helper, settlement, "Adam", Gender.MALE);
        Settler berta = settler(helper, settlement, "Berta", Gender.FEMALE);
        ChildGameTests.claim(helper, settlement, adam, bed(helper, MIDDLE, Direction.NORTH));
        ChildGameTests.claim(helper, settlement, berta, bed(helper, LEFT, Direction.NORTH));

        berta.kill(helper.getLevel());

        helper.assertTrue(settlement.couples().isEmpty(), "A dead partner: " + settlement.couples());
        assertSingle(helper, adam, "A dead partner");
        helper.succeed();
    }

    private static void saveLoad(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        Settler adam = settler(helper, settlement, "Adam", Gender.MALE);
        Settler berta = settler(helper, settlement, "Berta", Gender.FEMALE);
        ChildGameTests.claim(helper, settlement, adam, bed(helper, MIDDLE, Direction.NORTH));
        ChildGameTests.claim(helper, settlement, berta, bed(helper, LEFT, Direction.NORTH));

        Tag saved = Settlement.CODEC.encodeStart(NbtOps.INSTANCE, settlement).getOrThrow();
        Settlement loaded = Settlement.CODEC.parse(NbtOps.INSTANCE, saved).getOrThrow();

        helper.assertTrue(loaded.couples().equals(List.of(new Couple(adam.getUUID(), berta.getUUID()))), "Loaded: " + loaded.couples());
        helper.assertTrue(loaded.beds().equals(settlement.beds()), "Beds loaded: " + loaded.beds());
        helper.succeed();
    }
}
