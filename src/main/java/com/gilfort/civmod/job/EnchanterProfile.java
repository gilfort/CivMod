package com.gilfort.civmod.job;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.OwnStep;
import com.gilfort.civmod.api.ProducingProfile;

import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;

/**
 * The Enchanter's Producing specifics (vault {@code Jobs/Enchanter.md}): it crafts no patterns (no recipe passes its empty
 * domain, and its window has no Patterns tab) and works its own step ({@link EnchanterStep}: books and enchanting a requested piece) at an enchanting table
 * ({@code civmod:stations/enchanter}). The main recipe type is only the one whose station is the table.
 */
public final class EnchanterProfile implements ProducingProfile {

    /** The Enchanter's station: enchanting tables. */
    private static final TagKey<Block> STATION = TagKey.create(Registries.BLOCK, CivMod.id("stations/enchanter"));

    private final Optional<OwnStep> step = Optional.of(new EnchanterStep());

    @Override
    public List<RecipeType<?>> recipeTypes() {
        return List.of(RecipeType.CRAFTING);
    }

    @Override
    public TagKey<Block> station(RecipeType<?> type) {
        return STATION;
    }

    @Override
    public Optional<TagKey<Item>> domain() {
        return Optional.of(InnateProfile.NO_DOMAIN);
    }

    @Override
    public boolean craftsFromPatterns() {
        return false;
    }

    @Override
    public Optional<OwnStep> ownStep() {
        return step;
    }
}
