package me.fulcanelly.trust.me.bro.database.repository.local.notifications;

import java.sql.SQLException;

import lombok.RequiredArgsConstructor;
import me.fulcanelly.trust.me.bro.database.SqlResources;
import me.fulcanelly.trust.me.bro.database.SqliteJdbi;
import me.fulcanelly.trust.me.bro.database.repository.model.Platform;

@RequiredArgsConstructor
public final class NotificationRepository {

    private final SqliteJdbi database;

    public synchronized long insert(
            Platform platform,
            String interactorPlayer,
            Long platformChatId,
            Long platformMessageId
    ) throws SQLException {
        return database.withHandle(handle -> handle.createQuery(SqlResources.load("notifications/insert"))
                .bind("platform", platform.databaseValue())
                .bind("interactor", interactorPlayer)
                .bind("chatId", platformChatId)
                .bind("messageId", platformMessageId)
                .bind("createdAt", System.currentTimeMillis())
                .mapTo(Long.class)
                .one());
    }

    /**
     * Compatibility for existing Telegram notification callers.
     * New transports must use {@link #insert(Platform, String, Long, Long)}.
     */
    @Deprecated
    public synchronized long insertTelegram(String interactorPlayer, long chatId, Long messageId)
            throws SQLException {
        return insert(Platform.TG, interactorPlayer, chatId, messageId);
    }
}
