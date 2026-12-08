package com.gilfort.civmod.gametest;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.gilfort.civmod.CivMod;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.klikli_dev.modonomicon.book.Book;
import com.klikli_dev.modonomicon.book.entries.BookEntry;
import com.klikli_dev.modonomicon.book.error.BookErrorManager;
import com.klikli_dev.modonomicon.bookstate.BookServices;
import com.klikli_dev.modonomicon.data.BookDataManager;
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

    private HandbookGameTests() {
    }

    @SubscribeEvent
    static void onRegister(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> helper.register(
                ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("handbook_loads")), HandbookGameTests::loads));
        event.register(Registries.TEST_FUNCTION, helper -> helper.register(
                ResourceKey.create(Registries.TEST_FUNCTION, CivMod.id("handbook_opens_in_order")), HandbookGameTests::opensInOrder));
    }

    /** The server's copy of the book, built as it is when a player joins (no test player triggers that). */
    private static Book handbook(GameTestHelper helper) {
        BookDataManager.get().tryBuildBooks(helper.getLevel());
        Book book = BookDataManager.get().getBook(CivMod.id("handbook"));
        helper.assertTrue(book != null, "The handbook loaded from data");
        return book;
    }

    /** The book loads without errors, with Getting Started and its three entries; the texts have the names. */
    private static void loads(GameTestHelper helper) {
        Book book = handbook(helper);
        helper.assertFalse(BookErrorManager.get().hasErrors(book.getId()),
                "Book errors: " + BookErrorManager.get().getErrors(book.getId()));
        helper.assertTrue(book.getCategory(CivMod.id("getting_started")) != null, "The Getting Started chapter loaded");
        GETTING_STARTED.forEach(entry -> helper.assertTrue(book.getEntry(CivMod.id(entry)) != null, "Entry " + entry + " loaded"));

        JsonObject texts = bookTexts();
        helper.assertValueEqual(texts.get(book.getName()).getAsString(), "The Settler's Handbook", "book name");
        helper.assertValueEqual(texts.get(book.getCategory(CivMod.id("getting_started")).getName()).getAsString(),
                "Getting Started", "chapter name");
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
