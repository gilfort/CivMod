package com.gilfort.civmod.datagen.handbook;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import com.gilfort.civmod.CivMod;
import com.gilfort.civmod.block.JobBlockSettlers;
import com.gilfort.civmod.entertainment.EntertainmentRules;
import com.gilfort.civmod.luxury.LuxuryRules;
import com.gilfort.civmod.inn.InnRules;
import com.gilfort.civmod.job.JobBalancing;
import com.gilfort.civmod.job.SkillRules;
import com.gilfort.civmod.npc.ChildRules;
import com.gilfort.civmod.settlement.DayClock;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.klikli_dev.modonomicon.api.datagen.CategoryProvider;
import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;

import net.minecraft.SharedConstants;
import net.minecraft.world.level.ItemLike;

/**
 * One chapter of the Handbook: a map of nodes. A chapter is a subclass with a file of its own; {@link HandbookBook} puts
 * it into the book.
 * <p>
 * Entry ids are saved with the player's reading progress, so they stay as they are once released.
 */
abstract class HandbookChapter extends CategoryProvider {

    /** Day time 0 is this hour of the clock. */
    private static final int FIRST_HOUR = 6;
    private static final long HOURS_PER_DAY = DayClock.DAY_TICKS / DayClock.HOUR_TICKS;
    private static final long MINUTES_PER_HOUR = 60;

    HandbookChapter(HandbookBook book) {
        super(book);
    }

    /**
     * Adds one node with its pages to the map. Place it with {@code withLocation} and connect it with
     * {@code withParent} on the returned entry; a parent is also the node's lock.
     *
     * @param id    the entry id inside this chapter
     * @param name  the shown name
     * @param icon  the item drawn on the node
     * @param pages the pages in reading order
     * @return the entry
     */
    final BookEntryModel node(String id, String name, ItemLike icon, HandbookPage... pages) {
        return new HandbookEntry(this, new HandbookEntry.Node(id, name, icon), List.of(pages)).generate();
    }

    /**
     * A page text with numbers from the code in it. Take them from constants and from the {@code getDefault()} of a
     * config value (configs are not loaded in a data run), and call a value a server or datapack can change a default.
     *
     * @param template the text with {@link java.util.Formatter} placeholders
     * @param values   the numbers
     * @return the text, with a decimal point on every machine
     */
    static String text(String template, Object... values) {
        return String.format(Locale.ROOT, template, values);
    }

    /**
     * A data file CivMod ships, for the numbers a datapack can change. A data run loads no data packs, so the file is
     * read directly.
     *
     * @param path the path under {@code data/civmod/}
     * @return its content
     */
    static JsonElement shippedData(String path) {
        try (InputStream stream = CivMod.class.getResourceAsStream("/data/civmod/" + path)) {
            if (stream == null) {
                throw new IllegalStateException("CivMod ships no data file " + path);
            }
            return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read the data file " + path, e);
        }
    }

    /**
     * A day time as the clock shows it. A negative day time lies before the first hour, one past the end of the day
     * wraps around to the next morning.
     *
     * @param dayTime ticks since the start of the day (0 = 06:00)
     * @return the time, such as "18:30"
     */
    static String clock(long dayTime) {
        long hour = Math.floorMod(FIRST_HOUR + Math.floorDiv(dayTime, DayClock.HOUR_TICKS), HOURS_PER_DAY);
        long minute = Math.floorMod(dayTime, DayClock.HOUR_TICKS) * MINUTES_PER_HOUR / DayClock.HOUR_TICKS;
        return text("%02d:%02d", hour, minute);
    }

    /**
     * The settlers a JobBlock holds in its Base Job on each level, read from the shipped file with the codec of the
     * game.
     *
     * @param baseJob the Base Job's name, such as {@code clerk}
     * @return the number per JobBlock level, the first for level 1
     */
    static List<Integer> settlersPerLevel(String baseJob) {
        return JobBlockSettlers.merge(List.of(shippedData("civmod_job_blocks/" + baseJob + ".json")))
                .orElseThrow(() -> new IllegalStateException("CivMod ships no settlers list for " + baseJob));
    }

    /**
     * @param share a share, 0.25 for a quarter
     * @return the share in whole percent, 25
     */
    static long percent(double share) {
        return Math.round(share * 100);
    }

    /**
     * @param share a share below a few percent, where whole percent would round to nothing
     * @return the share in percent with one decimal, such as "0.3"
     */
    static String percentWithDecimal(double share) {
        return text("%.1f", share * 100);
    }

    /**
     * @param ticks game ticks
     * @return the whole seconds they take
     */
    static long seconds(long ticks) {
        return ticks / SharedConstants.TICKS_PER_SECOND;
    }

    /**
     * @param value a number
     * @return the number without needless decimals: 8 instead of 8.0
     */
    static String number(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    /**
     * @param job a Job's name, such as {@code archer}
     * @return the numbers its shipped job file sets
     */
    static JobBalancing jobBalancing(String job) {
        return JobBalancing.merge(List.of(shippedData("civmod_jobs/" + job + ".json")));
    }

    /**
     * @return the skill rules CivMod ships
     */
    static SkillRules skillRules() {
        return SkillRules.merge(List.of(shippedData("civmod_skill/levels.json")));
    }

    /**
     * @return the inn rules CivMod ships
     */
    static InnRules innRules() {
        return InnRules.merge(List.of(shippedData("civmod_inn/rules.json")));
    }

    /**
     * @return the children rules CivMod ships
     */
    static ChildRules childRules() {
        return ChildRules.merge(List.of(shippedData("civmod_children/rules.json")));
    }

    /**
     * @return the entertainment rules CivMod ships
     */
    static EntertainmentRules entertainmentRules() {
        return EntertainmentRules.merge(List.of(shippedData("civmod_entertainment/rules.json")));
    }

    /**
     * @return the luxury rules CivMod ships
     */
    static LuxuryRules luxuryRules() {
        return LuxuryRules.merge(List.of(shippedData("civmod_luxury/rules.json")));
    }
}
