# FS-044: Expired invite blocks reactivation of its duration preset

**Type:** bugfix · **Scope:** groups · **Branch:** `bugfix/FS-044-expired-invite-reactivation` (from `develop`)

## Problem

`GroupInviteService.activate()` looks up the existing invite with
`findByGroupIdAndDurationAndActiveTrue(groupId, duration)` and returns it if found.
It doesn't check `expiresAt`. Once an invite expires it stays `active = true`, so:

- `activate()` keeps returning the expired invite and its dead URL.
- The admin can only get a working link by calling `deactivate` and then `activate`.

`join()` already rejects expired codes, so this isn't a security bug. It's a usability bug: the admin gets a link that doesn't work.

## Expected behaviour

When `activate()` finds an active invite for the preset:

- **Not expired** (`expiresAt > now`): return it unchanged, as it does today.
- **Expired:** set it to `active = false`, write an audit entry, then create and return a new invite with a new code and `expiresAt = now + duration`.

## Implementation notes

1. **Watch Hibernate's flush order.** At flush, Hibernate runs INSERTs before UPDATEs. The partial unique index
   `uq_group_invites_active_duration (group_id, duration) WHERE active = true` will reject
   the new row if the old row's `active = false` update hasn't been written yet. Use
   `saveAndFlush(expiredInvite)`, or call `flush()`, **before** saving the new invite.
2. Audit: reuse `AuditAction.INVITE_DEACTIVATED` with before/after snapshots for the
   expired invite, then the existing `INVITE_CREATED` entry for the new one. Don't add a new
   enum value.
3. Keep the change inside `activate()`. Extract a small private helper only if it reads
   more clearly. No changes to the controller, DTOs or schema, and no new migration.
4. Follow the existing patterns: Fetch-Then-Guard, admin check before mutating, `Instant.now()`
   captured once per call.

## Tests

The flush-order issue only shows up against real Postgres, so add these as **integration
tests** extending `BaseIntegrationTest` (Testcontainers):

- [ ] Active invite with `expiresAt` in the past → `activate` returns a **new** code with a
      future `expiresAt`; the old row is `active = false`; exactly one active row exists for
      `(group, duration)`.
- [ ] Active, unexpired invite → `activate` returns the **same** code (no regression).
- [ ] Expired-but-active invite → `deactivate` still succeeds (no regression).
- [ ] Two audit entries are written for the expired case: `INVITE_DEACTIVATED` (old
      invite), then `INVITE_CREATED` (new invite).

## Done when

- [ ] `./gradlew ktlintCheck test` passes.
- [ ] Commit follows `.github/git-commit-instructions.md`, e.g.
      `fix(groups): replace expired invite on activation`, with `Refs: FS-044` in the footer.
- [ ] PR opened against `develop`.

## Design decision (settled)

FairShare follows Discord's model: each activation creates its own invite with its own code,
deactivating revokes permanently, and re-activating always issues a new code. This ticket
matches that model.

## Related

FS-045 (the invite list returns only live invites). Without it, every invite replaced here
shows up as an extra dead entry in `GET /invites`. The two are independent and can merge in either order.
