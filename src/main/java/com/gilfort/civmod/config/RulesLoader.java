package com.gilfort.civmod.config;

import java.io.Reader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import com.gilfort.civmod.CivMod;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import net.minecraft.resources.FileToIdConverter;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

/**
 * The reload listener of a datapack rules file: reads {@code rules.json} (or the name given with {@link #reading}) from the folder of
 * every pack, in pack order, merges the files and hands the result to the owner. A file that cannot be read is logged and left out; rules that do not merge
 * fall back to the owner's fallback values, logged.
 *
 * @param <T> the merged rules
 */
public final class RulesLoader<T> extends SimplePreparableReloadListener<T> {

    private static final String DEFAULT_FILE_NAME = "rules";

    private final FileToIdConverter files;
    private final String what;
    private final Function<List<JsonElement>, T> merge;
    private final T fallback;
    private final Consumer<T> apply;
    private final String fileName;

    /**
     * @param files    the folder of the files, for example {@code FileToIdConverter.json("civmod_xp_items")}
     * @param what     what the files hold, for the log ("XP item rules")
     * @param merge    merges the parsed files in order, later values override; may throw on invalid data
     * @param fallback the rules used when the files do not merge
     * @param apply    takes the merged rules into use
     */
    public RulesLoader(FileToIdConverter files, String what, Function<List<JsonElement>, T> merge, T fallback, Consumer<T> apply) {
        this(files, what, merge, fallback, apply, DEFAULT_FILE_NAME);
    }

    private RulesLoader(FileToIdConverter files, String what, Function<List<JsonElement>, T> merge, T fallback, Consumer<T> apply,
            String fileName) {
        this.fileName = fileName;
        this.files = files;
        this.what = what;
        this.merge = merge;
        this.fallback = fallback;
        this.apply = apply;
    }

    /**
     * For a folder that holds the files of several kinds of rules.
     *
     * @param name the file name without {@code .json}
     * @return this loader reading the files of that name
     */
    public RulesLoader<T> reading(String name) {
        return new RulesLoader<>(files, what, merge, fallback, apply, name);
    }

    @Override
    protected T prepare(ResourceManager manager, ProfilerFiller profiler) {
        List<JsonElement> parsed = new ArrayList<>();
        files.listMatchingResourceStacks(manager).entrySet().stream()
                .filter(entry -> files.fileToId(entry.getKey()).getPath().equals(fileName))
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    for (Resource resource : entry.getValue()) {
                        try (Reader reader = resource.openAsReader()) {
                            parsed.add(JsonParser.parseReader(reader));
                        } catch (Exception e) {
                            CivMod.LOGGER.error("Failed to read {} {} from pack {}", what, entry.getKey(), resource.sourcePackId(), e);
                        }
                    }
                });
        try {
            return merge.apply(parsed);
        } catch (Exception e) {
            CivMod.LOGGER.error("Invalid {}, using the fallback values", what, e);
            return fallback;
        }
    }

    @Override
    protected void apply(T prepared, ResourceManager manager, ProfilerFiller profiler) {
        apply.accept(prepared);
    }
}
