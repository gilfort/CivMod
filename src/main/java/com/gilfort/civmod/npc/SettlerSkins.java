package com.gilfort.civmod.npc;

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

import com.gilfort.civmod.CivMod;

import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.AddServerReloadListenersEvent;

/**
 * The skin pool of settlers (vault {@code Systems/Look.md}): one datapack file per skin ({@link SkinEntry}). The pool is server
 * data. A client only gets the id of the skin to show and finds the texture by it ({@link #texture}), in the layout of the
 * vanilla villager.
 */
@EventBusSubscriber(modid = CivMod.MOD_ID)
public final class SettlerSkins extends SimpleJsonResourceReloadListener<SkinEntry> {

    /** Reload listener id. */
    public static final Identifier ID = CivMod.id("skins");
    /** Shown in place of a skin that has no entry. */
    public static final Identifier BASE = CivMod.id("plains");

    /** Sorted, so a draw with the same random source takes the same skin. */
    private static SortedMap<Identifier, SkinEntry> pool = new TreeMap<>();
    private static final Set<String> warned = new HashSet<>();
    private static int version;

    private SettlerSkins() {
        super(SkinEntry.CODEC, FileToIdConverter.json("civmod_skins"));
    }

    @SubscribeEvent
    static void onAddReloadListeners(AddServerReloadListenersEvent event) {
        event.addListener(ID, new SettlerSkins());
    }

    @Override
    protected void apply(Map<Identifier, SkinEntry> prepared, ResourceManager manager, ProfilerFiller profiler) {
        pool = new TreeMap<>(prepared);
        warned.clear();
        version++;
        CivMod.LOGGER.info("Loaded {} settler skin(s)", pool.size());
    }

    /**
     * @param skin a skin id
     * @return its entry, empty if no pack defines it
     */
    public static Optional<SkinEntry> entry(Identifier skin) {
        return Optional.ofNullable(pool.get(skin));
    }

    static SortedMap<Identifier, SkinEntry> pool() {
        return pool;
    }

    /** Rises with every reload of the pool, so an entity knows when to look at its skin again. */
    static int version() {
        return version;
    }

    /**
     * @param stored the skin id an entity saves
     * @return the id to show: the stored one, or {@link #BASE} while no pack defines it, with a log line the first time
     */
    static Identifier shown(Identifier stored) {
        if (pool.containsKey(stored)) {
            return stored;
        }
        warnOnce("missing " + stored, "No pack defines the skin " + stored + "; settlers that have it show " + BASE);
        return BASE;
    }

    /** Logs a problem of the pool once until the next reload. */
    static void warnOnce(String key, String message) {
        if (warned.add(key)) {
            CivMod.LOGGER.warn(message);
        }
    }

    /**
     * @param skin a skin id
     * @return the texture file of the skin
     */
    public static Identifier texture(Identifier skin) {
        return skin.withPath(path -> "textures/entity/settler/" + path + ".png");
    }
}
