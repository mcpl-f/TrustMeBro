package me.fulcanelly.trust.me.bro.hooks.packetevents;

import java.util.UUID;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;

import org.bukkit.event.EventHandler;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import me.fulcanelly.trust.me.bro.database.repository.local.trust.TrustRepository;
import me.fulcanelly.trust.me.bro.listener.minecraft.packets.PlayerLocatorPacketHandler;
import me.fulcanelly.trust.me.bro.service.playerlocator.PlayerLocatorTrustCache;

/**
 * Optional PacketEvents hook: subscribes to lifecycle/packet events and delegates
 * all waypoint filtering and client-state management to {@link PlayerLocatorPacketHandler}.
 */
public final class PlayerLocatorListener extends PacketListenerAbstract implements PlayerLocatorIntegration {

    private final PlayerLocatorPacketHandler packetHandler;

    /** Create the hook and its feature-specific state holders. */
    public PlayerLocatorListener(JavaPlugin plugin, TrustRepository trustRepository) {
        super(PacketListenerPriority.NORMAL);
        packetHandler = new PlayerLocatorPacketHandler(
                plugin,
                new PlayerLocatorTrustCache(plugin, trustRepository));
    }

    /** Register this hook with PacketEvents and initialize the initial waypoint snapshot. */
    @Override
    public void register() {
        PacketEvents.getAPI().getEventManager().registerListener(this);
        packetHandler.start();
    }

    /** Unregister PacketEvents callbacks and clear all cached waypoint/trust state. */
    @Override
    public void shutdown() {
        if (PacketEvents.getAPI() != null && PacketEvents.getAPI().isInitialized()) {
            PacketEvents.getAPI().getEventManager().unregisterListener(this);
        }
        packetHandler.clear();
    }

    /** Forward trust changes to the packet handler's main-thread refresh. */
    @Override
    public void scheduleRefresh() {
        packetHandler.scheduleRefresh();
    }

    /** Refresh the online/trust snapshot after a player joins. */
    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        packetHandler.scheduleRefresh();
    }

    /** Remove quit-player state, then refresh the remaining online/trust snapshot. */
    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        packetHandler.forget(playerId);
        packetHandler.scheduleRefresh();
    }

    /** Delegate outgoing waypoint packets to the packet handler. */
    @Override
    public void onPacketSend(PacketSendEvent event) {
        packetHandler.onPacketSend(event);
    }
}
