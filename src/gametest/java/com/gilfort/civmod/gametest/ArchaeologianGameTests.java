package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Map;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.mission.Mission;
import com.gilfort.civmod.mission.MissionOffer;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.mission.Missions;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.MissionOffers;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Archaeologian (vault {@code Jobs/Archaeologian.md}): its unlock and missions, the brush it needs and
 * wears, and what it digs up.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ArchaeologianGameTests {

    private ArchaeologianGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            TestFunctions.register(helper, "archaeologian_missions", ArchaeologianGameTests::missions);
            TestFunctions.register(helper, "archaeologian_unlock", ArchaeologianGameTests::unlock);
        });
    }

    /** What an Archaeologian mission is expected to be. */
    private record Dig(String name, int level, int days, List<ResourceKey<LootTable>> loot) {
    }

    /** The five archaeology missions: 3 to 5 finds each from the vanilla archaeology loot. */
    private static void missions(GameTestHelper helper) {
        Map<Identifier, Mission> missions = Missions.all(helper.getLevel().registryAccess());
        ResourceKey<LootTable> common = BuiltInLootTables.TRAIL_RUINS_ARCHAEOLOGY_COMMON;
        List<Dig> digs = List.of(
                new Dig("desert_well", 10, 1, List.of(BuiltInLootTables.DESERT_WELL_ARCHAEOLOGY)),
                new Dig("warm_ocean_ruin", 20, 1, List.of(BuiltInLootTables.OCEAN_RUIN_WARM_ARCHAEOLOGY)),
                new Dig("cold_ocean_ruin", 20, 1, List.of(BuiltInLootTables.OCEAN_RUIN_COLD_ARCHAEOLOGY)),
                new Dig("desert_pyramid_dig", 35, 2, List.of(BuiltInLootTables.DESERT_PYRAMID_ARCHAEOLOGY)),
                // The common table three times, the rare one once.
                new Dig("trail_ruins", 50, 3, List.of(common, common, common, BuiltInLootTables.TRAIL_RUINS_ARCHAEOLOGY_RARE)));
        for (Dig dig : digs) {
            Mission mission = missions.get(CivMod.id(dig.name()));
            helper.assertTrue(mission != null, "Mission " + dig.name() + " missing: " + missions.keySet());
            helper.assertTrue(mission.jobs().equals(List.of(ModJobs.ARCHAEOLOGIAN.get())), dig.name() + ": Archaeologian only");
            helper.assertTrue(mission.recommendedLevel() == dig.level() && mission.days() == dig.days(),
                    dig.name() + ": level " + mission.recommendedLevel() + ", days " + mission.days());
            helper.assertTrue(mission.rolls() == 3 && mission.maxRolls() == 5, dig.name() + ": " + mission.rolls() + " to " + mission.maxRolls() + " finds");
            helper.assertTrue(mission.weight() == 10 && mission.maxPerOffer() == 3,
                    dig.name() + ": weight " + mission.weight() + ", max " + mission.maxPerOffer());
            helper.assertTrue(mission.lootTables().equals(dig.loot()), dig.name() + " loot: " + mission.lootTables());
        }
        helper.assertTrue(missions.values().stream().filter(mission -> mission.jobs().contains(ModJobs.ARCHAEOLOGIAN.get())).count() == digs.size(),
                "No other mission is for the Archaeologian");
        helper.succeed();
    }

    /** A brush in a Station Types slot unlocks the Archaeologian: the board then offers its missions. */
    private static void unlock(GameTestHelper helper) {
        SettlementData data = new SettlementData();
        BlockPos board = new BlockPos(0, 64, 0);
        TestSettlements.place(data, board, ModJobs.ADVENTURER.get(), 2);
        Map<Identifier, Mission> pool = Missions.all(helper.getLevel().registryAccess());
        RandomSource random = RandomSource.create(3L);
        helper.assertTrue(digs(MissionOffers.refresh(data, board, 0L, pool, random), pool) == 0, "Without a brush no archaeology");
        TestAssignments.setStationType(data, board, 1, Items.BRUSH);
        List<MissionOffer.Entry> offer = MissionOffers.refresh(data, board, 1L, pool, random);
        Map<?, Integer> quotas = MissionRules.quotas(List.of(ModJobs.ADVENTURER.get(), ModJobs.ARCHAEOLOGIAN.get()), 2, 1);
        helper.assertTrue(digs(offer, pool) == quotas.get(ModJobs.ARCHAEOLOGIAN.get()), "A level-2 board offers 2 digs: " + offer);
        helper.succeed();
    }

    private static long digs(List<MissionOffer.Entry> offer, Map<Identifier, Mission> pool) {
        return offer.stream().filter(entry -> pool.get(entry.mission()).jobs().contains(ModJobs.ARCHAEOLOGIAN.get())).count();
    }
}
