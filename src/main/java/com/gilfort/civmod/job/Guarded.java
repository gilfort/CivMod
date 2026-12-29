package com.gilfort.civmod.job;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.gilfort.civmod.api.JobCategory;
import com.gilfort.civmod.guard.GuardEffectRules;
import com.gilfort.civmod.guard.GuardEffectRules.GuardedRules;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.SettlerJob;
import com.gilfort.civmod.settlement.SettlementBlock;
import com.gilfort.civmod.settlement.SettlementData;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;

/**
 * How guarded a settler is (vault {@code Systems/Needs.md}, "Guards"): what the Guard Posts of its settlement give its bed or
 * its work place, whichever gets more. Derived at each check and never stored: one walk over the JobBlocks of the settlement.
 *
 * @param value the Guarded value of that place
 * @param atBed whether that place is the bed, else a work place
 * @param posts the Guard Posts behind the value, the strongest first
 */
record Guarded(int value, boolean atBed, List<Post> posts) {

    private static final Guarded NONE = new Guarded(0, false, List.of());

    /**
     * A Guard Post as it counts for one place.
     *
     * @param pos      where it stands
     * @param level    its JobBlock level
     * @param distance blocks to the place, in a straight line
     * @param points   what it gives the place
     */
    record Post(BlockPos pos, int level, double distance, int points) {
    }

    /**
     * @param level   the level
     * @param settler the settler
     * @param rest    where it sleeps: a settler at the camp has no bed and is measured at its work places only
     * @return how guarded the settler is now
     */
    static Guarded of(ServerLevel level, Settler settler, SettlerRest rest) {
        return SettlementData.get(level).settlement(settler.getSettlementId()).map(settlement -> {
            List<SettlementBlock> posts = settlement.blocks().stream().filter(Guarded::isMannedPost).toList();
            GuardedRules rules = GuardEffectRules.get().guarded();
            Guarded best = rest.ownBed(level).map(bed -> at(bed, true, posts, rules)).orElse(NONE);
            for (SettlerJob job : settler.getWorkingJobs()) {
                Guarded work = at(job.jobBlock(), false, posts, rules);
                if (work.value() > best.value()) {
                    best = work;
                }
            }
            return best;
        }).orElse(NONE);
    }

    /** A Guard Post counts while a Guard holds its job there, whether the Guard is at the Post or not. */
    private static boolean isMannedPost(SettlementBlock block) {
        return block.connected() && block.jobType().category() == JobCategory.GUARD && !block.assignees().isEmpty();
    }

    private static Guarded at(BlockPos place, boolean bed, List<SettlementBlock> mannedPosts, GuardedRules rules) {
        List<Post> posts = mannedPosts.stream().map(block -> {
            double distance = Math.sqrt(block.pos().distSqr(place));
            return new Post(block.pos(), block.level(), distance, rules.pointsOf(block.level(), distance));
        }).filter(post -> post.points() > 0)
                .sorted(Comparator.comparingInt(Post::points).reversed().thenComparingDouble(Post::distance)).toList();
        return new Guarded(rules.capped(posts.stream().mapToInt(Post::points).sum()), bed, posts);
    }

    /**
     * @return the tooltip of the Needs row: the place that counts and a line per Guard Post behind its value
     */
    Component tooltip() {
        if (posts.isEmpty()) {
            return Component.translatable("civmod.need.guarded.tooltip.none");
        }
        MutableComponent tooltip = Component.translatable(atBed ? "civmod.need.guarded.tooltip.bed" : "civmod.need.guarded.tooltip.work");
        for (Post post : posts) {
            // Rounded up, so a Post shown at the near distance is near.
            tooltip.append("\n").append(Component.translatable("civmod.need.guarded.tooltip.post", post.points(), post.level(),
                    post.pos().getX(), post.pos().getY(), post.pos().getZ(), (int) Math.ceil(post.distance())));
        }
        return tooltip;
    }
}
