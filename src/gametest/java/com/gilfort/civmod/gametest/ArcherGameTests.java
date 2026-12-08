package com.gilfort.civmod.gametest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModJobs;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.job.GuardCombat;
import com.gilfort.civmod.job.GuardNumbers;
import com.gilfort.civmod.job.JobBalancing;
import com.gilfort.civmod.job.JobStatus;
import com.gilfort.civmod.job.SettlerSkills;
import com.gilfort.civmod.job.TestGuardSpecialization;
import com.gilfort.civmod.logistics.ReservedFor;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.npc.ThoughtBubble;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;
import com.gilfort.civmod.settlement.StationTypes;
import com.gilfort.civmod.settlement.TestSettlements;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.wolf.Wolf;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Archer and its bow (vault {@code Jobs/Archer.md}, spec #425, ticket #431). The enemies are creepers without
 * AI: they have no armor, so a hit takes off exactly the damage of the shot.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class ArcherGameTests {

    private static final BlockPos POST = ServiceGameTests.JOB_BLOCK;
    /** Where the Archer of a scene stands. */
    private static final BlockPos STAND = new BlockPos(2, 1, 2);
    /** 18 blocks from the Archer: further than a Guard looks, past the end of the floor, where no path leads. */
    private static final BlockPos FAR = new BlockPos(20, 1, 2);
    /** 26 blocks from the Archer: out of its range of 24. */
    private static final BlockPos OUT_OF_RANGE = new BlockPos(28, 1, 2);
    private static final BlockPos NEAR = new BlockPos(11, 1, 2);
    private static final int WALL_X = 6;
    private static final int WALL_HEIGHT = 4;
    private static final int PLAIN_ARROWS = 16;
    /** Long enough for several checks of the fight and more than one shot at level 1. */
    private static final int QUIET_TICKS = 100;

    private ArcherGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "archer_numbers", ArcherGameTests::numbers);
            register(helper, "archer_shoots_arrows", ArcherGameTests::shoots);
            register(helper, "archer_veteran", ArcherGameTests::veteran);
            register(helper, "archer_arrows_pass_friends", test -> passesFriends(test, Items.ARROW));
            register(helper, "archer_spectral_arrows_pass_friends", test -> passesFriends(test, Items.SPECTRAL_ARROW));
            register(helper, "archer_without_arrows_holds_fire", ArcherGameTests::runsOut);
            register(helper, "archer_lets_go_of_a_hidden_enemy", ArcherGameTests::hiddenEnemy);
            register(helper, "archer_orders_a_bow", ArcherGameTests::ordersABow);
            register(helper, "archer_fetches_a_bow", ArcherGameTests::fetchesABow);
            register(helper, "archer_tools_need", ArcherGameTests::toolsNeed);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    // ---------------------------------------------------------------- setup

    /** A Guard Post with the Archer unlocked and a settler holding that Job, with an empty belt. */
    static ServiceGameTests.Scene scene(GameTestHelper helper) {
        ServiceGameTests.Scene guard = ServiceGameTests.scene(helper, CivMod.id("guard_post"), CivMod.id("guard"));
        ServerLevel level = helper.getLevel();
        BlockPos post = helper.absolutePos(POST);
        helper.assertTrue(StationTypes.put(level, post, 0, new ItemStack(Items.BOW)) == StationTypes.PutResult.UNLOCKED, "Archer unlocked");
        helper.assertTrue(SettlementWorld.switchJob(level, post, guard.performer(), archer()), "The settler is an Archer");
        return new ServiceGameTests.Scene(guard.settlement(), guard.performer(), archer(), guard.forced());
    }

    static Job archer() {
        return CivModJobs.ARCHER.get();
    }

    /** {@link #scene} with a bow on the belt and arrows in the offhand slot, decided once so the Archer is on duty. */
    static ServiceGameTests.Scene armed(GameTestHelper helper, ItemStack bow, ItemStack arrows) {
        ServiceGameTests.Scene scene = scene(helper);
        Settler settler = scene.performer();
        settler.getInventory().setItem(Settler.BELT_START, bow);
        settler.getInventory().setItem(Settler.OFFHAND, arrows);
        settler.getWork().decideNow(helper.getLevel());
        return scene;
    }

    static Creeper creeper(GameTestHelper helper, BlockPos at) {
        return GuardCombatGameTests.spawn(helper, EntityTypes.CREEPER, at);
    }

    private static ItemStack enchanted(GameTestHelper helper, Item item) {
        ItemStack stack = new ItemStack(item);
        stack.enchant(helper.getLevel().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.UNBREAKING), 3);
        return stack;
    }

    static void skill(GameTestHelper helper, Settler settler, int level) {
        StationTypeGameTests.setLevel(helper, POST, 5);
        settler.getSkills().set(archer(), new SettlerSkills.Skill(level, 0));
    }

    static JobStatus status(GameTestHelper helper, Settler settler) {
        return settler.getWork().status(helper.absolutePos(POST));
    }

    static int arrows(Settler settler) {
        return settler.getInventory().getItem(Settler.OFFHAND).getCount();
    }

    private static List<AbstractArrow> arrowsInTheAir(GameTestHelper helper, Settler settler) {
        return helper.getLevel().getEntitiesOfClass(AbstractArrow.class, new AABB(settler.blockPosition()).inflate(40.0));
    }

    /** One hit as the target felt it. */
    record Hit(long tick, float damage) {
    }

    /** Records every loss of health of a creeper with its tick. */
    static final class Hits {
        final List<Hit> hits = new ArrayList<>();
        private float health;

        Hits(Creeper creeper) {
            this.health = creeper.getHealth();
        }

        void look(GameTestHelper helper, Creeper creeper) {
            if (creeper.getHealth() < health) {
                hits.add(new Hit(helper.getTick(), health - creeper.getHealth()));
                health = creeper.getHealth();
            }
        }

        long between() {
            return hits.get(1).tick() - hits.get(0).tick();
        }
    }

    // ---------------------------------------------------------------- tests

    /** The time between two shots, and the range that comes from the Archer's job file. */
    private static void numbers(GameTestHelper helper) {
        int[] levels = {0, 1, 25, 50, 100};
        int[] bowTicks = {40, 40, 32, 27, 20};
        for (int i = 0; i < levels.length; i++) {
            int ticks = GuardCombat.shotInterval(40, levels[i]);
            helper.assertTrue(ticks == bowTicks[i], "Level " + levels[i] + " shoots every " + bowTicks[i] + " ticks: " + ticks);
        }
        helper.assertTrue(JobBalancing.of(archer()).guard().flatMap(GuardNumbers::rangeBlocks).orElse(0.0) == 24.0,
                "archer.json names the range");
        helper.assertTrue(TestGuardSpecialization.sightBlocks(archer()) == 24.0, "24 blocks: " + TestGuardSpecialization.sightBlocks(archer()));
        Map<Job, JobBalancing> before = new HashMap<>();
        ModJobs.REGISTRY.stream().forEach(job -> before.put(job, JobBalancing.of(job)));
        try {
            Map<Job, JobBalancing> loaded = new HashMap<>(before);
            loaded.put(archer(), JobBalancing.merge(List.<JsonElement>of(JsonParser.parseString("{\"guard\": {\"range_blocks\": 10}}"))));
            JobBalancing.install(loaded);
            helper.assertTrue(TestGuardSpecialization.sightBlocks(archer()) == 10.0, "The job file sets the range");
        } finally {
            JobBalancing.install(before);
        }
        helper.assertTrue(GuardNumbers.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString("{\"range_blocks\": 500}")).result().isEmpty(),
                "A range of 500 blocks is refused");
        helper.succeed();
    }

    /**
     * At level 1 it shoots a creeper 18 blocks away without walking there: 6 damage every 2 seconds, one arrow and one point of
     * bow wear a shot, the bow drawn before each. No arrow can be picked up. A creeper 26 blocks away is out of its range.
     */
    private static void shoots(GameTestHelper helper) {
        List<long[]> beyond = LumberjackGameTests.forceChunks(helper, new BlockPos(32, 1, 8));
        ServiceGameTests.Scene scene = armed(helper, new ItemStack(Items.BOW), new ItemStack(Items.ARROW, PLAIN_ARROWS));
        Settler settler = scene.performer();
        Creeper target = creeper(helper, FAR);
        Creeper tooFar = creeper(helper, OUT_OF_RANGE);
        Hits hits = new Hits(target);
        List<AbstractArrow.Pickup> pickups = new ArrayList<>();
        boolean[] drawn = {false};
        helper.onEachTick(() -> {
            hits.look(helper, target);
            arrowsInTheAir(helper, settler).forEach(arrow -> pickups.add(arrow.pickup));
            drawn[0] |= settler.isUsingItem() && settler.getUsedItemHand() == InteractionHand.MAIN_HAND
                    && settler.getUseItem().is(Items.BOW);
        });

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertFalse(target.isAlive(), "The creeper dies: " + hits.hits))
                .thenExecuteAfter(QUIET_TICKS, () -> {
                    helper.assertTrue(hits.hits.getFirst().damage() == 6.0F, "A shot does 6: " + hits.hits);
                    helper.assertTrue(hits.between() >= 39 && hits.between() <= 41, "Every 2 seconds: " + hits.hits);
                    helper.assertTrue(arrows(settler) == PLAIN_ARROWS - 4, "Four shots, four arrows: " + arrows(settler));
                    int wear = settler.getInventory().getItem(Settler.BELT_START).getDamageValue();
                    helper.assertTrue(wear == 4, "One point of wear a shot: " + wear);
                    helper.assertTrue(drawn[0], "The bow was drawn");
                    helper.assertFalse(settler.isUsingItem(), "And is lowered after the fight");
                    helper.assertTrue(!pickups.isEmpty() && pickups.stream().allMatch(AbstractArrow.Pickup.DISALLOWED::equals),
                            "No arrow can be picked up: " + pickups);
                    helper.assertTrue(tooFar.getHealth() == tooFar.getMaxHealth(), "26 blocks is out of range");
                    helper.assertTrue(ServiceGameTests.horizontalDistance(helper, settler, POST) <= 4.0,
                            "It did not walk up to the creeper: " + helper.relativePos(settler.blockPosition()));
                    beyond.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /** At level 100 a shot does 10 and comes every second, also at the far end of the range. */
    private static void veteran(GameTestHelper helper) {
        List<long[]> beyond = LumberjackGameTests.forceChunks(helper, new BlockPos(32, 1, 8));
        ServiceGameTests.Scene scene = scene(helper);
        Settler settler = scene.performer();
        skill(helper, settler, 100);
        settler.getInventory().setItem(Settler.BELT_START, enchanted(helper, Items.BOW));
        settler.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.ARROW, PLAIN_ARROWS));
        settler.getWork().decideNow(helper.getLevel());
        // 23 blocks: the arrow has lost the most speed to the air here.
        Creeper target = creeper(helper, new BlockPos(25, 1, 2));
        Hits hits = new Hits(target);
        helper.onEachTick(() -> hits.look(helper, target));

        helper.succeedWhen(() -> {
            helper.assertFalse(target.isAlive(), "The creeper dies: " + hits.hits);
            helper.assertTrue(hits.hits.size() == 2 && hits.hits.getFirst().damage() == 10.0F, "Two shots of 10: " + hits.hits);
            helper.assertTrue(hits.between() >= 19 && hits.between() <= 21, "One a second: " + hits.hits);
            beyond.forEach(chunk -> helper.getLevel().setChunkForced((int) chunk[0], (int) chunk[1], false));
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    /**
     * A settler, a tamed wolf and a player stand in the line of fire: the arrows fly through all three and hit the creeper behind
     * them, a spectral arrow with its glow.
     */
    private static void passesFriends(GameTestHelper helper, Item arrow) {
        ServiceGameTests.Scene scene = armed(helper, new ItemStack(Items.BOW), new ItemStack(arrow, PLAIN_ARROWS));
        ServerLevel level = helper.getLevel();
        Settler settler = scene.performer();
        GuardRetreatGameTests.teleport(helper, settler, STAND);
        Settler friend = ServiceGameTests.settler(helper, scene.settlement(), spot(helper, new BlockPos(5, 1, 2)), "Friend", true);
        friend.setNoAi(true);
        // A wolf is low: one block up it stands in the line of fire.
        Wolf wolf = GuardCombatGameTests.spawn(helper, EntityTypes.WOLF, new BlockPos(7, 2, 2));
        ServerPlayer player = TestPlayers.add(helper, spot(helper, new BlockPos(9, 1, 2)));
        wolf.tame(player);
        Creeper target = creeper(helper, NEAR);
        Vec3 aimedFrom = settler.getEyePosition();
        for (var between : List.of(friend, wolf, player)) {
            helper.assertTrue(between.getBoundingBox().inflate(0.3).clip(aimedFrom, target.getEyePosition()).isPresent(),
                    "In the line of fire: " + between);
        }
        Hits hits = new Hits(target);
        boolean[] glowed = {false};
        helper.onEachTick(() -> {
            hits.look(helper, target);
            glowed[0] |= target.hasEffect(MobEffects.GLOWING);
        });

        helper.succeedWhen(() -> {
            helper.assertTrue(hits.hits.size() >= 2, "The arrows reach the creeper: " + hits.hits);
            helper.assertTrue(friend.getHealth() == friend.getMaxHealth(), "The settler is unhurt: " + friend.getHealth());
            helper.assertTrue(wolf.getHealth() == wolf.getMaxHealth(), "The wolf is unhurt: " + wolf.getHealth());
            helper.assertTrue(player.getHealth() == player.getMaxHealth(), "The player is unhurt: " + player.getHealth());
            helper.assertTrue(friend.getArrowCount() == 0 && wolf.getArrowCount() == 0 && player.getArrowCount() == 0, "No arrow sticks in them");
            helper.assertTrue(glowed[0] == arrow.equals(Items.SPECTRAL_ARROW), "The glow of a spectral arrow only: " + glowed[0]);
            TestPlayers.remove(player);
            wolf.discard();
            target.discard();
            ServiceGameTests.cleanUp(level, scene, friend);
        });
    }

    private static Vec3 spot(GameTestHelper helper, BlockPos relative) {
        return Vec3.atBottomCenterOf(helper.absolutePos(relative));
    }

    /** With one arrow it shoots once and then leaves the creeper be. The bow is there, so it is not missing a tool. */
    private static void runsOut(GameTestHelper helper) {
        ServiceGameTests.Scene scene = armed(helper, new ItemStack(Items.BOW), new ItemStack(Items.ARROW));
        Settler settler = scene.performer();
        Creeper target = creeper(helper, NEAR);

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(target.getHealth() == 14.0F, "One shot: " + target.getHealth()))
                .thenExecuteAfter(QUIET_TICKS, () -> {
                    helper.assertTrue(target.getHealth() == 14.0F, "No second shot: " + target.getHealth());
                    helper.assertTrue(status(helper, settler) == JobStatus.GUARDING, "Back on guard: " + status(helper, settler));
                    helper.assertFalse(settler.isUsingItem(), "The bow is not drawn");
                    target.discard();
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    /**
     * A wall goes up between the Archer and the creeper: it lets the creeper go without walking after it, and takes it again when
     * the wall is gone.
     */
    private static void hiddenEnemy(GameTestHelper helper) {
        ServiceGameTests.Scene scene = armed(helper, new ItemStack(Items.BOW), new ItemStack(Items.ARROW, PLAIN_ARROWS));
        Settler settler = scene.performer();
        Creeper target = creeper(helper, NEAR);
        int[] left = new int[1];

        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(status(helper, settler) == JobStatus.FIGHTING, "It takes the creeper"))
                .thenExecute(() -> wall(helper, Blocks.STONE))
                .thenExecuteAfter(QUIET_TICKS, () -> {
                    helper.assertTrue(status(helper, settler) == JobStatus.GUARDING, "It lets go: " + status(helper, settler));
                    left[0] = arrows(settler);
                })
                .thenExecuteAfter(QUIET_TICKS, () -> {
                    helper.assertTrue(arrows(settler) == left[0], "No arrow into the wall: " + arrows(settler));
                    helper.assertTrue(settler.blockPosition().getX() < helper.absolutePos(new BlockPos(WALL_X, 1, 2)).getX(),
                            "It did not go around the wall: " + helper.relativePos(settler.blockPosition()));
                    wall(helper, Blocks.AIR);
                })
                .thenWaitUntil(() -> helper.assertTrue(arrows(settler) < left[0], "It shoots again"))
                .thenExecute(() -> {
                    target.discard();
                    ServiceGameTests.cleanUp(helper.getLevel(), scene);
                })
                .thenSucceed();
    }

    private static void wall(GameTestHelper helper, Block block) {
        for (int y = 1; y <= WALL_HEIGHT; y++) {
            for (int z = 0; z <= ServiceGameTests.FLOOR_LAST_Z; z++) {
                helper.setBlock(new BlockPos(WALL_X, y, z), block);
            }
        }
    }

    /** A sword is no weapon of an Archer: the bubble shows a bow and one is asked for at the Home Clerk. */
    private static void ordersABow(GameTestHelper helper) {
        BlockPos clerk = ToolSupplyGameTests.clerkWith(helper, List.of());
        ServerLevel level = helper.getLevel();
        Settlement settlement = ToolSupplyGameTests.settlement(helper, clerk);
        BlockPos relative = new BlockPos(1, 1, 13);
        TestSettlements.setBlock(helper, relative, ModBlocks.GUARD_POST.get());
        BlockPos post = helper.absolutePos(relative);
        helper.assertTrue(StationTypes.put(level, post, 0, new ItemStack(Items.BOW)) == StationTypes.PutResult.UNLOCKED, "Archer unlocked");
        Settler settler = ToolSupplyGameTests.worker(helper, SettlementData.get(level), settlement, post, post.offset(1, 0, 1), "Archer",
                archer());
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.IRON_SWORD));
        // With a full stock of arrows, so that the bow is all it asks for.
        settler.getInventory().setItem(Settler.OFFHAND, new ItemStack(Items.ARROW, 64));
        settler.getWork().restoreToolNeeds(List.of());
        settler.getWork().decideNow(level);

        helper.assertTrue(settler.getWork().status(post) == JobStatus.NO_TOOL, "The status is No tool: " + settler.getWork().status(post));
        helper.assertTrue(settler.getWork().recentThoughts().stream()
                .anyMatch(show -> show.bubble() == ThoughtBubble.NO_TOOL && show.on() && Items.BOW.equals(show.icon())),
                "The tool missing bubble shows a bow: " + settler.getWork().recentThoughts());
        List<Item> asked = settlement.requests().stream()
                .filter(request -> request.reservedFor().filter(ReservedFor.settler(settler.getUUID())::equals).isPresent())
                .map(request -> request.item().item()).toList();
        helper.assertTrue(asked.equals(List.of(Items.BOW)), "One request for a bow: " + asked);
        ToolSupplyGameTests.finish(helper, settler);
    }

    /** It takes the bow from the collect inventory onto its belt and into its hand. */
    private static void fetchesABow(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        Settler settler = scene.performer();
        JobBlockEntity storage = helper.getBlockEntity(POST, JobBlockEntity.class);
        storage.setItem(0, new ItemStack(Items.BOW));
        settler.getWork().decideNow(helper.getLevel());

        helper.succeedWhen(() -> {
            helper.assertTrue(settler.getInventory().getItem(Settler.BELT_START).is(Items.BOW), "The bow is on its belt");
            helper.assertTrue(settler.getMainHandItem().is(Items.BOW), "And in its hand: " + settler.getMainHandItem());
            ServiceGameTests.cleanUp(helper.getLevel(), scene);
        });
    }

    /** Any bow meets the Tools need up to skill 60; from 61 it has to be enchanted. */
    private static void toolsNeed(GameTestHelper helper) {
        ServiceGameTests.Scene scene = scene(helper);
        ServerLevel level = helper.getLevel();
        Settler settler = scene.performer();
        skill(helper, settler, 60);
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.BOW));
        SettlerJob job = settler.getJobs().getFirst();
        settler.getWork().restoreToolNeeds(List.of());
        settler.getWork().checkNeedsNow(level, 100L);
        settler.getWork().checkNeedsNow(level, 101L);
        helper.assertTrue(settler.getWork().toolLevel(job) == 60, "A plain bow at 60: " + settler.getWork().toolLevel(job));

        skill(helper, settler, 61);
        // The first check only starts the grace day of the new need.
        settler.getWork().restoreToolNeeds(List.of());
        settler.getWork().checkNeedsNow(level, 100L);
        settler.getWork().checkNeedsNow(level, 101L);
        helper.assertTrue(settler.getWork().toolLevel(job) == 60, "A plain bow at 61 is not enough: " + settler.getWork().toolLevel(job));
        settler.getInventory().setItem(Settler.BELT_START, enchanted(helper, Items.BOW));
        settler.getWork().checkNeedsNow(level, 101L);
        helper.assertTrue(settler.getWork().toolLevel(job) == 61, "An enchanted one is: " + settler.getWork().toolLevel(job));
        // A crossbow is judged by the same rule.
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.CROSSBOW));
        settler.getWork().restoreToolNeeds(List.of());
        settler.getWork().checkNeedsNow(level, 100L);
        settler.getWork().checkNeedsNow(level, 101L);
        helper.assertTrue(settler.getWork().toolLevel(job) == 60, "A plain crossbow at 61 is not enough: " + settler.getWork().toolLevel(job));
        settler.getInventory().setItem(Settler.BELT_START, enchanted(helper, Items.CROSSBOW));
        settler.getWork().checkNeedsNow(level, 101L);
        helper.assertTrue(settler.getWork().toolLevel(job) == 61, "An enchanted one is: " + settler.getWork().toolLevel(job));
        StationTypeGameTests.setLevel(helper, POST, 1);
        ServiceGameTests.cleanUp(level, scene);
        helper.succeed();
    }
}
