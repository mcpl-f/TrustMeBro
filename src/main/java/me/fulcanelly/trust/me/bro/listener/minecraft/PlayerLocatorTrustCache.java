package me.fulcanelly.trust.me.bro.listener.minecraft;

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
 * Publishes an immutable snapshot used by the packet thread.
 *
 * Database access and Bukkit player enumeration happen only during refresh;
 * packet handling reads the already-built snapshot without touching either.
 */
@RequiredArgsConstructor
final class PlayerLocatorTrustCache {

    private final JavaPlugin plugin;
    private final TrustRepository trustRepository;

    private volatile Snapshot snapshot = Snapshot.empty();

    void refresh() {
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
            // Fail closed: online players remain known, but nobody is trusted until the next refresh.
            snapshot = new Snapshot(onlineSnapshot, Map.of());
            plugin.getLogger().warning("Player locator trust refresh failed: " + e.getMessage());
            return;
        }

        snapshot = new Snapshot(onlineSnapshot, Map.copyOf(nextTrusted));
    }

    Set<UUID> onlinePlayers() {
        return snapshot.getOnlinePlayers();
    }

    boolean isOnline(UUID playerId) {
        return snapshot.getOnlinePlayers().contains(playerId);
    }

    boolean isTrusted(UUID receiverId, UUID targetId) {
        return snapshot.getTrustedPlayers().getOrDefault(receiverId, Set.of()).contains(targetId);
    }

    void clear() {
        snapshot = Snapshot.empty();
    }

    @Value
    private static class Snapshot {
        Set<UUID> onlinePlayers;
        Map<UUID, Set<UUID>> trustedPlayers;

        private static Snapshot empty() {
            return new Snapshot(Set.of(), Map.of());
        }
    }
}
