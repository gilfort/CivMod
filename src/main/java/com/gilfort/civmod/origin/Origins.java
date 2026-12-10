package com.gilfort.civmod.origin;

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.gilfort.civmod.api.Job;
import com.gilfort.civmod.chronicle.Diary;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.npc.RaceNames;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.registry.ModAttachments;
import com.gilfort.civmod.settlement.Settlement;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.npc.villager.Villager;

/**
 * Gives a settler its origin when it arrives (vault {@code Systems/Settler Origin.md}): rolls it from the data of the settler's
 * race ({@link OriginRoller}), records who took it in, names the settler from the rolled name parts and writes the arrival entry
 * into its diary. Every way a settler comes in calls one of the methods here; nothing else writes an origin.
 */
public final class Origins {

    private static @Nullable RandomSource scripted;

    private Origins() {
    }

    /**
     * Replaces the random source of every origin roll (tests). The order of the draws is described at {@link OriginRoller}.
     *
     * @param random the scripted source, or {@code null} for the level's own
     */
    public static void script(@Nullable RandomSource random) {
        scripted = random;
    }

    /**
     * Gives a settler that comes to a settlement an origin: starting settlers, the Priest's pilgrims and the visitors of an inn.
     *
     * @param level      the dimension
     * @param settler    the new settler, race already set
     * @param channel    how it comes in
     * @param settlement the settlement it joins
     */
    public static void assign(ServerLevel level, Settler settler, Channel channel, Settlement settlement) {
        apply(settler, arrival(level, settlement, channel, Optional.empty(), false), Optional.of(settlement), random(level.getRandom()));
    }

    /**
     * Gives a settler from a spawn egg an origin: a biome type of its race, no direction, nobody took it in.
     *
     * @param settler the new settler, race already set
     * @param random  the random source of the spawn
     */
    public static void assignEgg(Settler settler, RandomSource random) {
        apply(settler, new OriginRoller.Arrival(Channel.EGG, Map.of(), Optional.empty(), false, Set.of()), Optional.empty(), random(random));
    }

    /**
     * Gives a converted Villager an origin: the village at the spot, or the place of the mission it came with. A Villager with its own
     * name keeps it and gets no surname.
     *
     * @param level      the dimension
     * @param settler    the new settler, race already set
     * @param settlement the settlement the Villager joins
     * @param villager   the Villager that became the settler
     */
    public static void assignConverted(ServerLevel level, Settler settler, Settlement settlement, Villager villager) {
        Optional<Identifier> missionPlace = villager.getData(ModAttachments.MISSION_PLACE);
        Channel channel = missionPlace.isPresent() ? Channel.MISSION : Channel.VILLAGER;
        boolean keepName = villager.hasCustomName();
        if (keepName) {
            settler.setCustomName(villager.getCustomName());
        }
        apply(settler, arrival(level, settlement, channel, missionPlace, keepName), Optional.of(settlement), random(level.getRandom()));
    }

    /**
     * The mother and father of a newborn.
     *
     * @param mother the mother
     * @param father the father
     */
    public record Parents(Settler mother, Settler father) {
    }

    /**
     * Gives a child born in a settlement its origin: a son or a daughter from here, with a first name of its race and what it
     * takes from its parents ({@link Inheritance}: surname, disposition, talent). It writes no arrival entry and nobody took it
     * in.
     *
     * @param level      the dimension
     * @param child      the newborn, race already set
     * @param settlement the settlement it is born in
     * @param parents    its parents
     * @param random     the random source of the birth
     */
    public static void assignBorn(ServerLevel level, Settler child, Settlement settlement, Parents parents, RandomSource random) {
        Gender gender = Gender.values()[random.nextInt(Gender.values().length)];
        SettlerName name = bornName(level, child, settlement, parents, gender, random);
        child.getFood().rollFavourite(child.getRace(), child.getRandom());
        Lineage lineage = lineage(settlement, parents, random);
        child.getPast().setOrigin(new SettlerOrigin(gender, Optional.of(name), Place.born(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), Optional.of(lineage)));
        child.setCustomName(OriginText.name(name));
    }

    private static Lineage lineage(Settlement settlement, Parents parents, RandomSource random) {
        Settler mother = parents.mother();
        Settler father = parents.father();
        int generation = 1 + Math.max(generation(mother), generation(father));
        int disposition = Inheritance.disposition(mother.getWork().needTier(), father.getWork().needTier(), random);
        Optional<Identifier> talent = Inheritance.talent(mother.getSkills(), father.getSkills(), random).map(Job::id);
        return new Lineage(settlement.displayName().plainCopy(), mother.getName(), father.getName(), generation, disposition, talent);
    }

    private static int generation(Settler settler) {
        return settler.getPast().origin().map(SettlerOrigin::generation).orElse(1);
    }

    private static SettlerName bornName(ServerLevel level, Settler child, Settlement settlement, Parents parents, Gender gender,
            RandomSource random) {
        Optional<RaceDefinition> definition = OriginData.race(child.getRace());
        if (definition.isEmpty()) {
            return new SettlerName(OriginRoller.FALLBACK_NAME, SettlerName.Surname.NONE);
        }
        RaceDefinition race = definition.get();
        RaceDefinition.NameList names = OriginData.firstNames(race, CivModConfig.SETTLER_NAME_CULTURE.get());
        String first = RaceNames.pick(names.pool(gender), usedFirstNames(level, settlement), random).orElse(OriginRoller.FALLBACK_NAME);
        return new SettlerName(first, Inheritance.surname(gender, parents.mother().getPast().origin(),
                parents.father().getPast().origin(), race, names, random));
    }

    /**
     * @param level      the dimension
     * @param settlement a settlement
     * @return the first names of its loaded settlers, which a new settler avoids; a settler without a rolled name counts with its name
     */
    public static Set<String> usedFirstNames(ServerLevel level, Settlement settlement) {
        Set<String> names = new HashSet<>();
        for (UUID member : settlement.members()) {
            if (level.getEntity(member) instanceof Settler settler) {
                names.add(settler.getPast().origin().flatMap(SettlerOrigin::name).map(SettlerName::first).orElseGet(() -> settler.getName().getString()));
            }
        }
        return names;
    }

    private static OriginRoller.Arrival arrival(ServerLevel level, Settlement settlement, Channel channel, Optional<Identifier> missionPlace,
            boolean keepName) {
        return new OriginRoller.Arrival(channel, settlement.origins().places(), missionPlace, keepName, usedFirstNames(level, settlement));
    }

    private static RandomSource random(RandomSource own) {
        return scripted != null ? scripted : own;
    }

    private static void apply(Settler settler, OriginRoller.Arrival arrival, Optional<Settlement> settlement, RandomSource random) {
        // The settler's own source, not the scripted one of the origin roll: that keeps the scripted sequences of the origin tests as they are.
        settler.getFood().rollFavourite(settler.getRace(), settler.getRandom());
        Optional<RaceDefinition> race = OriginData.race(settler.getRace());
        if (race.isEmpty()) {
            if (!arrival.keepName()) {
                settler.setCustomName(Component.literal(OriginRoller.FALLBACK_NAME));
            }
            return;
        }
        String culture = CivModConfig.SETTLER_NAME_CULTURE.get();
        SettlerOrigin rolled = OriginRoller.roll(race.get(), OriginData.firstNames(race.get(), culture), arrival, random);
        Optional<Rescuer> rescuer = arrival.channel().founderRescues() ? settlement.flatMap(found -> found.origins().founder()) : Optional.empty();
        SettlerOrigin origin = rolled.withRescuer(rescuer);
        settler.getPast().setOrigin(origin);
        Diary.arrival(settler, origin);
        origin.name().map(OriginText::name).ifPresent(settler::setCustomName);
    }
}
