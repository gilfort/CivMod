package com.gilfort.civmod.datagen.handbook;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.config.CivModConfig;
import com.gilfort.civmod.registry.ModItems;
import com.gilfort.civmod.settlement.SettlementManager;
import com.gilfort.civmod.settlement.SettlementRules;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;
import com.klikli_dev.modonomicon.api.datagen.book.BookIconModel;

import net.minecraft.world.item.Items;

/** Getting Started: what CivMod is, founding a settlement, giving settlers their Jobs. */
final class GettingStartedChapter extends HandbookChapter {

    private BookEntryModel lastEntry;

    GettingStartedChapter(HandbookBook book) {
        super(book);
    }

    @Override
    public String categoryId() {
        return "getting_started";
    }

    @Override
    protected String categoryName() {
        return "Getting Started";
    }

    @Override
    protected BookIconModel categoryIcon() {
        return BookIconModel.create(ModItems.HUMAN_CENTER_BLOCK.get());
    }

    /** The entry that opens the other chapters once read. Known after {@link #generate}. */
    BookEntryModel lastEntry() {
        return lastEntry;
    }

    @Override
    protected void generateEntries() {
        BookEntryModel about = about().withLocation(0, 0);
        BookEntryModel found = foundSettlement().withLocation(2, 0).withParent(about);
        lastEntry = assignSettlers().withLocation(4, 0).withParent(found);
        ownership().withLocation(6, 0).withParent(lastEntry);
    }

    private BookEntryModel about() {
        return node("about", "What is CivMod?", Items.BOOK,
                new HandbookPage.Text("settlement", "A town of your own", """
                        With CivMod you found a settlement, and settlers come to live and work in it.

                        You decide who does what. Work happens at JobBlocks: you place one, give a settler a Job there,
                        and the settler gets going.
                        """),
                new HandbookPage.Text("settlers", "What settlers do", """
                        They chop, mine, fish and farm. They craft and smelt, carry goods around, guard the town and
                        leave on missions.

                        They also eat and sleep, get better at their work, and want more comfort as they improve.
                        """),
                new HandbookPage.Text("reading", "Reading this book", """
                        An entry opens once you have read the one before it.

                        Know CivMod already? Shift-click the button at the side of the book that marks entries as viewed,
                        and everything opens at once.

                        Lost the book? Craft a new one from a book and your Scroll of Assignment. You keep the scroll.
                        """));
    }

    private BookEntryModel foundSettlement() {
        return node("found_settlement", "Found a settlement", ModItems.HUMAN_CENTER_BLOCK.get(),
                new HandbookPage.Text("center", "The Center Block", """
                        Only a Center Block founds a settlement. Craft one and place it where your town should be.

                        You need a Scroll of Assignment for the recipe. It stays in the crafting grid, so you keep it.
                        """),
                new HandbookPage.Recipes("recipes", CivMod.id("scroll_of_assignment"), CivMod.id("human_center_block")),
                new HandbookPage.Text("arrival", "The first settlers", text("""
                        About %d seconds after you found the settlement, its first settlers arrive. There are %d of
                        them by default. They choose a name for their new home.
                        """,
                        seconds(SettlementManager.SETTLER_DELAY_TICKS),
                        CivModConfig.STARTING_SETTLERS.getDefault())),
                new HandbookPage.Text("connect", "Connecting JobBlocks", text("""
                        A JobBlock works only when it is connected. It connects when it stands close enough to a block
                        that already is:

                        - Center Block: %d blocks
                        - other JobBlocks: %d blocks per level

                        Height does not matter. A block out of reach waits until the chain gets there.
                        """,
                        SettlementRules.CENTER_JOIN_RADIUS,
                        SettlementRules.JOIN_RADIUS_PER_LEVEL)),
                new HandbookPage.Text("lantern", "Settlement Lantern", text("""
                        A connected Settlement Lantern carries the connection %d blocks further (default). Use it to
                        cross a gap where you need no JobBlock.

                        Monsters do not spawn naturally within %d blocks of it (default).
                        """,
                        CivModConfig.LANTERN_JOIN_RADIUS.getDefault(),
                        CivModConfig.LANTERN_SPAWN_PROTECTION_RADIUS.getDefault())),
                new HandbookPage.Text("distance", "Neighbours", text("""
                        A settlement has one Center Block. To found a second settlement, go more than %d blocks from the
                        first Center Block, and more than %d blocks per level from its other JobBlocks.
                        """,
                        SettlementRules.CENTER_EXCLUSION_RADIUS,
                        SettlementRules.EXCLUSION_RADIUS_PER_LEVEL)),
                new HandbookPage.Text("lost", "Losing the Center Block", text("""
                        Without its Center Block nothing in the settlement is connected, so work stops.

                        A member of the settlement can place one again nearby within %d days. Otherwise the settlement
                        dissolves and its settlers are homeless.
                        """,
                        SettlementRules.CENTERLESS_DAYS)));
    }

    private BookEntryModel ownership() {
        return node("ownership", "Who manages a settlement", Items.NAME_TAG,
                new HandbookPage.Text("members", "Members", """
                        The player who places the Center Block is the settlement's founder. The founder and everyone in
                        the founder's team manage the settlement. They are its members.

                        A team is a vanilla scoreboard team, or an FTB Teams team when that mod is installed. A founder
                        in no team manages alone. Operators manage every settlement.

                        The settlement follows its founder into a new team.
                        """),
                new HandbookPage.Text("strangers", "Strangers", """
                        Every other player is a stranger. A stranger can open every window of the settlement and read
                        everything. "Managed by" and the founder's name stand above the window, and everything that
                        would change something is greyed out.

                        A stranger can feed, heal and talk to the settlers, and bring a dead settler back.
                        """),
                new HandbookPage.Text("refused", "What a stranger cannot do", """
                        - take items out of stores or put items in
                        - give out Jobs, move or dismiss settlers
                        - change patterns, fuel, stock rules and orders
                        - upgrade a block, use a Ledger, a Crafting Upgrade or a Scroll of Assignment
                        - dress a settler, hand a Delivery Slip to a Clerk or hire a visitor
                        - rename or recolour the settlement

                        A message says whose settlement it is.
                        """),
                new HandbookPage.Text("protection", "What is protected", """
                        A stranger cannot break the Center Block, JobBlocks, Settlement Lanterns or the Gravestone of a
                        settler of the settlement.

                        A stranger cannot place a JobBlock in reach of the settlement or anywhere in its neighbour zone,
                        and cannot place a Center Block to bring a settlement back. Elsewhere a stranger can found a
                        settlement of their own.

                        Every other block is up to you.
                        """),
                new HandbookPage.Text("limits", "What it does not cover", """
                        Only what a player does at the blocks themselves is stopped. Explosions, a removed support block,
                        hoppers and pipes are left to a claim mod. So are your chests, beds and other buildings.

                        Machines and fake players of other mods are not stopped either, so your automation keeps working.

                        A settlement without a founder, placed by a command or a structure, is open to everyone.
                        """),
                new HandbookPage.Text("founder", "Passing it on", """
                        A player cannot hand a settlement over. An operator can name a new founder with the command
                        /civmod settlement founder, standing inside the settlement. The new founder's team manages it
                        from then on.
                        """));
    }

    private BookEntryModel assignSettlers() {
        return node("assign_settlers", "Assign settlers", ModItems.SCROLL_OF_ASSIGNMENT.get(),
                new HandbookPage.Text("assign", "Give out a Job", """
                        Place a JobBlock within reach of your Center Block, a Lumberjack Block for example.

                        Sneak and use the Scroll of Assignment on the JobBlock. Then use the scroll on a settler and
                        pick the Job in the window.
                        """),
                new HandbookPage.Text("trouble", "If it does not work", """
                        The JobBlock has to be connected, and the settler has to belong to the same settlement.

                        If every place of a Job is taken, you choose whom to replace.

                        Open the JobBlock to see what a settler is missing, a tool for example.
                        """),
                new HandbookPage.Text("clear", "Clearing the scroll", """
                        The scroll stays bound, so you can assign several settlers one after the other.

                        Sneak and use it on the air to clear it.
                        """));
    }
}
