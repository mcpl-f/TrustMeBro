package me.fulcanelly.trust.me.bro.listener.minecraft;

import org.bukkit.event.Listener;

/**
 * Bukkit-only boundary for the optional PacketEvents integration.
 * The application context can use this without loading PacketEvents classes.
 */
public interface PlayerLocatorIntegration extends Listener {

    void register();

    void scheduleRefresh();

    void shutdown();
}
