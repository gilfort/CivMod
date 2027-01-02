package com.gilfort.civmod.npc;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.chronicle.Diary;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.origin.Origins;
import com.gilfort.civmod.registry.ModDiaryEntryTypes;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;
import com.gilfort.civmod.settlement.Birth;
import com.gilfort.civmod.settlement.Couple;
import com.gilfort.civmod.settlement.Couples;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementChronicle;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Util;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.phys.Vec3;

/**
 * The children of the settlements (vault {@code Systems/Children.md}): a couple has a child at 06:00, and the child counts the
 * mornings until it has grown up. Nothing here runs per tick or in catch-up.
 */
public final class Children {

    /** How far a free bed may stand from the bed of a parent for a birth. */
    public static final int BIRTH_BED_RADIUS_BLOCKS = 10;
    /** The top of a bed, where a newborn appears. */
    private static final double BED_TOP_BLOCKS = 9.0 / 16.0;

    private Children() {
    }

    /**
     * The 06:00 of one settlement: its loaded children count the morning, its couples are worked out again, and each may have a
     * child.
     *
     * @param level      the dimension
     * @param settlement the settlement
     * @param day        the day of this morning
     * @param random     decides couples, births and what a newborn is
     */
    public static void morning(ServerLevel level, Settlement settlement, long day, RandomSource random) {
        SettlementData data = SettlementData.get(level);
        // First: a child that grows up now can pair, and its parents are free again.
        countChildhood(level, data, settlement, day, random);
        // Catches what no bed change announces: a broken bed, a partner who was not loaded.
        Couples.update(level, settlement, random);
        if (CivModConfig.BIRTHS.get() && data.claimBirthDay(settlement, day)) {
            births(level, data, settlement, day, random);
        }
    }

    /**
     * Makes a settler a child with its whole childhood ahead.
     *
     * @param level   the dimension
     * @param settler the settler
     * @param mother  the mother's UUID
     * @param father  the father's UUID
     * @param day     the day of the birth, whose morning does not count
     */
    public static void makeChild(ServerLevel level, Settler settler, UUID mother, UUID father, long day) {
        SettlementData.get(level).births().add(settler.getUUID(), mother, father, ChildRules.get().childhoodDays(), day);
        settler.setChild(true);
    }

    /**
     * Writes the death of a parent into the diary of each of its living children that has not grown up. A child that is not loaded
     * gets the entry once it is loaded again.
     *
     * @param level  the dimension
     * @param parent a settler that has just died
     */
    static void parentDied(ServerLevel level, Settler parent) {
        SettlementData data = SettlementData.get(level);
        long deathDay = parent.getWork().eventDay(level);
        for (UUID member : data.births().childrenOf(parent.getUUID())) {
            Birth birth = data.births().of(member).orElseThrow();
            if (!birth.growing() || birth.dead()) {
                continue;
            }
            boolean mother = birth.mother().equals(parent.getUUID());
            data.dues().addDiaryEntry(member, Diary.entry(
                    (mother ? ModDiaryEntryTypes.MOTHER_DIED : ModDiaryEntryTypes.FATHER_DIED).get(),
                    List.of(parent.getName().getString()), numberInDiary(level, data, member, parent, deathDay)));
            if (level.getEntity(member) instanceof Settler child) {
                SettlerDues.collect(level, child);
            }
        }
    }

    /**
     * The number a child's diary gives a day. A child that is not loaded cannot be asked, so it counts from the founding of the
     * settlement it is a member of, or of the parent's if it has none.
     */
    private static Optional<Long> numberInDiary(ServerLevel level, SettlementData data, UUID child, Settler parent, long day) {
        if (level.getEntity(child) instanceof Settler loaded) {
            return loaded.getPast().chronicle().settlementDay(day);
        }
        return data.settlements().stream().filter(settlement -> settlement.members().contains(child)).findFirst()
                .or(() -> data.settlement(parent.getSettlementId()))
                .map(settlement -> DayClock.settlementDay(data.foundingDay(settlement, DayClock.day(level)), day));
    }

    /**
     * Vanilla's stroll only keeps to a home it is already near, so a child that walked off, for its food for one, is led back.
     * The target is the home itself and the path finds the way: a random hop would have to land inside the home and seldom does.
     *
     * @param settler a settler
     * @return its home for a child that is outside of it, else empty
     */
    public static Optional<Vec3> homeward(Settler settler) {
        if (!settler.isChild() || !settler.hasHome() || settler.isWithinHome()) {
            return Optional.empty();
        }
        return Optional.of(Vec3.atBottomCenterOf(settler.getHomePosition()));
    }

    private static void countChildhood(ServerLevel level, SettlementData data, Settlement settlement, long day, RandomSource random) {
        // Members only: a homeless child pauses. Loaded only: nothing counts while the child is away from the world.
        for (UUID member : List.copyOf(settlement.members())) {
            if (level.getEntity(member) instanceof Settler child && child.isAlive() && data.births().countMorning(member, day)) {
                growUp(level, child, data.births().of(member).orElseThrow(), random);
            }
        }
    }

    private static void growUp(ServerLevel level, Settler child, Birth birth, RandomSource random) {
        child.setChild(false);
        SkinDraw.growUp(child, random);
        SettlementChronicle.writeNamed(child, ModSettlementEntryTypes.GROWN_UP.get());
        Diary.add(child, ModDiaryEntryTypes.GROWN_UP.get(), List.of());
        // A parent that is not loaded gets no entry: a diary is part of the settler.
        Stream.of(birth.mother(), birth.father()).map(level::getEntity)
                .forEach(parent -> {
                    if (parent instanceof Settler settler) {
                        Diary.add(settler, ModDiaryEntryTypes.CHILD_GROWN_UP.get(), List.of(child.getName().getString()));
                    }
                });
        SettlerSpawner.announce(level, child.position(), Component.translatable("civmod.child.grown_up", child.getName()));
    }

    private static void births(ServerLevel level, SettlementData data, Settlement settlement, long day, RandomSource random) {
        List<Couple> couples = new ArrayList<>(settlement.couples());
        // Beds can be short: no couple comes first for good.
        Util.shuffle(couples, random);
        for (Couple couple : couples) {
            if (SettlerSpawner.isFull(settlement)) {
                return;
            }
            if (level.getEntity(couple.woman()) instanceof Settler mother && level.getEntity(couple.man()) instanceof Settler father
                    && ready(level, data, mother) && ready(level, data, father)) {
                SettlerBeds.freeBedNear(level, settlement, settlement.bedOf(couple.woman()).orElseThrow(),
                                settlement.bedOf(couple.man()).orElseThrow(), BIRTH_BED_RADIUS_BLOCKS)
                        .filter(bed -> random.nextDouble() < ChildRules.get().birthChance())
                        .ifPresent(bed -> deliver(level, data, settlement, new Origins.Parents(mother, father), new Cradle(bed, day),
                                random));
            }
        }
    }

    /** Whether a settler can have a child this morning: it is in the settlement, misses nothing and no child of its own grows. */
    private static boolean ready(ServerLevel level, SettlementData data, Settler parent) {
        return parent.isAlive() && !parent.isAway() && !parent.getFood().isForaging()
                && !data.births().hasGrowingChild(parent.getUUID()) && !parent.getWork().missesNeed(level);
    }

    /** Where and when a child is born. */
    private record Cradle(BlockPos bed, long day) {
    }

    /** The birth itself. Everything a newborn is given is set here. */
    private static void deliver(ServerLevel level, SettlementData data, Settlement settlement, Origins.Parents parents, Cradle cradle,
            RandomSource random) {
        Settler child = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        if (child == null) {
            throw new IllegalStateException("The settler type made no settler for a birth at " + cradle.bed());
        }
        Settler mother = parents.mother();
        Settler father = parents.father();
        Vec3 pos = Vec3.upFromBottomCenterOf(cradle.bed(), BED_TOP_BLOCKS);
        child.snapTo(pos.x, pos.y, pos.z, random.nextFloat() * 360.0F, 0.0F);
        child.setRace(mother.getRace());
        Origins.assignBorn(level, child, settlement, parents, random);
        SkinDraw.dressChild(child, mother, father, random);
        for (Job job : ModJobs.REGISTRY) {
            child.getSkills().set(job, SettlerSkills.Skill.START);
        }
        // Before the bed: a child is never part of a couple.
        makeChild(level, child, mother.getUUID(), father.getUUID(), cradle.day());
        child.joinSettlement(data, settlement);
        SettlerBeds.claim(level, data, settlement, child.getUUID(), cradle.bed());
        level.addFreshEntity(child);
        SettlerSpawner.puff(level, pos);
        SettlementChronicle.write(child, ModSettlementEntryTypes.BIRTH.get(),
                List.of(child.getName().getString(), mother.getName().getString(), father.getName().getString()));
        Diary.add(child, ModDiaryEntryTypes.BORN.get(),
                child.getPast().lineage().orElseThrow().params());
        Diary.add(mother, ModDiaryEntryTypes.CHILD_BORN.get(), List.of(child.getName().getString()));
        Diary.add(father, ModDiaryEntryTypes.CHILD_BORN.get(), List.of(child.getName().getString()));
        SettlerSpawner.announce(level, pos,
                Component.translatable("civmod.child.born", child.getName(), mother.getName(), father.getName()));
    }
}
