package com.gilfort.civmod.registry;

import java.util.function.Supplier;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.api.CivModApi;
import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.block.BlackboardBlock;
import com.gilfort.civmod.block.CenterBlock;
import com.gilfort.civmod.block.GravestoneBlock;
import com.gilfort.civmod.block.JobBlock;
import com.gilfort.civmod.block.ScarecrowBlock;
import com.gilfort.civmod.block.SettlementLanternBlock;
import com.gilfort.civmod.npc.Races;

import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Registry holder for all blocks added by CivMod.
 * <p>
 * Every block needs a matching block item in {@link ModItems}, a blockstate, a model and a
 * {@code block.civmod.<name>} entry in {@code en_us.json}. JobBlocks come from the addon API's JobBlock factory
 * ({@link CivModApi#jobBlock}), like an addon's.
 */
public final class ModBlocks {

    /** How long a Gravestone takes to break, like stone. */
    private static final float GRAVESTONE_HARDNESS = 2.0F;
    /** The blast resistance of a Gravestone: that of bedrock, so no explosion removes one. */
    private static final float GRAVESTONE_BLAST_RESISTANCE = 3_600_000.0F;

    /** Deferred register for blocks in the {@code civmod} namespace. */
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(CivMod.MOD_ID);

    /** JobBlock offering the Lumberjack job. */
    public static final DeferredBlock<JobBlock> LUMBERJACK_BLOCK = jobBlock("lumberjack_block", ModJobs.LUMBERJACK);
    /** JobBlock offering the Miner job. */
    public static final DeferredBlock<JobBlock> MINER_BLOCK = jobBlock("miner_block", ModJobs.MINER);
    /** JobBlock offering the Fisherman job. */
    public static final DeferredBlock<JobBlock> FISHERMAN_BLOCK = jobBlock("fisherman_block", ModJobs.FISHERMAN);
    /** JobBlock offering the Gatherer job and its farming Specializations. */
    public static final DeferredBlock<JobBlock> GATHERER_BLOCK = jobBlock("gatherer_block", ModJobs.GATHERER);

    /** The Mission Board: JobBlock of all Mission Jobs, offering the Adventurer and holding several settlers. */
    public static final DeferredBlock<JobBlock> MISSION_BOARD = jobBlock("mission_board", ModJobs.ADVENTURER);

    /** JobBlock offering the Clerk: the settlement's store. */
    public static final DeferredBlock<JobBlock> CLERK_BLOCK = jobBlock("clerk_block", ModJobs.CLERK);

    /** JobBlock offering the Tavern Host: the Pantry, the settlement's food point. */
    public static final DeferredBlock<JobBlock> PANTRY_BLOCK = jobBlock("pantry_block", ModJobs.TAVERN_HOST);

    /** JobBlock offering the Bard: the Stage the Bard plays on. */
    public static final DeferredBlock<JobBlock> STAGE_BLOCK = jobBlock("stage_block", ModJobs.BARD);

    /** JobBlock offering the Guard: the Guard Post, the settlement's watch. */
    public static final DeferredBlock<JobBlock> GUARD_POST = jobBlock("guard_post", ModJobs.GUARD);

    /** JobBlock offering the Doctor: the Infirmary, the settlement's sickbay. */
    public static final DeferredBlock<JobBlock> INFIRMARY = jobBlock("infirmary", ModJobs.DOCTOR);

    /** JobBlock offering the Undertaker: the Mortuary, where the settlement's dead are brought. */
    public static final DeferredBlock<JobBlock> MORTUARY = jobBlock("mortuary", ModJobs.UNDERTAKER);

    /** JobBlock offering the Craftsperson: the pattern library of the first Producing Job. */
    public static final DeferredBlock<JobBlock> CRAFTSPERSON_BLOCK = jobBlock("craftsperson_block", ModJobs.CRAFTSPERSON);

    /** JobBlock offering the Smelter: smelts at furnaces around it. */
    public static final DeferredBlock<JobBlock> SMELTER_BLOCK = jobBlock("smelter_block", ModJobs.SMELTER);

    /** JobBlock offering the Teacher: the desk the children sit near in class. */
    public static final DeferredBlock<JobBlock> TEACHERS_DESK = jobBlock("teachers_desk", ModJobs.TEACHER);

    /** JobBlock offering the Researcher: the desk it studies at. */
    public static final DeferredBlock<JobBlock> RESEARCHER_BLOCK = jobBlock("researcher_block", ModJobs.RESEARCHER);

    /** The Blackboard: decoration that hangs on a wall, no JobBlock. */
    public static final DeferredBlock<BlackboardBlock> BLACKBOARD = BLOCKS.registerBlock("blackboard", BlackboardBlock::new,
            properties -> properties.mapColor(MapColor.WOOD).strength(1.0F).sound(SoundType.WOOD).noCollision().noOcclusion().ignitedByLava());

    /** The Scarecrow: the Veggy Farmer's work place, two blocks high, may stand on farmland. */
    public static final DeferredBlock<ScarecrowBlock> SCARECROW = BLOCKS.registerBlock("scarecrow", ScarecrowBlock::new,
            properties -> properties.mapColor(MapColor.COLOR_YELLOW).strength(1.0F).sound(SoundType.WOOD).noOcclusion().forceSolidOff()
                    .ignitedByLava());

    /**
     * The Gravestone: a crafted block that an Undertaker puts on a grave spot and that holds the dead settler. Every Gravestone resists
     * explosions and no piston moves it; a player can still break one with any tool.
     */
    public static final DeferredBlock<GravestoneBlock> GRAVESTONE = BLOCKS.registerBlock("gravestone", GravestoneBlock::new,
            properties -> properties.mapColor(MapColor.STONE).instrument(NoteBlockInstrument.BASEDRUM).sound(SoundType.STONE)
                    .strength(GRAVESTONE_HARDNESS, GRAVESTONE_BLAST_RESISTANCE).pushReaction(PushReaction.IMMOVEABLE).noOcclusion());

    /**
     * The Center Block of the humans: founds a settlement. One block per race is planned (vault
     * {@code Systems/Settlement.md}).
     */
    public static final DeferredBlock<JobBlock> HUMAN_CENTER_BLOCK = BLOCKS.registerBlock("human_center_block",
            properties -> new CenterBlock(ModJobs.ADMINISTRATOR, Races.HUMAN, properties), ModBlocks::jobBlockProperties);

    /** The light of a Settlement Lantern, that of a vanilla lantern. */
    private static final int LANTERN_LIGHT = 15;
    /** How long a Settlement Lantern takes to break, like a vanilla lantern. */
    private static final float LANTERN_STRENGTH = 3.5F;

    /** The Settlement Lantern, the first Extension Block: a vanilla lantern that widens the settlement border. */
    public static final DeferredBlock<SettlementLanternBlock> SETTLEMENT_LANTERN = BLOCKS.registerBlock("settlement_lantern",
            SettlementLanternBlock::new,
            properties -> properties.mapColor(MapColor.METAL).forceSolidOn().strength(LANTERN_STRENGTH).sound(SoundType.LANTERN)
                    .lightLevel(state -> LANTERN_LIGHT).noOcclusion().pushReaction(PushReaction.POPPED));

    private ModBlocks() {
    }

    private static DeferredBlock<JobBlock> jobBlock(String name, Supplier<Job> jobType) {
        return BLOCKS.registerBlock(name, properties -> (JobBlock) CivModApi.jobBlock(jobType, properties), ModBlocks::jobBlockProperties);
    }

    private static BlockBehaviour.Properties jobBlockProperties(BlockBehaviour.Properties properties) {
        return properties.mapColor(MapColor.WOOD)
                .instrument(NoteBlockInstrument.BASS)
                .strength(2.5F)
                .sound(SoundType.WOOD)
                .ignitedByLava();
    }

    /**
     * Attaches the block register to the mod event bus.
     *
     * @param modEventBus the mod-specific event bus
     */
    public static void register(IEventBus modEventBus) {
        BLOCKS.register(modEventBus);
    }
}
