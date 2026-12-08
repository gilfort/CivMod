package com.gilfort.civmod.registry;

import java.util.Optional;
import java.util.function.Supplier;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.VillagerConversion;
import com.mojang.serialization.Codec;

import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * Registry holder for all data attachment types of CivMod.
 */
public final class ModAttachments {

    /** Deferred register for attachment types in the {@code civmod} namespace. */
    public static final DeferredRegister<AttachmentType<?>> ATTACHMENT_TYPES = DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, CivMod.MOD_ID);

    /**
     * The Remaining Heat of a station a fuel-burning Producing Job works at (vault {@code Jobs/Smelter.md}), in ticks of
     * vanilla burn time, kept on the station's block entity: it survives the day and the settler, and goes with the
     * block when it is broken.
     */
    public static final Supplier<AttachmentType<Integer>> REMAINING_HEAT = ATTACHMENT_TYPES.register("remaining_heat",
            () -> AttachmentType.builder(() -> 0).serialize(Codec.INT.fieldOf("ticks"), heat -> heat > 0).build());

    /**
     * The recommended level of the Villager mission a vanilla Villager came with (vault {@code Jobs/Adventurer.md}), kept on the
     * Villager for its conversion into a Settler; 0 for a Villager that did not come from a mission.
     */
    public static final Supplier<AttachmentType<Integer>> MISSION_LEVEL = ATTACHMENT_TYPES.register("mission_level",
            () -> AttachmentType.builder(() -> 0).serialize(Codec.INT.fieldOf("level"), level -> level > 0).build());

    /**
     * The place a mission names for the Villagers it brings (vault {@code Systems/Settler Origin.md}), kept on the Villager for its
     * conversion into a Settler; empty for a Villager that did not come from such a mission.
     */
    public static final Supplier<AttachmentType<Optional<Identifier>>> MISSION_PLACE = ATTACHMENT_TYPES.register("mission_place",
            () -> AttachmentType.<Optional<Identifier>>builder(Optional::empty)
                    .serialize(Identifier.CODEC.optionalFieldOf("place"), Optional::isPresent).build());

    /**
     * Game time until which a Villager is Receptive for the conversion food (vault {@code Systems/NPC Population.md}); not
     * saved, the window is only 60 s.
     */
    public static final Supplier<AttachmentType<Long>> RECEPTIVE_UNTIL = ATTACHMENT_TYPES.register("receptive_until",
            () -> AttachmentType.builder(() -> 0L).build());

    /**
     * Game time from which the Knight's protection looks for a Knight again for a mob that goes for a civilian (vault
     * {@code Jobs/Knight.md}); not saved, the wait is a second.
     */
    public static final Supplier<AttachmentType<Long>> NEXT_PROTECTOR_SEARCH = ATTACHMENT_TYPES.register("next_protector_search",
            () -> AttachmentType.builder(() -> 0L).build());

    /**
     * The running conversion of a Villager into a Settler (vault {@code Systems/NPC Population.md}); synced so clients
     * show the Villager shaking. Its bed reservation is kept by the settlement.
     */
    public static final Supplier<AttachmentType<VillagerConversion.Conversion>> CONVERSION = ATTACHMENT_TYPES.register("conversion",
            () -> AttachmentType.builder(() -> VillagerConversion.Conversion.NONE)
                    .serialize(VillagerConversion.Conversion.CODEC.fieldOf("conversion"))
                    .sync(VillagerConversion.Conversion.STREAM_CODEC)
                    .build());

    /**
     * Whether a player has had the free Settler's Handbook (vault {@code Systems/Handbook.md}), saved with the player and
     * kept through a death.
     */
    public static final Supplier<AttachmentType<Boolean>> HANDBOOK_RECEIVED = ATTACHMENT_TYPES.register("handbook_received",
            () -> AttachmentType.builder(() -> false).serialize(Codec.BOOL.fieldOf("received"), received -> received)
                    .copyOnDeath().build());

    private ModAttachments() {
    }

    /**
     * Attaches the attachment type register to the mod event bus.
     *
     * @param modEventBus the mod-specific event bus
     */
    public static void register(IEventBus modEventBus) {
        ATTACHMENT_TYPES.register(modEventBus);
    }
}
