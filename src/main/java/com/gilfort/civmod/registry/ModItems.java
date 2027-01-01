package com.gilfort.civmod.registry;

import java.util.List;
import java.util.Set;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.block.JobBlock;
import com.gilfort.civmod.block.StarterTools;
import com.gilfort.civmod.item.BookOfKnowledgeItem;
import com.gilfort.civmod.item.DeliverySlipItem;
import com.gilfort.civmod.item.JobBlockUpgradeItem;
import com.gilfort.civmod.item.ScrollOfAssignmentItem;
import com.gilfort.civmod.item.SettlerSpawnEggItem;

import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Consumables;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Registry holder for all items (including block items) added by CivMod.
 * <p>
 * Every item needs a matching {@code item.civmod.<name>} entry in {@code en_us.json}.
 */
public final class ModItems {

    /** Deferred register for items in the {@code civmod} namespace. */
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(CivMod.MOD_ID);

    private static final int BEER_STACK_SIZE = 16;
    private static final int BEER_NUTRITION = 1;
    private static final float BEER_SATURATION = 2.0F;
    /** Nausea of a beer: 3 seconds. */
    private static final int BEER_NAUSEA_TICKS = 60;
    /** Regeneration of a beer: 10 seconds. */
    private static final int BEER_REGENERATION_TICKS = 200;

    /** Item of the {@link ModBlocks#LUMBERJACK_BLOCK}. */
    public static final DeferredItem<BlockItem> LUMBERJACK_BLOCK = jobBlockItem(ModBlocks.LUMBERJACK_BLOCK, Items.STONE_AXE);
    /** Item of the {@link ModBlocks#MINER_BLOCK}. */
    public static final DeferredItem<BlockItem> MINER_BLOCK = jobBlockItem(ModBlocks.MINER_BLOCK, Items.STONE_PICKAXE);
    /** Item of the {@link ModBlocks#FISHERMAN_BLOCK}. */
    public static final DeferredItem<BlockItem> FISHERMAN_BLOCK = jobBlockItem(ModBlocks.FISHERMAN_BLOCK, Items.FISHING_ROD);
    /** Item of the {@link ModBlocks#GUARD_POST}; it comes with a stone sword in its inventory. */
    public static final DeferredItem<BlockItem> GUARD_POST = jobBlockItem(ModBlocks.GUARD_POST, Items.STONE_SWORD);
    /** Item of the {@link ModBlocks#GATHERER_BLOCK}; no starter tool (the Gatherer works bare-handed). */
    public static final DeferredItem<BlockItem> GATHERER_BLOCK = jobBlockItem(ModBlocks.GATHERER_BLOCK);
    /** Item of the {@link ModBlocks#MISSION_BOARD}. */
    public static final DeferredItem<BlockItem> MISSION_BOARD = jobBlockItem(ModBlocks.MISSION_BOARD);
    /** Item of the {@link ModBlocks#CLERK_BLOCK}. */
    public static final DeferredItem<BlockItem> CLERK_BLOCK = jobBlockItem(ModBlocks.CLERK_BLOCK);
    /** Item of the {@link ModBlocks#PANTRY_BLOCK}. */
    public static final DeferredItem<BlockItem> PANTRY_BLOCK = jobBlockItem(ModBlocks.PANTRY_BLOCK);
    /** Item of the {@link ModBlocks#STAGE_BLOCK}. */
    public static final DeferredItem<BlockItem> STAGE_BLOCK = jobBlockItem(ModBlocks.STAGE_BLOCK);
    /** Item of the {@link ModBlocks#INFIRMARY}. */
    public static final DeferredItem<BlockItem> INFIRMARY = jobBlockItem(ModBlocks.INFIRMARY);
    /** Item of the {@link ModBlocks#MORTUARY}. */
    public static final DeferredItem<BlockItem> MORTUARY = jobBlockItem(ModBlocks.MORTUARY);
    /** Item of the {@link ModBlocks#TEACHERS_DESK}. */
    public static final DeferredItem<BlockItem> TEACHERS_DESK = jobBlockItem(ModBlocks.TEACHERS_DESK);

    /** Item of the {@link ModBlocks#RESEARCHER_BLOCK}. */
    public static final DeferredItem<BlockItem> RESEARCHER_BLOCK = jobBlockItem(ModBlocks.RESEARCHER_BLOCK);
    /** Item of the {@link ModBlocks#BLACKBOARD}. */
    public static final DeferredItem<BlockItem> BLACKBOARD = ITEMS.registerSimpleBlockItem(ModBlocks.BLACKBOARD);
    /** Item of the {@link ModBlocks#CRAFTSPERSON_BLOCK}. */
    public static final DeferredItem<BlockItem> CRAFTSPERSON_BLOCK = jobBlockItem(ModBlocks.CRAFTSPERSON_BLOCK);
    /** Item of the {@link ModBlocks#SMELTER_BLOCK}. */
    public static final DeferredItem<BlockItem> SMELTER_BLOCK = jobBlockItem(ModBlocks.SMELTER_BLOCK);
    /** Item of the {@link ModBlocks#HUMAN_CENTER_BLOCK}. */
    public static final DeferredItem<BlockItem> HUMAN_CENTER_BLOCK = jobBlockItem(ModBlocks.HUMAN_CENTER_BLOCK);
    /** Item of the {@link ModBlocks#SCARECROW}. */
    public static final DeferredItem<BlockItem> SCARECROW = ITEMS.registerSimpleBlockItem(ModBlocks.SCARECROW);
    /** Item of the {@link ModBlocks#GRAVESTONE}: it never carries a dead settler. */
    public static final DeferredItem<BlockItem> GRAVESTONE = ITEMS.registerSimpleBlockItem(ModBlocks.GRAVESTONE);

    /** Item of the {@link ModBlocks#SETTLEMENT_LANTERN}. */
    public static final DeferredItem<BlockItem> SETTLEMENT_LANTERN = ITEMS.registerSimpleBlockItem(ModBlocks.SETTLEMENT_LANTERN);

    /** The Scroll of Assignment. */
    public static final DeferredItem<ScrollOfAssignmentItem> SCROLL_OF_ASSIGNMENT = ITEMS.registerItem("scroll_of_assignment",
            ScrollOfAssignmentItem::new, properties -> properties.stacksTo(1));

    /** The Settler spawn egg: a creative-mode tool that spawns one homeless Settler (vault {@code Systems/NPC Population.md}). */
    public static final DeferredItem<SettlerSpawnEggItem> SETTLER_SPAWN_EGG = ITEMS.registerItem("settler_spawn_egg",
            SettlerSpawnEggItem::new, properties -> properties.spawnEgg(ModEntityTypes.SETTLER.get()));

    /** The Delivery Slip: a written order for the Deliverymen of a Warehouse (vault {@code Jobs/Deliveryman.md}). */
    public static final DeferredItem<DeliverySlipItem> DELIVERY_SLIP = ITEMS.registerItem("delivery_slip", DeliverySlipItem::new,
            properties -> properties.stacksTo(1));

    /** The Book of Knowledge: a settler writes its job improvements into it, another reads them (vault {@code Systems/Job Improvements.md}). */
    public static final DeferredItem<BookOfKnowledgeItem> BOOK_OF_KNOWLEDGE = ITEMS.registerItem("book_of_knowledge",
            BookOfKnowledgeItem::new, properties -> properties.stacksTo(1));

    // The Upgrade items follow the scroll, so the creative tab lists them right after it.
    /** JobBlock Upgrade Lv 2 (iron). */
    public static final DeferredItem<JobBlockUpgradeItem> JOB_BLOCK_UPGRADE_2 = jobBlockUpgrade(2);
    /** JobBlock Upgrade Lv 3 (gold). */
    public static final DeferredItem<JobBlockUpgradeItem> JOB_BLOCK_UPGRADE_3 = jobBlockUpgrade(3);
    /** JobBlock Upgrade Lv 4 (diamond). */
    public static final DeferredItem<JobBlockUpgradeItem> JOB_BLOCK_UPGRADE_4 = jobBlockUpgrade(4);
    /** JobBlock Upgrade Lv 5 (netherite). */
    public static final DeferredItem<JobBlockUpgradeItem> JOB_BLOCK_UPGRADE_5 = jobBlockUpgrade(5);
    /** The Ledger: 9 more stock rule slots on a Clerk JobBlock, at most 3 per block (vault {@code Jobs/Clerk.md}). */
    public static final DeferredItem<Item> LEDGER = ITEMS.registerSimpleItem("ledger");
    /** Unlocks the crafting grid of a Clerk's storage terminal ({@link com.gilfort.civmod.block.ClerkUpgrade}). */
    public static final DeferredItem<Item> CRAFTING_UPGRADE = ITEMS.registerSimpleItem("crafting_upgrade");
    /** Unlocks the recipe tab of a Clerk's window ({@link com.gilfort.civmod.block.ClerkUpgrade}). */
    public static final DeferredItem<Item> RECIPE_UPGRADE = ITEMS.registerSimpleItem("recipe_upgrade");
    /** Opens the Nether missions of a Mission Board ({@code data/civmod/civmod/board_upgrade/nether.json}). */
    public static final DeferredItem<Item> NETHER_UPGRADE = ITEMS.registerSimpleItem("nether_upgrade");
    /** Opens the End missions of a Mission Board ({@code data/civmod/civmod/board_upgrade/end.json}). */
    public static final DeferredItem<Item> END_UPGRADE = ITEMS.registerSimpleItem("end_upgrade");
    /** Mixed from vegetables, for the Animal Farmer's animals (vault {@code Jobs/Animal Farmer.md}); no settler eats it. */
    public static final DeferredItem<Item> ANIMAL_FEED = ITEMS.registerSimpleItem("animal_feed");

    /**
     * The Experience Nugget (vault {@code Systems/Settler XP.md}): carries settler XP, in the tag {@code civmod:xp_items}. A right
     * click gives the player its points ({@code XpItemUse}); the points per item come from {@code civmod_xp_items/rules.json}.
     * It has no recipe.
     */
    public static final DeferredItem<Item> EXPERIENCE_NUGGET = ITEMS.registerSimpleItem("experience_nugget");

    /**
     * Beer, the Brewer's product (vault {@code Jobs/Brewer.md}): a drink that gives nausea for 3 seconds and regeneration for 10
     * seconds and leaves a glass bottle. Tagged {@code civmod:settler_inedible}, so settlers never eat it.
     */
    public static final DeferredItem<Item> BEER = ITEMS.registerItem("beer", Item::new, properties -> properties.stacksTo(BEER_STACK_SIZE)
            .food(new FoodProperties(BEER_NUTRITION, BEER_SATURATION, false),
                    Consumables.defaultDrink().onConsume(new ApplyStatusEffectsConsumeEffect(List.of(
                            new MobEffectInstance(MobEffects.NAUSEA, BEER_NAUSEA_TICKS),
                            new MobEffectInstance(MobEffects.REGENERATION, BEER_REGENERATION_TICKS)))).build())
            .usingConvertsTo(Items.GLASS_BOTTLE));

    /** Render-only item for the red X above unconnected JobBlocks; not obtainable. */
    public static final DeferredItem<Item> UNCONNECTED_MARKER = ITEMS.registerSimpleItem("unconnected_marker");
    /** Render-only icon: work POI. */
    public static final DeferredItem<Item> WORK_MARKER = ITEMS.registerSimpleItem("work_marker");
    /** Render-only icon: primary work POI. */
    public static final DeferredItem<Item> PRIMARY_WORK_MARKER = ITEMS.registerSimpleItem("primary_work_marker");
    /** Render-only icon: collect inventory. */
    public static final DeferredItem<Item> COLLECT_MARKER = ITEMS.registerSimpleItem("collect_marker");
    /** Render-only icon: drop-off inventory. */
    public static final DeferredItem<Item> DROP_OFF_MARKER = ITEMS.registerSimpleItem("drop_off_marker");

    /** Render-only icon: bed. */
    public static final DeferredItem<Item> BED_MARKER = ITEMS.registerSimpleItem("bed_marker");
    /** Render-only icon: the red bed of the "going to bed" thought bubble (the vanilla bed model shows its underside there). */
    public static final DeferredItem<Item> BED_ICON = ITEMS.registerSimpleItem("bed_icon");
    /** Render-only icon: the crossed-out bone of the "severely injured" thought bubble. */
    public static final DeferredItem<Item> CROSSED_OUT_BONE = ITEMS.registerSimpleItem("crossed_out_bone");

    /** Render-only icon: Clerk stand spot, numbered by the stack count (1–8). */
    public static final DeferredItem<Item> STAND_SPOT_MARKER = ITEMS.registerSimpleItem("stand_spot_marker");

    /** Display item: the hammer a Craftsperson holds while crafting; only shown in its hand, not obtainable. */
    public static final DeferredItem<Item> HAMMER = ITEMS.registerItem("hammer", Item::new, properties -> properties.stacksTo(1));

    /** Render-only sprite: the thought bubble drawn above a settler. */
    public static final DeferredItem<Item> THOUGHT_BUBBLE = ITEMS.registerSimpleItem("thought_bubble");
    /** Render-only sprite: the speech bubble (with a tail) drawn above a settler that talks. */
    public static final DeferredItem<Item> SPEECH_BUBBLE = ITEMS.registerSimpleItem("speech_bubble");
    /** Render-only sprite: the red "!" of a problem thought bubble. */
    public static final DeferredItem<Item> PROBLEM_MARKER = ITEMS.registerSimpleItem("problem_marker");

    /** Items that are only used for rendering and never shown in the creative tab. */
    public static final Set<DeferredItem<Item>> RENDER_ONLY = Set.of(UNCONNECTED_MARKER, WORK_MARKER, PRIMARY_WORK_MARKER, COLLECT_MARKER,
            DROP_OFF_MARKER, BED_MARKER, BED_ICON, CROSSED_OUT_BONE, STAND_SPOT_MARKER, HAMMER, THOUGHT_BUBBLE, SPEECH_BUBBLE, PROBLEM_MARKER);

    private ModItems() {
    }

    /** The JobBlock Upgrade item that raises a JobBlock to {@code targetLevel}. */
    private static DeferredItem<JobBlockUpgradeItem> jobBlockUpgrade(int targetLevel) {
        return ITEMS.registerItem("job_block_upgrade_" + targetLevel, properties -> new JobBlockUpgradeItem(targetLevel, properties));
    }

    /** The item of a JobBlock without a starter tool (Clerk, Craftsperson, Mission Board), from the JobBlock factory. */
    private static DeferredItem<BlockItem> jobBlockItem(DeferredBlock<JobBlock> block) {
        return ITEMS.registerItem(block.getId().getPath(), properties -> CivModApi.jobBlockItem(block.get(), properties));
    }

    /**
     * The item of a JobBlock whose job needs a tool, from the JobBlock factory: a new item carries the starter tool (vault
     * {@code Systems/JobBlock.md}). Its block loot table drops the JobBlock without the tool (the {@code !civmod:starter_tool}
     * component removal in {@code data/civmod/loot_table/blocks/}), or every break and re-place would add another tool.
     */
    private static DeferredItem<BlockItem> jobBlockItem(DeferredBlock<JobBlock> block, Item starterTool) {
        return ITEMS.registerItem(block.getId().getPath(), properties -> CivModApi.jobBlockItem(block.get(), () -> starterTool, properties));
    }

    /**
     * Attaches the item register to the mod event bus.
     *
     * @param modEventBus the mod-specific event bus
     */
    public static void register(IEventBus modEventBus) {
        ModClothing.registerItems();
        ITEMS.register(modEventBus);
        modEventBus.addListener(StarterTools::addDefaults);
    }
}
