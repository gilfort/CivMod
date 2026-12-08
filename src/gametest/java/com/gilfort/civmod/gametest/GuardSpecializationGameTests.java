package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.job.TestGuardSpecialization;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.JobAssignments;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.TestSettlements;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.ItemStacksResourceHandler;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

/**
 * GameTests for what a Guard Specialization can set (spec #425, ticket #426): a test Job of the Guard category with a JobBlock of
 * its own and a profile ({@link TestGuardSpecialization}) that differs from the Guard's in each point.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class GuardSpecializationGameTests {

    private static final Identifier SPECIALIST = CivMod.id("gametest_guard_specialist");
    private static final int TWO_DECISIONS_TICKS = 220;
    private static final String RETREATING = "civmod.settler.status.retreating";
    private static final String RECOVERING = "civmod.settler.status.recovering";
    /** Far from the JobBlock, so a retreat takes a while and reads "Retreating". */
    private static final BlockPos FAR = new BlockPos(12, 1, 6);

    /** Past the end of the scene's floor, with nothing to walk on. */
    private static final BlockPos OVER_THE_GAP = new BlockPos(20, 1, 2);

    private static final Identifier SHOWCASE = CivMod.id("gametest_showcase");
    private static final BlockPos SHOWCASE_SPOT = new BlockPos(6, 1, 2);
    /** What the showcase block holds; one test uses it. */
    private static final Showcase SHOWCASE_INVENTORY = new Showcase();

    /** An inventory that shows what it holds and hands none of it out, as a locked slot of another mod's container does. */
    private static final class Showcase extends ItemStacksResourceHandler {
        private int refused;

        private Showcase() {
            super(1);
        }

        @Override
        public int extract(int index, ItemResource resource, int amount, TransactionContext transaction) {
            refused++;
            return 0;
        }
    }

    private GuardSpecializationGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(CivModApi.JOB_REGISTRY, helper -> helper.register(SPECIALIST,
                Job.builder(JobCategory.GUARD).icon(() -> Items.TRIDENT).profile(TestGuardSpecialization::new).build()));
        event.register(Registries.BLOCK, helper -> ServiceGameTests.block(helper, SPECIALIST));
        event.register(Registries.BLOCK, helper -> helper.register(SHOWCASE,
                new Block(BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK, SHOWCASE)))));
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "guard_specialization_retreat_threshold", GuardSpecializationGameTests::retreatThreshold);
            register(helper, "guard_specialization_walking_factor", GuardSpecializationGameTests::walkingFactor);
            register(helper, "guard_specialization_orders_its_weapon", GuardSpecializationGameTests::ordersItsWeapon);
            register(helper, "guard_specialization_fetches_its_weapon", GuardSpecializationGameTests::fetchesItsWeapon);
            register(helper, "guard_specialization_weapon_need", GuardSpecializationGameTests::weaponNeed);
            register(helper, "guard_specialization_attack", GuardSpecializationGameTests::attack);
            register(helper, "guard_specialization_offhand_gear", GuardSpecializationGameTests::offhandGear);
            register(helper, "guard_specialization_offhand_gear_refused", GuardSpecializationGameTests::refusedOffhandGear);
        });
    }

    @SubscribeEvent
    static void onCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlock(Capabilities.Item.BLOCK, (level, pos, state, blockEntity, side) -> SHOWCASE_INVENTORY,
                BuiltInRegistries.BLOCK.getValue(SHOWCASE));
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    /** The specialist's JobBlock and a settler holding the Job, decided once so it is on its job step. */
    private static ServiceGameTests.Scene scene(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, SPECIALIST);
        scene.performer().getWork().decideNow(helper.getLevel());
        return scene;
    }

    /**
     * It walks at half the speed of a settler for as long as it holds the Job, also after being saved and loaded; without the
     * Job it walks as everyone does.
     */
    private static void walkingFactor(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        Settler guard = scene.performer();
        helper.assertTrue(speed(guard) == 0.25, "Half of the settler's 0.5: " + speed(guard));
        Settler loaded = reloaded(helper, guard);
        helper.assertTrue(speed(loaded) == 0.25, "Still half after loading: " + speed(loaded));
        guard.removeJob(helper.absolutePos(ServiceGameTests.JOB_BLOCK));
        helper.assertTrue(speed(guard) == 0.5, "Without the Job it walks as everyone: " + speed(guard));
        ServiceGameTests.cleanUp(helper.getLevel(), scene);
        helper.succeed();
    }

    private static double speed(Settler settler) {
        return settler.getAttributeValue(Attributes.MOVEMENT_SPEED);
    }

    /** A second entity loaded from what the settler saves; it never joins the level. */
    private static Settler reloaded(GameTestHelper helper, Settler settler) {
        ServerLevel level = helper.getLevel();
        TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        settler.saveWithoutId(output);
        Settler loaded = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.LOAD);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        return loaded;
    }

    /** A sword is no weapon of the specialist: the bubble shows a trident and one is asked for at the Home Clerk. */
    private static void ordersItsWeapon(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        ServerLevel level = helper.getLevel();
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        BlockPos relative = new BlockPos(1, 1, 13);
        TestSettlements.setBlock(helper, relative, BuiltInRegistries.BLOCK.getValue(SPECIALIST));
        BlockPos post = helper.absolutePos(relative);
        Settler guard = ToolSupplyGameTests.worker(helper, SettlementData.get(level), settlement, post, post.offset(1, 0, 1), "Guard",
                ModJobs.REGISTRY.getValue(SPECIALIST));
        guard.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.IRON_SWORD));
        // With its offhand gear in place the weapon is the only thing it lacks.
        guard.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.SHIELD));
        guard.getWork().restoreToolNeeds(List.of());
        guard.getWork().decideNow(level);

        helper.assertTrue(guard.getWork().status(post) == JobStatus.NO_TOOL, "The status is No tool: " + guard.getWork().status(post));
        helper.assertTrue(guard.getWork().recentThoughts().stream()
                .anyMatch(show -> show.bubble() == ThoughtBubble.NO_TOOL && show.on() && show.icon() == Items.TRIDENT),
                "The tool missing bubble shows a trident: " + guard.getWork().recentThoughts());
        List<Item> asked = settlement.requests().stream()
                .filter(request -> request.reservedFor().filter(ReservedFor.settler(guard.getUUID())::equals).isPresent())
                .map(request -> request.item().item()).toList();
        helper.assertTrue(asked.equals(List.of(Items.TRIDENT)), "One request for a trident: " + asked);
        ToolSupplyGameTests.finish(helper, guard);
    }

    /** It fetches its weapon from the collect inventory, passing over a sword there, and holds it. */
    private static void fetchesItsWeapon(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, SPECIALIST);
        Settler guard = scene.performer();
        JobBlockEntity storage = helper.getBlockEntity(ServiceGameTests.JOB_BLOCK, JobBlockEntity.class);
        storage.setItem(0, new ItemStack(Items.IRON_SWORD));
        storage.setItem(1, new ItemStack(Items.TRIDENT));
        guard.getWork().decideNow(helper.getLevel());

        helper.succeedWhen(() -> {
            helper.assertTrue(guard.getInventory().getItem(Settler.BELT_START).is(Items.TRIDENT), "The trident is on its belt");
            helper.assertTrue(guard.getMainHandItem().is(Items.TRIDENT), "And in its hand: " + guard.getMainHandItem());
            helper.assertTrue(storage.getItem(0).is(Items.IRON_SWORD), "The sword stays where it is");
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    /** Its Tools need follows the rule of its weapon: from skill 41 the trident has to be enchanted, whatever its tier. */
    private static void weaponNeed(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, SPECIALIST);
        ServerLevel level = helper.getLevel();
        Settler guard = scene.performer();
        BlockPos post = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        helper.getBlockEntity(ServiceGameTests.JOB_BLOCK, JobBlockEntity.class).setJobLevel(5);
        SettlementManager.setLevel(SettlementData.get(level), post, 5, SettlementManager.Listener.NONE);
        guard.getSkills().set(scene.job(), new SettlerSkills.Skill(50, 0));
        guard.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.TRIDENT));
        SettlerJob job = guard.getJobs().getFirst();
        guard.getWork().restoreToolNeeds(List.of());

        guard.getWork().checkNeedsNow(level, 100L);
        guard.getWork().checkNeedsNow(level, 101L);
        helper.assertTrue(guard.getWork().toolLevel(job) == 40, "A plain trident at 50: back to 40: " + guard.getWork().toolLevel(job));
        ItemStack enchanted = new ItemStack(Items.TRIDENT);
        enchanted.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.UNBREAKING), 1);
        guard.getInventory().setItem(Settler.BELT_START, enchanted);
        guard.getWork().checkNeedsNow(level, 101L);
        helper.assertTrue(guard.getWork().toolLevel(job) == 50, "An enchanted one meets it: " + guard.getWork().toolLevel(job));
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }

    /**
     * Its own attack: it hits a zombie 18 blocks away, further than the Guard looks and over a gap no path crosses, for 7 a
     * hit with its trident (a melee hit does 9), and stays where it is.
     */
    private static void attack(GameTestHelper helper) {
        List<long[]> beyond = LumberjackGameTests.forceChunks(helper, OVER_THE_GAP);
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, SPECIALIST);
        Settler guard = scene.performer();
        guard.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.TRIDENT));
        guard.getWork().decideNow(helper.getLevel());
        Zombie zombie = GuardRetreatGameTests.zombie(helper, OVER_THE_GAP);
        List<Float> healths = new ArrayList<>(List.of(zombie.getHealth()));
        helper.onEachTick(() -> {
            if (healths.getLast() != zombie.getHealth()) {
                healths.add(zombie.getHealth());
            }
        });

        helper.succeedWhen(() -> {
            helper.assertFalse(zombie.isAlive(), "The zombie dies: " + healths);
            float firstHit = healths.get(0) - healths.get(1);
            helper.assertTrue(firstHit > 6.5F && firstHit <= 7.0F, "A hit does 7, less the zombie's armor: " + healths);
            helper.assertTrue(ServiceGameTests.horizontalDistance(helper, guard, ServiceGameTests.JOB_BLOCK) <= 4.0,
                    "It did not walk up to the zombie: " + helper.relativePos(guard.blockPosition()));
            beyond.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    /**
     * Its offhand gear is a shield: it fetches one from the collect inventory into the offhand slot and what the slot held
     * moves to the pockets. With no room there it leaves both where they are.
     */
    private static void offhandGear(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, SPECIALIST);
        ServerLevel level = helper.getLevel();
        Settler guard = scene.performer();
        guard.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.TRIDENT));
        guard.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.ARROW, 5));
        for (int pocket = 1; pocket < Settler.POCKETS_SIZE; pocket++) {
            guard.getInventory().setItem(Settler.POCKETS_START + pocket, new ItemStack(Items.STICK, 64));
        }
        JobBlockEntity storage = helper.getBlockEntity(ServiceGameTests.JOB_BLOCK, JobBlockEntity.class);
        storage.setItem(0, new ItemStack(Items.SHIELD));
        guard.getWork().decideNow(level);
        BlockPos post = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        helper.assertTrue(guard.getWork().status(post) == JobStatus.GUARDING, "No room for the arrows: it fetches nothing: "
                + guard.getWork().status(post));
        guard.getInventory().setItem(Settler.POCKETS_START + 1, ItemStack.EMPTY);
        guard.getWork().decideNow(level);

        helper.succeedWhen(() -> {
            helper.assertTrue(guard.getInventory().getItem(Settler.OFFHAND).is(Items.SHIELD), "The shield is in the offhand slot");
            ItemStack arrows = guard.getInventory().getItem(Settler.POCKETS_START + 1);
            helper.assertTrue(arrows.is(Items.ARROW) && arrows.getCount() == 5, "The arrows are in the pockets: " + arrows);
            helper.assertTrue(storage.getItem(0).isEmpty(), "Taken from the storage");
            ServiceGameTests.cleanUp(level, scene);
        });
    }

    /**
     * A collect inventory that shows a shield and does not hand it out: it walks there once, not again at the next decision.
     * With an empty belt the search for a weapon has just found nothing, which does not keep it from going for the shield.
     */
    private static void refusedOffhandGear(GameTestHelper helper) {
        ServiceGameTests.Scene scene = ServiceGameTests.scene(helper, SPECIALIST);
        ServerLevel level = helper.getLevel();
        Settler guard = scene.performer();
        BlockPos post = helper.absolutePos(ServiceGameTests.JOB_BLOCK);
        helper.setBlock(SHOWCASE_SPOT, BuiltInRegistries.BLOCK.getValue(SHOWCASE));
        helper.assertTrue(JobAssignments.cyclePoint(SettlementData.get(level), post, helper.absolutePos(SHOWCASE_SPOT), false, true)
                == JobAssignments.PointResult.COLLECT, "The showcase is the collect inventory");
        SHOWCASE_INVENTORY.set(0, ItemResource.of(Items.SHIELD), 1);
        SHOWCASE_INVENTORY.refused = 0;
        guard.getWork().decideNow(level);
        guard.getWork().decideNow(level);
        helper.assertTrue(guard.getWork().status(post) == JobStatus.FETCHING_TOOL, "It goes for the shield: "
                + guard.getWork().status(post));

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(SHOWCASE_INVENTORY.refused > 0, "It tries to take the shield"))
                .thenExecute(() -> {
                    guard.getWork().decideNow(level);
                    helper.assertTrue(guard.getWork().status(post) == JobStatus.NO_TOOL, "It does not walk there again: "
                            + guard.getWork().status(post));
                    ServiceGameTests.cleanUp(level, scene);
                })
                .thenSucceed();
    }

    /** It retreats below 35 % health: at 7 of 20 it stays on duty, at 6 it breaks off. */
    private static void retreatThreshold(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        Settler guard = scene.performer();
        GuardRetreatGameTests.teleport(helper, guard, FAR);
        guard.setHealth(7.0F);

        helper.startSequence()
                .thenExecuteAfter(TWO_DECISIONS_TICKS, () -> {
                    helper.assertFalse(GuardRetreatGameTests.says(guard, RETREATING) || GuardRetreatGameTests.says(guard, RECOVERING),
                            "7 of 20 stays on duty: " + guard.statusText().getString());
                    GuardRetreatGameTests.teleport(helper, guard, FAR);
                    guard.setHealth(6.0F);
                })
                .thenExecuteAfter(2, () -> {
                    helper.assertTrue(GuardRetreatGameTests.says(guard, RETREATING), "6 of 20 retreats: " + guard.statusText().getString());
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }
}
