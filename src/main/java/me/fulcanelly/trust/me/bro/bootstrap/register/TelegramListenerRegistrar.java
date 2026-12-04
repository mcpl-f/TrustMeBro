package me.fulcanelly.trust.me.bro.bootstrap.register;

import java.util.List;

import lombok.RequiredArgsConstructor;
import me.fulcanelly.trust.me.bro.bootstrap.AppContext;
import me.fulcanelly.trust.me.bro.listener.telegram.callback.ProfileCallbackHandler;
import me.fulcanelly.trust.me.bro.listener.telegram.callback.TrustCallbackHandler;
import me.fulcanelly.trust.me.bro.listener.telegram.command.MyProfileCommand;
import me.fulcanelly.trust.me.bro.listener.telegram.command.MyTrustCommand;
import me.fulcanelly.trust.me.bro.listener.telegram.command.TrustStatsCommand;
import me.fulcanelly.trust.me.bro.service.core.ProfileScreens;
import me.fulcanelly.trust.me.bro.service.text.ProfileMessageBuilder;

/**
 * Registers Telegram/EventBus listeners owned by TrustMeBro.
 *
 * tg-bridge already posts callback and command events into EventBus.
 * This registrar wires TrustMeBro handlers into that bus and returns them
 * so runtime shutdown can unregister the same objects cleanly.
 */
@RequiredArgsConstructor
public final class TelegramListenerRegistrar {

    private final AppContext context;

    public List<Object> register() {
        var eventBus = context.getBridge().getEventBus();

        // TODO why did this chaanged when discord integration were made?
        // Shared: the command sends the profile, the callback handler edits it.
        ProfileMessageBuilder profileBuilder = new ProfileMessageBuilder(context.getMessages());
        ProfileScreens profileScreens = new ProfileScreens(
                context.getPlugin().getServer(),
                context.getMessages(),
                context.getCallbackPayloads(),
                context.getRepositories(),
                profileBuilder,
                ProfileCallbackHandler.PAGE_SIZE,
                ProfileCallbackHandler.CALLBACK_DATA_LIMIT_BYTES);
        ProfileCallbackHandler profileCallbacks = new ProfileCallbackHandler(
                context.getMessages(),
                profileScreens,
                profileBuilder,
                context.getBridge().getBot());

        TrustCallbackHandler callbackHandler = new TrustCallbackHandler(context, profileCallbacks);
        MyTrustCommand myTrustCommand = new MyTrustCommand(context);
        TrustStatsCommand trustStatsCommand = new TrustStatsCommand(context);
        MyProfileCommand myProfileCommand = new MyProfileCommand(context, profileScreens, profileBuilder);

        eventBus.register(callbackHandler);
        eventBus.register(myTrustCommand);
        eventBus.register(trustStatsCommand);
        eventBus.register(myProfileCommand);

        return List.of(callbackHandler, myTrustCommand, trustStatsCommand, myProfileCommand);
    }
}
