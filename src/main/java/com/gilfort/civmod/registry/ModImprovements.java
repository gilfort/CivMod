package com.gilfort.civmod.registry;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.JobImprovement;

import net.minecraft.core.Registry;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * The {@code civmod:improvement} registry (vault {@code Systems/Job Improvements.md}): the improvements add-ons register in
 * Java. CivMod's own come from data files; {@code Improvements} merges both.
 */
public final class ModImprovements {

    private static final DeferredRegister<JobImprovement> IMPROVEMENTS = CivModApi.improvements(CivMod.MOD_ID);

    /** The improvement registry. */
    public static final Registry<JobImprovement> REGISTRY = IMPROVEMENTS.makeRegistry(builder -> builder.sync(true));

    private ModImprovements() {
    }

    /**
     * @param modEventBus the mod event bus
     */
    public static void register(IEventBus modEventBus) {
        IMPROVEMENTS.register(modEventBus);
    }
}
