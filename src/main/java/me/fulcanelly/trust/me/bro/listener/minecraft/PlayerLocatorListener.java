package me.fulcanelly.trust.me.bro.listener.minecraft;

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

/** Bukkit and PacketEvents adapter for the optional player locator integration. */
public final class PlayerLocatorListener extends PacketListenerAbstract implements PlayerLocatorIntegration {

    private final PlayerLocatorTracker tracker;

    public PlayerLocatorListener(JavaPlugin plugin, TrustRepository trustRepository) {
        super(PacketListenerPriority.NORMAL);
        tracker = new PlayerLocatorTracker(
                plugin,
                new PlayerLocatorTrustCache(plugin, trustRepository));
    }

    @Override
    public void register() {
        PacketEvents.getAPI().getEventManager().registerListener(this);
        tracker.start();
    }

    @Override
    public void shutdown() {
        if (PacketEvents.getAPI() != null && PacketEvents.getAPI().isInitialized()) {
            PacketEvents.getAPI().getEventManager().unregisterListener(this);
        }
        tracker.clear();
    }

    @Override
    public void scheduleRefresh() {
        tracker.scheduleRefresh();
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        tracker.scheduleRefresh();
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        tracker.forget(playerId);
        tracker.scheduleRefresh();
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        tracker.onPacketSend(event);
    }
}
