package com.gilfort.civmod.gametest;

import static com.gilfort.civmod.gametest.GuardArmorGameTests.check;
import static com.gilfort.civmod.gametest.GuardArmorGameTests.today;
import static com.gilfort.civmod.gametest.GuardArmorGameTests.wear;
import static com.gilfort.civmod.gametest.GuardArmorGameTests.worn;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.job.MissionTrip;
import com.gilfort.civmod.job.WorkSave;
import com.gilfort.civmod.logistics.Request;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModClothing;
import com.gilfort.civmod.registry.ModClothing.ClothSet;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.equipment.ArmorType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/** GameTests for what a settler with a Mission Job wears and carries (vault {@code Systems/Mission Jobs.md}). */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class MissionGearGameTests {

    private static final int SKILL = 30;

    private MissionGearGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "mission_gear_armor_or_cloth", MissionGearGameTests::armorOrCloth);
            TestFunctions.register(helper, "mission_gear_sword_order", MissionGearGameTests::swordOrder);
            TestFunctions.register(helper, "mission_gear_any_weapon", MissionGearGameTests::anyWeapon);
            TestFunctions.register(helper, "mission_gear_fetches_sword", MissionGearGameTests::fetchesSword);
            TestFunctions.register(helper, "mission_gear_departs_before_fetching", MissionGearGameTests::departsBeforeFetching);
        });
    }

    /** An Adventurer at a Mission Board whose Home Clerk is the working Clerk, with an empty belt and nothing on. */
    private static Settler adventurer(GameTestHelper helper, BlockPos at, int skill) {
        Settler settler = ToolSupplyGameTests.toolWorker(helper, at, ModJobs.ADVENTURER.get(), skill, ItemStack.EMPTY);
        // The level-1 block would cap the skill.
        SettlementManager.setLevel(SettlementData.get(helper.getLevel()), ToolSupplyGameTests.jobBlock(settler), 5, SettlementManager.Listener.NONE);
        wear(settler);
        return settler;
    }

    private static ItemStack cloth(ArmorType type) {
        return new ItemStack(ModClothing.piece(ClothSet.HIGH, type).get());
    }

    /** Armor counts as clothing and replaces cloth; cloth meets the need too. */
    private static void armorOrCloth(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ToolSupplyGameTests.clerkWith(helper, List.of());
        Settler settler = adventurer(helper, new BlockPos(1, 1, 13), SKILL);
        Container chest = GuardArmorGameTests.collectChest(helper, settler);
        wear(settler, cloth(ArmorType.HELMET), cloth(ArmorType.CHESTPLATE), cloth(ArmorType.LEGGINGS), cloth(ArmorType.BOOTS));
        helper.assertTrue(settler.getClothing().meets(2), "Cloth meets the need");
        chest.setItem(0, new ItemStack(Items.IRON_CHESTPLATE));
        check(helper, settler, today(level));
        helper.assertTrue(worn(settler, EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE), "Armor replaces cloth: " + worn(settler, EquipmentSlot.CHEST));
        helper.assertTrue(chest.hasAnyMatching(ClothingRules::isClothing), "The cloth goes back");
        helper.assertTrue(settler.getClothing().meets(2), "Armor and cloth meet the need together");
        ToolSupplyGameTests.finish(helper, settler);
    }

    /** Without a weapon the Home Clerk is asked for the best sword the skill allows, never for an enchanted one. */
    private static void swordOrder(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler veteran = adventurer(helper, new BlockPos(1, 1, 13), 45);
        Settler master = adventurer(helper, new BlockPos(1, 1, 17), 70);
        ToolSupplyGameTests.ask(helper, veteran);
        ToolSupplyGameTests.ask(helper, master);
        assertAsked(helper, settlement, veteran, Items.DIAMOND_SWORD);
        assertAsked(helper, settlement, master, Items.NETHERITE_SWORD);
        ToolSupplyGameTests.finish(helper, veteran, master);
    }

    /**
     * A sword above the allowed tier does not count, so one is ordered. Any counting weapon the player gives, a bow too, ends
     * the order, and so does the loss of the Job.
     */
    private static void anyWeapon(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        Settler settler = adventurer(helper, new BlockPos(1, 1, 13), 25);
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.NETHERITE_SWORD));
        ToolSupplyGameTests.ask(helper, settler);
        assertAsked(helper, settlement, settler, Items.IRON_SWORD);

        settler.getInventory().setItem(Settler.BELT_START + 1, new ItemStack(Items.BOW));
        replan(helper, settler);
        helper.assertTrue(weaponRequests(settlement, settler).isEmpty(), "A bow ends the order: " + settlement.requests());

        Settler other = adventurer(helper, new BlockPos(1, 1, 17), 25);
        ToolSupplyGameTests.ask(helper, other);
        assertAsked(helper, settlement, other, Items.IRON_SWORD);
        other.removeJob(other.getJobs().getFirst().jobBlock());
        helper.assertTrue(weaponRequests(settlement, other).isEmpty(), "No Job, no order: " + settlement.requests());
        ToolSupplyGameTests.finish(helper, settler);
    }

    /** A settler fetches an allowed sword from its collect inventory and still leaves on its mission. */
    private static void fetchesSword(GameTestHelper helper) {
        // The settler walks, and the floor can reach past the chunks the test structure keeps ticking.
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = MissionRunGameTests.adventurer(helper);
        BlockPos chest = new BlockPos(6, 1, 1);
        swordInCollect(helper, chest);
        settler.getWork().decideNow(helper.getLevel());
        helper.succeedWhen(() -> {
            helper.assertTrue(settler.getInventory().getItem(Settler.BELT_START).is(Items.IRON_SWORD), "The sword is on the belt");
            helper.assertTrue(settler.getWork().missionTrip().filter(trip -> trip.departed()).isPresent(), "It left");
            settler.discard();
            forced.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
        });
    }

    /** Shortly before the departure window closes, a reserved mission leaves at once instead of fetching a sword first. */
    private static void departsBeforeFetching(GameTestHelper helper) {
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler settler = MissionRunGameTests.adventurer(helper);
        swordInCollect(helper, new BlockPos(6, 1, 1));
        MissionTrip reserved = new MissionTrip(helper.absolutePos(MissionRunGameTests.BOARD), CivMod.id("dungeon_raid"), -1L);
        settler.getWork().restore(new WorkSave.BuffersSnapshot(List.of(), List.of(), List.of(), WorkSave.CatchUpState.NONE,
                Optional.of(reserved)));
        settler.getWork().decideNow(helper.getLevel());
        helper.assertTrue(settler.getWork().missionTrip().filter(MissionTrip::departed).isPresent(), "It left at once: "
                + settler.getWork().missionTrip());
        settler.discard();
        forced.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
        helper.succeed();
    }

    private static void swordInCollect(GameTestHelper helper, BlockPos chest) {
        helper.setBlock(chest, Blocks.CHEST);
        JobAssignments.cyclePoint(SettlementData.get(helper.getLevel()), helper.absolutePos(MissionRunGameTests.BOARD), helper.absolutePos(chest),
                false, true);
        helper.getBlockEntity(chest, ChestBlockEntity.class).setItem(0, new ItemStack(Items.IRON_SWORD));
    }

    private static void replan(GameTestHelper helper, Settler settler) {
        settler.getWork().tryAgain(settler.getJobs().getFirst().jobBlock());
        settler.getWork().decideNow(helper.getLevel());
    }

    private static void assertAsked(GameTestHelper helper, Settlement settlement, Settler settler, Item sword) {
        List<Request> asked = weaponRequests(settlement, settler);
        helper.assertTrue(asked.size() == 1 && asked.getFirst().item().is(sword) && !asked.getFirst().marked(),
                "One plain " + sword + ": " + asked);
    }

    /** The requests of a settler without those for its clothing. */
    private static List<Request> weaponRequests(Settlement settlement, Settler settler) {
        return ToolSupplyGameTests.requestsOf(settlement, settler).stream()
                .filter(request -> ClothingRules.slotOf(request.item().toStack()).isEmpty()).toList();
    }
}
