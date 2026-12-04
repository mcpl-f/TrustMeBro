package me.fulcanelly.trust.me.bro.hooks.discordsrv;

/**
 * Bukkit-only boundary for the optional DiscordSRV integration.
 * Application classes depend on this interface without loading DiscordSRV classes.
 */
public interface DiscordIntegration {

    /** Subscribe to DiscordSRV events and, once it is connected, to Discord messages and button presses. */
    void register();

    /** Remove every listener added by {@link #register()}. */
    void shutdown();
}
