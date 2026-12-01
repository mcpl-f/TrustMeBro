package me.fulcanelly.trust.me.bro.service.playerlocator;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import lombok.Value;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import me.fulcanelly.trust.me.bro.database.repository.local.trust.TrustRepository;

/**
 * Builds and publishes immutable online/trusted-player snapshots for packet handling.
 *
 * Bukkit player enumeration and database access happen only during refresh.
 * Packet callbacks read the volatile snapshot and never touch Bukkit or JDBC.
 */
@RequiredArgsConstructor
public final class PlayerLocatorTrustCache {

    private final JavaPlugin plugin;
    private final TrustRepository trustRepository;

    private volatile Snapshot snapshot = Snapshot.empty();

    /**
     * Rebuild the snapshot from currently online players and their trusted players.
     * On a database error, fail closed: online players remain known, but nobody is trusted.
     */
    public void refresh() {
        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        Set<UUID> onlineIds = new HashSet<>();
        Map<String, UUID> onlineByName = new HashMap<>();
        List<String> onlineNames = new ArrayList<>();

        players.forEach(player -> {
            onlineIds.add(player.getUniqueId());
            onlineByName.put(player.getName(), player.getUniqueId());
            onlineNames.add(player.getName());
        });

        Set<UUID> onlineSnapshot = Set.copyOf(onlineIds);
        Map<UUID, Set<UUID>> nextTrusted = new HashMap<>();
        try {
            for (Player receiver : players) {
                Set<UUID> targets = new HashSet<>();
                for (String trustedName : trustRepository.findTrustedOnline(receiver.getName(), onlineNames)) {
                    UUID targetId = onlineByName.get(trustedName);
                    if (targetId != null && !targetId.equals(receiver.getUniqueId())) {
                        targets.add(targetId);
                    }
                }
                if (!targets.isEmpty()) {
                    nextTrusted.put(receiver.getUniqueId(), Set.copyOf(targets));
                }
            }
        } catch (SQLException e) {
            snapshot = new Snapshot(onlineSnapshot, Map.of());
            plugin.getLogger().warning("Player locator trust refresh failed: " + e.getMessage());
            return;
        }

        snapshot = new Snapshot(onlineSnapshot, Map.copyOf(nextTrusted));
    }

    /** Return the immutable set of player UUIDs included in the latest online snapshot. */
    public Set<UUID> onlinePlayers() {
        return snapshot.getOnlinePlayers();
    }

    /** Check whether a player is included in the latest online snapshot. */
    public boolean isOnline(UUID playerId) {
        return snapshot.getOnlinePlayers().contains(playerId);
    }

    /** Check whether the viewer trusts the target in the latest snapshot. */
    public boolean isTrusted(UUID receiverId, UUID targetId) {
        return snapshot.getTrustedPlayers().getOrDefault(receiverId, Set.of()).contains(targetId);
    }

    /** Replace the current snapshot with an empty one during shutdown. */
    public void clear() {
        snapshot = Snapshot.empty();
    }

    /** Immutable data shared between the Bukkit and PacketEvents threads. */
    @Value
    private static class Snapshot {
        Set<UUID> onlinePlayers;
        Map<UUID, Set<UUID>> trustedPlayers;

        /** Create an empty snapshot for startup and shutdown. */
        private static Snapshot empty() {
            return new Snapshot(Set.of(), Map.of());
        }
    }
}
