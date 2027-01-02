package com.gilfort.civmod.menu;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.BiomeBonus;
import com.gilfort.civmod.api.BiomePosition;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.job.BiomeBonuses;
import com.gilfort.civmod.job.MissionTrip;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerSkins;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Bonuses;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.GuardMode;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.JobPlaces;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.ToolPreference;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

/**
 * What the "Workers" tab of a JobBlock shows and the header tooltip reads (vault {@code Systems/JobBlock.md},
 * {@code Systems/GUI.md}): the block's settlement state, one {@link Worker} per settler, the offered Jobs with their
 * places, the block options, today's biome and the Center Block's blessing. The server reads it while the window is open
 * and sends it whenever it changed ({@link Sync}); the client only renders it. Times are absolute clock values of the
 * overworld clock; the client counts down with the same clock, so a running blessing or mission sends nothing.
 *
 * @param settlementName  the settlement name (or "unnamed" text)
 * @param inSettlement    whether the block belongs to a settlement
 * @param connected       whether the block is connected to the settlement chain
 * @param distance        distance to the nearest connected JobBlock (unconnected only)
 * @param required        distance needed to connect (unconnected only)
 * @param workers         the settlers working this JobBlock: Job, level and mission state
 * @param places          the offered Jobs with taken / places
 * @param collectLeaves   whether a Lumberjack also collects leaves
 * @param byDeliveryman   whether Deliverymen carry a Craftsperson's results ("Delivery: Deliveryman")
 * @param biome           today's biome and its effects
 * @param blessingEnd     at the Center Block: the clock value at which the settlement's work speed blessing ends, 0 = none
 * @param storageUnlinked whether this is a Clerk JobBlock without a linked container (the header asks to link one)
 * @param options         the options a JobBlock window switches: treasure, automatic supply, the mode of a Guard Post
 */
public record WorkersTabData(Component settlementName, boolean inSettlement, boolean connected, int distance, int required, List<Worker> workers,
        List<JobPlaces.Line> places, boolean collectLeaves, boolean byDeliveryman, Biome biome, long blessingEnd, boolean storageUnlinked,
        Options options) {

    /** Before the first sync, and for a block that is not registered. */
    public static final WorkersTabData EMPTY = new WorkersTabData(Component.empty(), false, false, 0, 0, List.of(), List.of(), false, false,
            Biome.NONE, 0L, false, Options.DEFAULT);

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, WorkersTabData> STREAM_CODEC = StreamCodec.composite(
            ComponentSerialization.STREAM_CODEC, WorkersTabData::settlementName,
            ByteBufCodecs.BOOL, WorkersTabData::inSettlement,
            ByteBufCodecs.BOOL, WorkersTabData::connected,
            ByteBufCodecs.VAR_INT, WorkersTabData::distance,
            ByteBufCodecs.VAR_INT, WorkersTabData::required,
            Worker.STREAM_CODEC.apply(ByteBufCodecs.list()), WorkersTabData::workers,
            JobPlaces.Line.STREAM_CODEC.apply(ByteBufCodecs.list()), WorkersTabData::places,
            ByteBufCodecs.BOOL, WorkersTabData::collectLeaves,
            ByteBufCodecs.BOOL, WorkersTabData::byDeliveryman,
            Biome.STREAM_CODEC, WorkersTabData::biome,
            ByteBufCodecs.VAR_LONG, WorkersTabData::blessingEnd,
            ByteBufCodecs.BOOL, WorkersTabData::storageUnlinked,
            Options.STREAM_CODEC, WorkersTabData::options,
            WorkersTabData::new);

    /**
     * @param settlementName  the settlement name
     * @param inSettlement    whether the block belongs to a settlement
     * @param connected       whether it is connected
     * @param distance        distance to the nearest connected JobBlock
     * @param required        distance needed to connect
     * @param workers         the workers
     * @param places          the offered Jobs
     * @param collectLeaves   leaf collection
     * @param byDeliveryman   delivery
     * @param biome           today's biome
     * @param blessingEnd     the end of the blessing
     * @param storageUnlinked whether the Clerk has no linked container
     * @param options         the block options
     */
    public WorkersTabData {
        workers = List.copyOf(workers);
        places = List.copyOf(places);
    }

    /**
     * The options a JobBlock window switches.
     *
     * @param treasure   whether a Fisherman may catch treasure (the "Treasure" toggle of its JobBlock)
     * @param autoSupply whether a Clerk gets missing tools, food and clothing made and delivered for its settlers (the "Auto supply" toggle)
     * @param guardMode  the mode of a Guard Post (the mode button of its window)
     * @param toolPreference whether a Clerk's supply takes and orders the best or the smallest tool (the tool toggle)
     */
    public record Options(boolean treasure, boolean autoSupply, GuardMode guardMode, ToolPreference toolPreference) {

        /** The options of a block that has none set. */
        public static final Options DEFAULT = new Options(true, true, GuardMode.GUARD, ToolPreference.BEST);

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Options> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, Options::treasure,
                ByteBufCodecs.BOOL, Options::autoSupply,
                GuardMode.STREAM_CODEC, Options::guardMode,
                ToolPreference.STREAM_CODEC, Options::toolPreference,
                Options::new);
    }

    /**
     * @return whether a Fisherman may catch treasure
     */
    public boolean treasure() {
        return options.treasure();
    }

    /**
     * @return whether a Clerk's automatic supply is on
     */
    public boolean autoSupply() {
        return options.autoSupply();
    }

    /**
     * @return the tool preference of a Clerk's supply
     */
    public ToolPreference toolPreference() {
        return options.toolPreference();
    }

    /**
     * @return the mode of the Guard Post
     */
    public GuardMode guardMode() {
        return options.guardMode();
    }

    /**
     * @return for an unconnected block: whether the settlement has no connected block to reach
     */
    public boolean nothingToReach() {
        return required == 0;
    }

    /**
     * @return the settlers working this JobBlock with their Job
     */
    public List<SettlementBlock.Assignee> assignees() {
        return workers.stream().map(Worker::assignee).toList();
    }

    /**
     * @param now the overworld clock value now
     * @return the ticks the blessing still acts, 0 = none
     */
    public long blessingLeft(long now) {
        return Math.max(0L, blessingEnd - now);
    }

    /**
     * Today's biome of the JobBlock's Job (vault {@code Systems/JobBlock.md}, decisions on biome bonuses).
     *
     * @param biome   today's biome, empty while no biome is known
     * @param effects its effects ({@link BiomeBonusText#effects}), empty without an effect
     */
    public record Biome(Optional<Component> biome, List<Component> effects) {

        /** No biome known. */
        public static final Biome NONE = new Biome(Optional.empty(), List.of());

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Biome> STREAM_CODEC = StreamCodec.composite(
                ComponentSerialization.STREAM_CODEC.apply(ByteBufCodecs::optional), Biome::biome,
                ComponentSerialization.STREAM_CODEC.apply(ByteBufCodecs.list()), Biome::effects,
                Biome::new);

        /**
         * @param biome   today's biome
         * @param effects its effects
         */
        public Biome {
            effects = List.copyOf(effects);
        }

        /** @return today's biome with its effects ("Desert · Ore chance ×1.5"), empty while no biome is known */
        public Optional<Component> today() {
            return biome.map(name -> BiomeBonusText.line(name, effects));
        }

        /**
         * Today's biome of a JobBlock. Jobs that read the JobBlock's biome (Logistics, Guard, Service) share it, so their
         * effects are listed together: a Clerk block shows the Clerk's and the Deliveryman's. A Job with work places
         * shows its own.
         */
        private static Biome of(ServerLevel level, BlockPos pos, Job blockJob, List<Job> offered,
                List<SettlementBlock.Assignee> assignees) {
            List<Job> jobs = BiomeBonuses.position(blockJob) != BiomePosition.JOB_BLOCK ? List.of(blockJob)
                    : offered.stream().filter(job -> BiomeBonuses.position(job) == BiomePosition.JOB_BLOCK).toList();
            Optional<Component> name = Optional.empty();
            Set<Component> effects = new LinkedHashSet<>();
            for (Job job : jobs) {
                // The block's own Job also stands for settlers holding another one (a Specialization at its own work place).
                List<SettlementBlock.Assignee> holders = jobs.size() == 1 ? assignees
                        : assignees.stream().filter(assignee -> assignee.job() == job).toList();
                Resolved today = resolve(level, pos, job, holders);
                name = name.or(() -> BiomeBonusText.biome(today.bonus()));
                effects.addAll(BiomeBonusText.effects(today.job(), today.bonus()));
            }
            return new Biome(name, List.copyOf(effects));
        }

        /**
         * A bonus and the Job it was resolved for.
         *
         * @param job   the Job
         * @param bonus its bonus
         */
        private record Resolved(Job job, BiomeBonus bonus) {
        }

        /**
         * Today's bonus of the first loaded holder that has a biome; without such a settler the one the Job reads without
         * a work place (a Logistics Job's JobBlock).
         */
        private static Resolved resolve(ServerLevel level, BlockPos pos, Job job, List<SettlementBlock.Assignee> holders) {
            for (SettlementBlock.Assignee assignee : holders) {
                if (level.getEntity(assignee.id()) instanceof Settler settler) {
                    BiomeBonus today = CivModApi.biomeBonus(settler, pos);
                    if (today.biome().isPresent()) {
                        return new Resolved(assignee.job(), today);
                    }
                }
            }
            return new Resolved(job, BiomeBonuses.today(level, job, pos, null));
        }
    }

    /**
     * A row of the Workers tab: a settler working the JobBlock (vault {@code Systems/GUI.md}, "Info becomes Workers").
     *
     * @param assignee the settler and the Job it holds here
     * @param loaded   whether the settler entity is loaded (only then its window opens and its level is known)
     * @param level    its skill level in that Job, 0 while unloaded
     * @param skin     the skin it shows ({@code Settler#shownSkin}), the base skin while unloaded
     * @param away     where it is while away (a mission, or the Nether), empty at home (also while it only reserved a mission)
     * @param auto     for a Deliveryman: its "Auto" switch (whether it also takes the automatic tasks); true for the others
     */
    public record Worker(SettlementBlock.Assignee assignee, boolean loaded, int level, Identifier skin, Optional<Away> away, boolean auto) {

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Worker> STREAM_CODEC = StreamCodec.composite(
                SettlementBlock.Assignee.STREAM_CODEC, Worker::assignee,
                ByteBufCodecs.BOOL, Worker::loaded,
                ByteBufCodecs.VAR_INT, Worker::level,
                Identifier.STREAM_CODEC, Worker::skin,
                Away.STREAM_CODEC.apply(ByteBufCodecs::optional), Worker::away,
                ByteBufCodecs.BOOL, Worker::auto,
                Worker::new);

        /**
         * A mission a worker is away on, or its time in the Nether.
         *
         * @param mission    the mission id, empty for a Netherminer in the Nether
         * @param returnTime the overworld clock value of a mission's return; the client counts the days down ({@link #daysLeft})
         */
        public record Away(Optional<Identifier> mission, long returnTime) {

            /** A Netherminer behind the portal. */
            static final Away IN_THE_NETHER = new Away(Optional.empty(), 0L);

            /** Network codec. */
            public static final StreamCodec<RegistryFriendlyByteBuf, Away> STREAM_CODEC = StreamCodec.composite(
                    Identifier.STREAM_CODEC.apply(ByteBufCodecs::optional), Away::mission,
                    ByteBufCodecs.VAR_LONG, Away::returnTime,
                    Away::new);
        }

        /**
         * @param level    the level
         * @param assignee the settler and its Job at the JobBlock
         * @return its row; a settler whose entity is not loaded has its name and Job only
         */
        static Worker of(ServerLevel level, BlockPos jobBlock, SettlementBlock.Assignee assignee) {
            if (!(level.getEntity(assignee.id()) instanceof Settler settler)) {
                return new Worker(assignee, false, 0, SettlerSkins.BASE, Optional.empty(), true);
            }
            Optional<Away> away = settler.getWork().isInNether() ? Optional.of(Away.IN_THE_NETHER)
                    : settler.getWork().missionTrip().filter(MissionTrip::departed)
                            .map(trip -> new Away(Optional.of(trip.mission()), trip.returnTime()));
            boolean auto = settler.getJobs().stream().filter(job -> job.jobBlock().equals(jobBlock)).findFirst().map(SettlerJob::auto).orElse(true);
            return new Worker(assignee, true, settler.getSkills().get(assignee.job()).level(), settler.shownSkin(), away, auto);
        }

        /**
         * @param now        the world time
         * @param returnTime the world time of the return
         * @return the whole days until then, rounded up, at least 1 ("back in 2 d")
         */
        public static int daysLeft(long now, long returnTime) {
            return (int) Math.max(1L, Math.ceilDiv(returnTime - now, DayClock.DAY_TICKS));
        }

        /**
         * @return whether a click on the head or name opens the settler window (loaded and not away)
         */
        public boolean opensWindow() {
            return loaded && away.isEmpty();
        }
    }

    /**
     * @param level    the dimension
     * @param pos      the JobBlock position
     * @param jobType  the offered job
     * @param jobLevel the JobBlock level
     * @return the current data of that JobBlock
     */
    public static WorkersTabData of(ServerLevel level, BlockPos pos, Job jobType, int jobLevel) {
        SettlementManager.Status status = SettlementWorld.status(level, pos);
        Optional<Settlement> settlement = status.settlement();
        Optional<SettlementBlock> block = JobBlockSite.blockAt(level, pos);
        List<SettlementBlock.Assignee> assignees = block.map(SettlementBlock::assignees).orElse(List.of());
        List<Worker> workers = new ArrayList<>();
        for (SettlementBlock.Assignee assignee : assignees) {
            workers.add(Worker.of(level, pos, assignee));
        }
        return new WorkersTabData(settlement.map(Settlement::displayName).orElse(Component.empty()),
                settlement.isPresent(), status.connected(), status.distance(), status.required(), workers,
                JobPlaces.lines(jobType, jobLevel, block.map(JobPlaces::offered).orElseGet(() -> JobPlaces.offered(jobType)),
                        assignees, block.map(SettlementBlock::autoAssign).orElse(Set.of())),
                block.map(SettlementBlock::collectLeaves).orElse(false), block.map(SettlementBlock::byDeliveryman).orElse(false),
                Biome.of(level, pos, jobType, block.map(JobPlaces::offered).orElseGet(() -> JobPlaces.offered(jobType)), assignees),
                blessingEnd(settlement, block, level.getOverworldClockTime()),
                jobType == ModJobs.CLERK.get() && block.map(found -> found.storage().isEmpty()).orElse(false),
                new Options(block.map(SettlementBlock::treasure).orElse(true), block.map(SettlementBlock::autoSupply).orElse(true),
                        block.map(found -> found.guard().mode()).orElse(GuardMode.GUARD),
                        block.map(SettlementBlock::toolPreference).orElse(ToolPreference.BEST)));
    }

    private static long blessingEnd(Optional<Settlement> settlement, Optional<SettlementBlock> block, long now) {
        if (settlement.isPresent() && block.isPresent() && block.get().isCenter()) {
            long left = settlement.get().bonuses().remaining(Bonuses.Kind.WORK_SPEED, now);
            return left > 0 ? now + left : 0L;
        }
        return 0L;
    }

    /**
     * Server → client: the Workers tab of the open menu changed.
     *
     * @param containerId the menu's container id
     * @param tab         the tab
     */
    public record Sync(int containerId, WorkersTabData tab) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Sync> TYPE = new Type<>(CivMod.id("workers_tab"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Sync::containerId,
                WorkersTabData.STREAM_CODEC, Sync::tab,
                Sync::new);

        @Override
        public Type<Sync> type() {
            return TYPE;
        }
    }

    /**
     * Client → server: switch the automatic assignment of one Job line, named by its Job, not its place in the list.
     *
     * @param containerId the menu's container id
     * @param job         the Job of the line
     * @param on          the wanted state
     */
    public record Auto(int containerId, Job job, boolean on) implements CustomPacketPayload {

        /** Payload type. */
        public static final Type<Auto> TYPE = new Type<>(CivMod.id("workers_tab_auto"));

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Auto> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Auto::containerId,
                Job.STREAM_CODEC, Auto::job,
                ByteBufCodecs.BOOL, Auto::on,
                Auto::new);

        @Override
        public Type<Auto> type() {
            return TYPE;
        }
    }
}
