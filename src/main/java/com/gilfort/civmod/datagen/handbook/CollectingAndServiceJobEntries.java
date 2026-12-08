package com.gilfort.civmod.datagen.handbook;

import com.klikli_dev.modonomicon.api.datagen.book.BookEntryModel;

/**
 * The Jobs map entries of the collecting, mission, service and settlement Jobs, the Gatherer family included (#445).
 * <p>
 * Map area: above the core node, rows -2 to -10, columns -10 to 10. One node per Job with the Job's id as entry id. A
 * Base Job takes {@code withParent(core)}, a Specialization takes its Base Job as parent.
 */
final class CollectingAndServiceJobEntries {

    private CollectingAndServiceJobEntries() {
    }

    /**
     * @param jobs the Jobs map
     * @param core its core node
     */
    static void add(JobsChapter jobs, BookEntryModel core) {
        // The entries come with #445.
    }
}
