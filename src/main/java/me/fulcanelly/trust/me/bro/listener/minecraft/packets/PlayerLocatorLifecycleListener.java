package me.fulcanelly.trust.me.bro.listener.minecraft.packets;

import java.util.UUID;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import me.fulcanelly.trust.me.bro.hooks.packetevents.playerlocator.PlayerLocatorPacketHandler;

/** Handles Bukkit player lifecycle events relevant to player locator state. */
public final class PlayerLocatorLifecycleListener implements Listener {

    private final PlayerLocatorPacketHandler packetHandler;

    public PlayerLocatorLifecycleListener(PlayerLocatorPacketHandler packetHandler) {
        this.packetHandler = packetHandler;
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
}
