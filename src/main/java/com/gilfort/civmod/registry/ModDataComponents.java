package com.gilfort.civmod.registry;

import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.ClerkUpgrade;
import com.gilfort.civmod.item.ScrollBinding;
import com.gilfort.civmod.improvement.Knowledge;
import com.gilfort.civmod.logistics.DeliverySlip;
import com.gilfort.civmod.luxury.LuxuryLife;
import com.gilfort.civmod.mastery.MasterworkData;
import com.gilfort.civmod.settlement.SettlementRules;
import com.mojang.serialization.Codec;

import net.minecraft.core.UUIDUtil;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Registry holder for all data component types of CivMod.
 */
public final class ModDataComponents {

    /** Deferred register for data component types in the {@code civmod} namespace. */
    public static final DeferredRegister.DataComponents DATA_COMPONENTS = DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, CivMod.MOD_ID);

    /** Level of a JobBlock item; kept when the block is broken and re-placed. */
    public static final Supplier<DataComponentType<Integer>> JOB_LEVEL = DATA_COMPONENTS.registerComponentType("job_level",
            builder -> builder.persistent(Codec.intRange(1, 5)).networkSynchronized(ByteBufCodecs.VAR_INT));

    /** Ledgers used on a Clerk JobBlock item (vault {@code Jobs/Clerk.md}); kept when the block is broken and re-placed. */
    public static final Supplier<DataComponentType<Integer>> LEDGERS = DATA_COMPONENTS.registerComponentType("ledgers",
            builder -> builder.persistent(Codec.intRange(0, SettlementRules.MAX_LEDGERS)).networkSynchronized(ByteBufCodecs.VAR_INT));

    /** The upgrades of a Clerk JobBlock item (vault {@code Jobs/Clerk.md}); kept when the block is broken and re-placed. */
    public static final Supplier<DataComponentType<Set<ClerkUpgrade>>> CLERK_UPGRADES = DATA_COMPONENTS.registerComponentType("clerk_upgrades",
            builder -> builder.persistent(ClerkUpgrade.SET_CODEC).networkSynchronized(ClerkUpgrade.SET_STREAM_CODEC));

    /** The upgrades of a Mission Board item (vault {@code Systems/Mission Jobs.md}); kept when the block is broken and re-placed. */
    public static final Supplier<DataComponentType<Set<Identifier>>> BOARD_UPGRADES = DATA_COMPONENTS.registerComponentType("board_upgrades",
            builder -> builder.persistent(Identifier.CODEC.listOf().<Set<Identifier>>xmap(Set::copyOf, upgrades -> upgrades.stream().sorted().toList()))
                    .networkSynchronized(Identifier.STREAM_CODEC.apply(ByteBufCodecs.list())
                            .map(Set::copyOf, upgrades -> upgrades.stream().sorted().toList())));

    /**
     * Starter tool of a new JobBlock item: put into the block's inventory on its first placement. A broken JobBlock
     * drops without it, so breaking and re-placing never creates tools.
     */
    public static final Supplier<DataComponentType<Holder<Item>>> STARTER_TOOL = DATA_COMPONENTS.registerComponentType("starter_tool",
            builder -> builder.persistent(Item.CODEC).networkSynchronized(Item.STREAM_CODEC));

    /** What a Scroll of Assignment is bound to. */
    public static final Supplier<DataComponentType<ScrollBinding>> SCROLL_BINDING = DATA_COMPONENTS.registerComponentType("scroll_binding",
            builder -> builder.persistent(ScrollBinding.CODEC).networkSynchronized(ScrollBinding.STREAM_CODEC));

    /** The order written on a Delivery Slip (vault {@code Jobs/Deliveryman.md}); a plain slip has none yet. */
    public static final Supplier<DataComponentType<DeliverySlip>> DELIVERY_SLIP = DATA_COMPONENTS.registerComponentType("delivery_slip",
            builder -> builder.persistent(DeliverySlip.CODEC).networkSynchronized(DeliverySlip.STREAM_CODEC));

    /** The effects and the maker of a masterwork (vault {@code Systems/Producing Jobs.md}); the other masterwork components are worked out from it. */
    public static final Supplier<DataComponentType<MasterworkData>> MASTERWORK = DATA_COMPONENTS.registerComponentType("masterwork",
            builder -> builder.persistent(MasterworkData.CODEC).networkSynchronized(MasterworkData.STREAM_CODEC));

    /** The days an item has left in a settler's luxury slot (vault {@code Systems/Needs.md}); an item that never lay there has none. */
    public static final Supplier<DataComponentType<LuxuryLife>> LUXURY_LIFE = DATA_COMPONENTS.registerComponentType("luxury_life",
            builder -> builder.persistent(LuxuryLife.CODEC).networkSynchronized(LuxuryLife.STREAM_CODEC));

    private ModDataComponents() {
    }

    /**
     * Attaches the data component register to the mod event bus.
     *
     * @param modEventBus the mod-specific event bus
     */
    public static void register(IEventBus modEventBus) {
        DATA_COMPONENTS.register(modEventBus);
    }

    /** What is written in a Book of Knowledge; an empty book has none. */
    public static final Supplier<DataComponentType<Knowledge>> KNOWLEDGE = DATA_COMPONENTS.registerComponentType("knowledge",
            builder -> builder.persistent(Knowledge.CODEC).networkSynchronized(Knowledge.STREAM_CODEC));

    /** Marks the book a settler is writing or reading ({@code BookTask}). */
    public static final Supplier<DataComponentType<UUID>> BOOK_TASK = DATA_COMPONENTS.registerComponentType("book_task",
            builder -> builder.persistent(UUIDUtil.CODEC));
}
