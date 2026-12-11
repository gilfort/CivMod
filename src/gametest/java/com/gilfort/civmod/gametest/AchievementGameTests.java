package com.gilfort.civmod.gametest;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.job.MissionTrip;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.job.SettlerWork;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.mission.MissionRules;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.Races;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.origin.Talent;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.registry.ModSettlementEntryTypes;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementEntry;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the achievement lines of the Settlement Chronicle (vault {@code Systems/Chronicle.md}): level 100, the first
 * masterwork and the first successful mission. Tests of a batch can share a settlement, so each looks only at the lines naming
 * its own settler.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class AchievementGameTests {

    private static final Vec3 SETTLER_AT = new Vec3(2.5, 1.0, 2.5);
    /** The Center Block of a second settlement, above everything else of the test. */
    private static final BlockPos OTHER_CENTER = new BlockPos(2, 20, 2);
    /** The block level whose skill cap reaches level 100. */
    private static final int TOP_BLOCK_LEVEL = 5;
    private static final List<Identifier> ACHIEVEMENTS = List.of(CivMod.id("level_100"), CivMod.id("first_masterwork"),
            CivMod.id("first_mission"));

    private AchievementGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "achievement_level_100", AchievementGameTests::level100);
            register(helper, "achievement_once_per_settler", AchievementGameTests::oncePerSettler);
            register(helper, "achievement_first_masterwork", AchievementGameTests::firstMasterwork);
            register(helper, "achievement_first_mission", AchievementGameTests::firstMission);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- fixtures

    private static long today(GameTestHelper helper) {
        return DayClock.day(helper.getLevel());
    }

    /** A settlement of the level that was founded four days ago, so today is Day 5. */
    private static Settlement dayFive(GameTestHelper helper) {
        Settlement settlement = VillagerConversionGameTests.settlement(helper);
        TestSettlements.foundedOn(settlement, today(helper) - 4);
        return settlement;
    }

    /** A hand-built Human settler of the settlement that does not think. */
    private static Settler member(GameTestHelper helper, Settlement settlement, String name) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 at = helper.absoluteVec(SETTLER_AT);
        settler.snapTo(at.x, at.y, at.z, 0.0F, 0.0F);
        settler.setRace(Races.HUMAN);
        settler.setCustomName(Component.literal(name));
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        settler.joinSettlement(SettlementData.get(level), settlement);
        return settler;
    }

    /** The skill one EXP point short of level 100. */
    private static void almostMaster(Settler settler, Job job) {
        int last = SkillRules.MAX_LEVEL - 1;
        settler.getSkills().set(job, new SettlerSkills.Skill(last, SkillRules.get().expToNext(last) - 1));
    }

    /** Trains the settler from one point short to level 100. */
    private static void reachLevel100(GameTestHelper helper, Settler settler, Job job) {
        almostMaster(settler, job);
        Talent.gainExp(settler, job, 1, SkillRules.MAX_LEVEL);
        helper.assertTrue(settler.getSkills().get(job).level() == SkillRules.MAX_LEVEL, "Level 100: " + settler.getSkills().get(job));
    }

    /** The achievement lines of the settlement that name the settler. */
    private static List<SettlementEntry> lines(Settlement settlement, String name) {
        return settlement.chronicle().stream()
                .filter(line -> ACHIEVEMENTS.contains(line.type()) && line.params().getFirst().equals(name))
                .toList();
    }

    private static SettlementEntry line(String type, String name, Job job, long day) {
        return new SettlementEntry(CivMod.id(type), List.of(name, job.id().toString()), day);
    }

    /** The words of a line name the settler and the Job. */
    private static void assertText(GameTestHelper helper, SettlementEntry line) {
        Component text = ModSettlementEntryTypes.REGISTRY.getOptional(line.type()).orElseThrow().text().apply(line.params());
        Job job = ModJobs.REGISTRY.getOptional(Identifier.parse(line.params().get(1))).orElseThrow();
        helper.assertTrue(text.getContents() instanceof TranslatableContents translatable
                && Language.getInstance().has(translatable.getKey())
                && List.of(translatable.getArgs()).equals(List.of(line.params().getFirst(), job.indefiniteName())), "The words: " + text);
    }

    // ---------------------------------------------------------------- level 100

    /** Level 100 is the only level that writes a line, once for each Job of a settler. */
    private static void level100(GameTestHelper helper) {
        Settlement settlement = dayFive(helper);
        Job lumberjack = ModJobs.LUMBERJACK.get();
        Job guard = ModJobs.GUARD.get();
        Settler settler = member(helper, settlement, "Lara Level");
        try {
            Talent.gainExp(settler, lumberjack, 100_000, SkillRules.MAX_LEVEL / 2);
            helper.assertTrue(settler.getSkills().get(lumberjack).level() > 1, "Levels gained: " + settler.getSkills().get(lumberjack));
            helper.assertTrue(lines(settlement, "Lara Level").isEmpty(), "No line below 100: " + settlement.chronicle());

            reachLevel100(helper, settler, lumberjack);
            SettlementEntry first = line("level_100", "Lara Level", lumberjack, 5);
            helper.assertTrue(lines(settlement, "Lara Level").equals(List.of(first)), "The line: " + settlement.chronicle());
            assertText(helper, first);

            reachLevel100(helper, settler, lumberjack);
            helper.assertTrue(lines(settlement, "Lara Level").equals(List.of(first)), "Once per Job: " + settlement.chronicle());

            reachLevel100(helper, settler, guard);
            helper.assertTrue(lines(settlement, "Lara Level").equals(List.of(first, line("level_100", "Lara Level", guard, 5))),
                    "The other Job has its own: " + settlement.chronicle());
            helper.succeed();
        } finally {
            settler.discard();
        }
    }

    // ---------------------------------------------------------------- once per settler

    /** A settler keeps what it has achieved through a save, a revival and a move to another settlement. */
    private static void oncePerSettler(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SettlementData data = SettlementData.get(level);
        Settlement home = dayFive(helper);
        Job lumberjack = ModJobs.LUMBERJACK.get();
        List<SettlementEntry> once = List.of(line("level_100", "Olga Once", lumberjack, 5));
        Settler settler = member(helper, home, "Olga Once");
        reachLevel100(helper, settler, lumberjack);
        helper.assertTrue(lines(home, "Olga Once").equals(once), "The line: " + home.chronicle());

        Settler loaded = reloaded(helper, settler);
        reachLevel100(helper, loaded, lumberjack);
        helper.assertTrue(lines(home, "Olga Once").equals(once), "Not again after a reload: " + home.chronicle());

        Settler revived = diedAndRevived(helper, loaded);
        reachLevel100(helper, revived, lumberjack);
        helper.assertTrue(lines(home, "Olga Once").equals(once), "Not again after a revival: " + home.chronicle());

        BlockPos center = helper.absolutePos(OTHER_CENTER);
        TestSettlements.centerAt(level, center);
        Settlement other = data.settlements().stream().filter(found -> found.block(center).isPresent()).findFirst().orElseThrow();
        revived.joinSettlement(data, other);
        reachLevel100(helper, revived, lumberjack);
        helper.assertTrue(lines(other, "Olga Once").isEmpty(), "Not again after a move: " + other.chronicle());
        revived.discard();
        helper.succeed();
    }

    /** What the chunk save and load do to a settler. */
    private static Settler reloaded(GameTestHelper helper, Settler settler) {
        ServerLevel level = helper.getLevel();
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        settler.saveWithoutId(output);
        settler.discard();
        Settler loaded = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        level.addFreshEntity(loaded);
        return loaded;
    }

    /** The settler dies and a player brings it back at its corpse with a Totem. */
    private static Settler diedAndRevived(GameTestHelper helper, Settler settler) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = TestPlayers.add(helper, settler.position());
        try {
            settler.kill(level);
            Corpse corpse = CorpseGameTests.onlyCorpse(helper, settler.blockPosition());
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
            player.interactOn(corpse, InteractionHand.MAIN_HAND, corpse.position());
            return level.getEntitiesOfClass(Settler.class, new AABB(settler.blockPosition()).inflate(2),
                            found -> found.getUUID().equals(settler.getUUID()) && found.isAlive()).stream().findFirst()
                    .orElseThrow(() -> helper.assertionException("Not revived"));
        } finally {
            TestPlayers.remove(player);
        }
    }

    // ---------------------------------------------------------------- the first masterwork

    /**
     * A Smith that is caught up writes a line for its first masterwork and one for level 100, both with the day that was
     * missed. A second masterwork writes nothing.
     */
    private static void firstMasterwork(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MasteryGameTests.Run run = MasteryGameTests.smith(helper, List.of(new ItemStack(Items.IRON_INGOT, 6), new ItemStack(Items.STICK, 4)),
                Items.IRON_PICKAXE, MasteryRolls.drawing(1));
        StationTypeGameTests.setLevel(helper, helper.relativePos(run.craft()), TOP_BLOCK_LEVEL);
        Settler settler = run.settler();
        Job smith = SmithGameTests.smith();
        Settlement settlement = SettlementData.get(level).settlement(settler.getSettlementId()).orElseThrow();
        // Founded five days ago: the missed day, yesterday, is Day 5 and today is Day 6.
        TestSettlements.foundedOn(settlement, today(helper) - 5);
        almostMaster(settler, smith);
        String name = settler.getName().getString();

        MasteryGameTests.work(helper, run);

        helper.assertTrue(MasteryGameTests.total(helper, run, Items.IRON_PICKAXE) == 1,
                "The pickaxe is made (status " + settler.getWork().status(run.craft()) + ")");
        SettlementEntry masterwork = line("first_masterwork", name, smith, 5);
        List<SettlementEntry> written = lines(settlement, name);
        helper.assertTrue(written.size() == 2 && written.contains(masterwork) && written.contains(line("level_100", name, smith, 5)),
                "Both lines, on the missed day: " + settlement.chronicle());
        assertText(helper, masterwork);

        settler.getWork().scriptMasteryRandom(MasteryRolls.drawing(1));
        Container store = ClerkGameTests.store(level, run.setup().clerk());
        for (int slot = 0; slot < store.getContainerSize(); slot++) {
            if (store.getItem(slot).is(Items.IRON_PICKAXE)) {
                store.setItem(slot, ItemStack.EMPTY);
            }
        }
        MasteryGameTests.work(helper, run);
        helper.assertTrue(MasteryGameTests.total(helper, run, Items.IRON_PICKAXE) == 1,
                "A second pickaxe (status " + settler.getWork().status(run.craft()) + ")");
        helper.assertTrue(lines(settlement, name).equals(written), "Only the first masterwork: " + settlement.chronicle());
        MasteryGameTests.finish(helper, run);
    }

    // ---------------------------------------------------------------- the first mission

    /**
     * The first successful mission writes a line with the day the mission ended, which need not be the day it is worked out
     * on; a failed one writes none, and neither does a second success.
     */
    private static void firstMission(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = MissionRunGameTests.missionSettler(helper, ModJobs.ADVENTURER.get(), "Mira Mission",
                mission -> mission.villagers().isEmpty());
        Settlement settlement = SettlementData.get(level).settlement(settler.getSettlementId()).orElseThrow();
        // The mission ends in two days, which is Day 5; the clock that all tests share still reads Day 3.
        TestSettlements.foundedOn(settlement, today(helper) - 2);
        BlockPos board = settler.getJobs().getFirst().jobBlock();
        Identifier mission = MissionRunGameTests.offer(helper).stream().filter(entry -> entry.marked()).findFirst().orElseThrow().mission();

        comeBack(helper, settler, board, mission, MissionRules.Outcome.FAILED);
        helper.assertTrue(lines(settlement, "Mira Mission").isEmpty(), "A failed mission: " + settlement.chronicle());

        comeBack(helper, settler, board, mission, MissionRules.Outcome.SUCCESS);
        SettlementEntry first = line("first_mission", "Mira Mission", ModJobs.ADVENTURER.get(), 5);
        helper.assertTrue(lines(settlement, "Mira Mission").equals(List.of(first)), "On the day it ended: " + settlement.chronicle());
        assertText(helper, first);

        comeBack(helper, settler, board, mission, MissionRules.Outcome.SUCCESS);
        helper.assertTrue(lines(settlement, "Mira Mission").equals(List.of(first)), "Only the first: " + settlement.chronicle());
        settler.discard();
        helper.succeed();
    }

    /** The settler returns from a mission that ends in two days; only the return check is told that it is that late. */
    private static void comeBack(GameTestHelper helper, Settler settler, BlockPos board, Identifier mission, MissionRules.Outcome outcome) {
        ServerLevel level = helper.getLevel();
        MissionTrip trip = new MissionTrip(board, mission, MissionRules.returnTime(today(helper) + 2, 1))
                .withExit(helper.absolutePos(new BlockPos(1, 2, 1)));
        settler.getWork().restore(new SettlerWork.BuffersSnapshot(List.of(), List.of(), List.of(), SettlerWork.CatchUpState.NONE,
                Optional.of(trip)));
        settler.getWork().forceMissionOutcome(outcome);
        helper.assertTrue(settler.getWork().returnFromMission(level, trip.returnTime()), "Back from the mission");
    }
}
