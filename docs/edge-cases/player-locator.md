# Player locator filtering: edge cases and bottlenecks

The feature filters the vanilla player locator bar (Minecraft 1.21.6+) through PacketEvents.
**A player's dot is shown only to players they trust.**

Nothing on this page has been reproduced on a live server. Check the evidence of a case before
relying on it. Status and evidence words are explained in the [index](README.md).

In all examples **Alice** owns the dot and **Bob** is looking at his locator bar.

## Who sees whom

| Trust | Bob sees Alice | Alice sees Bob |
|---|---|---|
| none | no | no |
| Alice trusts Bob | yes | no |
| Bob trusts Alice | no | yes |
| both | yes | yes |

A report only removes the reporter's own trust. If Alice reports Bob, Bob loses Alice's dot, and
Alice still sees Bob for as long as Bob trusts her.

## How it works

```text
  MAIN THREAD                                NETTY THREAD (of Bob's connection)
  -----------                                ----------------------------------
  join / quit / trust change                 server queued a WAYPOINT packet for Bob
            |                                              |
            v                                              v
  TrustCache.refresh()                       PacketHandler.onPacketSend()
    online players + SQLite                                |
            |                                              |
            |  publishes                            reads  |
            v                                              v
          +--------------------------------------------------+
          |  snapshot: who is online, who may see whom       |
          +--------------------------------------------------+
            |                                              |
            v                                              v
  synchronizeWaypoints()                     sends the packet on as
    resends everything remembered              TRACK or UNTRACK
    as TRACK or UNTRACK                                    |
            |                                              |
            v             both threads use                 v
          +--------------------------------------------------+
          |  per viewer:  lastSeen = latest data from server |
          +--------------------------------------------------+
```

Trust changes made from Telegram arrive on a third thread. It writes to the database and only
schedules a refresh on the main thread.

**Why `lastSeen` exists:** a trust change sends no packet, and a target who stands still may
produce none for a long time (the vanilla server sends a position `UPDATE` only after the target
changes block; Source: 26.3 `WaypointTransmitter`). Restoring a dot right away needs our own copy.

**Why there is no record of what Bob sees:** the client does not need one from us.

| Packet | What the client does (Source: 26.3 `ClientWaypointManager`; older clients not checked) |
|---|---|
| `TRACK` | adds the waypoint or replaces it |
| `UNTRACK` | removes it, if present |
| `UPDATE` | changes it if present, **silently ignores it** otherwise |

**Why a netty/main overlap usually heals itself:** netty remembers a waypoint *before* it reads the
snapshot, and a silent send from the main thread is queued on Bob's event loop behind the packet
being handled. So if the snapshot changes mid-packet, synchronize finds the entry and its packet
arrives last. What is left is PL-14.

### What the filter does with a packet

| The packet | The filter |
|---|---|
| is about Bob himself, or its id is not a UUID | forwards it, remembers nothing |
| is the server's `UNTRACK` | forwards it, forgets the waypoint |
| is about a UUID the snapshot does not know (non-player waypoint, or a player not noticed yet) | sends it as `TRACK`, remembers it |
| is about an online player who trusts Bob | sends it as `TRACK`, remembers it |
| is about an online player who does not trust Bob | sends it as `UNTRACK`, remembers it |

## Summary

| ID | Case | Status | Evidence |
|---|---|---|---|
| [PL-01](#pl-01-our-own-packets-came-back-into-the-filter) | Our own packets came back into the filter | Closed | Source |
| [PL-02](#pl-02-a-joining-players-dot-leaves-before-the-join-is-handled) | A joining player's dot leaves before the join is handled | Closed | Source, Test (snapshot only) |
| [PL-03](#pl-03-the-packet-thread-overlaps-with-join-handling) | The packet thread overlaps with join handling | Closed | Code, Source |
| [PL-04](#pl-04-trust-is-granted-while-an-update-is-in-flight) | Trust is granted while an `UPDATE` is in flight | Closed | Code, Source |
| [PL-05](#pl-05-trust-is-revoked-while-the-first-track-is-in-flight) | Trust is revoked while the first `TRACK` is in flight | Closed | Code, Source |
| [PL-06](#pl-06-disabling-the-plugin-does-not-bring-hidden-dots-back) | Disabling the plugin does not bring hidden dots back | Open | Code, Source |
| [PL-07](#pl-07-after-a-reload-a-new-trust-may-have-nothing-to-restore) | After a reload a new trust may have nothing to restore | Narrowed | Code, Source |
| [PL-08](#pl-08-late-packets-after-a-quit) | Late packets after a quit | Closed | Code |
| [PL-09](#pl-09-the-database-fails-during-a-refresh) | The database fails during a refresh | By design | Code |
| [PL-10](#pl-10-trust-is-stored-by-player-name) | Trust is stored by player name | By design | Code |
| [PL-11](#pl-11-packetevents-may-not-know-the-joining-viewer-yet) | PacketEvents may not know the joining viewer yet | Unknown | Source (Paper only) |
| [PL-12](#pl-12-old-packetevents-or-old-server) | Old PacketEvents or old server | Narrowed | Source, Code, Unverified |
| [PL-13](#pl-13-other-packet-plugins-do-not-see-our-packets) | Other packet plugins do not see our packets | By design | Source |
| [PL-14](#pl-14-a-refresh-overtakes-a-server-packet) | A refresh overtakes a server packet | Open | Code, Source |

## Cases

### PL-01. Our own packets came back into the filter

**Status:** Closed. **Evidence:** Source (PacketEvents 2.10.1 bytecode).

```text
  Alice revokes trust
    synchronize --sendPacket(UNTRACK)--> onPacketSend
                                           "the server removed this waypoint"
                                           -> lastSeen.remove(Alice)      <- data lost
  Alice trusts Bob again
    synchronize: nothing remembered -> no TRACK
```

**Player sees:** the dot does not come back after trust is granted again.
**Why:** `sendPacket` runs the packet through all listeners, including ours.
**Fix:** the handler sends with `sendPacketSilently`.

### PL-02. A joining player's dot leaves before the join is handled

**Status:** Closed. **Evidence:** Source (Paper `main`, `PlayerList.placeNewPlayer`, checked
2026-12-02), Test (snapshot only, the packet handler has no test).

Paper adds the player to the world, which sends their waypoint, **before** `PlayerJoinEvent`.
Spigot is believed to do it after the event (unverified). Both orders must work.

```text
  MAIN                                        NETTY (Bob)
  add Alice to the world  ----TRACK----->     Alice unknown: forward, but REMEMBER
  PlayerJoinEvent
    hideJoiningPlayer(Alice)
      markOnline + synchronize ----UNTRACK--> dot removed
  next tick
    refresh + synchronize ------TRACK-------> only if Alice trusts Bob
```

**Player sees:** someone Alice trusts gets her dot one tick late. Others see it at most for the
instant between the two packets.
**Why it was a bug:** an unknown UUID used to be forwarded and forgotten, so nothing could take
the dot back until Alice moved.
**Fix:** unknown UUIDs are remembered, and `hideJoiningPlayer` runs inside the join event.
Non-player waypoints are remembered too; the next synchronize drops them without sending anything.

### PL-03. The packet thread overlaps with join handling

**Status:** Closed. **Evidence:** Code; Source (PacketEvents 2.10.1 bytecode: a silent send is a
Netty `writeAndFlush`).

```text
  NETTY (Bob)                                 MAIN
  lastSeen.put(Alice)
  is Alice online? -> no
                                              markOnline(Alice)
                                              synchronize: Alice is remembered -> UNTRACK,
                                                           queued behind the current packet
  send TRACK
  send the queued UNTRACK
```

**Player sees:** nothing lasting, at most an instant flash.
**Why it was a bug:** synchronize skipped dots missing from a separate `shown` set, which netty
filled only after reading the snapshot.
**Fix:** `shown` is gone. Netty remembers before it reads the snapshot, and synchronize resends
every remembered waypoint.

### PL-04. Trust is granted while an `UPDATE` is in flight

**Status:** Closed. **Evidence:** Code; Source (26.3 client bytecode).

```text
  MAIN                                        NETTY (Bob)
  refresh publishes "Bob may see Alice"
                                              UPDATE(Alice): allowed -> sent as TRACK
  synchronize: TRACK(Alice) again, harmless
```

**Player sees:** the dot appears.
**Why it was a bug:** the allowed `UPDATE` was forwarded unchanged, the client ignored it because
it did not have the waypoint, and synchronize believed the dot was already shown.
**Fix:** allowed packets always leave as `TRACK`.

### PL-05. Trust is revoked while the first `TRACK` is in flight

**Status:** Closed. **Evidence:** Code; Source (as PL-03).

```text
  NETTY (Bob)                                 MAIN
  lastSeen.put(Alice)
  TRACK(Alice): allowed (old snapshot)
                                              refresh publishes "Bob may not see Alice"
                                              synchronize: UNTRACK, queued behind the TRACK
  send TRACK
  send the queued UNTRACK
```

**Player sees:** nothing lasting.
**Why it was a bug:** same as PL-03.
**Fix:** same as PL-03.

### PL-06. Disabling the plugin does not bring hidden dots back

**Status:** Open. **Evidence:** Code; Source (26.3 client bytecode).

```text
  plugin disable
    unregister the packet listener
    clear all state                 <- nobody sends TRACK for the hidden dots
  Alice moves
    server --UPDATE(Alice)--> Bob, whose client ignores it
```

**Player sees:** hidden dots stay missing until the server sends a new `TRACK`. A server stop is
not affected: everyone is disconnected anyway.
**Fix idea:** in `shutdown`, send a silent `TRACK` for everything in `lastSeen` before clearing.

### PL-07. After a reload a new trust may have nothing to restore

**Status:** Narrowed. **Evidence:** Code; Source (26.3 client bytecode).

```text
  plugin enable with players online
    start(): send a made-up UNTRACK for every pair without trust
             (real waypoint data is not known yet)
  Alice has not moved since, and now trusts Bob
    synchronize: nothing in lastSeen -> nothing to send
  Alice moves
    server --UPDATE--> allowed, sent as TRACK --> the dot appears
```

**Player sees:** the dot is missing until the server sends something about Alice.
**Fix:** sending allowed `UPDATE`s as `TRACK` brings the dot back then. Nothing can restore it
earlier, because we have no data.

### PL-08. Late packets after a quit

**Status:** Closed. **Evidence:** Code.

```text
  PlayerQuitEvent: forget(Alice)        late packets may still pass the filter
  next tick: refresh + synchronize      Alice is offline -> entries dropped, nothing sent
```

**Player sees:** nothing. Late packets can recreate state for Alice, as a target or as a viewer;
a later synchronize removes it.

### PL-09. The database fails during a refresh

**Status:** By design. **Evidence:** Code.

```text
  refresh -> SQLException -> snapshot: everyone online, nobody trusted -> all dots hidden
```

**Player sees:** all player dots disappear. There is no retry: they return after the next
successful refresh, which needs a join, quit or trust change.
**Why:** hiding too much is safer than showing too much.
**Exception:** an error that is not an `SQLException` leaves the old snapshot in place, so a
revoked trust can stay visible.

### PL-10. Trust is stored by player name

**Status:** By design (data model of the whole plugin). **Evidence:** Code.

| Event | Result |
|---|---|
| Bob changes his name | Alice's trust stays on the old name, Bob loses her dot |
| Someone else takes Bob's old name | they get Alice's dot |
| Name differs only in letter case | no match, names are compared exactly |

Waypoints use UUIDs, so each refresh maps the names of online players to UUIDs.
**Fix idea:** store UUIDs in `trust_edges`.

### PL-11. PacketEvents may not know the joining viewer yet

**Status:** Unknown. **Evidence:** Source (PacketEvents 2.10.1 bytecode).

```text
  packet for joining Bob -> event.getPlayer() is not a Player yet
                         -> filter skips it, nothing remembered
```

**Player would see:** the joining player sees dots they should not, until those players move.
**Current Paper:** should not happen. PacketEvents holds the joiner's outgoing packets until it has
attached the player in its own `PlayerJoinEvent` handler.
**Other servers:** not checked.
**Fix idea:** identify the viewer by `event.getUser().getUUID()`.

### PL-12. Old PacketEvents or old server

**Status:** Narrowed. **Evidence:** Source (PacketEvents 2.10.1 bytecode), Code, Unverified.

```text
  startup: TrustSysBootstrap.playerLocator
    disabled in config?          -> off, logged
    PacketEvents not enabled?    -> off, logged
    isSupportedServer() false?   -> off, logged   (older than 1.21.6, or not identified)
    LinkageError?                -> off, logged
    otherwise                    -> on, logged
```

| Situation | Result |
|---|---|
| Server older than 1.21.6 | the integration is not activated |
| PacketEvents too old to know 1.21.6 | the version check throws `LinkageError`, which is caught |
| Server version PacketEvents cannot identify | it reports 1.8.8, so filtering stays off even on a newer server |
| PacketEvents that knows 1.21.6 but lacks the waypoint API | Unverified: `register()` and packet callbacks are outside the `LinkageError` catch |

### PL-13. Other packet plugins do not see our packets

**Status:** By design (the price of PL-01). **Evidence:** Source.

Our `TRACK` is sent silently, with the data we saw at normal listener priority. A plugin that
hides or rewrites waypoints later in the chain does not get to act on the restored dot.

### PL-14. A refresh overtakes a server packet

**Status:** Open. **Evidence:** Code; Source (as PL-03).

```text
  MAIN                                        NETTY (Bob)
  server queues UNTRACK(Alice)
  synchronize: Alice still in lastSeen
               -> TRACK, queued after it
                                              server's UNTRACK: forget Alice, send it
                                              send our TRACK        <- the dot is back
```

**Player would see:** a dot the server removed returns and stays until the server tracks that
player again, or Bob reconnects. With a queued `UPDATE` instead, the dot only shows a slightly old
position until the next packet.
**When:** a refresh has to run while netty has not yet handled a packet the server just queued.
The window is tiny.
**Why:** synchronize reads `lastSeen` before older server packets have updated it.
**Fix idea:** run the per-viewer part of synchronize on that connection's event loop.

## Bottlenecks

| Bottleneck | Where | Grows with | Possible improvement |
|---|---|---|---|
| SQLite query on the main thread | `PlayerLocatorTrustCache.refresh` | every join, quit and trust change | query off the main thread, publish on it |
| One shared database connection lock | `SqliteJdbi.withHandle` | other database work can make a tick wait | same as above |
| Refreshes are not merged | `PlayerLocatorPacketHandler.scheduleRefresh` | N joins in one tick give N refreshes | keep at most one pending refresh |
| Every refresh resends everything | `synchronizeWaypoints` | one packet per viewer-target pair; runs twice per join | synchronize only the affected player |
| Hidden dots still cost traffic | `onPacketSend` | every `UPDATE` of a hidden pair is sent as `UNTRACK` | cancel it when the client surely has no dot |
| No periodic refresh | refresh triggers | after PL-09, or a manual database edit | a slow repeating refresh |

## Where the code is

| Part | File |
|---|---|
| Packet filter and per-viewer state | [PlayerLocatorPacketHandler](../../src/main/java/me/fulcanelly/trust/me/bro/hooks/packetevents/playerlocator/PlayerLocatorPacketHandler.java) |
| Register and shutdown | [PlayerLocatorHook](../../src/main/java/me/fulcanelly/trust/me/bro/hooks/packetevents/playerlocator/PlayerLocatorHook.java) |
| Snapshot | [PlayerLocatorTrustCache](../../src/main/java/me/fulcanelly/trust/me/bro/service/playerlocator/PlayerLocatorTrustCache.java) |
| Join and quit | [PlayerLocatorLifecycleListener](../../src/main/java/me/fulcanelly/trust/me/bro/listener/minecraft/packets/PlayerLocatorLifecycleListener.java) |
| Trust changes that trigger a refresh | [TrustDecisionService](../../src/main/java/me/fulcanelly/trust/me/bro/service/core/TrustDecisionService.java) |
| Query | [find-online-trust-edges.sql](../../src/main/resources/sql/trust/find-online-trust-edges.sql) |
