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
 * Builds and publishes immutable online/visibility snapshots for packet
 * handling.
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
     * Rebuild the snapshot from trust edges between currently online players.
     * On a database error, fail closed: online players remain known, but nobody is
     * trusted.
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
        Map<UUID, Set<UUID>> nextVisible = new HashMap<>();
        try {
            for (TrustRepository.TrustEdge edge : trustRepository.findOnlineTrustEdges(onlineNames)) {
                UUID ownerId = onlineByName.get(edge.ownerPlayer());
                UUID trustedId = onlineByName.get(edge.trustedPlayer());
                if (ownerId == null || trustedId == null || ownerId.equals(trustedId)) {
                    continue;
                }
                // Trusting someone shares your dot with them: the trusted player is the viewer.
                nextVisible.computeIfAbsent(trustedId, ignored -> new HashSet<>()).add(ownerId);
            }
            nextVisible.replaceAll((viewerId, targets) -> Set.copyOf(targets));
        } catch (SQLException e) {
            snapshot = new Snapshot(onlineSnapshot, Map.of());
            plugin.getLogger().warning("Player locator trust refresh failed: " + e.getMessage());
            return;
        }

        snapshot = new Snapshot(onlineSnapshot, Map.copyOf(nextVisible));
    }

    /**
     * Add a joining player to the online snapshot before the next refresh. Main
     * thread only.
     */
    public void markOnline(UUID playerId) {
        Set<UUID> online = new HashSet<>(snapshot.getOnlinePlayers());
        online.add(playerId);
        snapshot = new Snapshot(Set.copyOf(online), snapshot.getVisibleTargets());
    }

    /**
     * Return the immutable set of player UUIDs included in the latest online
     * snapshot.
     */
    public Set<UUID> onlinePlayers() {
        return snapshot.getOnlinePlayers();
    }

    /** Check whether a player is included in the latest online snapshot. */
    public boolean isOnline(UUID playerId) {
        return snapshot.getOnlinePlayers().contains(playerId);
    }

    /**
     * Check whether the viewer may see the target's dot: the target trusts the
     * viewer in the latest snapshot.
     */
    public boolean canSee(UUID viewerId, UUID targetId) {
        return snapshot.getVisibleTargets()
                .getOrDefault(viewerId, Set.of())
                .contains(targetId);
    }

    /** Replace the current snapshot with an empty one during shutdown. */
    public void clear() {
        snapshot = Snapshot.empty();
    }

    /** Immutable data shared between the Bukkit and PacketEvents threads. */
    @Value
    private static class Snapshot {
        Set<UUID> onlinePlayers;
        Map<UUID, Set<UUID>> visibleTargets;

        /** Create an empty snapshot for startup and shutdown. */
        private static Snapshot empty() {
            return new Snapshot(Set.of(), Map.of());
        }
    }
}
