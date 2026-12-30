package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.CatchUp;
import com.gilfort.civmod.job.Schedule;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.job.SettlerWork;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.npc.ChildRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.origin.Gender;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementRules;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestAssignments;
import com.gilfort.civmod.settlement.TestSettlements;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.decoration.Cushion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests of school (vault {@code Jobs/Teacher.md}, {@code Systems/Children.md}): the Teacher at its desk, the children on
 * their seats and what a school day counts. The clock stands at 08:00 where a test does not move it.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SchoolGameTests {

    private static final BlockPos DESK = new BlockPos(1, 1, 1);
    private static final BlockPos TEACHER = new BlockPos(2, 1, 1);
    private static final BlockPos CUSHION = new BlockPos(6, 1, 4);
    private static final BlockPos PUPIL = new BlockPos(6, 1, 5);
    private static final BlockPos CAMPFIRE = new BlockPos(4, 1, 7);
    private static final BlockPos PANTRY = new BlockPos(1, 1, 8);
    /** Decisions in class, 100 ticks each: exactly half of the school time (7000 ticks, 08:00 to 15:00). */
    static final int LONG_ENOUGH = 35;
    /** One decision less than half of the school time. */
    static final int TOO_SHORT = 34;
    /** The day times of 07:00, 08:00 and 15:00. */
    private static final long BEFORE_SCHOOL = 1000L;
    private static final long SCHOOL_START = 2000L;
    private static final long SCHOOL_END = 9000L;

    private SchoolGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "school_child_sits_in_class", SchoolGameTests::sitsInClass);
            register(helper, "school_day_counts", SchoolGameTests::dayCounts);
            register(helper, "school_needs_missing", SchoolGameTests::needsMissing);
            register(helper, "school_teacher_not_at_work", SchoolGameTests::teacherNotAtWork);
            register(helper, "school_oldest_first", SchoolGameTests::oldestFirst);
            register(helper, "school_data_pack", SchoolGameTests::dataPack);
            register(helper, "school_save_load", SchoolGameTests::saveLoad);
            register(helper, "school_catch_up", SchoolGameTests::noCatchUp);
            register(helper, "school_evening", SchoolGameTests::evening);
            register(helper, "school_tavern_seat", SchoolGameTests::tavernSeat);
            register(helper, "school_visitor_seat", SchoolGameTests::visitorSeat);
            register(helper, "school_teacher_unloaded", SchoolGameTests::teacherUnloaded);
            register(helper, "school_hours", SchoolGameTests::schoolHours);
            register(helper, "school_teacher_other_job", SchoolGameTests::teacherOtherJob);
            register(helper, "school_teacher_catch_up", SchoolGameTests::teacherCatchUp);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    /** A settlement with a Teacher's Desk at {@link #DESK} on a stone floor; no starting settlers spawn. */
    static Settlement classroom(GameTestHelper helper) {
        TavernGameTests.floor(helper);
        helper.setBlock(CAMPFIRE, Blocks.CAMPFIRE);
        TestSettlements.setBlock(helper, DESK, ModBlocks.TEACHERS_DESK.get());
        SettlementData data = SettlementData.get(helper.getLevel());
        Settlement settlement = data.settlementAt(helper.absolutePos(DESK)).orElseThrow();
        data.settlersArrived(settlement);
        return settlement;
    }

    /** A Teacher beside its desk that has made its decision: it is at work. */
    static Settler teacher(GameTestHelper helper, Settlement settlement) {
        Settler teacher = AutoAssignmentGameTests.settler(helper, settlement, "Ada", TEACHER);
        teacher.setNoAi(true);
        teacher.getFood().setLevel(SettlerFood.MAX);
        SettlementWorld.assign(helper.getLevel(), helper.absolutePos(DESK), teacher, ModJobs.TEACHER.get());
        helper.assertTrue(teacher.getJobs().contains(new SettlerJob(ModJobs.TEACHER.get(), helper.absolutePos(DESK))),
                "Hired as the Teacher: " + teacher.getJobs());
        teacher.getWork().decideNow(helper.getLevel());
        return teacher;
    }

    private static Settler pupil(GameTestHelper helper, Settlement settlement, String name, BlockPos at) {
        Settler child = TestChildren.child(helper, settlement, name, Gender.FEMALE, at);
        child.setNoAi(true);
        child.getFood().setLevel(SettlerFood.MAX);
        return child;
    }

    /** One decision, then one tick of its work: a child next to its seat sits down. */
    private static void goToClass(GameTestHelper helper, Settler child) {
        child.getWork().decideNow(helper.getLevel());
        child.getWork().goal().tick();
    }

    /** Runs a test without greetings and conversations, which would take a child away from its way to class by chance. */
    static void quietly(GameTestHelper helper, Runnable test) {
        boolean was = CivModConfig.SOCIAL_LIFE.get();
        try {
            CivModConfig.SOCIAL_LIFE.set(false);
            test.run();
        } finally {
            CivModConfig.SOCIAL_LIFE.set(was);
            helper.getLevel().getEntitiesOfClass(Cushion.class, helper.getBounds()).forEach(Cushion::discard);
        }
        helper.succeed();
    }

    /** The next decisions of a child that sits in class. */
    private static void inClass(GameTestHelper helper, Settler child, int decisions) {
        for (int i = 0; i < decisions; i++) {
            child.getWork().decideNow(helper.getLevel());
        }
    }

    /** A child on a Cushion of its own that sat there for a number of decisions. */
    static Settler lessons(GameTestHelper helper, Settlement settlement, String name, int seat, int decisions) {
        Cushion cushion = TavernGameTests.cushion(helper, new BlockPos(seat, 1, 4), 0.0F);
        Settler child = pupil(helper, settlement, name, new BlockPos(seat, 1, 5));
        goToClass(helper, child);
        helper.assertTrue(child.isSitting() && child.getX() == cushion.getX(), name + " sits on its Cushion, at " + child.position());
        inClass(helper, child, decisions);
        return child;
    }

    /** The Teacher's skill after it earned this much EXP for the first time. */
    private static SettlerSkills.Skill taught(int exp) {
        SettlerSkills skills = new SettlerSkills();
        skills.addExp(ModJobs.TEACHER.get(), exp, SettlementRules.skillCap(1), SkillRules.get(), 0);
        return skills.get(ModJobs.TEACHER.get());
    }

    private static SettlerSkills.Skill skill(Settler teacher) {
        return teacher.getSkills().get(ModJobs.TEACHER.get());
    }

    // ---------------------------------------------------------------- class

    /** School runs from 08:00 to 15:00: no class before, and at the end the child stands up and gives its seat up. */
    private static void schoolHours(GameTestHelper helper) {
        quietly(helper, () -> {
            Settlement settlement = classroom(helper);
            Settler teacher = teacher(helper, settlement);
            ServerLevel level = helper.getLevel();
            long day = DayClock.day(level);
            TavernGameTests.cushion(helper, CUSHION, 0.0F);
            Settler kim = pupil(helper, settlement, "Kim", PUPIL);

            InnGameTests.setClock(level, day, BEFORE_SCHOOL);
            goToClass(helper, kim);
            helper.assertTrue(kim.getWork().schoolSeat(day).isEmpty() && !kim.isSitting(), "No class at 07:00");

            InnGameTests.setClock(level, day, SCHOOL_START);
            teacher.getWork().decideNow(level);
            goToClass(helper, kim);
            helper.assertTrue(kim.isSitting(), "Class at 08:00");
            inClass(helper, kim, LONG_ENOUGH);

            InnGameTests.setClock(level, day, SCHOOL_END);
            kim.getWork().decideNow(level);
            helper.assertTrue(kim.getWork().schoolSeat(day).isEmpty() && !kim.isSitting(), "Class is over at 15:00");
            goToClass(helper, kim);
            helper.assertFalse(kim.isSitting(), "And does not start again");
            helper.assertTrue(skill(teacher).equals(SettlerSkills.Skill.START), "The day is judged in the evening: " + skill(teacher));

            InnGameTests.setClock(level, day, SettlerWork.WORK_END + Schedule.WINDOW_TICKS);
            kim.getWork().decideNow(level);
            helper.assertTrue(skill(teacher).equals(taught(40)), "Judged and paid: " + skill(teacher));
        });
    }

    /** Outside school hours the Teacher's desk is skipped and its next Job works. */
    private static void teacherOtherJob(GameTestHelper helper) {
        quietly(helper, () -> {
            Settlement settlement = classroom(helper);
            ServerLevel level = helper.getLevel();
            long day = DayClock.day(level);
            Settler teacher = teacher(helper, settlement);
            TestSettlements.setBlock(helper, PANTRY, ModBlocks.PANTRY_BLOCK.get());
            TavernGameTests.host(helper, helper.absolutePos(PANTRY), teacher);
            BlockPos desk = helper.absolutePos(DESK);
            BlockPos counter = helper.absolutePos(PANTRY);

            InnGameTests.setClock(level, day, BEFORE_SCHOOL);
            teacher.getWork().decideNow(level);
            helper.assertTrue(teacher.getWork().status(desk) == JobStatus.IDLE, "No class at 07:00: " + teacher.getWork().status(desk));
            helper.assertTrue(teacher.getWork().status(counter) != JobStatus.IDLE, "The next Job works before school");

            InnGameTests.setClock(level, day, SCHOOL_START);
            teacher.getWork().decideNow(level);
            helper.assertTrue(teacher.getWork().status(desk) == JobStatus.TEACHING, "At 08:00 it teaches: " + teacher.getWork().status(desk));

            InnGameTests.setClock(level, day, SCHOOL_END);
            teacher.getWork().decideNow(level);
            helper.assertTrue(teacher.getWork().status(desk) == JobStatus.IDLE, "At 15:00 it stops: " + teacher.getWork().status(desk));
            TestAssignments.unassign(SettlementData.get(level), helper.absolutePos(PANTRY));
        });
    }

    /** Catch-up follows the school hours: a Teacher that is also a Lumberjack cuts wood in the hours outside school. */
    private static void teacherCatchUp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<long[]> forced = LumberjackGameTests.forceChunks(helper);
        Settler teacher = CatchUpGameTests.lumberjack(helper, forced);
        SettlerJob wood = teacher.getJobs().get(0);
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 6), ModBlocks.TEACHERS_DESK.get());
        SettlementWorld.assign(level, helper.absolutePos(new BlockPos(1, 1, 6)), teacher, ModJobs.TEACHER.get());
        teacher.setJobs(List.of(wood, teacher.getJobs().get(1)));
        SettlerJob desk = teacher.getJobs().get(1);
        boolean[] done = new boolean[1];
        helper.onEachTick(() -> {
            if (done[0] || LumberjackGameTests.foundNothing(teacher, wood)) {
                return;
            }
            done[0] = true;
            // The desk goes first only now: a Teacher at work at 08:00 would never scan for wood.
            teacher.setJobs(List.of(desk, wood));
            Container container = (Container) level.getBlockEntity(wood.jobBlock());
            int before = items(container) + teacher.getWork().buffer(wood.jobBlock()).count();
            long clock = level.getOverworldClockTime();
            teacher.getWork().setCatchUp(clock - DayClock.DAY_TICKS, clock);
            CatchUp.runNow(level, List.of(teacher));
            int produced = items(container) + teacher.getWork().buffer(wood.jobBlock()).count() - before;
            teacher.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
            helper.assertTrue(produced > 0, "Wood from the hours outside school: " + produced);
            helper.succeed();
        });
    }

    private static int items(Container container) {
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            total += container.getItem(i).getCount();
        }
        return total;
    }

    /** In the work hours a child sits down on a Cushion near the Teacher's Desk. */
    private static void sitsInClass(GameTestHelper helper) {
        quietly(helper, () -> {
            Settlement settlement = classroom(helper);
            Settler teacher = teacher(helper, settlement);
            helper.assertTrue(teacher.getWork().status(helper.absolutePos(DESK)) == JobStatus.TEACHING,
                    "The Teacher is at work: " + teacher.getWork().status(helper.absolutePos(DESK)));
            Cushion cushion = TavernGameTests.cushion(helper, CUSHION, 90.0F);
            Settler child = pupil(helper, settlement, "Kim", PUPIL);
            ServerLevel level = helper.getLevel();

            goToClass(helper, child);

            helper.assertTrue(child.isSitting(), "The child sits in class, at " + child.position());
            helper.assertTrue(child.getX() == cushion.getX() && child.getZ() == cushion.getZ(), "On the Cushion: " + child.position());
            helper.assertTrue(child.getWork().schoolSeat(DayClock.day(level)).isPresent(), "The seat is booked");

            child.getWork().decideNow(level);
            helper.assertTrue(child.isSitting(), "And stays seated at the next decision");
        });
    }

    // ---------------------------------------------------------------- the school day

    /**
     * Half of the school time in class counts the day, once; the Teacher earns 40 EXP at a level 1 desk for the day,
     * however many children it counts for.
     */
    private static void dayCounts(GameTestHelper helper) {
        quietly(helper, () -> {
            Settlement settlement = classroom(helper);
            Settler teacher = teacher(helper, settlement);
            ServerLevel level = helper.getLevel();
            Settler kim = lessons(helper, settlement, "Kim", 4, LONG_ENOUGH);
            Settler mia = lessons(helper, settlement, "Mia", 5, TOO_SHORT);
            Settler ben = lessons(helper, settlement, "Ben", 6, LONG_ENOUGH);
            helper.assertTrue(skill(teacher).equals(SettlerSkills.Skill.START), "Nothing is paid before the evening");

            helper.assertTrue(kim.getWork().endSchoolDay(level, level.getRandom()), "A long enough day counts");
            helper.assertTrue(skill(teacher).equals(taught(40)), "40 EXP for the day: " + skill(teacher));
            helper.assertFalse(kim.getWork().endSchoolDay(level, level.getRandom()), "A day is judged once");
            helper.assertFalse(mia.getWork().endSchoolDay(level, level.getRandom()), "Less than half of the school time does not count");
            helper.assertTrue(ben.getWork().endSchoolDay(level, level.getRandom()), "The day of a second child counts too");
            helper.assertTrue(skill(teacher).equals(taught(40)), "The Teacher is paid once a day: " + skill(teacher));
        });
    }

    /** A child that misses its hearth fire in the evening learns nothing that day, and the Teacher earns nothing. */
    private static void needsMissing(GameTestHelper helper) {
        quietly(helper, () -> {
            Settlement settlement = classroom(helper);
            helper.setBlock(CAMPFIRE, Blocks.AIR);
            Settler teacher = teacher(helper, settlement);
            Settler kim = lessons(helper, settlement, "Kim", 4, LONG_ENOUGH);

            helper.assertFalse(kim.getWork().endSchoolDay(helper.getLevel(), helper.getLevel().getRandom()), "No hearth fire, no school day");
            helper.assertTrue(skill(teacher).equals(SettlerSkills.Skill.START), "Nothing is paid: " + skill(teacher));
        });
    }

    /**
     * Without a Teacher a child books no seat. With one that is not at its desk the child waits on its seat, and the time
     * does not count.
     */
    private static void teacherNotAtWork(GameTestHelper helper) {
        quietly(helper, () -> {
            Settlement settlement = classroom(helper);
            ServerLevel level = helper.getLevel();
            TavernGameTests.cushion(helper, CUSHION, 0.0F);
            Settler kim = pupil(helper, settlement, "Kim", PUPIL);
            goToClass(helper, kim);
            helper.assertTrue(kim.getWork().schoolSeat(DayClock.day(level)).isEmpty() && !kim.isSitting(), "No Teacher, no class");

            Settler teacher = AutoAssignmentGameTests.settler(helper, settlement, "Ada", TEACHER);
            teacher.setNoAi(true);
            SettlementWorld.assign(level, helper.absolutePos(DESK), teacher, ModJobs.TEACHER.get());
            goToClass(helper, kim);
            helper.assertTrue(kim.isSitting(), "With a Teacher it goes to class");
            inClass(helper, kim, LONG_ENOUGH);
            helper.assertFalse(kim.getWork().endSchoolDay(level, level.getRandom()), "A Teacher that never came to its desk taught nothing");
        });
    }

    /**
     * A Teacher has 8 places: of 9 children the youngest gets none, even though it asks first and a 9th Cushion stands free.
     * Every other child has a seat of its own.
     */
    private static void oldestFirst(GameTestHelper helper) {
        quietly(helper, () -> {
            Settlement settlement = classroom(helper);
            teacher(helper, settlement);
            ServerLevel level = helper.getLevel();
            long day = DayClock.day(level);
            for (int x = 1; x <= 5; x++) {
                TavernGameTests.cushion(helper, new BlockPos(x, 1, 3), 0.0F);
            }
            for (int x = 1; x <= 4; x++) {
                TavernGameTests.cushion(helper, new BlockPos(x, 1, 5), 0.0F);
            }
            Settler youngest = pupil(helper, settlement, "Youngest", PUPIL);
            List<Settler> older = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                Settler child = pupil(helper, settlement, "Child" + i, PUPIL);
                // One morning more than the youngest has counted.
                SettlementData.get(level).births().countMorning(child.getUUID(), day + 1);
                older.add(child);
            }

            youngest.getWork().decideNow(level);
            helper.assertTrue(youngest.getWork().schoolSeat(day).isEmpty(), "The youngest leaves the places to the older ones");
            older.forEach(child -> child.getWork().decideNow(level));

            Set<String> seats = new HashSet<>();
            older.forEach(child -> child.getWork().schoolSeat(day).ifPresent(seats::add));
            helper.assertTrue(seats.size() == 8, "8 older children, 8 seats of their own: " + seats);
            youngest.getWork().decideNow(level);
            helper.assertTrue(youngest.getWork().schoolSeat(day).isEmpty(), "A Teacher teaches at most 8");
        });
    }

    /** The school hours come from the data pack, and so do the seats of a Teacher and its EXP. */
    private static void dataPack(GameTestHelper helper) {
        ChildRules.SchoolHours late = ChildRules.merge(List.of(JsonParser.parseString("{\"school_start\": 10, \"school_end\": 12}")))
                .schoolHours();
        helper.assertTrue(late.startTime() == 4000L && late.endTime() == 6000L && late.ticks() == 2000L, "Read from the file: " + late);
        helper.assertTrue(ChildRules.FALLBACK.schoolHours().equals(new ChildRules.SchoolHours(8, 15)), "08:00 to 15:00 without a file");
        try {
            ChildRules.merge(List.of(JsonParser.parseString("{\"school_start\": 15}")));
            helper.fail("A school day that ends before it starts is refused");
        } catch (IllegalArgumentException expected) {
            // Start 15, end 15.
        }

        ChildRules read = ChildRules.merge(List.of(JsonParser.parseString("{\"seats_per_teacher\": 3, \"teacher_exp\": 25}")));
        helper.assertTrue(read.seatsPerTeacher() == 3 && read.teacherExp() == 25, "Read from the file: " + read);

        quietly(helper, () -> {
            ChildRules was = ChildRules.get();
            try {
                ChildRules.use(new ChildRules(was.birthChance(), was.childhoodDays(), 1, 7, was.schoolRoll(), was.schoolHours()));
                Settlement settlement = classroom(helper);
                Settler teacher = teacher(helper, settlement);
                ServerLevel level = helper.getLevel();
                Settler kim = lessons(helper, settlement, "Kim", 4, LONG_ENOUGH);
                TavernGameTests.cushion(helper, new BlockPos(5, 1, 4), 0.0F);
                Settler mia = pupil(helper, settlement, "Mia", new BlockPos(5, 1, 5));
                goToClass(helper, mia);

                helper.assertTrue(mia.getWork().schoolSeat(DayClock.day(level)).isEmpty() || kim.getWork().schoolSeat(DayClock.day(level)).isEmpty(),
                        "One place only");
                helper.assertTrue(kim.getWork().endSchoolDay(level, level.getRandom()), "The day counts");
                helper.assertTrue(skill(teacher).equals(taught(7)), "The EXP of the file: " + skill(teacher));
            } finally {
                ChildRules.use(was);
            }
        });
    }

    /** What a child sat in class and when a Teacher was paid survive a reload. */
    private static void saveLoad(GameTestHelper helper) {
        quietly(helper, () -> {
            Settlement settlement = classroom(helper);
            Settler teacher = teacher(helper, settlement);
            ServerLevel level = helper.getLevel();
            Settler kim = lessons(helper, settlement, "Kim", 4, LONG_ENOUGH);

            Settler child = reloaded(helper, kim);
            helper.assertTrue(child.getWork().schoolRecord().equals(kim.getWork().schoolRecord()), "The lessons: " + child.getWork().schoolRecord());
            helper.assertTrue(child.getWork().schoolRecord().lesson().isPresent(), "There are lessons");

            kim.getWork().endSchoolDay(level, level.getRandom());
            Settler paid = reloaded(helper, teacher);
            helper.assertTrue(paid.getWork().schoolRecord().paidDay() == DayClock.day(level), "Paid today: " + paid.getWork().schoolRecord());
        });
    }

    static Settler reloaded(GameTestHelper helper, Settler settler) {
        return loaded(helper, saved(helper, settler));
    }

    private static CompoundTag saved(GameTestHelper helper, Settler settler) {
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
        settler.saveWithoutId(output);
        return output.buildResult();
    }

    private static Settler loaded(GameTestHelper helper, CompoundTag saved) {
        ServerLevel level = helper.getLevel();
        Settler copy = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
        copy.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved));
        return copy;
    }

    /**
     * Takes a settler out of the world as a chunk unload does.
     *
     * @return what loads it back
     */
    static Supplier<Settler> unload(GameTestHelper helper, Settler settler) {
        CompoundTag saved = saved(helper, settler);
        settler.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        return () -> {
            Settler back = loaded(helper, saved);
            helper.getLevel().addFreshEntity(back);
            return back;
        };
    }

    /** The settlement data as it is after the world was saved and opened again. */
    static SettlementData savedAndLoaded(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        return SettlementData.CODEC.parse(ops, SettlementData.CODEC.encodeStart(ops, SettlementData.get(level)).getOrThrow()).getOrThrow();
    }

    /** A Teacher that is not loaded when its pupils' day counts is paid once it is loaded again, once for that day. */
    private static void teacherUnloaded(GameTestHelper helper) {
        quietly(helper, () -> {
            Settlement settlement = classroom(helper);
            Settler teacher = teacher(helper, settlement);
            ServerLevel level = helper.getLevel();
            Settler kim = lessons(helper, settlement, "Kim", 4, LONG_ENOUGH);
            Settler ben = lessons(helper, settlement, "Ben", 6, LONG_ENOUGH);
            Supplier<Settler> load = unload(helper, teacher);

            helper.assertTrue(kim.getWork().endSchoolDay(level, level.getRandom()), "The day counts without the Teacher");
            helper.assertTrue(ben.getWork().endSchoolDay(level, level.getRandom()), "And the day of a second child");
            int kept = savedAndLoaded(helper).dues().take(teacher.getUUID()).taught().size();
            helper.assertTrue(kept == 1, "One day to be paid survives a save: " + kept);
            Settler back = load.get();
            back.checkMembership(level);

            helper.assertTrue(skill(back).equals(taught(40)), "Paid once for the day: " + skill(back));
            back.checkMembership(level);
            helper.assertTrue(skill(back).equals(taught(40)), "And not again: " + skill(back));
        });
    }

    /** A missed day holds no school: nothing is counted and the Teacher earns nothing. */
    private static void noCatchUp(GameTestHelper helper) {
        quietly(helper, () -> {
            Settlement settlement = classroom(helper);
            Settler teacher = teacher(helper, settlement);
            TavernGameTests.cushion(helper, CUSHION, 0.0F);
            Settler kim = pupil(helper, settlement, "Kim", PUPIL);

            TavernGameTests.catchUpYesterday(helper, teacher, kim);

            helper.assertTrue(kim.getWork().schoolRecord().lesson().isEmpty(), "No lessons: " + kim.getWork().schoolRecord());
            helper.assertTrue(skill(teacher).equals(SettlerSkills.Skill.START), "Nothing is paid: " + skill(teacher));
        });
    }

    /** The first decision after the work day judges the day by itself and gives the seat up. */
    private static void evening(GameTestHelper helper) {
        quietly(helper, () -> {
            Settlement settlement = classroom(helper);
            Settler teacher = teacher(helper, settlement);
            ServerLevel level = helper.getLevel();
            Settler kim = lessons(helper, settlement, "Kim", 4, LONG_ENOUGH);
            long day = DayClock.day(level);

            InnGameTests.setClock(level, day, SettlerWork.WORK_END + Schedule.WINDOW_TICKS);
            kim.getWork().decideNow(level);

            helper.assertTrue(skill(teacher).equals(taught(40)), "Judged and paid: " + skill(teacher));
            helper.assertTrue(kim.getWork().schoolSeat(day).isEmpty(), "The seat is free again");
            helper.assertFalse(kim.isSitting(), "Class is over");
            helper.assertFalse(kim.getWork().endSchoolDay(level, level.getRandom()), "Judged already");
        });
    }

    /** Class and Tavern evening overlap: a guest does not book the seat of a pupil, and takes it once class is over. */
    private static void tavernSeat(GameTestHelper helper) {
        quietly(helper, () -> {
            Settlement settlement = classroom(helper);
            teacher(helper, settlement);
            ServerLevel level = helper.getLevel();
            TestSettlements.setBlock(helper, PANTRY, ModBlocks.PANTRY_BLOCK.get());
            BlockPos pantry = helper.absolutePos(PANTRY);
            Settler host = TavernGameTests.settler(helper, pantry, new BlockPos(2, 1, 8));
            host.setNoAi(true);
            TavernGameTests.host(helper, pantry, host);
            Settler kim = lessons(helper, settlement, "Kim", 4, 0);
            Settler guest = TavernGameTests.settler(helper, pantry, new BlockPos(3, 1, 8));
            guest.setNoAi(true);
            guest.getFood().setLevel(SettlerFood.MAX);
            long day = DayClock.day(level);

            // Every work day has ended, but the child has not decided since.
            InnGameTests.setClock(level, day, SettlerWork.WORK_END + Schedule.WINDOW_TICKS - 1);
            guest.getWork().decideNow(level);
            helper.assertTrue(guest.getWork().tavernSeat(day).isEmpty(), "The only seat is a pupil's");

            InnGameTests.setClock(level, day, SettlerWork.WORK_END + Schedule.WINDOW_TICKS);
            kim.getWork().decideNow(level);
            guest.getWork().decideNow(level);
            helper.assertTrue(guest.getWork().tavernSeat(day).isPresent(), "After class the guest takes it");
        });
    }

    /** A visitor does not sit down on the seat of a pupil. */
    private static void visitorSeat(GameTestHelper helper) {
        InnGameTests.Inn inn = VisitorDayGameTests.newInn(helper);
        Settler visitor = VisitorDayGameTests.oneVisitor(helper, inn);
        BlockPos spot = new BlockPos(4, 1, 5);
        VisitorDayGameTests.place(helper, visitor, spot, new double[] {VisitorDayGameTests.NOTHING});
        TestSettlements.setBlock(helper, new BlockPos(4, 1, 2), ModBlocks.TEACHERS_DESK.get());
        Settler teacher = AutoAssignmentGameTests.settler(helper, inn.settlement(), "Ada", new BlockPos(5, 1, 2));
        teacher.setNoAi(true);
        SettlementWorld.assign(helper.getLevel(), helper.absolutePos(new BlockPos(4, 1, 2)), teacher, ModJobs.TEACHER.get());
        TavernGameTests.cushion(helper, spot, 0.0F);
        Settler kim = pupil(helper, inn.settlement(), "Kim", new BlockPos(4, 1, 6));
        try {
            goToClass(helper, kim);
            helper.assertTrue(kim.isSitting(), "The child sits in class");
            // Longer than the longest stroll, after which a visitor looks for a seat.
            for (int i = 0; i < 40; i++) {
                visitor.visitorDay().decideNow(helper.getLevel());
                helper.assertFalse(visitor.isSitting(), "The only seat is a pupil's, step " + i);
            }
        } finally {
            helper.getLevel().getEntitiesOfClass(Cushion.class, helper.getBounds()).forEach(Cushion::discard);
            VisitorDayGameTests.end(helper, inn, List.of(teacher, kim));
        }
        helper.succeed();
    }
}
