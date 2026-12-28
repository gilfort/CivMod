package com.gilfort.civmod.luxury;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.npc.SettlerBeds;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.painting.Painting;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

/**
 * Looks at the home of a bed: the {@link LuxuryRules.Frame} around its foot, once per settler and day.
 */
public final class HomeSurvey {

    /** Blocks that count as a carpet. */
    public static final TagKey<Block> CARPETS = tag("luxury_carpet");
    /** Blocks that count as a light; one that can be out (a candle) counts only while lit. */
    public static final TagKey<Block> LIGHTS = tag("luxury_light");
    /** Blocks that count as a flower. */
    public static final TagKey<Block> FLOWERS = tag("luxury_flower");

    private HomeSurvey() {
    }

    private static TagKey<Block> tag(String path) {
        return TagKey.create(Registries.BLOCK, CivMod.id(path));
    }

    /**
     * @param level the level
     * @param head  the head of a settler's own bed
     * @param rules the rules
     * @return the parts of the home around that bed; empty while blocks or pictures of it are not loaded
     */
    public static Optional<Set<HomePart>> of(ServerLevel level, BlockPos head, LuxuryRules rules) {
        BlockState bed = level.getBlockState(head);
        BlockPos foot = head.relative(bed.getValue(BedBlock.FACING).getOpposite());
        LuxuryRules.Frame frame = rules.frame();
        BlockPos min = foot.offset(-frame.radius(), -frame.below(), -frame.radius());
        BlockPos max = foot.offset(frame.radius(), frame.above(), frame.radius());
        if (!ChunkPos.rangeClosed(ChunkPos.containing(min), ChunkPos.containing(max))
                .allMatch(chunk -> level.hasChunk(chunk.x(), chunk.z()) && level.areEntitiesLoaded(chunk.pack()))) {
            return Optional.empty();
        }
        Set<HomePart> found = EnumSet.noneOf(HomePart.class);
        Set<BlockPos> otherBeds = new HashSet<>();
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            BlockState state = level.getBlockState(pos);
            if (state.is(CARPETS)) {
                found.add(HomePart.CARPET);
            }
            if (state.is(LIGHTS) && state.getValueOrElse(BlockStateProperties.LIT, true)) {
                found.add(HomePart.LIGHT);
            }
            if (state.is(FLOWERS)) {
                found.add(HomePart.FLOWER);
            }
            if (state.getBlock() instanceof AbstractBedBlock) {
                // Both halves of a bed lead to its head, so a bed counts once, as soon as one half is in the frame.
                otherBeds.add(SettlerBeds.head(level, pos).orElseGet(pos::immutable));
            }
        }
        otherBeds.remove(head);
        if (otherBeds.size() <= rules.maxOtherBeds()) {
            found.add(HomePart.BED_SPACING);
        }
        if (!level.getEntitiesOfClass(HangingEntity.class, AABB.encapsulatingFullBlocks(min, max), HomeSurvey::isPicture).isEmpty()) {
            found.add(HomePart.PICTURE);
        }
        return Optional.of(found);
    }

    private static boolean isPicture(HangingEntity entity) {
        return entity instanceof Painting || entity instanceof ItemFrame frame && !frame.getItem().isEmpty();
    }
}
