-- Replaces Telegram-specific names with platform-neutral ones. Rows keep their ids and data.
-- MigrationRunner runs this file and records version 5 in one transaction.

ALTER TABLE trust_edges RENAME COLUMN created_by_telegram_user_id TO created_by_platform_user_id;
ALTER TABLE trust_edges ADD COLUMN created_by_platform TEXT NOT NULL DEFAULT 'tg';

-- Telegram callbacks always stored a user id, so a row without one came from a Minecraft command.
-- A command run by a linked owner stored an id too and cannot be told apart, so it stays 'tg'.
UPDATE trust_edges SET created_by_platform = 'minecraft' WHERE created_by_platform_user_id IS NULL;

ALTER TABLE reports RENAME COLUMN reported_by_telegram_user_id TO reported_by_platform_user_id;
ALTER TABLE reports ADD COLUMN reported_by_platform TEXT NOT NULL DEFAULT 'tg';
UPDATE reports SET reported_by_platform = 'minecraft' WHERE reported_by_platform_user_id IS NULL;

-- sent_type already held the platform ('tg'), so renaming the column is enough.
ALTER TABLE sent_notifications RENAME COLUMN sent_type TO platform;
ALTER TABLE sent_notifications RENAME COLUMN telegram_chat_id TO platform_chat_id;
ALTER TABLE sent_notifications RENAME COLUMN telegram_message_id TO platform_message_id;

ALTER TABLE telegram_callbacks RENAME TO platform_callbacks;
ALTER TABLE platform_callbacks ADD COLUMN platform TEXT NOT NULL DEFAULT 'tg';
