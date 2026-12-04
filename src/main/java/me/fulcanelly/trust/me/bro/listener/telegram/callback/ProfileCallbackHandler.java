package me.fulcanelly.trust.me.bro.listener.telegram.callback;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import me.fulcanelly.tgbridge.tapi.TGBot;
import me.fulcanelly.tgbridge.tapi.events.CallbackQueryEvent;
import me.fulcanelly.trust.me.bro.listener.telegram.callback.TrustCallbackPayloadService.Payload;
import me.fulcanelly.trust.me.bro.service.core.ProfileScreens;
import me.fulcanelly.trust.me.bro.service.core.ProfileScreens.Section;
import me.fulcanelly.trust.me.bro.service.text.ProfileMessageBuilder;
import me.fulcanelly.trust.me.bro.service.text.ProfileMessageBuilder.Button;
import me.fulcanelly.trust.me.bro.service.util.LocalizationService;

/** What a /rep button turns the Telegram message into: the screen of {@link ProfileScreens} it points at. */
@RequiredArgsConstructor
public final class ProfileCallbackHandler {

    /** Players of a list shown on one page. */
    public static final int PAGE_SIZE = 5;

    /** Telegram refuses the whole keyboard when one button's callback data is longer. */
    public static final int CALLBACK_DATA_LIMIT_BYTES = 64;

    private final LocalizationService messages;
    private final ProfileScreens screens;
    private final ProfileMessageBuilder builder;
    private final TGBot bot;

    /**
     * Profile buttons re-render the /rep message in place: the pressed
     * button's section (the target of Back is just another section) of the player
     * the button carries, or the screen of one listed player when the button
     * carries one. Only the author of the command may press them.
     */
    public void onProfileAction(CallbackQueryEvent event, Payload payload) throws SQLException {
        long telegramUserId = event.getFrom().getId();

        Optional<Section> section = Section.fromCode(payload.getAction());
        // guard against a button of
        // an button that was never valid for this message
        if (section.isEmpty() || payload.getPage().isEmpty() || payload.getProfilePlayer().isEmpty()) {
            event.answer(messages.format("callback.bad-action"));
            return;
        }


        Optional<Long> allowedUser = payload.getAllowedUserId();
        if (allowedUser.isEmpty() || allowedUser.get() != telegramUserId) {
            event.answer(messages.format("callback.not-your-profile"));
            return;
        }

        String profilePlayer = payload.getProfilePlayer().get();
        Optional<String> listedPlayer = payload.getListedPlayer();

        String text;
        List<List<Button>> keyboard;

        if (listedPlayer.isPresent()) {
            text = screens.buildPlayerText(profilePlayer, section.get(), listedPlayer.get());
            keyboard = screens.buildPlayerKeyboard(
                    profilePlayer, section.get(), payload.getPage().get(), telegramUserId);
        } else {
            text = screens.buildText(profilePlayer, section.get());
            keyboard = screens.buildKeyboard(profilePlayer, section.get(), payload.getPage().get(), telegramUserId);
        }

        bot.editMessage(
                event.getMessage().getChat().getId(),
                event.getMessage().getMsgId(),
                text,
                builder.keyboard(keyboard));
        event.answer("");
    }
}
