package com.gilfort.civmod.mission;

import java.util.Optional;

import com.gilfort.civmod.CivMod;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.NewDatapackRegistryEvent;

/**
 * The {@code civmod:board_upgrade} datapack registry: the upgrades of the Mission Board, loaded at server start from
 * {@code data/<namespace>/civmod/board_upgrade/} and synced to clients (tooltips and the board window name them).
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class BoardUpgrades {

    /** Registry key of {@code civmod:board_upgrade}. */
    public static final ResourceKey<Registry<BoardUpgrade>> KEY = ResourceKey.createRegistryKey(CivMod.id("board_upgrade"));

    private BoardUpgrades() {
    }

    @SubscribeEvent
    static void onNewRegistry(NewDatapackRegistryEvent event) {
        event.worldRegistry(KEY, BoardUpgrade.CODEC, BoardUpgrade.CODEC);
    }

    /**
     * @param registries the registry access of a level
     * @param stack      an item stack
     * @return the id of the upgrade the item installs, if it is one
     */
    public static Optional<Identifier> of(HolderLookup.Provider registries, ItemStack stack) {
        return registries.lookupOrThrow(KEY).listElements().filter(upgrade -> stack.is(upgrade.value().item()))
                .map(upgrade -> upgrade.key().identifier()).findFirst();
    }

    /**
     * @param registries the registry access of a level
     * @param id         an upgrade id
     * @return the item that installs it, empty if no datapack defines it
     */
    public static Optional<ItemStack> item(HolderLookup.Provider registries, Identifier id) {
        return registries.lookupOrThrow(KEY).get(ResourceKey.create(KEY, id)).map(Holder.Reference::value)
                .map(upgrade -> new ItemStack(upgrade.item()));
    }
}
