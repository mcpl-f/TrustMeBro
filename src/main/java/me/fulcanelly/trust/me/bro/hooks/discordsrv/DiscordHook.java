package me.fulcanelly.trust.me.bro.hooks.discordsrv;

import github.scarsz.discordsrv.DiscordSRV;
import github.scarsz.discordsrv.api.Subscribe;
import github.scarsz.discordsrv.api.events.DiscordReadyEvent;
import github.scarsz.discordsrv.dependencies.jda.api.JDA;
import github.scarsz.discordsrv.util.DiscordUtil;
import lombok.RequiredArgsConstructor;
import me.fulcanelly.trust.me.bro.listener.discord.DiscordProfileListener;

/** Optional DiscordSRV integration: /rep in Discord. */
@RequiredArgsConstructor
public final class DiscordHook implements DiscordIntegration {

    private final DiscordProfileListener profileListener;

    @Override
    public void register() {
        DiscordSRV.api.subscribe(profileListener);
        DiscordSRV.api.subscribe(this);
        // DiscordSRV connects on its own thread and may be done already. Checked after
        // subscribing, so a connection finishing right now is not missed.
        if (DiscordSRV.isReady) {
            listenToDiscord();
        }
    }

    @Subscribe
    public void onDiscordReady(DiscordReadyEvent event) {
        listenToDiscord();
    }

    @Override
    public void shutdown() {
        DiscordSRV.api.unsubscribe(this);
        DiscordSRV.api.unsubscribe(profileListener);
        JDA jda = DiscordUtil.getJda();
        if (jda != null) { // gone when DiscordSRV was disabled first
            jda.removeEventListener(profileListener);
        }
    }

    /**
     * {@link #register()} and the ready event may both get here, from different
     * threads.
     */
    private synchronized void listenToDiscord() {
        JDA jda = DiscordUtil.getJda();
        // Does nothing the first time; without it a second call would answer every
        // command twice.
        jda.removeEventListener(profileListener);
        jda.addEventListener(profileListener);
    }
}
