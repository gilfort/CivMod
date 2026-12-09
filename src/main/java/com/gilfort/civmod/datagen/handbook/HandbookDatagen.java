package com.gilfort.civmod.datagen.handbook;

import java.util.LinkedHashMap;
import java.util.Map;

import com.klikli_dev.modonomicon.api.datagen.AbstractModonomiconLanguageProvider;
import com.klikli_dev.modonomicon.api.datagen.LanguageProviderCache;
import com.klikli_dev.modonomicon.api.datagen.ModonomiconLanguageProvider;
import com.klikli_dev.modonomicon.api.datagen.NeoBookProvider;
import com.klikli_dev.modonomicon.api.datagen.NeoResearchProvider;
import com.klikli_dev.modonomicon.api.datagen.research.ResearchCache;

import net.minecraft.data.PackOutput;
import net.neoforged.neoforge.data.event.GatherDataEvent;

/**
 * Generates the Settler's Handbook (vault {@code Systems/Handbook.md}), a Modonomicon book: the book itself, the data of
 * its locks and its texts. Modonomicon is optional, so this package is the only place of the data run that uses it.
 */
public final class HandbookDatagen {

    /**
     * Namespace of the generated language file. The book texts need a file of their own, because a generated
     * {@code assets/civmod/lang/en_us.json} would clash with the hand-written one.
     */
    private static final String TEXT_NAMESPACE = "civmod_handbook";
    private static final String LOCALE = "en_us";

    private HandbookDatagen() {
    }

    /**
     * Adds the providers of the Handbook to a data run.
     *
     * @param event the data run
     */
    public static void add(GatherDataEvent.Client event) {
        LanguageProviderCache texts = new LanguageProviderCache(LOCALE);
        ResearchCache locks = new ResearchCache();
        event.addProvider(NeoBookProvider.of(event, texts, locks, new HandbookBook()));
        event.addProvider(NeoResearchProvider.of(event, texts, locks));
        // After the two providers that fill the cache.
        event.addProvider(new Texts(event.getGenerator().getPackOutput(), escaped(texts)));
    }

    /**
     * The collected texts as the language file has to hold them. The client runs {@code String.format} on every value
     * ({@code I18n.get}), and vanilla translatable components read the same escapes, so a literal {@code %} must be
     * written {@code %%} or the page shows "Format error". This is the one place that does it, for every name, title,
     * text and tooltip: authors write the plain text.
     */
    private static ModonomiconLanguageProvider escaped(LanguageProviderCache collected) {
        return new ModonomiconLanguageProvider() {
            @Override
            public Map<String, String> data() {
                // Read when the file is written, after the book providers have filled the cache.
                Map<String, String> escaped = new LinkedHashMap<>();
                collected.data().forEach((key, value) -> escaped.put(key, value.replace("%", "%%")));
                return escaped;
            }

            @Override
            public void accept(String key, String value) {
                throw new UnsupportedOperationException("Add texts to the book, not to the language file");
            }
        };
    }

    /** Writes the texts the book collected. */
    private static final class Texts extends AbstractModonomiconLanguageProvider {

        private Texts(PackOutput output, ModonomiconLanguageProvider collected) {
            super(output, TEXT_NAMESPACE, LOCALE, collected);
        }

        @Override
        protected void addTranslations() {
            // Every text is written next to its page and comes from the cache.
        }
    }
}
