package me.fulcanelly.trust.me.bro.hooks.packetevents.playerlocator;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;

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

    /**
     * Whether the server is new enough to have the player locator bar (Minecraft
     * 1.21.6+).
     * Call only with PacketEvents enabled. A PacketEvents too old to know 1.21.6
     * throws a
     * {@link LinkageError} here; a server version it cannot identify counts as too
     * old.
     */
    public static boolean isSupportedServer() {
        return PacketEvents.getAPI()
                .getServerManager()
                .getVersion()
                .isNewerThanOrEquals(ServerVersion.V_1_21_6);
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

    /**
     * Unregister PacketEvents callbacks, restore hidden dots, and clear all cached state.
     */
    @Override
    public void shutdown() {
        if (PacketEvents.getAPI() != null && PacketEvents.getAPI().isInitialized()) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
            packetHandler.restoreHiddenWaypoints();
        }
        packetHandler.clear();
    }
}
