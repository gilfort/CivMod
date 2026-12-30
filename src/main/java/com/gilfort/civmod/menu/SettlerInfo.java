package com.gilfort.civmod.menu;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.chronicle.DiaryEntry;
import com.gilfort.civmod.inn.Visitors;
import com.gilfort.civmod.job.JobBuffer;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.NeedsReport;
import com.gilfort.civmod.npc.Participation;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThreatRules;
import com.gilfort.civmod.origin.Education;
import com.gilfort.civmod.origin.Lineage;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.settlement.Birth;
import com.gilfort.civmod.settlement.Couples;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TimeWindow;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

/**
 * Snapshot of a settler shown in its GUI; sent to the client when the menu opens.
 *
 * @param person         the settler as a person: its name and its diary
 * @param status         the status text
 * @param belonging      whether the settler is homeless and can be dismissed
 * @param settlementName the settlement name (empty if homeless)
 * @param jobs           the assigned jobs in priority order (Laborer excluded)
 * @param jobStates      status and buffer per job, aligned with {@code jobs}
 * @param bed            where the settler sleeps
 * @param food           food level, saturation and appetite
 * @param health         health and maximum health
 * @param mission        the mission the settler is away on or waits to leave for (empty text if none)
 * @param needs          the needs shown in the Needs tab
 * @param xp             the XP collected, in points
 * @param helping        the Job the settler helps with as a Laborer now (empty if it does not)
 * @param visiting       whether the settler visits an inn, and if so whether it can still be asked to stay longer
 */
public record SettlerInfo(Person person, Component status, Belonging belonging, Component settlementName, List<SettlerJob> jobs,
        List<JobState> jobStates, Component bed, FoodInfo food, HealthInfo health, Component mission, NeedsReport needs, int xp,
        Optional<Job> helping, Visiting visiting) {

    /** Whether the settler is a visitor of an inn (vault {@code Systems/NPC Population.md}). */
    public enum Visiting {
        /** A settler or a homeless settler. */
        NO,
        /** A visitor the player can still ask to stay longer. */
        CAN_ASK,
        /** A visitor that cannot be asked any more: it was asked already, or its meal sent it away. */
        ASKED;

        /** Network codec. */
        public static final StreamCodec<ByteBuf, Visiting> STREAM_CODEC = ByteBufCodecs.idMapper(id -> values()[id], Visiting::ordinal);
    }

    /**
     * Where the settler belongs.
     *
     * @param homeless    whether it belongs to no settlement
     * @param dismissable whether the player can dismiss it
     */
    public record Belonging(boolean homeless, boolean dismissable) {

        /** Network codec. */
        public static final StreamCodec<ByteBuf, Belonging> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, Belonging::homeless,
                ByteBufCodecs.BOOL, Belonging::dismissable,
                Belonging::new);
    }

    /**
     * @return whether the settler belongs to no settlement
     */
    public boolean homeless() {
        return belonging.homeless();
    }

    /**
     * @return whether the player can dismiss the settler
     */
    public boolean dismissable() {
        return belonging.dismissable();
    }

    /**
     * Who the settler is: the name the window shows, the diary the Chronicle tab lists and the talent once it is confirmed.
     *
     * @param name      the settler name
     * @param diary     the diary entries, oldest first
     * @param hasOrigin whether the settler has an origin; one that arrived before the origins existed has none, and its tab says so
     * @param talent    the Jobs of the settler's talent, empty until it is confirmed (it stays hidden until then)
     * @param partner   the name of the settler this one forms a couple with, empty without a partner
     * @param daysUntilGrown the mornings a child still has to count, empty for an adult
     * @param parents   the names of a child's parents, empty for an adult
     * @param schooling education level and natural disposition, empty for a visitor
     */
    public record Person(Component name, List<DiaryEntry> diary, boolean hasOrigin, List<Job> talent, Optional<Component> partner,
            Optional<Integer> daysUntilGrown, Optional<ParentNames> parents, Optional<Schooling> schooling) {

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, Person> STREAM_CODEC = StreamCodec.composite(
                ComponentSerialization.STREAM_CODEC, Person::name,
                DiaryEntry.STREAM_CODEC.apply(ByteBufCodecs.list()), Person::diary,
                ByteBufCodecs.BOOL, Person::hasOrigin,
                Job.STREAM_CODEC.apply(ByteBufCodecs.list()), Person::talent,
                ByteBufCodecs.optional(ComponentSerialization.STREAM_CODEC), Person::partner,
                ByteBufCodecs.optional(ByteBufCodecs.VAR_INT), Person::daysUntilGrown,
                ByteBufCodecs.optional(ParentNames.STREAM_CODEC), Person::parents,
                ByteBufCodecs.optional(Schooling.STREAM_CODEC), Person::schooling,
                Person::new);

        /**
         * @param name      the settler name
         * @param diary     the diary entries
         * @param hasOrigin whether the settler has an origin
         * @param talent    the confirmed talent's Jobs
         * @param partner   the partner's name
         * @param daysUntilGrown the days of childhood left
         * @param parents   the names of a child's parents
         * @param schooling education level and natural disposition
         */
        public Person {
            diary = List.copyOf(diary);
            talent = List.copyOf(talent);
        }

        /**
         * @param settler a settler (server side)
         * @return its name, diary and, once confirmed, its talent now
         */
        static Person of(Settler settler) {
            List<Job> talent = settler.getPast().chronicle().talentConfirmed() ? Talent.talentJobs(settler) : List.of();
            Optional<Integer> daysUntilGrown = daysUntilGrown(settler);
            Optional<ParentNames> parents = daysUntilGrown.isPresent()
                    ? settler.getPast().lineage().map(ParentNames::of) : Optional.empty();
            return new Person(settler.getName(), settler.getPast().chronicle().entries(), settler.getPast().origin().isPresent(), talent,
                    partnerName(settler), daysUntilGrown, parents, settler.isVisitor() ? Optional.empty() : Optional.of(Schooling.of(settler)));
        }

        /**
         * @return the line of the Overview tab with the education level; empty for a visitor
         */
        public Optional<Component> educationLine() {
            return schooling.map(school -> Component.translatable("civmod.gui.settler.education", school.level(), Education.MAX_LEVEL));
        }

        /**
         * @return what a mouse-over on {@link #educationLine} shows: the natural disposition of a settler born here, else nothing
         */
        public Optional<Component> dispositionTooltip() {
            return schooling.flatMap(Schooling::disposition)
                    .map(points -> Component.translatable("civmod.gui.settler.disposition", points, Lineage.MAX_DISPOSITION));
        }

        /**
         * @return the lines of a child's Overview tab that name its mother and father; none for an adult
         */
        public List<Component> parentLines() {
            return parents.map(names -> List.<Component>of(Component.translatable("civmod.gui.settler.mother", names.mother()),
                    Component.translatable("civmod.gui.settler.father", names.father()))).orElse(List.of());
        }

        /**
         * @return the line a child's Overview tab shows, "7 days until Kim grows up"; empty for an adult
         */
        public Optional<Component> growingUp() {
            return daysUntilGrown.map(days -> Component.translatable(
                    days == 1 ? "civmod.gui.settler.grows_up.one" : "civmod.gui.settler.grows_up", days, name));
        }

        private static Optional<Integer> daysUntilGrown(Settler settler) {
            if (!(settler.level() instanceof ServerLevel level)) {
                return Optional.empty();
            }
            return SettlementData.get(level).births().of(settler.getUUID()).filter(Birth::growing).map(Birth::daysLeft);
        }

        private static Optional<Component> partnerName(Settler settler) {
            if (!(settler.level() instanceof ServerLevel level)) {
                return Optional.empty();
            }
            return SettlementData.get(level).settlement(settler.getSettlementId())
                    .flatMap(settlement -> Couples.partnerOf(level, settlement, settler.getUUID()))
                    .map(partner -> level.getEntity(partner) instanceof Settler found ? found.getName()
                            : Component.translatable("civmod.gui.settler.partner.away"));
        }
    }

    /**
     * What a settler brings to learning.
     *
     * @param level       the education level
     * @param disposition the natural disposition, empty for a settler that was not born here
     */
    public record Schooling(int level, Optional<Integer> disposition) {

        /** Network codec. */
        public static final StreamCodec<ByteBuf, Schooling> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Schooling::level,
                ByteBufCodecs.optional(ByteBufCodecs.VAR_INT), Schooling::disposition,
                Schooling::new);

        static Schooling of(Settler settler) {
            return new Schooling(settler.getPast().education(),
                    settler.getPast().lineage().map(Lineage::disposition));
        }
    }

    /**
     * The parents of a child, by the names they had at its birth.
     *
     * @param mother the mother's name
     * @param father the father's name
     */
    public record ParentNames(Component mother, Component father) {

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, ParentNames> STREAM_CODEC = StreamCodec.composite(
                ComponentSerialization.STREAM_CODEC, ParentNames::mother,
                ComponentSerialization.STREAM_CODEC, ParentNames::father,
                ParentNames::new);

        static ParentNames of(Lineage lineage) {
            return new ParentNames(lineage.mother(), lineage.father());
        }
    }

    /**
     * Food state shown in the overview.
     *
     * @param level      the food level (0–20)
     * @param saturation the saturation buffer
     * @param appetite   the appetite multiplier
     */
    public record FoodInfo(int level, float saturation, float appetite) {

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, FoodInfo> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, FoodInfo::level,
                ByteBufCodecs.FLOAT, FoodInfo::saturation,
                ByteBufCodecs.FLOAT, FoodInfo::appetite,
                FoodInfo::new);
    }

    /**
     * Health shown in the overview.
     *
     * @param health    the current health
     * @param maxHealth the maximum health
     */
    public record HealthInfo(float health, float maxHealth) {

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, HealthInfo> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.FLOAT, HealthInfo::health,
                ByteBufCodecs.FLOAT, HealthInfo::maxHealth,
                HealthInfo::new);

        /**
         * @return whether the settler is severely injured: below 30 % of its health, so it does not heal by itself
         */
        public boolean severe() {
            return ThreatRules.isSevere(health, maxHealth);
        }
    }

    /**
     * Status and buffer of a job.
     *
     * @param status   the job status
     * @param text     the status as text, naming what it is about ("Collecting – Lumberjack")
     * @param carry    a Deliveryman's carry capacity in stacks, 0 for other jobs (their buffer holds
     *                 {@link JobBuffer#CAPACITY} items)
     * @param buffered the number of buffered items
     * @param preview  the buffered stacks (up to 18, a Deliveryman's whole load)
     * @param skill    level and EXP in this job
     * @param switchTo the Jobs the job switcher offers instead at the same JobBlock (empty: no switcher)
     * @param toolBand the tool band of the skill in this job (1-5), 0 for a job without tool progression
     * @param research the improvements of this job
     */
    public record JobState(JobStatus status, Component text, int carry, int buffered, List<ItemStack> preview,
            SkillInfo skill, List<Job> switchTo, int toolBand, List<ResearchInfo> research) {

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, JobState> STREAM_CODEC = StreamCodec.composite(
                JobStatus.STREAM_CODEC, JobState::status,
                ComponentSerialization.STREAM_CODEC, JobState::text,
                ByteBufCodecs.VAR_INT, JobState::carry,
                ByteBufCodecs.VAR_INT, JobState::buffered,
                ItemStack.OPTIONAL_STREAM_CODEC.apply(ByteBufCodecs.list()), JobState::preview,
                SkillInfo.STREAM_CODEC, JobState::skill,
                Job.STREAM_CODEC.apply(ByteBufCodecs.list()), JobState::switchTo,
                ByteBufCodecs.VAR_INT, JobState::toolBand,
                ResearchInfo.STREAM_CODEC.apply(ByteBufCodecs.list()), JobState::research,
                JobState::new);

        /**
         * @param status   the job status
         * @param text     the status as text
         * @param carry    a Deliveryman's carry capacity in stacks, 0 for other jobs
         * @param buffered the number of buffered items
         * @param preview  the buffered stacks
         * @param skill    level and EXP in this job
         * @param switchTo the Jobs the job switcher offers instead
         * @param toolBand the tool band, 0 for none
         * @param research the improvements
         */
        public JobState {
            preview = List.copyOf(preview);
            switchTo = List.copyOf(switchTo);
            research = List.copyOf(research);
        }

        /**
         * @param job the Job switched to
         * @param old the Job switched from
         * @return the state after the switch: idle, the old Job offered instead of the new one
         */
        JobState switched(Job job, Job old) {
            List<Job> options = new ArrayList<>(switchTo);
            options.replaceAll(option -> option == job ? old : option);
            return new JobState(JobStatus.IDLE, JobStatus.IDLE.displayName(), 0, 0, List.of(), SkillInfo.NONE, options, 0, List.of());
        }
    }

    /**
     * Skill of a job.
     *
     * @param level      the skill level
     * @param exp        EXP towards the next level
     * @param needed     EXP needed for the next level
     * @param effective  the level the settler works at (limited by the JobBlock and its needs)
     * @param blockLevel the JobBlock level
     * @param limitedByNeeds whether unmet needs lower the level it works at
     */
    public record SkillInfo(int level, int exp, int needed, int effective, int blockLevel, boolean limitedByNeeds) {

        /** No skill data. */
        public static final SkillInfo NONE = new SkillInfo(1, 0, 1, 1, 1, false);

        /** Network codec. */
        public static final StreamCodec<RegistryFriendlyByteBuf, SkillInfo> STREAM_CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SkillInfo::level,
                ByteBufCodecs.VAR_INT, SkillInfo::exp,
                ByteBufCodecs.VAR_INT, SkillInfo::needed,
                ByteBufCodecs.VAR_INT, SkillInfo::effective,
                ByteBufCodecs.VAR_INT, SkillInfo::blockLevel,
                ByteBufCodecs.BOOL, SkillInfo::limitedByNeeds,
                SkillInfo::new);

        /**
         * @return whether the settler works below its skill
         */
        public boolean limited() {
            return effective < level;
        }

        /**
         * @return whether the JobBlock cap is reached (no more EXP)
         */
        public boolean atCap() {
            return level >= com.gilfort.civmod.settlement.SettlementRules.skillCap(blockLevel);
        }
    }

    /** Network codec. */
    public static final StreamCodec<RegistryFriendlyByteBuf, SettlerInfo> STREAM_CODEC = StreamCodec.composite(
            Person.STREAM_CODEC, SettlerInfo::person,
            ComponentSerialization.STREAM_CODEC, SettlerInfo::status,
            Belonging.STREAM_CODEC, SettlerInfo::belonging,
            ComponentSerialization.STREAM_CODEC, SettlerInfo::settlementName,
            SettlerJob.STREAM_CODEC.apply(ByteBufCodecs.list()), SettlerInfo::jobs,
            JobState.STREAM_CODEC.apply(ByteBufCodecs.list()), SettlerInfo::jobStates,
            ComponentSerialization.STREAM_CODEC, SettlerInfo::bed,
            FoodInfo.STREAM_CODEC, SettlerInfo::food,
            HealthInfo.STREAM_CODEC, SettlerInfo::health,
            ComponentSerialization.STREAM_CODEC, SettlerInfo::mission,
            NeedsReport.STREAM_CODEC, SettlerInfo::needs,
            ByteBufCodecs.VAR_INT, SettlerInfo::xp,
            ByteBufCodecs.optional(Job.STREAM_CODEC), SettlerInfo::helping,
            Visiting.STREAM_CODEC, SettlerInfo::visiting,
            SettlerInfo::new);

    /**
     * @param settler a settler (server side)
     * @return its current info
     */
    public static SettlerInfo of(Settler settler) {
        Component settlementName = Component.empty();
        Component bed = Component.translatable("civmod.gui.settler.bed.none");
        if (settler.level() instanceof ServerLevel level && !settler.isHomeless()) {
            java.util.Optional<Settlement> settlement = SettlementData.get(level).settlement(settler.getSettlementId());
            settlementName = settlement.map(Settlement::displayName).orElse(Component.empty());
            java.util.Optional<net.minecraft.core.BlockPos> bedPos = settlement.flatMap(s -> s.bedOf(settler.getUUID()));
            if (bedPos.isPresent()) {
                bed = Component.literal(bedPos.get().toShortString());
            } else if (settler.getWork().restPlace().isPresent() || settler.isSleepingWithoutBed()) {
                bed = Component.translatable("civmod.gui.settler.bed.straw");
            }
        }
        List<JobState> states = settler.getJobs().stream().map(job -> {
            JobBuffer buffer = settler.getWork().buffer(job.jobBlock());
            int carry = settler.getWork().carryStacks(job);
            List<Job> switchTo = settler.level() instanceof ServerLevel level ? SettlementWorld.switchOptions(level, job.jobBlock(), settler) : List.of();
            return new JobState(settler.getWork().status(job.jobBlock()), settler.getWork().statusText(job.jobBlock()), carry, buffer.count(),
                    buffer.stacks().stream().limit(Math.max(18, carry)).map(ItemStack::copy).toList(), skillInfo(settler, job), switchTo,
                    settler.getWork().toolBand(job), ResearchInfo.of(settler, job.jobType()));
        }).toList();
        com.gilfort.civmod.food.SettlerFood food = settler.getFood();
        float appetite = food.appetite(settler.getRandom(), com.gilfort.civmod.config.CivModConfig.APPETITE_MIN.get(),
                com.gilfort.civmod.config.CivModConfig.APPETITE_MAX.get());
        return new SettlerInfo(Person.of(settler), settler.statusText(),
                new Belonging(settler.isHomeless(), Participation.canBeDismissed(settler)), settlementName, settler.getJobs(), states, bed,
                new FoodInfo(food.level(), food.saturation(), appetite), new HealthInfo(settler.getHealth(), settler.getMaxHealth()),
                settler.getWork().missionStatus().orElse(Component.empty()),
                settler.level() instanceof ServerLevel level ? settler.getWork().needsReport(level) : NeedsReport.NONE, settler.getXp().points(),
                settler.getWork().helping().map(SettlerJob::jobType), visiting(settler));
    }

    /**
     * @param index  the index of a job
     * @param window the new window, empty for none
     * @return a copy with that window (the client shows it before the server confirms)
     */
    public SettlerInfo withWindow(int index, Optional<TimeWindow> window) {
        List<SettlerJob> changed = new ArrayList<>(jobs);
        changed.set(index, changed.get(index).withWindow(window));
        return new SettlerInfo(person, status, belonging, settlementName, List.copyOf(changed), jobStates, bed, food, health, mission, needs, xp,
                helping, visiting);
    }

    /**
     * @return the line below the job list of the Jobs tab: whom the settler helps as a Laborer, or that a child has no job
     */
    public Component jobsFooter() {
        if (person.daysUntilGrown().isPresent()) {
            return Component.translatable("civmod.gui.settler.jobs.child");
        }
        return helping.map(job -> Component.translatable("civmod.gui.settler.laborer.helping", job.displayName()))
                .orElseGet(() -> Component.translatable("civmod.gui.settler.laborer"));
    }

    private static Visiting visiting(Settler settler) {
        if (!settler.isVisitor()) {
            return Visiting.NO;
        }
        return settler.level() instanceof ServerLevel level && Visitors.canAskToStay(level, settler) ? Visiting.CAN_ASK : Visiting.ASKED;
    }

    /**
     * @param visiting the new state
     * @return a copy with that state (the client marks the ask as used before the server confirms)
     */
    public SettlerInfo withVisiting(Visiting visiting) {
        return new SettlerInfo(person, status, belonging, settlementName, jobs, jobStates, bed, food, health, mission, needs, xp, helping, visiting);
    }

    /**
     * @return the settler's Mission Job entry, if it holds one
     */
    public java.util.Optional<SettlerJob> missionJob() {
        return jobs.stream().filter(job -> job.jobType().category() == JobCategory.MISSION).findFirst();
    }

    private static SkillInfo skillInfo(Settler settler, SettlerJob job) {
        com.gilfort.civmod.job.SettlerSkills.Skill skill = settler.getSkills().get(job.jobType());
        return new SkillInfo(skill.level(), skill.exp(), com.gilfort.civmod.job.SkillRules.get().expToNext(skill.level()),
                settler.getWork().effectiveLevel(job), settler.getWork().jobBlockLevel(job), settler.getWork().limitedByNeeds(job));
    }

    /**
     * @param jobs the new job list
     * @return a copy with the given jobs
     */
    public SettlerInfo withJobs(List<SettlerJob> jobs) {
        List<JobState> states = jobs.stream().map(job -> {
            int index = this.jobs.indexOf(job);
            return index >= 0 && index < jobStates.size() ? jobStates.get(index) : new JobState(JobStatus.IDLE, JobStatus.IDLE.displayName(), 0, 0, List.of(),
                    SkillInfo.NONE, List.of(), 0, List.of());
        }).toList();
        return new SettlerInfo(person, status, belonging, settlementName, List.copyOf(jobs), states, bed, food, health, mission, needs, xp, helping, visiting);
    }

    /**
     * @param index the index of a job
     * @param job   the Job it switched to (same JobBlock)
     * @return a copy with that job switched; its state idle until the window is opened again
     */
    public SettlerInfo withSwitched(int index, Job job) {
        List<SettlerJob> switchedJobs = new ArrayList<>(jobs);
        List<JobState> states = new ArrayList<>(jobStates);
        SettlerJob old = switchedJobs.get(index);
        switchedJobs.set(index, new SettlerJob(job, old.jobBlock()));
        if (index < states.size()) {
            states.set(index, states.get(index).switched(job, old.jobType()));
        }
        return new SettlerInfo(person, status, belonging, settlementName, List.copyOf(switchedJobs), List.copyOf(states), bed, food, health, mission, needs, xp, helping,
                visiting);
    }
}
