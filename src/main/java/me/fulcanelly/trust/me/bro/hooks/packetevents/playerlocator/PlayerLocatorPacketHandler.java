package me.fulcanelly.trust.me.bro.hooks.packetevents.playerlocator;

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

import me.fulcanelly.trust.me.bro.service.playerlocator.PlayerLocatorTrustCache;

/**
 * Filters outgoing player waypoints and mirrors which dots each viewer sees.
 * A viewer sees a player's dot only if that player trusts the viewer.
 *
 * <pre>
 * Server sends WAYPOINT
 *          |
 *       remember
 *          |
 * online player who does not trust the viewer?
 *       /    \
 *     no      yes
 *      |       |
 *   forward  send UNTRACK
 *
 * Trust changes -> refresh trust snapshot -> synchronize already-seen waypoints
 * </pre>
 *
 * A hidden waypoint stays in {@code lastSeen}, so granting trust can restore it
 * immediately without waiting for the server to send another update.
 */
@RequiredArgsConstructor
public final class PlayerLocatorPacketHandler {

    private final JavaPlugin plugin;
    private final PlayerLocatorTrustCache trustCache;

    /** Viewer UUID -> waypoint state currently mirrored for that viewer. */
    private final Map<UUID, ReceiverWaypoints> receiverWaypoints = new ConcurrentHashMap<>();

    /** Initialize the trust snapshot and clear stale dots left on clients after a reload. */
    public void start() {
        refresh();

        for (Player receiver : Bukkit.getOnlinePlayers()) {
            UUID receiverId = receiver.getUniqueId();
            for (UUID targetId : trustCache.onlinePlayers()) {
                if (!targetId.equals(receiverId) && !trustCache.canSee(receiverId, targetId)) {
                    PacketEvents.getAPI().getPlayerManager().sendPacketSilently(
                            receiver,
                            new WrapperPlayServerWaypoint(Operation.UNTRACK, syntheticWaypoint(targetId)));
                }
            }
        }
    }

    /** Schedule a trust refresh on the Bukkit main thread. */
    public void scheduleRefresh() {
        Bukkit.getScheduler().runTask(plugin, this::refresh);
    }

    /** Refresh trust data, then synchronize waypoints already observed by this handler. */
    public void refresh() {
        trustCache.refresh();
        synchronizeWaypoints();
    }

    /**
     * Hide a joining player's dot until the scheduled refresh has loaded their trust.
     * Their waypoint may go out before {@code PlayerJoinEvent} (as on Paper) or after it; this covers both.
     */
    public void hideJoiningPlayer(UUID playerId) {
        trustCache.markOnline(playerId);
        synchronizeWaypoints();
    }

    /** Remove all cached state associated with a player who has left the server. */
    public void forget(UUID playerId) {
        receiverWaypoints.remove(playerId);
        receiverWaypoints.values().forEach(state -> {
            synchronized (state) {
                state.lastSeen.remove(playerId);
                state.shown.remove(playerId);
            }
        });
    }

    /** Re-send TRACK for dots hidden from online viewers before the plugin disables. */
    public void restoreHiddenWaypoints() {
        for (Map.Entry<UUID, ReceiverWaypoints> entry : receiverWaypoints.entrySet()) {
            Player receiver = Bukkit.getPlayer(entry.getKey());
            if (receiver == null) {
                continue;
            }

            ReceiverWaypoints state = entry.getValue();
            synchronized (state) {
                for (Map.Entry<UUID, TrackedWaypoint> waypoint : state.lastSeen.entrySet()) {
                    UUID targetId = waypoint.getKey();
                    if (state.shown.contains(targetId)
                            || !trustCache.isOnline(targetId)
                            || Bukkit.getPlayer(targetId) == null) {
                        continue;
                    }
                    PacketEvents.getAPI().getPlayerManager().sendPacketSilently(
                            receiver,
                            new WrapperPlayServerWaypoint(Operation.TRACK, waypoint.getValue()));
                    state.shown.add(targetId);
                }
            }
        }
    }

    /** Clear all packet and trust state during plugin shutdown. */
    public void clear() {
        trustCache.clear();
        receiverWaypoints.clear();
    }

    /**
     * Remember each player waypoint before deciding whether the viewer may see it.
     * PacketEvents invokes this from its packet-send pipeline; this method only
     * reads the immutable trust snapshot and never performs database access.
     */
    public void onPacketSend(PacketSendEvent event) {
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
        if (targetId.equals(receiverId)) {
            return;
        }

        ReceiverWaypoints state = stateFor(receiverId);
        synchronized (state) {
            if (wrapper.getOperation() == Operation.UNTRACK) {
                state.lastSeen.remove(targetId);
                state.shown.remove(targetId);
                return;
            }

            // Retain the original packet so a later trust grant can restore the waypoint.
            state.lastSeen.put(targetId, wrapper.getWaypoint());
            // A UUID missing from the snapshot passes through but is still remembered:
            // it is either a non-player
            // waypoint or a joining player, whose dot has to be taken back once they are known.
            if (trustCache.isOnline(targetId) && !trustCache.canSee(receiverId, targetId)) {
                state.shown.remove(targetId);
                wrapper.setOperation(Operation.UNTRACK);
                event.markForReEncode(true);
                return;
            }

            if (wrapper.getOperation() != Operation.TRACK && !state.shown.contains(targetId)) {
                wrapper.setOperation(Operation.TRACK);
                event.markForReEncode(true);
            }

            state.shown.add(targetId);
        }
    }

    /**
     * Make the client's visible dots match the latest trust snapshot.
     * Only send a packet when the desired visibility differs from our client-state mirror.
     */
    private void synchronizeWaypoints() {
        for (Map.Entry<UUID, ReceiverWaypoints> entry : receiverWaypoints.entrySet()) {
            UUID receiverId = entry.getKey();
            Player receiver = Bukkit.getPlayer(receiverId);
            if (receiver == null) {
                receiverWaypoints.remove(receiverId);
                continue;
            }

            ReceiverWaypoints state = entry.getValue();
            synchronized (state) {
                for (Map.Entry<UUID, TrackedWaypoint> waypoint : state.lastSeen.entrySet()) {
                    UUID targetId = waypoint.getKey();
                    if (!trustCache.isOnline(targetId)) {
                        state.lastSeen.remove(targetId);
                        state.shown.remove(targetId);
                        continue;
                    }

                    boolean shouldShow = trustCache.canSee(receiverId, targetId);
                    boolean isShown = state.shown.contains(targetId);
                    if (shouldShow == isShown) {
                        continue;
                    }

                    Operation operation = shouldShow ? Operation.TRACK : Operation.UNTRACK;
                    // Silently: a normal send re-enters onPacketSend, where our own UNTRACK would erase lastSeen.
                    PacketEvents.getAPI().getPlayerManager().sendPacketSilently(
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
    }

    /** Build the minimal waypoint payload required to clear a stale client-side dot. */
    private TrackedWaypoint syntheticWaypoint(UUID targetId) {
        return new TrackedWaypoint(
                Either.createLeft(targetId),
                new WaypointIcon(WaypointIcon.ICON_STYLE_DEFAULT, Color.WHITE),
                EmptyWaypointInfo.EMPTY);
    }

    /** Return the mutable waypoint state for a viewer, creating it on first use. */
    private ReceiverWaypoints stateFor(UUID receiverId) {
        return receiverWaypoints.computeIfAbsent(receiverId, ignored -> new ReceiverWaypoints());
    }

    /**
     * Server's latest waypoint data and our mirror of what the viewer currently sees.
     * Both collections are concurrent because packet callbacks and Bukkit refreshes
     * can update this state from different threads.
     */
    private static final class ReceiverWaypoints {
        private final Map<UUID, TrackedWaypoint> lastSeen = new ConcurrentHashMap<>();
        private final Set<UUID> shown = ConcurrentHashMap.newKeySet();
    }
}
