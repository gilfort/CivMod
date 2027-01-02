package com.gilfort.civmod.npc;

import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.chronicle.Diary;
import com.gilfort.civmod.clothing.ArmorWear;
import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.clothing.SettlerClothing;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.improvement.Learning;
import com.gilfort.civmod.improvement.SettlerImprovements;
import com.gilfort.civmod.inn.Inns;
import com.gilfort.civmod.inn.VisitorDay;
import com.gilfort.civmod.inn.VisitorStroll;
import com.gilfort.civmod.item.BookOfKnowledgeItem;
import com.gilfort.civmod.item.ScrollOfAssignmentItem;
import com.gilfort.civmod.job.BiomeStride;
import com.gilfort.civmod.job.BriskStride;
import com.gilfort.civmod.job.GuardStride;
import com.gilfort.civmod.job.InfirmaryBeds;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SettlerWork;
import com.gilfort.civmod.job.WorkSave;
import com.gilfort.civmod.luxury.LuxuryPossessions;
import com.gilfort.civmod.menu.SettlerInfo;
import com.gilfort.civmod.menu.SettlerMenu;
import com.gilfort.civmod.mission.MapSearches;
import com.gilfort.civmod.origin.SettlerPast;
import com.gilfort.civmod.ownership.SettlerAccess;
import com.gilfort.civmod.ownership.WindowAccess;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.JobBlockSite;
import com.gilfort.civmod.settlement.OccupiedPlaces;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementChronicle;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementRoster;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.StationTypes;
import com.gilfort.civmod.settlement.TimeWindow;

import net.minecraft.core.BlockPos;
import net.minecraft.core.PositionAndRotation;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.Mth;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.OpenDoorGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * A settler NPC (vault {@code Systems/NPC Population.md}).
 * <p>
 * Stores race, skin, settlement membership, job priority list and equipment. Hurt by mobs ({@link SettlerDamage}), targeted by
 * hostile mobs that join the world near a settlement ({@link MobTargets}), which civilians flee from ({@link SettlerFlight}),
 * and never despawns. Membership is re-validated every {@value #CHECK_INTERVAL} ticks (staggered per entity): settlers of
 * dissolved settlements become homeless, and homeless settlers join a settlement within {@value #HOMELESS_JOIN_DISTANCE} blocks.
 */
public class Settler extends PathfinderMob {

    /** Inventory slots: tool belt. */
    public static final int BELT_START = 0;
    /** Number of tool belt slots. */
    public static final int BELT_SIZE = 4;
    /** Inventory slot: offhand. */
    public static final int OFFHAND = BELT_START + BELT_SIZE;
    /** Inventory slots: pockets. */
    public static final int POCKETS_START = OFFHAND + 1;
    /** Number of pocket slots. */
    public static final int POCKETS_SIZE = 9;
    /** Inventory slots: armor / clothing in the order head, chest, legs, feet (shown on the body of a Human settler; see {@link SettlerClothing}). */
    public static final int ARMOR_START = POCKETS_START + POCKETS_SIZE;
    /** Number of armor slots. */
    public static final int ARMOR_SIZE = 4;
    /** Inventory slots: luxury possessions ({@link LuxuryPossessions}). */
    public static final int LUXURY_START = ARMOR_START + ARMOR_SIZE;
    /** Number of luxury slots. */
    public static final int LUXURY_SIZE = 3;
    /** Total inventory size. */
    public static final int INVENTORY_SIZE = LUXURY_START + LUXURY_SIZE;

    /** Ticks between membership checks. */
    private static final int CHECK_INTERVAL = 200;
    /** Homeless settlers join settlements with a connected JobBlock within this distance. */
    public static final double HOMELESS_JOIN_DISTANCE = 32.0;
    /** Stroll radius around the last position while homeless. */
    public static final int HOMELESS_RADIUS = 8;
    /** How tall a child is next to an adult: its model is 18 px high, the adult one 32 px. */
    public static final float CHILD_SCALE = 18.0F / 32.0F;

    /** The skin to show: {@link #skin}, or the base skin while no pack defines it. */
    private static final EntityDataAccessor<String> SKIN = SynchedEntityData.defineId(Settler.class, EntityDataSerializers.STRING);
    /** Sleeping without bed: -1 = no, 0–3 = straw bed facing (2D value), 4–7 = bare ground facing. */
    private static final EntityDataAccessor<Integer> STRAW = SynchedEntityData.defineId(Settler.class, EntityDataSerializers.INT);
    /** The water the Fisherman has its line in; empty while it does not fish. Synched so the clients draw the line. */
    private static final EntityDataAccessor<Optional<BlockPos>> CAST_TARGET = SynchedEntityData.defineId(Settler.class,
            EntityDataSerializers.OPTIONAL_BLOCK_POS);
    /** Whether the settler is a visitor of an inn. Synched so the clients draw the visitor marker (a compass above the name tag). */
    private static final EntityDataAccessor<Boolean> VISITOR_MARKER = SynchedEntityData.defineId(Settler.class,
            EntityDataSerializers.BOOLEAN);
    /** Whether the settler takes a sip of its drink now. Synched so the clients raise the arm to the mouth. */
    private static final EntityDataAccessor<Boolean> SIPPING = SynchedEntityData.defineId(Settler.class, EntityDataSerializers.BOOLEAN);
    /** The id of the Job whose clothing the settler wears, empty for none. Synched so the clients draw it. */
    private static final EntityDataAccessor<String> SHOWN_JOB = SynchedEntityData.defineId(Settler.class, EntityDataSerializers.STRING);
    /** The need tier the settler works in, 1 to 5; its job clothing carries the badge of it. */
    private static final EntityDataAccessor<Integer> SHOWN_TIER = SynchedEntityData.defineId(Settler.class, EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> SHOWS_CLOTHES = SynchedEntityData.defineId(Settler.class, EntityDataSerializers.BOOLEAN);
    /** Whether the settler is a child. Synched for the clients; the server takes it from {@code Births}. */
    private static final EntityDataAccessor<Boolean> CHILD = SynchedEntityData.defineId(Settler.class, EntityDataSerializers.BOOLEAN);
    /** Entity event: a fish bites, the client dips the bobber and reels in the line. */
    private static final byte FISH_CAUGHT_EVENT = 100;
    /** Entity event: the settler greets, the client plays the gesture. */
    private static final byte GREET_EVENT = 101;
    /** Ticks the line stays out after the work last asked for it (the work asks every tick). */
    private static final int CAST_HOLD_TICKS = 5;
    /** Ticks a line of sight check for the name tag stays valid. */
    private static final int SIGHT_REFRESH_TICKS = 3;
    /** Height of the vanilla straw bed base (4 px). */
    private static final double STRAW_BED_HEIGHT = 4.0 / 16.0;
    /** Hitbox while sitting: the head of the lowered passenger pose ends about 1.3 blocks up. */
    private static final EntityDimensions SITTING_DIMENSIONS = EntityDimensions.scalable(0.6F, 1.4F).withEyeHeight(1.04F);

    /** Every change of the inventory puts what the settler wears and holds off hand on its body ({@link SettlerClothing#showWorn}). */
    private final SimpleContainer inventory = new SimpleContainer(INVENTORY_SIZE) {
        @Override
        public void setItem(int slot, ItemStack stack) {
            if (LuxuryPossessions.slots().anyMatch(luxury -> luxury == slot) && stack != getItem(slot) && level() instanceof ServerLevel server) {
                LuxuryPossessions.inserted(stack, work.slotDay(server));
            }
            super.setItem(slot, stack);
        }

        @Override
        public void setChanged() {
            super.setChanged();
            clothing.showWorn();
            countPossessions();
        }
    };
    private Identifier race = Races.HUMAN;
    private int settlementId = -1;
    /** The settlement whose inn the settler visits, {@code -1} for a settler that is no visitor (vault {@code Systems/NPC Population.md}). */
    private int visitedSettlementId = -1;
    private List<SettlerJob> jobs = List.of();
    /** The value of {@link #SHOWN_JOB}, kept as an id so a work tick compares without building a string. */
    private @Nullable Identifier shownJob;
    private final SettlerWork work = new SettlerWork(this);
    private final SettlerFlight flight = new SettlerFlight(this);
    private final SettlerFood food = new SettlerFood();
    private final SettlerClothing clothing = new SettlerClothing(this);
    private final com.gilfort.civmod.job.SettlerSkills skills = new com.gilfort.civmod.job.SettlerSkills();
    private final SettlerImprovements improvements = new SettlerImprovements((job, improvement, tier) -> {
        BookOfKnowledgeItem.addTier(getInventory(), job, improvement, tier);
        // The settlement knows what a settler that is not loaded can teach.
        SettlementRoster.record(this);
    });
    private final com.gilfort.civmod.job.SettlerXp xp = new com.gilfort.civmod.job.SettlerXp();
    private final SettlerPast past = new SettlerPast();
    private final VisitorDay visitorDay = new VisitorDay(this);
    /** Looking around while sitting: the work goal holds the look of the main goals during a break. */
    private final GoalSelector sittingLook = new GoalSelector();
    /** Client: the timeline of the cast line ({@link #castTarget()}). */
    private final FishingCast fishingCast = new FishingCast();
    private final GreetGesture greetGesture = new GreetGesture();
    /** Server: the tick until which the line stays out. */
    private int castHeldUntil;
    /** The saved skin id. */
    private Identifier skin = SettlerSkins.BASE;
    /** The reload of the skin pool the shown skin was looked up in. */
    private int skinPoolVersion;
    /** Client: the last line of sight check of {@link #isSeenBy}, and the viewer's tick it was made at. */
    private boolean seen;
    private int sightCheckedAt = -SIGHT_REFRESH_TICKS;

    /**
     * @param type  the entity type
     * @param level the level
     */
    public Settler(EntityType<? extends Settler> type, Level level) {
        super(type, level);
        setPersistenceRequired();
        getNavigation().setCanOpenDoors(true);
        // Registered here, not in registerGoals(): that runs in the super constructor before fields exist.
        goalSelector.addGoal(0, flight.goal());
        goalSelector.addGoal(1, work.guardGoal());
        goalSelector.addGoal(2, work.guardRetreat().goal());
        goalSelector.addGoal(3, work.goal());
        sittingLook.addGoal(0, new LookAtPlayerGoal(this, Player.class, 8.0F));
        sittingLook.addGoal(1, new RandomLookAroundGoal(this));
        setDropChance(EquipmentSlot.MAINHAND, 0.0F);
        // The worn pieces and the offhand item on the body belong to inventory slots; the inventory drops them.
        setDropChance(EquipmentSlot.OFFHAND, 0.0F);
        for (EquipmentSlot slot : ClothingRules.SLOTS) {
            setDropChance(slot, 0.0F);
        }
    }

    /**
     * @return the attributes of settlers
     */
    public static AttributeSupplier.Builder createAttributes() {
        return PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, ThreatRules.SETTLER_MAX_HEALTH)
                .add(Attributes.MOVEMENT_SPEED, 0.5)
                .add(Attributes.FOLLOW_RANGE, 32.0);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(SKIN, SettlerSkins.BASE.toString());
        builder.define(STRAW, -1);
        builder.define(CAST_TARGET, Optional.empty());
        builder.define(VISITOR_MARKER, false);
        builder.define(SIPPING, false);
        builder.define(SHOWS_CLOTHES, true);
        builder.define(SHOWN_JOB, "");
        builder.define(SHOWN_TIER, 1);
        builder.define(CHILD, false);
    }

    /**
     * @return whether the settler was born here and has not grown up yet (synched)
     */
    public boolean isChild() {
        return entityData.get(CHILD);
    }

    /**
     * Server: {@link Children} keeps it in step with the birth record.
     *
     * @param child whether the settler is a child
     */
    void setChild(boolean child) {
        entityData.set(CHILD, child);
    }

    /**
     * @return whether the settler takes a sip of its drink now (the client draws the arm raised to the mouth)
     */
    public boolean isSipping() {
        return entityData.get(SIPPING);
    }

    /**
     * Server: starts or ends a sip.
     *
     * @param sipping whether the settler sips now
     */
    public void setSipping(boolean sipping) {
        if (isSipping() != sipping) {
            entityData.set(SIPPING, sipping);
        }
    }

    /**
     * @return the water the settler has its line in (a Fisherman at work), empty otherwise
     */
    public Optional<BlockPos> castTarget() {
        return entityData.get(CAST_TARGET);
    }

    /**
     * @return client: what the cast line does now
     */
    public FishingCast fishingCast() {
        return fishingCast;
    }

    /**
     * Server: keeps the line out at the water. The work calls this every tick it fishes; the line is taken in a few ticks
     * after the last call, wherever the work stops.
     *
     * @param water the water block the settler fishes in
     */
    public void cast(BlockPos water) {
        castHeldUntil = tickCount + CAST_HOLD_TICKS;
        if (!entityData.get(CAST_TARGET).map(water::equals).orElse(false)) {
            entityData.set(CAST_TARGET, Optional.of(water.immutable()));
        }
    }

    /** Server: a fish bites. Nearby clients play the dip and the reel-in; nothing is sent while no line is out. */
    public void catchFish() {
        if (tickCount < castHeldUntil) {
            level().broadcastEntityEvent(this, FISH_CAUGHT_EVENT);
        }
    }

    /** Server: the settler greets with its gesture, here and on the clients nearby. */
    public void greet() {
        greetGesture.start(tickCount);
        level().broadcastEntityEvent(this, GREET_EVENT);
    }

    /**
     * @return whether the greeting gesture plays now
     */
    public boolean isGreeting() {
        return greetGesture.plays(tickCount);
    }

    /**
     * @return client: the greeting gesture to animate
     */
    public GreetGesture greetGesture() {
        return greetGesture;
    }

    @Override
    public void onSyncedDataUpdated(EntityDataAccessor<?> accessor) {
        super.onSyncedDataUpdated(accessor);
        if (CHILD.equals(accessor)) {
            refreshDimensions();
        }
        if (!level().isClientSide()) {
            return;
        }
        if (CAST_TARGET.equals(accessor) && castTarget().isPresent()) {
            fishingCast.start(level().getGameTime());
        }
        if (DATA_POSE.equals(accessor) && getPose() == Pose.SLEEPING) {
            stopSlidingToBed();
        }
    }

    /**
     * The server moves a settler from where it stopped walking (up to {@code SettlerWork.REACH} away) onto its bed in a
     * single tick. The move packet arrives before the pose, so the client would draw the body lying down while it slides
     * through the air to the bed. For a real bed it gets worse: vanilla then puts the body on the bed, and the slide adds
     * that jump to its target a second time, so the settler floats past the bed until the next full position sync. The
     * pose is synced before the sleeping position (lower data id), so ending the slide here also stops the double jump.
     */
    private void stopSlidingToBed() {
        PositionAndRotation target = getInterpolation().target();
        if (target != null) {
            getInterpolation().cancel();
            snapTo(target.position(), target.yRot(), target.xRot());
        }
    }

    @Override
    public void handleEntityEvent(byte id) {
        if (id == FISH_CAUGHT_EVENT) {
            fishingCast.caught(level().getGameTime());
        } else if (id == GREET_EVENT) {
            greetGesture.start(tickCount);
        } else {
            super.handleEntityEvent(id);
        }
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new OpenDoorGoal(this, true));
        goalSelector.addGoal(5, new VisitorStroll(this, 0.5));
        goalSelector.addGoal(6, new LookAtPlayerGoal(this, Player.class, 8.0F));
        goalSelector.addGoal(7, new RandomLookAroundGoal(this));
    }

    @Override
    public @Nullable SpawnGroupData finalizeSpawn(ServerLevelAccessor level, DifficultyInstance difficulty, EntitySpawnReason spawnReason,
            @Nullable SpawnGroupData groupData) {
        SpawnGroupData result = super.finalizeSpawn(level, difficulty, spawnReason, groupData);
        // A spawn egg in a hand or in a dispenser.
        if (spawnReason == EntitySpawnReason.SPAWN_ITEM_USE || spawnReason == EntitySpawnReason.DISPENSER) {
            SettlerSpawner.initializeEggSettler(this, level.getRandom());
        }
        return result;
    }

    /**
     * @return the saved skin id (see {@link SettlerSkins}); server only, a client knows {@link #shownSkin()}
     */
    public Identifier getSkin() {
        return skin;
    }

    /**
     * @param skin the skin id, kept even while no pack defines it
     */
    public void setSkin(Identifier skin) {
        this.skin = skin;
        showSkin();
    }

    /**
     * @return the id of the skin the settler is drawn with
     */
    public Identifier shownSkin() {
        return Identifier.parse(entityData.get(SKIN));
    }

    private void showSkin() {
        skinPoolVersion = SettlerSkins.version();
        entityData.set(SKIN, SettlerSkins.shown(skin).toString());
    }

    /**
     * @return the race id
     */
    public Identifier getRace() {
        return race;
    }

    /**
     * @param race the race id
     */
    public void setRace(Identifier race) {
        this.race = race;
        clothing.showWorn();
    }

    /**
     * @return whether the renderer draws the pieces on the body (synched); a settler whose race has no clothing look wears them unseen
     */
    public boolean showsClothes() {
        return entityData.get(SHOWS_CLOTHES);
    }

    /**
     * Server: set by {@link SettlerClothing#showWorn} from the race.
     *
     * @param shows whether the pieces on the body are drawn
     */
    public void setShowsClothes(boolean shows) {
        entityData.set(SHOWS_CLOTHES, shows);
    }

    /**
     * @return the settlement id, {@code -1} if homeless
     */
    public int getSettlementId() {
        return settlementId;
    }

    /**
     * @return whether the settler belongs to no settlement and is no visitor either
     */
    public boolean isHomeless() {
        return settlementId < 0 && !isVisitor();
    }

    /**
     * A visitor is a settler in a visitor state: it has an origin, a name and levels, but no job, no needs and no settlement; the
     * visit itself is kept by the settlement of the inn ({@code Visit}).
     *
     * @return whether the settler visits an inn
     */
    public boolean isVisitor() {
        return visitedSettlementId >= 0;
    }

    /**
     * @return whether the client draws the visitor marker above the settler: the synched copy of {@link #isVisitor()}
     */
    public boolean hasVisitorMarker() {
        return entityData.get(VISITOR_MARKER);
    }

    /**
     * Client: whether the viewer has line of sight to the settler, for the name tag. The check is a raycast and the tag
     * asks every frame, so the answer is kept for {@value #SIGHT_REFRESH_TICKS} ticks of the viewer. The viewer's ticks
     * and not the settler's, which stand still under {@code /tick freeze} while the player walks on.
     *
     * @param viewer the player who looks
     * @return the answer of the last check
     */
    public boolean isSeenBy(Player viewer) {
        // A respawned viewer starts counting at 0 again, hence the distance in either direction.
        if (Math.abs(viewer.tickCount - sightCheckedAt) >= SIGHT_REFRESH_TICKS) {
            sightCheckedAt = viewer.tickCount;
            seen = viewer.hasLineOfSight(this);
        }
        return seen;
    }

    /**
     * @return the settlement whose inn the settler visits, {@code -1} if it is no visitor
     */
    public int getVisitedSettlementId() {
        return visitedSettlementId;
    }

    /**
     * @return what the settler does during its stay at an inn; it does nothing while the settler is no visitor
     */
    public VisitorDay visitorDay() {
        return visitorDay;
    }

    /**
     * Makes the settler a visitor of an inn. It is free to stroll through the whole settlement; {@link VisitorDay} keeps it inside
     * the border and gathers it at the Pantry in the evening.
     *
     * @param settlementId the settlement of the inn
     */
    public void becomeVisitor(int settlementId) {
        setVisitedSettlementId(settlementId);
        clearHome();
    }

    /** Every change of the visit goes through here, so the visitor marker follows it. */
    private void setVisitedSettlementId(int settlementId) {
        visitedSettlementId = settlementId;
        entityData.set(VISITOR_MARKER, settlementId >= 0);
    }

    /**
     * @return the settlement the settler lives in, or the settlement of the inn it visits: the one whose settlers and visitors greet
     *         each other, {@code -1} for a homeless settler
     */
    public int socialSettlementId() {
        return settlementId >= 0 ? settlementId : visitedSettlementId;
    }

    /**
     * @return the assigned jobs in priority order (Laborer excluded, it is always the last fallback)
     */
    public List<SettlerJob> getJobs() {
        return jobs;
    }

    /** @return the jobs the settler does work in, in priority order: every job but the apprenticeships */
    public List<SettlerJob> getWorkingJobs() {
        return jobs.stream().filter(job -> !job.apprentice()).toList();
    }

    /**
     * @param jobBlock a JobBlock position
     * @return the job the settler holds at that JobBlock, empty if none
     */
    public Optional<SettlerJob> jobAt(BlockPos jobBlock) {
        return jobs.stream().filter(job -> job.jobBlock().equals(jobBlock)).findFirst();
    }

    /**
     * @param jobType a Job
     * @return the JobBlock of the settler's first job of that Job in priority order, empty if it has none
     */
    public Optional<BlockPos> jobBlockOf(Job jobType) {
        return jobs.stream().filter(job -> job.jobType() == jobType).map(SettlerJob::jobBlock).findFirst();
    }

    /**
     * Replaces the job list; the work state of JobBlocks no longer in the list is forgotten (a changed Mission Job at the
     * same board keeps it).
     *
     * @param jobs the assigned jobs in priority order
     */
    public void setJobs(List<SettlerJob> jobs) {
        List<BlockPos> kept = jobs.stream().map(SettlerJob::jobBlock).toList();
        List<SettlerJob> removed = this.jobs.stream().filter(job -> !kept.contains(job.jobBlock())).toList();
        this.jobs = List.copyOf(jobs);
        jobsChanged();
        removed.forEach(job -> work.forget(job.jobBlock()));
    }

    /**
     * Adds a job with the lowest priority (directly above the Laborer fallback).
     *
     * @param job the job
     */
    public void addJob(SettlerJob job) {
        List<SettlerJob> updated = new java.util.ArrayList<>(jobs);
        updated.add(job);
        jobs = List.copyOf(updated);
        jobsChanged();
    }

    /**
     * Removes the job of a JobBlock.
     *
     * @param jobBlock the JobBlock position
     */
    public void removeJob(BlockPos jobBlock) {
        supplyJobGone(jobBlock);
        jobs = jobs.stream().filter(job -> !job.jobBlock().equals(jobBlock)).toList();
        jobsChanged();
        work.forget(jobBlock);
    }

    /**
     * Switches the Job held at a JobBlock, keeping its priority; the work state there is forgotten (a running round is
     * released, the buffer emptied). Used by the job switcher and when a Station Type is replaced and the Job falls back
     * to the Base Job.
     *
     * @param jobBlock the JobBlock position
     * @param job      the new Job
     */
    public void replaceJob(BlockPos jobBlock, Job job) {
        if (jobs.stream().noneMatch(held -> held.jobBlock().equals(jobBlock) && held.jobType() != job)) {
            return;
        }
        supplyJobGone(jobBlock);
        jobs = jobs.stream().map(held -> held.jobBlock().equals(jobBlock) ? new SettlerJob(job, jobBlock) : held).toList();
        jobsChanged();
        work.forget(jobBlock);
    }

    /**
     * @return the id of the Job the settler worked last, whose clothing it wears; empty if it never worked a Job of its own or
     *         lost that Job since
     */
    public Optional<Identifier> shownJob() {
        String id = entityData.get(SHOWN_JOB);
        return id.isEmpty() ? Optional.empty() : Optional.of(Identifier.parse(id));
    }

    /**
     * The settler works at a job: it wears the clothing of that Job from now on. Helping as a Laborer and an apprenticeship
     * are no Job of its own and change nothing. Cheap enough for every work tick.
     *
     * @param worked the job it works at
     */
    public void showJob(SettlerJob worked) {
        if (!worked.jobType().id().equals(shownJob)) {
            jobAt(worked.jobBlock()).filter(held -> !held.apprentice()).ifPresent(held -> setShownJob(held.jobType().id()));
        }
    }

    /** @return the need tier the settler works in, 1 to 5, as the clients know it for the badge */
    public int shownTier() {
        return entityData.get(SHOWN_TIER);
    }

    /** Sends the tier the settler works in to the clients; nothing is sent while it stays the same. */
    public void syncTier() {
        entityData.set(SHOWN_TIER, work.workingTier());
    }

    private void setShownJob(@Nullable Identifier job) {
        shownJob = job;
        entityData.set(SHOWN_JOB, job == null ? "" : job.toString());
    }

    /** After the job list changed: the stride of a Guard follows it, and the settlement notes the new Jobs. */
    private void jobsChanged() {
        if (shownJob != null && getWorkingJobs().stream().noneMatch(job -> job.jobType().id().equals(shownJob))) {
            setShownJob(null);
        }
        syncTier();
        GuardStride.apply(this);
        BriskStride.apply(this);
        BiomeStride.apply(this);
        // Knowledge for a Job waits until the settler first holds it.
        Learning.settle(this);
        SettlementRoster.record(this);
    }

    /**
     * A Job leaves the settler: its request for the Job's tool ends, and so do its requests for clothing, which are asked again from
     * a Job it still has (vault {@code Systems/Needs.md}).
     */
    private void supplyJobGone(BlockPos jobBlock) {
        if (level() instanceof net.minecraft.server.level.ServerLevel server) {
            jobs.stream().filter(job -> job.jobBlock().equals(jobBlock)).findFirst().ifPresent(gone -> {
                com.gilfort.civmod.job.ToolOrders.jobGone(server, this, gone);
                com.gilfort.civmod.job.ClothingOrders.jobGone(server, this);
            });
        }
    }

    /**
     * Sets the "Auto" switch of the Deliveryman job at a JobBlock (vault {@code Jobs/Deliveryman.md}).
     *
     * @param jobBlock the JobBlock position
     * @param on       whether the Deliveryman also takes the automatic tasks
     * @return whether the settler holds a job there
     */
    public boolean setJobAuto(BlockPos jobBlock, boolean on) {
        if (jobs.stream().noneMatch(job -> job.jobBlock().equals(jobBlock))) {
            return false;
        }
        jobs = jobs.stream().map(job -> job.jobBlock().equals(jobBlock) ? job.withAuto(on) : job).toList();
        return true;
    }

    /**
     * Sets the time window of the job at a JobBlock (vault {@code Systems/Jobs.md}). Game code goes through
     * {@link com.gilfort.civmod.settlement.SettlementWorld#setJobWindow}, which tells the JobBlock as well.
     *
     * @param jobBlock the JobBlock position
     * @param window   the hours, empty for none
     */
    public void setJobWindow(BlockPos jobBlock, Optional<TimeWindow> window) {
        jobs = jobs.stream().map(job -> job.jobBlock().equals(jobBlock) ? job.withWindow(window) : job).toList();
        SettlementRoster.record(this);
    }

    /**
     * A settler that dies or is removed for good releases its claims on requests (vault {@code Jobs/Clerk.md}), its
     * Delivery tasks and its occupied work places.
     */
    @Override
    public void remove(RemovalReason reason) {
        if (reason.shouldDestroy() && isVisitor() && isSleeping()) {
            // A visitor that leaves in the night frees its guest bed.
            wakeUp();
        }
        if (reason.shouldDestroy() && level() instanceof net.minecraft.server.level.ServerLevel server) {
            com.gilfort.civmod.settlement.Requests.releaseAll(SettlementData.get(server), getUUID());
            // Its requests for tools end with it.
            com.gilfort.civmod.job.ToolOrders.settlerGone(server, getUUID());
            com.gilfort.civmod.settlement.Deliveries.releaseAll(SettlementData.get(server), getUUID());
            // Its load drops with it: the results it carried are lost.
            com.gilfort.civmod.settlement.Deliveries.dropCarried(SettlementData.get(server), getUUID());
            // Nothing waits for it any more.
            SettlementData.get(server).dues().take(getUUID());
            // Its work places are free for the other settlers again.
            OccupiedPlaces.releaseAll(SettlementData.get(server), getUUID());
            // Nobody waits for the place it was searching for.
            MapSearches.of(server.getServer()).cancel(getUUID());
            // It helps nowhere any more.
            com.gilfort.civmod.settlement.Laborers.leave(SettlementData.get(server), getUUID());
            // The dead settler it carries lies down where it stands; the corpse it was on its way to is free for the others.
            work.settlerGone(server);
        }
        super.remove(reason);
    }

    /**
     * @return the work behaviour (job status, buffers)
     */
    public SettlerWork getWork() {
        return work;
    }

    /**
     * @return the flight of the settler from the mobs that go for it
     */
    public SettlerFlight getFlight() {
        return flight;
    }

    /**
     * @return the skill levels and EXP per job type
     */
    public com.gilfort.civmod.job.SettlerSkills getSkills() {
        return skills;
    }

    /**
     * @param job a Job
     * @return whether the settler holds it, as a worker or an apprentice
     */
    public boolean holds(Job job) {
        return jobs.stream().anyMatch(held -> held.jobType() == job);
    }

    /**
     * @return what the settler has learned and researches per job
     */
    public SettlerImprovements getImprovements() {
        return improvements;
    }

    /**
     * @return the XP counter
     */
    public com.gilfort.civmod.job.SettlerXp getXp() {
        return xp;
    }

    /**
     * @return the food state (food level, saturation, appetite, meals of the day)
     */
    public SettlerFood getFood() {
        return food;
    }

    /**
     * @return what the settler wears (the four armour slots read as clothing, wear)
     */
    public SettlerClothing getClothing() {
        return clothing;
    }

    /**
     * @return the origin and the chronicle of the settler
     */
    public SettlerPast getPast() {
        return past;
    }

    /** A luxury slot counts at once (vault {@code Systems/Needs.md}). */
    private void countPossessions() {
        if (level() instanceof ServerLevel server) {
            LuxuryPossessions.changed(work, inventory, work.slotDay(server));
        }
    }

    /**
     * @return the equipment (tool belt, offhand, pockets, armor, luxury; see the slot constants)
     */
    public SimpleContainer getInventory() {
        return inventory;
    }

    /**
     * Makes the settler a member of a settlement and restricts it to the settlement area.
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement
     */
    public void joinSettlement(SettlementData data, Settlement settlement) {
        settlementId = settlement.id();
        data.addMember(settlement, getUUID());
        SettlementRoster.record(this);
        countDaysFrom(data, settlement);
        updateHome(settlement);
    }

    /**
     * From now on the diary numbers its days from the founding of this settlement. A newcomer is told before it writes of its
     * arrival, which happens before it joins.
     */
    void countDaysFrom(SettlementData data, Settlement settlement) {
        if (level() instanceof ServerLevel level) {
            long founding = data.foundingDay(settlement, DayClock.day(level));
            past.updateChronicle(chronicle -> chronicle.withFoundingDay(founding));
        }
    }

    /**
     * Turns a visitor of an inn into a member of a settlement. It is the same entity with the same name, past and levels; only its
     * state switches. The caller ends the stay and gives it a bed.
     *
     * @param data       the dimension's settlement data
     * @param settlement the settlement the visitor joins
     */
    public void becomeSettler(SettlementData data, Settlement settlement) {
        // A visitor hired in its sleep leaves its guest bed free; one hired with a beer in its hand puts it back.
        wakeUp();
        visitorDay.hired();
        setVisitedSettlementId(-1);
        joinSettlement(data, settlement);
        if (level() instanceof ServerLevel level) {
            // It keeps what it told; the daily story share starts with its next waking time.
            work.spendStoryToday(level);
        }
    }

    /**
     * Makes the settler homeless: keeps name, inventory and skills, drops all jobs except Laborer (their work state is
     * forgotten, e.g. a mission it was away on ends).
     */
    public void becomeHomeless() {
        Diary.homeless(this);
        settlementId = -1;
        setJobs(List.of());
        setHomeTo(blockPosition(), HOMELESS_RADIUS);
    }

    /**
     * Lies down without a bed: on a straw bed (rendered client-side) or on the bare ground.
     *
     * @param spot  the spot and lying direction
     * @param straw whether a straw bed is shown
     */
    public void sleepOnStraw(SettlerBeds.StrawSpot spot, boolean straw) {
        Vec3 pos = Vec3.atBottomCenterOf(spot.pos());
        // Like vanilla beds: lying height on top of the (4 px) straw bed plus 0.125, otherwise the body is hidden in it.
        setPos(pos.x, pos.y + (straw ? STRAW_BED_HEIGHT : 0.0) + 0.125, pos.z);
        setSleepingPos(spot.pos());
        setPose(Pose.SLEEPING);
        setDeltaMovement(Vec3.ZERO);
        entityData.set(STRAW, spot.facing().get2DDataValue() + (straw ? 0 : 4));
    }

    /**
     * Gets up from a bed, straw bed or the ground.
     */
    public void wakeUp() {
        if (isSleeping()) {
            stopSleeping();
        }
        entityData.set(STRAW, -1);
    }

    /**
     * Every way of getting up ends sleeping without a bed as well: vanilla also wakes a sleeper on its own (on the first
     * tick after loading, when hurt, when its bed is gone). A straw bed flag left behind would keep the settler without
     * gravity, floating where it lay.
     */
    @Override
    public void stopSleeping() {
        super.stopSleeping();
        entityData.set(STRAW, -1);
    }

    /**
     * @return whether the settler sleeps without a real bed
     */
    public boolean isSleepingWithoutBed() {
        return entityData.get(STRAW) >= 0;
    }

    /**
     * @return the facing of the straw bed the settler lies on, empty if none is shown
     */
    public Optional<net.minecraft.core.Direction> strawBedFacing() {
        int value = entityData.get(STRAW);
        return value >= 0 && value < 4 ? Optional.of(net.minecraft.core.Direction.from2DDataValue(value)) : Optional.empty();
    }

    /**
     * Sits down (vault {@code Systems/Sitting.md}): the vanilla passenger pose, drawn lowered to the seat, with a lower
     * hitbox. The body keeps the facing, the head keeps looking around. A work break sits on the ground at the settler's
     * own position.
     *
     * @param seat   where the settler sits (the bottom of its hitbox)
     * @param facing the body direction (yaw in degrees)
     */
    public void sitDown(Vec3 seat, float facing) {
        getNavigation().stop();
        setPos(seat);
        setDeltaMovement(Vec3.ZERO);
        setYRot(facing);
        setYBodyRot(facing);
        setYHeadRot(facing);
        setPose(Pose.SITTING);
    }

    /**
     * Stands up where the settler sat; nothing happens if it does not sit.
     */
    public void standUp() {
        if (!isSitting()) {
            return;
        }
        setPose(Pose.STANDING);
        sittingLook.getAvailableGoals().stream().filter(WrappedGoal::isRunning).forEach(WrappedGoal::stop);
    }

    /**
     * @return whether the settler sits
     */
    public boolean isSitting() {
        return hasPose(Pose.SITTING);
    }

    @Override
    protected EntityDimensions getDefaultDimensions(Pose pose) {
        EntityDimensions adult = pose == Pose.SITTING ? SITTING_DIMENSIONS : super.getDefaultDimensions(pose);
        return isChild() ? adult.scale(CHILD_SCALE) : adult;
    }

    /** Sitting keeps the body in the direction it sat down in; the head turns within its usual range. */
    @Override
    protected void tickHeadTurn(float yBodyRotT) {
        if (!isSitting()) {
            super.tickHeadTurn(yBodyRotT);
            return;
        }
        yBodyRot = getYRot();
        yHeadRot = Mth.rotateIfNecessary(yHeadRot, yBodyRot, getMaxHeadYRot());
    }

    /** A hit wears the armor the settler owns by the rule of {@link ArmorWear}, not by the vanilla rule for mobs. */
    @Override
    protected void hurtArmor(DamageSource source, float damage) {
        ArmorWear.wear(this, source, damage);
    }

    /** An injury behind the portal is not heard: the settler is out of sight. */
    @Override
    protected @Nullable SoundEvent getHurtSound(DamageSource source) {
        return SettlerDamage.isNetherInjury(source) ? null : super.getHurtSound(source);
    }

    /**
     * Any damage stands a sitting settler up; a hit of a mob ends a conversation and makes a civilian flee
     * ({@link SettlerFlight#hurtBy}).
     */
    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float damage) {
        standUp();
        boolean hurt = super.hurtServer(level, source, damage);
        if (hurt) {
            flight.hurtBy(source);
            if (source.getEntity() instanceof Mob) {
                work.breakOffTalk();
            }
        }
        return hurt;
    }

    /**
     * @return whether the settler is away (foraging out of sight, on a mission or in the Nether): invisible and not interactable
     */
    public boolean isAway() {
        return food.isAway() || work.isAway();
    }

    /**
     * Settlers never change the dimension: they would leave their settlement. A Netherminer walks into the portal and is
     * only hidden ({@code NetherTrips}).
     */
    @Override
    public boolean canUsePortal(boolean ignorePassenger) {
        return false;
    }

    @Override
    protected boolean isImmobile() {
        // On a mission or in the Nether the AI is skipped entirely; the work behaviour still runs (see tick()).
        return super.isImmobile() || work.isAway();
    }

    @Override
    public void travel(Vec3 input) {
        if (isSleeping() || isAway()) {
            // Lying still: leftover movement (move control, pushes) would slide the settler out of its bed.
            setDeltaMovement(Vec3.ZERO);
            return;
        }
        super.travel(input);
    }

    @Override
    public boolean isPushable() {
        return !isSleeping() && !isSitting() && !isInvisible() && super.isPushable();
    }

    @Override
    public boolean isPickable() {
        // Invisible only while away (foraging, mission): not interactable.
        return !isInvisible() && super.isPickable();
    }

    /**
     * No gravity while lying on a straw bed (it is never placed, nothing holds the settler at its lying height) or while
     * away. Through the gravity, not the NoGravity flag: vanilla saves the flag through {@code isNoGravity()}, so a
     * settler saved while lying would load with gravity off for good, float on the block edge and never walk again.
     */
    @Override
    protected double getDefaultGravity() {
        return isSleepingWithoutBed() || isAway() ? 0.0 : super.getDefaultGravity();
    }

    @Override
    public net.minecraft.core.@org.jspecify.annotations.Nullable Direction getBedOrientation() {
        int value = entityData.get(STRAW);
        return value >= 0 ? net.minecraft.core.Direction.from2DDataValue(value % 4) : super.getBedOrientation();
    }

    private void updateHome(Settlement settlement) {
        // A child keeps to its bed by day too.
        Optional<BlockPos> rest = work.restArea().or(() -> isChild() ? settlement.bedOf(getUUID()) : Optional.empty());
        if (rest.isPresent()) {
            setHomeTo(rest.get(), SettlerWork.restRadius());
            return;
        }
        SettlementManager.homeBlock(settlement, blockPosition())
                .ifPresent(block -> setHomeTo(block.pos(), SettlementRules.joinRadius(block)));
    }

    @Override
    public void tick() {
        long profile = level().isClientSide() ? 0L : com.gilfort.civmod.debug.CivProfiler.start();
        super.tick();
        if (!level().isClientSide() && skinPoolVersion != SettlerSkins.version()) {
            // A data reload may have taken the skin away or brought it back.
            showSkin();
        }
        if (level() instanceof ServerLevel level && work.isAway()) {
            // The AI step is skipped while away; only the work behaviour runs (return, work in the Nether, catch-up).
            work.aiStep(level);
        }
        com.gilfort.civmod.debug.CivProfiler.stop(com.gilfort.civmod.debug.CivProfiler.Section.SETTLERS, profile);
    }

    @Override
    protected void customServerAiStep(ServerLevel level) {
        super.customServerAiStep(level);
        if (isVisitor()) {
            // A visitor ticks no work and no needs; its visit is looked at now and then, and its own day is all it does.
            if ((tickCount + getId()) % CHECK_INTERVAL == 0) {
                checkMembership(level);
            }
            visitorDay.aiStep(level);
            return;
        }
        work.aiStep(level);
        if (tickCount >= castHeldUntil && castTarget().isPresent()) {
            entityData.set(CAST_TARGET, Optional.empty());
        }
        if (isSitting()) {
            // After the work goal: its look at the work target does not hold the head still. Full ticks every other
            // tick, like vanilla's goal selectors.
            if ((tickCount + getId()) % 2 == 0) {
                sittingLook.tick();
            } else {
                sittingLook.tickRunningGoals(false);
            }
        }
        work.socialTick();
        if ((tickCount + getId()) % CHECK_INTERVAL == 0) {
            long profile = com.gilfort.civmod.debug.CivProfiler.start();
            checkMembership(level);
            com.gilfort.civmod.debug.CivProfiler.stop(com.gilfort.civmod.debug.CivProfiler.Section.DECISIONS, profile);
        }
    }

    /**
     * Checks the settlement membership and catches up on Jobs changed while unloaded; a visitor checks that its visit goes on. Runs every
     * {@value #CHECK_INTERVAL} ticks of the AI step; tests call it directly.
     *
     * @param level the settler's level
     */
    public void checkMembership(ServerLevel level) {
        if (isVisitor()) {
            Inns.checkVisit(level, this);
            return;
        }
        SettlementData data = SettlementData.get(level);
        if (!isHomeless()) {
            Optional<Settlement> settlement = data.settlement(settlementId);
            if (settlement.isEmpty()) {
                becomeHomeless();
            } else {
                // A member from an older save does not know the founding it counts from yet.
                countDaysFrom(data, settlement.get());
                updateHome(settlement.get());
                // Drop jobs whose JobBlock vanished or was given to someone else while this settler was unloaded.
                List<SettlerJob> valid = jobs.stream().filter(job -> JobAssignments.holds(data, job.jobBlock(), getUUID())).toList();
                if (valid.size() != jobs.size()) {
                    setJobs(valid);
                }
                // A Job that fell back to the Base Job while this settler was unloaded (a replaced Station Type); with
                // the Base Job held at another JobBlock (an older save) it leaves this one instead.
                for (SettlerJob job : List.copyOf(jobs)) {
                    JobBlockSite.blockAt(level, job.jobBlock())
                            .filter(block -> !StationTypes.isUnlocked(block, job.jobType()) && block.assignee(getUUID())
                                    .filter(assignee -> assignee.job() == block.jobType()).isPresent())
                            .ifPresent(block -> SettlementWorld.catchUpFallBack(level, job.jobBlock(), this));
                }
            }
        } else {
            SettlementManager.settlementNear(data, blockPosition(), HOMELESS_JOIN_DISTANCE)
                    .ifPresent(settlement -> {
                        joinSettlement(data, settlement);
                        Diary.newSettlement(this);
                        SettlementChronicle.writeNamed(this, ModSettlementEntryTypes.ARRIVAL.get());
                    });
        }
        // After the Jobs are checked: a Teacher is paid for a Job it still holds.
        SettlerDues.collect(level, this);
    }

    /**
     * @return the status shown in the GUI
     */
    public Component statusText() {
        if (isVisitor()) {
            return Component.translatable("civmod.settler.status.visitor");
        }
        Optional<Component> threatened = flight.statusText().or(work.guardRetreat()::statusText);
        if (threatened.isPresent()) {
            return threatened.get();
        }
        if (isHomeless()) {
            return Component.translatable("civmod.settler.status.homeless");
        }
        if (work.isAway()) {
            return work.awayStatus().orElse(Component.translatable("civmod.job.status.on_mission"));
        }
        Optional<Component> patientStatus = work.patientStatus();
        if (patientStatus.isPresent()) {
            return patientStatus.get();
        }
        if (isSleeping()) {
            return Component.translatable("civmod.settler.status.sleeping");
        }
        Optional<Component> foodStatus = work.foodStatus();
        if (foodStatus.isPresent()) {
            return foodStatus.get();
        }
        return work.activeJob()
                .map(job -> Component.translatable("civmod.settler.status.job", headline(job.jobBlock()), job.jobType().displayName()))
                .orElse(Component.translatable("civmod.settler.status.idle"));
    }

    /** A treating Doctor and an Undertaker with the dead are named with them here too; every other job status stands without what it is about. */
    private Component headline(BlockPos jobBlock) {
        JobStatus status = work.status(jobBlock);
        return status.namesSubject() ? work.statusText(jobBlock) : status.displayName();
    }

    @Override
    protected InteractionResult mobInteract(Player player, InteractionHand hand) {
        if (player.getItemInHand(hand).getItem() instanceof ScrollOfAssignmentItem || isInvisible()) {
            // Let the scroll handle the interaction (assign / bind); invisible settlers are away.
            return InteractionResult.PASS;
        }
        if (hand == InteractionHand.MAIN_HAND && player instanceof ServerPlayer serverPlayer) {
            SettlerInteraction.onRightClick(this, serverPlayer, player.getItemInHand(hand));
        }
        return InteractionResult.SUCCESS;
    }

    /**
     * Opens the settler window for a player.
     *
     * @param player the player
     * @param anchor the JobBlock it was opened from (the Workers tab): the window then also stays open while the player
     *               stays at that block; empty when opened at the settler
     */
    public void openWindow(ServerPlayer player, Optional<BlockPos> anchor) {
        SettlerInfo info = SettlerInfo.of(this);
        // What the viewer may do: the window greys itself out for a stranger of the settlement (spec #490); the server decides again on every change.
        WindowAccess access = SettlerAccess.of(player.level(), this, player);
        player.openMenu(new SimpleMenuProvider((id, inventory, p) -> new SettlerMenu(id, inventory, this, info, anchor), getName()),
                buffer -> SettlerMenu.writeOpeningData(buffer, info, access));
    }

    /**
     * Dismisses a homeless settler: drops its inventory and removes it.
     */
    public void dismiss() {
        if (level() instanceof ServerLevel && Participation.canBeDismissed(this)) {
            Containers.dropContents(level(), this, inventory);
            discard();
        }
    }

    /**
     * Removes the settler for good (died on a mission): frees its job slots, bed and settlement membership; everything
     * it carries is lost.
     *
     * @param level the level
     */
    public void perish(ServerLevel level) {
        // Lost, not dropped: forgetting the jobs in leaveSettlement would drop the buffers or deliver them into a drop-off.
        work.loseBuffers();
        leaveSettlement(level);
        discard();
    }

    /** A settler that dies of damage frees its claims and leaves a corpse or drops what it carries ({@link SettlerDeath#afterDeath}). */
    @Override
    public void die(DamageSource source) {
        boolean wasAlive = !dead;
        super.die(source);
        if (wasAlive && dead && level() instanceof ServerLevel level) {
            SettlerDeath.afterDeath(level, this, source);
        }
    }

    /** Frees what the settler held in its settlement: job slots, bed, Infirmary bed, straw spot and membership. */
    void leaveSettlement(ServerLevel level) {
        SettlementData data = SettlementData.get(level);
        SettlementChronicle.writeNamed(this, ModSettlementEntryTypes.DEATH.get());
        // Only a death leaves this way: a dead child no longer holds its parents back.
        data.births().died(getUUID());
        Children.parentDied(level, this);
        SettlementWorld.unassignAll(level, this);
        data.settlement(settlementId).ifPresent(settlement -> {
            InfirmaryBeds.release(level, settlement, getUUID());
            settlement.bedOf(getUUID()).ifPresent(bed -> SettlerBeds.release(level, data, settlement, bed));
            data.removeMember(settlement, getUUID());
        });
        SettlerBeds.releaseStrawSpot(getUUID());
        settlementId = -1;
    }

    /** A player that starts seeing the settler gets its open problem bubbles (it missed their "problem on"). */
    @Override
    public void startSeenByPlayer(ServerPlayer player) {
        super.startSeenByPlayer(player);
        work.showProblemsTo(player);
    }

    @Override
    public boolean isInvulnerableTo(ServerLevel level, DamageSource source) {
        return super.isInvulnerableTo(level, source) || SettlerDamage.refuses(this, source);
    }

    @Override
    public boolean removeWhenFarAway(double distanceSquared) {
        return false;
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        // The held tool is only a display copy of a tool belt item; never save it.
        ItemStack held = getItemBySlot(EquipmentSlot.MAINHAND);
        setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        super.addAdditionalSaveData(output);
        setItemSlot(EquipmentSlot.MAINHAND, held);
        output.store("buffers", WorkSave.BuffersSnapshot.CODEC, work.snapshot());
        output.store("school", com.gilfort.civmod.job.SchoolRecord.CODEC, work.schoolRecord());
        work.bookTask().ifPresent(task -> output.store("book_task", com.gilfort.civmod.job.BookTask.CODEC, task));
        output.putString("race", race.toString());
        output.putString("skin", skin.toString());
        output.putInt("settlement", settlementId);
        output.putInt("visiting", visitedSettlementId);
        output.store("jobs", SettlerJob.CODEC.listOf(), jobs);
        output.storeNullable("shown_job", Identifier.CODEC, shownJob);
        ContainerHelper.saveAllItems(output, inventory.getItems());
        food.save(output);
        clothing.save(output);
        output.store("skills", com.gilfort.civmod.job.SettlerSkills.CODEC, skills.snapshot());
        output.store("improvements", SettlerImprovements.CODEC, improvements.snapshot());
        output.storeNullable("study_target", SettlerImprovements.Drawn.CODEC, improvements.drawn().orElse(null));
        output.putInt("xp", xp.points());
        output.store("needs", com.gilfort.civmod.job.NeedState.CODEC, work.needState());
        output.store("tool_needs", com.gilfort.civmod.job.ToolNeeds.Saved.LIST, work.toolNeedStates());
        output.store("entertainment", com.gilfort.civmod.entertainment.Entertainment.CODEC, work.entertainment());
        output.store("luxury", com.gilfort.civmod.luxury.Luxury.CODEC, work.luxury());
        output.store("speed_boost", com.gilfort.civmod.job.SpeedBoost.CODEC, work.speedBoost());
        output.store("control", com.gilfort.civmod.guard.Control.CODEC, work.control());
        output.store("guard_trades", com.gilfort.civmod.guard.GuardTrades.CODEC, work.controlTrades().saved());
        past.save(output);
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        super.readAdditionalSaveData(input);
        // Settlers never use the NoGravity flag; older saves wrote it for a settler lying on straw or away.
        setNoGravity(false);
        race = Optional.ofNullable(Identifier.tryParse(input.getStringOr("race", Races.HUMAN.toString()))).orElse(Races.HUMAN);
        setSkin(input.read("skin", Identifier.CODEC).orElse(SettlerSkins.BASE));
        settlementId = input.getIntOr("settlement", -1);
        setVisitedSettlementId(input.getIntOr("visiting", -1));
        jobs = input.read("jobs", SettlerJob.CODEC.listOf()).map(List::copyOf).orElse(List.of());
        setShownJob(input.read("shown_job", Identifier.CODEC).orElse(null));
        GuardStride.apply(this);
        input.read("buffers", WorkSave.BuffersSnapshot.CODEC).ifPresent(work::restore);
        setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(input, inventory.getItems());
        clothing.showWorn();
        food.load(input);
        clothing.load(input);
        input.read("skills", com.gilfort.civmod.job.SettlerSkills.CODEC).ifPresent(skills::restore);
        input.read("improvements", SettlerImprovements.CODEC).ifPresent(improvements::restore);
        improvements.setDrawn(input.read("study_target", SettlerImprovements.Drawn.CODEC));
        xp.restore(input.getIntOr("xp", 0));
        input.read("needs", com.gilfort.civmod.job.NeedState.CODEC).ifPresent(work::restoreNeeds);
        input.read("school", com.gilfort.civmod.job.SchoolRecord.CODEC).ifPresent(work::setSchoolRecord);
        work.setBookTask(input.read("book_task", com.gilfort.civmod.job.BookTask.CODEC));
        input.read("tool_needs", com.gilfort.civmod.job.ToolNeeds.Saved.LIST).ifPresent(work::restoreToolNeeds);
        input.read("entertainment", com.gilfort.civmod.entertainment.Entertainment.CODEC).ifPresent(work::setEntertainment);
        input.read("luxury", com.gilfort.civmod.luxury.Luxury.CODEC).ifPresent(work::setLuxury);
        input.read("speed_boost", com.gilfort.civmod.job.SpeedBoost.CODEC).ifPresent(work::setSpeedBoost);
        input.read("control", com.gilfort.civmod.guard.Control.CODEC).ifPresent(work::setControl);
        input.read("guard_trades", com.gilfort.civmod.guard.GuardTrades.CODEC).ifPresent(work.controlTrades()::restore);
        past.load(input);
        // After the jobs, skills and needs are back.
        syncTier();
        if (level() instanceof ServerLevel server) {
            setChild(SettlementData.get(server).births().isChild(getUUID()));
        }
        // A settler from before the favourite meal rolls one now, like the appetite on its first use.
        food.rollFavourite(race, getRandom());
        setInvisible(isAway());
    }
}
