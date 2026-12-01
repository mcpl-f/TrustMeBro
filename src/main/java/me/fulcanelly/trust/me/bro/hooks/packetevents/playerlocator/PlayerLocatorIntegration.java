package me.fulcanelly.trust.me.bro.hooks.packetevents.playerlocator;

/**
 * Bukkit-only boundary for the optional PacketEvents integration.
 * Application classes depend on this interface without loading PacketEvents classes.
 */
public interface PlayerLocatorIntegration {

    /** Register Bukkit lifecycle and PacketEvents listeners. */
    void register();

    /** Schedule a refresh after trust or online-player state changes. */
    void scheduleRefresh();

    /** Unregister PacketEvents callbacks and release cached state. */
    void shutdown();
}
