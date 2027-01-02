package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.mission.MapSearches;
import com.gilfort.civmod.mission.MapTarget;
import com.gilfort.civmod.mission.Mission;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.Level;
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
     * Starts the search of a map mission at its departure, from the board's place in the target's dimension; other missions have
     * none.
     *
     * @param job the settler's Mission Job at the board
     */
    static void depart(ServerLevel level, SettlerWork shell, SettlerJob job, MissionTrip trip, Mission mission) {
        if (mission.map().isEmpty()) {
            return;
        }
        int perDay = mission.map().get().match(
                biomes -> CivModConfig.MAP_SEARCH_BIOME_SAMPLES_PER_DAY.get(),
                structures -> CivModConfig.MAP_SEARCH_STRUCTURE_CANDIDATES_PER_DAY.get());
        int quota = MapSearches.quota(perDay, mission.days(), shell.effectiveLevel(job));
        List<BlockPos> reported = SettlementData.get(level).settlementAt(trip.board())
                .map(settlement -> settlement.mapMemory().of(trip.mission()))
                .orElse(List.of());
        MapSearches.of(level.getServer()).start(shell.settler().getUUID(), new MapSearches.Wanted(trip.mission(), reported),
                mission.map().get().searchStart(trip.board()), quota);
    }

    /**
     * Whether a settler due back may return: not while its search runs. Not only a query: a departed settler without a
     * search (the searches were lost) starts it again.
     *
     * @param job its Mission Job at the board; empty if it no longer has it (it returns with nothing)
     */
    static boolean isSearchOverElseRestartLost(ServerLevel level, SettlerWork shell, Optional<SettlerJob> job, MissionTrip trip,
            Mission mission) {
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
     * Ends the search of a settler back from its mission.
     *
     * @return the search, if it found a place
     */
    static Optional<MapSearches.Search> takeFound(ServerLevel level, Settler settler) {
        Optional<MapSearches.Search> found = MapSearches.of(level.getServer()).search(settler.getUUID())
                .filter(search -> search.hit().isPresent());
        cancelSearch(level, settler);
        return found;
    }

    /** Drops the search of a settler, if it has one, with whatever it found. */
    static void cancelSearch(ServerLevel level, Settler settler) {
        MapSearches.of(level.getServer()).cancel(settler.getUUID());
    }

    /**
     * The settlement gets the map of a found place and remembers the place, so that the next search for this target finds
     * another one.
     *
     * @param settlement the settlement of the Mission Board
     * @param mission    the map mission
     * @param found      the search that found the place
     * @return an exploration map named after the target, marked at the place
     */
    static ItemStack deliver(ServerLevel level, Settlement settlement, Mission mission, MapSearches.Search found) {
        BlockPos place = found.hit().orElseThrow();
        SettlementData.get(level).updateMapMemory(settlement, memory -> memory.with(found.wanted().mission(), place));
        return map(level, mission, mission.map().orElseThrow(), place);
    }

    private static ItemStack map(ServerLevel level, Mission mission, MapTarget target, BlockPos place) {
        // The search found a place there, so the level exists.
        ServerLevel searched = level.getServer().getLevel(target.dimension());
        ItemStack map = MapItem.create(searched, place.getX(), place.getZ(), MAP_SCALE, true, true);
        MapItem.renderBiomePreviewMap(searched, map);
        MapItemSavedData.addTargetDecoration(map, place, "+", target.decoration());
        map.set(DataComponents.ITEM_NAME, Component.translatable("civmod.mission.map.name", mission.title()));
        if (!target.dimension().equals(Level.OVERWORLD)) {
            // A player cannot read the coordinates off a map of another dimension before going there.
            map.set(DataComponents.LORE, new ItemLore(List.of(Component
                    .translatable("civmod.mission.map.coordinates", Integer.toString(place.getX()), Integer.toString(place.getZ()))
                    .withStyle(style -> style.withColor(ChatFormatting.GRAY).withItalic(false)))));
        }
        return map;
    }
}
