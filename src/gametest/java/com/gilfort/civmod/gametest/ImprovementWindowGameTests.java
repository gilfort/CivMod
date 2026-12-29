package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.improvement.Improvements;
import com.gilfort.civmod.menu.ResearchInfo;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.ownership.Ownership;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/** GameTests for choosing research in the settler window (vault {@code Systems/Job Improvements.md}). */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ImprovementWindowGameTests {

    private static final Identifier QUICK = Improvements.QUICK_WORK;
    private static final BlockPos BLOCK = new BlockPos(2, 1, 2);

    private ImprovementWindowGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION,
                helper -> helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("improvement_window")),
                        (Consumer<GameTestHelper>) ImprovementWindowGameTests::window));
    }

    private static Settlement settlement(GameTestHelper helper) {
        BlockPos block = helper.absolutePos(BLOCK);
        TestSettlements.place(helper, block, ModJobs.LUMBERJACK.get(), 1);
        return SettlementData.get(helper.getLevel()).settlementAt(block).orElseThrow();
    }

    private static Settler lumberjack(GameTestHelper helper, Settlement settlement) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, 1, 4)));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        settler.setRace(Races.HUMAN);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        settler.joinSettlement(SettlementData.get(level), settlement);
        settler.addJob(new SettlerJob(ModJobs.LUMBERJACK.get(), helper.absolutePos(BLOCK)));
        return settler;
    }

    /** The window lists the improvements; a member chooses, a stranger does not. */
    private static void window(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settlement settlement = settlement(helper);
        Settler settler = lumberjack(helper, settlement);
        OwnershipPlayer founder = OwnershipPlayer.of(helper, "founder");
        OwnershipPlayer stranger = OwnershipPlayer.of(helper, "stranger");
        Ownership.appoint(level, settlement, founder.getUUID(), founder.getName().getString());
        for (OwnershipPlayer player : List.of(founder, stranger)) {
            player.snapTo(settler.getX(), settler.getY(), settler.getZ());
        }
        SettlerMenu strangerWindow = new SettlerMenu(1, stranger.getInventory(), settler, SettlerInfo.of(settler));
        helper.assertFalse(strangerWindow.chooseResearch(stranger, 0, Optional.of(QUICK)), "A stranger chooses nothing");
        helper.assertTrue(settler.getImprovements().research(ModJobs.LUMBERJACK.get()).isEmpty(), "Unchanged");

        SettlerMenu menu = new SettlerMenu(2, founder.getInventory(), settler, SettlerInfo.of(settler));
        helper.assertTrue(menu.chooseResearch(founder, 0, Optional.of(QUICK)), "The founder chooses");
        Talent.gainExp(settler, ModJobs.LUMBERJACK.get(), 30, 20);
        ResearchInfo shown = SettlerInfo.of(settler).jobStates().get(0).research().stream()
                .filter(info -> info.id().equals(QUICK)).findFirst().orElseThrow();
        helper.assertValueEqual(shown, new ResearchInfo(QUICK, 4, 0, 30, 200, 0, true, 0), "Shown");
        helper.assertTrue(menu.chooseResearch(founder, 0, Optional.empty()), "And stops");
        helper.assertTrue(settler.getImprovements().research(ModJobs.LUMBERJACK.get()).isEmpty(), "Stopped");
        settler.discard();
        helper.succeed();
    }
}
