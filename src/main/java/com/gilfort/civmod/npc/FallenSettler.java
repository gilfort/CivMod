package com.gilfort.civmod.npc;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import org.slf4j.Logger;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

/**
 * What a {@link Corpse} keeps of its dead settler: everything a revival needs.
 * <p>
 * The death releases jobs, bed and membership like any other, so the saved settler holds none of them; what to give back is
 * kept beside it.
 *
 * @param settler      the settler as saved right after the release, with its UUID, name, looks, race, skills, XP, diary and
 *                     the whole gear (belt, offhand, pockets, armor)
 * @param settlementId the settlement it was a member of
 * @param jobs         the jobs it held, in priority order
 * @param bed          the head of the bed it owned
 * @param deathDay     the day it died ({@link DayClock})
 * @param look         what the lying body shows
 */
public record FallenSettler(CompoundTag settler, int settlementId, List<OldJob> jobs, Optional<BlockPos> bed, long deathDay,
        Look look) {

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
     * @param skin   the skin index
     * @param pieces the shown pieces in the order head, chest, legs, feet; empty stacks for a race that shows none
     */
    public record Look(int skin, List<ItemStack> pieces) {

        static final Codec<Look> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("skin").forGetter(Look::skin),
                // A removed mod's piece is not worth losing the corpse over.
                ItemStack.OPTIONAL_CODEC.listOf().lenientOptionalFieldOf("pieces", List.of()).forGetter(Look::pieces)
        ).apply(instance, Look::new));

        private static Look of(Settler settler) {
            return new Look(settler.getSkin(), ClothingRules.SLOTS.stream().map(slot -> settler.getItemBySlot(slot).copy()).toList());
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

    static final Codec<FallenSettler> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            CompoundTag.CODEC.fieldOf("settler").forGetter(FallenSettler::settler),
            Codec.INT.fieldOf("settlement").forGetter(FallenSettler::settlementId),
            // A removed addon's Job costs the old jobs, not the settler.
            OldJob.CODEC.listOf().lenientOptionalFieldOf("jobs", List.of()).forGetter(FallenSettler::jobs),
            BlockPos.CODEC.optionalFieldOf("bed").forGetter(FallenSettler::bed),
            Codec.LONG.fieldOf("death_day").forGetter(FallenSettler::deathDay),
            Look.CODEC.fieldOf("look").forGetter(FallenSettler::look)
    ).apply(instance, FallenSettler::new));

    /**
     * Releases a dead member from its settlement as every death does and keeps what a revival needs. The gear stays with
     * the settler; the buffers of its jobs are handled as when a job is taken away.
     *
     * @param level      the level
     * @param settler    the settler that just died
     * @param settlement its settlement
     * @return what its corpse keeps
     */
    static FallenSettler release(ServerLevel level, Settler settler, Settlement settlement) {
        // Read before the release, which forgets them.
        List<OldJob> jobs = settler.getJobs().stream()
                .map(job -> new OldJob(job, JobBlockSite.blockAt(level, job.jobBlock())
                        .flatMap(block -> block.workerLimit(job.jobType(), settler.getUUID()))))
                .toList();
        Optional<BlockPos> bed = settlement.bedOf(settler.getUUID());
        // The release runs on empty hands and pockets, so nothing in it can use or move the gear.
        SimpleContainer inventory = settler.getInventory();
        List<ItemStack> gear = new ArrayList<>(inventory.getItems());
        inventory.clearContent();
        settler.leaveSettlement(level);
        for (int slot = 0; slot < gear.size(); slot++) {
            inventory.setItem(slot, gear.get(slot));
        }
        return new FallenSettler(save(level, settler), settlement.id(), jobs, bed, DayClock.day(level), Look.of(settler));
    }

    private static CompoundTag save(ServerLevel level, Settler settler) {
        try (ProblemReporter.ScopedCollector reporter = new ProblemReporter.ScopedCollector(settler.problemPath(), LOGGER)) {
            TagValueOutput output = TagValueOutput.createWithContext(reporter, level.registryAccess());
            settler.saveWithoutId(output);
            return output.buildResult();
        }
    }

    /**
     * @param level the level
     * @return copies of the gear, one stack per slot of the settler's inventory (see the slot constants of {@link Settler})
     */
    public List<ItemStack> gear(ServerLevel level) {
        NonNullList<ItemStack> slots = NonNullList.withSize(Settler.INVENTORY_SIZE, ItemStack.EMPTY);
        try (ProblemReporter.ScopedCollector reporter = new ProblemReporter.ScopedCollector(LOGGER)) {
            ContainerHelper.loadAllItems(TagValueInput.create(reporter, level.registryAccess(), settler), slots);
        }
        return slots;
    }
}
