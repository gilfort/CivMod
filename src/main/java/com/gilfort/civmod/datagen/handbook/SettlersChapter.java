package com.gilfort.civmod.datagen.handbook;

import java.util.List;

import com.gilfort.civmod.chronicle.Chronicle;
import com.gilfort.civmod.clothing.ClothingRules;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.entertainment.EntertainmentRules;
import com.gilfort.civmod.luxury.HomePart;
import com.gilfort.civmod.luxury.Luxury;
import com.gilfort.civmod.luxury.LuxuryRules;
import com.gilfort.civmod.food.FoodVariety;
import com.gilfort.civmod.food.SettlerFood;
import com.gilfort.civmod.inn.InnRules;
import com.gilfort.civmod.item.XpItemRules;
import com.gilfort.civmod.job.BardProfile;
import com.gilfort.civmod.job.NeedState;
import com.gilfort.civmod.job.PlayerTalk;
import com.gilfort.civmod.job.Schedule;
import com.gilfort.civmod.job.SettlerSchool;
import com.gilfort.civmod.job.SettlerWork;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.logistics.ClerkStorage;
import com.gilfort.civmod.npc.ChildRules;
import com.gilfort.civmod.npc.Children;
import com.gilfort.civmod.origin.Education;
import com.gilfort.civmod.origin.Lineage;
import com.gilfort.civmod.npc.Settler;
import com.gilfort.civmod.npc.VillagerConversion;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.DayClock;
import com.gilfort.civmod.social.SocialRules;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;
import com.klikli_dev.modonomicon.api.datagen.book.BookIconModel;

import net.minecraft.SharedConstants;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/**
 * Settlers: their day, their needs, entertainment, their past and how new settlers arrive. Every entry hangs on
 * {@code overview}, directly or through each other.
 */
final class SettlersChapter extends HandbookChapter {

    SettlersChapter(HandbookBook book) {
        super(book);
    }

    @Override
    public String categoryId() {
        return "settlers";
    }

    @Override
    protected String categoryName() {
        return "Settlers";
    }

    @Override
    protected BookIconModel categoryIcon() {
        return BookIconModel.create(ModItems.SETTLER_SPAWN_EGG.get());
    }

    @Override
    protected void generateEntries() {
        BookEntryModel overview = overview().withLocation(0, 0);
        BookEntryModel needs = needs().withLocation(4, 0).withParent(day().withLocation(2, 0).withParent(overview));
        food().withLocation(6, -2).withParent(needs);
        BookEntryModel home = home().withLocation(6, 0).withParent(needs);
        clothing().withLocation(6, 2).withParent(needs);
        BookEntryModel tools = tools().withLocation(4, 2).withParent(needs);
        tavern().withLocation(4, -4).withParent(entertainment().withLocation(4, -2).withParent(needs));
        talent().withLocation(0, -4).withParent(past().withLocation(0, -2).withParent(overview));
        newSettlers().withLocation(0, 2).withParent(overview);
        // Added last, so the sort numbers of the entries above stay.
        BookEntryModel children = children().withLocation(10, 0).withParent(couples().withLocation(8, 0).withParent(home));
        BookEntryModel school = school().withLocation(12, 0).withParent(children);
        education().withLocation(14, 0).withParent(school);
        experience().withLocation(4, 4).withParent(tools);
        luxury().withLocation(2, 2).withParent(needs);
    }

    private BookEntryModel overview() {
        return node("overview", "Your settlers", Items.PLAYER_HEAD,
                new HandbookPage.Text("window", "Meet your settlers", """
                        Right-click a settler with an empty hand to open its window. You see what it is doing, its Jobs,
                        its needs and what it carries.

                        Sneak while you do it to talk to the settler.
                        """),
                new HandbookPage.Text("hands", "Lend a hand", """
                        Right-click a settler with food to feed it, or with a piece of cloth to dress it. Anyone can
                        feed a settler. Only a member of the settlement can dress it.

                        A settler without a Job helps out as a Laborer. The Jobs chapter has more on that.
                        """));
    }

    private BookEntryModel day() {
        return node("day", "A settler's day", Items.CLOCK,
                new HandbookPage.Text("hours", "Hours", text("""
                        Settlers get up between %s and %s, work until %s to %s and go to bed between %s and %s.

                        Clerks and Tavern Hosts rise half an hour earlier. The Clerk works until %s, the Tavern Host
                        until %s. Guards never sleep.
                        """,
                        clock(0), clock(Schedule.WINDOW_TICKS),
                        clock(SettlerWork.WORK_END), clock(SettlerWork.WORK_END + Schedule.WINDOW_TICKS),
                        clock(SettlerWork.SLEEP_TIME), clock(SettlerWork.SLEEP_TIME + Schedule.WINDOW_TICKS),
                        clock(ClerkStorage.SHIFT_END), clock(ClerkStorage.TAVERN_SHIFT_END))),
                new HandbookPage.Text("meals", "Morning and evening", text("""
                        In the morning a settler with less than %d food points in its pockets stocks up at a Pantry.

                        After work it drops off its goods and eats its fill. Then it goes to the Tavern, or strolls
                        near its bed.
                        """,
                        CivModConfig.PROVISION_NUTRITION.getDefault())));
    }

    private BookEntryModel needs() {
        return node("needs", "Needs", Items.WRITABLE_BOOK,
                new HandbookPage.Text("tiers", "Need tiers", text("""
                        The better a settler gets, the more it asks for. Its highest working skill sets its tier:

                        - tier 1: skill 1 to %d
                        - tier 2: up to %d
                        - tier 3: up to %d
                        - tier 4: up to %d
                        - tier 5: up to %d
                        """,
                        NeedState.topLevel(1), NeedState.topLevel(2), NeedState.topLevel(3), NeedState.topLevel(4),
                        NeedState.topLevel(NeedState.MAX_TIER))),
                new HandbookPage.Text("asks", "What a tier asks", """
                        A tier keeps all needs below it.

                        - 1: food, fire
                        - 2: bed, food variety, entertainment, Simple Cloth
                        - 3: more entertainment, Medium Cloth, luxury
                        - 4: more variety, more luxury
                        - 5: still more variety, favourite meal, High Cloth, most luxury
                        """),
                new HandbookPage.Text("missing", "Something is missing", """
                        If a need is unmet in the morning, nearby players are told and the settler gets one day of grace.

                        Then it works one tier lower, and one more for each further day, down to tier 1. It keeps its
                        skill and climbs back as soon as the need is met.
                        """),
                new HandbookPage.Text("tab", "The Needs tab", """
                        The Needs tab of a settler's window shows what is met.

                        From tier 2 on settlers also want to feel Guarded, as the Defence chapter explains.

                        A settler with a guard Job skips entertainment and wears armor, not cloth.
                        """));
    }

    private BookEntryModel food() {
        return node("food", "Food", Items.BREAD,
                new HandbookPage.Text("hunger", "Hunger", text("""
                        A settler holds %d food points. Per day awake it loses %s, plus %s per minute of work
                        (default). The Job and the appetite change this.

                        Below %d it eats from its pockets or walks to a Pantry, the Tavern Host's block.
                        """,
                        SettlerFood.MAX, number(CivModConfig.HUNGER_BASE_PER_DAY.getDefault()),
                        number(CivModConfig.HUNGER_PER_WORK_MINUTE.getDefault()), SettlerFood.HUNGRY)),
                new HandbookPage.Text("none", "No food", text("""
                        With nothing to eat in the morning, a hungry settler waits %d hours at a Pantry, then forages
                        all day and brings back %d food points (default). Without a Pantry it leaves at once.

                        A starving settler stops working.
                        """,
                        Schedule.FOOD_WAIT_TICKS / DayClock.HOUR_TICKS, CivModConfig.FORAGING_FOOD.getDefault())),
                new HandbookPage.Text("variety", "Variety", text("""
                        Different foods a settler wants to have eaten (default):

                        - tier 2: %d within %d days
                        - tier 4: %d within %d days
                        - tier 5: %d within %d days

                        It picks what it has not had lately, so stock several kinds.
                        """,
                        FoodVariety.Diet.THREE_FOODS, CivModConfig.FOOD_VARIETY_DAYS.getDefault(),
                        FoodVariety.Diet.FIVE_FOODS, CivModConfig.FOOD_VARIETY_DAYS_5.getDefault(),
                        FoodVariety.Diet.TEN_FOODS, CivModConfig.FOOD_VARIETY_DAYS_10.getDefault())),
                new HandbookPage.Text("favourite", "Favourite meal", """
                        A tier 5 settler also wants its favourite meal now and then.

                        Which meal that is stays a secret until the settler tells you, or happens to eat it.
                        """));
    }

    private BookEntryModel home() {
        return node("home", "Fire and bed", Items.CAMPFIRE,
                new HandbookPage.Text("hearth", "Hearth", text("""
                        A hearth is a fire or a lit campfire inside the settlement, soul fire included. A settler wants
                        one within %d blocks of where it sleeps (default).

                        With no hearth at all, settlers put up a campfire at bedtime.
                        """,
                        CivModConfig.HEARTH_RANGE.getDefault())),
                new HandbookPage.Text("beds", "Beds", """
                        A settler claims a free bed in the settlement by itself. It leaves respawn beds, guest beds and
                        Infirmary beds alone.

                        A bed too far from every hearth stays unused.
                        """),
                new HandbookPage.Text("camp", "Straw or bed", """
                        Without a bed, settlers sleep on straw by the fire. From tier 2 on they want a real bed.

                        To pick a bed yourself, sneak and use the Scroll of Assignment on the settler, then use it on
                        the bed.
                        """));
    }

    private BookEntryModel luxury() {
        LuxuryRules rules = luxuryRules();
        return node("luxury", "Luxury goods", Items.PAINTING,
                new HandbookPage.Text("score", "Luxury goods", text("""
                        From tier 3 on every settler, Guards too, wants a luxury score out of %d (default):

                        - tier 3: %d
                        - tier 4: %d
                        - tier 5: %d

                        A home gives at most %d and possessions at most %d.
                        """,
                        Luxury.MAX, rules.threshold(3), rules.threshold(4), rules.threshold(5), rules.homeCap(), rules.possessionsCap())),
                new HandbookPage.Text("home", "A home", text("""
                        Around the own bed (default), each counts once:

                        - carpet: %d
                        - light: %d
                        - painting or filled item frame: %d
                        - flower: %d
                        - other beds (at most %d): %d
                        """,
                        rules.points(HomePart.CARPET), rules.points(HomePart.LIGHT), rules.points(HomePart.PICTURE),
                        rules.points(HomePart.FLOWER), rules.maxOtherBeds(), rules.points(HomePart.BED_SPACING))),
                new HandbookPage.Text("where", "Where to put it", text("""
                        A square of %d by %d blocks around the foot of the bed counts, from %d below it to %d above.

                        The settler looks when it wakes up. Without an own bed it has no home. A candle counts while lit.
                        """,
                        2 * rules.frame().radius() + 1, 2 * rules.frame().radius() + 1, rules.frame().below(), rules.frame().above())),
                possessionsPage(rules),
                new HandbookPage.Text("supply", "Fetching", """
                        A settler short of its score gets items through its Home Clerk, like a tool: an ornament first,
                        then a book, then food (default), one per group, only as many as it needs.

                        What the store lacks is ordered. Without a Home Clerk, or with Auto supply off, nothing is fetched.
                        """),
                new HandbookPage.Text("lasting", "Running out", text("""
                        In a luxury slot good food lasts %d days and a book %d days (default), then it is gone. An ornament
                        stays.

                        The days are written on the item and only count in a luxury slot.
                        """,
                        rules.possessions().get("good_food").days(), rules.possessions().get("book").days())));
    }

    private HandbookPage.Text possessionsPage(LuxuryRules rules) {
        return new HandbookPage.Text("possessions", "Possessions", text("""
                A settler has three luxury slots on its Inventory tab. Each group counts once (default):

                - cake, golden carrot or pumpkin pie: %d
                - book or written book: %d
                - gold ingot or amethyst shard: %d
                """,
                rules.possessions().get("good_food").points(), rules.possessions().get("book").points(),
                rules.possessions().get("ornament").points()));
    }

    private BookEntryModel couples() {
        return node("couples", "Couples", Items.POPPY,
                new HandbookPage.Text("beds", "Side by side", """
                        Put the beds of a man and a woman next to each other, long sides touching and heads pointing the
                        same way. The two become a couple.

                        Beds end to end or at an angle do not count.
                        """),
                new HandbookPage.Text("partner", "One partner", """
                        A settler has one partner at most, so a third bed in the row changes nothing. Where several
                        pairs could form at once, chance picks.

                        The couple lasts while the beds stay side by side. The Overview tab names the partner.
                        """));
    }

    private BookEntryModel children() {
        ChildRules rules = childRules();
        return node("children", "Children", Items.CAKE,
                new HandbookPage.Text("birth", "Birth", text("""
                        At 06:00 a couple has a child with a %s %% chance (default) if both are in the settlement and miss
                        no need, tools aside, and there is a free bed within %d blocks of either one's bed.

                        The child takes the free bed nearest its mother's.
                        """,
                        number(Math.round(rules.birthChance() * 100.0)), Children.BIRTH_BED_RADIUS_BLOCKS)),
                new HandbookPage.Text("waits", "One at a time", """
                        A parent has no further child, with anyone, until the last one has grown up.

                        A full town has no births. A server can switch them off.
                        """),
                new HandbookPage.Text("childhood", "Childhood", text("""
                        A child grows up after %d mornings (default). A morning counts if the child lives in a settlement
                        and is loaded at 06:00.

                        It takes no Job and never works as a Laborer. When grown, it is a settler like any other.
                        """,
                        rules.childhoodDays())),
                new HandbookPage.Text("safe", "Safe at home", """
                        A child cannot be harmed, dismissed or dressed. It does not forage or spend the evening at
                        the Tavern.

                        It needs food and a hearth, nothing else.
                        """),
                new HandbookPage.Text("day", "A child's day", text("""
                        A child eats and sleeps like a settler. By day it stays near its bed, or goes to school.

                        With no food to be had it waits at the Pantry up to %d hours. Then it goes on to school or its
                        bed; starving, it skips school.

                        Its needs do not count for the visitors of your inn.
                        """,
                        Schedule.FOOD_WAIT_TICKS / DayClock.HOUR_TICKS)),
                new HandbookPage.Text("family", "Family", """
                        A son takes his father's surname, a daughter her mother's. If that parent has none, the other's
                        counts.

                        In a talk it tells where it was born, to whom and in which generation. If a parent dies, its
                        diary says so.
                        """),
                new HandbookPage.Text("trade", "Family trade", text("""
                        A child inherits one talent: %d %% more EXP (default) in the Job that one parent, picked at
                        random, has trained highest.

                        Jobs the parent has given up count too.
                        """,
                        skillRules().talentBonusPercent())));
    }

    private BookEntryModel school() {
        return node("school", "School", ModItems.TEACHERS_DESK.get(),
                new HandbookPage.Text("class", "In class", text("""
                        With a Teacher at a Teacher's Desk, children go to class in the work day. They sit on Cushions
                        within %d blocks of the desk.

                        Until the work day ends, settlers and visitors leave a child's seat alone. If you sit on it, the
                        child looks for another.
                        """,
                        SettlerSchool.SEAT_RADIUS_BLOCKS)),
                new HandbookPage.Text("day", "A school day", """
                        A day counts if the child sat in class, with the Teacher at the desk, for at least half of the work
                        day, and misses neither food nor a hearth in the evening.

                        There is no school while the settlement is not loaded.
                        """));
    }

    private BookEntryModel education() {
        ChildRules.SchoolRoll roll = childRules().schoolRoll();
        return node("education", "Education", Items.BOOK,
                new HandbookPage.Text("levels", "Education", text("""
                        A settler has an education level from 0 to %d, kept for life. Each level gives %d %% more EXP in
                        every Job, so at most %d %%, on top of a talent.

                        The Overview tab shows the level.
                        """,
                        Education.MAX_LEVEL, Education.EXP_PERCENT_PER_LEVEL, Education.MAX_LEVEL * Education.EXP_PERCENT_PER_LEVEL)),
                new HandbookPage.Text("learning", "Learning", text("""
                        After a school day that counts, a child may gain one level.

                        The chance is the Teacher's level x the child's disposition x %s %%, and at least %s %% (default).
                        """,
                        number(roll.percentPerPoint()), number(roll.minPercent()))),
                new HandbookPage.Text("disposition", "Disposition", text("""
                        A child born here has a natural disposition from %d to %d. Parents of a higher need tier tend to
                        have more gifted children.

                        Hold the mouse over the education level to see it.
                        """,
                        Lineage.MIN_DISPOSITION, Lineage.MAX_DISPOSITION)),
                new HandbookPage.Text("recruits", "Recruits", text("""
                        A pilgrim, a converted Villager and a hired visitor arrive with a level from 0 to %d.

                        Your first settlers and those from a spawn egg start at 0.
                        """,
                        Education.MAX_ARRIVAL_LEVEL)));
    }

    private BookEntryModel clothing() {
        return node("clothing", "Clothing", ClothingRules.clothOf(1, EquipmentSlot.CHEST),
                new HandbookPage.Text("cloth", "Cloth", """
                        From tier 2 on a settler wants a cloth helmet, chestplate, leggings and boots. Only a Tailor
                        makes them.

                        - tier 2: Simple Cloth
                        - tiers 3 and 4: Medium Cloth
                        - tier 5: High Cloth

                        Finer cloth always counts.
                        """),
                new HandbookPage.Text("dressing", "Getting dressed", """
                        A settler takes cloth from the collect inventory of its JobBlock, and you can hand it a piece.

                        It also orders what it lacks from a Clerk that serves its JobBlock.
                        """),
                new HandbookPage.Text("wear", "Wear and tear", text("""
                        Cloth loses %s %% of its durability a day, and %s %% a day on a mission (default).

                        Below %d %% the settler asks for a new piece. The old one counts until it falls apart.
                        """,
                        number(CivModConfig.CLOTHING_WEAR_PERCENT.getDefault()),
                        number(CivModConfig.CLOTHING_MISSION_WEAR_PERCENT.getDefault()),
                        ClothingRules.WORN_OUT_PERCENT)));
    }

    private BookEntryModel tools() {
        return node("tools", "Better tools", Items.IRON_PICKAXE,
                new HandbookPage.Text("need", "The tool need", text("""
                        Collecting Jobs with an axe, pickaxe, shovel or hoe ask for a tool that fits the skill in that
                        Job:

                        - %d to %d: stone
                        - %d to %d: iron
                        - %d to %d: enchanted diamond
                        - %d to %d: enchanted netherite
                        """,
                        NeedState.topLevel(1) + 1, NeedState.topLevel(2),
                        NeedState.topLevel(2) + 1, NeedState.topLevel(3),
                        NeedState.topLevel(3) + 1, NeedState.topLevel(4),
                        NeedState.topLevel(4) + 1, NeedState.topLevel(NeedState.MAX_TIER))),
                new HandbookPage.Text("limit", "Not too good", """
                        A settler uses a tool at most one step better than it needs and ignores anything above that. A
                        beginner takes stone at most.

                        Missing the right tool works like any other need, but only lowers that one Job.
                        """),
                new HandbookPage.Text("enchanted", "Enchanted tools", text("""
                        From skill %d a settler orders the plain tool at its Clerk, diamond at first and netherite from
                        skill %d. A producer makes it and an Enchanter enchants it.

                        Without an Enchanter the order stays open and the settler works one step lower.
                        """,
                        NeedState.topLevel(3) + 1, NeedState.topLevel(4) + 1)));
    }

    private BookEntryModel entertainment() {
        EntertainmentRules rules = entertainmentRules();
        SocialRules social = SocialRules.merge(List.of(shippedData("civmod_social/rules.json")));
        BardProfile bard = new BardProfile();
        return node("entertainment", "Entertainment", Items.JUKEBOX,
                new HandbookPage.Text("value", "Entertainment", text("""
                        Entertainment runs from 0 to %s and drops by %s a day. Each point makes a settler work %s %%
                        faster.

                        Tier 2 needs %s, tier 3 and up need %s (default).
                        """,
                        number(EntertainmentRules.MAX), number(rules.decay()), number(rules.speedPerPoint() * 100),
                        number(rules.tier2Threshold()), number(rules.tier3Threshold()))),
                new HandbookPage.Text("sources", "Where it comes from", text("""
                        - an evening at the Tavern
                        - a Bard: +%s by day, +%s in the evening
                        - chats among settlers: +%s each, %d a day
                        - your first talk of the day: +%s

                        These are defaults. A skilled Bard gives more.
                        """,
                        number(bard.roundPoints()), number(bard.stagePoints()), number(social.points()),
                        social.dailyLimit(), number(PlayerTalk.TALK_POINTS))));
    }

    private BookEntryModel tavern() {
        EntertainmentRules rules = entertainmentRules();
        return node("tavern", "The Tavern", ModItems.BEER.get(),
                new HandbookPage.Text("seats", "Seats", text("""
                        A Tavern is a Pantry with a Tavern Host at work and Cushions within %d blocks (default).

                        Between %s and %s, settlers who are not fully entertained take a seat after work.
                        """,
                        rules.tavernRadius(), clock(SettlerWork.WORK_END), clock(ClerkStorage.TAVERN_SHIFT_END))),
                new HandbookPage.Text("evening", "A good evening", text("""
                        A seated guest gets %s Entertainment if at least %d settlers are there, Host included, or a
                        jukebox with a disc is within %d blocks.

                        With both it gets %s (default). Without a seat there is nothing.
                        """,
                        number(rules.tavernPoints()), rules.crowdSize(), rules.jukeboxRadius(),
                        number(rules.tavernPoints() * rules.tavernFactor()))),
                new HandbookPage.Text("beer", "Beer", text("""
                        Put beer into the Pantry. A guest drinks up to %d a night for %s Entertainment each (default),
                        more with a skilled Host.

                        A beer only counts on a good evening. The Brewer makes it.
                        """,
                        rules.drinks().maxPerEvening(), number(rules.drinks().points()))));
    }

    private BookEntryModel past() {
        return node("past", "Their past", Items.MAP,
                new HandbookPage.Text("origin", "Origins", """
                        Every settler has a name and a past: where it comes from, how it grew up and what turned its
                        life around.

                        You learn it by talking: sneak and right-click with an empty hand.
                        """),
                new HandbookPage.Text("stories", "Stories", text("""
                        About one day in %d (default) a settler has a story to tell, shown by a book and quill above
                        its head. Talk to it then to hear part of its past or its favourite meal.

                        At other times you get small talk.
                        """,
                        CivModConfig.SETTLER_STORY_SHARE_ONE_IN.getDefault())));
    }

    private BookEntryModel experience() {
        return node("experience", "Experience", ModItems.EXPERIENCE_NUGGET.get(),
                new HandbookPage.Text("points", "Experience points", """
                        Besides the EXP of its Jobs, a settler collects XP like a player: from mined ore, from
                        catches, from smelting and, for Guards, Knights and Archers, from kills. XP is no level and has
                        no cap.

                        XP repairs a Mending tool on its belt first. What is left goes into the counter that its window
                        shows as "XP".
                        """),
                new HandbookPage.Text("nuggets", "Experience Nuggets", text("""
                        Each time the counter holds a whole Experience Nugget, %d points by default, the settler makes
                        one and carries it to the drop-off with its other goods. The Enchanter pays for books with
                        them.

                        The rest below one Nugget stays in the counter and is lost when the settler dies or is
                        dismissed.

                        Right-click a Nugget to get its points at once. A data pack can name another item for the
                        settlers to hand in.
                        """,
                        XpItemRules.DEFAULT_NUGGET_POINTS)),
                new HandbookPage.Text("kills", "Kill XP", """
                        A Guard, Knight or Archer gets the XP the mob would give a player when its own hit or arrow
                        kills it. Weapons with Mending on its belt are repaired first, armor never.

                        A data pack can set the XP per mob.
                        """));
    }

    private BookEntryModel talent() {
        SkillRules skill = skillRules();
        return node("talent", "Talent and diary", Items.EXPERIENCE_BOTTLE,
                new HandbookPage.Text("talent", "Talent", text("""
                        Its upbringing gives a settler a talent for one or two Jobs and their Specializations: %d %%
                        more EXP there (default). A child born here inherits one instead.

                        The window names it after the first level-up in such a Job. Until then, its stories can hint
                        at it.
                        """,
                        skill.talentBonusPercent())),
                new HandbookPage.Text("diary", "Diary", text("""
                        The Chronicle tab of a settler's window is its diary: how it arrived, what it told you, its
                        talent and more.

                        It holds %d entries. When it is full, old ones make room.
                        """,
                        Chronicle.CAP)),
                new HandbookPage.Text("days", "Counting the days", """
                        The days of the diary count from the founding of the settlement: the day it was founded is Day 1.
                        A grave names the day of the death the same way.

                        A settler keeps counting from its old settlement until another takes it in. Entries already
                        written keep their number. A settler that was never in a settlement shows no number.
                        """),
                new HandbookPage.Text("joined", "Joining a settlement", """
                        When a settler joins a settlement, its diary says how long that settlement has existed: founded
                        today, for 1 day or for some days. The numbers after it then make sense.

                        A hired visitor's entry says it too. A settler from a spawn egg writes it when a settlement
                        takes it in.
                        """));
    }

    private BookEntryModel newSettlers() {
        return node("new_settlers", "New settlers", Blocks.BED.pick(DyeColor.RED),
                waysPage(),
                prayerPage(),
                villagersPage(),
                missionVillagersPage(),
                innPage(innRules()),
                hiringPage(),
                homelessPage());
    }

    private static HandbookPage.Text waysPage() {
        return new HandbookPage.Text("ways", "A growing town", """
                After your first settlers, more can join:

                - by a Priest's prayer
                - as a converted Villager
                - as a hired inn visitor
                - as the child of a couple

                Each of these needs a free bed. By default your town has no size limit.
                """);
    }

    private static HandbookPage.Text prayerPage() {
        return new HandbookPage.Text("priest", "Prayer", """
                A Priest works at the Center Block. Once a day the block glows for an hour.

                A prayer during the glow can succeed. It brings a new settler if there is a free bed and room, and it
                extends the glow by another hour even if nobody comes. A failed prayer ends the glow for the day.
                """);
    }

    private static HandbookPage.Text villagersPage() {
        return new HandbookPage.Text("convert", "Villagers", text("""
                Inside your settlement, use a water bottle on a Villager, then give it bread within %d seconds
                (default items).

                %d minutes later it is your settler. A splash water bottle works too.
                """,
                seconds(VillagerConversion.RECEPTIVE_TICKS),
                VillagerConversion.DURATION_TICKS / SharedConstants.TICKS_PER_MINUTE));
    }

    private static HandbookPage.Text missionVillagersPage() {
        return new HandbookPage.Text("missions", "Villagers from afar", """
                Some Adventurer missions bring Villagers home. Convert them the same way.

                Unless it is a nitwit, such a Villager arrives with skill, up to the mission's level. Others
                start at level 1.
                """);
    }

    private static HandbookPage.Text innPage(InnRules inn) {
        return new HandbookPage.Text("inn", "An inn", text("""
                Bind beds to a Pantry with the scroll to open an inn. While the Tavern Host works, visitors may
                come and stay %d to %d days (default).

                The better your settlers' needs are met, the more visitors come.
                """,
                inn.minStayDays(), inn.maxStayDays()));
    }

    private static HandbookPage.Text hiringPage() {
        return new HandbookPage.Text("hire", "Hiring", """
                Talk to a visitor to hear its trade and price. Right-click it with the price to hire it. Only a member of the
                settlement can.

                The free bed it needs cannot be a guest bed. The more skilled the visitor, the more it asks.
                """);
    }

    private static HandbookPage.Text homelessPage() {
        return new HandbookPage.Text("homeless", "Homeless", text("""
                A settler without a settlement joins one with a JobBlock within %d blocks. You can also dismiss
                it in its window.

                A Settler Spawn Egg from the creative inventory places such a settler.
                """,
                (int) Settler.HOMELESS_JOIN_DISTANCE));
    }
}
