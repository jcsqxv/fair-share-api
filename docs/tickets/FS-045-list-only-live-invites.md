# FS-045: Invite list should return only live invites

**Type:** bugfix · **Scope:** groups · **Branch:** `bugfix/FS-045-list-only-live-invites` (from `develop`)

## Problem

`GET /api/v1/groups/{groupId}/invites` calls `findAllByGroupId` and returns every invite
ever created, including ones that were deactivated or have expired. Every deactivation (and every
expired invite replaced under FS-044) adds another dead entry, so the same preset shows up more
than once:

```
THIRTY_DAYS  active=true   expiresAt=2027-01-06  (live)
THIRTY_DAYS  active=false  expiresAt=2026-08-20  (dead, still listed)
```

## Intended behaviour (follows Discord)

Discord's invite list shows only invites that still work; expired and revoked invites drop out of it,
and their history lives in the audit log. FairShare will do the same:

- The list returns only invites where `active = true` **and** `expiresAt > now`.
- At most one entry per preset, because of the partial unique index.
- A preset missing from the list means it's off. The client renders all four presets from
  `InviteCodeDuration` and marks the listed ones as on.
- Order the entries by `InviteCodeDuration` declaration order (shortest first) so the UI is stable.
- Dead rows stay in the table. They're the source for audit snapshots. **Don't delete them.**

## Implementation notes

1. Add a derived query to `GroupInviteRepository`:
   `findAllByGroupIdAndActiveTrueAndExpiresAtAfter(groupId: UUID, now: Instant)`.
2. In `GroupInviteService.getInvites()`, capture `Instant.now()` once, use the new query, then
   `sortedBy { it.duration.ordinal }`.
3. Remove `findAllByGroupId` if nothing else uses it.
4. Don't change the response shape: keep `active` and `effectivelyActive` on
   `GroupInviteEntryDTO`. Both will always be `true` in this list, but they still mean something in
   the `activate` and `deactivate` responses.
5. No schema change and no migration.

## Tests

Integration tests extending `BaseIntegrationTest`:

- [ ] A deactivated invite is not listed.
- [ ] An expired invite that is still `active = true` is not listed.
- [ ] A live invite is listed.
- [ ] With live `THIRTY_DAYS` and `SIX_HOURS` invites plus a dead `THIRTY_DAYS` row, the list
      returns exactly 2 entries in the order `SIX_HOURS`, `THIRTY_DAYS`.
- [ ] A non-admin still gets the existing authorization error (no regression).

## Done when

- [ ] `./gradlew ktlintCheck test` passes.
- [ ] Commit follows `.github/git-commit-instructions.md`, e.g.
      `fix(groups): list only live invites`, with `Refs: FS-045` in the footer.
- [ ] PR opened against `develop`.

## Related

FS-044 (an expired invite blocks reactivation). It's independent and can merge in either order.
