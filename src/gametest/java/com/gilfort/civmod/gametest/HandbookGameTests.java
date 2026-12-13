package com.gilfort.civmod.gametest;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IllegalFormatException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.compat.modonomicon.HandbookStack;
import com.gilfort.civmod.enchanting.BookPrice;
import com.gilfort.civmod.item.XpItemRules;
import com.gilfort.civmod.job.EnchantPieceNumbers;
import com.gilfort.civmod.job.EnchanterNumbers;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.klikli_dev.modonomicon.book.Book;
import com.klikli_dev.modonomicon.book.BookCategory;
import com.klikli_dev.modonomicon.book.entries.BookEntry;
import com.klikli_dev.modonomicon.book.entries.CategoryLinkBookEntry;
import com.klikli_dev.modonomicon.book.error.BookErrorManager;
import com.klikli_dev.modonomicon.bookstate.BookServices;
import com.klikli_dev.modonomicon.data.BookDataManager;
import com.klikli_dev.modonomicon.networking.ClickResearchProgressButtonMessage;
import com.klikli_dev.modonomicon.research.ResearchServices;

import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

/**
 * GameTests for the Settler's Handbook (vault {@code Systems/Handbook.md}), a Modonomicon book that
 * {@code runData} generates.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class HandbookGameTests {

    private static final List<String> GETTING_STARTED =
            List.of("getting_started/about", "getting_started/found_settlement", "getting_started/assign_settlers");
    /** The chapter ids with their shown names, in the order of the tabs. */
    private static final List<List<String>> CHAPTERS = List.of(
            List.of("getting_started", "Getting Started"),
            List.of("settlers", "Settlers"),
            List.of("jobs", "Jobs"),
            List.of("logistics", "Logistics"),
            List.of("defence", "Defence"));

    private HandbookGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> helper.register(
                ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("handbook_loads")), HandbookGameTests::loads));
        event.register(Registries.TEST_FUNCTION, helper -> helper.register(
                ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("handbook_opens_in_order")), HandbookGameTests::opensInOrder));
        event.register(Registries.TEST_FUNCTION, helper -> helper.register(
                ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("handbook_chapters_open_together")),
                HandbookGameTests::chaptersOpenTogether));
        event.register(Registries.TEST_FUNCTION, helper -> helper.register(
                ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("handbook_jobs_map_jumps")), HandbookGameTests::jobsMapJumps));
        event.register(Registries.TEST_FUNCTION, helper -> helper.register(
                ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("handbook_mark_all_opens_everything")),
                HandbookGameTests::markAllOpensEverything));
        event.register(Registries.TEST_FUNCTION, helper -> helper.register(
                ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("handbook_enchanter_numbers")),
                HandbookGameTests::enchanterNumbers));
    }

    /** The server's copy of the book, built as it is when a player joins (no test player triggers that). */
    private static Book handbook(GameTestHelper helper) {
        BookDataManager.get().tryBuildBooks(helper.getLevel());
        Book book = BookDataManager.get().getBook(CivMod.id(HandbookStack.BOOK_ID));
        helper.assertTrue(book != null, "The handbook loaded from data");
        return book;
    }

    /** The book loads without errors, with its five chapters in tab order and the entries of Getting Started. */
    private static void loads(GameTestHelper helper) {
        Book book = handbook(helper);
        helper.assertFalse(BookErrorManager.get().hasErrors(book.getId()),
                "Book errors: " + BookErrorManager.get().getErrors(book.getId()));
        JsonObject texts = bookTexts();
        helper.assertValueEqual(texts.get(book.getName()).getAsString(), "The Settler's Handbook", "book name");
        helper.assertValueEqual(book.getCategoriesSorted().stream()
                        .map(chapter -> List.of(chapter.getId().getPath(), texts.get(chapter.getName()).getAsString()))
                        .toList(), CHAPTERS, "chapters in tab order");
        book.getCategories().values().forEach(chapter -> {
            helper.assertFalse(chapter.getEntries().isEmpty(), "Chapter " + chapter.getId() + " has an entry");
            long spots = chapter.getEntries().values().stream().map(entry -> List.of(entry.getX(), entry.getY())).distinct().count();
            helper.assertValueEqual(spots, (long) chapter.getEntries().size(), "own map spot per entry of " + chapter.getId());
        });
        GETTING_STARTED.forEach(entry -> helper.assertTrue(book.getEntry(CivMod.id(entry)) != null, "Entry " + entry + " loaded"));
        // The client runs String.format on every value (I18n.get), so a lone % would show as "Format error: ...".
        List<String> unformattable = new ArrayList<>();
        for (Map.Entry<String, JsonElement> text : texts.entrySet()) {
            try {
                String ignored = String.format(Locale.ROOT, text.getValue().getAsString());
            } catch (IllegalFormatException e) {
                unformattable.add(text.getKey());
            }
        }
        helper.assertTrue(unformattable.isEmpty(), "Texts a client cannot format (a literal % must be %%): " + unformattable);
        // The example addon adds an entry the way docs/api/handbook.md describes.
        BookEntry addonEntry = book.getEntry(CivMod.id("jobs/civmod_example_scout"));
        helper.assertTrue(addonEntry != null && addonEntry.getCategoryId().equals(CivMod.id("jobs"))
                && addonEntry.getParents().stream().anyMatch(parent -> parent.getEntryId().equals(CivMod.id("jobs/adventurer"))),
                "The example addon's entry loaded into the Jobs chapter under the Adventurer");
        helper.succeed();
    }

    /** Only the first entry is open at the start; reading an entry opens the next one and no further. */
    private static void opensInOrder(GameTestHelper helper) {
        Book book = handbook(helper);
        List<BookEntry> entries = GETTING_STARTED.stream().map(id -> book.getEntry(CivMod.id(id))).toList();
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(new Vec3(1, 2, 1)));
        try {
            assertOpen(helper, player, entries, 1);
            for (int read = 0; read < entries.size() - 1; read++) {
                ResearchServices.hooks().onEntryViewedOnce(player, entries.get(read).getId());
                assertOpen(helper, player, entries, read + 2);
            }
        } finally {
            TestPlayers.remove(player);
        }
        helper.succeed();
    }

    /** The other four chapters are shut until the last entry of Getting Started is read, then all open at once. */
    private static void chaptersOpenTogether(GameTestHelper helper) {
        Book book = handbook(helper);
        List<BookCategory> later = CHAPTERS.stream().skip(1)
                .map(chapter -> book.getCategory(CivMod.id(chapter.getFirst()))).toList();
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(new Vec3(1, 2, 1)));
        try {
            for (String entry : GETTING_STARTED) {
                later.forEach(chapter -> helper.assertFalse(BookServices.visibility().isVisible(player, chapter),
                        "Chapter " + chapter.getId() + " is shut before " + entry + " is read"));
                ResearchServices.hooks().onEntryViewedOnce(player, CivMod.id(entry));
            }
            later.forEach(chapter -> helper.assertTrue(BookServices.visibility().isVisible(player, chapter),
                    "Chapter " + chapter.getId() + " is open"));
        } finally {
            TestPlayers.remove(player);
        }
        helper.succeed();
    }

    /** The Jobs map starts at its core node; reading it opens the jump nodes to Logistics and Defence. */
    private static void jobsMapJumps(GameTestHelper helper) {
        Book book = handbook(helper);
        BookEntry core = book.getEntry(CivMod.id("jobs/basics"));
        helper.assertTrue(core != null && core.getParents().isEmpty(), "The Jobs map starts at its core node");
        List<BookEntry> jumps = Stream.of("logistics", "defence").map(chapter -> {
            BookEntry jump = book.getEntry(CivMod.id("jobs/to_" + chapter));
            helper.assertTrue(jump instanceof CategoryLinkBookEntry link && link.categoryToOpenId().equals(CivMod.id(chapter)),
                    "A node of the Jobs map jumps to " + chapter);
            return jump;
        }).toList();
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(new Vec3(1, 2, 1)));
        try {
            GETTING_STARTED.forEach(entry -> ResearchServices.hooks().onEntryViewedOnce(player, CivMod.id(entry)));
            helper.assertTrue(BookServices.visibility().isVisible(player, core), "The core node is open with its chapter");
            jumps.forEach(jump -> helper.assertFalse(BookServices.visibility().isVisible(player, jump),
                    jump.getId() + " is shut before the core node is read"));
            ResearchServices.hooks().onEntryViewedOnce(player, core.getId());
            jumps.forEach(jump -> helper.assertTrue(BookServices.visibility().isVisible(player, jump), jump.getId() + " is open"));
        } finally {
            TestPlayers.remove(player);
        }
        helper.succeed();
    }

    /** Modonomicon's button, Shift-clicked, marks every entry as viewed. Reading is the only lock, so all opens. */
    private static void markAllOpensEverything(GameTestHelper helper) {
        Book book = handbook(helper);
        ServerPlayer player = TestPlayers.add(helper, helper.absoluteVec(new Vec3(1, 2, 1)));
        try {
            new ClickResearchProgressButtonMessage(book.getId(), true).onServerReceived(helper.getLevel().getServer(), player);
            book.getCategories().values().forEach(chapter -> helper.assertTrue(
                    BookServices.visibility().isVisible(player, chapter), "Chapter " + chapter.getId() + " is open"));
            book.getEntries().values().forEach(entry -> helper.assertTrue(
                    BookServices.visibility().isVisible(player, entry), "Entry " + entry.getId() + " is open"));
        } finally {
            TestPlayers.remove(player);
        }
        helper.succeed();
    }

    /**
     * The Enchanter hangs under the Craftsperson on the Jobs map and the Settlers chapter has the XP note; their numbers are
     * the ones the code holds, so a changed default would fail here until the pages are generated again.
     */
    private static void enchanterNumbers(GameTestHelper helper) {
        Book book = handbook(helper);
        BookEntry enchanter = book.getEntry(CivMod.id("jobs/enchanter"));
        helper.assertTrue(enchanter != null && enchanter.getCategoryId().equals(CivMod.id("jobs"))
                && enchanter.getParents().stream().anyMatch(parent -> parent.getEntryId().equals(CivMod.id("jobs/craftsperson"))),
                "The Enchanter is on the Jobs map under the Craftsperson");
        helper.assertTrue(book.getEntry(CivMod.id("settlers/experience")) != null, "The Settlers chapter has the XP note");
        JsonObject texts = bookTexts();
        int topPrice = BookPrice.points(30);
        String price = text(texts, "jobs.enchanter.price");
        helper.assertTrue(price.contains(topPrice + " points, which is " + Math.ceilDiv(topPrice, XpItemRules.DEFAULT_NUGGET_POINTS)
                + " Experience Nuggets of " + XpItemRules.DEFAULT_NUGGET_POINTS), "The price page states the price of a level 30 book: " + price);
        helper.assertTrue(price.contains(BookPrice.CHANCE_PERCENT + " % chance"), "The price page states the chance: " + price);
        String books = text(texts, "jobs.enchanter.books");
        helper.assertTrue(books.contains("holds " + EnchanterNumbers.currentBookCap() + " enchanted books"),
                "The books page states the book cap: " + books);
        String pieces = text(texts, "jobs.enchanter.pieces");
        helper.assertTrue(pieces.contains("skill / " + EnchantPieceNumbers.TIER_FOUR_DIVISOR + " for")
                && pieces.contains("skill / " + EnchantPieceNumbers.TIER_FIVE_DIVISOR + " for"),
                "The pieces page states how many books a piece gets: " + pieces);
        helper.assertTrue(text(texts, "settlers.experience.nuggets").contains(XpItemRules.DEFAULT_NUGGET_POINTS + " points by default"),
                "The XP note states the points of a Nugget");
        helper.succeed();
    }

    /** The text of a page as a player reads it: line breaks folded into spaces, so a wrapped sentence reads as one, and %% as %. */
    private static String text(JsonObject texts, String pagePath) {
        return texts.get("book.civmod.handbook." + pagePath + ".text").getAsString().replace("%%", "%").replaceAll("\\s+", " ");
    }

    private static void assertOpen(GameTestHelper helper, ServerPlayer player, List<BookEntry> entries, int open) {
        for (int i = 0; i < entries.size(); i++) {
            helper.assertValueEqual(BookServices.visibility().isVisible(player, entries.get(i)), i < open,
                    "entry " + entries.get(i).getId() + " open with " + open + " open entries expected");
        }
    }

    /** The generated language file: it has a namespace of its own, which only a client loads. */
    private static JsonObject bookTexts() {
        try (InputStream stream = CivMod.class.getResourceAsStream("/assets/civmod_handbook/lang/en_us.json")) {
            if (stream == null) {
                throw new IllegalStateException("The handbook's language file is missing; run ./gradlew runData");
            }
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                return JsonParser.parseReader(reader).getAsJsonObject();
            }
        } catch (IOException e) {
            throw new IllegalStateException("The handbook's language file cannot be read", e);
        }
    }
}
