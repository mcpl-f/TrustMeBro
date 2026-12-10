package me.fulcanelly.trust.me.bro.listener.discord;

import static me.fulcanelly.trust.me.bro.service.util.TelegramMarkdown.escape;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import github.scarsz.discordsrv.DiscordSRV;
import github.scarsz.discordsrv.api.Subscribe;
import github.scarsz.discordsrv.api.events.DiscordGuildMessagePreProcessEvent;
import github.scarsz.discordsrv.dependencies.jda.api.entities.MessageChannel;
import github.scarsz.discordsrv.dependencies.jda.api.events.interaction.ButtonClickEvent;
import github.scarsz.discordsrv.dependencies.jda.api.events.message.guild.GuildMessageReceivedEvent;
import github.scarsz.discordsrv.dependencies.jda.api.hooks.ListenerAdapter;
import github.scarsz.discordsrv.dependencies.jda.api.interactions.components.ActionRow;
import github.scarsz.discordsrv.dependencies.jda.api.interactions.components.Button;
import lombok.RequiredArgsConstructor;
import me.fulcanelly.trust.me.bro.bootstrap.AppContext;
import me.fulcanelly.trust.me.bro.listener.telegram.callback.TrustCallbackPayloadService.Payload;
import me.fulcanelly.trust.me.bro.service.core.ProfileScreens;
import me.fulcanelly.trust.me.bro.service.core.ProfileScreens.Section;
import me.fulcanelly.trust.me.bro.service.text.ProfileMessageBuilder;

/**
 * /rep [name] in a channel of a Discord server, working like the Telegram one:
 * it sends a screen of {@link ProfileScreens}, and the buttons under the
 * message
 * turn it into other screens, for the author of the command only. Without a
 * name
 * it shows the player DiscordSRV has linked to the sender. Texts are the
 * Telegram ones, except where they name Telegram.
 *
 * Runs on Discord's event thread, not on the server thread.
 */
@RequiredArgsConstructor
public final class DiscordProfileListener extends ListenerAdapter {

    /**
     * Players of a list on one page: with the page row and Back that is Discord's
     * maximum of 5 rows.
     */
    public static final int PAGE_SIZE = 3;

    /** Discord refuses the whole message when one button's id is longer. */
    public static final int CALLBACK_DATA_LIMIT = 100;

    private static final Pattern COMMAND = Pattern.compile("^/rep(?:\\s+(\\S+))?(?:\\s.*)?$");

    private final AppContext context;
    private final ProfileScreens screens;

    @Override
    public void onGuildMessageReceived(GuildMessageReceivedEvent event) {
        Matcher command = COMMAND.matcher(event.getMessage().getContentRaw());
        if (!command.matches() || event.getAuthor().isBot()) {
            return;
        }

        var messages = context.getMessages();
        // Answers are plain messages, not replies: DiscordSRV may delete the command
        // (DiscordChatChannelRequireLinkedAccount), and a reply to a deleted message
        // fails.
        MessageChannel channel = event.getChannel();

        String profilePlayer = command.group(1);
        boolean nameGiven = profilePlayer != null;
        if (!nameGiven) {
            Optional<String> linkedPlayer = linkedPlayer(event.getAuthor().getId());
            if (linkedPlayer.isEmpty()) {
                channel.sendMessage(messages.format("discord.command.myprofile.not-linked")).queue();
                return;
            }
            profilePlayer = linkedPlayer.get();
        } else if (!ProfileScreens.isValidName(profilePlayer)) {
            channel.sendMessage(messages.format("telegram.command.myprofile.bad-name")).queue();
            return;
        }

        try {
            // A linked player exists for sure; a typed name may be a typo.
            if (nameGiven && screens.isUnknownPlayer(profilePlayer)) {
                channel.sendMessage(messages.format(
                        "telegram.command.myprofile.unknown-player",
                        "player", escape(profilePlayer))).queue();
                return;
            }

            long discordUserId = event.getAuthor().getIdLong();
            channel.sendMessage(screens.buildText(profilePlayer, Section.MAIN))
                    .setActionRows(actionRows(screens.buildKeyboard(
                            profilePlayer, Section.MAIN, ProfileScreens.FIRST_PAGE, discordUserId)))
                    .queue();
        } catch (SQLException e) {
            context.getLogger().warning("Discord /rep failed: " + e.getMessage());
            channel.sendMessage(messages.format("telegram.command.myprofile.failed")).queue();
        }
    }

    @Override
    public void onButtonClick(ButtonClickEvent event) {
        var callbackPayloads = context.getCallbackPayloads();
        if (!callbackPayloads.isTrustCallback(event.getComponentId())) {
            return; // a button of DiscordSRV or of another plugin
        }

        Optional<Payload> decoded = callbackPayloads.decode(event.getComponentId());
        Optional<Section> section = decoded.flatMap(payload -> Section.fromCode(payload.getAction()));
        if (section.isEmpty()) {
            refuse(event, "callback.bad-action");
            return;
        }

        // A payload with a section code always carries the user, the page and the
        // player.
        Payload payload = decoded.get();
        long discordUserId = event.getUser().getIdLong();
        if (payload.getAllowedUserId().orElseThrow() != discordUserId) {
            refuse(event, "callback.not-your-profile");
            return;
        }
        String profilePlayer = payload.getProfilePlayer().orElseThrow();
        int page = payload.getPage().orElseThrow();
        Optional<String> listedPlayer = payload.getListedPlayer();

        try {
            String text;
            List<List<ProfileMessageBuilder.Button>> keyboard;
            if (listedPlayer.isPresent()) {
                text = screens.buildPlayerText(profilePlayer, section.get(), listedPlayer.get());
                keyboard = screens.buildPlayerKeyboard(profilePlayer, section.get(), page, discordUserId);
            } else {
                text = screens.buildText(profilePlayer, section.get());
                keyboard = screens.buildKeyboard(profilePlayer, section.get(), page, discordUserId);
            }
            event.editMessage(text).setActionRows(actionRows(keyboard)).queue();
        } catch (SQLException e) {
            context.getLogger().warning("Discord /rep button failed: " + e.getMessage());
            refuse(event, "callback.db-error");
        }
    }

    /**
     * DiscordSRV is about to copy a message of a linked channel into the game chat:
     * the command stays out of it, as Telegram commands do.
     */
    @Subscribe
    public void onRelayToGameChat(DiscordGuildMessagePreProcessEvent event) {
        if (COMMAND.matcher(event.getMessage().getContentRaw()).matches()) {
            event.setCancelled(true);
        }
    }

    /** DiscordSRV links accounts by UUID, while the plugin stores player names. */
    private Optional<String> linkedPlayer(String discordUserId) {
        UUID linked = DiscordSRV.getPlugin().getAccountLinkManager().getUuid(discordUserId);
        // the name is null, so the result empty, if the linked account never joined
        // this server
        return Optional.ofNullable(linked)
                .map(uuid -> context.getPlugin().getServer().getOfflinePlayer(uuid).getName());
    }

    /** Answers only the one who pressed; the message stays as it is. */
    private void refuse(ButtonClickEvent event, String messageKey) {
        event.reply(context.getMessages().format(messageKey)).setEphemeral(true).queue();
    }

    private List<ActionRow> actionRows(List<List<ProfileMessageBuilder.Button>> keyboard) {
        String noop = context.getCallbackPayloads().encodeNoop();
        List<ActionRow> rows = new ArrayList<>();
        for (List<ProfileMessageBuilder.Button> buttons : keyboard) {
            List<Button> row = new ArrayList<>();
            for (ProfileMessageBuilder.Button button : buttons) {
                if (button.getCallbackData().equals(noop)) {
                    // ids must be unique within a message, hence the row and column
                    row.add(Button.secondary(noop + rows.size() + row.size(), button.getText()).asDisabled());
                } else {
                    row.add(Button.secondary(button.getCallbackData(), button.getText()));
                }
            }
            rows.add(ActionRow.of(row));
        }
        return rows;
    }
}
