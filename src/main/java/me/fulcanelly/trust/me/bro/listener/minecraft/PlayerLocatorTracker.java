package me.fulcanelly.trust.me.bro.listener.minecraft;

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

import lombok.RequiredArgsConstructor;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Keeps each viewer's waypoint state in sync with their trust snapshot.
 *
 * <pre>
 * Server WAYPOINT
 *      |
 *  remember it
 *      |
 *  trusted? -- yes --> forward
 *      |
 *      no
 *      v
 *  rewrite as UNTRACK
 *
 * Trust change -> refresh snapshot -> reconcile cached waypoints -> TRACK / UNTRACK
 * </pre>
 *
 * The latest waypoint is retained even when hidden: if trust is granted later,
 * the tracker can send TRACK immediately instead of waiting for another update.
 */
@RequiredArgsConstructor
final class PlayerLocatorTracker {

    private final JavaPlugin plugin;
    private final PlayerLocatorTrustCache trustCache;

    /** Receiver UUID -> the waypoint state maintained for that receiver. */
    private final Map<UUID, ReceiverWaypoints> receiverWaypoints = new ConcurrentHashMap<>();

    void start() {
        refresh();

        // On /reload, clients may still have dots sent before this listener was registered.
        for (Player receiver : Bukkit.getOnlinePlayers()) {
            UUID receiverId = receiver.getUniqueId();
            for (UUID targetId : trustCache.onlinePlayers()) {
                if (!targetId.equals(receiverId) && !trustCache.isTrusted(receiverId, targetId)) {
                    PacketEvents.getAPI().getPlayerManager().sendPacket(
                            receiver,
                            new WrapperPlayServerWaypoint(Operation.UNTRACK, syntheticWaypoint(targetId)));
                }
            }
        }
    }

    /** Rebuild trust state on the main thread, then reconcile already-seen waypoints. */
    void scheduleRefresh() {
        Bukkit.getScheduler().runTask(plugin, this::refresh);
    }

    void refresh() {
        trustCache.refresh();
        reconcile();
    }

    void forget(UUID playerId) {
        receiverWaypoints.remove(playerId);
        receiverWaypoints.values().forEach(state -> {
            state.lastSeen.remove(playerId);
            state.shown.remove(playerId);
        });
    }

    void clear() {
        trustCache.clear();
        receiverWaypoints.clear();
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
        if (targetId.equals(receiverId) || !trustCache.isOnline(targetId)) {
            return;
        }

        ReceiverWaypoints state = stateFor(receiverId);
        if (wrapper.getOperation() == Operation.UNTRACK) {
            state.lastSeen.remove(targetId);
            state.shown.remove(targetId);
            return;
        }

        // Keep the original data so a later trust grant can restore the waypoint.
        state.lastSeen.put(targetId, wrapper.getWaypoint());
        if (!trustCache.isTrusted(receiverId, targetId)) {
            state.shown.remove(targetId);
            wrapper.setOperation(Operation.UNTRACK);
            event.markForReEncode(true);
            return;
        }

        state.shown.add(targetId);
    }

    private void reconcile() {
        for (Map.Entry<UUID, ReceiverWaypoints> entry : receiverWaypoints.entrySet()) {
            UUID receiverId = entry.getKey();
            Player receiver = Bukkit.getPlayer(receiverId);
            if (receiver == null) {
                receiverWaypoints.remove(receiverId);
                continue;
            }

            ReceiverWaypoints state = entry.getValue();
            for (Map.Entry<UUID, TrackedWaypoint> waypoint : state.lastSeen.entrySet()) {
                UUID targetId = waypoint.getKey();
                if (!trustCache.isOnline(targetId)) {
                    state.lastSeen.remove(targetId);
                    state.shown.remove(targetId);
                    continue;
                }

                boolean shouldShow = trustCache.isTrusted(receiverId, targetId);
                boolean isShown = state.shown.contains(targetId);
                if (shouldShow == isShown) {
                    continue;
                }

                Operation operation = shouldShow ? Operation.TRACK : Operation.UNTRACK;
                PacketEvents.getAPI().getPlayerManager().sendPacket(
                        receiver,
                        new WrapperPlayServerWaypoint(operation, waypoint.getValue()));

                if (shouldShow) {
                    state.shown.add(targetId);
                } else {
                    state.shown.remove(targetId);
                }
            }
        }
    }

    /** UNTRACK needs only the target identifier; after reload there is no cached waypoint to reuse. */
    private TrackedWaypoint syntheticWaypoint(UUID targetId) {
        return new TrackedWaypoint(
                Either.createLeft(targetId),
                new WaypointIcon(WaypointIcon.ICON_STYLE_DEFAULT, Color.WHITE),
                EmptyWaypointInfo.EMPTY);
    }

    private ReceiverWaypoints stateFor(UUID receiverId) {
        return receiverWaypoints.computeIfAbsent(receiverId, ignored -> new ReceiverWaypoints());
    }

    /**
     * The server's latest waypoint data and our mirror of what this receiver currently sees.
     * Both are updated from packet and main threads, so their collections are concurrent.
     */
    private static final class ReceiverWaypoints {
        private final Map<UUID, TrackedWaypoint> lastSeen = new ConcurrentHashMap<>();
        private final Set<UUID> shown = ConcurrentHashMap.newKeySet();
    }
}
