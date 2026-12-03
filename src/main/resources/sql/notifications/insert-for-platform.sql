-- Record the external message linked to an interactor's notification.
INSERT INTO sent_notifications(
  platform, interactor_player, platform_chat_id, platform_message_id, created_at
) VALUES (:platform, :interactor, :chatId, :messageId, :createdAt)
RETURNING id
