package com.gilfort.civmod.job;

import java.util.ArrayList;
import java.util.List;

import com.gilfort.civmod.mission.Mission;
import com.gilfort.civmod.npc.Settler;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;

/** The loot of a successful mission (vault {@code Systems/Mission Jobs.md}). */
final class MissionLoot {

    private MissionLoot() {
    }

    /** Rolls the loot: each roll uses one of the mission's loot tables at random. */
    static List<ItemStack> roll(ServerLevel level, Settler settler, Mission mission, int rolls) {
        LootParams params = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, settler.position())
                .withOptionalParameter(LootContextParams.THIS_ENTITY, settler)
                .create(LootContextParamSets.CHEST);
        List<ItemStack> loot = new ArrayList<>();
        for (int i = 0; i < rolls; i++) {
            ResourceKey<LootTable> table = mission.lootTables().get(level.getRandom().nextInt(mission.lootTables().size()));
            loot.addAll(level.getServer().reloadableRegistries().getLootTable(table).getRandomItems(params));
        }
        return loot;
    }
}
