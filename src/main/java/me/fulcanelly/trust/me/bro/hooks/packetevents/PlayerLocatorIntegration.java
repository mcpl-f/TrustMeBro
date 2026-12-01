package me.fulcanelly.trust.me.bro.hooks.packetevents;

import org.bukkit.event.Listener;

/**
 * Bukkit-only boundary for the optional PacketEvents hook.
 * Application classes depend on this interface without loading PacketEvents classes.
 */
public interface PlayerLocatorIntegration extends Listener {

    /** Register the PacketEvents listener after Bukkit has registered this listener. */
    void register();

    /** Schedule a refresh after trust or online-player state changes. */
    void scheduleRefresh();

    /** Unregister PacketEvents callbacks and release cached state. */
    void shutdown();
}
