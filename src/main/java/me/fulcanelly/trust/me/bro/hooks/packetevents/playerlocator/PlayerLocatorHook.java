package me.fulcanelly.trust.me.bro.hooks.packetevents.playerlocator;

import com.github.retrooper.packetevents.PacketEvents;

import org.bukkit.plugin.java.JavaPlugin;

import me.fulcanelly.trust.me.bro.database.repository.local.trust.TrustRepository;
import me.fulcanelly.trust.me.bro.listener.minecraft.packets.PlayerLocatorLifecycleListener;
import me.fulcanelly.trust.me.bro.listener.minecraft.packets.PlayerLocatorPacketListener;
import me.fulcanelly.trust.me.bro.service.playerlocator.PlayerLocatorTrustCache;

/** Optional PacketEvents integration for player locator filtering. */
public final class PlayerLocatorHook implements PlayerLocatorIntegration {

    private final JavaPlugin plugin;
    private final PlayerLocatorPacketHandler packetHandler;
    private final PlayerLocatorPacketListener packetListener;
    private final PlayerLocatorLifecycleListener lifecycleListener;

    public PlayerLocatorHook(JavaPlugin plugin, TrustRepository trustRepository) {
        this.plugin = plugin;
        packetHandler = new PlayerLocatorPacketHandler(
                plugin,
                new PlayerLocatorTrustCache(plugin, trustRepository));
        packetListener = new PlayerLocatorPacketListener(packetHandler);
        lifecycleListener = new PlayerLocatorLifecycleListener(packetHandler);
    }

    /** Register Bukkit lifecycle events and the PacketEvents packet listener. */
    @Override
    public void register() {
        plugin.getServer().getPluginManager().registerEvents(lifecycleListener, plugin);
        PacketEvents.getAPI().getEventManager().registerListener(packetListener);
        packetHandler.start();
    }

    /** Forward trust changes to the packet handler's main-thread refresh. */
    @Override
    public void scheduleRefresh() {
        packetHandler.scheduleRefresh();
    }

    /** Unregister PacketEvents callbacks and clear all cached waypoint/trust state. */
    @Override
    public void shutdown() {
        if (PacketEvents.getAPI() != null && PacketEvents.getAPI().isInitialized()) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
        }
        packetHandler.clear();
    }
}
