package com.gilfort.civmod.gametest;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import javax.imageio.ImageIO;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.client.JobLook;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.TestSettlements;
import com.gilfort.civmod.settlement.TimeWindow;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the shown job of a settler, the Job it worked last (vault {@code Systems/Look.md}): when it changes, when it
 * stays and when it is gone, and the job look files the client draws the clothing from. That every kind of Job marks it is
 * checked in the live tests of the Jobs, with {@link #assertShows}.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ShownJobGameTests {

    private static final BlockPos CLERK = new BlockPos(1, 1, 1);
    private static final BlockPos LUMBERJACK = new BlockPos(8, 1, 1);
    /** The floor reaches to here. */
    private static final BlockPos FLOOR_END = new BlockPos(16, 0, 9);
    /** The Jobs with a clothing layer of their own, which no vanilla profession fits. */
    private static final Set<String> OWN_LAYER = Set.of("adventurer", "archaeologian", "bard", "administrator", "deliveryman");
    /** The variants of the vault table that are a tint of the vanilla layer. */
    private static final Set<String> TINTED = Set.of("dyer", "composter", "concrete_mixer");
    /** The variants of the vault table that are a texture over the vanilla layer. */
    private static final Set<String> OVERLAID = Set.of("florist", "beekeeper", "archer", "treasure_hunter", "enchanter", "clerk",
            "doctor", "alchemist", "undertaker", "miner", "netherminer", "lumberjack", "guard", "knight", "baker", "brewer",
            "tavern_host");
    /** The table of the vault: which vanilla profession the built Jobs wear. */
    private static final Map<String, List<String>> PROFESSIONS = Map.ofEntries(
            Map.entry("farmer", List.of("veggy_farmer", "plantation_farmer", "gatherer", "composter", "florist")),
            Map.entry("shepherd", List.of("animal_farmer", "dyer", "beekeeper")),
            Map.entry("leatherworker", List.of("tailor")),
            Map.entry("fisherman", List.of("fisherman")),
            Map.entry("fletcher", List.of("fletcher", "archer")),
            Map.entry("cartographer", List.of("cartographer", "treasure_hunter")),
            Map.entry("librarian", List.of("researcher", "teacher", "clerk", "printer", "enchanter")),
            Map.entry("cleric", List.of("priest", "doctor", "alchemist", "undertaker")),
            Map.entry("mason", List.of("stonemason", "concrete_mixer", "crusher", "sifter")),
            Map.entry("toolsmith", List.of("craftsperson", "carpenter", "mechanic", "miner", "netherminer", "lumberjack")),
            Map.entry("weaponsmith", List.of("smith", "guard")),
            Map.entry("armorer", List.of("smelter", "founder", "knight")),
            Map.entry("butcher", List.of("cook", "baker", "brewer", "bottler", "tavern_host")));

    private ShownJobGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "shown_job_changes_with_work", ShownJobGameTests::changesWithWork);
            register(helper, "shown_job_kept_while_helping", ShownJobGameTests::keptWhileHelping);
            register(helper, "shown_job_gone_with_the_job", ShownJobGameTests::goneWithTheJob);
            register(helper, "shown_job_teacher", ShownJobGameTests::teacher);
            register(helper, "shown_job_tavern_host", ShownJobGameTests::tavernHost);
            register(helper, "shown_job_looks", ShownJobGameTests::looks);
            register(helper, "shown_job_variants", ShownJobGameTests::variants);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /**
     * @param helper  the test
     * @param settler a settler
     * @param job     the Job whose clothing it should wear
     */
    public static void assertShows(GameTestHelper helper, Settler settler, Job job) {
        helper.assertTrue(settler.shownJob().equals(Optional.of(job.id())),
                "Wears the clothing of " + job.id() + ", shows " + settler.shownJob());
    }

    // ---------------------------------------------------------------- fixtures

    private static void floor(GameTestHelper helper) {
        for (int x = 0; x < FLOOR_END.getX(); x++) {
            for (int z = 0; z < FLOOR_END.getZ(); z++) {
                helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
        }
    }

    private static BlockPos clerkBlock(GameTestHelper helper) {
        TestSettlements.setBlock(helper, CLERK, ModBlocks.CLERK_BLOCK.get());
        return helper.absolutePos(CLERK);
    }

    private static BlockPos lumberjackBlock(GameTestHelper helper) {
        TestSettlements.setBlock(helper, LUMBERJACK, ModBlocks.LUMBERJACK_BLOCK.get());
        for (int y = 1; y < 4; y++) {
            for (int z = 4; z < 7; z++) {
                helper.setBlock(new BlockPos(12, y, z), Blocks.OAK_LOG);
            }
        }
        return helper.absolutePos(LUMBERJACK);
    }

    /** A settler in the settlement of the Clerk block, with an axe and food, that thinks on its own. */
    private static Settler settler(GameTestHelper helper, String name) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        Vec3 spawn = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(3, 1, 3)));
        settler.snapTo(spawn.x, spawn.y, spawn.z, 0.0F, 0.0F);
        settler.setCustomName(Component.literal(name));
        level.addFreshEntity(settler);
        SettlementData data = SettlementData.get(level);
        settler.joinSettlement(data, data.settlementAt(helper.absolutePos(CLERK)).orElseThrow());
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.STONE_AXE));
        settler.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.COOKED_BEEF, 64));
        return settler;
    }

    private static Settler reload(GameTestHelper helper, Settler settler) {
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, helper.getLevel().registryAccess());
        settler.saveWithoutId(output);
        Settler loaded = ModEntityTypes.SETTLER.get().create(helper.getLevel(), EntitySpawnReason.LOAD);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, helper.getLevel().registryAccess(), output.buildResult()));
        return loaded;
    }

    /** A window of one hour that is not open now. */
    private static TimeWindow closedNow(GameTestHelper helper) {
        long hour = TimeWindow.FIRST_HOUR + helper.getLevel().getOverworldClockTime() % 24000L / 1000L;
        return hour < 13 ? new TimeWindow(18, 19) : new TimeWindow(TimeWindow.FIRST_HOUR, TimeWindow.FIRST_HOUR + 1);
    }

    // ---------------------------------------------------------------- tests

    /**
     * A new hire wears nothing until it works; then the clothing follows the Job it worked last, stays while it sleeps and is
     * saved with the settler.
     */
    private static void changesWithWork(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        floor(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, FLOOR_END);
        BlockPos clerk = clerkBlock(helper);
        BlockPos lumberjack = lumberjackBlock(helper);
        Settler settler = settler(helper, "Dresser");
        SettlementWorld.assign(level, clerk, settler, ModJobs.CLERK.get());
        helper.assertTrue(settler.shownJob().isEmpty(), "Nothing before the first work: " + settler.shownJob());
        helper.startSequence()
                .thenWaitUntil(() -> assertShows(helper, settler, ModJobs.CLERK.get()))
                .thenExecute(() -> {
                    SettlementWorld.assign(level, lumberjack, settler, ModJobs.LUMBERJACK.get());
                    settler.setJobs(List.of(settler.jobAt(lumberjack).orElseThrow(), settler.jobAt(clerk).orElseThrow()));
                    assertShows(helper, settler, ModJobs.CLERK.get());
                })
                .thenWaitUntil(() -> assertShows(helper, settler, ModJobs.LUMBERJACK.get()))
                .thenExecute(() -> {
                    settler.setNoAi(true);
                    settler.startSleeping(settler.blockPosition());
                })
                .thenIdle(40)
                .thenExecute(() -> {
                    assertShows(helper, settler, ModJobs.LUMBERJACK.get());
                    assertShows(helper, reload(helper, settler), ModJobs.LUMBERJACK.get());
                    settler.discard();
                    forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
                })
                .thenSucceed();
    }

    /** A settler whose own Job is closed helps as a Laborer in its own clothing. */
    private static void keptWhileHelping(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        floor(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, FLOOR_END);
        BlockPos clerk = clerkBlock(helper);
        BlockPos lumberjack = lumberjackBlock(helper);
        Settler settler = settler(helper, "Helper");
        SettlementWorld.assign(level, clerk, settler, ModJobs.CLERK.get());
        helper.startSequence()
                .thenWaitUntil(() -> assertShows(helper, settler, ModJobs.CLERK.get()))
                .thenExecute(() -> settler.setJobs(List.of(settler.jobAt(clerk).orElseThrow().withWindow(Optional.of(closedNow(helper))))))
                .thenWaitUntil(() -> helper.assertTrue(settler.getWork().buffer(lumberjack).count() > 0,
                        "No wood from helping yet (status " + settler.getWork().status(lumberjack) + ")"))
                .thenExecute(() -> {
                    assertShows(helper, settler, ModJobs.CLERK.get());
                    settler.discard();
                    forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
                })
                .thenSucceed();
    }

    /** Every way of losing the shown Job takes the clothing off at once; losing another Job leaves it on. */
    private static void goneWithTheJob(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        floor(helper);
        BlockPos clerk = clerkBlock(helper);
        BlockPos lumberjack = lumberjackBlock(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, FLOOR_END);
        Settler settler = settler(helper, "Loser");
        SettlementWorld.assign(level, clerk, settler, ModJobs.CLERK.get());
        helper.startSequence()
                .thenWaitUntil(() -> assertShows(helper, settler, ModJobs.CLERK.get()))
                .thenExecute(() -> {
                    settler.setNoAi(true);
                    Settler removed = reload(helper, settler);
                    removed.addJob(new SettlerJob(ModJobs.LUMBERJACK.get(), lumberjack));
                    removed.removeJob(lumberjack);
                    assertShows(helper, removed, ModJobs.CLERK.get());
                    removed.removeJob(clerk);
                    helper.assertTrue(removed.shownJob().isEmpty(), "Removed: " + removed.shownJob());

                    Settler replaced = reload(helper, settler);
                    replaced.replaceJob(clerk, ModJobs.LUMBERJACK.get());
                    helper.assertTrue(replaced.shownJob().isEmpty(), "Replaced: " + replaced.shownJob());

                    Settler apprentice = reload(helper, settler);
                    apprentice.setJobs(List.of(SettlerJob.apprentice(ModJobs.CLERK.get(), clerk)));
                    helper.assertTrue(apprentice.shownJob().isEmpty(), "Only an apprentice now: " + apprentice.shownJob());
                    settler.discard();
                    forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
                })
                .thenSucceed();
    }

    /** A Teacher at its desk wears its clothing, pupils or not. */
    private static void teacher(GameTestHelper helper) {
        worksAt(helper, ModBlocks.TEACHERS_DESK.get(), ModJobs.TEACHER.get());
    }

    /** A Tavern Host at its Pantry wears its clothing. */
    private static void tavernHost(GameTestHelper helper) {
        worksAt(helper, ModBlocks.PANTRY_BLOCK.get(), ModJobs.TAVERN_HOST.get());
    }

    /** A settler hired for the Job of one JobBlock comes to wear its clothing. */
    private static void worksAt(GameTestHelper helper, Block block, Job job) {
        ServerLevel level = helper.getLevel();
        floor(helper);
        List<long[]> forced = LumberjackGameTests.forceChunks(helper, FLOOR_END);
        clerkBlock(helper);
        TestSettlements.setBlock(helper, LUMBERJACK, block);
        Settler settler = settler(helper, "Ada");
        SettlementWorld.assign(level, helper.absolutePos(LUMBERJACK), settler, job);
        helper.succeedWhen(() -> {
            assertShows(helper, settler, job);
            settler.discard();
            forced.forEach(chunk -> level.setChunkForced((int) chunk[0], (int) chunk[1], false));
        });
    }

    /**
     * Every built Job has its job look file with the profession of the table; the Gatherer alone shows it without the hat.
     * The five that no vanilla profession fits name a layer of the mod, which is a texture in the skin layout.
     */
    private static void looks(GameTestHelper helper) {
        PROFESSIONS.forEach((profession, jobs) -> jobs.forEach(job -> {
            JobLook look = look(helper, job).orElse(null);
            helper.assertTrue(look != null && look.profession().equals(Identifier.withDefaultNamespace(profession))
                    && look.hat() != job.equals("gatherer"), job + " wears the " + profession + " layer: " + look);
        }));
        OWN_LAYER.forEach(job -> {
            JobLook look = look(helper, job).orElse(null);
            helper.assertTrue(look != null && look.profession().equals(CivMod.id(job)) && look.hat() && look.tint().isEmpty(),
                    job + " wears a layer of its own: " + look);
            Optional<BufferedImage> layer = image(look.professionTexture());
            helper.assertTrue(layer.isPresent() && layer.get().getWidth() == 64 && layer.get().getHeight() == 64,
                    "The layer of " + job + " is there in the skin layout: " + look.professionTexture());
        });
        List<String> listed = PROFESSIONS.values().stream().flatMap(List::stream).toList();
        for (Job job : ModJobs.REGISTRY) {
            if (job.id().getNamespace().equals(CivMod.MOD_ID) && !job.id().getPath().startsWith("gametest_")) {
                String name = job.id().getPath();
                helper.assertTrue(listed.contains(name) != OWN_LAYER.contains(name), "Each built Job is in the table once: " + name);
            }
        }
        helper.succeed();
    }

    /**
     * The variants of the table: Dyer, Composter and Concrete Mixer are tinted, the others have a texture over the layer in the
     * skin layout, found by the Job id, also in the assets of an add-on.
     */
    private static void variants(GameTestHelper helper) {
        for (Job job : ModJobs.REGISTRY) {
            String name = job.id().getPath();
            if (!job.id().getNamespace().equals(CivMod.MOD_ID) || name.startsWith("gametest_")) {
                continue;
            }
            boolean tinted = look(helper, name).flatMap(JobLook::tint).isPresent();
            helper.assertTrue(tinted == TINTED.contains(name), name + " is tinted: " + tinted);
            Optional<BufferedImage> overlay = image(JobLook.overlayTexture(job.id()));
            helper.assertTrue(overlay.isPresent() == OVERLAID.contains(name), name + " has an overlay: " + overlay.isPresent());
            overlay.ifPresent(texture -> helper.assertTrue(texture.getWidth() == 64 && texture.getHeight() == 64,
                    "The overlay of " + name + " keeps the skin layout: " + texture.getWidth() + "x" + texture.getHeight()));
        }
        Identifier addon = JobLook.overlayTexture(Identifier.fromNamespaceAndPath("jeweler", "jeweler"));
        helper.assertTrue(addon.equals(Identifier.fromNamespaceAndPath("jeweler", "textures/entity/settler/profession/jeweler.png")),
                "An add-on's overlay is in its own assets: " + addon);
        helper.succeed();
    }

    private static Optional<BufferedImage> image(Identifier texture) {
        String path = "/assets/" + texture.getNamespace() + "/" + texture.getPath();
        try (InputStream file = CivMod.class.getResourceAsStream(path)) {
            return file == null ? Optional.empty() : Optional.of(ImageIO.read(file));
        } catch (IOException e) {
            throw new UncheckedIOException(path, e);
        }
    }

    /** The server has no resource manager for assets; the file is read from the class path, where the client's pack takes it from. */
    private static Optional<JobLook> look(GameTestHelper helper, String job) {
        String path = "/assets/" + CivMod.MOD_ID + "/" + JobLook.FOLDER + "/" + job + ".json";
        try (InputStream file = CivMod.class.getResourceAsStream(path)) {
            if (file == null) {
                return Optional.empty();
            }
            return JobLook.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseReader(new InputStreamReader(file, StandardCharsets.UTF_8)))
                    .result();
        } catch (IOException e) {
            throw new UncheckedIOException(path, e);
        }
    }
}
