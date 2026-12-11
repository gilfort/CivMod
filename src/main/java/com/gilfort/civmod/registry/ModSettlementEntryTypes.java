package com.gilfort.civmod.registry;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.SettlementEntryType;
import com.gilfort.civmod.settlement.SettlementAchievements;
import com.gilfort.civmod.settlement.SettlementChronicle;

import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * The {@code civmod:settlement_entry_type} registry (vault {@code Systems/Chronicle.md}): static, filled at mod load and synced to
 * clients, which build the words of a Settlement Chronicle line from its type. It is a registry of its own because a settler's
 * diary speaks in the first person. CivMod registers its types through the addon API like an addon does.
 */
public final class ModSettlementEntryTypes {

    /** Registry key of {@code civmod:settlement_entry_type}. */
    public static final ResourceKey<Registry<SettlementEntryType>> KEY = CivModApi.SETTLEMENT_ENTRY_TYPE_REGISTRY;

    /** Deferred register for settlement entry types in the {@code civmod} namespace. */
    public static final DeferredRegister<SettlementEntryType> TYPES = CivModApi.settlementEntryTypes(CivMod.MOD_ID);

    /** The settlement entry type registry. */
    public static final Registry<SettlementEntryType> REGISTRY = TYPES.makeRegistry(builder -> builder.sync(true));

    /** The settlement was founded, by the player named if one placed its Center Block. */
    public static final DeferredHolder<SettlementEntryType, SettlementEntryType> FOUNDING = TYPES.register("founding",
            () -> new SettlementEntryType(SettlementChronicle::foundingText));

    /** A settler's first masterwork in a Job. */
    public static final DeferredHolder<SettlementEntryType, SettlementEntryType> FIRST_MASTERWORK = achievement("first_masterwork");

    /** A settler reached level 100 in a Job, the only level the chronicle tells. */
    public static final DeferredHolder<SettlementEntryType, SettlementEntryType> LEVEL_100 = achievement("level_100");

    /** A settler's first successful mission in a Job. */
    public static final DeferredHolder<SettlementEntryType, SettlementEntryType> FIRST_MISSION = achievement("first_mission");

    private ModSettlementEntryTypes() {
    }

    private static DeferredHolder<SettlementEntryType, SettlementEntryType> achievement(String path) {
        return TYPES.register(path, () -> SettlementAchievements.entryType(CivMod.id(path)));
    }

    /**
     * @param modEventBus the mod event bus
     */
    public static void register(IEventBus modEventBus) {
        TYPES.register(modEventBus);
    }
}
