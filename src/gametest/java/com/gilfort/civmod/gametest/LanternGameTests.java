package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementManager.Outcome;
import com.gilfort.civmod.settlement.SettlementManager.Placement;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the rules of the Settlement Lantern, the first Extension Block (vault {@code Systems/Settlement.md}), on plain
 * settlement data: the chain, the unconnected state, the exclusion zone and what a lantern is not. The Center Block stands at
 * x = 0 and reaches 25 blocks; a lantern reaches 7.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class LanternGameTests {

    private LanternGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "lantern_chain", LanternGameTests::chain);
            register(helper, "lantern_chain_breaks_and_heals", LanternGameTests::breaksAndHeals);
            register(helper, "lantern_out_of_reach_waits", LanternGameTests::outOfReachWaits);
            register(helper, "lantern_exclusion_zone", LanternGameTests::exclusionZone);
            register(helper, "lantern_is_no_job_block", LanternGameTests::noJobBlock);
            register(helper, "lantern_without_center", LanternGameTests::withoutCenter);
            register(helper, "lantern_saved", LanternGameTests::saved);
            register(helper, "lantern_settler_home", LanternGameTests::settlerHome);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** Records the automatic connections. */
    private static final class Recorder implements SettlementManager.Listener {

        final List<BlockPos> announced = new ArrayList<>();

        @Override
        public void blockChanged(BlockPos pos, int settlementId, boolean connected) {
        }

        @Override
        public void autoConnected(BlockPos pos) {
            announced.add(pos);
        }
    }

    private static BlockPos at(int x) {
        return new BlockPos(x, 64, 0);
    }

    private static Settlement found(SettlementData data) {
        return SettlementManager.placeCenter(data, at(0), ModJobs.ADMINISTRATOR.get(), 1, Races.HUMAN, 0L, RandomSource.create(0L),
                SettlementManager.Listener.NONE).settlement().orElseThrow();
    }

    private static Placement lantern(SettlementData data, int x) {
        return SettlementManager.placeExtension(data, at(x), SettlementManager.Listener.NONE);
    }

    private static Placement jobBlock(SettlementData data, int x) {
        return SettlementManager.place(data, at(x), ModJobs.LUMBERJACK.get(), 1, SettlementManager.Listener.NONE);
    }

    private static boolean connected(SettlementData data, int x) {
        return data.extensionAt(at(x)).orElseThrow().connected();
    }

    /** A street of lanterns at 25, 32, 39 and 46 behind the center. */
    private static Settlement street(GameTestHelper helper, SettlementData data) {
        Settlement settlement = found(data);
        for (int x : new int[] {25, 32, 39, 46}) {
            helper.assertTrue(lantern(data, x).outcome() == Outcome.JOINED, "Part of the street: " + x);
        }
        return settlement;
    }

    /** Lanterns chain to lanterns, widen the border by 7 blocks and connect a far JobBlock. */
    private static void chain(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        Settlement settlement = street(helper, data);
        helper.assertTrue(JobAssignments.insideBorder(settlement, at(53)), "7 blocks past the last lantern is inside");
        helper.assertFalse(JobAssignments.insideBorder(settlement, at(54)), "8 blocks past it is outside");
        helper.assertTrue(JobAssignments.insideBorder(settlement, at(46).above(100)), "Over the full height");
        helper.assertTrue(jobBlock(data, 53).outcome() == Outcome.JOINED, "A JobBlock connects through the street");
        helper.succeed();
    }

    /** A removed lantern cuts the street and the JobBlock behind it; a new one connects them again by itself. */
    private static void breaksAndHeals(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        Settlement settlement = street(helper, data);
        jobBlock(data, 53);
        SettlementManager.removeExtension(data, at(32), SettlementManager.Listener.NONE);
        helper.assertTrue(connected(data, 25), "The town side stays");
        helper.assertFalse(connected(data, 39) || connected(data, 46), "The far side is cut off");
        helper.assertFalse(settlement.block(at(53)).orElseThrow().connected(), "So is the JobBlock");
        helper.assertTrue(settlement.centerGrace().isEmpty(), "No timer: the Center Block stands");
        Recorder recorder = new Recorder();
        SettlementManager.placeExtension(data, at(32), recorder);
        helper.assertTrue(connected(data, 46) && settlement.block(at(53)).orElseThrow().connected(), "Connected again");
        helper.assertTrue(recorder.announced.containsAll(List.of(at(39), at(46), at(53))) && recorder.announced.size() == 3,
                "Announced: " + recorder.announced);
        helper.succeed();
    }

    /** Out of reach but in an exclusion zone it waits with a hint; outside every zone it belongs to nobody. Both connect later. */
    private static void outOfReachWaits(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        Settlement settlement = found(data);
        lantern(data, 25);
        Placement waiting = lantern(data, 39);
        helper.assertTrue(waiting.outcome() == Outcome.UNCONNECTED && waiting.distance() == 14 && waiting.required() == 7,
                "Waits with distance and radius: " + waiting);
        helper.assertTrue(lantern(data, 200).outcome() == Outcome.UNSETTLED, "No settlement out there");
        helper.assertTrue(data.extensionSettlement(at(39)).orElseThrow() == settlement && !connected(data, 39), "Recorded, unconnected");
        Recorder recorder = new Recorder();
        SettlementManager.placeExtension(data, at(32), recorder);
        helper.assertTrue(connected(data, 39) && recorder.announced.equals(List.of(at(39))), "Connects by itself: " + recorder.announced);
        helper.succeed();
    }

    /** No second settlement within 21 blocks of a connected lantern. */
    private static void exclusionZone(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        found(data);
        for (int x = 25; x <= 74; x += 7) {
            lantern(data, x);
        }
        helper.assertFalse(SettlementManager.wouldFound(data, at(95)), "21 blocks from the last lantern");
        helper.assertTrue(SettlementManager.wouldFound(data, at(96)), "22 blocks from it");
        helper.succeed();
    }

    /** A lantern holds no job and pulls no homeless settler. */
    private static void noJobBlock(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        Settlement settlement = street(helper, data);
        helper.assertTrue(settlement.blocks().size() == 1 && data.settlementAt(at(46)).isEmpty(), "Only the Center Block is a JobBlock");
        helper.assertTrue(SettlementManager.settlementNear(data, at(70), 32.0).isEmpty(), "Homeless settlers do not join through it");
        helper.succeed();
    }

    /** Without a Center Block the lanterns disconnect; after the dissolving they belong to nobody. */
    private static void withoutCenter(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        street(helper, data);
        SettlementManager.remove(data, at(0), 0L, SettlementManager.Listener.NONE);
        helper.assertFalse(connected(data, 25) || connected(data, 46), "Disconnected");
        SettlementManager.morning(data, 100L, SettlementManager.Listener.NONE);
        helper.assertTrue(data.extensionAt(at(46)).isPresent() && data.extensionSettlement(at(46)).isEmpty(), "Left without a settlement");
        found(data);
        helper.assertTrue(connected(data, 25) && connected(data, 46), "A new Center Block picks the street up again");
        helper.succeed();
    }

    /** A settler's home is the nearest JobBlock; out on the street, where that does not reach, it is the lantern there. */
    private static void settlerHome(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        Settlement settlement = street(helper, data);
        helper.assertTrue(SettlementManager.homeBlock(settlement, at(24)).orElseThrow().pos().equals(at(0)),
                "In town the JobBlock stays home, however close a lantern is");
        helper.assertTrue(SettlementManager.homeBlock(settlement, at(40)).orElseThrow().pos().equals(at(39)), "On the street");
        helper.succeed();
    }

    /** Lanterns of a settlement and without one survive saving. */
    private static void saved(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        street(helper, data);
        lantern(data, 200);
        var tag = SettlementData.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
        SettlementData loaded = SettlementData.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow();
        helper.assertTrue(loaded.extensionSettlement(at(46)).isPresent() && connected(loaded, 46), "The street");
        helper.assertTrue(loaded.extensionSettlement(at(200)).isEmpty() && !connected(loaded, 200), "The lone one");
        helper.succeed();
    }
}
