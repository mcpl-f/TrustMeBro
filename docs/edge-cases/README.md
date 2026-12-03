# Edge cases

Races, lifecycle corner cases and bottlenecks that are hard to see from the code alone.
One file per feature. The maintenance rules are in [CLAUDE.md](../../CLAUDE.md#edge-case-docs).

## Features

| Feature | File |
|---|---|
| Player locator filtering | [player-locator.md](player-locator.md) |
| Database migrations | [database-migrations.md](database-migrations.md) |

## Status

| Status | Meaning |
|---|---|
| Open | Can happen, nothing prevents it |
| Narrowed | Mostly prevented, a smaller version is left |
| Closed | Handled by the current code |
| By design | Known behaviour we accept on purpose |
| Unknown | A risk that is neither confirmed nor ruled out |

## Evidence

How much was actually checked. A case can carry more than one.

| Evidence | Meaning |
|---|---|
| Test | A unit test covers it |
| Source | Read in the server or library source or bytecode |
| Code | Reasoned from our own code only |
| Unverified | Assumption or memory; needs a live server |

## Case template

````markdown
### PL-00. Short name of the case

**Status:** Open. **Evidence:** Code.

```text
ASCII timeline: who does what, in which order, on which thread
```

**Player sees:** the visible effect.
**Why:** the cause, in a sentence or two.
**Fix** (or **Fix idea**): what handles it, or what would.
````
