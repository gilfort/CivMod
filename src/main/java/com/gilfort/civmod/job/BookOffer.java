package com.gilfort.civmod.job;

/** What became of a Book of Knowledge a player handed to a settler ({@link SettlerWork#offerBook}). */
public enum BookOffer {

    /** The settler took it and will write or read it. */
    TAKEN(""),
    /** It holds no Job. */
    NO_JOB("civmod.book.no_job"),
    /** It is writing or reading another book. */
    BUSY("civmod.book.busy"),
    /** No pocket is free. */
    NO_FREE_SLOT("civmod.book.no_free_slot"),
    /** An empty book, and the settler has no tier of any improvement. */
    NOTHING_TO_WRITE("civmod.book.nothing_to_write"),
    /** A written book with nothing the settler does not have or was not taught. */
    NOTHING_NEW("civmod.book.nothing_new");

    private final String reason;

    BookOffer(String reason) {
        this.reason = reason;
    }

    /** @return the translation key of the message to the player, with the settler's name; empty for {@link #TAKEN} */
    public String reason() {
        return reason;
    }
}
