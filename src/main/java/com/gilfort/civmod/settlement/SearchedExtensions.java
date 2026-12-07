package com.gilfort.civmod.settlement;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import net.minecraft.core.BlockPos;

/**
 * Which Extension Block circles of one settlement were searched for hearths, so that a new lantern searches only its own
 * chunks ({@link Hearths}). Not saved: after a load the circles are searched once more.
 */
final class SearchedExtensions {

    private int radius;
    private Set<BlockPos> searched = Set.of();

    /**
     * @param extensions the Extension Blocks of the settlement
     * @param radius     their join radius
     * @return empty if the connected circles are as at the last call, else the ones that are new since then, which the caller
     *         searches now
     */
    Optional<List<BlockPos>> update(Collection<ExtensionBlock> extensions, int radius) {
        Set<BlockPos> connected = extensions.stream().filter(ExtensionBlock::connected).map(ExtensionBlock::pos).collect(Collectors.toSet());
        if (radius == this.radius && connected.equals(searched)) {
            return Optional.empty();
        }
        boolean widened = radius != this.radius;
        List<BlockPos> added = connected.stream().filter(pos -> widened || !searched.contains(pos)).toList();
        this.radius = radius;
        this.searched = connected;
        return Optional.of(added);
    }
}
