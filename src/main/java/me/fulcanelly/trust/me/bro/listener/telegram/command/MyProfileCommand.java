package me.fulcanelly.trust.me.bro.listener.telegram.command;

import static me.fulcanelly.trust.me.bro.service.util.TelegramMarkdown.escape;

import java.sql.SQLException;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.common.eventbus.Subscribe;

import lombok.RequiredArgsConstructor;
import me.fulcanelly.tgbridge.tapi.events.CommandEvent;
import me.fulcanelly.trust.me.bro.bootstrap.AppContext;
import me.fulcanelly.trust.me.bro.listener.telegram.callback.TrustCallbackHandler;
import me.fulcanelly.trust.me.bro.service.core.ProfileScreens;
import me.fulcanelly.trust.me.bro.service.core.ProfileScreens.Section;
import me.fulcanelly.trust.me.bro.service.text.ProfileMessageBuilder;

/**
 * /rep [name] — reputation, decisions and pending interactions of the named
 * player, or of the one linked to the sender when no name is given. Buttons are
 * handled by {@link TrustCallbackHandler}.
 */
@RequiredArgsConstructor
public final class MyProfileCommand {

    private static final Pattern COMMAND = Pattern.compile("^/rep(?:@\\S+)?(?:\\s+(\\S+))?(?:\\s.*)?$");

    private final AppContext context;
    private final ProfileScreens screens;
    private final ProfileMessageBuilder builder;

    @Subscribe
    public void onCommand(CommandEvent event) {
        String text = event.getMessage().getText();
        if (text == null) {
            return;
        }
        Matcher command = COMMAND.matcher(text);
        if (!command.matches()) {
            return;
        }

        long telegramUserId = event.getMessage().getFrom().getId();

        String profilePlayer = command.group(1);
        boolean nameGiven = profilePlayer != null;
        if (!nameGiven) {
            Optional<String> linkedPlayer = context.getBridge()
                    .getReception()
                    .getPlayerByTg(telegramUserId);

            if (linkedPlayer.isEmpty()) {
                event.getMessage().reply(context.getMessages().format("telegram.command.myprofile.not-linked"));
                return;
            }
            profilePlayer = linkedPlayer.get();
        } else if (!ProfileScreens.isValidName(profilePlayer)) {
            event.getMessage().reply(context.getMessages().format("telegram.command.myprofile.bad-name"));
            return;
        }

        try {
            // A linked player exists for sure; a typed name may be a typo.
            if (nameGiven && screens.isUnknownPlayer(profilePlayer)) {
                event.getMessage().reply(context.getMessages().format(
                        "telegram.command.myprofile.unknown-player",
                        "player", escape(profilePlayer)));
                return;
            }

            // Plain send (not reply) so the buttons below can edit this message later.
            context.getBridge().getBot().sendMessage(
                    event.getMessage().getChat().getId(),
                    screens.buildText(profilePlayer, Section.MAIN),
                    builder.keyboard(screens.buildKeyboard(
                            profilePlayer, Section.MAIN, ProfileScreens.FIRST_PAGE, telegramUserId)));
        } catch (SQLException e) {
            context.getLogger().warning("/rep failed: " + e.getMessage());
            event.getMessage().reply(context.getMessages().format("telegram.command.myprofile.failed"));
        }
    }
}
