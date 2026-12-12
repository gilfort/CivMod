package com.gilfort.civmod.job;

import java.util.List;
import java.util.OptionalLong;
import java.util.function.Consumer;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.item.XpItemRules;
import com.gilfort.civmod.item.XpItems;
import com.gilfort.civmod.api.XpGain;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.TestSettlements;
import com.google.gson.JsonParser;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the hand-in of settler XP as items (vault {@code Systems/Settler XP.md}): the item goes into the buffer of
 * the job that earned the XP and travels to the drop-off with the other results, in catch-up it goes into the drop-off
 * directly, Mending takes its share first, and the remainder below one item stays in the counter. The tests that change the
 * rules put the shipped ones back before they end; a test function runs without interruption, so no other test sees them.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class XpHandInGameTests {

    private static final int NUGGET_POINTS = 20;

    private XpHandInGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> {
            register(helper, "xp_hand_in_whole_items_into_buffer", XpHandInGameTests::wholeItemsIntoBuffer);
            register(helper, "xp_hand_in_mending_first", XpHandInGameTests::mendingFirst);
            register(helper, "xp_hand_in_named_item_and_fallback", XpHandInGameTests::namedItemAndFallback);
            register(helper, "xp_hand_in_catch_up_into_store", XpHandInGameTests::catchUpIntoStore);
            register(helper, "xp_hand_in_travels_with_results", XpHandInGameTests::travelsWithResults);
            register(helper, "xp_hand_in_mission_xp", XpHandInGameTests::missionXp);
        });
    }

    private static void register(RegisterEvent.RegisterHelper<Consumer<GameTestHelper>> helper, String name, Consumer<GameTestHelper> test) {
        helper.register(ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id(name)), test);
    }

    private static Settler settler(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.EVENT);
        BlockPos pos = helper.absolutePos(new BlockPos(2, 1, 2));
        settler.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.0F, 0.0F);
        settler.setNoAi(true);
        level.addFreshEntity(settler);
        return settler;
    }

    /** A Miner at a registered JobBlock that has no block in the world; enough to fill a buffer. */
    private static SettlerJob registeredMiner(GameTestHelper helper, Settler settler) {
        ServerLevel level = helper.getLevel();
        BlockPos jobBlock = helper.absolutePos(new BlockPos(1, 1, 1));
        TestSettlements.place(helper, jobBlock, ModJobs.MINER.get(), 1);
        SettlementData data = SettlementData.get(level);
        settler.joinSettlement(data, data.settlementAt(jobBlock).orElseThrow());
        SettlerJob job = new SettlerJob(ModJobs.MINER.get(), jobBlock);
        settler.addJob(job);
        return job;
    }

    /** A Miner at a real JobBlock, whose own storage is its drop-off. */
    private static SettlerJob minerAtBlock(GameTestHelper helper, Settler settler) {
        ServerLevel level = helper.getLevel();
        TestSettlements.setBlock(helper, new BlockPos(1, 1, 1), ModBlocks.MINER_BLOCK.get());
        BlockPos jobBlock = helper.absolutePos(new BlockPos(1, 1, 1));
        SettlementData data = SettlementData.get(level);
        settler.joinSettlement(data, data.settlementAt(jobBlock).orElseThrow());
        SettlerJob job = new SettlerJob(ModJobs.MINER.get(), jobBlock);
        settler.addJob(job);
        return job;
    }

    private static int count(Container container, Item item) {
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (container.getItem(i).is(item)) {
                total += container.getItem(i).getCount();
            }
        }
        return total;
    }

    private static int buffered(Settler settler, SettlerJob job, Item item) {
        return settler.getWork().buffer(job.jobBlock()).count(item);
    }

    /** The XP that makes whole items goes into the buffer of the job; the remainder stays in the counter. */
    private static void wholeItemsIntoBuffer(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = settler(helper);
        SettlerJob job = registeredMiner(helper, settler);
        Item nugget = ModItems.EXPERIENCE_NUGGET.get();

        settler.getWork().earnXp(level, job, 19, ItemStack.EMPTY, OptionalLong.empty());
        helper.assertTrue(buffered(settler, job, nugget) == 0 && settler.getXp().points() == 19, "Below one item nothing is handed in: " + settler.getXp().points());
        settler.getWork().earnXp(level, job, 1, ItemStack.EMPTY, OptionalLong.empty());
        helper.assertTrue(buffered(settler, job, nugget) == 1 && settler.getXp().points() == 0, "The 20th point makes one item");
        settler.getWork().earnXp(level, job, 5 * NUGGET_POINTS + 7, ItemStack.EMPTY, OptionalLong.empty());
        helper.assertTrue(buffered(settler, job, nugget) == 6 && settler.getXp().points() == 7, "Several items at once, 7 left: " + settler.getXp().points());
        // 100 items fill more than one stack; the buffer splits them.
        settler.getWork().earnXp(level, job, 100 * NUGGET_POINTS, ItemStack.EMPTY, OptionalLong.empty());
        helper.assertTrue(buffered(settler, job, nugget) == 106 && settler.getXp().points() == 7, "A big gain: " + buffered(settler, job, nugget));
        settler.discard();
        helper.succeed();
    }

    /** Mending takes what it needs first; only the rest reaches the counter and the items. */
    private static void mendingFirst(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = settler(helper);
        SettlerJob job = registeredMiner(helper, settler);
        ItemStack pickaxe = new ItemStack(Items.IRON_PICKAXE);
        pickaxe.setDamageValue(10);
        pickaxe.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MENDING), 1);
        settler.getInventory().setItem(Settler.BELT_START, pickaxe);

        settler.getWork().earnXp(level, job, 30, pickaxe, OptionalLong.empty());
        helper.assertTrue(pickaxe.getDamageValue() == 0, "5 points repair 10 durability: " + pickaxe.getDamageValue());
        helper.assertTrue(buffered(settler, job, ModItems.EXPERIENCE_NUGGET.get()) == 1 && settler.getXp().points() == 5,
                "25 are left: one item, 5 in the counter: " + settler.getXp().points());
        settler.getWork().earnXp(level, job, 20, pickaxe, OptionalLong.empty());
        helper.assertTrue(buffered(settler, job, ModItems.EXPERIENCE_NUGGET.get()) == 2 && settler.getXp().points() == 5, "A repaired tool takes nothing");
        settler.discard();
        helper.succeed();
    }

    /** The item named by {@code xp_item} is handed in; a missing one falls back to the Experience Nugget; no points hand in nothing. */
    private static void namedItemAndFallback(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = settler(helper);
        SettlerJob job = registeredMiner(helper, settler);
        try {
            XpItems.use(XpItemRules.merge(List.of(JsonParser.parseString(
                    "{\"xp_item\": \"minecraft:gold_nugget\", \"points\": {\"minecraft:gold_nugget\": 7}}"))));
            settler.getWork().earnXp(level, job, 15, ItemStack.EMPTY, OptionalLong.empty());
            helper.assertTrue(buffered(settler, job, Items.GOLD_NUGGET) == 2 && settler.getXp().points() == 1, "The named item, 7 points each: " + settler.getWork().buffer(job.jobBlock()).stacks());

            settler.getXp().restore(0);
            XpItems.use(XpItemRules.merge(List.of(JsonParser.parseString("{\"xp_item\": \"create:experience_nugget\"}"))));
            settler.getWork().earnXp(level, job, 2 * NUGGET_POINTS - 1, ItemStack.EMPTY, OptionalLong.empty());
            helper.assertTrue(buffered(settler, job, ModItems.EXPERIENCE_NUGGET.get()) == 1 && settler.getXp().points() == NUGGET_POINTS - 1,
                    "A missing item: the own item, 20 points each. Counter " + settler.getXp().points());

            XpItems.use(XpItemRules.merge(List.of(JsonParser.parseString("{\"points\": {\"civmod:experience_nugget\": 0}}"))));
            settler.getWork().earnXp(level, job, 500, ItemStack.EMPTY, OptionalLong.empty());
            helper.assertTrue(buffered(settler, job, ModItems.EXPERIENCE_NUGGET.get()) == 1 && settler.getXp().points() == NUGGET_POINTS - 1 + 500,
                    "An own item worth 0 points: nothing is handed in, the counter keeps the points");
        } finally {
            XpItems.use(XpItemRules.FALLBACK);
        }
        settler.discard();
        helper.succeed();
    }

    /** In catch-up the item goes straight into the drop-off, not into the buffer. */
    private static void catchUpIntoStore(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = settler(helper);
        SettlerJob job = minerAtBlock(helper, settler);
        Container store = (Container) level.getBlockEntity(job.jobBlock());
        settler.getWork().startCatchUp();

        settler.getWork().earnXp(level, job, 45, ItemStack.EMPTY, OptionalLong.of(8000L));
        helper.assertTrue(count(store, ModItems.EXPERIENCE_NUGGET.get()) == 2, "Two items in the store: " + count(store, ModItems.EXPERIENCE_NUGGET.get()));
        helper.assertTrue(settler.getWork().buffer(job.jobBlock()).isEmpty(), "The buffer stays empty");
        helper.assertTrue(settler.getXp().points() == 5, "5 left: " + settler.getXp().points());
        settler.discard();
        helper.succeed();
    }

    /** What the buffer holds goes to the drop-off in one go with the other results: an XP item is not kept back. */
    private static void travelsWithResults(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = settler(helper);
        SettlerJob job = minerAtBlock(helper, settler);
        Container store = (Container) level.getBlockEntity(job.jobBlock());
        settler.getWork().workplace(job.jobBlock()).buffer().add(new ItemStack(Items.COAL, 10));
        settler.getWork().earnXp(level, job, 3 * NUGGET_POINTS, ItemStack.EMPTY, OptionalLong.empty());
        helper.assertTrue(settler.getWork().delivery().deliverable(job), "The buffer is due for delivery");

        settler.getWork().delivery().arrive(level, job);
        helper.assertTrue(count(store, ModItems.EXPERIENCE_NUGGET.get()) == 3 && count(store, Items.COAL) == 10,
                "Items and results arrive together: " + count(store, ModItems.EXPERIENCE_NUGGET.get()) + ", " + count(store, Items.COAL));
        helper.assertTrue(settler.getWork().buffer(job.jobBlock()).isEmpty(), "Nothing is left in the buffer");
        settler.discard();
        helper.succeed();
    }

    /** A mission's XP repairs nothing, but it fills the counter and makes items like all XP. */
    private static void missionXp(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        Settler settler = settler(helper);
        SettlerJob job = registeredMiner(helper, settler);
        ItemStack pickaxe = new ItemStack(Items.IRON_PICKAXE);
        pickaxe.setDamageValue(10);
        pickaxe.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.MENDING), 1);
        settler.getInventory().setItem(Settler.BELT_START, pickaxe);

        settler.getWork().storeXp(level, job, XpGain.of(25), OptionalLong.empty());
        helper.assertTrue(pickaxe.getDamageValue() == 10, "No Mending on a mission");
        helper.assertTrue(buffered(settler, job, ModItems.EXPERIENCE_NUGGET.get()) == 1 && settler.getXp().points() == 5, "One item, 5 left: " + settler.getXp().points());
        settler.discard();
        helper.succeed();
    }
}
