package me.fulcanelly.trust.me.bro.listener.minecraft;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.color.Color;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.world.waypoint.EmptyWaypointInfo;
import com.github.retrooper.packetevents.protocol.world.waypoint.TrackedWaypoint;
import com.github.retrooper.packetevents.protocol.world.waypoint.WaypointIcon;
import com.github.retrooper.packetevents.util.Either;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWaypoint;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWaypoint.Operation;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import me.fulcanelly.trust.me.bro.database.repository.local.trust.TrustRepository;

/** Owns the locator trust snapshot and reconciles each receiver's tracked waypoints. */
final class PlayerLocatorTracker {

    private final JavaPlugin plugin;
    private final TrustRepository trustRepository;

    private volatile Set<UUID> onlinePlayers = Set.of();
    private volatile Map<UUID, Set<UUID>> trustedPlayers = Map.of();

    /** Receiver UUID -> transmitter UUID -> last waypoint sent by the server. */
    private final Map<UUID, Map<UUID, TrackedWaypoint>> lastSeen = new ConcurrentHashMap<>();
    /** Waypoints currently visible to each receiver. */
    private final Map<UUID, Set<UUID>> shownToClient = new ConcurrentHashMap<>();

    PlayerLocatorTracker(JavaPlugin plugin, TrustRepository trustRepository) {
        this.plugin = plugin;
        this.trustRepository = trustRepository;
    }

    void start() {
        refresh();
        // On /reload, clients may still have dots sent before this listener was registered.
        for (Player receiver : Bukkit.getOnlinePlayers()) {
            UUID receiverId = receiver.getUniqueId();
            Set<UUID> trusted = trustedPlayers.getOrDefault(receiverId, Set.of());
            for (UUID targetId : onlinePlayers) {
                if (!targetId.equals(receiverId) && !trusted.contains(targetId)) {
                    PacketEvents.getAPI().getPlayerManager().sendPacket(
                            receiver,
                            new WrapperPlayServerWaypoint(Operation.UNTRACK, syntheticWaypoint(targetId)));
                }
            }
        }
    }

    /** Rebuild the trust snapshot on Bukkit's main thread. */
    void scheduleRefresh() {
        Bukkit.getScheduler().runTask(plugin, this::refresh);
    }

    void refresh() {
        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        Set<UUID> onlineIds = new HashSet<>();
        players.forEach(player -> onlineIds.add(player.getUniqueId()));
        onlinePlayers = Set.copyOf(onlineIds);

        Map<UUID, Set<UUID>> nextTrusted = new HashMap<>();
        try {
            Map<String, UUID> onlineByName = new HashMap<>();
            List<String> onlineNames = new ArrayList<>();
            players.forEach(player -> {
                onlineByName.put(player.getName(), player.getUniqueId());
                onlineNames.add(player.getName());
            });

            for (Player receiver : players) {
                Set<UUID> targets = new HashSet<>();
                for (String trustedName : trustRepository.findTrustedOnline(receiver.getName(), onlineNames)) {
                    UUID targetId = onlineByName.get(trustedName);
                    if (targetId != null && !targetId.equals(receiver.getUniqueId())) {
                        targets.add(targetId);
                    }
                }
                if (!targets.isEmpty()) {
                    nextTrusted.put(receiver.getUniqueId(), targets);
                }
            }
        } catch (SQLException e) {
            trustedPlayers = Map.of();
            plugin.getLogger().warning("Player locator trust refresh failed: " + e.getMessage());
            reconcile();
            return;
        }

        Map<UUID, Set<UUID>> snapshot = new HashMap<>();
        nextTrusted.forEach((receiver, targets) -> snapshot.put(receiver, Set.copyOf(targets)));
        trustedPlayers = Map.copyOf(snapshot);
        reconcile();
    }

    void forget(UUID playerId) {
        lastSeen.remove(playerId);
        shownToClient.remove(playerId);
        lastSeen.values().forEach(waypoints -> waypoints.remove(playerId));
        shownToClient.values().forEach(waypoints -> waypoints.remove(playerId));
    }

    void clear() {
        onlinePlayers = Set.of();
        trustedPlayers = Map.of();
        lastSeen.clear();
        shownToClient.clear();
    }

    void onPacketSend(PacketSendEvent event) {
        if (event.getPacketType() != PacketType.Play.Server.WAYPOINT
                || !(event.getPlayer() instanceof Player receiver)) {
            return;
        }

        WrapperPlayServerWaypoint wrapper = new WrapperPlayServerWaypoint(event);
        Either<UUID, String> identifier = wrapper.getWaypoint().getIdentifier();
        if (!identifier.isLeft()) {
            return;
        }

        UUID targetId = identifier.getLeft();
        UUID receiverId = receiver.getUniqueId();
        if (targetId.equals(receiverId) || !onlinePlayers.contains(targetId)) {
            return;
        }

        Map<UUID, TrackedWaypoint> seen = seenFor(receiverId);
        Set<UUID> shown = shownFor(receiverId);

        if (wrapper.getOperation() == Operation.UNTRACK) {
            seen.remove(targetId);
            shown.remove(targetId);
            return;
        }

        seen.put(targetId, wrapper.getWaypoint());
        if (!trustedPlayers.getOrDefault(receiverId, Set.of()).contains(targetId)) {
            shown.remove(targetId);
            wrapper.setOperation(Operation.UNTRACK);
            event.markForReEncode(true);
            return;
        }

        shown.add(targetId);
    }

    private void reconcile() {
        for (Map.Entry<UUID, Map<UUID, TrackedWaypoint>> receiverEntry : lastSeen.entrySet()) {
            UUID receiverId = receiverEntry.getKey();
            Player receiver = Bukkit.getPlayer(receiverId);
            if (receiver == null) {
                lastSeen.remove(receiverId);
                shownToClient.remove(receiverId);
                continue;
            }

            Map<UUID, TrackedWaypoint> seen = receiverEntry.getValue();
            Set<UUID> shown = shownFor(receiverId);
            Set<UUID> trusted = trustedPlayers.getOrDefault(receiverId, Set.of());

            for (Map.Entry<UUID, TrackedWaypoint> waypoint : seen.entrySet()) {
                UUID targetId = waypoint.getKey();
                if (!onlinePlayers.contains(targetId)) {
                    seen.remove(targetId);
                    shown.remove(targetId);
                    continue;
                }

                boolean shouldShow = trusted.contains(targetId);
                boolean isShown = shown.contains(targetId);
                if (shouldShow == isShown) {
                    continue;
                }

                Operation operation = shouldShow ? Operation.TRACK : Operation.UNTRACK;
                PacketEvents.getAPI().getPlayerManager().sendPacket(
                        receiver,
                        new WrapperPlayServerWaypoint(operation, waypoint.getValue()));

                if (shouldShow) {
                    shown.add(targetId);
                } else {
                    shown.remove(targetId);
                }
            }
        }
    }

    private TrackedWaypoint syntheticWaypoint(UUID targetId) {
        return new TrackedWaypoint(
                Either.createLeft(targetId),
                new WaypointIcon(WaypointIcon.ICON_STYLE_DEFAULT, Color.WHITE),
                EmptyWaypointInfo.EMPTY);
    }

    private Map<UUID, TrackedWaypoint> seenFor(UUID receiverId) {
        return lastSeen.computeIfAbsent(receiverId, ignored -> new ConcurrentHashMap<>());
    }

    private Set<UUID> shownFor(UUID receiverId) {
        return shownToClient.computeIfAbsent(receiverId, ignored -> ConcurrentHashMap.newKeySet());
    }
}
