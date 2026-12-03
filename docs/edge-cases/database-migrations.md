# Database migrations: edge cases

`MigrationRunner` upgrades the plugin's own SQLite database on every start and records each
applied version in `schema_migrations`. A migration that throws stops the plugin from starting.
Status and evidence words are explained in the [index](README.md).

## Summary

| ID | Case | Status | Evidence |
|---|---|---|---|
| [DB-01](#db-01-a-migration-stops-half-way) | A migration stops half way | Narrowed | Test (05), Code (0–4) |
| [DB-02](#db-02-old-minecraft-decisions-of-a-linked-owner-are-labelled-tg) | Old Minecraft decisions of a linked owner are labelled `tg` | By design | Code |

## Cases

### DB-01. A migration stops half way

**Status:** Narrowed. **Evidence:** Test (05), Code (0–4).

```text
start 1:  statement 1 (saved) ... server killed / disk full ... version NOT recorded
start 2:  version missing -> statement 1 runs again -> "no such column" / "already exists"
          -> plugin does not start, the database needs a manual repair
```

**Player sees:** no warnings, trust commands or locator filtering until the database is repaired.
**Why:** the connection is in autocommit mode, so every statement is saved on its own, and the
version is recorded only after the last one.
**Fix:** migration 05 runs through `MigrationRunner.applyScript`, which puts the script and the
version record in one transaction. Migrations 0–4 are still unprotected; new migrations should
be scripts in `sql/migrations/` applied the same way.

### DB-02. Old Minecraft decisions of a linked owner are labelled `tg`

**Status:** By design. **Evidence:** Code.

```text
before 05:  /ttrust, owner not linked -> user id NULL  -> migrated as 'minecraft'
            /ttrust, owner linked     -> user id saved -> migrated as 'tg'
            Telegram button           -> user id saved -> migrated as 'tg'
```

**Player sees:** nothing; no query reads the platform of a decision.
**Why:** before migration 05 a linked owner's command and a Telegram button saved identical rows.
**Fix idea:** none possible from the stored data. Do not treat `tg` on rows older than the upgrade
as proof that the decision was made in Telegram.
