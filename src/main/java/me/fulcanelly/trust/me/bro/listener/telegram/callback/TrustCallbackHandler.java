package me.fulcanelly.trust.me.bro.listener.telegram.callback;

import java.util.Optional;
import java.util.logging.Level;

import com.google.common.eventbus.Subscribe;

import me.fulcanelly.tgbridge.tapi.events.CallbackQueryEvent;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import me.fulcanelly.trust.me.bro.bootstrap.AppContext;
import me.fulcanelly.trust.me.bro.database.repository.model.Platform;
import me.fulcanelly.trust.me.bro.listener.telegram.callback.TrustCallbackPayloadService.Payload;
import me.fulcanelly.trust.me.bro.service.core.TrustDecisionService.Outcome;

@RequiredArgsConstructor
public final class TrustCallbackHandler {

    private final AppContext context;
    private final ProfileCallbackHandler profileCallbacks;

    @Subscribe
    public void onCallback(CallbackQueryEvent event) {
        Optional<Payload> payload = validateCallbackData(event);
        if (payload.isEmpty()) {
            return;
        }

        var callbackPayloads = context.getCallbackPayloads();
        String action = payload.get().getAction();
        var messages = context.getMessages();

        try {
            if (callbackPayloads.isProfileAction(action)) {
                profileCallbacks.onProfileAction(event, payload.get());
            } else if (callbackPayloads.isDecisionAction(action)) {
                onDecisionAction(event, payload.get());
            } else if (TrustCallbackPayloadService.ACTION_NOOP.equals(action)) {
                event.answer(""); // only closes the button's loading spinner
            } else {
                event.answer(context.getMessages().format("callback.unknown-action"));
            }
        } catch (Exception e) {
            context.getLogger().log(Level.SEVERE, "TrustMeBro callback failed", e);
            event.answer(messages.format("callback.db-error"));
        }
    }

    /**
     * @return the decoded payload; empty when the callback is not ours (ignored) or
     *         malformed (already answered with an error)
     */
    private Optional<Payload> validateCallbackData(CallbackQueryEvent event) {
        var callbackPayloads = context.getCallbackPayloads();
        String data = event.getData();

        if (!callbackPayloads.isTrustCallback(data)) {
            return Optional.empty();
        }

        Optional<Payload> payload = callbackPayloads.decode(data);

        if (payload.isEmpty()) {
            event.answer(context.getMessages().format("callback.bad-action"));
        }

        return payload;
    }

    /**
     * Trust / report buttons of a warning: the owner is the linked account of
     * whoever clicked.
     */
    @SneakyThrows
    private void onDecisionAction(CallbackQueryEvent event, Payload payload) {
        var messages = context.getMessages();

        Optional<String> interactor = payload.getInteractorPlayer();
        if (interactor.isEmpty()) {
            event.answer(messages.format("callback.bad-action"));
            return;
        }
        String interactorPlayer = interactor.get();

        long telegramUserId = event.getFrom().getId();

        Optional<String> linkedPlayer = context.getBridge().getReception().getPlayerByTg(telegramUserId);
        if (linkedPlayer.isEmpty()) {
            event.answer(messages.format("callback.link-required"));
            return;
        }
        String ownerPlayer = linkedPlayer.get();

        if (!context.getRepositories().getInteractionWrites().exists(interactorPlayer, ownerPlayer)) {
            event.answer(messages.format("callback.interaction-gone"));
            return;
        }

        var decisions = context.getServices().getTrustDecisions();

        if (TrustCallbackPayloadService.ACTION_TRUST.equals(payload.getAction())) {
            Outcome outcome = decisions.trust(ownerPlayer, interactorPlayer, Platform.TG, telegramUserId);
            if (outcome == Outcome.ALREADY_TRUSTED) {
                event.answer(messages.format(
                        "callback.already-trusted",
                        "owner", ownerPlayer,
                        "interactor", interactorPlayer));
                return;
            }
            event.answer(messages.format(
                    "callback.trusted",
                    "owner", ownerPlayer,
                    "interactor", interactorPlayer));
            return;
        }

        Outcome outcome = decisions.report(ownerPlayer, interactorPlayer, Platform.TG, telegramUserId);
        if (outcome == Outcome.ALREADY_REPORTED) {
            event.answer(messages.format(
                    "callback.already-reported",
                    "owner", ownerPlayer,
                    "interactor", interactorPlayer));
            return;
        }
        event.answer(messages.format(
                "callback.reported",
                "owner", ownerPlayer,
                "interactor", interactorPlayer));

    }
}
