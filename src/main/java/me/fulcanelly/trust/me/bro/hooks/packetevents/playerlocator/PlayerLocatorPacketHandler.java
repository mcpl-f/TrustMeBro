package me.fulcanelly.trust.me.bro.hooks.packetevents.playerlocator;

import java.util.Map;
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
 * Filters outgoing player waypoints.
 * A viewer sees a player's dot only if that player trusts the viewer.
 *
 * <pre>
 * Server sends TRACK / UPDATE
 *          |
 *       remember
 *          |
 * online player who does not trust the viewer?
 *       /    \
 *     no      yes
 *      |       |
 * send TRACK  send UNTRACK
 *
 * Trust changes -> refresh trust snapshot -> resend every remembered waypoint
 * </pre>
 *
 * What is on a viewer's screen is not tracked: for the client TRACK means "add
 * or replace" and UNTRACK means "remove if present", so both are safe to send
 * without knowing it.
 */
@RequiredArgsConstructor
public final class PlayerLocatorPacketHandler {

    private final JavaPlugin plugin;
    private final PlayerLocatorTrustCache trustCache;

    /**
     * Viewer UUID -> target UUID -> latest waypoint the server sent to that viewer,
     * hidden ones included.
     * <p>
     * Why it is stored: the server knows nothing about trust, so a trust change
     * sends no packet, and a target who stands still may produce none for a long
     * time. To show a newly allowed dot right away we have to send it ourselves,
     * and this is our only copy of its data. Joins depend on it too: the first
     * dots usually arrive before the joiner's trust is loaded and get hidden.
     * (Hiding a dot needs no copy, the UUID is enough.)
     * <p>
     * Concurrent: packet callbacks and Bukkit refreshes use it from different
     * threads.
     */
    private final Map<UUID, Map<UUID, TrackedWaypoint>> lastSeen = new ConcurrentHashMap<>();

    /**
     * Initialize the trust snapshot and clear stale dots left on clients after a
     * reload.
     */
    public void start() {
        refresh();

        for (Player receiver : Bukkit.getOnlinePlayers()) {
            UUID receiverId = receiver.getUniqueId();
            for (UUID targetId : trustCache.onlinePlayers()) {
                if (!targetId.equals(receiverId) && !trustCache.canSee(receiverId, targetId)) {
                    PacketEvents.getAPI()
                            .getPlayerManager()
                            .sendPacketSilently(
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

    /**
     * Refresh trust data, then synchronize waypoints already observed by this
     * handler.
     */
    public void refresh() {
        trustCache.refresh();
        synchronizeWaypoints();
    }

    /**
     * Hide a joining player's dot until the scheduled refresh has loaded their
     * trust.
     * Their waypoint may go out before {@code PlayerJoinEvent} (as on Paper) or
     * after it; this covers both.
     */
    public void hideJoiningPlayer(UUID playerId) {
        trustCache.markOnline(playerId);
        synchronizeWaypoints();
    }

    /** Forget a player who has left the server, both as a viewer and as a target. */
    public void forget(UUID playerId) {
        lastSeen.remove(playerId);
        lastSeen.values().forEach(waypoints -> waypoints.remove(playerId));
    }

    /** Clear all packet and trust state during plugin shutdown. */
    public void clear() {
        trustCache.clear();
        lastSeen.clear();
    }

    /**
     * Remember each player waypoint, then send it as TRACK if the viewer may see
     * it and as UNTRACK if not.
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

        Map<UUID, TrackedWaypoint> waypoints = lastSeen.computeIfAbsent(receiverId, ignored -> new ConcurrentHashMap<>());
        if (wrapper.getOperation() == Operation.UNTRACK) {
            waypoints.remove(targetId);
            return;
        }

        // Remember first, read trust second: if trust changes in between, the
        // refresh finds this entry and corrects what we are about to send.
        waypoints.put(targetId, wrapper.getWaypoint());
        // A UUID missing from the snapshot counts as visible: it is either a
        // non-player waypoint or a joining player, whose dot is taken back once
        // they are known.
        boolean hidden = trustCache.isOnline(targetId) && !trustCache.canSee(receiverId, targetId);
        // An allowed UPDATE becomes TRACK too: the client silently ignores an
        // UPDATE for a dot we removed earlier, while TRACK brings it back.
        wrapper.setOperation(hidden ? Operation.UNTRACK : Operation.TRACK);
        event.markForReEncode(true);
    }

    /**
     * Apply the latest trust snapshot to every remembered waypoint.
     * All of them are resent, changed or not: repeating TRACK or UNTRACK is
     * harmless, and refreshes happen only on join, quit and trust change.
     */
    private void synchronizeWaypoints() {
        for (Map.Entry<UUID, Map<UUID, TrackedWaypoint>> viewer : lastSeen.entrySet()) {
            UUID receiverId = viewer.getKey();
            Player receiver = Bukkit.getPlayer(receiverId);
            if (receiver == null) {
                lastSeen.remove(receiverId);
                continue;
            }

            Map<UUID, TrackedWaypoint> waypoints = viewer.getValue();
            for (Map.Entry<UUID, TrackedWaypoint> waypoint : waypoints.entrySet()) {
                UUID targetId = waypoint.getKey();
                // A player who left, or a non-player waypoint, which we never hide.
                if (!trustCache.isOnline(targetId)) {
                    waypoints.remove(targetId);
                    continue;
                }

                Operation operation = trustCache.canSee(receiverId, targetId) ? Operation.TRACK : Operation.UNTRACK;
                // Silently: a normal send re-enters onPacketSend, where our own
                // UNTRACK would erase the entry.
                PacketEvents.getAPI().getPlayerManager().sendPacketSilently(
                        receiver,
                        new WrapperPlayServerWaypoint(operation, waypoint.getValue()));
            }
        }
    }

    /**
     * Build the minimal waypoint payload required to clear a stale client-side dot.
     */
    private TrackedWaypoint syntheticWaypoint(UUID targetId) {
        return new TrackedWaypoint(
                Either.createLeft(targetId),
                new WaypointIcon(WaypointIcon.ICON_STYLE_DEFAULT, Color.WHITE),
                EmptyWaypointInfo.EMPTY);
    }
}
