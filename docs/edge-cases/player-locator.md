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
  synchronizeWaypoints()                     rewrites or forwards the packet
    sends TRACK / UNTRACK                                  |
            |                                              |
            v            both threads write                v
          +--------------------------------------------------+
          |  per viewer:  lastSeen = latest data from server |
          |               shown    = dots we think he has    |
          +--------------------------------------------------+
```

Trust changes made from Telegram arrive on a third thread. It writes to the database and only
schedules a refresh on the main thread.

**The root of most races:** "read the snapshot, then update `shown`" (netty) and "publish the
snapshot, then compare with `shown`" (main) are not atomic with each other.

### What the filter does with a packet

| The packet | The filter |
|---|---|
| is about Bob himself, or its id is not a UUID | forwards it, remembers nothing |
| is the server's `UNTRACK` | forwards it, forgets the waypoint |
| is about a UUID the snapshot does not know (non-player waypoint, or a player not noticed yet) | forwards it, remembers it |
| is about an online player who trusts Bob | forwards it, remembers it |
| is about an online player who does not trust Bob | turns it into `UNTRACK`, remembers it |

## Summary

| ID | Case | Status | Evidence |
|---|---|---|---|
| [PL-01](#pl-01-our-own-packets-came-back-into-the-filter) | Our own packets came back into the filter | Closed | Source |
| [PL-02](#pl-02-a-joining-players-dot-leaves-before-the-join-is-handled) | A joining player's dot leaves before the join is handled | Closed | Source, Test (snapshot only) |
| [PL-03](#pl-03-the-packet-thread-overlaps-with-join-handling) | The packet thread overlaps with join handling | Narrowed | Code |
| [PL-04](#pl-04-trust-is-granted-while-an-update-is-in-flight) | Trust is granted while an `UPDATE` is in flight | Open | Code, Unverified (client) |
| [PL-05](#pl-05-trust-is-revoked-while-the-first-track-is-in-flight) | Trust is revoked while the first `TRACK` is in flight | Open | Code |
| [PL-06](#pl-06-disabling-the-plugin-does-not-bring-hidden-dots-back) | Disabling the plugin does not bring hidden dots back | Open | Code, Unverified (client) |
| [PL-07](#pl-07-after-a-reload-a-new-trust-may-have-nothing-to-restore) | After a reload a new trust may have nothing to restore | Open | Code, Unverified (client) |
| [PL-08](#pl-08-late-packets-after-a-quit) | Late packets after a quit | Closed | Code |
| [PL-09](#pl-09-the-database-fails-during-a-refresh) | The database fails during a refresh | By design | Code |
| [PL-10](#pl-10-trust-is-stored-by-player-name) | Trust is stored by player name | By design | Code |
| [PL-11](#pl-11-packetevents-may-not-know-the-joining-viewer-yet) | PacketEvents may not know the joining viewer yet | Unknown | Source (Paper only) |
| [PL-12](#pl-12-old-packetevents-or-old-server) | Old PacketEvents or old server | Narrowed | Source, Code, Unverified |
| [PL-13](#pl-13-other-packet-plugins-do-not-see-our-packets) | Other packet plugins do not see our packets | By design | Source |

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

**Player sees:** someone Alice trusts gets her dot one tick late. Others should not see it
(but see PL-03).
**Why it was a bug:** an unknown UUID used to be forwarded and forgotten, so nothing could take
the dot back until Alice moved.
**Fix:** unknown UUIDs are remembered, and `hideJoiningPlayer` runs inside the join event.
Non-player waypoints are remembered too; the next synchronize drops them without sending anything.

### PL-03. The packet thread overlaps with join handling

**Status:** Narrowed. **Evidence:** Code.

```text
  NETTY (Bob)                                 MAIN
  is Alice online? -> no
                                              markOnline(Alice)
                                              synchronize: Alice not in `shown` yet -> skip
  shown.add(Alice), forward TRACK
                                              next tick: refresh + synchronize -> UNTRACK
```

**Player sees:** Bob, who is not trusted, sees the dot flash for about one tick (longer if the
server lags).
**Why:** the check and the update on the netty side can straddle the main thread's work.
**Fix idea:** let one thread own a viewer's state, for example by running the per-viewer part of
synchronize on that connection's event loop.

### PL-04. Trust is granted while an `UPDATE` is in flight

**Status:** Open. **Evidence:** Code; the client reaction is Unverified.

```text
  MAIN                                        NETTY (Bob)
  refresh publishes "Bob may see Alice"
                                              UPDATE(Alice): allowed, forward as UPDATE
                                              shown.add(Alice)
  synchronize: should show = yes,
               shown = yes -> TRACK is never sent

  Bob's client gets an UPDATE for a dot it was told to remove
```

**Player sees:** the dot does not appear. The vanilla client is believed to disconnect on an
`UPDATE` for a waypoint it does not have.
**When:** any trust grant. That includes joins: a newcomer has no loaded trust until the refresh
(PL-02), so every dot to or from them is restored this way. The window is tiny.
**Fix idea:** in `onPacketSend`, if the dot is allowed but not in `shown`, rewrite `UPDATE` to
`TRACK`. Moving work to one thread alone does not fix this one.

### PL-05. Trust is revoked while the first `TRACK` is in flight

**Status:** Open. **Evidence:** Code.

```text
  NETTY (Bob)                                 MAIN
  TRACK(Alice): allowed (old snapshot)
                                              refresh publishes "Bob may not see Alice"
                                              synchronize: Alice not in `shown` yet -> skip
  shown.add(Alice), forward TRACK
```

**Player sees:** Bob keeps seeing Alice until the next packet about her (she moves) or the next
refresh. Unlike PL-03, no refresh is guaranteed to follow.
**Why:** same non-atomic check and update. If the dot was already in `shown`, synchronize sends
`UNTRACK` and the state heals itself.
**Fix idea:** same as PL-03.

### PL-06. Disabling the plugin does not bring hidden dots back

**Status:** Open. **Evidence:** Code; the client reaction is Unverified.

```text
  plugin disable
    unregister the packet listener
    clear all state                 <- nobody sends TRACK for the hidden dots
  Alice moves
    server --UPDATE(Alice)--> Bob, whose client has no such waypoint
```

**Player sees:** hidden dots stay missing until the server sends a new `TRACK`. Possible
disconnect, as in PL-04. A server stop is not affected: everyone is disconnected anyway.
**Fix idea:** in `shutdown`, send a silent `TRACK` for everything in `lastSeen` that is not in
`shown`, before clearing.

### PL-07. After a reload a new trust may have nothing to restore

**Status:** Open. **Evidence:** Code; the client reaction is Unverified.

```text
  plugin enable with players online
    start(): send a made-up UNTRACK for every pair without trust
             (real waypoint data is not known yet)
  Alice has not moved since, and now trusts Bob
    synchronize: nothing in lastSeen -> no TRACK
  Alice moves
    server --UPDATE--> allowed, forwarded --> Bob's client has no such waypoint
```

**Player sees:** the dot does not come back. Possible disconnect, as in PL-04.
**Fix idea:** the `UPDATE` to `TRACK` rewrite from PL-04 covers this too.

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

## Bottlenecks

| Bottleneck | Where | Grows with | Possible improvement |
|---|---|---|---|
| SQLite query on the main thread | `PlayerLocatorTrustCache.refresh` | every join, quit and trust change | query off the main thread, publish on it |
| One shared database connection lock | `SqliteJdbi.withHandle` | other database work can make a tick wait | same as above |
| Refreshes are not merged | `PlayerLocatorPacketHandler.scheduleRefresh` | N joins in one tick give N refreshes | keep at most one pending refresh |
| Full scan of all viewer state | `synchronizeWaypoints` | viewers x targets; runs twice per join | synchronize only the affected player |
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
