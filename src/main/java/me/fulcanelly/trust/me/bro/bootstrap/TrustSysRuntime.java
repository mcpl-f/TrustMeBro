package me.fulcanelly.trust.me.bro.bootstrap;

import java.sql.SQLException;
import java.util.List;

import com.google.common.eventbus.EventBus;

import lombok.RequiredArgsConstructor;
import me.fulcanelly.trust.me.bro.database.LocalDatabase;
import me.fulcanelly.trust.me.bro.hooks.discordsrv.DiscordIntegration;
import me.fulcanelly.trust.me.bro.hooks.packetevents.playerlocator.PlayerLocatorIntegration;

import org.bukkit.plugin.java.JavaPlugin;

/**
 * Holds the startup side effects that must be undone on plugin disable.
 *
 * Bukkit owns the lifecycle, but TrustMeBro owns its DB connection, scheduled
 * task id, EventBus listener instances and optional integrations. Keeping them
 * together prevents shutdown cleanup from leaking back into the plugin entrypoint.
 */
@RequiredArgsConstructor
public class TrustSysRuntime {

    private final JavaPlugin plugin;
    private final LocalDatabase database;
    private final EventBus eventBus;
    private final List<Object> eventBusListeners;
    private final int notificationTaskId;
    private final PlayerLocatorIntegration playerLocator;
    private final DiscordIntegration discord;

    public void stop() {
        if (notificationTaskId != -1) {
            plugin.getServer().getScheduler().cancelTask(notificationTaskId);
        }
        if (playerLocator != null) {
            playerLocator.shutdown();
        }
        if (discord != null) {
            discord.shutdown();
        }
        eventBusListeners.forEach(eventBus::unregister);
        try {
            database.close();
        } catch (SQLException e) {
            plugin.getLogger().warning("TrustMeBro database close failed: " + e.getMessage());
        }
    }
}
