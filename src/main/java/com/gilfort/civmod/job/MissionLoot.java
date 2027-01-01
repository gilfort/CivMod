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
import net.minecraft.world.phys.Vec3;

/** The loot of a successful mission (vault {@code Systems/Mission Jobs.md}). */
final class MissionLoot {

    private MissionLoot() {
    }

    /**
     * Rolls the loot: each roll uses one of the mission's loot tables at random. An archaeology table gets the context of
     * a brushed block, with the settler's brush.
     *
     * @param tool the tool of the settler's Job, empty if it has none
     */
    static List<ItemStack> roll(ServerLevel level, Settler settler, Mission mission, int rolls, ItemStack tool) {
        Vec3 origin = settler.position();
        LootParams chest = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, origin)
                .withOptionalParameter(LootContextParams.THIS_ENTITY, settler)
                .create(LootContextParamSets.CHEST);
        LootParams dig = new LootParams.Builder(level)
                .withParameter(LootContextParams.ORIGIN, origin)
                .withParameter(LootContextParams.THIS_ENTITY, settler)
                .withParameter(LootContextParams.TOOL, tool)
                .create(LootContextParamSets.ARCHAEOLOGY);
        List<ItemStack> loot = new ArrayList<>();
        for (int i = 0; i < rolls; i++) {
            ResourceKey<LootTable> key = mission.lootTables().get(level.getRandom().nextInt(mission.lootTables().size()));
            LootTable table = level.getServer().reloadableRegistries().getLootTable(key);
            loot.addAll(table.getRandomItems(table.getParamSet() == LootContextParamSets.ARCHAEOLOGY ? dig : chest));
        }
        return loot;
    }
}
