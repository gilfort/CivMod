package com.gilfort.civmod.debug;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.block.JobBlockEntity;
import com.gilfort.civmod.npc.Corpse;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerSkins;
import com.gilfort.civmod.registry.ModBlocks;
import com.gilfort.civmod.registry.ModEntityTypes;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.Settlement;
import com.gilfort.civmod.settlement.SettlementData;
import com.gilfort.civmod.settlement.SettlementWorld;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The Guard benchmark (vault {@code Jobs/Guard.md}, "Benchmark (G5)"; spec #349 and #357): one settlement on a flat stone arena
 * with Guards on their Guard Posts, civilians at their Clerk Blocks and monsters that keep standing around in the arena. It is
 * the step "monsters attack settlers" that the baseline "Guards attack only" is compared with, and separate from
 * {@link Benchmark} (the PoC benchmark), which has no Guards.
 * <p>
 * What runs at the same time: the monsters go for the settlers ({@code MobTargets}), the civilians flee to a Guard Post or
 * Guard ({@code SettlerFlight}), a hit on a civilian sends a help call that pulls the Guards in reach out of their duty
 * ({@code HelpCall}), the Guards fight, retreat below half health to their post, recover there and fight again, and their
 * armor wears with every hit. {@link CivProfiler} measures the work of the Guards ({@link CivProfiler.Section#GUARD}) next to the
 * usual sections.
 * <p>
 * The arena keeps its scale for the whole run: {@link #topUp} replaces every monster a Guard kills, every Guard that dies (at its
 * own Guard Post, with new gear) and every civilian that dies (at its own Clerk Block), and counts them
 * ({@link #monstersSpawned}, {@link #guardsLost}, {@link #civiliansLost}). Dropped items and the corpses of the dead are
 * cleared, so the arena does not fill up with them.
 */
public final class GuardBenchmark {

    /**
     * How big the benchmark is.
     *
     * @param guards    Guards on duty
     * @param civilians civilians (Clerks) that work and flee; they give the help call something to answer
     * @param monsters  monsters in the arena at all times (each kill is replaced)
     */
    public record Scale(int guards, int civilians, int monsters) {

        /** The scale of the baseline: modest, like the PoC benchmark's 30 settlers. */
        public static final Scale BASELINE = new Scale(10, 6, 30);
    }

    /** Guards a level 5 Guard Post takes. */
    private static final int GUARDS_PER_POST = 3;
    private static final int POST_LEVEL = 5;
    /** Distance between two Guard Posts, in blocks. */
    private static final int POST_SPACING = 16;
    /** The edge of the stone arena beyond the outermost posts, in blocks. */
    private static final int MARGIN = 14;
    /** Ground layers below the arena and air above it. */
    private static final int GROUND_DEPTH = 3;
    private static final int AIR_HEIGHT = 8;
    /** Monsters appear at least this far from a settler (blocks) and at most this far: inside the 16 blocks a Guard looks. */
    private static final int MIN_SPAWN_RADIUS = 6;
    private static final int MAX_SPAWN_RADIUS = 14;
    private static final int FLAGS = Block.UPDATE_CLIENTS;
    private static final int BREAD = 16;
    /** Distance between two Clerk Blocks in blocks, and how many stand in a row before the next row starts. */
    private static final int CLERK_SPACING = 2;
    private static final int CLERKS_PER_ROW = 6;
    /** Where the first Clerk Block stands, counted from the corner of the arena. */
    private static final int CLERK_ROW_START = 2;
    private static final int CLERK_ROW_Z = 4;
    /** The armor of a Guard, head to feet (the order of the settler's armor slots). */
    private static final List<Item> GUARD_ARMOR = List.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS);

    private final ServerLevel level;
    private final BlockPos origin;
    private final Scale scale;
    private final AABB arena;
    private final List<Settler> guards = new ArrayList<>();
    /** The Guard Post of each Guard, in the order of {@link #guards}. */
    private final List<BlockPos> guardPosts = new ArrayList<>();
    private final List<Settler> civilians = new ArrayList<>();
    /** The Clerk Block of each civilian, in the order of {@link #civilians}. */
    private final List<BlockPos> clerkBlocks = new ArrayList<>();
    private long monstersSpawned;
    private long guardsLost;
    private long civiliansLost;
    private int named;

    /**
     * @param level  the level
     * @param origin the corner block of the first Guard Post
     * @param scale  how big the benchmark is
     */
    public GuardBenchmark(ServerLevel level, BlockPos origin, Scale scale) {
        this.level = level;
        this.origin = origin;
        this.scale = scale;
        int edge = postsPerSide() * POST_SPACING + 2 * MARGIN;
        this.arena = AABB.of(BoundingBox.fromCorners(origin.offset(-MARGIN, -1, -MARGIN), origin.offset(edge - MARGIN + 1, AIR_HEIGHT, edge - MARGIN + 1)));
    }

    private int postsPerSide() {
        int posts = Math.ceilDiv(scale.guards(), GUARDS_PER_POST);
        return Math.max(1, (int) Math.ceil(Math.sqrt(posts)));
    }

    /**
     * @return the horizontal edge of the arena in blocks, for forcing its chunks
     */
    public int edge() {
        return postsPerSide() * POST_SPACING + 2 * MARGIN;
    }

    /**
     * Builds the arena, the settlement, the Guards, the civilians and the first monsters, and starts the profiler.
     *
     * @return the number of Guards spawned
     */
    public int build() {
        int edge = edge();
        int last = edge - MARGIN;
        for (int x = -MARGIN; x <= last; x++) {
            for (int z = -MARGIN; z <= last; z++) {
                for (int y = -GROUND_DEPTH; y <= AIR_HEIGHT; y++) {
                    level.setBlock(origin.offset(x, y, z), (y < 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState(), FLAGS);
                }
            }
        }
        // The Center Block founds the settlement; it stands next to the first Guard Post, and the posts join one by one.
        BlockPos center = origin.offset(-MARGIN / 2, 0, -MARGIN / 2);
        level.setBlock(center, ModBlocks.HUMAN_CENTER_BLOCK.get().defaultBlockState(), Block.UPDATE_ALL);
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(center).orElseThrow();
        data.settlersArrived(settlement);
        int perSide = postsPerSide();
        int placed = 0;
        for (int post = 0; placed < scale.guards(); post++) {
            BlockPos postPos = origin.offset(post % perSide * POST_SPACING, 0, post / perSide * POST_SPACING);
            level.setBlock(postPos, ModBlocks.GUARD_POST.get().defaultBlockState(), Block.UPDATE_ALL);
            if (level.getBlockEntity(postPos) instanceof JobBlockEntity block) {
                block.setJobLevel(POST_LEVEL);
            }
            SettlementWorld.setLevel(level, postPos, POST_LEVEL);
            for (int slot = 0; slot < GUARDS_PER_POST && placed < scale.guards(); slot++) {
                Settler guard = spawnGuard(data, settlement, postPos);
                if (guard != null) {
                    guards.add(guard);
                    guardPosts.add(postPos);
                }
                placed++;
            }
        }
        for (int clerk = 0; clerk < scale.civilians(); clerk++) {
            BlockPos block = origin.offset(-MARGIN + CLERK_ROW_START + clerk % CLERKS_PER_ROW * CLERK_SPACING, 0,
                    -MARGIN + CLERK_ROW_Z + clerk / CLERKS_PER_ROW * CLERK_SPACING);
            level.setBlock(block, ModBlocks.CLERK_BLOCK.get().defaultBlockState(), Block.UPDATE_ALL);
            Settler civilian = spawnCivilian(data, settlement, block);
            if (civilian != null) {
                civilians.add(civilian);
                clerkBlocks.add(block);
            }
        }
        spawnMonsters();
        CivProfiler.enable();
        return guards.size();
    }

    private @Nullable Settler spawnGuard(SettlementData data, Settlement settlement, BlockPos post) {
        Settler settler = spawnSettler(data, settlement, post, "Bench Guard");
        if (settler == null) {
            return null;
        }
        // A stone sword is the best weapon the need tier of these settlers allows; an iron sword would stay on the belt unused.
        // The iron armor makes a Guard last a few fights. Some still die, and those are replaced.
        settler.getInventory().setItem(Settler.BELT_START, new ItemStack(Items.STONE_SWORD));
        for (int piece = 0; piece < GUARD_ARMOR.size(); piece++) {
            settler.getInventory().setItem(Settler.ARMOR_START + piece, new ItemStack(GUARD_ARMOR.get(piece)));
        }
        SettlementWorld.assign(level, post, settler, ModJobs.GUARD.get());
        return settler;
    }

    private @Nullable Settler spawnCivilian(SettlementData data, Settlement settlement, BlockPos block) {
        Settler settler = spawnSettler(data, settlement, block, "Bench Clerk");
        if (settler != null) {
            SettlementWorld.assign(level, block, settler, ModJobs.CLERK.get());
        }
        return settler;
    }

    /** A settler of the settlement two blocks beside its job block, with bread in the pocket. */
    private @Nullable Settler spawnSettler(SettlementData data, Settlement settlement, BlockPos jobBlock, String name) {
        Settler settler = ModEntityTypes.SETTLER.get().create(level, EntitySpawnReason.COMMAND);
        if (settler == null) {
            return null;
        }
        Vec3 spawn = Vec3.atBottomCenterOf(jobBlock.offset(0, 0, 2));
        settler.snapTo(spawn.x, spawn.y, spawn.z, level.getRandom().nextFloat() * 360.0F, 0.0F);
        settler.setSkin(level.getRandom().nextInt(SettlerSkins.COUNT));
        settler.setCustomName(Component.literal(name + " " + ++named));
        level.addFreshEntity(settler);
        settler.joinSettlement(data, settlement);
        settler.getInventory().setItem(Settler.POCKETS_START, new ItemStack(Items.BREAD, BREAD));
        return settler;
    }

    /**
     * Brings the arena back to its scale: replaces the Guards and civilians that died and the monsters that were killed, and
     * clears what the dead left. Call it about once a second.
     */
    public void topUp() {
        replaceFallen();
        spawnMonsters();
    }

    /** A settler that died has left the settlement and freed its job block; a new one takes its place there. */
    private void replaceFallen() {
        SettlementData data = SettlementData.get(level);
        Settlement settlement = data.settlementAt(origin).orElseThrow();
        for (int i = 0; i < guards.size(); i++) {
            if (!guards.get(i).isAlive()) {
                Settler guard = spawnGuard(data, settlement, guardPosts.get(i));
                if (guard != null) {
                    guards.set(i, guard);
                    guardsLost++;
                }
            }
        }
        for (int i = 0; i < civilians.size(); i++) {
            if (!civilians.get(i).isAlive()) {
                Settler civilian = spawnCivilian(data, settlement, clerkBlocks.get(i));
                if (civilian != null) {
                    civilians.set(i, civilian);
                    civiliansLost++;
                }
            }
        }
        clearRemains();
    }

    private void clearRemains() {
        level.getEntitiesOfClass(Entity.class, arena, entity -> entity instanceof ItemEntity || entity instanceof Corpse)
                .forEach(Entity::discard);
    }

    private void spawnMonsters() {
        int alive = level.getEntitiesOfClass(Zombie.class, arena).size();
        List<Settler> settlers = new ArrayList<>(guards);
        settlers.addAll(civilians);
        for (int missing = scale.monsters() - alive; missing > 0; missing--) {
            double angle = level.getRandom().nextDouble() * 2.0 * Math.PI;
            double radius = MIN_SPAWN_RADIUS + level.getRandom().nextDouble() * (MAX_SPAWN_RADIUS - MIN_SPAWN_RADIUS);
            // Around a settler of the benchmark, so there is always something to attack (the arena's middle without settlers).
            BlockPos middle = settlers.isEmpty() ? origin.offset(edge() / 2 - MARGIN, 0, edge() / 2 - MARGIN)
                    : settlers.get(level.getRandom().nextInt(settlers.size())).blockPosition().atY(origin.getY());
            Zombie zombie = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
            if (zombie == null) {
                return;
            }
            zombie.snapTo(middle.getX() + 0.5 + Math.cos(angle) * radius, middle.getY(), middle.getZ() + 0.5 + Math.sin(angle) * radius, 0.0F, 0.0F);
            // A pumpkin keeps the sun off it, so it stays until a settler comes; no random armor changes the hits needed.
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                zombie.setItemSlot(slot, ItemStack.EMPTY);
            }
            zombie.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CARVED_PUMPKIN));
            zombie.setPersistenceRequired();
            level.addFreshEntity(zombie);
            monstersSpawned++;
        }
    }

    /**
     * @return the Guards of the benchmark
     */
    public List<Settler> guards() {
        return guards;
    }

    /**
     * @return the civilians of the benchmark
     */
    public List<Settler> civilians() {
        return civilians;
    }

    /** Removes the Guards, the civilians, the monsters and what the dead left. */
    public void finish() {
        guards.forEach(Settler::discard);
        civilians.forEach(Settler::discard);
        level.getEntitiesOfClass(Zombie.class, arena).forEach(Zombie::discard);
        clearRemains();
    }

    /**
     * @return how many monsters were spawned so far, the first ones included
     */
    public long monstersSpawned() {
        return monstersSpawned;
    }

    /**
     * @return how many Guards died and were replaced so far
     */
    public long guardsLost() {
        return guardsLost;
    }

    /**
     * @return how many civilians died and were replaced so far
     */
    public long civiliansLost() {
        return civiliansLost;
    }

    /**
     * @return how many monsters stand in the arena now
     */
    public int monstersAlive() {
        return level.getEntitiesOfClass(Zombie.class, arena).size();
    }

    /**
     * @return whether a monster of the arena has a settler as its target right now
     */
    public boolean monsterGoesForSettler() {
        return level.getEntitiesOfClass(Zombie.class, arena).stream().anyMatch(zombie -> zombie.getTarget() instanceof Settler);
    }

    /**
     * @return the scale of this benchmark
     */
    public Scale scale() {
        return scale;
    }
}
