package com.gilfort.civmod.logistics;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.gilfort.civmod.settlement.Patterns;
import com.gilfort.civmod.settlement.Settlement;

import net.minecraft.server.level.ServerLevel;

/**
 * Which producers of a settlement can make an item (vault {@code Systems/Producing Jobs.md}). Decides the request
 * status "No Craftsperson can make this": a settler of a JobBlock whose Producing Job's library has a checked pattern
 * for the item that it can use.
 */
public final class Producers {

    private Producers() {
    }

    /**
     * @param level      the level
     * @param settlement the settlement
     * @param request    an open request
     * @return whether a producer of the settlement can serve it: a plain request when one makes the thing from a pattern;
     *         a marked one only when a settler of a Job with its own work step that claims it is assigned (the Enchanter)
     */
    public static boolean canServe(ServerLevel level, Settlement settlement, Request request) {
        if (!request.marked()) {
            return canMake(level, settlement, request.item());
        }
        return settlement.blocks().stream().flatMap(block -> block.assignees().stream().filter(assignee -> Patterns.hasLibrary(block, assignee.job())))
                .anyMatch(assignee -> Patterns.profile(assignee.job()).ownStep().filter(step -> step.claims(level, request)).isPresent());
    }

    /**
     * @param level      the level
     * @param settlement the settlement
     * @param item       a plain thing
     * @param mark       the mark of an enchanted piece
     * @return whether somebody of the settlement could serve a request for the thing with that mark, before one is posted
     */
    public static boolean canEnchant(ServerLevel level, Settlement settlement, ItemKey item, EnchantMark mark) {
        return canServe(level, settlement, new Request(UUID.randomUUID(), item, 1, 0, Optional.empty(), Optional.empty(), Optional.empty(), List.of(),
                List.of(), Optional.empty(), false, mark));
    }

    /**
     * @param level      the level
     * @param settlement the settlement
     * @param item       a thing (item and relevant components)
     * @return whether a producer of the settlement can make it
     */
    public static boolean canMake(ServerLevel level, Settlement settlement, ItemKey item) {
        return settlement.blocks().stream().anyMatch(block -> block.assignees().stream()
                .anyMatch(assignee -> Patterns.hasLibrary(block, assignee.job())
                        && Patterns.usable(level, block, assignee.job()).stream().anyMatch(pattern -> pattern.output().equals(item))));
    }
}
