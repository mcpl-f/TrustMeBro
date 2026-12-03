package me.fulcanelly.trust.me.bro.database.repository.model;

import java.util.Locale;

/** External platform that originated an action or owns a message identifier. */
public enum Platform {
    TG,
    DS,
    MINECRAFT;

    public String databaseValue() {
        return name().toLowerCase(Locale.ROOT);
    }
}
