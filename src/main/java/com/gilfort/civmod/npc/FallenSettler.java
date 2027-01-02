package com.gilfort.civmod.npc;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import com.gilfort.civmod.chronicle.Chronicle;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.origin.SettlerPast;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import org.slf4j.Logger;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;

/**
 * What a {@link Corpse} keeps of its dead settler: everything a revival needs.
 * <p>
 * The death releases jobs, bed and membership like any other, so the saved settler holds none of them; what to give back is
 * kept beside it.
 *
 * @param savedSettler the settler as saved right after the release, as a revival loads it: alive, with its UUID, name,
 *                     looks, race, skills, XP, diary, food, needs and the whole gear (belt, offhand, pockets, armor)
 * @param settlementId the settlement it was a member of
 * @param jobs         the jobs it held, in priority order
 * @param bed          the head of the bed it owned
 * @param deathDay     the day it died ({@link DayClock})
 * @param look         what the lying body shows
 * @param cause        how it died, as the death message of the settler (it names the attacker, if there was one); empty for
 *                     a corpse made before the cause was kept
 */
public record FallenSettler(CompoundTag savedSettler, int settlementId, List<OldJob> jobs, Optional<BlockPos> bed, long deathDay,
        Look look, Optional<Component> cause) {

    /**
     * A job the dead settler held.
     *
     * @param job          the job, with its JobBlock and the "Auto" switch of a Deliveryman
     * @param libraryLimit the checkmark limit the JobBlock's pattern library kept for the settler
     */
    public record OldJob(SettlerJob job, Optional<Integer> libraryLimit) {

        static final Codec<OldJob> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                SettlerJob.CODEC.fieldOf("job").forGetter(OldJob::job),
                Codec.INT.optionalFieldOf("library_limit").forGetter(OldJob::libraryLimit)
        ).apply(instance, OldJob::new));
    }

    /**
     * What the body shows.
     *
     * @param skin   the saved skin id
     * @param pieces the shown pieces in the order head, chest, legs, feet; empty stacks for a race that shows none
     */
    public record Look(Identifier skin, List<ItemStack> pieces) {

        static final Codec<Look> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("skin").forGetter(Look::skin),
                // A removed mod's piece is not worth losing the corpse over.
                ItemStack.OPTIONAL_CODEC.listOf().lenientOptionalFieldOf("pieces", List.of()).forGetter(Look::pieces)
        ).apply(instance, Look::new));

        static Look of(Settler settler) {
            return new Look(settler.getSkin(), ClothingRules.SLOTS.stream()
                    .map(slot -> settler.showsClothes() ? settler.getItemBySlot(slot).copy() : ItemStack.EMPTY).toList());
        }

        /**
         * @param index a position in {@link ClothingRules#SLOTS}
         * @return the piece shown there, empty for none
         */
        public ItemStack worn(int index) {
            return index < pieces.size() ? pieces.get(index) : ItemStack.EMPTY;
        }
    }

    private static final Logger LOGGER = LogUtils.getLogger();

    /** Save codec; an Undertaker saves the settler it carries with it. */
    public static final Codec<FallenSettler> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            CompoundTag.CODEC.fieldOf("settler").forGetter(FallenSettler::savedSettler),
            Codec.INT.fieldOf("settlement").forGetter(FallenSettler::settlementId),
            // A removed addon's Job costs the old jobs, not the settler.
            OldJob.CODEC.listOf().lenientOptionalFieldOf("jobs", List.of()).forGetter(FallenSettler::jobs),
            BlockPos.CODEC.optionalFieldOf("bed").forGetter(FallenSettler::bed),
            Codec.LONG.fieldOf("death_day").forGetter(FallenSettler::deathDay),
            Look.CODEC.fieldOf("look").forGetter(FallenSettler::look),
            ComponentSerialization.CODEC.optionalFieldOf("cause").forGetter(FallenSettler::cause)
    ).apply(instance, FallenSettler::new));

    /**
     * @return the UUID of the settler, which a revival gives back
     * @throws IllegalStateException if the saved settler has none
     */
    public UUID settlerId() {
        return savedSettler.read(Entity.TAG_UUID, UUIDUtil.CODEC)
                .orElseThrow(() -> new IllegalStateException("The saved settler has no UUID: " + savedSettler));
    }

    /**
     * @param level the level
     * @return the name the settler had, or the plain name of its kind if it had none
     */
    public Component name(ServerLevel level) {
        return read(level, ProblemReporter.Collector.EMPTY_ROOT, input -> input.read(Entity.TAG_CUSTOM_NAME, ComponentSerialization.CODEC)
                .orElseGet(() -> ModEntityTypes.SETTLER.get().getDescription()));
    }

    /**
     * @param level the level
     * @return copies of the gear, one stack per slot of the settler's inventory (see the slot constants of {@link Settler})
     */
    public List<ItemStack> gear(ServerLevel level) {
        NonNullList<ItemStack> slots = NonNullList.withSize(Settler.INVENTORY_SIZE, ItemStack.EMPTY);
        return read(level, ProblemReporter.Collector.EMPTY_ROOT, input -> {
            ContainerHelper.loadAllItems(input, slots);
            return slots;
        });
    }

    /**
     * @param level the level
     * @return the diary the settler kept, oldest entry first; empty for a settler without one
     */
    public List<DiaryEntry> diary(ServerLevel level) {
        return chronicle(level).entries();
    }

    /**
     * @param level the level
     * @return the chronicle the settler had; empty for a settler without one
     */
    Chronicle chronicle(ServerLevel level) {
        return read(level, ProblemReporter.Collector.EMPTY_ROOT,
                input -> input.read(SettlerPast.CHRONICLE_KEY, Chronicle.CODEC).orElse(Chronicle.EMPTY));
    }

    /**
     * @return the same dead settler with an empty inventory: what a grave holds once the gear went to the drop-off of the Mortuary,
     *         so a settler revived from it comes back without its former gear
     */
    public FallenSettler withoutGear() {
        CompoundTag stripped = savedSettler.copy();
        stripped.remove(ContainerHelper.TAG_ITEMS);
        return new FallenSettler(stripped, settlementId, jobs, bed, deathDay, look, cause);
    }

    /**
     * Drops the gear on the ground where an entity stands: a corpse whose window is over, or an Undertaker that carries the
     * dead settler.
     *
     * @param level the level
     * @param at    the entity the gear drops at
     */
    void dropGear(ServerLevel level, Entity at) {
        Containers.dropContents(level, at, new SimpleContainer(gear(level).toArray(ItemStack[]::new)));
    }

    /**
     * @param level the level
     * @return the settlement it was a member of, empty if that is gone by now
     */
    Optional<Settlement> settlement(ServerLevel level) {
        return SettlementData.get(level).settlement(settlementId);
    }

    /**
     * Reads the saved settler; what the read finds wrong is logged under {@code path}.
     *
     * @param level  the level
     * @param path   where in the log the saved settler is named
     * @param reader what to read from it
     * @return what the reader returns
     */
    <T> T read(ServerLevel level, ProblemReporter.PathElement path, Function<ValueInput, T> reader) {
        try (ProblemReporter.ScopedCollector reporter = new ProblemReporter.ScopedCollector(path, LOGGER)) {
            return reader.apply(TagValueInput.create(reporter, level.registryAccess(), savedSettler));
        }
    }
}
