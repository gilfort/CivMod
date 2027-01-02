package com.gilfort.civmod.job;

import java.util.Optional;

import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.mission.MapSearches;
import com.gilfort.civmod.mission.MapTarget;
import com.gilfort.civmod.mission.Mission;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/**
 * The map side of a mission (vault {@code Jobs/Cartographer.md}): the search a settler's departure starts
 * ({@link MapSearches}), what it found at the return, and the map it brings.
 */
final class MissionMaps {

    /** The scale of the map: one pixel per 4 blocks, as the vanilla exploration maps. */
    private static final byte MAP_SCALE = 2;

    private MissionMaps() {
    }

    /**
     * Starts the search of a map mission at its departure, from the board; other missions have none.
     *
     * @param job the settler's Mission Job at the board
     */
    static void depart(ServerLevel level, SettlerWork shell, SettlerJob job, MissionTrip trip, Mission mission) {
        if (mission.map().isEmpty()) {
            return;
        }
        int perDay = mission.map().get().structures().isPresent()
                ? CivModConfig.MAP_SEARCH_STRUCTURE_CANDIDATES_PER_DAY.get()
                : CivModConfig.MAP_SEARCH_BIOME_SAMPLES_PER_DAY.get();
        int quota = MapSearches.quota(perDay, mission.days(), shell.effectiveLevel(job));
        MapSearches.of(level.getServer()).start(shell.settler().getUUID(), trip.mission(), trip.board(), quota);
    }

    /**
     * Whether a settler due back may return: not while its search runs. A departed settler without a search (the searches
     * were lost) starts it again.
     *
     * @param job its Mission Job at the board; empty if it no longer has it (it returns with nothing)
     */
    static boolean searchDone(ServerLevel level, SettlerWork shell, Optional<SettlerJob> job, MissionTrip trip, Mission mission) {
        if (mission.map().isEmpty() || job.isEmpty()) {
            return true;
        }
        Optional<MapSearches.Search> search = MapSearches.of(level.getServer()).search(shell.settler().getUUID());
        if (search.isEmpty()) {
            depart(level, shell, job.get(), trip, mission);
            return false;
        }
        return search.get().finished();
    }

    /**
     * Ends the search of a settler.
     *
     * @return the place it found
     */
    static Optional<BlockPos> take(ServerLevel level, Settler settler) {
        MapSearches searches = MapSearches.of(level.getServer());
        Optional<BlockPos> hit = searches.search(settler.getUUID()).flatMap(MapSearches.Search::hit);
        searches.cancel(settler.getUUID());
        return hit;
    }

    /**
     * @param mission the map mission
     * @param target  its target
     * @param place   the place found in the Overworld
     * @return an exploration map named after the target, marked at the place
     */
    static ItemStack map(ServerLevel level, Mission mission, MapTarget target, BlockPos place) {
        ServerLevel overworld = level.getServer().overworld();
        ItemStack map = MapItem.create(overworld, place.getX(), place.getZ(), MAP_SCALE, true, true);
        MapItem.renderBiomePreviewMap(overworld, map);
        MapItemSavedData.addTargetDecoration(map, place, "+", target.decoration());
        map.set(DataComponents.ITEM_NAME, Component.translatable("civmod.mission.map.name", mission.title()));
        return map;
    }
}
