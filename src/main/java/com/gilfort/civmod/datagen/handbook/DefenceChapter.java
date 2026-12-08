package com.gilfort.civmod.datagen.handbook;

import java.util.List;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.guard.GuardEffectRules;
import com.gilfort.civmod.job.ArcherProfile;
import com.gilfort.civmod.job.GuardCombat;
import com.gilfort.civmod.job.GuardFight;
import com.gilfort.civmod.job.GuardNumbers;
import com.gilfort.civmod.job.GuardRoute;
import com.gilfort.civmod.job.KnightProfile;
import com.gilfort.civmod.job.KnightProtection;
import com.gilfort.civmod.job.MeleeAttack;
import com.gilfort.civmod.job.NeedState;
import com.gilfort.civmod.job.SettlerHealing;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.npc.CorpseRules;
import com.gilfort.civmod.npc.ThreatRules;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.registry.ModJobs;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.settlement.GraveSpots;
import com.gilfort.civmod.settlement.GuardPosts;
import com.google.gson.JsonArray;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;
import com.klikli_dev.modonomicon.api.datagen.book.BookIconModel;
import com.mojang.serialization.JsonOps;

import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Items;

/**
 * Defence: the Guard family above the {@code overview} node, and health, death and revival below it (#449).
 */
final class DefenceChapter extends HandbookChapter {

    /** The hour of the day clock's tick 0. */
    private static final int FIRST_HOUR_OF_DAY = 6;

    DefenceChapter(HandbookBook book) {
        super(book);
    }

    @Override
    public String categoryId() {
        return "defence";
    }

    @Override
    protected String categoryName() {
        return "Defence";
    }

    @Override
    protected BookIconModel categoryIcon() {
        return BookIconModel.create(ModItems.GUARD_POST.get());
    }

    @Override
    protected void generateEntries() {
        BookEntryModel overview = node("overview", "Danger", Items.IRON_SWORD,
                new HandbookPage.Text("guards", "Keeping settlers safe", """
                        Monsters can hurt your settlers, and a settler can die.

                        A Guard Post offers the Guard Job. Guards fight monsters by day and by night.
                        """))
                .withLocation(0, 0);
        guardEntries(overview);
        healthEntries(overview);
    }

    private void guardEntries(BookEntryModel overview) {
        BookEntryModel guard = guard().withLocation(2, -2).withParent(overview);
        BookEntryModel posts = guardPoints().withLocation(2, -4).withParent(guard);
        BookEntryModel guarded = guarded().withLocation(4, -4).withParent(posts);
        control().withLocation(6, -4).withParent(guarded);
        BookEntryModel gear = guardGear().withLocation(4, -2).withParent(guard);
        BookEntryModel fighting = fighting().withLocation(6, -2).withParent(gear);
        knight().withLocation(8, -3).withParent(fighting);
        archer().withLocation(8, -1).withParent(fighting);
    }

    private void healthEntries(BookEntryModel overview) {
        BookEntryModel health = health().withLocation(2, 2).withParent(overview);
        BookEntryModel injuries = injuries().withLocation(4, 2).withParent(health);
        healing().withLocation(6, 1).withParent(injuries);
        BookEntryModel death = death().withLocation(6, 3).withParent(injuries);
        BookEntryModel corpse = corpse().withLocation(8, 3).withParent(death);
        BookEntryModel revival = revival().withLocation(10, 3).withParent(corpse);
        graves().withLocation(12, 3).withParent(revival);
    }

    private BookEntryModel guard() {
        JsonArray places = shippedData("civmod_job_blocks/guard.json").getAsJsonObject().getAsJsonArray("settlers");
        return node("guard", "Guard", ModItems.GUARD_POST.get(),
                new HandbookPage.Text("job", "The Guard", text("""
                        Place a Guard Post and give a settler the Guard Job there. A new post has a stone sword inside.

                        There is room for %d Guard at level 1 and %d at level %d (default).
                        """,
                        places.get(0).getAsInt(), places.get(places.size() - 1).getAsInt(), places.size())),
                new HandbookPage.Recipes("recipes", CivMod.id("guard_post"),
                        Identifier.withDefaultNamespace("stone_sword")),
                new HandbookPage.Text("duty", "Day and night", """
                        A Guard is on duty around the clock. It never sleeps, skips the Tavern and does not run from
                        monsters.

                        Still give it a bed. It claims one and never sleeps in it, but the bed counts for its needs.
                        """),
                new HandbookPage.Text("exp", "Experience and loot", text("""
                        A Guard earns %d EXP per in-game hour for each level of its post. A kill adds %d %% of the
                        monster's maximum health, times that level (default).

                        What monsters drop goes to the drop-off.
                        """,
                        ModJobs.GUARD.get().baseExp(), percent(GuardCombat.DEFAULT_KILL_EXP_PER_HEALTH))));
    }

    private BookEntryModel guardPoints() {
        return node("guard_points", "Guard points", ModItems.SCROLL_OF_ASSIGNMENT.get(),
                new HandbookPage.Text("points", "Guard points", text("""
                        Sneak and use the Scroll of Assignment on the Guard Post. Then use it on blocks inside the
                        settlement, up to %d per post. Use a point again to remove it.

                        A Guard on a point looks toward the side you set it from.
                        """,
                        GuardPosts.MAX_POINTS)),
                new HandbookPage.Text("modes", "Modes", text("""
                        A button in the Guard Post window sets the mode for all its Guards.

                        - Guard: hold one point, chosen anew at 06:00 and %s
                        - Patrol: walk the points in order
                        - Roam: walk from JobBlock to JobBlock
                        """,
                        clockTime(GuardPosts.EVENING))),
                new HandbookPage.Text("stops", "Stops", text("""
                        On patrol or roaming, a Guard waits %d to %d seconds at each stop. With no point to go to, it
                        stands next to its post.

                        While you hold the scroll, a point a Guard could not reach is outlined in red.
                        """,
                        seconds(GuardRoute.MIN_WAIT_TICKS), seconds(GuardRoute.MAX_WAIT_TICKS))));
    }

    private BookEntryModel guardGear() {
        return node("guard_gear", "Weapons and armor", Items.IRON_CHESTPLATE,
                new HandbookPage.Text("weapons", "Weapons", """
                        A Guard fights with a sword, an axe or a spear. It takes one from its collect inventory or asks
                        a Clerk for one.

                        Without a weapon it does not fight.
                        """),
                new HandbookPage.Text("allowed", "Too good to use", text("""
                        A Guard takes no weapon or armor too good for its skill from its collect inventory:

                        - skill 1 to %d: up to stone or copper
                        - %d to %d: up to iron
                        - %d to %d: up to diamond
                        - %d and up: any

                        So a new Guard leaves an iron sword where it is.
                        """,
                        NeedState.topLevel(1), firstLevel(2), NeedState.topLevel(2), firstLevel(3),
                        NeedState.topLevel(3), firstLevel(4))),
                new HandbookPage.Text("required", "Good enough", text("""
                        Guards wear armor instead of clothes. With skill, armor and weapon need to be at least:

                        - skill %d: copper
                        - skill %d: iron
                        - skill %d: diamond, enchanted
                        - skill %d: netherite, enchanted

                        Chainmail and stone count like copper.
                        """,
                        firstLevel(2), firstLevel(3), firstLevel(4), firstLevel(5))),
                new HandbookPage.Text("supply", "Supply", """
                        A weaker weapon or armor holds a Guard back like any unmet need. You have to supply enchanted
                        gear yourself.

                        Use a piece of armor on a Guard and it goes on, whatever its skill. Hits wear armor down.
                        """));
    }

    private BookEntryModel fighting() {
        return node("fighting", "In a fight", Items.IRON_AXE,
                new HandbookPage.Text("enemies", "Enemies", text("""
                        A Guard attacks monsters it sees within %d blocks, creepers too. Neutral mobs count only while
                        angry, and tamed animals never.

                        It follows an enemy up to %d blocks past the border.
                        """,
                        Math.round(MeleeAttack.SIGHT_BLOCKS), Math.round(GuardFight.CHASE_PAST_BORDER_BLOCKS))),
                new HandbookPage.Text("help", "Calls for help", text("""
                        When a monster goes for a settler who is no Guard, the Guards of the settlement within %d blocks
                        come running. A Guard below %d %% health does not.

                        A hit does the weapon's damage plus 1 for every %d skill levels.
                        """,
                        Math.round(ThreatRules.GUARD_SEARCH_BLOCKS), ThreatRules.SEVERE_BELOW_PERCENT,
                        GuardCombat.LEVELS_PER_DAMAGE_POINT)),
                new HandbookPage.Text("retreat", "Retreat", text("""
                        Below %d %% health a Guard breaks off and walks to its post. Above %d %% it is back on duty.

                        In between it hits back while it rests, and from %d %% it fights when called. With a Doctor on
                        shift it goes to the Infirmary.
                        """,
                        ThreatRules.GUARD_RETREAT_BELOW_PERCENT, ThreatRules.GUARD_FIGHTS_ABOVE_PERCENT,
                        ThreatRules.GUARD_RETREAT_BELOW_PERCENT)));
    }

    private BookEntryModel knight() {
        KnightProfile knight = new KnightProfile();
        return node("knight", "Knight", Items.SHIELD,
                new HandbookPage.Text("job", "The Knight", """
                        Put a shield into a Station Types slot of the Guard Post, then give a settler the Knight Job.

                        A Knight uses a Guard's weapons and holds a shield too. It takes one from its collect inventory
                        or asks a Clerk.
                        """),
                new HandbookPage.Text("shield", "Behind the shield", text("""
                        It blocks a hit from the front with a chance of %d %% at skill 1, rising to %d %% at skill %d.

                        It walks %d %% slower than a Guard and retreats only below %d %% health.
                        """,
                        percent(knight.blockChance(1)), percent(knight.blockChance(SkillRules.MAX_LEVEL)),
                        SkillRules.MAX_LEVEL, percent(1 - knight.walkingFactor()), knight.retreatBelowPercent())),
                new HandbookPage.Text("protect", "Protecting others", text("""
                        A monster that goes for a settler who is no Guard turns on a Knight instead, if the Knight is
                        within %d blocks of that settler and sees the monster.

                        This works without a shield, but not while the Knight retreats, rests or is a patient.
                        """,
                        Math.round(KnightProtection.REACH_BLOCKS))));
    }

    private BookEntryModel archer() {
        GuardNumbers numbers = GuardNumbers.CODEC.parse(JsonOps.INSTANCE,
                shippedData("civmod_jobs/archer.json").getAsJsonObject().get("guard")).getOrThrow();
        return node("archer", "Archer", Items.BOW,
                new HandbookPage.Text("job", "The Archer", text("""
                        Put a bow into a Station Types slot of the Guard Post, then give a settler the Archer Job.

                        An Archer shoots a bow or crossbow at monsters within %d blocks (default). Above skill %d it
                        wants an enchanted one.
                        """,
                        Math.round(numbers.rangeBlocks().orElseThrow()), ArcherProfile.PLAIN_WEAPON_TOP_SKILL)),
                new HandbookPage.Text("arrows", "Arrows", text("""
                        It carries up to %d arrows and restocks below %d, from its collect inventory or through a Clerk.
                        Tipped and spectral arrows in that inventory go first.

                        Its arrows fly through settlers, players and pets.
                        """,
                        ArcherProfile.ARROW_STOCK, ArcherProfile.REFILL_BELOW)),
                new HandbookPage.Text("sidearm", "Sidearm", text("""
                        It also takes a sword, axe or spear from its collect inventory if there is one. It never orders
                        one.

                        It strikes with it at monsters within %d blocks, and whenever it cannot shoot.
                        """,
                        Math.round(ArcherProfile.SIDEARM_BLOCKS))),
                new HandbookPage.Text("footwork", "Where it stands", """
                        In Guard mode an Archer stays on its point and ignores calls for help.

                        On patrol or roaming it steps back from monsters that come close, as long as it can shoot.

                        Higher skill makes it shoot faster and hit harder.
                        """));
    }

    private BookEntryModel guarded() {
        GuardEffectRules.GuardedRules rules = guardEffects().guarded();
        return node("guarded", "Feeling safe", Items.BELL,
                new HandbookPage.Text("need", "The Guarded need", text("""
                        From skill %d, settlers want to feel safe. Guard Posts with a Guard assigned give points to the
                        area around them.

                        A settler's bed or work place counts, whichever gets more. Guards need none.
                        """,
                        firstLevel(2))),
                new HandbookPage.Text("points", "Points", text("""
                        A post gives %d points within its reach, or %d within %d blocks. Posts add up, to %d at most.

                        Reach for post levels 1 to %d: %s blocks (default).
                        """,
                        rules.contribution(), rules.nearContribution(), rules.nearDistance(), rules.cap(),
                        rules.radii().size(), listed(rules.radii()))),
                new HandbookPage.Text("thresholds", "How much is enough", text("""
                        Points a settler wants by skill (default):

                        - %d to %d: %d
                        - %d to %d: %d
                        - %d to %d: %d
                        - %d and up: %d

                        Hover the need in a settler's window to see which posts count.
                        """,
                        firstLevel(2), NeedState.topLevel(2), rules.thresholds().get(1),
                        firstLevel(3), NeedState.topLevel(3), rules.thresholds().get(2),
                        firstLevel(4), NeedState.topLevel(4), rules.thresholds().get(3),
                        firstLevel(5), rules.thresholds().get(4))));
    }

    private BookEntryModel control() {
        GuardEffectRules.ControlRules rules = guardEffects().control();
        return node("control", "Control", Items.SPYGLASS,
                new HandbookPage.Text("control", "Control", text("""
                        A Guard standing at a point or stop takes %s Entertainment from a settler nearby and gives it
                        1 Control.

                        Each point of Control means %d %% faster work until the next 06:00 (default).
                        """,
                        rules.tradeSize(), percent(rules.speedPerPoint()))),
                new HandbookPage.Text("limits", "Limits", text("""
                        A Guard tries every %d seconds and succeeds up to %d times a day, plus 1 per %d skill levels.

                        It reaches %d blocks, plus 1 per %d levels, and has to see the settler. It takes from the same
                        one at most %d times a day (default).

                        Sleepers and Guards are left alone.
                        """,
                        seconds(rules.searchIntervalTicks()), rules.tradesPerDay(0),
                        Math.round(1 / rules.budgetPerLevel()), Math.round(rules.reach(0)),
                        Math.round(1 / rules.reachPerLevel()), rules.limitPerSettler())),
                new HandbookPage.Text("quiet", "No chatting", """
                        Near a Guard standing at a point or stop, settlers still greet each other but start no
                        conversation.
                        """));
    }

    private BookEntryModel health() {
        return node("health", "Monsters and settlers", Items.ZOMBIE_HEAD,
                new HandbookPage.Text("attackers", "Who gets attacked", text("""
                        Monsters that show up within %d blocks of your settlement's border go for settlers too.

                        A settler has %d health, as much as you. Its window shows it as hearts.
                        """,
                        Math.round(ThreatRules.MOB_TARGET_RANGE_BLOCKS), Math.round(ThreatRules.SETTLER_MAX_HEALTH))),
                new HandbookPage.Text("damage", "What hurts", text("""
                        Monster attacks hurt settlers. Falls, suffocation, fire and lava do not, but the void does.
                        Your own hits %s (default).

                        A creeper's blast hurts them. Inside the border it %s (default).
                        """,
                        CivModConfig.SETTLERS_HURT_BY_PLAYERS.getDefault() ? "hurt too" : "do no harm",
                        CivModConfig.MOB_EXPLOSION_PROTECTION.getDefault() ? "breaks no blocks" : "breaks blocks")),
                new HandbookPage.Text("flight", "Running away", text("""
                        A settler without a Guard Job runs from a monster after it, to the nearest Guard Post or Guard,
                        else to its bed. A sleeper stays until hit.

                        It waits there until no such monster has been within %d blocks for %d seconds.
                        """,
                        Math.round(ThreatRules.THREAT_RANGE_BLOCKS), seconds(ThreatRules.CALM_TICKS))));
    }

    private BookEntryModel injuries() {
        return node("injuries", "Severe injuries", Items.REDSTONE,
                new HandbookPage.Text("severe", "Severe injuries", text("""
                        Below %d health a settler is severely injured, and a thought bubble shows it.

                        It no longer heals with time. It needs a Doctor, a potion or a golden apple.
                        """,
                        Math.round(ThreatRules.severeBelow((float) ThreatRules.SETTLER_MAX_HEALTH)))),
                new HandbookPage.Text("bed", "Laid up", """
                        A severely injured settler lies down in its bed instead of working. It gets up when a Doctor can
                        take it, or when it is better.

                        A Guard does not do this. Without a Doctor it waits at its post.
                        """));
    }

    private BookEntryModel healing() {
        return node("healing", "Healing", Items.GOLDEN_APPLE,
                new HandbookPage.Text("natural", "With time", text("""
                        A hurt settler that is not severely injured heals %d health per in-game hour, as long as it does
                        not go hungry.

                        Asleep in its own bed or lying in an Infirmary bed, it heals %d times as fast.
                        """,
                        Math.round(SettlerHealing.HEALTH_PER_HOUR), SettlerHealing.BED_FACTOR)),
                new HandbookPage.Text("hand", "By hand", """
                        Use a golden apple, or a Potion of Healing or Regeneration to drink, on a hurt settler.

                        This works on severe injuries too.
                        """),
                new HandbookPage.Text("doctor", "The Doctor", """
                        While a Doctor is on shift, a hurt settler goes to the Infirmary instead of working or taking a
                        break. Sleep, meals and a delivery come first.

                        A settler below full health takes no mission.
                        """));
    }

    private BookEntryModel death() {
        return node("death", "Death", Items.SKELETON_SKULL,
                new HandbookPage.Text("death", "When a settler dies", text("""
                        A dead settler gives up its bed, its Jobs and its place in the settlement.

                        Players within %d blocks or inside the border read of it in chat. If there is a body, the
                        message says where.
                        """,
                        Math.round(ThreatRules.DEATH_NEWS_RANGE_BLOCKS))),
                new HandbookPage.Text("lost", "No body", """
                        Some deaths leave nothing to bring back:

                        - on a mission: the settler is gone with all it carried
                        - in the void, or while homeless: only its gear drops
                        """));
    }

    private BookEntryModel corpse() {
        return node("corpse", "The corpse", Items.BONE,
                new HandbookPage.Text("corpse", "The corpse", """
                        A member of the settlement leaves a corpse that keeps its gear. Nothing can harm or move it.

                        Look at it to read the name and the days left.
                        """),
                new HandbookPage.Text("window", "Not for ever", text("""
                        The corpse lies for the rest of that day and %d days more (default).

                        Then, in the morning, it is gone for good and drops its gear. The Dead tab of a Mortuary lists
                        who can still come back.
                        """,
                        corpseDays())));
    }

    private BookEntryModel revival() {
        return node("revival", "Revival", Items.TOTEM_OF_UNDYING,
                new HandbookPage.Text("totem", "Bringing one back", text("""
                        Use a Totem of Undying (default) on the corpse. The Totem is used up, and the settler stands up
                        with its gear and %d health.

                        An Undertaker can do this with a Totem from its Mortuary.
                        """,
                        Math.round(ThreatRules.REVIVED_HEALTH))),
                new HandbookPage.Text("return", "Coming home", """
                        It rejoins its settlement, even a full one. Its Jobs return where there is still a place, and
                        its bed if nobody took it.

                        It is severely injured, so see to its health.
                        """));
    }

    private BookEntryModel graves() {
        return node("graves", "Graves", ModItems.GRAVESTONE.get(),
                new HandbookPage.Text("burial", "Burial", """
                        An Undertaker without a Totem buries the corpse, if its Mortuary holds a Gravestone and has a
                        free grave spot.

                        The gear goes to the Mortuary's drop-off.
                        """),
                new HandbookPage.Recipes("recipes", CivMod.id("mortuary"), CivMod.id("gravestone")),
                new HandbookPage.Text("spots", "Grave spots", text("""
                        Sneak and use the Scroll of Assignment on the Mortuary. Then use it on floor blocks inside the
                        settlement, up to %d at a time.

                        The Gravestone goes on top, its front toward the side you set it from.
                        """,
                        GraveSpots.MAX_SPOTS)),
                new HandbookPage.Text("grave", "In the grave", """
                        The days keep counting from the death. While any are left, a Totem used on the stone brings the
                        settler back, without its gear.

                        Use the stone otherwise to read the name, the death and the diary.
                        """),
                new HandbookPage.Text("memorial", "Memorial", """
                        When the days are up, the grave is a memorial. You can still read it, but nobody comes back.

                        Breaking a Gravestone loses the settler for good. Explosions and pistons leave it standing.
                        """));
    }

    private static GuardEffectRules guardEffects() {
        return GuardEffectRules.merge(List.of(shippedData("civmod_guard_effects/rules.json")));
    }

    private static int corpseDays() {
        return CorpseRules.merge(List.of(shippedData("civmod_corpse/rules.json"))).windowDays();
    }

    /** The lowest skill level of a need tier. */
    private static int firstLevel(int tier) {
        return NeedState.topLevel(tier - 1) + 1;
    }

    private static long percent(double share) {
        return Math.round(share * 100);
    }

    private static long seconds(long ticks) {
        return ticks / SharedConstants.TICKS_PER_SECOND;
    }

    /** A day time as the clock shows it, such as 18:30. */
    private static String clockTime(long dayTime) {
        return text("%02d:%02d", FIRST_HOUR_OF_DAY + dayTime / DayClock.HOUR_TICKS,
                dayTime % DayClock.HOUR_TICKS * 60 / DayClock.HOUR_TICKS);
    }

    private static String listed(List<Integer> numbers) {
        return String.join(", ", numbers.stream().map(String::valueOf).toList());
    }
}
