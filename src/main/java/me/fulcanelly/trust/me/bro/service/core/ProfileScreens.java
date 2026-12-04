package me.fulcanelly.trust.me.bro.service.core;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.bukkit.Server;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import me.fulcanelly.trust.me.bro.bootstrap.bundles.LocalRepositories;
import me.fulcanelly.trust.me.bro.listener.telegram.callback.TrustCallbackPayloadService;
import me.fulcanelly.trust.me.bro.service.text.ProfileMessageBuilder;
import me.fulcanelly.trust.me.bro.service.text.ProfileMessageBuilder.Button;
import me.fulcanelly.trust.me.bro.service.util.LocalizationService;
import me.fulcanelly.trust.me.bro.service.util.MinecraftPlayers;

/**
 * The /rep screens, shared by Telegram and Discord.
 *
 * A platform uses them for the first message of the command and to edit it when a
 * button is pressed, so both always show the same thing. This class reads the
 * repositories and decides the text and the buttons; the platform's listener
 * turns the buttons into its keyboard and delivers the message.
 *
 * Every screen is the profile text plus "Path / To / Section:". A menu section
 * has its children as buttons, a list section has its players as buttons, a page
 * at a time with a [<] 2 / 5 [>] row. Back leads to the parent:
 *
 * ---
 * MAIN
 * |- REPUTATION: TRUSTERS, REPORTERS
 * `- RATINGS: TRUSTED, WATCHED, REPORTED, PENDING
 * ---
 *
 * A player button of a list opens that player's own screen, "Path / To / Section /
 * Player:" with the interactions between the two and a Back to the same page of the
 * list. It is not a Section: which list it hangs under is only known from the press.
 */

// it so fucking overcomplicated
// might make sense to get rid of it and just store in db
// mapping db `callback text` -> `function to call()`
// TODO ^ think about it
@RequiredArgsConstructor
public final class ProfileScreens {

    public static final int FIRST_PAGE = 0;

    /**
     * Java names are up to 16 characters, Floodgate adds a leading dot. ASCII only and
     * short: the name travels in the button's callback data, which Telegram caps at 64 bytes.
     */
    private static final Pattern PLAYER_NAME = Pattern.compile("[A-Za-z0-9_.]{1,37}");

    @Getter
    @RequiredArgsConstructor
    public enum Section { // TODO isnt this duplicated with the enum in TrustCallbackPayloadService?
        // //maybe merge them or remove one of them
        MAIN(null, "p", null),
        REPUTATION(MAIN, "pr", "reputation"),
        TRUSTERS(REPUTATION, "prt", "trusters"),
        REPORTERS(REPUTATION, "prr", "reporters"),
        RATINGS(MAIN, "pm", "ratings"),
        TRUSTED(RATINGS, "pmt", "trusted"),
        WATCHED(RATINGS, "pmw", "watched"),
        REPORTED(RATINGS, "pmr", "reported"),
        PENDING(RATINGS, "pmp", "pending");

        /** Where Back leads; null for the root. */
        private final Section parent;

        /**
         * Callback action of the button that opens this section. Must start with the
         * profile prefix of {@link TrustCallbackPayloadService} and stay unique.
         */
        private final String code;

        /**
         * Suffix of the locale key {@code myprofile.title.*}: the section's button
         * label and its step in the "Path / To / Section:" line.
         */
        private final String key;

        /** A menu opens other sections, any other section opens its players. */
        public boolean isMenu() {
            for (Section section : values()) {
                if (section.parent == this) {
                    return true;
                }
            }
            return false;
        }

        public static Optional<Section> fromCode(String code) {
            for (Section section : values()) {
                if (section.code.equals(code)) {
                    return Optional.of(section);
                }
            }
            return Optional.empty();
        }
    }

    private final Server server;
    private final LocalizationService messages;
    private final TrustCallbackPayloadService callbackPayloads;
    private final LocalRepositories repositories;
    private final ProfileMessageBuilder builder;

    /** Players of a list shown on one page, one button row each. */
    private final int pageSize;

    /** The platform refuses the whole keyboard when one button's callback data is longer. */
    private final int callbackDataLimit;

    /** Whether a name typed after /rep can be a player's name at all. */
    public static boolean isValidName(String player) {
        return PLAYER_NAME.matcher(player).matches();
    }

    /** A typed name that is probably a typo: its profile is all zeros and the server never saw it. */
    public boolean isUnknownPlayer(String player) throws SQLException {
        // The server is asked only when the database has nothing: it may block on the server's name cache.
        return !hasProfileData(player) && !MinecraftPlayers.isKnownPlayer(server, player);
    }

    public String buildText(String player, Section section) throws SQLException {
        return builder.profileText(
                player,
                countPlayers(player, Section.TRUSTERS),
                countPlayers(player, Section.REPORTERS),
                countPlayers(player, Section.TRUSTED),
                countPlayers(player, Section.WATCHED),
                countPlayers(player, Section.REPORTED),
                countPlayers(player, Section.PENDING),
                pathTitles(section));
    }

    /**
     * The screen of one player picked from a section's list: how many
     * {@code interaction_counts} rows each of the two has towards the other.
     */
    public String buildPlayerText(String player, Section section, String listedPlayer) throws SQLException {
        var interactionStats = repositories.getInteractionStats();

        return builder.playerText(
                player,
                listedPlayer,
                pathTitles(section),
                interactionStats.countInteractions(listedPlayer, player),
                interactionStats.countInteractions(player, listedPlayer));
    }

    /**
     * @param page          zero-based page of the section's player list, ignored by
     *                      menu sections
     * @param allowedUserId the only user of the platform whose presses are accepted
     * @return buttons of each keyboard row, top to bottom
     */
    public List<List<Button>> buildKeyboard(String player, Section section, int page, long allowedUserId)
            throws SQLException {
        List<List<Button>> rows = new ArrayList<>();
        rows.addAll(sectionButtons(player, section, allowedUserId));
        rows.addAll(playerButtons(player, section, page, allowedUserId));
        if (section != Section.MAIN) {
            rows.add(backButtonTo(player, section.getParent(), FIRST_PAGE, allowedUserId));
        }
        return rows;
    }

    /**
     * Only Back, to the page of the list the player was opened from.
     *
     * @param page zero-based page of the section's list that was showing
     */
    public List<List<Button>> buildPlayerKeyboard(String player, Section section, int page, long allowedUserId) {
        return List.of(backButtonTo(player, section, page, allowedUserId));
    }

    /** Whether the profile would show anything but zeros. */
    private boolean hasProfileData(String player) throws SQLException {
        var trust = repositories.getTrust();
        var reports = repositories.getReports();
        var interactionStats = repositories.getInteractionStats();

        return trust.countTrusters(player) > 0
                || trust.countTrusted(player) > 0
                || reports.countReporters(player) > 0
                || reports.countReportedByOwner(player) > 0
                || interactionStats.countUndecidedInteractors(player) > 0;
    }

    /** Titles from the root's child down to the section, empty for the root. */
    private List<String> pathTitles(Section section) {
        List<String> titles = new ArrayList<>();
        for (Section step = section; step != Section.MAIN; step = step.getParent()) {
            titles.add(0, messages.format("telegram.command.myprofile.title." + step.getKey()));
        }
        return titles;
    }

    private int countPlayers(String player, Section section) throws SQLException {
        return switch (section) {
            case TRUSTERS -> repositories.getTrust().countTrusters(player);
            case REPORTERS -> repositories.getReports().countReporters(player);
            case TRUSTED -> repositories.getTrust().countTrusted(player);
            case REPORTED -> repositories.getReports().countReportedByOwner(player);
            case PENDING -> repositories.getInteractionStats().countUndecidedInteractors(player);
            case WATCHED -> 0; // TODO: watch relation is not implemented yet
            default -> 0; // MAIN, REPUTATION and RATINGS are menus, they list no players
        };
    }

    private List<String> findPlayers(String player, Section section, int limit, int offset) throws SQLException {
        return switch (section) {
            case TRUSTERS -> repositories.getTrust().findTrusters(player, limit, offset);
            case REPORTERS -> repositories.getReports().findReporters(player, limit, offset);
            case TRUSTED -> repositories.getTrust().findTrusted(player, limit, offset);
            case REPORTED -> repositories.getReports().findReportedByOwner(player, limit, offset);
            case PENDING -> repositories.getInteractionStats().findUndecidedInteractors(player, limit, offset);
            case WATCHED -> List.of(); // TODO: watch relation is not implemented yet
            default -> List.of(); // MAIN, REPUTATION and RATINGS are menus, they list no players
        };
    }

    /** One row per child section; a list section's label says how many players are in it. */
    private List<List<Button>> sectionButtons(String player, Section parent, long allowedUserId)
            throws SQLException {
        List<List<Button>> rows = new ArrayList<>();
        for (Section child : Section.values()) {
            if (child.getParent() != parent) {
                continue;
            }

            String label = messages.format("telegram.command.myprofile.title." + child.getKey());
            if (!child.isMenu()) {
                label = messages.format(
                        "telegram.command.myprofile.button-with-count",
                        "title", label,
                        "count", countPlayers(player, child));
            }
            rows.add(List.of(new Button(
                    label,
                    callbackPayloads.encodeProfile(child.getCode(), allowedUserId, FIRST_PAGE, player))));
        }
        return rows;
    }

    /**
     * One row per player of the page, then the page row. Menu sections have no
     * players, so no rows.
     */
    private List<List<Button>> playerButtons(String player, Section section, int page, long allowedUserId)
            throws SQLException {
        int totalPages = Math.max(1, (countPlayers(player, section) + pageSize - 1) / pageSize);
        // A button of an older message can point past the end once the list has shrunk.
        int shownPage = Math.min(page, totalPages - 1);

        List<List<Button>> rows = new ArrayList<>();
        for (String listed : findPlayers(player, section, pageSize, shownPage * pageSize)) {
            String open = callbackPayloads.encodeProfile(
                    section.getCode(), allowedUserId, shownPage, player, listed);
            if (open.getBytes(StandardCharsets.UTF_8).length > callbackDataLimit) {
                // Two long names do not fit: the button stays but does nothing, instead of
                // the platform refusing the whole keyboard. Real nicknames are far shorter.
                open = callbackPayloads.encodeNoop();
            }
            rows.add(List.of(new Button(
                    messages.format("telegram.command.myprofile.player-button", "player", listed),
                    open)));
        }

        if (totalPages == 1) {
            return rows; // everything fits on one page: no page row
        }

        List<Button> pageRow = new ArrayList<>();
        if (shownPage > FIRST_PAGE) {
            pageRow.add(new Button(
                    messages.format("telegram.button.page-previous"),
                    callbackPayloads.encodeProfile(section.getCode(), allowedUserId, shownPage - 1, player)));
        }
        pageRow.add(new Button((shownPage + 1) + " / " + totalPages, callbackPayloads.encodeNoop()));
        if (shownPage < totalPages - 1) {
            pageRow.add(new Button(
                    messages.format("telegram.button.page-next"),
                    callbackPayloads.encodeProfile(section.getCode(), allowedUserId, shownPage + 1, player)));
        }
        rows.add(pageRow);
        return rows;
    }

    private List<Button> backButtonTo(String player, Section target, int page, long allowedUserId) {
        return List.of(new Button(
                messages.format("telegram.button.back"),
                callbackPayloads.encodeProfile(target.getCode(), allowedUserId, page, player)));
    }
}
