package com.gilfort.civmod.guard;

import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.entertainment.EntertainmentRules;
import com.gilfort.civmod.job.NeedState;
import com.gilfort.civmod.settlement.SettlementRules;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.SharedConstants;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * The rules of what the Guard class does for the other settlers (vault {@code Systems/Needs.md}, "Guards") as plain functions
 * over plain values, with their numbers from {@code data/<namespace>/civmod_guard_effects/rules.json}, one object per effect;
 * files of all packs are merged, later values override, missing values keep the {@link #FALLBACK}. Nothing here touches the world.
 *
 * @param guarded the numbers of the Guarded need ({@code "guarded"} in the file)
 * @param control the numbers of Control ({@code "control"} in the file)
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public record GuardEffectRules(GuardedRules guarded, ControlRules control) {

    /** Reload listener id. */
    public static final Identifier ID = CivMod.id("guard_effect_rules");
    /** Values used when no file is loaded. */
    public static final GuardEffectRules FALLBACK = new GuardEffectRules(GuardedRules.FALLBACK, ControlRules.FALLBACK);

    private static final FileToIdConverter FILES = FileToIdConverter.json("civmod_guard_effects");
    private static GuardEffectRules current = FALLBACK;

    /**
     * What the Guard Posts around a place give it. The value is derived from the Posts at every check and never stored.
     *
     * @param radii            blocks a Guard Post reaches, one per JobBlock level
     * @param contribution     points a Post gives a place inside its radius
     * @param nearContribution points a Post gives instead to a place that is near
     * @param nearDistance     blocks up to which a place is near
     * @param cap              the highest value
     * @param thresholds       the value each need tier asks for at least, one per tier; tier 1 asks for none
     */
    public record GuardedRules(List<Integer> radii, int contribution, int nearContribution, int nearDistance, int cap, List<Integer> thresholds) {

        /** Values used when no file gives them. */
        public static final GuardedRules FALLBACK = new GuardedRules(List.of(20, 30, 40, 50, 60), 2, 5, 10, 10, List.of(0, 2, 5, 5, 10));

        /**
         * Keeps its own copy of the lists.
         */
        public GuardedRules {
            radii = List.copyOf(radii);
            thresholds = List.copyOf(thresholds);
        }

        /**
         * @param postLevel the JobBlock level of a Guard Post
         * @param distance  blocks between the Post and a place, in a straight line
         * @return the points the Post gives the place, 0 outside its radius
         */
        public int pointsOf(int postLevel, double distance) {
            if (distance > radii.get(SettlementRules.clampLevel(postLevel) - 1)) {
                return 0;
            }
            return distance <= nearDistance ? nearContribution : contribution;
        }

        /**
         * @param sum the points of all Posts of a place
         * @return the Guarded value of the place: the sum, at most the cap
         */
        public int capped(int sum) {
            return Math.min(sum, cap);
        }

        /**
         * @param value a Guarded value
         * @param tier  a need tier
         * @return whether the value is enough for that tier
         */
        public boolean met(int value, int tier) {
            return value >= thresholds.get(tier - 1);
        }
    }

    private record GuardedPart(Optional<List<Integer>> radii, Optional<Integer> contribution, Optional<Integer> nearContribution,
            Optional<Integer> nearDistance, Optional<Integer> cap, Optional<List<Integer>> thresholds) {

        /** Upper bounds of the datapack values. */
        private static final int MAX_DISTANCE = 256;
        private static final int MAX_VALUE = 100;

        static final Codec<GuardedPart> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.intRange(1, MAX_DISTANCE).listOf(SettlementRules.MAX_LEVEL, SettlementRules.MAX_LEVEL).optionalFieldOf("radii")
                        .forGetter(GuardedPart::radii),
                Codec.intRange(0, MAX_VALUE).optionalFieldOf("contribution").forGetter(GuardedPart::contribution),
                Codec.intRange(0, MAX_VALUE).optionalFieldOf("near_contribution").forGetter(GuardedPart::nearContribution),
                Codec.intRange(0, MAX_DISTANCE).optionalFieldOf("near_distance").forGetter(GuardedPart::nearDistance),
                Codec.intRange(1, MAX_VALUE).optionalFieldOf("cap").forGetter(GuardedPart::cap),
                Codec.intRange(0, MAX_VALUE).listOf(NeedState.MAX_TIER, NeedState.MAX_TIER).optionalFieldOf("thresholds")
                        .forGetter(GuardedPart::thresholds)
        ).apply(instance, GuardedPart::new));

        GuardedRules over(GuardedRules base) {
            return new GuardedRules(radii.orElse(base.radii()), contribution.orElse(base.contribution()),
                    nearContribution.orElse(base.nearContribution()), nearDistance.orElse(base.nearDistance()), cap.orElse(base.cap()),
                    thresholds.orElse(base.thresholds()));
        }
    }

    /**
     * What the Control of a settler ({@link Control}) does and how a Guard trades it for Entertainment. One component per key of
     * the file.
     *
     * @param speedPerPoint       work speed gained per point (0.02: 2 %)
     * @param tradeSize           Entertainment a trade takes for one point of Control
     * @param budgetBase          trades a Guard has a day before its skill level counts
     * @param budgetPerLevel      trades a day more per skill level
     * @param reachBase           blocks a Guard reaches in a trade before its skill level counts
     * @param reachPerLevel       blocks more per skill level
     * @param searchIntervalTicks ticks between two searches of a Guard for a settler to trade with
     * @param limitPerSettler     trades a day a Guard makes with the same settler
     */
    public record ControlRules(double speedPerPoint, double tradeSize, double budgetBase, double budgetPerLevel, double reachBase,
            double reachPerLevel, int searchIntervalTicks, int limitPerSettler) {

        /** Values used when no file gives them. */
        public static final ControlRules FALLBACK = new ControlRules(0.02, 0.5, 3.0, 0.1, 5.0, 0.1, 1000, 2);

        /** So a budget that comes to a whole number is not rounded down past it by the arithmetic of doubles. */
        private static final double ROUNDING_ROOM = 1.0e-9;

        /**
         * @param points Control points
         * @return the share they add to the work speed factor
         */
        public double speedShare(int points) {
            return points * speedPerPoint;
        }

        /**
         * @param skill the skill level of a Guard
         * @return the trades it has a day, rounded down
         */
        public int tradesPerDay(int skill) {
            return (int) Math.floor(budgetBase + budgetPerLevel * skill + ROUNDING_ROOM);
        }

        /**
         * @param skill the skill level of a Guard
         * @return the blocks it reaches in a trade, in a straight line
         */
        public double reach(int skill) {
            return reachBase + reachPerLevel * skill;
        }

        /**
         * @param gameTime the game time
         * @param entityId the entity id of a Guard, which spreads the searches of the Guards over the interval
         * @return whether it searches in this tick
         */
        public boolean searchDue(long gameTime, int entityId) {
            return Math.floorMod(gameTime + entityId, searchIntervalTicks) == 0;
        }
    }

    private record ControlPart(Optional<Double> speedPerPoint, Optional<Double> tradeSize, Optional<Double> budgetBase,
            Optional<Double> budgetPerLevel, Optional<Double> reachBase, Optional<Double> reachPerLevel,
            Optional<Integer> searchIntervalTicks, Optional<Integer> limitPerSettler) {

        /** Upper bounds of the datapack values. */
        private static final double MAX_SPEED_PER_POINT = 1.0;
        private static final double MAX_BUDGET_BASE = 1000.0;
        private static final double MAX_BUDGET_PER_LEVEL = 10.0;
        private static final double MAX_REACH_BASE = 64.0;
        private static final double MAX_REACH_PER_LEVEL = 1.0;
        private static final int MAX_SEARCH_INTERVAL_TICKS = 1_000_000;
        private static final int MAX_LIMIT_PER_SETTLER = 1000;

        static final Codec<ControlPart> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.doubleRange(0.0, MAX_SPEED_PER_POINT).optionalFieldOf("speed_per_point").forGetter(ControlPart::speedPerPoint),
                Codec.doubleRange(0.0, EntertainmentRules.MAX).optionalFieldOf("trade_size").forGetter(ControlPart::tradeSize),
                Codec.doubleRange(0.0, MAX_BUDGET_BASE).optionalFieldOf("budget_base").forGetter(ControlPart::budgetBase),
                Codec.doubleRange(0.0, MAX_BUDGET_PER_LEVEL).optionalFieldOf("budget_per_level").forGetter(ControlPart::budgetPerLevel),
                Codec.doubleRange(0.0, MAX_REACH_BASE).optionalFieldOf("reach_base").forGetter(ControlPart::reachBase),
                Codec.doubleRange(0.0, MAX_REACH_PER_LEVEL).optionalFieldOf("reach_per_level").forGetter(ControlPart::reachPerLevel),
                Codec.intRange(SharedConstants.TICKS_PER_SECOND, MAX_SEARCH_INTERVAL_TICKS).optionalFieldOf("search_interval_ticks")
                        .forGetter(ControlPart::searchIntervalTicks),
                Codec.intRange(0, MAX_LIMIT_PER_SETTLER).optionalFieldOf("limit_per_settler").forGetter(ControlPart::limitPerSettler)
        ).apply(instance, ControlPart::new));

        ControlRules over(ControlRules base) {
            return new ControlRules(speedPerPoint.orElse(base.speedPerPoint()), tradeSize.orElse(base.tradeSize()),
                    budgetBase.orElse(base.budgetBase()), budgetPerLevel.orElse(base.budgetPerLevel()), reachBase.orElse(base.reachBase()),
                    reachPerLevel.orElse(base.reachPerLevel()), searchIntervalTicks.orElse(base.searchIntervalTicks()),
                    limitPerSettler.orElse(base.limitPerSettler()));
        }
    }

    private record Part(Optional<GuardedPart> guarded, Optional<ControlPart> control) {

        static final Codec<Part> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                GuardedPart.CODEC.optionalFieldOf("guarded").forGetter(Part::guarded),
                ControlPart.CODEC.optionalFieldOf("control").forGetter(Part::control)
        ).apply(instance, Part::new));
    }

    /**
     * @return the loaded rules
     */
    public static GuardEffectRules get() {
        return current;
    }

    /**
     * Merges JSON files in order (later values override).
     *
     * @param files parsed JSON files
     * @return the merged rules
     * @throws IllegalStateException when a value is out of range, or the merged values contradict each other
     */
    public static GuardEffectRules merge(List<JsonElement> files) {
        GuardedRules guarded = FALLBACK.guarded();
        ControlRules control = FALLBACK.control();
        for (JsonElement file : files) {
            Part part = Part.CODEC.parse(JsonOps.INSTANCE, file).getOrThrow();
            if (part.guarded().isPresent()) {
                guarded = part.guarded().get().over(guarded);
            }
            if (part.control().isPresent()) {
                control = part.control().get().over(control);
            }
        }
        checkThresholds(guarded);
        return new GuardEffectRules(guarded, control);
    }

    /** Checked on the merged values: a pack may lower the cap and the thresholds in two files. */
    private static void checkThresholds(GuardedRules guarded) {
        if (guarded.thresholds().getFirst() != 0 || guarded.thresholds().stream().anyMatch(threshold -> threshold > guarded.cap())) {
            throw new IllegalStateException("Guarded thresholds " + guarded.thresholds() + " must start with 0 for tier 1 and stay at or below the cap "
                    + guarded.cap());
        }
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(ID, new Loader());
    }

    private static final class Loader extends SimplePreparableReloadListener<GuardEffectRules> {

        @Override
        protected GuardEffectRules prepare(ResourceManager manager, ProfilerFiller profiler) {
            List<JsonElement> files = new ArrayList<>();
            FILES.listMatchingResourceStacks(manager).entrySet().stream()
                    .filter(entry -> FILES.fileToId(entry.getKey()).getPath().equals("rules"))
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> {
                        for (Resource resource : entry.getValue()) {
                            try (Reader reader = resource.openAsReader()) {
                                files.add(JsonParser.parseReader(reader));
                            } catch (Exception e) {
                                CivMod.LOGGER.error("Failed to read Guard effect rules {} from pack {}", entry.getKey(), resource.sourcePackId(), e);
                            }
                        }
                    });
            try {
                return merge(files);
            } catch (Exception e) {
                CivMod.LOGGER.error("Invalid Guard effect rules, using fallback values", e);
                return FALLBACK;
            }
        }

        @Override
        protected void apply(GuardEffectRules prepared, ResourceManager manager, ProfilerFiller profiler) {
            current = prepared;
        }
    }
}
